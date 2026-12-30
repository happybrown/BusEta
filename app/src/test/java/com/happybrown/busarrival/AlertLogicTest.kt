package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertLogicTest {

    private val today = "2026-12-30"
    private val mins = setOf(20, 15, 10, 5)

    @Test
    fun firesOnceWhenEtaEntersThreshold() {
        val st = JSONObject()
        // 22분 남음 → 아직 어떤 기준(20)도 넘지 않음
        var out = AlertLogic.evaluate(st, today, true, "V1", mins, 22)
        assertNull(out.fireThreshold)
        assertEquals("", out.state.optString("alerted"))

        // 18분 남음 → 20분 기준을 넘음 → 알림
        out = AlertLogic.evaluate(out.state, today, true, "V1", mins, 18)
        assertEquals(20, out.fireThreshold)

        // 같은 차량 17분 → 이미 알림, 다시 보내지 않음
        out = AlertLogic.evaluate(out.state, today, true, "V1", mins, 17)
        assertNull(out.fireThreshold)

        // 12분 → 15분 기준 새로 알림
        out = AlertLogic.evaluate(out.state, today, true, "V1", mins, 12)
        assertEquals(15, out.fireThreshold)
    }

    @Test
    fun multipleCrossedThresholdsFireOnlyTheMostImminentOne() {
        val st = JSONObject()
        // 처음부터 3분 → 20·15·10·5를 한 번에 넘지만 가장 임박한 5 하나만
        val out = AlertLogic.evaluate(st, today, true, "V1", mins, 3)
        assertEquals(5, out.fireThreshold)
        assertEquals(setOf(5, 10, 15, 20), AlertLogic.parseAlerted(out.state.optString("alerted")))

        // 다음에 2분이 되어도 새로 넘은 기준이 없으니 다시 안 보냄
        val again = AlertLogic.evaluate(out.state, today, true, "V1", mins, 2)
        assertNull(again.fireThreshold)
    }

    @Test
    fun vehicleChangeResetsAlerted() {
        var out = AlertLogic.evaluate(JSONObject(), today, true, "V1", mins, 18)
        assertEquals(20, out.fireThreshold)
        assertEquals("V1", out.state.optString("veh"))

        // 다른 차량이 18분 → 다시 알림
        out = AlertLogic.evaluate(out.state, today, true, "V2", mins, 18)
        assertEquals(20, out.fireThreshold)
        assertEquals("V2", out.state.optString("veh"))
    }

    @Test
    fun dateChangeResetsAlerted() {
        var out = AlertLogic.evaluate(JSONObject(), today, true, "V1", setOf(5), 4)
        assertEquals(5, out.fireThreshold)
        out = AlertLogic.evaluate(out.state, "2026-12-31", true, "V1", setOf(5), 4)
        assertEquals(5, out.fireThreshold)
        assertEquals("2026-12-31", out.state.optString("date"))
    }

    @Test
    fun skippedOrDoneTodayBlocksAlerts() {
        val skipped = JSONObject()
        ScheduleLogic.setSkipToday(skipped, today, true)
        assertNull(AlertLogic.evaluate(skipped, today, true, "V1", mins, 3).fireThreshold)

        val done = JSONObject()
        ScheduleLogic.markDoneToday(done, today)
        assertNull(AlertLogic.evaluate(done, today, true, "V1", mins, 3).fireThreshold)

        // 다른 날에는 다시 알림
        assertEquals(5, AlertLogic.evaluate(skipped, "2026-12-31", true, "V1", mins, 3).fireThreshold)
    }

    @Test
    fun negativeEtaOrEmptyThresholdsNeverFire() {
        assertNull(AlertLogic.evaluate(JSONObject(), today, true, "V1", mins, -1).fireThreshold)
        assertNull(AlertLogic.evaluate(JSONObject(), today, true, "V1", emptySet(), 3).fireThreshold)
    }

    @Test
    fun disabledSettingNeverFires() {
        val out = AlertLogic.evaluate(JSONObject(), today, false, "V1", mins, 3)
        assertNull(out.fireThreshold)
        assertFalse(out.state.has("alerted"))
    }

    @Test
    fun alertedSetParsingAndFormatting() {
        assertEquals(setOf(5, 10, 20), AlertLogic.parseAlerted("20, 10 ,x,5,"))
        assertEquals(emptySet<Int>(), AlertLogic.parseAlerted(""))
        assertEquals("5,10,20", AlertLogic.formatAlerted(setOf(20, 5, 10)))
    }

    @Test
    fun evaluateDoesNotMutateInputState() {
        val st = JSONObject().put("date", today).put("veh", "V1").put("alerted", "")
        AlertLogic.evaluate(st, today, true, "V1", mins, 3)
        assertEquals("", st.optString("alerted"))
        assertTrue(st.optString("alerted").isEmpty())
    }

    @Test
    fun oneOffLogicLifecycle() {
        val now = 1_000_000L
        val o = OneOffLogic.create("S1", 5, now)
        assertEquals("S1", o.settingId)
        assertEquals(5, o.thresholdMin)
        assertTrue(OneOffLogic.isActive(o, now))
        assertTrue(OneOffLogic.isActive(o, now + OneOffLogic.TTL_MS))
        assertFalse(OneOffLogic.isActive(o, now + OneOffLogic.TTL_MS + 1))

        // 6분 남음 → 아직 아님, 5분 → 발동, 0분(곧 도착) → 발동
        assertFalse(OneOffLogic.shouldFire(o, 6, now + 1000))
        assertTrue(OneOffLogic.shouldFire(o, 5, now + 1000))
        assertTrue(OneOffLogic.shouldFire(o, 0, now + 1000))
        assertFalse(OneOffLogic.shouldFire(o, -1, now + 1000))
        // 만료 후에는 기준 안이어도 발동하지 않음
        assertFalse(OneOffLogic.shouldFire(o, 3, now + OneOffLogic.TTL_MS + 1))
    }

    @Test
    fun oneOffMergeReplacesSameSettingOnly() {
        val now = 1_000L
        val a = OneOffLogic.create("S1", 10, now)
        val b = OneOffLogic.create("S2", 5, now)
        val a2 = OneOffLogic.create("S1", 3, now)
        val merged = OneOffLogic.merge(listOf(a, b), a2)
        assertEquals(2, merged.size)
        assertEquals(3, merged.first { it.settingId == "S1" }.thresholdMin)
        assertEquals(5, merged.first { it.settingId == "S2" }.thresholdMin)

        // forSetting 은 활성 항목만 돌려준다
        val expired = OneOff(settingId = "S3", id = "x", thresholdMin = 5, createdAt = 0, expiresAt = now - 1)
        assertEquals(1, OneOffLogic.forSetting(merged + expired, "S1", now).size)
        assertTrue(OneOffLogic.forSetting(merged + expired, "S3", now).isEmpty())
    }

    @Test
    fun oneOffJsonRoundTrip() {
        val o = OneOffLogic.create("S9", 3, 123456L)
        val back = OneOff.fromJson(JSONObject(o.toJson().toString()))
        assertEquals(o, back)
    }
}
