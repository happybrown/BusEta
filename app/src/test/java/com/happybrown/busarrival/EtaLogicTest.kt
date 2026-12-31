package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class EtaLogicTest {

    @Test
    fun urgencyBoundaries() {
        assertEquals(Urgency.UNKNOWN, EtaLogic.urgency(-1))
        assertEquals(Urgency.SOON, EtaLogic.urgency(0))
        assertEquals(Urgency.NEAR, EtaLogic.urgency(1))
        assertEquals(Urgency.NEAR, EtaLogic.urgency(5))
        assertEquals(Urgency.RELAXED, EtaLogic.urgency(6))
        assertEquals(Urgency.RELAXED, EtaLogic.urgency(40))
    }

    @Test
    fun urgencyLabels() {
        assertEquals("곧 도착", EtaLogic.urgencyLabel(0))
        assertEquals("5분 이내", EtaLogic.urgencyLabel(3))
        assertEquals("여유", EtaLogic.urgencyLabel(12))
        assertEquals("정보 없음", EtaLogic.urgencyLabel(-1))
    }

    @Test
    fun bigAndUnitText() {
        assertEquals("—", EtaLogic.bigText(-1))
        assertEquals("곧", EtaLogic.bigText(0))
        assertEquals("도착", EtaLogic.unitText(0))
        assertEquals("7", EtaLogic.bigText(7))
        assertEquals("분 후", EtaLogic.unitText(7))
        assertEquals("", EtaLogic.unitText(-1))
    }

    @Test
    fun summaryText() {
        assertEquals("도착 정보 없음", EtaLogic.summary(-1))
        assertEquals("곧 도착", EtaLogic.summary(0))
        assertEquals("3분 후 도착", EtaLogic.summary(3))
    }

    @Test
    fun etaClockWrapsPastMidnight() {
        assertEquals("08:42", EtaLogic.etaClock(8 * 60 + 39, 3))
        assertEquals("00:05", EtaLogic.etaClock(23 * 60 + 58, 7))
        assertEquals("23:59", EtaLogic.etaClock(0, -1 + 1440))
        assertEquals("08:00", EtaLogic.etaClock(7 * 60 + 55, 5))
    }

    @Test
    fun nextThresholdHitPicksMostImminentCrossedThreshold() {
        val mins = setOf(30, 20, 15, 10, 5)
        assertEquals(5, EtaLogic.nextThresholdHit(mins, 3))
        assertEquals(15, EtaLogic.nextThresholdHit(mins, 14))
        assertEquals(30, EtaLogic.nextThresholdHit(mins, 30))
        assertNull(EtaLogic.nextThresholdHit(mins, 31))
        assertNull(EtaLogic.nextThresholdHit(mins, -1))
        assertNull(EtaLogic.nextThresholdHit(emptySet(), 3))
    }

    @Test
    fun seatAndStopsLabels() {
        assertEquals("빈자리 5석", EtaLogic.seatLabel(5))
        assertEquals("빈자리 0석", EtaLogic.seatLabel(0))
        assertNull(EtaLogic.seatLabel(-1))
        assertEquals("2정류장 전", EtaLogic.stopsLabel(2))
        assertNull(EtaLogic.stopsLabel(0))
    }

    @Test
    fun routeTypeCategoriesFromGbisCodes() {
        assertEquals(RouteCategory.DIRECT, RouteTypes.category("11"))
        assertEquals(RouteCategory.DIRECT, RouteTypes.category("12"))
        assertEquals(RouteCategory.CITY, RouteTypes.category("13"))
        assertEquals(RouteCategory.WIDE, RouteTypes.category("14"))
        assertEquals(RouteCategory.CITY, RouteTypes.category("15"))
        assertEquals(RouteCategory.WIDE, RouteTypes.category("16"))
        assertEquals(RouteCategory.DIRECT, RouteTypes.category("17"))
        assertEquals(RouteCategory.DIRECT, RouteTypes.category("21"))
        assertEquals(RouteCategory.DIRECT, RouteTypes.category("22"))
        assertEquals(RouteCategory.CITY, RouteTypes.category("23"))
        assertEquals(RouteCategory.VILLAGE, RouteTypes.category("30"))
        assertEquals(RouteCategory.WIDE, RouteTypes.category("51"))
        assertEquals("광역", RouteTypes.label("14"))
        assertEquals("마을", RouteTypes.label("30"))
        assertNull(RouteTypes.category(""))
        assertNull(RouteTypes.category("99"))
    }

    // ── flag / runBusFlag / 빈 predictTime1 매핑 (P0-3) ──

    @Test
    fun statusPassMapsToJustPassed() {
        val st = EtaLogic.statusFor("PASS", "1", -1)
        assertEquals(BusStatusKind.PASS, st.kind)
        assertEquals("방금 지나감", st.badge)
        assertEquals("방금 지나갔어요", st.headline)
        assertEquals("다음 차 정보를 기다리는 중이에요", st.hint)
        assertEquals(false, st.isRun)
    }

    @Test
    fun statusStopAndWaitMapCleanly() {
        val stop = EtaLogic.statusFor("STOP", "1", -1)
        assertEquals(BusStatusKind.STOP, stop.kind)
        assertEquals("출발 대기", stop.headline)
        assertEquals("출발 대기", stop.badge)

        val wait = EtaLogic.statusFor("WAIT", "1", -1)
        assertEquals(BusStatusKind.WAIT, wait.kind)
        assertEquals("준비 중", wait.badge)
        assertEquals("운행 정보 준비 중이에요", wait.hint)

        // flag 가 비어 있고 운행하지 않는 상태(0/N)면 준비 중으로 본다
        assertEquals(BusStatusKind.WAIT, EtaLogic.statusFor("", "0", -1).kind)
        assertEquals(BusStatusKind.WAIT, EtaLogic.statusFor("", "N", -1).kind)
    }

    @Test
    fun statusRunWithMissingEtaIsPendingRefresh() {
        val pending = EtaLogic.statusFor("RUN", "1", -1)
        assertEquals(BusStatusKind.PENDING, pending.kind)
        assertEquals("잠시 후 갱신", pending.headline)
        assertNull(EtaLogic.etaClockText(-1, 8 * 60))
        // 어떤 상태 문구에도 "지금 도착 예정" 모순이 섞이지 않는다
        for (flag in listOf("PASS", "STOP", "WAIT", "RUN", "", "??")) {
            val st = EtaLogic.statusFor(flag, "1", -1)
            assertFalse(st.headline.contains("지금 도착 예정"))
            assertFalse(st.hint.contains("지금 도착 예정"))
        }
    }

    @Test
    fun statusRunWithValidEtaIsRun() {
        val run = EtaLogic.statusFor("RUN", "1", 7)
        assertEquals(BusStatusKind.RUN, run.kind)
        assertEquals(true, run.isRun)
        val zero = EtaLogic.statusFor("RUN", "1", 0)
        assertEquals(BusStatusKind.RUN, zero.kind)
        // 알 수 없는 flag 라도 예측값이 있으면 도착 시간 표시
        assertEquals(BusStatusKind.RUN, EtaLogic.statusFor("ETC", "1", 4).kind)
    }

    @Test
    fun statusWithPredictionIsAlwaysRunEvenWhenFlagIsPassStopWait() {
        // 실측(searchBusStationJson, 2026-12-31): flag="PASS" 여도 predictTime1=6·20·15 처럼
        // 접근 중인 버스의 예측값이 함께 온다. 예측값이 있으면 flag 보다 RUN 이 우선이다.
        val passRun = EtaLogic.statusFor("PASS", "1", 6)
        assertEquals(BusStatusKind.RUN, passRun.kind)
        assertEquals(true, passRun.isRun)
        assertEquals(true, EtaLogic.statusFor("PASS", "1", 20).isRun)
        assertEquals(true, EtaLogic.statusFor("STOP", "1", 3).isRun)
        assertEquals(true, EtaLogic.statusFor("WAIT", "1", 10).isRun)
        assertEquals(true, EtaLogic.statusFor("PASS", "1", 0).isRun)
    }

    @Test
    fun statusFlagOnlyUsedWhenNoPrediction() {
        // predictTime1 < 0 (예측 없음) 일 때만 flag 를 본다
        assertEquals(BusStatusKind.PASS, EtaLogic.statusFor("PASS", "1", -1).kind)
        assertEquals(BusStatusKind.STOP, EtaLogic.statusFor("STOP", "1", -1).kind)
        assertEquals(BusStatusKind.WAIT, EtaLogic.statusFor("WAIT", "1", -1).kind)
        assertEquals(BusStatusKind.WAIT, EtaLogic.statusFor("", "0", -1).kind)
        assertEquals(BusStatusKind.PENDING, EtaLogic.statusFor("", "1", -1).kind)
        // 기본 인자(predictTime1 = -1)와 명시 -1 이 같다
        assertEquals(BusStatusKind.PASS, EtaLogic.statusFor("PASS", "1").kind)
    }

    @Test
    fun statusKeyRoundTrip() {
        for (flag in listOf("PASS", "STOP", "WAIT")) {
            val st = EtaLogic.statusFor(flag, "", -1)
            assertEquals(st.kind, EtaLogic.statusForKey(EtaLogic.statusKey(st)).kind)
        }
        assertEquals(BusStatusKind.PENDING, EtaLogic.statusForKey("PENDING").kind)
        assertEquals(BusStatusKind.RUN, EtaLogic.statusForKey("").kind)
    }

    @Test
    fun etaClockTextNeverSaysArrivingNowWhenMissing() {
        assertNull(EtaLogic.etaClockText(-1, 8 * 60))
        assertEquals("지금 도착 예정", EtaLogic.etaClockText(0, 8 * 60))
        assertEquals("예상 도착 08:03", EtaLogic.etaClockText(3, 8 * 60))
    }

    @Test
    fun ageLabelFormatsElapsed() {
        val now = 1_000_000_000L
        assertEquals("", EtaLogic.ageLabel(0L, now))
        assertEquals("방금", EtaLogic.ageLabel(now - 30_000L, now))
        assertEquals("3분 전", EtaLogic.ageLabel(now - 3 * 60_000L, now))
        assertEquals("2시간 전", EtaLogic.ageLabel(now - 125 * 60_000L, now))
    }
}
