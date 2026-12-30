package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeatLogicTest {

    @Test
    fun urgencyBoundaries() {
        assertEquals(SeatUrgency.UNKNOWN, SeatLogic.urgency(-1))
        assertEquals(SeatUrgency.UNKNOWN, SeatLogic.urgency(-99))
        assertEquals(SeatUrgency.FULL, SeatLogic.urgency(0))
        assertEquals(SeatUrgency.LOW, SeatLogic.urgency(1))
        assertEquals(SeatUrgency.LOW, SeatLogic.urgency(5))
        assertEquals(SeatUrgency.AVAILABLE, SeatLogic.urgency(6))
        assertEquals(SeatUrgency.AVAILABLE, SeatLogic.urgency(14))
    }

    @Test
    fun badgeLabels() {
        assertEquals("만석 · 0석", SeatLogic.badgeLabel(0))
        assertEquals("1석 남음", SeatLogic.badgeLabel(1))
        assertEquals("3석 남음", SeatLogic.badgeLabel(3))
        assertEquals("5석 남음", SeatLogic.badgeLabel(5))
        assertEquals("여유 6석", SeatLogic.badgeLabel(6))
        assertEquals("여유 14석", SeatLogic.badgeLabel(14))
        assertNull(SeatLogic.badgeLabel(-1))
        assertNull(SeatLogic.badgeLabel(-7))
    }

    @Test
    fun notificationLabels() {
        assertEquals("만석(0석)", SeatLogic.notificationLabel(0))
        assertEquals("1석 남음", SeatLogic.notificationLabel(1))
        assertEquals("여유 14석", SeatLogic.notificationLabel(14))
        assertNull(SeatLogic.notificationLabel(-1))
    }

    @Test
    fun detailLabels() {
        assertEquals("만석 · 0석 · 탑승 불가 주의", SeatLogic.detailLabel(0))
        assertEquals("3석 남음 · 서둘러요", SeatLogic.detailLabel(3))
        assertEquals("여유 14석", SeatLogic.detailLabel(14))
        assertNull(SeatLogic.detailLabel(-1))
    }

    @Test
    fun hintsOnlyForFullOrLow() {
        assertEquals("만석이에요 · 다음 버스를 확인하세요", SeatLogic.hint(0))
        assertEquals("빈자리 2석 · 서둘러 탑승하세요", SeatLogic.hint(2))
        assertNull(SeatLogic.hint(6))
        assertNull(SeatLogic.hint(14))
        assertNull(SeatLogic.hint(-1))
    }

    @Test
    fun routeWatermarkMapping() {
        // 광역(14·16·51~53): 빨간 코치
        for (code in listOf("14", "16", "51", "52", "53", " 14 ")) {
            val wm = RouteVisuals.watermark(code)
            assertEquals("routeTypeCd=$code", RouteVisuals.RED_WIDE, wm.color)
            assertEquals("routeTypeCd=$code", BusWatermark.COACH, wm.silhouette)
        }
        // 직행좌석(11·12·17·21·22·41~43): 빨간 코치
        for (code in listOf("11", "12", "17", "21", "22", "41", "42", "43")) {
            val wm = RouteVisuals.watermark(code)
            assertEquals("routeTypeCd=$code", RouteVisuals.RED_DIRECT, wm.color)
            assertEquals("routeTypeCd=$code", BusWatermark.COACH, wm.silhouette)
        }
        // 시내(13·15·23): 청록 시내버스
        for (code in listOf("13", "15", "23")) {
            val wm = RouteVisuals.watermark(code)
            assertEquals("routeTypeCd=$code", RouteVisuals.TEAL_CITY, wm.color)
            assertEquals("routeTypeCd=$code", BusWatermark.CITY, wm.silhouette)
        }
        // 마을(30): 앰버 시내버스
        val village = RouteVisuals.watermark("30")
        assertEquals(RouteVisuals.AMBER_VILLAGE, village.color)
        assertEquals(BusWatermark.CITY, village.silhouette)
        // 유형 미상·공백: 오션블루 시내버스
        for (code in listOf("", "  ", "99", "abc")) {
            val wm = RouteVisuals.watermark(code)
            assertEquals("routeTypeCd=$code", RouteVisuals.BLUE_NEUTRAL, wm.color)
            assertEquals("routeTypeCd=$code", BusWatermark.CITY, wm.silhouette)
        }
    }

    @Test
    fun watermarkColorsMatchDesign() {
        assertEquals(0xFFDC2626.toInt(), RouteVisuals.RED_WIDE)
        assertEquals(0xFFEF4444.toInt(), RouteVisuals.RED_DIRECT)
        assertEquals(0xFF0EA5A4.toInt(), RouteVisuals.TEAL_CITY)
        assertEquals(0xFFF59E0B.toInt(), RouteVisuals.AMBER_VILLAGE)
        assertEquals(0xFF0A7AFF.toInt(), RouteVisuals.BLUE_NEUTRAL)
    }
}
