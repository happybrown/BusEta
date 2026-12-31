package com.happybrown.busarrival

import android.media.AudioAttributes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePlaybackPolicyTest {

    @Test
    fun previewPlaysThroughMediaVolumeSoItIsAudibleInVibrateOrSilentMode() {
        // v0.7.1 버그: 미리 듣기도 USAGE_NOTIFICATION_EVENT 로 재생해 진동·무음 모드에서 들리지 않았다
        assertEquals(AudioAttributes.USAGE_MEDIA, VoicePlaybackPolicy.usage(isPreview = true))
        assertEquals(VoicePlaybackPolicy.USAGE_PREVIEW, VoicePlaybackPolicy.usage(isPreview = true))
    }

    @Test
    fun realAlertRespectsNotificationVolumeAndDoNotDisturb() {
        assertEquals(AudioAttributes.USAGE_NOTIFICATION_EVENT, VoicePlaybackPolicy.usage(isPreview = false))
        assertEquals(VoicePlaybackPolicy.USAGE_ALERT, VoicePlaybackPolicy.usage(isPreview = false))
    }

    @Test
    fun previewAndAlertNeverShareTheSameUsage() {
        assertNotEquals(VoicePlaybackPolicy.USAGE_PREVIEW, VoicePlaybackPolicy.USAGE_ALERT)
    }

    @Test
    fun everyClipIsPlayedAsSpeech() {
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, VoicePlaybackPolicy.CONTENT_TYPE)
    }

    @Test
    fun volumeHintIsShownOnlyForPreviewWhenMediaVolumeIsZero() {
        assertTrue(VoicePlaybackPolicy.previewNeedsVolumeHint(isPreview = true, mediaVolume = 0))
        assertFalse(VoicePlaybackPolicy.previewNeedsVolumeHint(isPreview = true, mediaVolume = 1))
        assertFalse(VoicePlaybackPolicy.previewNeedsVolumeHint(isPreview = true, mediaVolume = 15))
        // 실제 알림은 알림 볼륨을 존중하는 것이 정상이라 볼륨 안내를 띄우지 않는다
        assertFalse(VoicePlaybackPolicy.previewNeedsVolumeHint(isPreview = false, mediaVolume = 0))
    }
}
