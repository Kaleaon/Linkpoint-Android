package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.HapticsFacade
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * World-event and beat-reactive haptic controls rendered in Settings -> Controls.
 */
@Composable
fun WorldAndBeatHapticsSettingsControls(
    haptics: HapticsFacade,
    hapticsEnabled: Boolean,
    worldHapticsEnabled: Boolean,
    gamepadRumbleEnabled: Boolean,
    worldHapticsIntensity: Float,
    worldHapticsQuietMode: Boolean,
) {
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_gamepad_rumble_title),
        summary =
        stringResource(
            if (gamepadRumbleEnabled) {
                FeatureSettingsR.string.settings_gamepad_rumble_summary_on
            } else {
                FeatureSettingsR.string.settings_gamepad_rumble_summary_off
            },
        ),
        checked = gamepadRumbleEnabled,
        onCheckedChange = { enabled -> haptics.setGamepadRumbleEnabled(enabled) },
        enabled = hapticsEnabled && worldHapticsEnabled,
        modifier = Modifier.testTag("settings_gamepad_rumble_toggle"),
    )
    ThemedLabeledSlider(
        label = stringResource(FeatureSettingsR.string.settings_world_haptics_intensity_label),
        value = worldHapticsIntensity,
        onValueChange = { haptics.setWorldHapticsIntensity(it) },
        sliderModifier = Modifier.testTag("settings_world_haptics_intensity_slider"),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = stringResource(FeatureSettingsR.string.settings_world_haptics_intensity_summary),
        enabled = hapticsEnabled && worldHapticsEnabled && !worldHapticsQuietMode,
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_world_haptics_quiet_mode_title),
        summary =
        stringResource(
            if (worldHapticsQuietMode) {
                FeatureSettingsR.string.settings_world_haptics_quiet_mode_summary_on
            } else {
                FeatureSettingsR.string.settings_world_haptics_quiet_mode_summary_off
            },
        ),
        checked = worldHapticsQuietMode,
        onCheckedChange = { enabled -> haptics.setWorldHapticsQuietMode(enabled) },
        enabled = hapticsEnabled && worldHapticsEnabled,
        modifier = Modifier.testTag("settings_world_haptics_quiet_mode_toggle"),
    )
    MusicBeatHapticsSettingsControls(
        haptics = haptics,
        hapticsEnabled = hapticsEnabled,
        worldHapticsQuietMode = worldHapticsQuietMode,
    )
    WayfindingHapticsSettingsControls(
        haptics = haptics,
        hapticsEnabled = hapticsEnabled,
        worldHapticsQuietMode = worldHapticsQuietMode,
    )
}

/**
 * Spatial wayfinding compass haptics toggle + intensity slider rendered in Settings -> Controls.
 */
@Composable
fun WayfindingHapticsSettingsControls(
    haptics: HapticsFacade,
    hapticsEnabled: Boolean,
    worldHapticsQuietMode: Boolean,
    toggleTestTag: String = "settings_wayfinding_haptics_toggle",
    sliderTestTag: String = "settings_wayfinding_haptics_intensity_slider",
) {
    val wayfindingEnabled by haptics.wayfindingHapticsEnabled.collectAsStateWithLifecycle()
    val wayfindingIntensity by haptics.wayfindingHapticsIntensity.collectAsStateWithLifecycle()
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_wayfinding_haptics_title),
        summary = stringResource(
            if (wayfindingEnabled) {
                FeatureSettingsR.string.settings_wayfinding_haptics_summary_on
            } else {
                FeatureSettingsR.string.settings_wayfinding_haptics_summary_off
            },
        ),
        checked = wayfindingEnabled,
        onCheckedChange = { enabled -> haptics.setWayfindingHapticsEnabled(enabled) },
        enabled = hapticsEnabled,
        modifier = Modifier.testTag(toggleTestTag),
    )
    ThemedLabeledSlider(
        label = stringResource(FeatureSettingsR.string.settings_wayfinding_haptics_intensity_label),
        value = wayfindingIntensity,
        onValueChange = { haptics.setWayfindingHapticsIntensity(it) },
        sliderModifier = Modifier.testTag(sliderTestTag),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = stringResource(FeatureSettingsR.string.settings_wayfinding_haptics_intensity_summary),
        enabled = hapticsEnabled && wayfindingEnabled && !worldHapticsQuietMode,
    )
}

/**
 * Shared beat-reactive parcel music haptics toggle + intensity slider used by both
 * [SettingsScreen] and [SoundScreen].
 */
@Composable
fun MusicBeatHapticsSettingsControls(
    haptics: HapticsFacade,
    hapticsEnabled: Boolean,
    worldHapticsQuietMode: Boolean,
    toggleTestTag: String = "settings_beat_haptics_toggle",
    sliderTestTag: String = "settings_beat_haptics_intensity_slider",
) {
    val beatHapticsEnabled by haptics.musicBeatHapticsEnabled.collectAsStateWithLifecycle()
    val beatHapticsIntensity by haptics.musicBeatHapticsIntensity.collectAsStateWithLifecycle()
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_music_beat_haptics_title),
        summary = stringResource(
            if (beatHapticsEnabled) {
                FeatureSettingsR.string.settings_music_beat_haptics_summary_on
            } else {
                FeatureSettingsR.string.settings_music_beat_haptics_summary_off
            },
        ),
        checked = beatHapticsEnabled,
        onCheckedChange = { enabled -> haptics.setMusicBeatHapticsEnabled(enabled) },
        enabled = hapticsEnabled,
        modifier = Modifier.testTag(toggleTestTag),
    )
    ThemedLabeledSlider(
        label = stringResource(FeatureSettingsR.string.settings_music_beat_haptics_intensity_label),
        value = beatHapticsIntensity,
        onValueChange = { haptics.setMusicBeatHapticsIntensity(it) },
        sliderModifier = Modifier.testTag(sliderTestTag),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = stringResource(FeatureSettingsR.string.settings_music_beat_haptics_intensity_summary),
        enabled = hapticsEnabled && beatHapticsEnabled && !worldHapticsQuietMode,
    )
}

/**
 * Beat-reactive parcel music haptics controls wired for [SoundScreen].
 */
@Composable
fun SoundScreenBeatHapticsControls(haptics: HapticsFacade) {
    val hapticsEnabled by haptics.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val quietMode by haptics.worldHapticsQuietMode.collectAsStateWithLifecycle()
    MusicBeatHapticsSettingsControls(
        haptics = haptics,
        hapticsEnabled = hapticsEnabled,
        worldHapticsQuietMode = quietMode,
        toggleTestTag = "sound_beat_haptics_switch",
        sliderTestTag = "sound_beat_haptics_intensity_slider",
    )
}
