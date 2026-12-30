package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCodecTest {

    private fun sample(id: String = "a1", pinned: Boolean = false, type: String = "14") = BusSetting(
        id = id,
        routeId = "228000393",
        routeNm = "7007-1",
        directionLabel = "단국대.치과병원 방면",
        stationId = "228001736",
        stationName = "단국대.치과병원",
        stationLat = 37.3011,
        stationLng = 127.1261,
        days = "2,3,4,5,6",
        startMin = 7 * 60,
        endMin = 9 * 60,
        alertMins = setOf(20, 15, 10),
        enabled = true,
        pinned = pinned,
        routeTypeCd = type
    )

    @Test
    fun busSettingRoundTripIncludesNewFields() {
        val s = sample(pinned = true, type = "14")
        val back = BusSetting.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(s, back)
        assertEquals("20,15,10", s.toJson().getString("alertMins"))
        assertTrue(s.toJson().getBoolean("pinned"))
        assertEquals("14", s.toJson().getString("routeTypeCd"))
    }

    @Test
    fun legacyV040JsonLoadsWithDefaults() {
        // v0.4.0 이 저장한 형태 (pinned, routeTypeCd 없음)
        val legacy = JSONObject(
            """{"id":"old1","routeId":"200000001","routeNm":"333","directionLabel":"","stationId":"200000177",
               "stationName":"야탑역","stationLat":37.41,"stationLng":127.12,"days":"2,3,4,5,6",
               "startMin":420,"endMin":540,"alertMins":"20,15","enabled":true}"""
        )
        val s = BusSetting.fromJson(legacy)
        assertEquals("old1", s.id)
        assertEquals("333", s.routeNm)
        assertEquals(setOf(20, 15), s.alertMins)
        assertFalse(s.pinned)
        assertEquals("", s.routeTypeCd)
        assertTrue(s.enabled)
    }

    @Test
    fun missingCoreFieldsUseSafeDefaults() {
        val s = BusSetting.fromJson(JSONObject("{}"))
        assertTrue(s.id.isNotEmpty())
        assertEquals("2,3,4,5,6", s.days)
        assertEquals(7 * 60, s.startMin)
        assertEquals(9 * 60, s.endMin)
        assertEquals(setOf(20, 15), s.alertMins)
        assertTrue(s.enabled)
        assertFalse(s.pinned)
    }

    @Test
    fun alertMinsGarbageIsFiltered() {
        val s = BusSetting.fromJson(JSONObject("""{"alertMins":"30, x, 5, -1, 0, "}"""))
        assertEquals(setOf(30, 5), s.alertMins)
    }

    @Test
    fun globalSettingsClamp() {
        assertEquals(15, GlobalSettings.clampRefresh(5))
        assertEquals(30, GlobalSettings.clampRefresh(25))
        assertEquals(60, GlobalSettings.clampRefresh(120))
        assertEquals(0, GlobalSettings.clampRadius(0))
        assertEquals(1000, GlobalSettings.clampRadius(900))
        assertEquals(3000, GlobalSettings.clampRadius(2800))
        assertEquals(5000, GlobalSettings.clampRadius(9999))
        val g = GlobalSettings.fromJson(JSONObject("""{"themeMode":9,"refreshSec":17,"radiusM":7000}"""))
        assertEquals(2, g.themeMode)
        assertEquals(30, g.refreshSec)
        assertEquals(5000, g.radiusM)
    }

    @Test
    fun backupRoundTrip() {
        val settings = listOf(sample("a1", pinned = true, type = "14"), sample("a2").copy(routeNm = "102", routeTypeCd = "11"))
        val g = GlobalSettings(themeMode = 2, refreshSec = 15, locationOff = true, radiusM = 3000, soundOn = false, vibrateOn = true)
        val json = BackupCodec.encode(settings, g, 1_700_000_000_000L)
        val decoded = BackupCodec.decode(json)
        assertEquals(settings, decoded.settings)
        assertEquals(g, decoded.global)
    }

    @Test
    fun backupDecodeSkipsBrokenEntries() {
        val json = """
            {"app":"버스에타","version":1,"settings":[
              {"id":"ok1","routeId":"r1","routeNm":"1","stationId":"s1","stationName":"A","days":"1","startMin":0,"endMin":60,"alertMins":"5","enabled":true},
              {"id":"bad1","routeId":"","stationId":""},
              "not-an-object"
            ]}
        """.trimIndent()
        val decoded = BackupCodec.decode(json)
        assertEquals(1, decoded.settings.size)
        assertEquals("ok1", decoded.settings[0].id)
        assertNull(decoded.global)
    }

    @Test
    fun backupDecodeRejectsWrongApp() {
        try {
            BackupCodec.decode("""{"app":"다른앱","version":1,"settings":[]}""")
            throw AssertionError("예외가 나야 한다")
        } catch (e: IllegalArgumentException) {
            assertNotNull(e.message)
        }
    }

    @Test
    fun backupDecodeRejectsBadJsonAndFutureVersion() {
        for (bad in listOf("", "hello", "{broken", """{"app":"버스에타","version":99,"settings":[]}""")) {
            try {
                BackupCodec.decode(bad)
                throw AssertionError("예외가 나야 한다: $bad")
            } catch (e: IllegalArgumentException) {
                assertNotNull(e.message)
            }
        }
    }
}
