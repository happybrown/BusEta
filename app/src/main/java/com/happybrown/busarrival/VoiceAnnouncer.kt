package com.happybrown.busarrival

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

/**
 * 미리 녹음한 음성 안내(루루 녹음, res/raw/voice_*.mp3)를 도착 알림과 함께 재생한다.
 *
 * - 안드로이드 로컬 TTS 가 아니라 앱에 넣은 녹음 클립을 MediaPlayer 로 재생한다.
 * - 알림 소리와 같은 통로(USAGE_NOTIFICATION_EVENT · CONTENT_TYPE_SPEECH)를 써서
 *   알림 볼륨·무음·방해금지 설정을 존중한다.
 * - 재생이 끝나거나 오류·안전 시간 초과가 나면 곧바로 release() 해서 AlertWorker·리시버에 누수가 없다.
 * - 클립을 열지 못하거나 오디오에 문제가 있으면 알림을 막지 않고 조용히 넘어간다.
 * - 한 번에 하나씩 재생하고, 여러 알림이 겹치면 최대 3개까지 차례로 이어 읽는다.
 * - 상태 변경은 모두 메인 스레드에서만 한다.
 */
object VoiceAnnouncer {
    /** 클립이 끝나지 않아도 이 시간이 지나면 안전하게 정리한다 (클립은 2~3초 길이) */
    private const val MAX_CLIP_MS = 15_000L

    /** 겹칠 때 큐에 쌓아 둘 최대 개수 */
    private const val MAX_QUEUE = 3

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var timeoutTask: Runnable? = null
    private val queue = ArrayDeque<String>()

    /** 음성 클립 하나를 재생한다. 이미 재생 중이면 큐에 넣어 뒤이어 재생한다. */
    fun play(ctx: Context, clipName: String) {
        val app = ctx.applicationContext
        main.post {
            if (queue.size >= MAX_QUEUE) queue.removeFirst()
            queue.addLast(clipName)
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
        val name = queue.removeFirstOrNull()
        if (name == null) {
            releasePlayer()
            return
        }
        val resId = rawResId(name)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val mp = try {
            MediaPlayer.create(app, resId, attrs, 0)
        } catch (e: Exception) {
            null
        }
        if (mp == null) {
            // 클립을 열지 못하면 조용히 다음 클립으로 넘어간다
            playNext(app)
            return
        }
        player = mp
        mp.setOnCompletionListener {
            main.post {
                if (player === mp) {
                    releasePlayer()
                    playNext(app)
                }
            }
        }
        mp.setOnErrorListener { _, _, _ ->
            main.post {
                if (player === mp) {
                    releasePlayer()
                    playNext(app)
                }
            }
            true
        }
        try {
            mp.start()
        } catch (e: Exception) {
            releasePlayer()
            playNext(app)
            return
        }
        val timeout = Runnable {
            if (player === mp) {
                releasePlayer()
                playNext(app)
            }
        }
        timeoutTask = timeout
        main.postDelayed(timeout, MAX_CLIP_MS)
    }

    private fun cancelTimeout() {
        timeoutTask?.let { main.removeCallbacks(it) }
        timeoutTask = null
    }

    private fun releasePlayer() {
        cancelTimeout()
        val mp = player
        player = null
        if (mp == null) return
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
