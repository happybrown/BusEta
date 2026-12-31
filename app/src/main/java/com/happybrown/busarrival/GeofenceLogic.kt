package com.happybrown.busarrival

/**
 * 정류장 반경 자동 끄기를 Google Play 서비스 지오펜싱(GeofencingClient)으로 옮기면서
 * 화면·리시버·백그라운드 작업이 함께 쓰는 순수 판단 로직.
 * 안드로이드 클래스에 기대지 않아 JVM 단위 테스트로 그대로 검증한다.
 */
object GeofenceLogic {
    /** 지오펜스 requestId 접두어. 기존 buseta:* 지오펜스를 골라 지울 때도 같은 접두어를 쓴다. */
    const val REQUEST_PREFIX = "buseta:"

    /** Google 이 권장하는 최소 지오펜스 반경(m). 이보다 작으면 등록이 거부되거나 너무 자주 울린다. */
    const val MIN_RADIUS_M = 100f

    /** Play 서비스가 앱 하나에 허용하는 지오펜스 최대 개수 */
    const val MAX_GEOFENCES = 100

    /**
     * 지오펜스로 등록할 설정인지: 알림 전체가 켜져 있고 · 정류장 반경 자동 끄기를 쓰고 있고 ·
     * 그 설정이 켜져 있고 · 정류장 좌표가 유효할 때만.
     */
    fun isEligible(s: BusSetting, enabled: Boolean, autoStopByRadius: Boolean): Boolean {
        if (!enabled || !autoStopByRadius || !s.enabled) return false
        if (s.stationLat == 0.0 || s.stationLng == 0.0) return false
        if (s.stationLat !in -90.0..90.0 || s.stationLng !in -180.0..180.0) return false
        return true
    }

    /** 등록 대상 설정을 순서대로 고르고 Play 서비스 상한(최대 100개)으로 자른다. */
    fun eligibleSettings(settings: List<BusSetting>, enabled: Boolean, autoStopByRadius: Boolean): List<BusSetting> =
        settings.filter { isEligible(it, enabled, autoStopByRadius) }.take(MAX_GEOFENCES)

    /** 지오펜스 반경(m): 최소 100m 로 올린다. */
    fun safeRadius(radiusM: Int): Float = maxOf(radiusM.toFloat(), MIN_RADIUS_M)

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
     * AlertWorker 가 이번 주기에 이 설정의 알림을 반경 때문에 건너뛸지.
     * 지오펜스가 살아 있으면(geofenceActive) 위치 조회(poll)를 전혀 부르지 않고 오늘 이탈 상태만 본다.
     * 지오펜스를 못 쓰는 환경(Play 서비스 없음·권한 부족·등록 실패)에서만 poll 로 폴백한다.
     */
    fun isBlockedByRadius(
        geofenceActive: Boolean,
        exitedToday: Set<String>,
        settingId: String,
        poll: () -> Boolean
    ): Boolean = if (geofenceActive) settingId in exitedToday else poll()
}
