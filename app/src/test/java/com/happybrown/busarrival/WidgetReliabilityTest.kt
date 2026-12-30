package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class WidgetReliabilityTest {

    private fun setting(
        id: String = "s1",
        routeNm: String = "7007-1",
        lat: Double = 37.42,
        lng: Double = 127.00,
        pinned: Boolean = false,
        enabled: Boolean = true
    ) = BusSetting(
        id = id, routeId = "R1", routeNm = routeNm, directionLabel = "강남 방면",
        stationId = "ST1", stationName = "과천역", stationLat = lat, stationLng = lng,
        days = "2,3,4,5,6", startMin = 420, endMin = 540, alertMins = setOf(20, 15),
        enabled = enabled, pinned = pinned, routeTypeCd = "14"
    )

    private fun arrival(
        eta: Int = 7,
        seat: Int = 12,
        flag: String = "RUN",
        runBusFlag: String = "1",
        locNo: Int = 3,
        stationNm: String = "과천시청",
        next2: Int = 23
    ) = Arrival(
        routeId = "R1", routeNm = "7007-1", routeDestName = "강남역",
        predictTime1 = eta, predictTime2 = next2, plateNo1 = "경기74바1234", plateNo2 = "",
        locationNo1 = locNo, locationNo2 = 8, stationNm1 = stationNm, stationNm2 = "다음역",
        vehId1 = "V1", vehId2 = "V2", remainSeat1 = seat, remainSeat2 = 4,
        endBus1 = false, endBus2 = false, firstTime = "05:00", lastTime = "23:50",
        flag = flag, runBusFlag = runBusFlag, routeTypeCd = "14"
    )

    // ── W2: 실패·PASS 에도 마지막 정상값과 성공 시각을 유지 ──

    @Test
    fun runFetchStoresCurrentAndLastGood() {
        val s = setting()
        val snap = WidgetSnapshot.fromFetch(null, s, arrival(eta = 7, seat = 12), 1000L)
        assertEquals(7, snap.etaMin)
        assertEquals(12, snap.remainSeat1)
        assertEquals("RUN", snap.status)
        assertEquals("", snap.error)
        assertEquals(1000L, snap.updatedAt)
        assertEquals(1000L, snap.lastAttemptAt)
        assertEquals(7, snap.lastGoodEtaMin)
        assertEquals(12, snap.lastGoodRemainSeat1)
        assertEquals(1000L, snap.lastGoodAt)
        assertFalse(snap.refreshing)
    }

    @Test
    fun transientErrorKeepsLastGoodAndLastSuccessTime() {
        val s = setting()
        val ok = WidgetSnapshot.fromFetch(null, s, arrival(eta = 5, seat = 8), 1000L)
        val failed = WidgetSnapshot.fromFetch(ok, s, null, 4000L, "도착 정보를 불러오지 못했어요")

        assertEquals(-1, failed.etaMin)
        assertEquals("도착 정보를 불러오지 못했어요", failed.error)
        // updatedAt 은 마지막 성공 시각 그대로, 시도 시각만 갱신
        assertEquals(1000L, failed.updatedAt)
        assertEquals(4000L, failed.lastAttemptAt)
        // 마지막 정상값 보존
        assertEquals(5, failed.lastGoodEtaMin)
        assertEquals(8, failed.lastGoodRemainSeat1)
        assertEquals(1000L, failed.lastGoodAt)
        assertEquals(3, failed.lastGoodLocationNo1)
        assertEquals("과천시청", failed.lastGoodStationNm1)
        assertEquals(23, failed.lastGoodNextMin2)
        assertFalse(failed.refreshing)
    }

    @Test
    fun passKeepsLastGoodAndRecordsStatus() {
        val s = setting()
        val ok = WidgetSnapshot.fromFetch(null, s, arrival(eta = 3, seat = 2), 1000L)
        val pass = WidgetSnapshot.fromFetch(ok, s, arrival(eta = -1, seat = -1, flag = "PASS"), 5000L)

        assertEquals(-1, pass.etaMin)
        assertEquals("PASS", pass.status)
        assertEquals("", pass.error)
        // PASS 응답도 정상 수신이라 updatedAt 은 갱신되지만, 마지막 도착 예정값과 시각은 유지된다
        assertEquals(5000L, pass.updatedAt)
        assertEquals(3, pass.lastGoodEtaMin)
        assertEquals(2, pass.lastGoodRemainSeat1)
        assertEquals(1000L, pass.lastGoodAt)
    }

    @Test
    fun stopAndWaitWithoutPriorDataAreStatusNotError() {
        val s = setting()
        val stop = WidgetSnapshot.fromFetch(null, s, arrival(eta = -1, seat = -1, flag = "STOP"), 10L)
        assertEquals("STOP", stop.status)
        assertEquals("", stop.error)
        assertEquals(-1, stop.lastGoodEtaMin)

        val wait = WidgetSnapshot.fromFetch(null, s, arrival(eta = -1, seat = -1, flag = "WAIT"), 10L)
        assertEquals("WAIT", wait.status)
        assertEquals("", wait.error)
    }

    @Test
    fun differentSettingDoesNotCarryLastGood() {
        val a = setting(id = "s1")
        val b = setting(id = "s2", routeNm = "102")
        val prev = WidgetSnapshot.fromFetch(null, a, arrival(eta = 5, seat = 8), 1000L)
        val error = WidgetSnapshot.fromFetch(prev, b, null, 2000L, "도착 정보를 불러오지 못했어요")
        assertEquals(-1, error.lastGoodEtaMin)
        assertEquals(0L, error.updatedAt)
        assertEquals("s2", error.settingId)
    }

    @Test
    fun startRefreshingKeepsPreviousValues() {
        val s = setting()
        val ok = WidgetSnapshot.fromFetch(null, s, arrival(eta = 4, seat = 9), 1000L)
        val refreshing = WidgetSnapshot.startRefreshing(ok, 2500L)
        assertTrue(refreshing!!.refreshing)
        assertEquals(4, refreshing.etaMin)
        assertEquals(9, refreshing.remainSeat1)
        assertEquals(1000L, refreshing.updatedAt)
        assertEquals(2500L, refreshing.lastAttemptAt)
        assertNull(WidgetSnapshot.startRefreshing(null, 2500L))
    }

    @Test
    fun fromErrorPreservesLastGood() {
        val s = setting()
        val ok = WidgetSnapshot.fromFetch(null, s, arrival(eta = 6, seat = 10), 1000L)
        val far = WidgetSnapshot.fromError(ok, s, 3000L, "정류장 반경 밖에 있어요")
        assertEquals("정류장 반경 밖에 있어요", far.error)
        assertEquals(6, far.lastGoodEtaMin)
        assertEquals(1000L, far.updatedAt)
        assertEquals(3000L, far.lastAttemptAt)
    }

    // ── W4: 위젯 정류장 선택 우선순위 (v0.6.4 시간대 밖일 때의 폴백) ──

    @Test
    fun pickFallsBackToPinnedThenNearestThenFirstOutsideWindows() {
        // 목요일 낮 12시 — 어떤 설정의 시간대(07~09)에도 들지 않는 시각
        val noon = StopSelector.nowContext(
            Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 31, 12, 0, 0) }, false
        )
        val near = setting(id = "near", lat = 37.4201, lng = 127.0001)
        val far = setting(id = "far", lat = 37.50, lng = 127.10)
        val lastHero = setting(id = "hero", lat = 37.45, lng = 127.05)
        val pinned = setting(id = "pin", lat = 37.49, lng = 127.09, pinned = true)
        val loc = 37.42 to 127.00

        // 시간대 밖: 고정(★) → 가까운 곳 → 첫 켜진 설정
        assertEquals("pin", StopSelector.pick(listOf(near, lastHero, far, pinned), loc, noon, lastHeroId = "hero")?.id)
        assertEquals("near", StopSelector.pick(listOf(near, lastHero, far), loc, noon, lastHeroId = "hero")?.id)
        assertEquals("near", StopSelector.pick(listOf(near, far), loc, noon)?.id)
        // 위치를 모르면 lastHero 가 있으면 그 설정, 없으면 첫 켜진 설정
        assertEquals("hero", StopSelector.pick(listOf(near, lastHero, far), null, noon, lastHeroId = "hero")?.id)
        assertEquals("near", StopSelector.pick(listOf(near, far), null, noon, lastHeroId = "")?.id)
        // 꺼진 설정은 고정·히어로보다 켜진 설정을 우선, 켜진 것이 없으면 첫 설정
        val offPinned = setting(id = "offPin", pinned = true, enabled = false)
        assertEquals("near", StopSelector.pick(listOf(offPinned, near), loc, noon, lastHeroId = "offPin")?.id)
        assertEquals("offPin", StopSelector.pick(listOf(offPinned), null, noon)?.id)
        assertNull(StopSelector.pick(emptyList(), loc, noon))
    }

    // ── P0-4: 요청 순번(가장 최신 응답만 반영) ──

    @Test
    fun requestGuardAcceptsOnlyLatestToken() {
        val guard = RequestGuard()
        val first = guard.next()
        assertTrue(guard.isLatest(first))
        val second = guard.next()
        assertFalse(guard.isLatest(first))
        assertTrue(guard.isLatest(second))
        // 무효화(정류장 변경 등)하면 진행 중이던 요청도 더 이상 최신이 아니다
        guard.invalidate()
        assertFalse(guard.isLatest(second))
        val third = guard.next()
        assertTrue(guard.isLatest(third))
        assertFalse(guard.isLatest(second))
    }
}
