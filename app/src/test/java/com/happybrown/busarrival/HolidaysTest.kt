package com.happybrown.busarrival

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidaysTest {

    @Test
    fun knownHolidaysAreFlagged() {
        assertTrue(Holidays.isHoliday("2026-03-02"))  // 삼일절 대체공휴일
        assertTrue(Holidays.isHoliday("2027-01-01"))  // 신정
        assertTrue(Holidays.isHoliday("2027-02-07"))  // 설날
        assertTrue(Holidays.isHoliday("2027-09-15"))  // 추석
        assertTrue(Holidays.isHoliday("2027-12-27"))  // 성탄절 대체공휴일
    }

    @Test
    fun ordinaryWeekdaysAreNotHolidays() {
        assertFalse(Holidays.isHoliday("2027-01-04"))
        assertFalse(Holidays.isHoliday("2027-12-31"))
        assertFalse(Holidays.isHoliday(""))
    }
}
