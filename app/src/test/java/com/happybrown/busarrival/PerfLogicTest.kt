package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * v0.11.0 성능·배터리·네트워크 최적화 순수 로직 검증.
 * - GeofenceSyncSignature: 같은 지오펜스 집합이면 remove/add IPC 생략, 시간대 안에서 서명이 고정되는지
 * - WorkerWakeLogic: 시간대 밖 주기 워커 잠들기, window-start 재예약 생략, 즉시 확인 조건
 * - WidgetSnapshotDiff: 같은 표시 내용이면 updateAppWidget IPC 생략, force 시 항상 갱신
 * - ArrivalTtlCache: 같은 정류장 도착 정보 짧은 캐시(TTL·상한·시계 역행)
 */
class PerfLogicTest {

    private val kst = TimeZone.getTimeZone("Asia/Seoul")

    private fun cal(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0, ms: Int = 0): Calendar =
        Calendar.getInstance(kst).apply {
            set(y, mo - 1, d, h, mi, s)
            set(Calendar.MILLISECOND, ms)
        }

    private fun setting(
        id: String = "a1",
        days: String = "2,3,4,5,6",
        startMin: Int = 7 * 60,
        endMin: Int = 9 * 60,
        enabled: Boolean = true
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
        alertMins = setOf(15, 10),
        enabled = enabled
    )

    private fun arrival(stationId: String = "228001736", predict: Int = 5) = Arrival(
        routeId = "228000393",
        routeNm = "7007-1",
        routeDestName = "판교역",
        predictTime1 = predict,
        predictTime2 = 12,
        plateNo1 = "경기74바1001",
        plateNo2 = "",
        locationNo1 = 3,
        locationNo2 = 0,
        stationNm1 = "과천시청",
        stationNm2 = "",
        vehId1 = "v1",
        vehId2 = "",
        remainSeat1 = 8,
        remainSeat2 = 3,
        endBus1 = false,
        endBus2 = false,
        firstTime = "05:00",
        lastTime = "23:00",
        flag = "",
        runBusFlag = "",
        routeTypeCd = "14"
    )

    // ───────────────────────── GeofenceSyncSignature ─────────────────────────

    @Test
    fun geofenceExpireAtIsWindowEndAndConstantInsideWindow() {
        val s = setting()
        // 같은 날 07:00~09:00 시간대, 서로 다른 두 시점(초·밀리초도 다름)에서 계산해도 만료 절대 시각은 09:00:00 으로 같다
        val c1 = cal(2027, 1, 5, 8, 10, 30, 500)
        val c2 = cal(2027, 1, 5, 8, 59, 10, 250)
        val expectedEnd = cal(2027, 1, 5, 9, 0, 0, 0).timeInMillis

        val e1 = GeofenceSyncSignature.entries(listOf(s), 2000, 8 * 60 + 10, 30, 500, c1.timeInMillis)
        val e2 = GeofenceSyncSignature.entries(listOf(s), 2000, 8 * 60 + 59, 10, 250, c2.timeInMillis)

        assertEquals(1, e1.size)
        assertEquals(expectedEnd, e1[0].expireAtMs)
        assertEquals(expectedEnd, e2[0].expireAtMs)
        assertEquals("buseta:a1", e1[0].requestId)
        assertEquals(2000, e1[0].radiusM)
        assertEquals(
            GeofenceSyncSignature.signature(e1, permissionOk = true),
            GeofenceSyncSignature.signature(e2, permissionOk = true)
        )
    }

    @Test
    fun geofenceExpireAtHandlesOvernightWindow() {
        // 23:00~01:00 (자정 넘김) — 23:30 시점의 만료는 다음 날 01:00
        val s = setting(startMin = 23 * 60, endMin = 1 * 60)
        val c = cal(2027, 1, 5, 23, 30, 15)
        val e = GeofenceSyncSignature.entries(listOf(s), 3000, 23 * 60 + 30, 15, 0, c.timeInMillis)
        assertEquals(cal(2027, 1, 6, 1, 0, 0, 0).timeInMillis, e[0].expireAtMs)
    }

    @Test
    fun geofenceSignatureIsOrderIndependentAndSensitiveToChanges() {
        val a = setting(id = "a1")
        val b = setting(id = "b2", startMin = 7 * 60, endMin = 8 * 60)
        val now = cal(2027, 1, 5, 7, 30)
        val ab = GeofenceSyncSignature.entries(listOf(a, b), 2000, 7 * 60 + 30, 0, 0, now.timeInMillis)
        val ba = GeofenceSyncSignature.entries(listOf(b, a), 2000, 7 * 60 + 30, 0, 0, now.timeInMillis)

        val sigAB = GeofenceSyncSignature.signature(ab, permissionOk = true)
        assertEquals(sigAB, GeofenceSyncSignature.signature(ba, permissionOk = true))

        // 반경이 바뀌면 서명이 달라진다
        val wider = GeofenceSyncSignature.entries(listOf(a, b), 3000, 7 * 60 + 30, 0, 0, now.timeInMillis)
        assertNotEquals(sigAB, GeofenceSyncSignature.signature(wider, permissionOk = true))

        // 대상이 하나 빠지면 서명이 달라진다
        val onlyA = GeofenceSyncSignature.entries(listOf(a), 2000, 7 * 60 + 30, 0, 0, now.timeInMillis)
        assertNotEquals(sigAB, GeofenceSyncSignature.signature(onlyA, permissionOk = true))
    }

    @Test
    fun geofenceRadiusIsClampedToSafeMinimum() {
        val s = setting()
        val now = cal(2027, 1, 5, 7, 30)
        val e = GeofenceSyncSignature.entries(listOf(s), 40, 7 * 60 + 30, 0, 0, now.timeInMillis)
        assertEquals(GeofenceLogic.MIN_RADIUS_M.toInt(), e[0].radiusM)
    }

    @Test
    fun geofenceSignatureIsNoneWithoutPermissionOrTargets() {
        val s = setting()
        val now = cal(2027, 1, 5, 7, 30)
        val entries = GeofenceSyncSignature.entries(listOf(s), 2000, 7 * 60 + 30, 0, 0, now.timeInMillis)
        assertEquals(GeofenceSyncSignature.NONE, GeofenceSyncSignature.signature(entries, permissionOk = false))
        assertEquals(GeofenceSyncSignature.NONE, GeofenceSyncSignature.signature(emptyList(), permissionOk = true))
    }

    @Test
    fun geofenceShouldSkipOnlyWhenSameAndNotForced() {
        assertTrue(GeofenceSyncSignature.shouldSkip("sig-1", "sig-1", force = false))
        assertFalse(GeofenceSyncSignature.shouldSkip("sig-1", "sig-1", force = true))
        assertFalse(GeofenceSyncSignature.shouldSkip("sig-1", "sig-2", force = false))
        // 첫 동기화(저장된 서명 없음)는 건너뛰지 않는다
        assertFalse(GeofenceSyncSignature.shouldSkip("", "sig-1", force = false))
        assertFalse(GeofenceSyncSignature.shouldSkip(null, GeofenceSyncSignature.NONE, force = false))
        // 한 번 "none" 을 저장했으면 시간대 밖 반복 sync 는 IPC 를 건너뛴다
        assertTrue(GeofenceSyncSignature.shouldSkip(GeofenceSyncSignature.NONE, GeofenceSyncSignature.NONE, force = false))
    }

    // ───────────────────────── WorkerWakeLogic ─────────────────────────

    @Test
    fun periodicKeptOnlyWhileActiveOrOneOffPending() {
        assertTrue(WorkerWakeLogic.shouldKeepPeriodic(enabled = true, anyActive = true, pendingOneOff = false))
        assertTrue(WorkerWakeLogic.shouldKeepPeriodic(enabled = true, anyActive = false, pendingOneOff = true))
        // 시간대 밖 + 1회 알림 없음 → 15분 주기 작업을 내린다
        assertFalse(WorkerWakeLogic.shouldKeepPeriodic(enabled = true, anyActive = false, pendingOneOff = false))
        // 알림이 꺼져 있으면 깨우지 않는다
        assertFalse(WorkerWakeLogic.shouldKeepPeriodic(enabled = false, anyActive = true, pendingOneOff = true))
    }

    @Test
    fun periodicArmedOrSleptOnlyWhenStateChanges() {
        assertTrue(WorkerWakeLogic.shouldArmPeriodic(keep = true, armed = false))
        assertFalse(WorkerWakeLogic.shouldArmPeriodic(keep = true, armed = true))
        assertFalse(WorkerWakeLogic.shouldArmPeriodic(keep = false, armed = false))

        assertTrue(WorkerWakeLogic.shouldSleepPeriodic(keep = false, armed = true))
        assertFalse(WorkerWakeLogic.shouldSleepPeriodic(keep = false, armed = false))
        assertFalse(WorkerWakeLogic.shouldSleepPeriodic(keep = true, armed = true))
    }

    @Test
    fun windowArmSkippedOnlyForSameTargetWithoutForce() {
        val target = 1_800_000_000_000L
        assertTrue(WorkerWakeLogic.shouldSkipArmWindow(false, target, target + 30_000L))
        assertTrue(WorkerWakeLogic.shouldSkipArmWindow(false, target, target - 60_000L))
        assertFalse(WorkerWakeLogic.shouldSkipArmWindow(false, target, target + 61_000L))
        assertFalse(WorkerWakeLogic.shouldSkipArmWindow(true, target, target))
        // 예약 기록이 없으면(0) 건너뛰지 않는다
        assertFalse(WorkerWakeLogic.shouldSkipArmWindow(false, 0L, target))
    }

    @Test
    fun runNowAfterArmOnlyFromUiAndWithWork() {
        assertTrue(WorkerWakeLogic.shouldRunNowAfterArm(false, openWindow = true, pendingOneOff = false))
        assertTrue(WorkerWakeLogic.shouldRunNowAfterArm(false, openWindow = false, pendingOneOff = true))
        assertFalse(WorkerWakeLogic.shouldRunNowAfterArm(false, openWindow = false, pendingOneOff = false))
        // 워커 자신의 후속 예약이면 절대 다시 돌리지 않는다 (무한 반복 방지)
        assertFalse(WorkerWakeLogic.shouldRunNowAfterArm(true, openWindow = true, pendingOneOff = true))
    }

    // ───────────────────────── WidgetSnapshotDiff ─────────────────────────

    private fun snapshot(etaMin: Int = 5, seat: Int = 8) = WidgetSnapshot(
        settingId = "a1",
        routeNm = "7007-1",
        routeTypeCd = "14",
        stationName = "판교역.낙생육교.현대백화점",
        directionLabel = "판교역 방면",
        etaMin = etaMin,
        locationNo1 = 3,
        stationNm1 = "과천시청",
        remainSeat1 = seat,
        nextMin2 = 12,
        nextSeat2 = 3,
        status = "RUN",
        updatedAt = 1_800_000_000_000L,
        lastGoodEtaMin = etaMin,
        lastGoodRemainSeat1 = seat,
        lastGoodAt = 1_800_000_000_000L
    )

    @Test
    fun widgetSignatureSameForSameDisplayRegardlessOfNow() {
        val snap = snapshot()
        val d1 = WidgetText.resolve(snap, 1_800_000_001_000L)
        val d2 = WidgetText.resolve(snap, 1_800_000_060_000L)
        assertEquals(WidgetSnapshotDiff.signature(false, d1), WidgetSnapshotDiff.signature(false, d2))
        assertEquals(WidgetSnapshotDiff.signature(true, d1), WidgetSnapshotDiff.signature(true, d2))
        // 낮/밤 테마가 다르면 다른 서명
        assertNotEquals(WidgetSnapshotDiff.signature(false, d1), WidgetSnapshotDiff.signature(true, d1))
    }

    @Test
    fun widgetSignatureChangesWhenDisplayChanges() {
        val now = 1_800_000_100_000L
        val base = WidgetText.resolve(snapshot(), now)
        val etaChanged = WidgetText.resolve(snapshot(etaMin = 4), now)
        val seatChanged = WidgetText.resolve(snapshot(seat = 0), now)
        assertNotEquals(WidgetSnapshotDiff.signature(false, base), WidgetSnapshotDiff.signature(false, etaChanged))
        assertNotEquals(WidgetSnapshotDiff.signature(false, base), WidgetSnapshotDiff.signature(false, seatChanged))
        // 갱신 중 표시가 바뀌면 서명도 바뀐다
        val refreshing = WidgetText.resolve(snapshot().copy(refreshing = true), now)
        assertNotEquals(WidgetSnapshotDiff.signature(false, base), WidgetSnapshotDiff.signature(false, refreshing))
    }

    @Test
    fun widgetShouldUpdateRules() {
        val sig = WidgetSnapshotDiff.signature(false, WidgetText.resolve(snapshot(), 1L))
        // 사용자가 누른 manual·위젯 새로 놓임(force)은 내용이 같아도 항상 갱신
        assertTrue(WidgetSnapshotDiff.shouldUpdate(force = true, lastSignature = sig, newSignature = sig))
        assertFalse(WidgetSnapshotDiff.shouldUpdate(force = false, lastSignature = sig, newSignature = sig))
        assertTrue(WidgetSnapshotDiff.shouldUpdate(force = false, lastSignature = sig, newSignature = "$sig-x"))
        // 저장된 서명이 없으면 첫 렌더링이라 갱신한다
        assertTrue(WidgetSnapshotDiff.shouldUpdate(force = false, lastSignature = "", newSignature = sig))
        assertTrue(WidgetSnapshotDiff.shouldUpdate(force = false, lastSignature = null, newSignature = sig))
    }

    // ───────────────────────── ArrivalTtlCache ─────────────────────────

    @Test
    fun arrivalCacheReturnsSameResponseWithinTtl() {
        val cache = ArrivalTtlCache(ttlMs = 10_000L)
        val list = listOf(arrival())
        cache.put("228001736", list, 1_000L)

        val hit = cache.get("228001736", 11_000L) // 정확히 TTL 경계까지 유효
        assertNotNull(hit)
        assertSame(list, hit)

        // TTL 이 지나면 버리고 null — 다음 호출이 네트워크로 나간다
        assertNull(cache.get("228001736", 11_001L))
        assertEquals(0, cache.size())
    }

    @Test
    fun arrivalCacheSeparatesStationsAndIgnoresEmptyStation() {
        val cache = ArrivalTtlCache(ttlMs = 10_000L)
        cache.put("A", listOf(arrival(stationId = "A", predict = 3)), 0L)
        cache.put("B", listOf(arrival(stationId = "B", predict = 7)), 0L)
        cache.put("", listOf(arrival()), 0L)
        assertEquals(2, cache.size())
        assertEquals(3, cache.get("A", 1_000L)?.first()?.predictTime1)
        assertEquals(7, cache.get("B", 1_000L)?.first()?.predictTime1)
        assertNull(cache.get("C", 1_000L))
    }

    @Test
    fun arrivalCacheExpiresOnClockRollbackAndEvictsOldest() {
        val cache = ArrivalTtlCache(ttlMs = 10_000L, maxEntries = 2)
        // 시계가 뒤로 간 응답은 신선하지 않다고 본다
        cache.put("A", listOf(arrival(predict = 1)), 50_000L)
        assertNull(cache.get("A", 40_000L))

        // 상한(2개)을 넘으면 가장 오래 안 쓴 항목을 버린다
        cache.put("A", listOf(arrival(predict = 1)), 0L)
        cache.put("B", listOf(arrival(predict = 2)), 0L)
        cache.get("A", 1_000L) // A 를 최근 사용으로
        cache.put("C", listOf(arrival(predict = 3)), 0L)
        assertEquals(2, cache.size())
        assertNotNull(cache.get("A", 2_000L))
        assertNull(cache.get("B", 2_000L))
        assertNotNull(cache.get("C", 2_000L))

        cache.clear()
        assertEquals(0, cache.size())
    }

    // ───────────────────────── 스레드 로컬 포매터 ─────────────────────────

    @Test
    fun dateKeyRespectsEachCalendarTimeZoneAcrossCalls() {
        // 2027-01-01 00:30 KST 는 UTC 로 2026-12-31 15:30 — 호출마다 포매터 시간대를 달력에 맞춘다
        val kstCal = cal(2027, 1, 1, 0, 30)
        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = kstCal.timeInMillis }
        assertEquals("2027-01-01", ScheduleLogic.dateKey(kstCal))
        assertEquals("2026-12-31", ScheduleLogic.dateKey(utcCal))
        assertEquals("2027-01-01", ScheduleLogic.dateKey(kstCal))
    }

    @Test
    fun widgetClockReusesFormatterAcrossCalls() {
        // 실행 환경(CI=UTC, 기기=KST)의 기본 시간대와 무관하게 같은 결과가 나오도록 기본 시간대로 시각을 만든다
        val c = Calendar.getInstance().apply {
            set(2027, 0, 5, 8, 4, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val t = c.timeInMillis
        assertEquals("08:04", WidgetText.clock(t))
        assertEquals("08:04", WidgetText.clock(t + 59_000L))
        assertEquals("08:05", WidgetText.clock(t + 60_000L))
    }
}
