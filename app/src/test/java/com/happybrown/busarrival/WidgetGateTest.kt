package com.happybrown.busarrival

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.10.0 위젯 시간대 게이트 검증.
 * - manual == false(자동/주기 갱신) + 시간대 밖(열린 시간대 설정·1회 알림 없음) → shouldSkipAutoRefresh == true
 * - manual == true(사용자 ↻ 탭) → 항상 false (시간대 무관하게 즉시 조회)
 */
class WidgetGateTest {

    private val today = "2027-01-05"
    private val nowMs = 1_800_000_000_000L

    private fun setting(
        id: String = "a1",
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
        stationLat = 37.42,
        stationLng = 126.99,
        days = days,
        startMin = startMin,
        endMin = endMin,
        alertMins = setOf(15, 10),
        enabled = enabled
    )

    private fun ctx(minuteOfDay: Int = 7 * 60 + 30, dayOfWeek: Int = 3, holidayRest: Boolean = false) =
        TimeContext(today = today, dayOfWeek = dayOfWeek, minuteOfDay = minuteOfDay, holidayRest = holidayRest)

    // ── shouldSkipAutoRefresh ──

    @Test
    fun autoRefreshSkippedOutsideWindow() {
        // manual == false + 열린 시간대 없음 + 1회 알림 없음 → 건너뛴다(GBIS API 0회)
        assertTrue(WidgetGate.shouldSkipAutoRefresh(manual = false, hasOpenWindow = false, hasPendingOneOff = false))
    }

    @Test
    fun autoRefreshRunsInsideOpenWindow() {
        assertFalse(WidgetGate.shouldSkipAutoRefresh(manual = false, hasOpenWindow = true, hasPendingOneOff = false))
    }

    @Test
    fun autoRefreshRunsWhenOneOffIsPending() {
        assertFalse(WidgetGate.shouldSkipAutoRefresh(manual = false, hasOpenWindow = false, hasPendingOneOff = true))
    }

    @Test
    fun manualRefreshNeverSkipped() {
        // ↻ 를 누른 manual == true 는 시간대 밖이어도 항상 조회한다
        assertFalse(WidgetGate.shouldSkipAutoRefresh(manual = true, hasOpenWindow = false, hasPendingOneOff = false))
        assertFalse(WidgetGate.shouldSkipAutoRefresh(manual = true, hasOpenWindow = false, hasPendingOneOff = true))
        assertFalse(WidgetGate.shouldSkipAutoRefresh(manual = true, hasOpenWindow = true, hasPendingOneOff = false))
    }

    // ── hasOpenWindow ──

    @Test
    fun hasOpenWindowOnlyWhenEnabledAndInsideWindow() {
        val s = setting()
        assertTrue(WidgetGate.hasOpenWindow(true, listOf(s), ctx()))
        // 시작 시각 포함, 끝 시각 미포함
        assertTrue(WidgetGate.hasOpenWindow(true, listOf(s), ctx(minuteOfDay = 7 * 60)))
        assertFalse(WidgetGate.hasOpenWindow(true, listOf(s), ctx(minuteOfDay = 9 * 60)))
        // 시간대 밖
        assertFalse(WidgetGate.hasOpenWindow(true, listOf(s), ctx(minuteOfDay = 6 * 60)))
        // 주말
        assertFalse(WidgetGate.hasOpenWindow(true, listOf(s), ctx(dayOfWeek = 7)))
        // 전역 알림 OFF
        assertFalse(WidgetGate.hasOpenWindow(false, listOf(s), ctx()))
        // 설정 꺼짐
        assertFalse(WidgetGate.hasOpenWindow(true, listOf(setting(enabled = false)), ctx()))
        // 공휴일 휴식
        assertFalse(WidgetGate.hasOpenWindow(true, listOf(s), ctx(holidayRest = true)))
    }

    @Test
    fun hasOpenWindowExcludesRestingSettings() {
        val a = setting(id = "a")
        val b = setting(id = "b")
        assertFalse(WidgetGate.hasOpenWindow(true, listOf(a), ctx(), restingIds = setOf("a")))
        // 다른 설정이 열려 있으면 창은 열려 있다
        assertTrue(WidgetGate.hasOpenWindow(true, listOf(a, b), ctx(), restingIds = setOf("a")))
    }

    @Test
    fun hasOpenWindowTrueWithAnyOpenSettingAmongMany() {
        val morning = setting(id = "m", startMin = 7 * 60, endMin = 9 * 60)
        val evening = setting(id = "e", startMin = 18 * 60, endMin = 20 * 60)
        assertFalse(WidgetGate.hasOpenWindow(true, listOf(morning, evening), ctx(minuteOfDay = 12 * 60)))
        assertTrue(WidgetGate.hasOpenWindow(true, listOf(morning, evening), ctx(minuteOfDay = 18 * 60)))
    }

    // ── hasPendingOneOff ──

    @Test
    fun pendingOneOffOnlyForEnabledSettingAndBeforeExpiry() {
        val a = setting(id = "a")
        val active = OneOff("o1", "a", 5, nowMs - 1000, nowMs + 60_000)
        assertTrue(WidgetGate.hasPendingOneOff(true, listOf(active), listOf(a), nowMs))
        // 만료됨
        val expired = OneOff("o2", "a", 5, nowMs - 1000, nowMs - 1)
        assertFalse(WidgetGate.hasPendingOneOff(true, listOf(expired), listOf(a), nowMs))
        // 설정이 꺼졌거나 사라짐
        assertFalse(WidgetGate.hasPendingOneOff(true, listOf(active), listOf(setting(id = "a", enabled = false)), nowMs))
        assertFalse(WidgetGate.hasPendingOneOff(true, listOf(active), listOf(setting(id = "other")), nowMs))
        // 전역 알림 OFF · 목록이 비어 있음
        assertFalse(WidgetGate.hasPendingOneOff(false, listOf(active), listOf(a), nowMs))
        assertFalse(WidgetGate.hasPendingOneOff(true, emptyList(), listOf(a), nowMs))
    }
}
