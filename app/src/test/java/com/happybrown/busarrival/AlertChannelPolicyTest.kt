package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertChannelPolicyTest {

    // ───────── 알림 채널 선택 (소리 × 진동 × 강한 진동) ─────────

    @Test
    fun channelIdCoversEverySoundVibrateStrongCombination() {
        assertEquals("bus_alerts_sv", AlertChannelPolicy.channelId(soundOn = true, vibrateOn = true, strongVibe = false))
        assertEquals("bus_alerts_sv_strong", AlertChannelPolicy.channelId(soundOn = true, vibrateOn = true, strongVibe = true))
        assertEquals("bus_alerts_v", AlertChannelPolicy.channelId(soundOn = false, vibrateOn = true, strongVibe = false))
        assertEquals("bus_alerts_v_strong", AlertChannelPolicy.channelId(soundOn = false, vibrateOn = true, strongVibe = true))
        assertEquals("bus_alerts_s", AlertChannelPolicy.channelId(soundOn = true, vibrateOn = false, strongVibe = false))
        assertEquals("bus_alerts_silent", AlertChannelPolicy.channelId(soundOn = false, vibrateOn = false, strongVibe = false))
    }

    @Test
    fun strongVibeIsIgnoredWhenVibrationIsOff() {
        // 소리만 / 무음에는 강한 진동 선택이 채널을 바꾸지 않는다
        assertEquals("bus_alerts_s", AlertChannelPolicy.channelId(soundOn = true, vibrateOn = false, strongVibe = true))
        assertEquals("bus_alerts_silent", AlertChannelPolicy.channelId(soundOn = false, vibrateOn = false, strongVibe = true))
    }

    @Test
    fun soundOffWithVibrationUsesVibrationOnlyChannelNotSilent() {
        // 예전 버그: 소리만 끄면 setSilent(true) 가 진동까지 죽였다. 이제는 진동 전용 채널로 간다
        val channel = AlertChannelPolicy.channelId(soundOn = false, vibrateOn = true, strongVibe = false)
        assertEquals(AlertChannelPolicy.CH_VIBE_ONLY, channel)
        assertNotEquals(AlertChannelPolicy.CH_SILENT, channel)
        assertNotEquals(AlertChannelPolicy.CH_SOUND_ONLY, channel)
    }

    @Test
    fun sixChannelsAreDistinctAndNeverReuseLegacyIds() {
        assertEquals(6, AlertChannelPolicy.ALL_CHANNELS.size)
        assertEquals(6, AlertChannelPolicy.ALL_CHANNELS.toSet().size)
        for (legacy in AlertChannelPolicy.LEGACY_CHANNELS) {
            assertFalse("옛 채널 ID 재사용 금지: $legacy", legacy in AlertChannelPolicy.ALL_CHANNELS)
        }
    }

    @Test
    fun vibrationPatternsAreBasicTwoPulsesAndStrongThreeLongPulses() {
        assertArrayEquals(longArrayOf(0, 220, 140, 220), AlertChannelPolicy.VIBRATION_BASIC)
        assertArrayEquals(longArrayOf(0, 500, 150, 500, 150, 500), AlertChannelPolicy.VIBRATION_STRONG)
        assertArrayEquals(AlertChannelPolicy.VIBRATION_BASIC, AlertChannelPolicy.vibrationPattern(strong = false))
        assertArrayEquals(AlertChannelPolicy.VIBRATION_STRONG, AlertChannelPolicy.vibrationPattern(strong = true))
    }

    @Test
    fun vibrationPatternReturnsAFreshCopy() {
        val a = AlertChannelPolicy.vibrationPattern(strong = true)
        a[1] = 1L
        assertArrayEquals(longArrayOf(0, 500, 150, 500, 150, 500), AlertChannelPolicy.vibrationPattern(strong = true))
    }

    @Test
    fun notificationIdIsHashOfSettingId() {
        val id = "setting-abc-123"
        assertEquals(id.hashCode(), AlertChannelPolicy.notificationId(id))
        assertNotEquals(
            AlertChannelPolicy.notificationId("setting-a"),
            AlertChannelPolicy.notificationId("setting-b")
        )
    }

    // ───────── 음성 클립 선택 ─────────

    @Test
    fun fullBusArrivingWithinFiveMinutesPlaysFullClip() {
        assertEquals("voice_full", VoiceClipLogic.selectClipName(predictTime1 = 5, threshold = 5, remainSeat1 = 0))
        assertEquals("voice_full", VoiceClipLogic.selectClipName(predictTime1 = 0, threshold = 0, remainSeat1 = 0))
        assertEquals("voice_full", VoiceClipLogic.selectClipName(predictTime1 = 3, threshold = 20, remainSeat1 = 0))
    }

    @Test
    fun fullSeatDoesNotPlayFullClipWhenBusIsStillFar() {
        // 만석이어도 5분보다 멀면 만석 클립("곧 도착하는데 만석")을 쓰지 않는다
        assertEquals("voice_10m", VoiceClipLogic.selectClipName(predictTime1 = 9, threshold = 10, remainSeat1 = 0))
        assertEquals("voice_default", VoiceClipLogic.selectClipName(predictTime1 = 30, threshold = 0, remainSeat1 = 0))
    }

    @Test
    fun soonClipWithinOneMinute() {
        assertEquals("voice_soon", VoiceClipLogic.selectClipName(predictTime1 = 1, threshold = 5, remainSeat1 = 23))
        assertEquals("voice_soon", VoiceClipLogic.selectClipName(predictTime1 = 0, threshold = 0, remainSeat1 = -1))
        assertEquals("voice_soon", VoiceClipLogic.selectClipName(predictTime1 = 1, threshold = 20, remainSeat1 = 2))
        // 곧 도착이라도 만석이면 만석 안내가 먼저다
        assertEquals("voice_full", VoiceClipLogic.selectClipName(predictTime1 = 1, threshold = 20, remainSeat1 = 0))
        // 2분부터는 곧 도착이 아니라 기준 시간 클립 (좌석이 남아 있을 때)
        assertEquals("voice_5m", VoiceClipLogic.selectClipName(predictTime1 = 2, threshold = 5, remainSeat1 = 2))
    }

    @Test
    fun standardThresholdsPickTheirOwnClip() {
        assertEquals("voice_5m", VoiceClipLogic.selectClipName(predictTime1 = 5, threshold = 5, remainSeat1 = 23))
        assertEquals("voice_10m", VoiceClipLogic.selectClipName(predictTime1 = 10, threshold = 10, remainSeat1 = 23))
        assertEquals("voice_15m", VoiceClipLogic.selectClipName(predictTime1 = 15, threshold = 15, remainSeat1 = 23))
        assertEquals("voice_20m", VoiceClipLogic.selectClipName(predictTime1 = 20, threshold = 20, remainSeat1 = -1))
    }

    @Test
    fun nonStandardThresholdFallsBackToPredictTimeBucket() {
        // 1회 알림 기준(3·1분)이나 30분 기준 등은 남은 시간 구간으로 고른다
        assertEquals("voice_5m", VoiceClipLogic.selectClipName(predictTime1 = 3, threshold = 3, remainSeat1 = 12))
        assertEquals("voice_5m", VoiceClipLogic.selectClipName(predictTime1 = 6, threshold = 0, remainSeat1 = 12))
        assertEquals("voice_10m", VoiceClipLogic.selectClipName(predictTime1 = 7, threshold = 3, remainSeat1 = 12))
        assertEquals("voice_10m", VoiceClipLogic.selectClipName(predictTime1 = 12, threshold = 30, remainSeat1 = 12))
        assertEquals("voice_15m", VoiceClipLogic.selectClipName(predictTime1 = 13, threshold = 30, remainSeat1 = 12))
        assertEquals("voice_15m", VoiceClipLogic.selectClipName(predictTime1 = 17, threshold = 0, remainSeat1 = 12))
        assertEquals("voice_20m", VoiceClipLogic.selectClipName(predictTime1 = 18, threshold = 0, remainSeat1 = 12))
        assertEquals("voice_20m", VoiceClipLogic.selectClipName(predictTime1 = 23, threshold = 30, remainSeat1 = 12))
    }

    @Test
    fun clipFollowsRemainingTimeNotThresholdWhenTheyDisagree() {
        // 폴링이 밀려 기준(20분)을 한참 지나 3분 남았을 때 "이십 분 전이에요"가 나오지 않게 한다
        assertEquals("voice_5m", VoiceClipLogic.selectClipName(predictTime1 = 3, threshold = 20, remainSeat1 = 23))
        assertEquals("voice_10m", VoiceClipLogic.selectClipName(predictTime1 = 8, threshold = 5, remainSeat1 = 23))
        assertEquals("voice_15m", VoiceClipLogic.selectClipName(predictTime1 = 14, threshold = 20, remainSeat1 = 23))
    }

    @Test
    fun farBusWithoutStandardThresholdFallsBackToDefaultClip() {
        assertEquals("voice_default", VoiceClipLogic.selectClipName(predictTime1 = 24, threshold = 0, remainSeat1 = 23))
        assertEquals("voice_default", VoiceClipLogic.selectClipName(predictTime1 = 60, threshold = 30, remainSeat1 = -1))
    }

    @Test
    fun everyClipNameIsABundledRawResourceName() {
        val expected = listOf(
            "voice_soon", "voice_5m", "voice_10m", "voice_15m",
            "voice_20m", "voice_default", "voice_full"
        )
        assertEquals(expected, VoiceClipLogic.ALL_CLIPS)
        for (name in VoiceClipLogic.ALL_CLIPS) {
            assertTrue("소문자·숫자·밑줄만: $name", Regex("^voice_[a-z0-9_]+$").matches(name))
        }
    }

    // ───────── GlobalSettings · 백업 왕복 ─────────

    @Test
    fun globalSettingsRoundTripKeepsStrongVibeAndVoice() {
        val g = GlobalSettings(
            themeMode = 1,
            refreshSec = 60,
            locationOff = false,
            radiusM = 1000,
            soundOn = false,
            vibrateOn = true,
            skipHolidays = false,
            strongVibe = true,
            ttsOn = true
        )
        val back = GlobalSettings.fromJson(JSONObject(g.toJson().toString()))
        assertEquals(g, back)
        assertTrue(back.strongVibe)
        assertTrue(back.ttsOn)
        assertTrue(g.toJson().getBoolean("strongVibe"))
        assertTrue(g.toJson().getBoolean("ttsOn"))
    }

    @Test
    fun legacyGlobalSettingsDefaultStrongVibeAndVoiceOff() {
        // v0.7.0 백업에는 strongVibe·ttsOn 이 없다 → 기본(꺼짐)으로 읽는다
        val g = GlobalSettings.fromJson(JSONObject("""{"themeMode":0,"soundOn":false,"vibrateOn":false}"""))
        assertFalse(g.strongVibe)
        assertFalse(g.ttsOn)
        assertFalse(g.soundOn)
        assertFalse(g.vibrateOn)
    }

    @Test
    fun backupRoundTripKeepsNewAlertOptions() {
        val settings = listOf(
            BusSetting(
                id = "s1", routeId = "228000393", routeNm = "7007-1", directionLabel = "단국대 방면",
                stationId = "228001736", stationName = "단국대.치과병원", stationLat = 37.3, stationLng = 127.1,
                days = "2,3,4,5", startMin = 420, endMin = 540, alertMins = setOf(20, 10, 5), enabled = true
            )
        )
        val g = GlobalSettings(soundOn = true, vibrateOn = true, strongVibe = true, ttsOn = true)
        val decoded = BackupCodec.decode(BackupCodec.encode(settings, g, 1_700_000_000_000L))
        assertEquals(settings, decoded.settings)
        assertEquals(g, decoded.global)
        assertTrue(decoded.global!!.strongVibe)
        assertTrue(decoded.global!!.ttsOn)
    }
}
