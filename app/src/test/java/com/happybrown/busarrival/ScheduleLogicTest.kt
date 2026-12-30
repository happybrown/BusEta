package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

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
}
