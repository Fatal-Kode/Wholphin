package com.github.damontecres.wholphin.preferences

import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.ui.preferences.PreferenceValidation

object ExperimentalPreference {
    val VideoTunneling =
        AppSwitchPreference<AppPreferences>(
            title = R.string.video_tunneling,
            defaultValue = false,
            getter = { it.experimentalPreferences.videoTunnelingEnabled },
            setter = { prefs, value ->
                prefs.updateExperimentalPreferences { videoTunnelingEnabled = value }
            },
            summaryOn = R.string.enabled,
            summaryOff = R.string.disabled,
        )

    val PreferDolbyVisionOverHdr10Plus =
        AppSwitchPreference<AppPreferences>(
            title = R.string.prefer_dovi_over_hdr10_plus,
            defaultValue = false,
            getter = { it.experimentalPreferences.preferDolbyVisionOverHdr10Plus },
            setter = { prefs, value ->
                prefs.updateExperimentalPreferences { preferDolbyVisionOverHdr10Plus = value }
            },
            summary = R.string.prefer_dovi_over_hdr10_plus_summary,
        )

    val ConvertDolbyVisionProfile7 =
        AppSwitchPreference<AppPreferences>(
            title = R.string.convert_dovi_profile_7,
            defaultValue = false,
            getter = { it.experimentalPreferences.convertDolbyVisionProfile7 },
            setter = { prefs, value ->
                prefs.updateExperimentalPreferences { convertDolbyVisionProfile7 = value }
            },
            summary = R.string.convert_dovi_profile_7_summary,
        )

    val PlayDolbyVisionProfile7AsHdr10 =
        AppSwitchPreference<AppPreferences>(
            title = R.string.play_dovi_profile_7_as_hdr10,
            defaultValue = false,
            getter = { it.experimentalPreferences.playDolbyVisionProfile7AsHdr10 },
            setter = { prefs, value ->
                prefs.updateExperimentalPreferences { playDolbyVisionProfile7AsHdr10 = value }
            },
            summary = R.string.play_dovi_profile_7_as_hdr10_summary,
        )

    val DirectPlayInvalidDolbyVision =
        AppSwitchPreference<AppPreferences>(
            title = R.string.direct_play_invalid_dovi,
            defaultValue = false,
            getter = { it.experimentalPreferences.directPlayInvalidDolbyVision },
            setter = { prefs, value ->
                prefs.updateExperimentalPreferences { directPlayInvalidDolbyVision = value }
            },
            summary = R.string.direct_play_invalid_dovi_summary,
        )

    val PreferAc3ForSurround =
        AppSwitchPreference<AppPreferences>(
            title = R.string.prefer_ac3_for_surround,
            defaultValue = false,
            getter = { it.experimentalPreferences.preferAc3Surround },
            setter = { prefs, value ->
                prefs.updateExperimentalPreferences {
                    preferAc3Surround = value
                }
            },
            summary = R.string.prefer_ac3_for_surround_summary,
            validator = { prefs, value ->
                prefs.playbackPreferences.overrides.let {
                    if (value && !it.ac3Supported) {
                        PreferenceValidation.Invalid("AC3 support is not enabled")
                    } else if (value && it.downmixStereo) {
                        PreferenceValidation.Invalid("Always downmixing to stereo")
                    } else {
                        PreferenceValidation.Valid
                    }
                }
            },
        )

    val DisableAudioOffload =
        AppSwitchPreference<AppPreferences>(
            title = R.string.disable_audio_offload,
            defaultValue = false,
            getter = { it.experimentalPreferences.disableAudioOffload },
            setter = { prefs, value ->
                prefs.updateExperimentalPreferences { disableAudioOffload = value }
            },
            summary = R.string.disable_audio_offload_summary,
        )
}

/**
 * Get a value from [ExperimentalPreference] or null if not enabled
 */
fun <T> ExperimentalPreferences.get(block: ExperimentalPreferences.() -> T): T? = if (enabled) block.invoke(this) else null

fun ExperimentalPreferences.enabled(block: ExperimentalPreferences.() -> Boolean): Boolean = enabled && block.invoke(this)
