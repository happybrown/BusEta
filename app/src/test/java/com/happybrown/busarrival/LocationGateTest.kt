package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 백그라운드 위치 조회 최소화 검증.
 * - Loc.cached: SharedPreferences 에 저장해 둔 마지막 위치만 계산한다 (LocationManager 를 쓰지 않는 순수 함수).
 * - LocationGate: 어떤 설정이 지금 반경 판정을 필요로 하는지.
 * - LazyLoc: 한 주기(실행) 안에서 위치 조회가 최대 한 번만 일어나는지.
 */
class LocationGateTest {

    private val now = 1_800_000_000_000L

    private fun setting(
        id: String = "a1",
        days: String = "2,3,4,5,6",
        startMin: Int = 7 * 60,
        endMin: Int = 9 * 60,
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
        days = days,
        startMin = startMin,
        endMin = endMin,
        alertMins = setOf(15, 10),
        enabled = enabled
    )

    // ── Loc.cached: 저장해 둔 위치만 읽는다 ──

    @Test
    fun cachedFreshWithinMaxAge() {
        assertEquals(
            37.42 to 126.99,
            Loc.cached(37.42, 126.99, now - 60_000, now, Loc.CACHED_MAX_AGE_MS)
        )
        // 경계: 정확히 maxAgeMs 지난 값도 신선으로 본다 (<=)
        assertEquals(
            37.42 to 126.99,
            Loc.cached(37.42, 126.99, now - Loc.CACHED_MAX_AGE_MS, now, Loc.CACHED_MAX_AGE_MS)
        )
    }

    @Test
    fun cachedStaleBeyondMaxAge() {
        assertNull(Loc.cached(37.42, 126.99, now - Loc.CACHED_MAX_AGE_MS - 1, now, Loc.CACHED_MAX_AGE_MS))
        assertNull(Loc.cached(37.42, 126.99, now - 2 * 60 * 60 * 1000L, now, Loc.CACHED_MAX_AGE_MS))
    }

    @Test
    fun cachedUnsetWhenNeverSaved() {
        // 한 번도 저장한 적 없음(lastLocTime = 0) → null
        assertNull(Loc.cached(0.0, 0.0, 0L, now, Loc.CACHED_MAX_AGE_MS))
        // 시간이 저장돼 있지 않으면 좌표가 있어도 쓰지 않는다
        assertNull(Loc.cached(37.42, 126.99, 0L, now, Loc.CACHED_MAX_AGE_MS))
    }

    @Test
    fun cachedRejectsBlankCoordinates() {
        assertNull(Loc.cached(0.0, 0.0, now - 1000, now, Loc.CACHED_MAX_AGE_MS))
    }

    @Test
    fun cachedRespectsShortMaxAge() {
        // 위젯이 신선한(5분) 위치만 원할 때
        assertNull(Loc.cached(37.42, 126.99, now - 10 * 60 * 1000L, now, Loc.FRESH_MS))
        assertEquals(
            37.42 to 126.99,
            Loc.cached(37.42, 126.99, now - 60 * 1000L, now, Loc.FRESH_MS)
        )
    }

    // ── LocationGate: 반경 판정이 필요한 순간에만 위치를 묻는다 ──

    @Test
    fun radiusCheckNeededOnlyInsideActiveWindowWithValidCoords() {
        // 화요일(3) 07:30, 평일 07:00~09:00 안
        assertTrue(LocationGate.needsRadiusCheck(true, false, false, setting(), 3, 7 * 60 + 30))
        // 시간대 시작 시각은 포함
        assertTrue(LocationGate.needsRadiusCheck(true, false, false, setting(), 3, 7 * 60))
    }

    @Test
    fun radiusCheckSkippedWhenLocationOff() {
        assertFalse(LocationGate.needsRadiusCheck(false, false, false, setting(), 3, 7 * 60 + 30))
    }

    @Test
    fun radiusCheckSkippedOutsideWindow() {
        val s = setting()
        // 시작 1분 전
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, s, 3, 6 * 60 + 59))
        // 끝 시각은 포함하지 않는다 (09:00)
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, s, 3, 9 * 60))
        // 주말 (일요일)
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, s, 1, 7 * 60 + 30))
        // 시간대 밖 밤
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, s, 3, 23 * 60))
    }

    @Test
    fun radiusCheckSkippedOnHolidayRest() {
        assertFalse(
            LocationGate.needsRadiusCheck(true, holidayRest = true, restingToday = false, setting(), 3, 7 * 60 + 30)
        )
    }

    @Test
    fun radiusCheckSkippedWhenRestingToday() {
        assertFalse(
            LocationGate.needsRadiusCheck(true, holidayRest = false, restingToday = true, setting(), 3, 7 * 60 + 30)
        )
    }

    @Test
    fun radiusCheckSkippedWhenDisabled() {
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, setting(enabled = false), 3, 7 * 60 + 30))
    }

    @Test
    fun radiusCheckSkippedWhenStationHasNoCoordinates() {
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, setting(lat = 0.0), 3, 7 * 60 + 30))
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, setting(lng = 0.0), 3, 7 * 60 + 30))
    }

    @Test
    fun radiusCheckSupportsOvernightWindow() {
        // 수요일(4) 23:00 ~ 목요일(5) 01:00
        val night = setting(days = "4", startMin = 23 * 60, endMin = 1 * 60)
        assertTrue(LocationGate.needsRadiusCheck(true, false, false, night, 4, 23 * 60 + 30))
        assertTrue(LocationGate.needsRadiusCheck(true, false, false, night, 5, 30))
        // 끝 시각(01:00)은 포함하지 않는다
        assertFalse(LocationGate.needsRadiusCheck(true, false, false, night, 5, 60))
    }

    // ── LazyLoc: 한 주기에 최대 한 번만 조회 ──

    @Test
    fun lazyLocFetchesAtMostOncePerRun() {
        var calls = 0
        val lazy = LazyLoc { calls += 1; 37.42 to 126.99 }
        // 조회하지 않고 들여다보는 것만으로는 불리지 않는다
        assertNull(lazy.loadedValue)
        assertEquals(0, calls)
        assertEquals(37.42 to 126.99, lazy.get())
        assertEquals(37.42 to 126.99, lazy.get())
        assertEquals(1, calls)
        assertEquals(37.42 to 126.99, lazy.loadedValue)
    }

    @Test
    fun lazyLocRemembersNullResult() {
        var calls = 0
        val lazy = LazyLoc { calls += 1; null }
        assertNull(lazy.get())
        assertNull(lazy.get())
        assertEquals(1, calls)
        assertNull(lazy.loadedValue)
    }

    /** AlertWorker 와 같은 순서(설정별 조건 확인 → 필요할 때만 LazyLoc.get)를 그대로 흉내 낸다 */
    private fun runWorkerLoop(
        settings: List<BusSetting>,
        locationOff: Boolean,
        holidayRest: Boolean,
        restingToday: Boolean,
        dayOfWeek: Int,
        minuteOfDay: Int,
        fetch: () -> Pair<Double, Double>?
    ): Int {
        var calls = 0
        val lazy = LazyLoc { calls += 1; fetch() }
        for (s in settings) {
            if (!s.enabled) continue
            val inWin = !holidayRest && ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, dayOfWeek, minuteOfDay)
            if (!inWin) continue
            if (restingToday) continue
            if (LocationGate.needsRadiusCheck(locationOff, holidayRest, restingToday, s, dayOfWeek, minuteOfDay)) {
                lazy.get()
            }
        }
        return calls
    }

    @Test
    fun workerMakesZeroLocationCallsOutsideActiveMonitoring() {
        val s = setting()
        val activeTime = 7 * 60 + 30
        // 시간대 밖
        assertEquals(0, runWorkerLoop(listOf(s), true, false, false, 3, 6 * 60) { 37.42 to 126.99 })
        // 공휴일 휴식
        assertEquals(0, runWorkerLoop(listOf(s), true, true, false, 3, activeTime) { 37.42 to 126.99 })
        // 오늘 쉼 (오늘만 건너뛰기·오늘 끔)
        assertEquals(0, runWorkerLoop(listOf(s), true, false, true, 3, activeTime) { 37.42 to 126.99 })
        // 위치 기반 차단 꺼짐
        assertEquals(0, runWorkerLoop(listOf(s), false, false, false, 3, activeTime) { 37.42 to 126.99 })
        // 켜진 설정이 없음
        assertEquals(0, runWorkerLoop(listOf(s.copy(enabled = false)), true, false, false, 3, activeTime) { 37.42 to 126.99 })
        // 정류장 좌표가 없는 설정만 있음 (반경 판정 불가)
        assertEquals(0, runWorkerLoop(listOf(setting(lat = 0.0, lng = 0.0)), true, false, false, 3, activeTime) { 37.42 to 126.99 })
    }

    @Test
    fun workerMakesSingleLocationCallForMultipleActiveSettings() {
        val a = setting(id = "a", startMin = 7 * 60, endMin = 9 * 60)
        val b = setting(id = "b", startMin = 8 * 60, endMin = 10 * 60)
        val evening = setting(id = "c", startMin = 18 * 60, endMin = 20 * 60)
        // 화요일 08:30 — a·b 둘 다 반경 판정 필요, c 는 시간대 밖 → 조회는 한 번만
        assertEquals(1, runWorkerLoop(listOf(evening, a, b), true, false, false, 3, 8 * 60 + 30) { 37.42 to 126.99 })
    }

    // ── 반경 밖 거리 판정 (앱 화면·위젯 공용) ──

    @Test
    fun farDistanceNullWhenRadiusOffOrNoLocation() {
        val s = setting(lat = 37.42, lng = 126.99)
        val near = 37.42 to 126.99
        assertNull(LocationGate.farDistance(s, near, 0))
        assertNull(LocationGate.farDistance(s, null, 2000))
    }

    @Test
    fun farDistanceNullWhenStationHasNoCoordinates() {
        val s = setting(lat = 0.0, lng = 0.0)
        assertNull(LocationGate.farDistance(s, 37.42 to 126.99, 2000))
    }

    @Test
    fun farDistanceReportsDistanceOutsideRadiusOnly() {
        val s = setting(lat = 37.42, lng = 126.99)
        // 정류장 바로 위 → 반경 안
        assertNull(LocationGate.farDistance(s, 37.42 to 126.99, 2000))
        // 위도 0.03도(약 3.3km) 북쪽 → 2km 반경 밖
        val d = LocationGate.farDistance(s, 37.45 to 126.99, 2000)
        assertTrue(d != null && d > 2000.0)
    }
}
