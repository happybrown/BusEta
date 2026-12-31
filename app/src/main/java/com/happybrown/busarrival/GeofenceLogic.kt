package com.happybrown.busarrival

/**
 * 정류장 반경 자동 끄기를 Google Play 서비스 지오펜싱(GeofencingClient)으로 옮기면서
 * 화면·리시버·백그라운드 작업이 함께 쓰는 순수 판단 로직.
 * 안드로이드 클래스에 기대지 않아 JVM 단위 테스트로 그대로 검증한다.
 *
 * v0.10.0: 지오펜스를 24시간 상시 등록하지 않는다.
 * - 지금 열린 모니터링 시간대 안의 설정만 등록하고(그 시간대가 끝나면 Play 서비스에서 자동 만료),
 * - 시간대 종료·EXIT·[탔어요]·[오늘 끄기]·전역 알림 OFF 때 즉시 해제한다.
 * - AlertWorker 는 어떤 권한 상태에서도 백그라운드 위치를 조회하지 않는다(0회).
 */
object GeofenceLogic {
    /** 지오펜스 requestId 접두어. 기존 buseta:* 지오펜스를 골라 지울 때도 같은 접두어를 쓴다. */
    const val REQUEST_PREFIX = "buseta:"

    /** Google 이 권장하는 최소 지오펜스 반경(m). 이보다 작으면 등록이 거부되거나 너무 자주 울린다. */
    const val MIN_RADIUS_M = 100f

    /** Play 서비스가 앱 하나에 허용하는 지오펜스 최대 개수 */
    const val MAX_GEOFENCES = 100

    /** 시간대 끝이 임박해도 지오펜스 만료 시간을 이 값(ms) 아래로 두지 않는다 (Play 서비스 최소 안전 하한) */
    const val MIN_EXPIRATION_MS = 60_000L

    private const val DAY_MS = 1440 * 60_000L

    /**
     * 지오펜스로 등록할 기본 자격: 알림 전체가 켜져 있고 · 정류장 반경 자동 끄기를 쓰고 있고 ·
     * 그 설정이 켜져 있고 · 정류장 좌표가 유효할 때만.
     */
    fun isEligible(s: BusSetting, enabled: Boolean, autoStopByRadius: Boolean): Boolean {
        if (!enabled || !autoStopByRadius || !s.enabled) return false
        if (s.stationLat == 0.0 || s.stationLng == 0.0) return false
        if (s.stationLat !in -90.0..90.0 || s.stationLng !in -180.0..180.0) return false
        return true
    }

    /**
     * 지금 이 설정을 지오펜스로 등록해야 하는지 (시간대 한정, v0.10.0).
     * 기본 자격에 더해 지금 열린 모니터링 시간대 안이고 · 공휴일 휴식이 아니고 ·
     * 오늘 쉬지(restingIds: 오늘만 건너뛰기·오늘 끄기) 않았고 · 오늘 이탈(exitedIds: 반경 밖·탔어요)하지 않았을 때만.
     */
    fun isWindowEligible(
        s: BusSetting,
        enabled: Boolean,
        autoStopByRadius: Boolean,
        ctx: TimeContext,
        restingIds: Set<String> = emptySet(),
        exitedIds: Set<String> = emptySet()
    ): Boolean {
        if (!isEligible(s, enabled, autoStopByRadius)) return false
        if (ctx.holidayRest) return false
        if (s.id in restingIds) return false
        if (s.id in exitedIds) return false
        return ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, ctx.dayOfWeek, ctx.minuteOfDay)
    }

    /** 지금 열린 시간대 기준으로 등록 대상 설정을 순서대로 고르고 Play 서비스 상한(최대 100개)으로 자른다. */
    fun eligibleSettings(
        settings: List<BusSetting>,
        enabled: Boolean,
        autoStopByRadius: Boolean,
        ctx: TimeContext,
        restingIds: Set<String> = emptySet(),
        exitedIds: Set<String> = emptySet()
    ): List<BusSetting> = settings
        .filter { isWindowEligible(it, enabled, autoStopByRadius, ctx, restingIds, exitedIds) }
        .take(MAX_GEOFENCES)

    /** 지오펜스 반경(m): 최소 100m 로 올린다. */
    fun safeRadius(radiusM: Int): Float = maxOf(radiusM.toFloat(), MIN_RADIUS_M)

    /**
     * 지금이 이 설정의 시간대 안일 때 시간대가 끝날 때까지 남은 밀리초.
     * 자정을 넘기는 시간대(startMin > endMin)도 계산한다. 시간대 밖이거나 빈 시간대(start == end)면 0.
     */
    fun windowRemainingMs(
        s: BusSetting,
        minuteOfDay: Int,
        secondOfMinute: Int = 0,
        millisecond: Int = 0
    ): Long {
        if (s.startMin == s.endMin) return 0L
        val startMs = s.startMin * 60_000L
        val endMs = s.endMin * 60_000L
        val nowMs = minuteOfDay.coerceIn(0, 1439) * 60_000L +
            secondOfMinute.coerceIn(0, 59) * 1_000L +
            millisecond.coerceIn(0, 999)
        val endAt: Long = if (s.startMin < s.endMin) {
            if (minuteOfDay < s.startMin || minuteOfDay >= s.endMin) return 0L
            endMs
        } else {
            // 자정 넘김: 시작 이후면 내일 endMin, 자정~endMin 사이면 오늘 endMin, 그 밖은 시간대 밖
            when {
                minuteOfDay >= s.startMin -> endMs + DAY_MS
                minuteOfDay < s.endMin -> endMs
                else -> return 0L
            }
        }
        return (endAt - nowMs).coerceAtLeast(0L)
    }

    /**
     * Play 서비스 Geofence.setExpirationDuration 에 넣을 만료 시간(ms).
     * 시간대 끝이 1분 안쪽이어도 최소 안전 하한(MIN_EXPIRATION_MS) 이상으로 올린다.
     */
    fun safeExpiration(remainingMs: Long): Long = remainingMs.coerceAtLeast(MIN_EXPIRATION_MS)

    fun requestId(settingId: String): String = REQUEST_PREFIX + settingId

    /** requestId 에서 설정 id 를 꺼낸다. 접두어가 다르거나 비어 있으면 null */
    fun settingIdFrom(requestId: String?): String? {
        val r = requestId ?: return null
        if (!r.startsWith(REQUEST_PREFIX)) return null
        return r.removePrefix(REQUEST_PREFIX).takeIf { it.isNotEmpty() }
    }

    /** 오늘 저장한 '정류장 반경 밖' 상태. 날짜가 바뀌면 자동으로 만료된다. */
    data class ExitedState(val date: String = "", val ids: Set<String> = emptySet())

    /** 지오펜스가 알려 주는 반경 전환 종류 (Play 서비스 상수와 분리한 순수 값) */
    enum class Transition { ENTER, EXIT }

    /** 오늘 날짜 기준으로 유효한 이탈 상태 id 집합. 저장된 날짜가 지난 날이면 빈 집합 */
    fun exitedToday(state: ExitedState, today: String): Set<String> =
        if (state.date == today) state.ids else emptySet()

    /**
     * 지오펜스 이벤트 하나를 이탈 상태에 반영한다.
     * EXIT → 해당 정류장 id 를 넣고, ENTER → 뺀다. 저장 날짜가 오늘이 아니면 이전 상태는 버리고 새로 시작.
     */
    fun applyEvent(
        state: ExitedState,
        today: String,
        settingId: String,
        transition: Transition
    ): ExitedState {
        val ids = exitedToday(state, today).toMutableSet()
        when (transition) {
            Transition.EXIT -> ids.add(settingId)
            Transition.ENTER -> ids.remove(settingId)
        }
        return ExitedState(today, ids)
    }

    /**
     * AlertWorker 가 이번 주기에 이 설정의 알림을 오늘 이탈 상태 때문에 건너뛸지.
     * v0.10.0: 위치 조회 폴백을 완전히 없앴다 — 지오펜스 EXIT 또는 알림 [탔어요] 로 오늘 exitedIds 에
     * 들어 있는 설정만 건너뛰고, 아니면 권한·지오펜스 등록 상태와 무관하게 그대로 알린다.
     * (위치 권한이 "앱 사용 중"이거나 Play 서비스가 없어도 백그라운드 위치 조회는 0회다)
     */
    fun isBlockedByRadius(exitedToday: Set<String>, settingId: String): Boolean = settingId in exitedToday
}
