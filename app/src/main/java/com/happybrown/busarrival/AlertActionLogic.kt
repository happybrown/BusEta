package com.happybrown.busarrival

import org.json.JSONArray
import org.json.JSONObject

/**
 * 도착 알림 3버튼(탔어요 · 다음 버스 · 오늘 끄기)의 순수 판단 로직 (v0.10.0).
 * 안드로이드 클래스에 기대지 않아 JVM 단위 테스트로 그대로 검증한다.
 *
 * - 탔어요  → 오늘 exitedIds 에 더한다(= 지오펜스 EXIT 와 같은 상태). 그 설정은 오늘 다시 알리지 않는다.
 * - 다음 버스 → 지금 1순위 차량만 오늘 건너뛴 목록(skipVehKeys)에 더한다. 그 차량이 1순위인 동안은
 *               GBIS 가 함께 주는 2순위(다음 차량)로 알림을 판단하고, 다른 차량이 1순위로 오면 다시 알린다.
 * - 오늘 끄기 → 오늘 쉼(done=today). 그 설정의 오늘 알림을 모두 멈춘다.
 * 건너뛴 차량 목록은 날짜(skipVehDate)와 함께 저장해 날짜가 바뀌면 자동으로 만료된다.
 */
object AlertActionLogic {
    const val KEY_SKIP_DATE = "skipVehDate"
    const val KEY_SKIP_KEYS = "skipVehKeys"

    /**
     * 차량 식별자. vehId 가 있으면 최우선, 없으면 plateNo, 둘 다 없으면 예정 도착 시각(분)으로 구분한다.
     * 아무것도 없으면 빈 문자열.
     */
    fun vehicleKey(vehId: String, plateNo: String, etaClockMinute: Int): String = when {
        vehId.isNotBlank() -> "v:" + vehId.trim()
        plateNo.isNotBlank() -> "p:" + plateNo.trim()
        etaClockMinute >= 0 -> "t:$etaClockMinute"
        else -> ""
    }

    /** 예정 도착 시각을 0..1439(자정 기준 분)으로. 도착 예정값이 없으면(음수) -1 */
    fun etaClockMinute(nowMinuteOfDay: Int, predictMin: Int): Int =
        if (predictMin < 0) -1 else ((nowMinuteOfDay + predictMin) % 1440 + 1440) % 1440

    /** 오늘 '다음 버스'로 건너뛴 차량 키 집합. 저장한 날짜가 오늘이 아니면 빈 집합(자동 만료). */
    fun skippedToday(state: JSONObject, today: String): Set<String> {
        if (state.optString(KEY_SKIP_DATE, "") != today) return emptySet()
        val arr = state.optJSONArray(KEY_SKIP_KEYS) ?: return emptySet()
        val out = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val k = arr.optString(i, "").trim()
            if (k.isNotEmpty()) out.add(k)
        }
        return out
    }

    /** '다음 버스': 이 차량 키를 오늘 건너뛴 목록에 더한다. 다른 오늘 상태(alerted·done 등)는 그대로 둔다. */
    fun skipVehicle(state: JSONObject, today: String, key: String): JSONObject {
        val st = JSONObject(state.toString())
        if (key.isEmpty()) return st
        val keys = skippedToday(st, today).toMutableSet()
        keys.add(key)
        val arr = JSONArray()
        for (k in keys) arr.put(k)
        st.put(KEY_SKIP_DATE, today)
        st.put(KEY_SKIP_KEYS, arr)
        return st
    }

    /** 날짜가 지난 건너뛰기 기록을 정리한다. 남는 키가 없으면 아무것도 하지 않고 원래 객체를 돌려준다. */
    fun clearExpiredSkip(state: JSONObject, today: String): JSONObject {
        if (state.optString(KEY_SKIP_DATE, "") == today) return state
        if (!state.has(KEY_SKIP_DATE) && !state.has(KEY_SKIP_KEYS)) return state
        val st = JSONObject(state.toString())
        st.remove(KEY_SKIP_DATE)
        st.remove(KEY_SKIP_KEYS)
        return st
    }

    /**
     * 알림 판단에 쓸 차량을 고른다.
     * - 지금 1순위 차량이 오늘 건너뛴 차량이 아니면 그대로 1순위(a).
     * - 1순위가 건너뛴 차량이면 2순위(다음 차량)가 접근 중(predictTime2 >= 0)일 때 그 차량으로 바꿔 돌려준다.
     *   2순위도 건너뛴 차량이거나 2순위 정보가 없으면 null(이번 주기에는 알리지 않는다).
     */
    fun effectiveArrival(state: JSONObject, today: String, a: Arrival, nowMinuteOfDay: Int): Arrival? {
        val skipped = skippedToday(state, today)
        if (skipped.isEmpty()) return a
        val firstKey = vehicleKey(a.vehId1, a.plateNo1, etaClockMinute(nowMinuteOfDay, a.predictTime1))
        if (firstKey.isEmpty() || firstKey !in skipped) return a
        if (a.predictTime2 < 0) return null
        val secondKey = vehicleKey(a.vehId2, a.plateNo2, etaClockMinute(nowMinuteOfDay, a.predictTime2))
        if (secondKey.isNotEmpty() && secondKey in skipped) return null
        return a.copy(
            predictTime1 = a.predictTime2,
            locationNo1 = a.locationNo2,
            stationNm1 = a.stationNm2,
            remainSeat1 = a.remainSeat2,
            vehId1 = a.vehId2,
            plateNo1 = a.plateNo2,
            flag = "",
            runBusFlag = "",
            predictTime2 = -1,
            locationNo2 = 0,
            stationNm2 = "",
            remainSeat2 = -1,
            vehId2 = "",
            plateNo2 = ""
        )
    }

    /** '탔어요': 오늘 이탈(exitedIds)에 더한다. 지오펜스 EXIT 와 같은 상태라 그 설정은 오늘 다시 알리지 않는다. */
    fun boarded(state: GeofenceLogic.ExitedState, today: String, settingId: String): GeofenceLogic.ExitedState =
        GeofenceLogic.applyEvent(state, today, settingId, GeofenceLogic.Transition.EXIT)

    /** '오늘 끄기': 오늘 쉼(done = today)으로 표시한다. AlertLogic.evaluate 가 오늘 알림을 모두 막는다. */
    fun todayOff(state: JSONObject, today: String): JSONObject = ScheduleLogic.markDoneToday(state, today)
}

/**
 * 백그라운드 위젯 자동 갱신의 시간대 게이트 (v0.10.0).
 * 시간대 밖에서는 위젯 자동/주기 갱신까지 포함해 GBIS 도착 API 를 0회로 쉬고 마지막 스냅샷만 유지한다.
 * 사용자가 위젯 ↻ 를 누른 manual == true 갱신과 앱 포그라운드 조회는 시간대와 무관하게 즉시 조회한다.
 */
object WidgetGate {
    /** 알림이 켜져 있고 지금 열린 모니터링 시간대 안의 설정이 하나라도 있는지 */
    fun hasOpenWindow(
        enabled: Boolean,
        settings: List<BusSetting>,
        ctx: TimeContext,
        restingIds: Set<String> = emptySet()
    ): Boolean {
        if (!enabled) return false
        return settings.any { StopSelector.isActiveNow(it, ctx, restingIds) }
    }

    /** 알림이 켜져 있고, 켜진 설정에 걸려 아직 유효한 1회 알림이 대기 중인지 */
    fun hasPendingOneOff(
        enabled: Boolean,
        oneOffs: List<OneOff>,
        settings: List<BusSetting>,
        nowMs: Long
    ): Boolean {
        if (!enabled) return false
        val enabledIds = settings.filter { it.enabled }.map { it.id }.toSet()
        return oneOffs.any { OneOffLogic.isActive(it, nowMs) && it.settingId in enabledIds }
    }

    /**
     * manual == false(자동/주기 갱신)에서 GBIS 도착 API 호출을 건너뛸지.
     * 열린 시간대 안의 설정도 없고 대기 중인 1회 알림도 없으면 true(마지막 저장 스냅샷만 유지).
     * manual == true(사용자 ↻ 탭)면 항상 false.
     */
    fun shouldSkipAutoRefresh(
        manual: Boolean,
        hasOpenWindow: Boolean,
        hasPendingOneOff: Boolean = false
    ): Boolean = !manual && !hasOpenWindow && !hasPendingOneOff
}
