package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ScheduleLogicTest {

    private val weekdays = "2,3,4,5,6"

    @Test
    fun insideAndOutsideWindow() {
        // 월(2) 07:00~09:00
        assertTrue(ScheduleLogic.isInWindow(weekdays, 7 * 60, 9 * 60, Calendar.MONDAY, 7 * 60))
        assertTrue(ScheduleLogic.isInWindow(weekdays, 7 * 60, 9 * 60, Calendar.MONDAY, 8 * 60 + 59))
        assertFalse(ScheduleLogic.isInWindow(weekdays, 7 * 60, 9 * 60, Calendar.MONDAY, 9 * 60))
        assertFalse(ScheduleLogic.isInWindow(weekdays, 7 * 60, 9 * 60, Calendar.MONDAY, 6 * 60 + 59))
    }

    @Test
    fun wrongDayIsOutsideWindow() {
        assertFalse(ScheduleLogic.isInWindow(weekdays, 7 * 60, 9 * 60, Calendar.SATURDAY, 8 * 60))
        assertFalse(ScheduleLogic.isInWindow(weekdays, 7 * 60, 9 * 60, Calendar.SUNDAY, 8 * 60))
    }

    @Test
    fun overnightWindowWrapsMidnight() {
        // 화요일 23:00 ~ 수요일 01:00
        val tue = Calendar.TUESDAY
        val wed = Calendar.WEDNESDAY
        assertTrue(ScheduleLogic.isInWindow("3", 23 * 60, 60, tue, 23 * 60 + 30))
        // 자정 이후 구간은 전날(화요일) 요일 기준으로 판정한다
        assertTrue(ScheduleLogic.isInWindow("3", 23 * 60, 60, wed, 30))
        assertTrue(ScheduleLogic.isInWindow("3", 23 * 60, 60, wed, 0))
        assertTrue(ScheduleLogic.isInWindow("3", 23 * 60, 60, wed, 59))
        // 화요일 자정 직후(00:30)는 창 밖
        assertFalse(ScheduleLogic.isInWindow("3", 23 * 60, 60, tue, 30))
        // 수요일 01:30 / 01:00 은 창 밖 (끝은 미포함)
        assertFalse(ScheduleLogic.isInWindow("3", 23 * 60, 60, wed, 60))
        assertFalse(ScheduleLogic.isInWindow("3", 23 * 60, 60, wed, 90))
        assertFalse(ScheduleLogic.isInWindow("3", 23 * 60, 60, Calendar.MONDAY, 23 * 60 + 30))
        // 일요일 23:00 ~ 월요일 01:00
        assertTrue(ScheduleLogic.isInWindow("1", 23 * 60, 60, Calendar.MONDAY, 30))
        assertFalse(ScheduleLogic.isInWindow("2", 23 * 60, 60, Calendar.SUNDAY, 30))
    }

    @Test
    fun equalStartAndEndIsEmptyWindow() {
        assertFalse(ScheduleLogic.isInWindow("1,2,3,4,5,6,7", 8 * 60, 8 * 60, Calendar.MONDAY, 8 * 60))
    }

    @Test
    fun daySetIgnoresGarbage() {
        assertEquals(setOf(2, 3, 4), ScheduleLogic.daySet(" 2, 3,x,4 ,,9"))
        assertEquals(emptySet<Int>(), ScheduleLogic.daySet(""))
        assertEquals(setOf(1, 7), ScheduleLogic.daySet("1,7"))
    }

    @Test
    fun daySummaryPresets() {
        assertEquals("평일", ScheduleLogic.daySummary("2,3,4,5,6"))
        assertEquals("평일", ScheduleLogic.daySummary("3,2,5,4,6"))
        assertEquals("주말", ScheduleLogic.daySummary("1,7"))
        assertEquals("매일", ScheduleLogic.daySummary("1,2,3,4,5,6,7"))
        assertEquals("월수금요일", ScheduleLogic.daySummary("2,4,6"))
        assertEquals("없음", ScheduleLogic.daySummary(""))
    }

    @Test
    fun formatHHmm() {
        assertEquals("07:00", ScheduleLogic.formatHHmm(7 * 60))
        assertEquals("23:59", ScheduleLogic.formatHHmm(23 * 60 + 59))
        assertEquals("00:00", ScheduleLogic.formatHHmm(24 * 60))
    }

    @Test
    fun skipTodayOnlyAppliesToThatDate() {
        val st = JSONObject()
        ScheduleLogic.setSkipToday(st, "2026-12-30", true)
        assertTrue(ScheduleLogic.isSkippedToday(st, "2026-12-30"))
        assertFalse(ScheduleLogic.isSkippedToday(st, "2026-12-31"))
        assertTrue(ScheduleLogic.isRestingToday(st, "2026-12-30"))
        assertFalse(ScheduleLogic.isRestingToday(st, "2026-12-31"))

        ScheduleLogic.setSkipToday(st, "2026-12-30", false)
        assertFalse(ScheduleLogic.isSkippedToday(st, "2026-12-30"))
        assertFalse(st.has("skipDate"))
    }

    @Test
    fun doneTodayAndClearToday() {
        val st = JSONObject()
        ScheduleLogic.markDoneToday(st, "2026-12-30")
        assertTrue(ScheduleLogic.isDoneToday(st, "2026-12-30"))
        assertTrue(ScheduleLogic.isRestingToday(st, "2026-12-30"))
        // 다른 날에는 영향 없음
        assertFalse(ScheduleLogic.isRestingToday(st, "2026-12-31"))

        ScheduleLogic.setSkipToday(st, "2026-12-30", true)
        ScheduleLogic.clearToday(st, "2026-12-30")
        assertFalse(ScheduleLogic.isRestingToday(st, "2026-12-30"))
        assertFalse(st.has("skipDate"))
        assertFalse(st.has("done"))
    }

    @Test
    fun clearTodayKeepsOtherDaysDone() {
        val st = JSONObject()
        ScheduleLogic.markDoneToday(st, "2026-12-29")
        ScheduleLogic.clearToday(st, "2026-12-30")
        assertEquals("2026-12-29", st.optString("done"))
    }

    @Test
    fun dateKeyFormatsLocalDate() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 30, 23, 59, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("2026-12-30", ScheduleLogic.dateKey(cal))
    }

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("Asia/Seoul")).apply {
            set(y, mo - 1, d, h, mi, 0)
            set(Calendar.MILLISECOND, 0)
        }

    private fun setting(
        id: String = "a",
        days: String = weekdays,
        startMin: Int = 7 * 60,
        endMin: Int = 9 * 60,
        enabled: Boolean = true,
        routeNm: String = "7007"
    ) = BusSetting(
        id = id, routeId = "r1", routeNm = routeNm, directionLabel = "", stationId = "s1",
        stationName = "정류장", stationLat = 0.0, stationLng = 0.0, days = days,
        startMin = startMin, endMin = endMin, alertMins = setOf(20, 15), enabled = enabled
    )

    @Test
    fun nextWindowIsTodayBeforeStart() {
        // 2026-12-31(목) 06:00 → 오늘 07:00
        val n = ScheduleLogic.nextWindowStart(listOf(setting()), at(2026, 12, 31, 6, 0), true)
        assertEquals(60, n?.minutesFromNow)
        assertEquals(7 * 60, n?.startMin)
        assertEquals("오늘", n?.dayLabel)
        assertEquals("다음 알림 오늘 07:00 · 7007번", ScheduleLogic.nextWindowText(n!!))
    }

    @Test
    fun nextWindowIsTomorrowInsideWindow() {
        // 2027-01-07(목) 08:00 → 내일(1/8 금) 07:00 (1380분). 공휴일이 아닌 날짜로 고정
        val n = ScheduleLogic.nextWindowStart(listOf(setting()), at(2027, 1, 7, 8, 0), true)
        assertEquals(1380, n?.minutesFromNow)
        assertEquals("내일", n?.dayLabel)
    }

    @Test
    fun dateKeyUsesCalendarTimeZone() {
        // KST 2026-12-31 00:30 은 UTC 로는 12-30 이지만, 달력의 시간대 기준으로 날짜를 낸다
        assertEquals("2026-12-31", ScheduleLogic.dateKey(at(2026, 12, 31, 0, 30)))
    }

    @Test
    fun nextWindowSkipsWeekend() {
        // 2027-01-08(금) 10:00 → 월요일 07:00 (3일 뒤)
        val n = ScheduleLogic.nextWindowStart(listOf(setting()), at(2027, 1, 8, 10, 0), true)
        assertEquals(3 * 1440 + 420 - 600, n?.minutesFromNow)
        assertEquals("월요일", n?.dayLabel)
    }

    @Test
    fun nextWindowSkipsHolidayWhenSkipIsOn() {
        // 2026-12-31(목) 10:00, 다음 날 2027-01-01 은 공휴일
        val on = ScheduleLogic.nextWindowStart(listOf(setting()), at(2026, 12, 31, 10, 0), true)
        assertEquals("월요일", on?.dayLabel)
        assertEquals(4 * 1440 + 420 - 600, on?.minutesFromNow)
        // 공휴일 건너뛰기가 꺼져 있으면 1월 1일(금) 07:00
        val off = ScheduleLogic.nextWindowStart(listOf(setting()), at(2026, 12, 31, 10, 0), false)
        assertEquals("내일", off?.dayLabel)
        assertEquals(1440 + 420 - 600, off?.minutesFromNow)
    }

    @Test
    fun nextWindowIgnoresDisabledAndEmptyWindow() {
        assertEquals(null, ScheduleLogic.nextWindowStart(listOf(setting(enabled = false)), at(2026, 12, 31, 6, 0), true))
        assertEquals(null, ScheduleLogic.nextWindowStart(listOf(setting(startMin = 480, endMin = 480)), at(2026, 12, 31, 6, 0), true))
        assertEquals(null, ScheduleLogic.nextWindowStart(listOf(setting(days = "")), at(2026, 12, 31, 6, 0), true))
        assertEquals(null, ScheduleLogic.nextWindowStart(emptyList(), at(2026, 12, 31, 6, 0), true))
    }

    @Test
    fun nextWindowPicksEarliestAmongSettings() {
        val list = listOf(
            setting(id = "late", startMin = 8 * 60, endMin = 9 * 60, routeNm = "1000"),
            setting(id = "early", startMin = 7 * 60, endMin = 9 * 60, routeNm = "7007-1")
        )
        val n = ScheduleLogic.nextWindowStart(list, at(2026, 12, 31, 6, 0), true)
        assertEquals(60, n?.minutesFromNow)
        assertEquals("7007-1", n?.routeNm)
        assertEquals("다음 알림 오늘 07:00 · 7007-1번", ScheduleLogic.nextWindowText(n!!))
    }

    @Test
    fun nextWindowOvernightSettingStartsAtNight() {
        // 목 23:00~01:00 설정, 목 10:00 → 오늘 23:00
        val n = ScheduleLogic.nextWindowStart(listOf(setting(startMin = 23 * 60, endMin = 60)), at(2026, 12, 31, 10, 0), true)
        assertEquals(13 * 60, n?.minutesFromNow)
        assertEquals("오늘", n?.dayLabel)
    }

    @Test
    fun nextWindowSkipsSettingRestingToday() {
        // 오늘만 건너뛰기(restingIds)인 설정은 오늘 시간대를 건너뛰고 내일을 본다
        val n = ScheduleLogic.nextWindowStart(listOf(setting()), at(2026, 12, 31, 6, 0), false, setOf("a"))
        assertEquals("내일", n?.dayLabel)
        assertEquals(1440 + 420 - 360, n?.minutesFromNow)
        // 오늘 쉬는 설정이어도 다른 설정이 오늘 시작하면 그쪽을 본다
        val both = listOf(setting(id = "a"), setting(id = "b", routeNm = "1000"))
        val m = ScheduleLogic.nextWindowStart(both, at(2026, 12, 31, 6, 0), false, setOf("a"))
        assertEquals("오늘", m?.dayLabel)
        assertEquals("1000", m?.routeNm)
    }

    @Test
    fun windowDelayAccountsForSeconds() {
        // 06:59:00 → 07:00:01 까지 61초
        val n = ScheduleLogic.nextWindowStart(listOf(setting()), at(2026, 12, 31, 6, 59), true)!!
        assertEquals(61_000L, ScheduleLogic.windowDelayMs(n, at(2026, 12, 31, 6, 59)))
        // 06:59:58.500 → 2.5초 뒤 정각 + 1초
        val late = at(2026, 12, 31, 6, 59).apply { set(Calendar.SECOND, 58); set(Calendar.MILLISECOND, 500) }
        assertEquals(2_500L, ScheduleLogic.windowDelayMs(n, late))
        // 06:59:59.900 → 1.1초 뒤
        val past = at(2026, 12, 31, 6, 59).apply { set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 900) }
        val n1 = ScheduleLogic.nextWindowStart(listOf(setting()), past, true)!!
        assertEquals(1_100L, ScheduleLogic.windowDelayMs(n1, past))
    }
}
