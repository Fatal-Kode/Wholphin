package com.github.damontecres.wholphin.test

import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.BackdropStyle
import com.github.damontecres.wholphin.preferences.PrefContentScale
import com.github.damontecres.wholphin.preferences.SubtitlePreferences
import com.github.damontecres.wholphin.preferences.resetSubtitles
import com.github.damontecres.wholphin.preferences.updateInterfacePreferences
import com.github.damontecres.wholphin.preferences.updatePlaybackPreferences
import com.github.damontecres.wholphin.preferences.updateScreensaverPreferences
import com.github.damontecres.wholphin.preferences.updateSubtitlePreferences
import com.github.damontecres.wholphin.preferences.withFixedOptions
import org.junit.Assert
import org.junit.Test

class TestFixedInterfacePreferences {
    @Test
    fun `Removed settings are reset to fixed defaults`() {
        val prefs =
            AppPreferences.getDefaultInstance()
                .updatePlaybackPreferences {
                    passOutProtectionMs = 7_200_000L
                    cinemaMode = true
                    globalContentScale = PrefContentScale.forNumber(2)
                }.updateInterfacePreferences {
                    backdropStyle = BackdropStyle.BACKDROP_NONE
                    showClock = false
                    hdrSubtitlesPreferences = SubtitlePreferences.newBuilder().setFontSize(60).build()
                }.updateScreensaverPreferences {
                    showClock = false
                }.updateSubtitlePreferences {
                    fontSize = 48
                    useSeparateHdr = true
                }.withFixedOptions()

        Assert.assertEquals(0L, prefs.playbackPreferences.passOutProtectionMs)
        Assert.assertFalse(prefs.playbackPreferences.cinemaMode)
        Assert.assertEquals(PrefContentScale.FIT, prefs.playbackPreferences.globalContentScale)
        Assert.assertEquals(BackdropStyle.BACKDROP_DYNAMIC_COLOR, prefs.interfacePreferences.backdropStyle)
        Assert.assertTrue(prefs.interfacePreferences.showClock)
        Assert.assertTrue(prefs.interfacePreferences.screensaverPreference.showClock)

        val subtitles = SubtitlePreferences.newBuilder().apply { resetSubtitles() }.build()
        Assert.assertEquals(subtitles, prefs.interfacePreferences.subtitlesPreferences)
        Assert.assertEquals(subtitles, prefs.interfacePreferences.hdrSubtitlesPreferences)
    }
}
