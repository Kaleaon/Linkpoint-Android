package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import kotlin.math.roundToInt

/**
 * World-event and beat-reactive haptic controls rendered in Settings -> Controls.
 */
@Composable
internal fun WorldAndBeatHapticsSettingsControls(
    host: ViewerHost,
    hapticsEnabled: Boolean,
    worldHapticsEnabled: Boolean,
    gamepadRumbleEnabled: Boolean,
    worldHapticsIntensity: Float,
    worldHapticsQuietMode: Boolean,
) {
    ThemedSwitchRow(
        title = stringResource(R.string.settings_gamepad_rumble_title),
        summary =
        stringResource(
            if (gamepadRumbleEnabled) {
                R.string.settings_gamepad_rumble_summary_on
            } else {
                R.string.settings_gamepad_rumble_summary_off
            },
        ),
        checked = gamepadRumbleEnabled,
        onCheckedChange = { enabled -> host.setGamepadRumbleEnabled(enabled) },
        enabled = hapticsEnabled && worldHapticsEnabled,
        modifier = Modifier.testTag("settings_gamepad_rumble_toggle"),
    )
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_world_haptics_intensity_label),
        value = worldHapticsIntensity,
        onValueChange = { host.setWorldHapticsIntensity(it) },
        sliderModifier = Modifier.testTag("settings_world_haptics_intensity_slider"),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = stringResource(R.string.settings_world_haptics_intensity_summary),
        enabled = hapticsEnabled && worldHapticsEnabled && !worldHapticsQuietMode,
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_world_haptics_quiet_mode_title),
        summary =
        stringResource(
            if (worldHapticsQuietMode) {
                R.string.settings_world_haptics_quiet_mode_summary_on
            } else {
                R.string.settings_world_haptics_quiet_mode_summary_off
            },
        ),
        checked = worldHapticsQuietMode,
        onCheckedChange = { enabled -> host.setWorldHapticsQuietMode(enabled) },
        enabled = hapticsEnabled && worldHapticsEnabled,
        modifier = Modifier.testTag("settings_world_haptics_quiet_mode_toggle"),
    )
    MusicBeatHapticsSettingsControls(
        host = host,
        hapticsEnabled = hapticsEnabled,
        worldHapticsQuietMode = worldHapticsQuietMode,
    )
}

/**
 * Shared beat-reactive parcel music haptics toggle + intensity slider used by both
 * [SettingsScreen] and [SoundScreen].
 */
@Composable
internal fun MusicBeatHapticsSettingsControls(
    host: ViewerHost,
    hapticsEnabled: Boolean,
    worldHapticsQuietMode: Boolean,
    toggleTestTag: String = "settings_beat_haptics_toggle",
    sliderTestTag: String = "settings_beat_haptics_intensity_slider",
) {
    val beatHapticsEnabled by host.musicBeatHapticsEnabled.collectAsStateWithLifecycle()
    val beatHapticsIntensity by host.musicBeatHapticsIntensity.collectAsStateWithLifecycle()
    ThemedSwitchRow(
        title = stringResource(R.string.settings_music_beat_haptics_title),
        summary = stringResource(
            if (beatHapticsEnabled) {
                R.string.settings_music_beat_haptics_summary_on
            } else {
                R.string.settings_music_beat_haptics_summary_off
            },
        ),
        checked = beatHapticsEnabled,
        onCheckedChange = { enabled -> host.setMusicBeatHapticsEnabled(enabled) },
        enabled = hapticsEnabled,
        modifier = Modifier.testTag(toggleTestTag),
    )
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_music_beat_haptics_intensity_label),
        value = beatHapticsIntensity,
        onValueChange = { host.setMusicBeatHapticsIntensity(it) },
        sliderModifier = Modifier.testTag(sliderTestTag),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = stringResource(R.string.settings_music_beat_haptics_intensity_summary),
        enabled = hapticsEnabled && beatHapticsEnabled && !worldHapticsQuietMode,
    )
}

/**
 * Beat-reactive parcel music haptics controls wired for [SoundScreen].
 */
@Composable
internal fun SoundScreenBeatHapticsControls(host: ViewerHost) {
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val quietMode by host.worldHapticsQuietMode.collectAsStateWithLifecycle()
    MusicBeatHapticsSettingsControls(
        host = host,
        hapticsEnabled = hapticsEnabled,
        worldHapticsQuietMode = quietMode,
        toggleTestTag = "sound_beat_haptics_switch",
        sliderTestTag = "sound_beat_haptics_intensity_slider",
    )
}
