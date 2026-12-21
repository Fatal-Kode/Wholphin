package com.github.damontecres.wholphin.test

import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.AssPlaybackMode
import com.github.damontecres.wholphin.preferences.MediaExtensionStatus
import com.github.damontecres.wholphin.preferences.updateExperimentalPreferences
import com.github.damontecres.wholphin.preferences.updatePlaybackOverrides
import com.github.damontecres.wholphin.preferences.updatePlaybackPreferences
import com.github.damontecres.wholphin.preferences.withFixedOptions
import org.junit.Assert
import org.junit.Test

class TestFixedPlaybackPreferences {
    @Test
    fun `Legacy settings are forced to direct play defaults`() {
        val prefs =
            AppPreferences.getDefaultInstance()
                .updatePlaybackPreferences {
                    maxBitrate = 1L
                    refreshRateSwitching = false
                }.updatePlaybackOverrides {
                    maxResolution = 480
                    downmixStereo = true
                    ac3Supported = false
                    mediaExtensionsEnabled = MediaExtensionStatus.MES_DISABLED
                    directPlayPgs = false
                    assPlaybackMode = AssPlaybackMode.ASS_TRANSCODE
                }.updateExperimentalPreferences {
                    enabled = true
                    preferAc3Surround = true
                    disableAudioOffload = true
                    videoTunnelingEnabled = true
                }.withFixedOptions()

        val playback = prefs.playbackPreferences
        Assert.assertEquals(200L * 1024 * 1024, playback.maxBitrate)
        Assert.assertTrue(playback.refreshRateSwitching)
        val overrides = playback.overrides
        Assert.assertEquals(0, overrides.maxResolution)
        Assert.assertFalse(overrides.downmixStereo)
        Assert.assertTrue(overrides.ac3Supported)
        Assert.assertEquals(MediaExtensionStatus.MES_FALLBACK, overrides.mediaExtensionsEnabled)
        Assert.assertTrue(overrides.directPlayPgs)
        Assert.assertEquals(AssPlaybackMode.ASS_LIBASS, overrides.assPlaybackMode)
        Assert.assertFalse(prefs.experimentalPreferences.preferAc3Surround)
        Assert.assertFalse(prefs.experimentalPreferences.disableAudioOffload)
        Assert.assertFalse(prefs.experimentalPreferences.videoTunnelingEnabled)
    }

    @Test
    fun `Three configurable playback switches retain their values`() {
        for (value in listOf(false, true)) {
            val prefs =
                AppPreferences.getDefaultInstance()
                    .updatePlaybackPreferences {
                        dimHdrOsd = value
                        transcodeMixedNtsc = value
                        transcodeInterlacedSd = value
                    }.withFixedOptions()

            Assert.assertEquals(value, prefs.playbackPreferences.dimHdrOsd)
            Assert.assertEquals(value, prefs.playbackPreferences.transcodeMixedNtsc)
            Assert.assertEquals(value, prefs.playbackPreferences.transcodeInterlacedSd)
        }
    }
}
