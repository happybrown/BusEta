package com.happybrown.busarrival

/**
 * 도착 알림 채널 선택·진동 패턴 규칙.
 * 안드로이드 클래스에 기대지 않는 순수 로직이라 JVM 단위 테스트로 그대로 검증한다.
 *
 * 안드로이드는 한 번 만든 알림 채널의 소리·진동·진동 패턴을 나중에 바꿀 수 없다.
 * 그래서 소리/진동/강한 진동 조합마다 채널을 하나씩 따로 두고, 설정에 맞는 채널을 골라 알림을 올린다.
 */
object AlertChannelPolicy {
    /** 소리 + 기본 진동 */
    const val CH_SOUND_VIBE = "bus_alerts_sv"
    /** 진동만 (기본) */
    const val CH_VIBE_ONLY = "bus_alerts_v"
    /** 소리만 */
    const val CH_SOUND_ONLY = "bus_alerts_s"
    /** 무음 (알림 표시만) */
    const val CH_SILENT = "bus_alerts_silent"
    /** 소리 + 강한 진동 */
    const val CH_SOUND_VIBE_STRONG = "bus_alerts_sv_strong"
    /** 강한 진동만 */
    const val CH_VIBE_ONLY_STRONG = "bus_alerts_v_strong"

    /** 앱이 만드는 모든 알림 채널 */
    val ALL_CHANNELS: List<String> = listOf(
        CH_SOUND_VIBE,
        CH_VIBE_ONLY,
        CH_SOUND_ONLY,
        CH_SILENT,
        CH_SOUND_VIBE_STRONG,
        CH_VIBE_ONLY_STRONG
    )

    /** v0.7.0 이전에 쓰던 채널. 더 이상 알림을 보내지 않고 앱 시작 때 정리한다. */
    val LEGACY_CHANNELS: List<String> = listOf("bus_alerts", "bus_alerts_novibe")

    /** 기본 진동 패턴: 짧게 두 번 (대기, 울림, 멈춤, 울림) */
    val VIBRATION_BASIC: LongArray = longArrayOf(0, 220, 140, 220)

    /** 강한 진동 패턴: 길게 세 번 (대기, 울림, 멈춤, 울림, 멈춤, 울림) */
    val VIBRATION_STRONG: LongArray = longArrayOf(0, 500, 150, 500, 150, 500)

    /**
     * 지금 설정에 맞는 알림 채널 ID.
     * 진동이 꺼져 있으면 강한 진동 선택은 쓰지 않는다(소리만/무음).
     */
    fun channelId(soundOn: Boolean, vibrateOn: Boolean, strongVibe: Boolean): String = when {
        soundOn && vibrateOn && strongVibe -> CH_SOUND_VIBE_STRONG
        soundOn && vibrateOn -> CH_SOUND_VIBE
        soundOn -> CH_SOUND_ONLY
        vibrateOn && strongVibe -> CH_VIBE_ONLY_STRONG
        vibrateOn -> CH_VIBE_ONLY
        else -> CH_SILENT
    }

    /** 채널에 넣을 진동 패턴. 매번 새 배열을 돌려줘 채널 쪽 수정이 상수에 번지지 않게 한다. */
    fun vibrationPattern(strong: Boolean): LongArray =
        if (strong) VIBRATION_STRONG.copyOf() else VIBRATION_BASIC.copyOf()

    /** 설정 하나의 알림 ID (같은 설정의 알림은 갱신, 다른 설정은 따로 표시) */
    fun notificationId(settingId: String): Int = settingId.hashCode()
}

/**
 * 도착 알림과 함께 재생할 음성 안내 클립(res/raw/voice_*.mp3)을 고르는 순수 로직.
 * 음성은 안드로이드 로컬 TTS 가 아니라 미리 녹음해 앱에 넣은 클립을 MediaPlayer 로 재생한다.
 *
 * | 클립             | 내용                                      |
 * |------------------|-------------------------------------------|
 * | voice_soon       | 버스가 곧 도착해요! 지금 바로 나가세요!     |
 * | voice_5m         | 버스 도착 오 분 전이에요! 나갈 준비하세요!  |
 * | voice_10m        | 버스 도착 십 분 전이에요. 슬슬 준비하세요!  |
 * | voice_15m        | 버스 도착 십오 분 전이에요.                |
 * | voice_20m        | 버스 도착 이십 분 전이에요.                |
 * | voice_default    | 버스가 오고 있어요! 빈좌석을 확인해 보세요! |
 * | voice_full       | 버스가 곧 도착하는데, 아쉽게도 만석이에요.  |
 */
object VoiceClipLogic {
    const val CLIP_SOON = "voice_soon"
    const val CLIP_5M = "voice_5m"
    const val CLIP_10M = "voice_10m"
    const val CLIP_15M = "voice_15m"
    const val CLIP_20M = "voice_20m"
    const val CLIP_DEFAULT = "voice_default"
    const val CLIP_FULL = "voice_full"

    val ALL_CLIPS: List<String> = listOf(
        CLIP_SOON, CLIP_5M, CLIP_10M, CLIP_15M, CLIP_20M, CLIP_DEFAULT, CLIP_FULL
    )

    /** 기준 알림(분) → 그 상황의 클립 */
    private val THRESHOLD_CLIPS: Map<Int, String> = mapOf(
        5 to CLIP_5M,
        10 to CLIP_10M,
        15 to CLIP_15M,
        20 to CLIP_20M
    )

    /**
     * 지금 상황에 맞는 음성 클립 이름을 고른다.
     * 1) 곧(5분 이내) 도착인데 만석(0석)이면 → voice_full
     * 2) 1분 이하(곧 도착) → voice_soon
     * 3) 기준 시간이 5/10/15/20분 중 하나면 그 클립 → voice_5m / 10m / 15m / 20m
     * 4) 그 밖(1회 알림 3·1분, 30분 기준 등)이면 남은 시간으로 고른다:
     *    <=6 → voice_5m, <=12 → voice_10m, <=17 → voice_15m, <=23 → voice_20m, 그보다 멀면 voice_default
     */
    fun selectClipName(predictTime1: Int, threshold: Int = 0, remainSeat1: Int = -1): String {
        if (remainSeat1 == 0 && predictTime1 <= 5) return CLIP_FULL
        if (predictTime1 <= 1) return CLIP_SOON
        THRESHOLD_CLIPS[threshold]?.let { return it }
        return when {
            predictTime1 <= 6 -> CLIP_5M
            predictTime1 <= 12 -> CLIP_10M
            predictTime1 <= 17 -> CLIP_15M
            predictTime1 <= 23 -> CLIP_20M
            else -> CLIP_DEFAULT
        }
    }
}
