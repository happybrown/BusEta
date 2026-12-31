package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.9.0 지오펜싱(GeofencingClient) 전환 검증.
 * - GeofenceLogic: 등록 대상 필터 · 반경 100m 하한 · 최대 100개 상한 · 오늘 이탈 상태(EXIT/ENTER/날짜 만료)
 * - AlertWorker 연동: geofenceActive == true 이면 위치(LocationManager) 조회를 전혀 하지 않고 exitedIds 만 본다
 */
class GeofenceLogicTest {

    private val today = "2027-01-01"
    private val yesterday = "2026-12-31"

    private fun setting(
        id: String = "a1",
        lat: Double = 37.42,
        lng: Double = 126.99,
        enabled: Boolean = true
    ) = BusSetting(
        id = id,
        routeId = "228000393",
        routeNm = "7007-1",
        directionLabel = "판교역 방면",
        stationId = "228001736",
        stationName = "판교역.낙생육교.현대백화점",
        stationLat = lat,
        stationLng = lng,
        days = "2,3,4,5,6",
        startMin = 7 * 60,
        endMin = 9 * 60,
        alertMins = setOf(15, 10),
        enabled = enabled
    )

    // ── 등록 대상 필터 ──

    @Test
    fun eligibleWhenEnabledRadiusOnAndCoordsValid() {
        assertTrue(GeofenceLogic.isEligible(setting(), enabled = true, autoStopByRadius = true))
    }

    @Test
    fun excludedWhenGlobalAlertsOff() {
        assertFalse(GeofenceLogic.isEligible(setting(), enabled = false, autoStopByRadius = true))
    }

    @Test
    fun excludedWhenRadiusAutoStopOff() {
        assertFalse(GeofenceLogic.isEligible(setting(), enabled = true, autoStopByRadius = false))
    }

    @Test
    fun excludedWhenSettingDisabled() {
        assertFalse(GeofenceLogic.isEligible(setting(enabled = false), enabled = true, autoStopByRadius = true))
    }

    @Test
    fun excludedWhenStationHasNoCoordinates() {
        assertFalse(GeofenceLogic.isEligible(setting(lat = 0.0), enabled = true, autoStopByRadius = true))
        assertFalse(GeofenceLogic.isEligible(setting(lng = 0.0), enabled = true, autoStopByRadius = true))
        // 범위 밖 좌표는 Play 서비스가 등록을 거부하므로 대상에서 뺀다
        assertFalse(GeofenceLogic.isEligible(setting(lat = 95.0), enabled = true, autoStopByRadius = true))
        assertFalse(GeofenceLogic.isEligible(setting(lng = 200.0), enabled = true, autoStopByRadius = true))
    }

    @Test
    fun eligibleSettingsKeepsOnlyTargetsInOrder() {
        val list = listOf(
            setting(id = "off", enabled = false),
            setting(id = "nocoord", lat = 0.0, lng = 0.0),
            setting(id = "a"),
            setting(id = "b")
        )
        val picked = GeofenceLogic.eligibleSettings(list, enabled = true, autoStopByRadius = true)
        assertEquals(listOf("a", "b"), picked.map { it.id })
        // 반경 자동 끄기가 꺼져 있거나 알림 전체가 꺼져 있으면 아무것도 등록하지 않는다
        assertTrue(GeofenceLogic.eligibleSettings(list, enabled = true, autoStopByRadius = false).isEmpty())
        assertTrue(GeofenceLogic.eligibleSettings(list, enabled = false, autoStopByRadius = true).isEmpty())
    }

    // ── 반경 100m 하한 클램프 ──

    @Test
    fun radiusIsClampedToAtLeast100m() {
        assertEquals(100f, GeofenceLogic.safeRadius(0), 0f)
        assertEquals(100f, GeofenceLogic.safeRadius(50), 0f)
        assertEquals(100f, GeofenceLogic.safeRadius(100), 0f)
        // 100m 보다 크면 그대로 쓴다
        assertEquals(300f, GeofenceLogic.safeRadius(300), 0f)
        assertEquals(2000f, GeofenceLogic.safeRadius(2000), 0f)
    }

    // ── 최대 100개 상한 ──

    @Test
    fun eligibleSettingsAreCappedAt100() {
        val many = (1..120).map { setting(id = "s$it") }
        val picked = GeofenceLogic.eligibleSettings(many, enabled = true, autoStopByRadius = true)
        assertEquals(100, picked.size)
        // 앞에서부터 100개를 그대로 유지한다
        assertEquals("s1", picked.first().id)
        assertEquals("s100", picked.last().id)
    }

    @Test
    fun eligibleSettingsUnderCapKeepsAll() {
        val some = (1..30).map { setting(id = "s$it") }
        assertEquals(30, GeofenceLogic.eligibleSettings(some, true, true).size)
    }

    // ── requestId 접두어 ──

    @Test
    fun requestIdUsesBusetaPrefixAndRoundTrips() {
        val id = "3f6c1c1e-1111-2222-3333-444455556666"
        val req = GeofenceLogic.requestId(id)
        assertTrue(req.startsWith("buseta:"))
        assertEquals(id, GeofenceLogic.settingIdFrom(req))
    }

    @Test
    fun settingIdFromRejectsForeignOrBlankRequestIds() {
        assertNull(GeofenceLogic.settingIdFrom(null))
        assertNull(GeofenceLogic.settingIdFrom(""))
        assertNull(GeofenceLogic.settingIdFrom("buseta:"))
        assertNull(GeofenceLogic.settingIdFrom("other:abc"))
    }

    // ── 오늘 이탈 상태: EXIT / ENTER / 날짜 만료 ──

    @Test
    fun exitAddsSettingToTodayExitedIds() {
        val before = GeofenceLogic.ExitedState(date = today, ids = emptySet())
        val after = GeofenceLogic.applyEvent(before, today, "a1", GeofenceLogic.Transition.EXIT)
        assertEquals(today, after.date)
        assertEquals(setOf("a1"), after.ids)
        assertEquals(setOf("a1"), GeofenceLogic.exitedToday(after, today))
    }

    @Test
    fun exitIsIdempotentForSameSetting() {
        val s1 = GeofenceLogic.applyEvent(GeofenceLogic.ExitedState(today, emptySet()), today, "a1", GeofenceLogic.Transition.EXIT)
        val s2 = GeofenceLogic.applyEvent(s1, today, "a1", GeofenceLogic.Transition.EXIT)
        assertEquals(setOf("a1"), s2.ids)
    }

    @Test
    fun enterRemovesSettingFromExitedIds() {
        val exited = GeofenceLogic.ExitedState(today, setOf("a1", "b2"))
        val after = GeofenceLogic.applyEvent(exited, today, "a1", GeofenceLogic.Transition.ENTER)
        assertEquals(setOf("b2"), after.ids)
        // 들어온 정류장은 더 이상 이탈이 아니다
        assertFalse("a1" in GeofenceLogic.exitedToday(after, today))
    }

    @Test
    fun enterOnNonExitedSettingChangesNothing() {
        val exited = GeofenceLogic.ExitedState(today, setOf("a1"))
        val after = GeofenceLogic.applyEvent(exited, today, "zz", GeofenceLogic.Transition.ENTER)
        assertEquals(setOf("a1"), after.ids)
    }

    @Test
    fun exitedIdsExpireWhenDateChanges() {
        // 어제 저장한 이탈 상태는 오늘 아무 효력이 없다
        val stale = GeofenceLogic.ExitedState(yesterday, setOf("a1"))
        assertTrue(GeofenceLogic.exitedToday(stale, today).isEmpty())

        // 날짜가 바뀐 뒤 첫 이벤트(EXIT)는 지난 상태를 버리고 오늘 것만 남긴다
        val after = GeofenceLogic.applyEvent(stale, today, "b2", GeofenceLogic.Transition.EXIT)
        assertEquals(today, after.date)
        assertEquals(setOf("b2"), after.ids)
    }

    @Test
    fun exitedIdsExpireWhenDateChangesEvenForEnter() {
        val stale = GeofenceLogic.ExitedState(yesterday, setOf("a1"))
        val after = GeofenceLogic.applyEvent(stale, today, "a1", GeofenceLogic.Transition.ENTER)
        assertEquals(today, after.date)
        assertTrue(after.ids.isEmpty())
    }

    // ── AlertWorker 연동: geofenceActive 이면 위치를 묻지 않는다 ──

    @Test
    fun geofenceActiveBlocksExitedSettingWithoutPolling() {
        var polls = 0
        val blocked = GeofenceLogic.isBlockedByRadius(
            geofenceActive = true,
            exitedToday = setOf("a1"),
            settingId = "a1",
            poll = { polls += 1; true }
        )
        assertTrue(blocked)
        assertEquals(0, polls)
    }

    @Test
    fun geofenceActiveAllowsInsideSettingWithoutPolling() {
        var polls = 0
        val blocked = GeofenceLogic.isBlockedByRadius(
            geofenceActive = true,
            exitedToday = setOf("b2"),
            settingId = "a1",
            poll = { polls += 1; true }
        )
        assertFalse(blocked)
        assertEquals(0, polls)
    }

    @Test
    fun geofenceInactiveFallsBackToPolling() {
        var polls = 0
        val blocked = GeofenceLogic.isBlockedByRadius(
            geofenceActive = false,
            exitedToday = setOf("a1"), // 지오펜스가 꺼져 있으면 이탈 상태는 보지 않는다
            settingId = "b2",
            poll = { polls += 1; true }
        )
        assertTrue(blocked)
        assertEquals(1, polls)

        val allowed = GeofenceLogic.isBlockedByRadius(
            geofenceActive = false,
            exitedToday = emptySet(),
            settingId = "b2",
            poll = { polls += 1; false }
        )
        assertFalse(allowed)
        assertEquals(2, polls)
    }

    /**
     * AlertWorker 의 한 주기 루프와 같은 순서(조건 확인 → 반경 차단 판정)를 그대로 흉내 낸다.
     * poll 은 LocationManager 조회(freshLoc.get)에 해당한다.
     */
    private fun runWorkerLoop(
        settings: List<BusSetting>,
        geofenceActive: Boolean,
        exitedToday: Set<String>,
        locationOff: Boolean,
        holidayRest: Boolean,
        restingToday: Boolean,
        dayOfWeek: Int,
        minuteOfDay: Int,
        farCheck: (BusSetting) -> Boolean
    ): Pair<Int, List<String>> {
        var locationCalls = 0
        val alerted = ArrayList<String>()
        for (s in settings) {
            if (!s.enabled) continue
            val inWin = !holidayRest && ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, dayOfWeek, minuteOfDay)
            if (!inWin) continue
            if (restingToday) continue
            if (LocationGate.needsRadiusCheck(locationOff, holidayRest, restingToday, s, dayOfWeek, minuteOfDay)) {
                val blocked = GeofenceLogic.isBlockedByRadius(
                    geofenceActive = geofenceActive,
                    exitedToday = exitedToday,
                    settingId = s.id,
                    poll = { locationCalls += 1; farCheck(s) }
                )
                if (blocked) continue
            }
            alerted.add(s.id)
        }
        return locationCalls to alerted
    }

    @Test
    fun workerWithGeofenceActiveNeverTouchesLocationManager() {
        val a = setting(id = "a")
        val b = setting(id = "b")
        // 화요일 07:30, 두 설정 모두 시간대 안. a 는 반경 밖(이탈), b 는 반경 안
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(a, b),
            geofenceActive = true,
            exitedToday = setOf("a"),
            locationOff = true,
            holidayRest = false,
            restingToday = false,
            dayOfWeek = 3,
            minuteOfDay = 7 * 60 + 30,
            farCheck = { true }
        )
        assertEquals(0, calls)            // geofenceActive 이면 위치 조회를 전혀 하지 않는다
        assertEquals(listOf("b"), alerted) // 이탈한 a 만 건너뛴다
    }

    @Test
    fun workerWithGeofenceActiveStillAlertsWhenNoneExited() {
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(setting(id = "a"), setting(id = "b")),
            geofenceActive = true,
            exitedToday = emptySet(),
            locationOff = true,
            holidayRest = false,
            restingToday = false,
            dayOfWeek = 3,
            minuteOfDay = 7 * 60 + 30,
            farCheck = { true }
        )
        assertEquals(0, calls)
        assertEquals(listOf("a", "b"), alerted)
    }

    @Test
    fun workerFallsBackToPollingWhenGeofenceUnavailable() {
        val a = setting(id = "a")
        val b = setting(id = "b")
        // geofenceActive = false → 예전처럼 위치를 한 번 묻고, 반경 밖인 a 만 건너뛴다
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(a, b),
            geofenceActive = false,
            exitedToday = setOf("a"),
            locationOff = true,
            holidayRest = false,
            restingToday = false,
            dayOfWeek = 3,
            minuteOfDay = 7 * 60 + 30,
            farCheck = { s -> s.id == "a" }
        )
        assertTrue(calls > 0)
        assertEquals(listOf("b"), alerted)
    }

    @Test
    fun workerWithGeofenceActiveMakesNoLocationCallOutsideWindow() {
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(setting(id = "a")),
            geofenceActive = true,
            exitedToday = setOf("a"),
            locationOff = true,
            holidayRest = false,
            restingToday = false,
            dayOfWeek = 3,
            minuteOfDay = 6 * 60, // 07:00 시작 전
            farCheck = { true }
        )
        assertEquals(0, calls)
        assertTrue(alerted.isEmpty())
    }
}
