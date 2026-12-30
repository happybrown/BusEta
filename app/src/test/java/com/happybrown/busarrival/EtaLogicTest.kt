package com.happybrown.busarrival

import org.junit.Assert.assertEquals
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
}
