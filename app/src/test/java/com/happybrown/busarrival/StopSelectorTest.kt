package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * v0.6.4 시간대 자동 전환: 앱 히어로와 위젯이 함께 쓰는 StopSelector 우선순위 검증.
 * 2026-12-31 = 목요일, 2026-12-30 = 수요일, 2026-12-25 = 금요일(성탄절 공휴일).
 */
class StopSelectorTest {

    private fun setting(
        id: String,
        days: String = "2,3,4,5,6",
        startMin: Int = 7 * 60,
        endMin: Int = 9 * 60,
        lat: Double = 37.42,
        lng: Double = 127.00,
        pinned: Boolean = false,
        enabled: Boolean = true
    ) = BusSetting(
        id = id, routeId = "R-$id", routeNm = id, directionLabel = "강남 방면",
        stationId = "ST-$id", stationName = "정류장 $id", stationLat = lat, stationLng = lng,
        days = days, startMin = startMin, endMin = endMin, alertMins = setOf(20, 15),
        enabled = enabled, pinned = pinned, routeTypeCd = "14"
    )

    private fun ctx(
        year: Int = 2026,
        month: Int = Calendar.DECEMBER,
        day: Int = 31,
        hour: Int = 7,
        minute: Int = 24,
        skipHolidays: Boolean = false
    ): TimeContext {
        val cal = Calendar.getInstance().apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return StopSelector.nowContext(cal, skipHolidays)
    }

    private val home = 37.42 to 127.00

    // ── nowContext ──

    @Test
    fun nowContextReadsDateDayMinuteAndHolidayRest() {
        val c = ctx(hour = 7, minute = 24)
        assertEquals("2026-12-31", c.today)
        assertEquals(Calendar.THURSDAY, c.dayOfWeek)
        assertEquals(7 * 60 + 24, c.minuteOfDay)
        assertFalse(c.holidayRest)

        val late = ctx(hour = 23, minute = 59)
        assertEquals(23 * 60 + 59, late.minuteOfDay)

        // 2026-12-25 성탄절: 공휴일 알림 쉬기 설정이 켜져 있을 때만 holidayRest
        assertTrue(ctx(day = 25, skipHolidays = true).holidayRest)
        assertFalse(ctx(day = 25, skipHolidays = false).holidayRest)
        assertFalse(ctx(day = 24, skipHolidays = true).holidayRest)
    }

    // ── 1. 지금 시간대 활성 > 고정(★) > 어제 lastHero ──

    @Test
    fun morningActiveWindowWinsOverEveningPinnedAndYesterdayLastHero() {
        val morning = setting("morning")
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60, pinned = true)
        // 목요일 07:24 — 어제(수요일 저녁) 보던 저녁 정류장이 고정(★)이고 lastHero 여도 아침 정류장이 이긴다
        val picked = StopSelector.pick(
            listOf(evening, morning), home, ctx(hour = 7, minute = 24), lastHeroId = "evening"
        )
        assertEquals("morning", picked?.id)
    }

    @Test
    fun eveningActiveWindowWinsOverMorningPinnedWhenTimeCrossesIntoEvening() {
        val morning = setting("morning", lat = 37.4201, lng = 127.0001, pinned = true)
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60, lat = 37.50, lng = 127.10)
        val settings = listOf(morning, evening)

        // 아침 시간대: 활성이자 고정인 아침 정류장
        assertEquals("morning", StopSelector.pick(settings, home, ctx(hour = 7, minute = 30), lastHeroId = "evening")?.id)
        // 저녁 시간대 진입: 아침은 끝났고(고정이어도 활성이 아님) 저녁이 활성 → 저녁으로 전환
        assertEquals("evening", StopSelector.pick(settings, home, ctx(hour = 18, minute = 30), lastHeroId = "morning")?.id)
        // 17:59 는 아직 저녁 시간대 전 — 활성 없음 → 고정(★) 아침
        assertEquals("morning", StopSelector.pick(settings, home, ctx(hour = 17, minute = 59), lastHeroId = "morning")?.id)
    }

    @Test
    fun windowEndBoundaryIsExclusive() {
        val morning = setting("morning")
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60, pinned = true)
        val settings = listOf(morning, evening)
        // 09:00 정각은 아침 시간대 밖 (isInWindow 는 끝을 포함하지 않는다) → 고정(★) 저녁
        assertEquals("evening", StopSelector.pick(settings, home, ctx(hour = 9, minute = 0))?.id)
        // 08:59 는 아직 아침 시간대 안
        assertEquals("morning", StopSelector.pick(settings, home, ctx(hour = 8, minute = 59))?.id)
    }

    // ── 2. 날짜 변경: 수요일 밤 → 목요일 아침, 자정 넘김 시간대 ──

    @Test
    fun dayChangeFromWednesdayNightToThursdayMorningWithOvernightWindow() {
        // 야간 시간대: 수요일 23:00 ~ 목요일 01:00 (자정 넘김)
        val night = setting("night", days = "4", startMin = 23 * 60, endMin = 60, lat = 37.50, lng = 127.10)
        val morning = setting("morning", lat = 37.4201, lng = 127.0001)
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60, lat = 37.45, lng = 127.05)
        val settings = listOf(morning, evening, night)

        // 수요일 23:30 — 야간 시간대 시작
        assertEquals("night", StopSelector.pick(settings, home, ctx(day = 30, hour = 23, minute = 30), lastHeroId = "evening")?.id)
        // 목요일 00:30 — 자정을 넘겼지만 전날(수요일) 요일 기준이라 야간 시간대가 이어진다
        assertEquals("night", StopSelector.pick(settings, home, ctx(day = 31, hour = 0, minute = 30), lastHeroId = "night")?.id)
        // 목 01:00 정각 — 야간 시간대 끝(미포함)
        assertFalse(StopSelector.isActiveNow(night, ctx(day = 31, hour = 1, minute = 0), emptySet()))
        // 목요일 07:24 — 날짜가 바뀐 아침, 어제 보던 night(latHero)가 아니라 아침 출근 정류장으로 전환
        assertEquals("morning", StopSelector.pick(settings, home, ctx(day = 31, hour = 7, minute = 24), lastHeroId = "night")?.id)
        // 목요일 23:30 — 야간 시간대는 수요일 전용이라 목요일엔 활성이 아니다
        assertFalse(StopSelector.isActiveNow(night, ctx(day = 31, hour = 23, minute = 30), emptySet()))
    }

    @Test
    fun overnightWindowWithPinnedPreviousDayStopStillSwitchesToMorning() {
        // 수 23:00~01:00 야간 정류장이 고정(★)이어도 목요일 아침 활성 정류장이 이긴다
        val night = setting("night", days = "4", startMin = 23 * 60, endMin = 60, pinned = true)
        val morning = setting("morning", lat = 37.4201, lng = 127.0001)
        val settings = listOf(night, morning)
        assertEquals("night", StopSelector.pick(settings, home, ctx(day = 30, hour = 23, minute = 40), lastHeroId = "night")?.id)
        assertEquals("night", StopSelector.pick(settings, home, ctx(day = 31, hour = 0, minute = 20), lastHeroId = "night")?.id)
        assertEquals("morning", StopSelector.pick(settings, home, ctx(day = 31, hour = 7, minute = 24), lastHeroId = "night")?.id)
    }

    // ── 3. 주말·공휴일·오늘만 건너뛰기 → 고정 → 가까운 곳 → 첫 켜진 설정 ──

    @Test
    fun weekendExcludesWeekdayWindowAndFallsBack() {
        // 2026-12-26 토요일 08:00 — 평일 아침 정류장은 활성이 아니다
        val sat = ctx(day = 26, hour = 8, minute = 0)
        assertEquals(Calendar.SATURDAY, sat.dayOfWeek)
        val morning = setting("morning", lat = 37.4201, lng = 127.0001)
        val pinned = setting("pin", days = "1,7", startMin = 10 * 60, endMin = 12 * 60, lat = 37.50, lng = 127.10, pinned = true)
        val far = setting("far", lat = 37.49, lng = 127.09)

        assertFalse(StopSelector.isActiveNow(morning, sat, emptySet()))
        // 고정(★) 우선
        assertEquals("pin", StopSelector.pick(listOf(morning, far, pinned), home, sat, lastHeroId = "morning")?.id)
        // 고정 없음 → 가까운 곳
        assertEquals("morning", StopSelector.pick(listOf(far, morning), home, sat)?.id)
        // 위치 모름 → 첫 켜진 설정
        assertEquals("far", StopSelector.pick(listOf(far, morning), null, sat)?.id)
    }

    @Test
    fun holidayRestExcludesActiveWindowOnlyWhenSkipHolidaysIsOn() {
        // 2026-12-25 금요일 성탄절 07:30
        val morning = setting("morning")
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60, pinned = true)
        val settings = listOf(morning, evening)

        val rest = ctx(day = 25, hour = 7, minute = 30, skipHolidays = true)
        assertTrue(rest.holidayRest)
        assertFalse(StopSelector.isActiveNow(morning, rest, emptySet()))
        // 공휴일 휴식 → 활성 시간대 없음 → 고정(★) 저녁
        assertEquals("evening", StopSelector.pick(settings, home, rest, lastHeroId = "morning")?.id)

        // 공휴일 알림 쉬기 꺼짐 → 평소처럼 아침 정류장 활성
        val work = ctx(day = 25, hour = 7, minute = 30, skipHolidays = false)
        assertFalse(work.holidayRest)
        assertEquals("morning", StopSelector.pick(settings, home, work, lastHeroId = "evening")?.id)

        // 공휴일이 아닌 금요일(2026-12-18)은 설정이 켜져 있어도 아침 정류장 활성
        val normal = ctx(day = 18, hour = 7, minute = 30, skipHolidays = true)
        assertFalse(normal.holidayRest)
        assertEquals("morning", StopSelector.pick(settings, home, normal, lastHeroId = "evening")?.id)
    }

    @Test
    fun skipTodayExcludesStopAndFallsBackToPinned() {
        val morning = setting("morning")
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60, pinned = true)
        val settings = listOf(morning, evening)
        val thu = ctx(hour = 7, minute = 24)

        // 오늘만 건너뜀 → 아침 정류장 제외 → 고정(★) 저녁
        assertEquals("evening", StopSelector.pick(settings, home, thu, restingIds = setOf("morning"))?.id)

        // 어제 건너뛴 기록(skipDate=2026-12-30)은 오늘(2026-12-31)에 영향이 없어야 한다
        val skippedYesterday = mapOf("morning" to ScheduleLogic.setSkipToday(JSONObject(), "2026-12-30", true))
        val restingYesterday = StopSelector.restingIds(settings, thu.today) { skippedYesterday[it] ?: JSONObject() }
        assertTrue(restingYesterday.isEmpty())
        assertEquals("morning", StopSelector.pick(settings, home, thu, restingYesterday)?.id)

        // 오늘 건너뜀(skipDate=2026-12-31)이면 restingIds 에 들어가 제외된다
        val skippedToday = mapOf("morning" to ScheduleLogic.setSkipToday(JSONObject(), "2026-12-31", true))
        val restingToday = StopSelector.restingIds(settings, thu.today) { skippedToday[it] ?: JSONObject() }
        assertEquals(setOf("morning"), restingToday)
        assertEquals("evening", StopSelector.pick(settings, home, thu, restingToday)?.id)

        // 오늘 알림 끔(done=2026-12-31)도 같은 날 하루만 제외된다
        val doneToday = mapOf("morning" to ScheduleLogic.markDoneToday(JSONObject(), "2026-12-31"))
        val restingDone = StopSelector.restingIds(settings, thu.today) { doneToday[it] ?: JSONObject() }
        assertEquals(setOf("morning"), restingDone)
        assertEquals("evening", StopSelector.pick(settings, home, thu, restingDone)?.id)
    }

    @Test
    fun restingStopWithoutPinFallsBackToNearestThenFirstEnabled() {
        // 아침 정류장은 오늘 건너뜀, nearStop 은 주말 전용 시간대라 목요일 아침엔 활성이 아니다
        val morning = setting("morning", lat = 37.50, lng = 127.10)
        val nearStop = setting("nearStop", days = "1,7", lat = 37.4201, lng = 127.0001)
        val thu = ctx(hour = 7, minute = 24)

        // 활성 시간대 없음 + 고정(★) 없음 → 가까운 곳
        assertEquals("nearStop", StopSelector.pick(listOf(morning, nearStop), home, thu, restingIds = setOf("morning"))?.id)
        // 위치를 모르면 첫 켜진 설정
        assertEquals("morning", StopSelector.pick(listOf(morning, nearStop), null, thu, restingIds = setOf("morning"))?.id)
        // 아침 정류장이 꺼져 있어도 활성이 아니고, 켜진 설정 중에서 고른다
        val offMorning = morning.copy(enabled = false)
        assertFalse(StopSelector.isActiveNow(offMorning, thu, emptySet()))
        assertEquals("nearStop", StopSelector.pick(listOf(offMorning, nearStop), home, thu)?.id)
    }

    // ── 4. 여러 활성 시간대가 겹칠 때 ──

    @Test
    fun multipleActiveWindowsPickNearestThenPinnedThenListOrder() {
        val near = setting("near", startMin = 7 * 60, endMin = 9 * 60, lat = 37.4201, lng = 127.0001)
        val farPinned = setting("farPin", startMin = 6 * 60, endMin = 10 * 60, lat = 37.50, lng = 127.10, pinned = true)
        val thu = ctx(hour = 7, minute = 30)
        assertTrue(StopSelector.isActiveNow(near, thu, emptySet()))
        assertTrue(StopSelector.isActiveNow(farPinned, thu, emptySet()))

        // 둘 다 활성 + 위치를 앎 → 가장 가까운 곳 (고정(★)이어도 밀린다)
        assertEquals("near", StopSelector.pick(listOf(farPinned, near), home, thu)?.id)
        // 위치 모름 → 고정(★)
        assertEquals("farPin", StopSelector.pick(listOf(near, farPinned), null, thu, lastHeroId = "near")?.id)
        // 위치 모름 + 고정 없음 → 목록 순서 (lastHero 로 끌고 가지 않는다)
        val far = farPinned.copy(id = "far", pinned = false)
        assertEquals("near", StopSelector.pick(listOf(near, far), null, thu, lastHeroId = "far")?.id)
        assertEquals("far", StopSelector.pick(listOf(far, near), null, thu, lastHeroId = "near")?.id)
        // 위치를 알지만 활성 정류장 둘 다 좌표가 없으면 → 고정(★) → 목록 순서
        val noCoordA = setting("noCoordA", lat = 0.0, lng = 0.0)
        val noCoordB = setting("noCoordB", lat = 0.0, lng = 0.0, pinned = true)
        assertEquals("noCoordB", StopSelector.pick(listOf(noCoordA, noCoordB), home, thu, lastHeroId = "noCoordA")?.id)
        val noPinB = noCoordB.copy(pinned = false)
        assertEquals("noCoordA", StopSelector.pick(listOf(noCoordA, noPinB), home, thu, lastHeroId = "noPinB")?.id)
    }

    // ── 5. 활성 시간대 없음 → 고정(★) > lastHero > 가까운 곳 ──

    @Test
    fun noActiveWindowPinnedWinsOverLastHeroAndNearest() {
        val noon = ctx(hour = 12, minute = 30)
        val near = setting("near", lat = 37.4201, lng = 127.0001)
        val hero = setting("hero", lat = 37.43, lng = 127.01)
        val pinnedFar = setting("pin", lat = 37.50, lng = 127.10, pinned = true)
        val settings = listOf(near, hero, pinnedFar)

        assertFalse(StopSelector.isActiveNow(near, noon, emptySet()))
        assertEquals("pin", StopSelector.pick(settings, home, noon, lastHeroId = "hero")?.id)
        // lastHero 가 가장 가까워도 고정(★)이 이긴다
        assertEquals("pin", StopSelector.pick(settings, 37.43 to 127.01, noon, lastHeroId = "hero")?.id)
    }

    @Test
    fun noActiveWindowNearestWinsOverStaleLastHero() {
        val noon = ctx(hour = 12, minute = 30)
        val near = setting("near", lat = 37.4201, lng = 127.0001)
        val hero = setting("hero", lat = 37.45, lng = 127.05)
        val far = setting("far", lat = 37.50, lng = 127.10)
        val settings = listOf(hero, near, far)

        // 어제 저녁 보던 hero(lastHero)가 있어도 지금 위치에서 가까운 곳을 고른다
        assertEquals("near", StopSelector.pick(settings, home, noon, lastHeroId = "hero")?.id)

        // 위치를 모르면 lastHero 가 켜져 있을 때만 참고한다
        assertEquals("hero", StopSelector.pick(settings, null, noon, lastHeroId = "hero")?.id)
        // lastHero 가 꺼졌거나 목록에 없으면 첫 켜진 설정
        val offHero = hero.copy(enabled = false)
        assertEquals("near", StopSelector.pick(listOf(offHero, near, far), null, noon, lastHeroId = "hero")?.id)
        assertEquals("hero", StopSelector.pick(settings, null, noon, lastHeroId = "deleted")?.id)
        // 위치를 알지만 좌표가 있는 설정이 없으면 lastHero → 첫 켜진 설정
        val noA = setting("a", lat = 0.0, lng = 0.0)
        val noHero = setting("h", lat = 0.0, lng = 0.0)
        assertEquals("h", StopSelector.pick(listOf(noA, noHero), home, noon, lastHeroId = "h")?.id)
    }

    @Test
    fun equallyNearStopsUseLastHeroAsTiebreaker() {
        val noon = ctx(hour = 12, minute = 30)
        // 같은 좌표 = 같은 거리
        val a = setting("a", lat = 37.42, lng = 127.00)
        val b = setting("b", lat = 37.42, lng = 127.00)
        assertEquals("b", StopSelector.pick(listOf(a, b), home, noon, lastHeroId = "b")?.id)
        assertEquals("a", StopSelector.pick(listOf(a, b), home, noon, lastHeroId = "a")?.id)
        // lastHero 가 없으면 목록 순서
        assertEquals("a", StopSelector.pick(listOf(a, b), home, noon, lastHeroId = null)?.id)
        assertEquals("a", StopSelector.pick(listOf(a, b), home, noon, lastHeroId = "gone")?.id)
    }

    // ── 6. 알림 override(앱 전용, 임시) ──

    @Test
    fun notificationOverrideStillOverridesActiveWindowTemporarily() {
        val morning = setting("morning")
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60)
        val settings = listOf(morning, evening)
        val thu = ctx(hour = 7, minute = 24)

        // 아침 시간대 활성이어도 알림을 눌러 들어온 저녁 정류장을 잠시 보여 준다
        assertEquals(
            "evening",
            StopSelector.pick(settings, home, thu, lastHeroId = "evening", overrideId = "evening")?.id
        )
        // override 가 없거나 삭제된 설정이면 평소 우선순위(아침 활성)로 돌아간다
        assertEquals("morning", StopSelector.pick(settings, home, thu, overrideId = "")?.id)
        assertEquals("morning", StopSelector.pick(settings, home, thu, overrideId = "deleted")?.id)
        // 꺼진 설정이라도 알림에서 눌러 온 것이면 보여 준다 (기존 동작)
        val offMorning = morning.copy(enabled = false)
        assertEquals("morning", StopSelector.pick(listOf(offMorning), home, thu, overrideId = "morning")?.id)
    }

    // ── 7. 꺼진 설정·빈 목록 ──

    @Test
    fun disabledSettingsAreIgnoredUnlessAllDisabled() {
        val noon = ctx(hour = 12, minute = 30)
        val offPinned = setting("offPin", pinned = true, enabled = false)
        val onFar = setting("onFar", lat = 37.50, lng = 127.10)
        // 꺼진 고정(★) 설정은 켜진 설정을 이기지 못한다
        assertEquals("onFar", StopSelector.pick(listOf(offPinned, onFar), home, noon)?.id)
        // 켜진 설정이 하나도 없으면 첫 설정으로 폴백
        val off2 = setting("off2", enabled = false)
        assertEquals("offPin", StopSelector.pick(listOf(offPinned, off2), home, noon)?.id)
        assertNull(StopSelector.pick(emptyList(), home, noon))
    }

    // ── 8. 분 티커 자동 전환 판단 ──

    @Test
    fun shouldSwitchHeroDetectsWindowAndDateChangeButNotDuringOverride() {
        val morning = setting("morning", lat = 37.4201, lng = 127.0001)
        val evening = setting("evening", startMin = 18 * 60, endMin = 20 * 60, lat = 37.50, lng = 127.10)
        val settings = listOf(morning, evening)

        // 어젯밤 저녁 정류장을 보고 있던 상태에서 아침 시간대 진입 → 바꿔야 한다
        assertTrue(StopSelector.shouldSwitchHero("evening", false, settings, home, ctx(hour = 7, minute = 24), lastHeroId = "evening"))
        // 이미 아침 정류장을 보고 있으면 그대로
        assertFalse(StopSelector.shouldSwitchHero("morning", false, settings, home, ctx(hour = 7, minute = 24), lastHeroId = "evening"))
        // 저녁 시간대로 넘어가면 다시 저녁으로
        assertTrue(StopSelector.shouldSwitchHero("morning", false, settings, home, ctx(hour = 18, minute = 0), lastHeroId = "morning"))
        // 알림 override 중에는 시간대가 바뀌어도 바꾸지 않는다
        assertFalse(StopSelector.shouldSwitchHero("evening", true, settings, home, ctx(hour = 7, minute = 24)))
        // 아직 아무 히어로도 없으면 골라야 한다
        assertTrue(StopSelector.shouldSwitchHero(null, false, settings, home, ctx(hour = 7, minute = 24)))
        // 설정이 비어 있으면 바꿀 것이 없다
        assertFalse(StopSelector.shouldSwitchHero(null, false, emptyList(), home, ctx(hour = 7, minute = 24)))
    }
}
