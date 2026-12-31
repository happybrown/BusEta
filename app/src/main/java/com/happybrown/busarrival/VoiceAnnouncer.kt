package com.happybrown.busarrival

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

/**
 * 음성 안내 재생 통로(사용 용도) 선택 규칙.
 * 안드로이드 상수만 골라 쓰는 순수 로직이라 JVM 단위 테스트로 그대로 검증한다.
 *
 * - 미리 듣기(isPreview = true): USAGE_MEDIA 로 재생한다.
 *   진동·무음(벨소리 끄기) 모드에서도 미디어 볼륨으로 항상 들리게 하려는 것이다.
 * - 실제 도착 알림(isPreview = false): USAGE_NOTIFICATION_EVENT 로 재생한다.
 *   알림 볼륨·무음·방해금지 설정을 존중한다.
 */
object VoicePlaybackPolicy {
    /** 미리 듣기: 미디어 볼륨으로 재생 */
    const val USAGE_PREVIEW = AudioAttributes.USAGE_MEDIA
    /** 실제 도착 알림: 알림 볼륨·방해금지를 존중 */
    const val USAGE_ALERT = AudioAttributes.USAGE_NOTIFICATION_EVENT
    /** 음성(말소리) 콘텐츠 */
    const val CONTENT_TYPE = AudioAttributes.CONTENT_TYPE_SPEECH

    /** 미리 듣기면 USAGE_MEDIA, 실제 알림이면 USAGE_NOTIFICATION_EVENT */
    fun usage(isPreview: Boolean): Int = if (isPreview) USAGE_PREVIEW else USAGE_ALERT

    /** 미리 듣기인데 미디어 볼륨이 0이면 "미디어 볼륨을 높여 주세요" 안내가 필요하다 */
    fun previewNeedsVolumeHint(isPreview: Boolean, mediaVolume: Int): Boolean = isPreview && mediaVolume <= 0
}

/**
 * 미리 녹음한 음성 안내(res/raw/voice_*.mp3)를 도착 알림과 함께 재생한다.
 *
 * - 안드로이드 로컬 TTS 가 아니라 앱에 넣은 녹음 클립을 MediaPlayer 로 재생한다.
 * - v0.7.2: `MediaPlayer.create(app, resId, attrs, 0)` 은 audioSessionId 0 을 넘겨
 *   기기(특히 삼성)에 따라 null 을 돌려주거나 재생이 실패했다. 이제 MediaPlayer 를 직접 만들고
 *   setAudioAttributes → openRawResourceFd + setDataSource → prepareAsync → start 순서로 재생한다.
 * - 재생 통로는 VoicePlaybackPolicy 가 고른다: 미리 듣기는 USAGE_MEDIA(무음·진동 모드에서도 들림),
 *   실제 도착 알림은 USAGE_NOTIFICATION_EVENT(알림 볼륨·방해금지 존중).
 * - prepareAsync 로 준비해서 메인 스레드를 막지 않는다.
 * - 재생이 끝나거나 오류·안전 시간 초과가 나면 곧바로 release() 해서 AlertWorker·리시버에 누수가 없다.
 * - 오류가 나면 onError 로 알려 준다(미리 듣기는 설정 화면이 토스트로 안내하고,
 *   실제 알림은 onError 없이 조용히 다음 클립/무음으로 넘어가 알림을 막지 않는다).
 * - 한 번에 하나씩 재생하고, 실제 알림이 겹치면 최대 3개까지 차례로 이어 읽는다.
 * - 미리 듣기는 누른 즉시 들리도록 재생 중인 것과 대기 큐를 비우고 바로 재생한다.
 * - 상태 변경은 모두 메인 스레드에서만 한다.
 */
object VoiceAnnouncer {
    /** 클립이 끝나지 않아도 이 시간이 지나면 안전하게 정리한다 (클립은 2~3초 길이) */
    private const val MAX_CLIP_MS = 15_000L

    /** 겹칠 때 큐에 쌓아 둘 최대 개수 */
    private const val MAX_QUEUE = 3

    /** 재생하지 못했을 때 onError 로 넘기는 문구 */
    const val ERROR_MESSAGE = "안내 음성을 재생하지 못했어요"

    private data class Request(
        val clipName: String,
        val isPreview: Boolean,
        val onError: ((String) -> Unit)?
    )

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var timeoutTask: Runnable? = null
    private val queue = ArrayDeque<Request>()

    /**
     * 음성 클립 하나를 재생한다.
     * @param isPreview true 면 미리 듣기(USAGE_MEDIA, 재생 중인 것은 끊고 바로 재생)
     * @param onError 재생에 실패했을 때 메인 스레드에서 오류 문구를 받는다
     */
    fun play(
        ctx: Context,
        clipName: String,
        isPreview: Boolean = false,
        onError: ((String) -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        main.post {
            if (isPreview) {
                // 미리 듣기는 누른 즉시 들리도록 재생 중인 것과 대기 큐를 비운다
                queue.clear()
                releasePlayer()
            } else if (queue.size >= MAX_QUEUE) {
                queue.removeFirst()
            }
            queue.addLast(Request(clipName, isPreview, onError))
            if (player == null) playNext(app)
        }
    }

    /** 재생을 멈추고 대기 중인 클립도 비운다 */
    fun stop() {
        main.post {
            queue.clear()
            releasePlayer()
        }
    }

    private fun playNext(app: Context) {
        cancelTimeout()
        if (player != null) return
        val req = queue.removeFirstOrNull() ?: return
        val resId = rawResId(req.clipName)
        val attrs = AudioAttributes.Builder()
            .setUsage(VoicePlaybackPolicy.usage(req.isPreview))
            .setContentType(VoicePlaybackPolicy.CONTENT_TYPE)
            .build()
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(attrs)
            app.resources.openRawResourceFd(resId).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setOnPreparedListener { ready ->
                if (player !== ready) return@setOnPreparedListener
                try {
                    ready.start()
                } catch (e: Exception) {
                    fail(app, req)
                }
            }
            mp.setOnCompletionListener { done ->
                main.post {
                    if (player === done) {
                        releasePlayer()
                        playNext(app)
                    }
                }
            }
            mp.setOnErrorListener { failed, _, _ ->
                main.post {
                    if (player === failed) fail(app, req)
                }
                true
            }
            player = mp
            mp.prepareAsync()
            val timeout = Runnable {
                if (player === mp) fail(app, req)
            }
            timeoutTask = timeout
            main.postDelayed(timeout, MAX_CLIP_MS)
        } catch (e: Exception) {
            if (player === mp) releasePlayer() else safeRelease(mp)
            req.onError?.invoke(ERROR_MESSAGE)
            playNext(app)
        }
    }

    /** 지금 클립을 정리하고 오류를 알린 뒤 다음 클립으로 넘어간다 */
    private fun fail(app: Context, req: Request) {
        releasePlayer()
        req.onError?.invoke(ERROR_MESSAGE)
        playNext(app)
    }

    private fun cancelTimeout() {
        timeoutTask?.let { main.removeCallbacks(it) }
        timeoutTask = null
    }

    private fun releasePlayer() {
        cancelTimeout()
        val mp = player
        player = null
        if (mp != null) safeRelease(mp)
    }

    private fun safeRelease(mp: MediaPlayer) {
        try {
            if (mp.isPlaying) mp.stop()
        } catch (e: Exception) {
        }
        try {
            mp.reset()
        } catch (e: Exception) {
        }
        try {
            mp.release()
        } catch (e: Exception) {
        }
    }

    private fun rawResId(name: String): Int = when (name) {
        VoiceClipLogic.CLIP_SOON -> R.raw.voice_soon
        VoiceClipLogic.CLIP_5M -> R.raw.voice_5m
        VoiceClipLogic.CLIP_10M -> R.raw.voice_10m
        VoiceClipLogic.CLIP_15M -> R.raw.voice_15m
        VoiceClipLogic.CLIP_20M -> R.raw.voice_20m
        VoiceClipLogic.CLIP_DEFAULT -> R.raw.voice_default
        VoiceClipLogic.CLIP_FULL -> R.raw.voice_full
        else -> R.raw.voice_default
    }
}
