package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.10.0 도착 알림 3버튼(탔어요 · 다음 버스 · 오늘 끄기) 순수 로직 검증.
 * - 탔어요  → 오늘 exitedIds 추가 + 재알림 차단 + 날짜가 바뀌면 만료
 * - 다음 버스 → vehId(또는 plateNo·예정 도착 시각) 일치 차량만 스킵, 다른 차량(다음 차량)은 정상 알림,
 *               날짜가 바뀌면 자동 만료
 * - 오늘 끄기 → restingIds 추가 + 전체 알림 차단
 */
class AlertActionLogicTest {

    private val today = "2027-01-05"
    private val tomorrow = "2027-01-06"
    private val nowMin = 7 * 60 // 07:00

    private fun setting(
        id: String = "a1",
        enabled: Boolean = true,
        days: String = "2,3,4,5,6",
        startMin: Int = 7 * 60,
        endMin: Int = 9 * 60,
        alertMins: Set<Int> = setOf(15, 10)
    ) = BusSetting(
        id = id,
        routeId = "228000393",
        routeNm = "7007-1",
        directionLabel = "판교역 방면",
        stationId = "228001736",
        stationName = "판교역.낙생육교.현대백화점",
        stationLat = 37.42,
        stationLng = 126.99,
        days = days,
        startMin = startMin,
        endMin = endMin,
        alertMins = alertMins,
        enabled = enabled
    )

    private fun arrival(
        predict1: Int = 8,
        predict2: Int = 14,
        vehId1: String = "v1",
        vehId2: String = "v2",
        plateNo1: String = "P1",
        plateNo2: String = "P2",
        remainSeat1: Int = 12,
        remainSeat2: Int = 4,
        locationNo1: Int = 3,
        locationNo2: Int = 6
    ) = Arrival(
        routeId = "228000393",
        routeNm = "7007-1",
        routeDestName = "판교역",
        predictTime1 = predict1,
        predictTime2 = predict2,
        plateNo1 = plateNo1,
        plateNo2 = plateNo2,
        locationNo1 = locationNo1,
        locationNo2 = locationNo2,
        stationNm1 = "직전 정류장",
        stationNm2 = "두 칸 전 정류장",
        vehId1 = vehId1,
        vehId2 = vehId2,
        remainSeat1 = remainSeat1,
        remainSeat2 = remainSeat2,
        endBus1 = false,
        endBus2 = false,
        firstTime = "05:00",
        lastTime = "23:00",
        flag = "",
        runBusFlag = ""
    )

    // ── 탔어요 ──

    @Test
    fun boardedAddsSettingToTodayExitedIds() {
        val before = GeofenceLogic.ExitedState(date = today, ids = emptySet())
        val after = AlertActionLogic.boarded(before, today, "a1")
        assertEquals(today, after.date)
        assertEquals(setOf("a1"), after.ids)
        assertEquals(setOf("a1"), GeofenceLogic.exitedToday(after, today))
    }

    @Test
    fun boardedBlocksFurtherAlertsToday() {
        val s = setting(id = "a1")
        val exited = AlertActionLogic.boarded(GeofenceLogic.ExitedState(), today, s.id)
        val exitedToday = GeofenceLogic.exitedToday(exited, today)
        // 워커는 이 설정을 오늘 더 이상 알리지 않는다 (위치 조회 없이 exitedIds 만 본다)
        assertTrue(GeofenceLogic.isBlockedByRadius(exitedToday, s.id))
        // 지오펜스 등록 대상에서도 빠져 즉시 해제된다
        val ctx = TimeContext(today = today, dayOfWeek = 3, minuteOfDay = nowMin, holidayRest = false)
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, ctx, exitedIds = exitedToday))
        // 다른 정류장은 영향 없다
        assertFalse(GeofenceLogic.isBlockedByRadius(exitedToday, "other"))
        // 날짜가 바뀌면 자동으로 풀린다
        assertTrue(GeofenceLogic.exitedToday(exited, tomorrow).isEmpty())
        assertFalse(GeofenceLogic.isBlockedByRadius(GeofenceLogic.exitedToday(exited, tomorrow), s.id))
    }

    @Test
    fun boardedPreventsAlertLogicFromFiringAgain() {
        val s = setting(id = "a1")
        // 탔어요 이전: 15분 전 기준에 걸려 알림이 울린다
        val first = AlertLogic.evaluate(JSONObject(), today, true, "v1", s.alertMins, etaMin = 14)
        assertEquals(15, first.fireThreshold)
        // 탔어요 이후: 워커가 먼저 차단하므로 evaluate 를 부르지 않는다 — 같은 조건이어도 다시 울리지 않는다
        val exited = AlertActionLogic.boarded(GeofenceLogic.ExitedState(), today, s.id)
        assertTrue(GeofenceLogic.isBlockedByRadius(GeofenceLogic.exitedToday(exited, today), s.id))
    }

    // ── 다음 버스 ──

    @Test
    fun vehicleKeyPrefersVehIdThenPlateNoThenEtaClock() {
        assertEquals("v:1234", AlertActionLogic.vehicleKey("1234", "경기70바1234", 425))
        assertEquals("p:경기70바1234", AlertActionLogic.vehicleKey("", "경기70바1234", 425))
        assertEquals("t:425", AlertActionLogic.vehicleKey("", "", 425))
        assertEquals("", AlertActionLogic.vehicleKey("", "", -1))
    }

    @Test
    fun skipVehicleStoresVehIdForToday() {
        val key = AlertActionLogic.vehicleKey("v1", "P1", AlertActionLogic.etaClockMinute(nowMin, 8))
        val st = AlertActionLogic.skipVehicle(JSONObject(), today, key)
        assertTrue(AlertActionLogic.skippedToday(st, today).contains("v:v1"))
        assertEquals(setOf("v:v1"), AlertActionLogic.skippedToday(st, today))
    }

    @Test
    fun skippedVehicleIsReplacedBySecondBus() {
        val a = arrival(predict1 = 8, predict2 = 14, vehId1 = "v1", vehId2 = "v2")
        val state = AlertActionLogic.skipVehicle(JSONObject(), today, AlertActionLogic.vehicleKey("v1", "P1", 0))
        val eff = AlertActionLogic.effectiveArrival(state, today, a, nowMin)
        assertNotNull(eff)
        // 2순위(다음 차량)가 1순위 자리로 올라온다
        assertEquals("v2", eff!!.vehId1)
        assertEquals("P2", eff.plateNo1)
        assertEquals(14, eff.predictTime1)
        assertEquals(4, eff.remainSeat1)
        assertEquals(6, eff.locationNo1)
        assertEquals(-1, eff.predictTime2)
        // 다음 차량이 알림 기준(15분) 안에 들어오면 다시 울린다
        val out = AlertLogic.evaluate(JSONObject(), today, true, eff.vehId1, setOf(15, 10), eff.predictTime1)
        assertEquals(15, out.fireThreshold)
    }

    @Test
    fun otherVehIdIsNotSkippedAndAlertsNormally() {
        val state = AlertActionLogic.skipVehicle(JSONObject(), today, "v:v1")
        // 건너뛴 v1 이 지나가고 새 차량 v3 이 1순위로 왔다
        val next = arrival(predict1 = 9, predict2 = 20, vehId1 = "v3", vehId2 = "v4")
        val eff = AlertActionLogic.effectiveArrival(state, today, next, nowMin)
        assertNotNull(eff)
        assertEquals("v3", eff!!.vehId1)
        assertEquals(9, eff.predictTime1)
        assertEquals(20, eff.predictTime2)
        val out = AlertLogic.evaluate(JSONObject(), today, true, eff.vehId1, setOf(15, 10), eff.predictTime1)
        assertEquals(10, out.fireThreshold) // 9분 후 → 15·10분 기준을 한 번에 지나 가장 임박한 10분 기준으로 울린다
    }

    @Test
    fun onlyMatchingVehIdIsSkippedAmongDifferentVehicles() {
        val state = AlertActionLogic.skipVehicle(JSONObject(), today, "v:v1")
        // 같은 자리의 다른 차량 v2 는 스킵 대상이 아니다
        val other = arrival(predict1 = 7, predict2 = 18, vehId1 = "v2", vehId2 = "v3")
        val eff = AlertActionLogic.effectiveArrival(state, today, other, nowMin)
        assertEquals("v2", eff!!.vehId1)
        assertEquals(7, eff.predictTime1)
    }

    @Test
    fun skippedFirstBusWithoutSecondBusDoesNotAlert() {
        val state = AlertActionLogic.skipVehicle(JSONObject(), today, "v:v1")
        val onlyOne = arrival(predict1 = 8, predict2 = -1, vehId1 = "v1", vehId2 = "")
        assertNull(AlertActionLogic.effectiveArrival(state, today, onlyOne, nowMin))
    }

    @Test
    fun bothVehiclesSkippedDoesNotAlert() {
        var state = AlertActionLogic.skipVehicle(JSONObject(), today, "v:v1")
        state = AlertActionLogic.skipVehicle(state, today, "v:v2")
        assertEquals(setOf("v:v1", "v:v2"), AlertActionLogic.skippedToday(state, today))
        val a = arrival(predict1 = 8, predict2 = 14, vehId1 = "v1", vehId2 = "v2")
        assertNull(AlertActionLogic.effectiveArrival(state, today, a, nowMin))
    }

    @Test
    fun skipWorksByPlateNoWhenVehIdIsMissing() {
        // GBIS 가 vehId 를 비워 보내도 plateNo 로 같은 차량을 알아본다
        val state = AlertActionLogic.skipVehicle(JSONObject(), today, AlertActionLogic.vehicleKey("", "경기70바1234", 425))
        val a = arrival(
            predict1 = 8, predict2 = 15,
            vehId1 = "", vehId2 = "v9",
            plateNo1 = "경기70바1234", plateNo2 = "경기70바5678"
        )
        val eff = AlertActionLogic.effectiveArrival(state, today, a, nowMin)
        assertEquals("v9", eff!!.vehId1)
        assertEquals(15, eff.predictTime1)
    }

    @Test
    fun skipWorksByEtaClockWhenVehIdAndPlateNoAreMissing() {
        // 둘 다 비면 예정 도착 시각(07:00 + 5분 = 07:05 → 425분)이 같은 동안 같은 차량으로 본다
        val skipKey = AlertActionLogic.vehicleKey("", "", AlertActionLogic.etaClockMinute(nowMin, 5))
        val state = AlertActionLogic.skipVehicle(JSONObject(), today, skipKey)
        // 1분 뒤: 남은 시간은 4분이지만 도착 예정 시각은 여전히 07:05 라 같은 키
        val later = arrival(predict1 = 4, predict2 = 12, vehId1 = "", vehId2 = "", plateNo1 = "", plateNo2 = "")
        val eff = AlertActionLogic.effectiveArrival(state, today, later, nowMin + 1)
        assertEquals(12, eff!!.predictTime1)
        // 다음 차량의 도착 예정 시각(07:01 + 12분 = 07:13 → 433분)은 다른 키라 스킵되지 않는다
        assertEquals("t:433", AlertActionLogic.vehicleKey("", "", AlertActionLogic.etaClockMinute(nowMin + 1, 12)))
    }

    @Test
    fun skippedVehiclesExpireWhenDateChanges() {
        val state = AlertActionLogic.skipVehicle(JSONObject(), today, "v:v1")
        assertTrue(AlertActionLogic.skippedToday(state, today).contains("v:v1"))
        // 날짜가 바뀌면 스킵 목록은 자동으로 비고, 1순위 차량이 그대로 정상 알림된다
        assertTrue(AlertActionLogic.skippedToday(state, tomorrow).isEmpty())
        val a = arrival(predict1 = 8, predict2 = 14, vehId1 = "v1", vehId2 = "v2")
        val eff = AlertActionLogic.effectiveArrival(state, tomorrow, a, nowMin)
        assertEquals("v1", eff!!.vehId1)
        assertEquals(8, eff.predictTime1)
    }

    @Test
    fun clearExpiredSkipDropsYesterdayOnly() {
        val state = AlertActionLogic.skipVehicle(JSONObject().put("done", today), today, "v:v1")
        // 오늘 것은 그대로 둔다
        assertTrue(state.has(AlertActionLogic.KEY_SKIP_KEYS))
        assertEquals(state.toString(), AlertActionLogic.clearExpiredSkip(state, today).toString())
        // 날짜가 바뀌면 스킵 기록만 지우고 다른 오늘 상태는 남긴다
        val cleaned = AlertActionLogic.clearExpiredSkip(state, tomorrow)
        assertFalse(cleaned.has(AlertActionLogic.KEY_SKIP_KEYS))
        assertFalse(cleaned.has(AlertActionLogic.KEY_SKIP_DATE))
        assertEquals(today, cleaned.optString("done"))
    }

    @Test
    fun nextBusAfterAlertResetsAlertBasisForFollowingVehicle() {
        val s = setting(id = "a1", alertMins = setOf(15, 10))
        // 1순위 v1 이 14분 후 → 15분 기준 알림이 울렸다
        val first = AlertLogic.evaluate(JSONObject(), today, true, "v1", s.alertMins, etaMin = 14)
        assertEquals(15, first.fireThreshold)
        // 사용자가 '다음 버스'를 누르면 같은 state 에 스킵 기록이 붙고, alerted 는 유지된다
        val skipped = AlertActionLogic.skipVehicle(first.state, today, "v:v1")
        // 다음 차량(v2)은 14분 후 → 차량이 바뀌었으므로 alerted 기준이 새로 시작해 다시 15분 알림이 울린다
        val a = arrival(predict1 = 8, predict2 = 14, vehId1 = "v1", vehId2 = "v2")
        val eff = AlertActionLogic.effectiveArrival(skipped, today, a, nowMin)!!
        val second = AlertLogic.evaluate(skipped, today, true, eff.vehId1, s.alertMins, eff.predictTime1)
        assertEquals(15, second.fireThreshold)
        assertEquals("v2", second.state.optString("veh"))
        // 스킵 기록은 evaluate 뒤에도 보존된다 → 다음 주기에도 v1 은 계속 건너뛴다
        assertEquals(setOf("v:v1"), AlertActionLogic.skippedToday(second.state, today))
    }

    // ── 오늘 끄기 ──

    @Test
    fun todayOffAddsToRestingIdsAndBlocksAllAlerts() {
        val s = setting(id = "a1")
        val off = AlertActionLogic.todayOff(JSONObject(), today)
        assertTrue(ScheduleLogic.isRestingToday(off, today))
        val resting = StopSelector.restingIds(listOf(s), today) { if (it == s.id) off else JSONObject() }
        assertEquals(setOf("a1"), resting)
        // AlertLogic 은 오늘 쉼이면 절대 울리지 않는다
        val out = AlertLogic.evaluate(off, today, true, "v1", s.alertMins, etaMin = 1)
        assertNull(out.fireThreshold)
        // 지오펜스 등록 대상에서도 빠진다(즉시 해제)
        val ctx = TimeContext(today = today, dayOfWeek = 3, minuteOfDay = nowMin, holidayRest = false)
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, ctx, restingIds = resting))
        // 다음 날에는 다시 알림이 울린다
        assertFalse(ScheduleLogic.isRestingToday(off, tomorrow))
        val nextDay = AlertLogic.evaluate(off, tomorrow, true, "v1", s.alertMins, etaMin = 1)
        assertEquals(10, nextDay.fireThreshold)
    }

    @Test
    fun todayOffLeavesOtherSettingsAlone() {
        val a = setting(id = "a")
        val b = setting(id = "b")
        val offA = AlertActionLogic.todayOff(JSONObject(), today)
        val resting = StopSelector.restingIds(listOf(a, b), today) { if (it == "a") offA else JSONObject() }
        assertEquals(setOf("a"), resting)
        val outB = AlertLogic.evaluate(JSONObject(), today, true, "v9", b.alertMins, etaMin = 1)
        assertEquals(10, outB.fireThreshold)
    }
}
