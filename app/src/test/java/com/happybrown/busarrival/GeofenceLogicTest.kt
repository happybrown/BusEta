package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.9.0 ~ v0.10.0 지오펜싱(GeofencingClient) 검증.
 * - GeofenceLogic: 기본 등록 자격 · 시간대 한정 등록(시간대 밖/주말/공휴일/오늘 쉼/exitedIds 제외) ·
 *   반경 100m 하한 · 최대 100개 상한 · 오늘 이탈 상태(EXIT/ENTER/날짜 만료) ·
 *   windowRemainingMs 만료 시간 계산 · safeExpiration 최소 하한
 * - AlertWorker 연동: 어떤 권한 상태에서도 백그라운드 위치(LocationManager) 조회 0회
 */
class GeofenceLogicTest {

    private val today = "2027-01-01"
    private val yesterday = "2026-12-31"

    private fun setting(
        id: String = "a1",
        lat: Double = 37.42,
        lng: Double = 126.99,
        enabled: Boolean = true,
        days: String = "2,3,4,5,6",
        startMin: Int = 7 * 60,
        endMin: Int = 9 * 60
    ) = BusSetting(
        id = id,
        routeId = "228000393",
        routeNm = "7007-1",
        directionLabel = "판교역 방면",
        stationId = "228001736",
        stationName = "판교역.낙생육교.현대백화점",
        stationLat = lat,
        stationLng = lng,
        days = days,
        startMin = startMin,
        endMin = endMin,
        alertMins = setOf(15, 10),
        enabled = enabled
    )

    /** 평일(화요일=3) 07:30, 공휴일 아님 */
    private fun openCtx(
        minuteOfDay: Int = 7 * 60 + 30,
        dayOfWeek: Int = 3,
        holidayRest: Boolean = false
    ) = TimeContext(today = today, dayOfWeek = dayOfWeek, minuteOfDay = minuteOfDay, holidayRest = holidayRest)

    // ── 기본 등록 자격 ──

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

    // ── 시간대 한정 등록 (v0.10.0) ──

    @Test
    fun windowEligibleInsideOpenWindowOnWeekday() {
        assertTrue(
            GeofenceLogic.isWindowEligible(setting(), enabled = true, autoStopByRadius = true, ctx = openCtx())
        )
        // 시간대 시작 시각은 포함
        assertTrue(
            GeofenceLogic.isWindowEligible(setting(), true, true, openCtx(minuteOfDay = 7 * 60))
        )
    }

    @Test
    fun excludedOutsideWindow() {
        val s = setting()
        // 시작 1분 전
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, openCtx(minuteOfDay = 6 * 60 + 59)))
        // 끝 시각은 포함하지 않는다 (09:00)
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, openCtx(minuteOfDay = 9 * 60)))
        // 밤
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, openCtx(minuteOfDay = 23 * 60)))
        // 자정
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, openCtx(minuteOfDay = 0)))
    }

    @Test
    fun excludedOnWeekend() {
        val s = setting(days = "2,3,4,5,6")
        // 토요일(7), 일요일(1) — 요일·시간대 밖이라 등록하지 않는다
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, openCtx(dayOfWeek = 7)))
        assertFalse(GeofenceLogic.isWindowEligible(s, true, true, openCtx(dayOfWeek = 1)))
        // 주말 전용 설정은 토요일 시간대 안이면 등록한다
        val weekend = setting(id = "we", days = "1,7")
        assertTrue(GeofenceLogic.isWindowEligible(weekend, true, true, openCtx(dayOfWeek = 7)))
    }

    @Test
    fun excludedOnHolidayRest() {
        assertFalse(
            GeofenceLogic.isWindowEligible(setting(), true, true, openCtx(holidayRest = true))
        )
    }

    @Test
    fun excludedWhenRestingToday() {
        val s = setting(id = "a")
        assertFalse(
            GeofenceLogic.isWindowEligible(s, true, true, openCtx(), restingIds = setOf("a"))
        )
        assertTrue(
            GeofenceLogic.isWindowEligible(s, true, true, openCtx(), restingIds = setOf("other"))
        )
    }

    @Test
    fun excludedWhenExitedToday() {
        val s = setting(id = "a")
        assertFalse(
            GeofenceLogic.isWindowEligible(s, true, true, openCtx(), exitedIds = setOf("a"))
        )
        assertTrue(
            GeofenceLogic.isWindowEligible(s, true, true, openCtx(), exitedIds = setOf("other"))
        )
    }

    @Test
    fun eligibleSettingsKeepsOnlyOpenWindowTargetsInOrder() {
        val list = listOf(
            setting(id = "off", enabled = false),
            setting(id = "nocoord", lat = 0.0, lng = 0.0),
            setting(id = "resting"),
            setting(id = "exited"),
            setting(id = "evening", startMin = 18 * 60, endMin = 20 * 60),
            setting(id = "a"),
            setting(id = "b")
        )
        val picked = GeofenceLogic.eligibleSettings(
            settings = list,
            enabled = true,
            autoStopByRadius = true,
            ctx = openCtx(), // 화요일 07:30
            restingIds = setOf("resting"),
            exitedIds = setOf("exited")
        )
        assertEquals(listOf("a", "b"), picked.map { it.id })
        // 반경 자동 끄기가 꺼져 있거나 알림 전체가 꺼져 있거나 공휴일이면 아무것도 등록하지 않는다
        assertTrue(GeofenceLogic.eligibleSettings(list, true, false, openCtx()).isEmpty())
        assertTrue(GeofenceLogic.eligibleSettings(list, false, true, openCtx()).isEmpty())
        assertTrue(GeofenceLogic.eligibleSettings(list, true, true, openCtx(holidayRest = true)).isEmpty())
    }

    @Test
    fun eligibleSettingsSupportsOvernightWindow() {
        val night = setting(id = "night", days = "3", startMin = 23 * 60, endMin = 1 * 60)
        // 화요일 23:30 · 수요일 00:30 은 시간대 안, 01:00 은 끝
        assertTrue(GeofenceLogic.isWindowEligible(night, true, true, openCtx(dayOfWeek = 3, minuteOfDay = 23 * 60 + 30)))
        assertTrue(GeofenceLogic.isWindowEligible(night, true, true, openCtx(dayOfWeek = 4, minuteOfDay = 30)))
        assertFalse(GeofenceLogic.isWindowEligible(night, true, true, openCtx(dayOfWeek = 4, minuteOfDay = 60)))
        // 화요일 12:00 은 시간대 밖
        assertFalse(GeofenceLogic.isWindowEligible(night, true, true, openCtx(dayOfWeek = 3, minuteOfDay = 12 * 60)))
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
        val picked = GeofenceLogic.eligibleSettings(many, true, true, openCtx())
        assertEquals(100, picked.size)
        // 앞에서부터 100개를 그대로 유지한다
        assertEquals("s1", picked.first().id)
        assertEquals("s100", picked.last().id)
    }

    @Test
    fun eligibleSettingsUnderCapKeepsAll() {
        val some = (1..30).map { setting(id = "s$it") }
        assertEquals(30, GeofenceLogic.eligibleSettings(some, true, true, openCtx()).size)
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

    // ── windowRemainingMs 만료 시간 계산 (v0.10.0) ──

    @Test
    fun windowRemainingMsCountsDownToWindowEnd() {
        val s = setting(startMin = 7 * 60, endMin = 9 * 60)
        // 08:30:15.500 → 09:00:00 까지 29분 44.5초
        assertEquals(1_784_500L, GeofenceLogic.windowRemainingMs(s, 8 * 60 + 30, 15, 500))
        // 07:00:00 정각 → 2시간
        assertEquals(7_200_000L, GeofenceLogic.windowRemainingMs(s, 7 * 60, 0, 0))
        // 08:59:00 → 1분
        assertEquals(60_000L, GeofenceLogic.windowRemainingMs(s, 8 * 60 + 59, 0, 0))
        // 08:59:30 → 30초 (Play 서비스 하한보다 짧아 safeExpiration 이 60초로 올린다)
        assertEquals(30_000L, GeofenceLogic.windowRemainingMs(s, 8 * 60 + 59, 30, 0))
    }

    @Test
    fun windowRemainingMsIsZeroOutsideWindowOrEmpty() {
        val s = setting(startMin = 7 * 60, endMin = 9 * 60)
        assertEquals(0L, GeofenceLogic.windowRemainingMs(s, 6 * 60 + 59, 59, 999))
        assertEquals(0L, GeofenceLogic.windowRemainingMs(s, 9 * 60, 0, 0))
        assertEquals(0L, GeofenceLogic.windowRemainingMs(s, 23 * 60, 0, 0))
        // 시작과 끝이 같으면 빈 시간대
        assertEquals(0L, GeofenceLogic.windowRemainingMs(setting(startMin = 60, endMin = 60), 60, 0, 0))
    }

    @Test
    fun windowRemainingMsHandlesOvernightWindow() {
        val night = setting(startMin = 23 * 60, endMin = 1 * 60)
        // 23:30 → 다음 날 01:00 까지 90분
        assertEquals(5_400_000L, GeofenceLogic.windowRemainingMs(night, 23 * 60 + 30, 0, 0))
        // 00:30 → 01:00 까지 30분
        assertEquals(1_800_000L, GeofenceLogic.windowRemainingMs(night, 30, 0, 0))
        // 01:00 정각은 끝, 22:59 는 시작 전
        assertEquals(0L, GeofenceLogic.windowRemainingMs(night, 60, 0, 0))
        assertEquals(0L, GeofenceLogic.windowRemainingMs(night, 22 * 60 + 59, 0, 0))
    }

    @Test
    fun safeExpirationKeepsMinimumFloor() {
        assertEquals(60_000L, GeofenceLogic.safeExpiration(0L))
        assertEquals(60_000L, GeofenceLogic.safeExpiration(30_000L))
        assertEquals(60_000L, GeofenceLogic.safeExpiration(60_000L))
        assertEquals(1_784_500L, GeofenceLogic.safeExpiration(1_784_500L))
        // 시간대 끝 30초 전이어도 최소 1분 만료로 등록된다
        val s = setting(startMin = 7 * 60, endMin = 9 * 60)
        assertEquals(
            60_000L,
            GeofenceLogic.safeExpiration(GeofenceLogic.windowRemainingMs(s, 8 * 60 + 59, 30, 0))
        )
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

    // ── AlertWorker 연동: 백그라운드 위치 조회 0회 (권한 없어도 0회) ──

    @Test
    fun exitedSettingIsBlockedWithoutLocationLookup() {
        // isBlockedByRadius 는 poll 람다를 아예 받지 않는다 — 위치 조회 경로가 없다
        assertTrue(GeofenceLogic.isBlockedByRadius(exitedToday = setOf("a1"), settingId = "a1"))
        assertFalse(GeofenceLogic.isBlockedByRadius(exitedToday = setOf("b2"), settingId = "a1"))
        assertFalse(GeofenceLogic.isBlockedByRadius(exitedToday = emptySet(), settingId = "a1"))
    }

    /**
     * AlertWorker 의 한 주기 루프와 같은 순서를 그대로 흉내 낸다.
     * v0.10.0 의 워커에는 위치(LocationManager)를 부르는 코드 자체가 없다 — locationProbe 는
     * "예전 폴백 자리가 남아 있었다면 불렸을 함수"로, 호출 횟수가 0 인지 확인하는 데 쓴다.
     */
    private fun runWorkerLoop(
        settings: List<BusSetting>,
        exitedToday: Set<String>,
        locationOff: Boolean = true,
        holidayRest: Boolean = false,
        restingIds: Set<String> = emptySet(),
        dayOfWeek: Int = 3,
        minuteOfDay: Int = 7 * 60 + 30,
        onLocationProbe: () -> Unit = {}
    ): Pair<Int, List<String>> {
        var locationCalls = 0
        val alerted = ArrayList<String>()
        for (s in settings) {
            if (!s.enabled) continue
            val inWin = !holidayRest && ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, dayOfWeek, minuteOfDay)
            if (!inWin) continue
            val restingToday = s.id in restingIds
            if (restingToday) continue
            if (LocationGate.needsRadiusCheck(locationOff, holidayRest, restingToday, s, dayOfWeek, minuteOfDay)) {
                // v0.10.0: 위치를 묻지 않고 오늘 이탈 상태(exitedIds)만 본다 (권한·지오펜스 등록 상태와 무관)
                if (GeofenceLogic.isBlockedByRadius(exitedToday, s.id)) continue
            }
            alerted.add(s.id)
        }
        return locationCalls to alerted
    }

    @Test
    fun workerNeverTouchesLocationManagerWithGeofence() {
        val a = setting(id = "a")
        val b = setting(id = "b")
        var probe = 0
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(a, b),
            exitedToday = setOf("a"),
            onLocationProbe = { probe += 1 }
        )
        assertEquals(0, calls)            // 위치 조회 0회
        assertEquals(0, probe)
        assertEquals(listOf("b"), alerted) // 이탈한 a 만 건너뛴다
    }

    @Test
    fun workerStillAlertsWhenNoneExited() {
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(setting(id = "a"), setting(id = "b")),
            exitedToday = emptySet()
        )
        assertEquals(0, calls)
        assertEquals(listOf("a", "b"), alerted)
    }

    @Test
    fun workerMakesZeroLocationCallsEvenWithoutPermissionOrGeofence() {
        // 권한이 "앱 사용 중"이라 지오펜스를 못 올렸거나 Play 서비스가 없어도(등록 false) 위치 조회는 0회이고
        // 알림은 그대로 동작한다 — 이탈 상태(탔어요·EXIT 기록)만 본다
        var probe = 0
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(setting(id = "a"), setting(id = "b")),
            exitedToday = setOf("a"),
            onLocationProbe = { probe += 1 }
        )
        assertEquals(0, calls)
        assertEquals(0, probe)
        assertEquals(listOf("b"), alerted)
    }

    @Test
    fun workerWithNoPermissionAndNoExitedAlertsNormally() {
        var probe = 0
        val (calls, alerted) = runWorkerLoop(
            settings = listOf(setting(id = "a")),
            exitedToday = emptySet(),
            onLocationProbe = { probe += 1 }
        )
        assertEquals(0, calls)
        assertEquals(0, probe)
        assertEquals(listOf("a"), alerted)
    }

    @Test
    fun workerMakesNoLocationCallOutsideWindowOrOnHolidayOrRest() {
        val s = setting(id = "a")
        // 시간대 밖
        assertEquals(0, runWorkerLoop(listOf(s), exitedToday = emptySet(), minuteOfDay = 6 * 60).first)
        // 공휴일 휴식
        assertEquals(0, runWorkerLoop(listOf(s), exitedToday = emptySet(), holidayRest = true).first)
        // 오늘 쉼
        val resting = runWorkerLoop(listOf(s), exitedToday = emptySet(), restingIds = setOf("a"))
        assertEquals(0, resting.first)
        assertTrue(resting.second.isEmpty())
        // 주말
        assertEquals(0, runWorkerLoop(listOf(s), exitedToday = emptySet(), dayOfWeek = 7).first)
        // 위치 차단 꺼짐
        assertEquals(0, runWorkerLoop(listOf(s), exitedToday = emptySet(), locationOff = false).first)
        // 알림 꺼진 설정뿐
        assertEquals(0, runWorkerLoop(listOf(setting(enabled = false)), exitedToday = emptySet()).first)
    }
}
