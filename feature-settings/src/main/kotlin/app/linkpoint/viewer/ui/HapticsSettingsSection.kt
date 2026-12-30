package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.HapticsFacade
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt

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
        title = viewerStringResource("settings_gamepad_rumble_title", "Gamepad Rumble"),
        summary =
        stringResource(
            if (gamepadRumbleEnabled) {
                ViewerResourceBridge.stringResByName("settings_gamepad_rumble_summary_on", "Enabled — routes dual-motor rumble to the active Bluetooth controller on Android 12+")
            } else {
                ViewerResourceBridge.stringResByName("settings_gamepad_rumble_summary_off", "Disabled — world event haptics stay on the phone even while using a gamepad")
            },
        ),
        checked = gamepadRumbleEnabled,
        onCheckedChange = { enabled -> haptics.setGamepadRumbleEnabled(enabled) },
        enabled = hapticsEnabled && worldHapticsEnabled,
        modifier = Modifier.testTag("settings_gamepad_rumble_toggle"),
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_world_haptics_intensity_label", "World Haptics Intensity"),
        value = worldHapticsIntensity,
        onValueChange = { haptics.setWorldHapticsIntensity(it) },
        sliderModifier = Modifier.testTag("settings_world_haptics_intensity_slider"),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = viewerStringResource("settings_world_haptics_intensity_summary", "Scales the strength of phone waveforms and Bluetooth gamepad rumble for world events"),
        enabled = hapticsEnabled && worldHapticsEnabled && !worldHapticsQuietMode,
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_world_haptics_quiet_mode_title", "Quiet Mode"),
        summary =
        stringResource(
            if (worldHapticsQuietMode) {
                ViewerResourceBridge.stringResByName("settings_world_haptics_quiet_mode_summary_on", "Active — silences world event vibrations while keeping basic UI touch feedback")
            } else {
                ViewerResourceBridge.stringResByName("settings_world_haptics_quiet_mode_summary_off", "Off — world event vibrations follow your intensity slider and Do Not Disturb status")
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
        title = viewerStringResource("settings_wayfinding_haptics_title", "Haptic Spatial Compass"),
        summary = stringResource(
            if (wayfindingEnabled) {
                ViewerResourceBridge.stringResByName("settings_wayfinding_haptics_summary_on", "Bearing-lock detent, proximity pulses, and arrival cue for beacons, friends, and tour stops")
            } else {
                ViewerResourceBridge.stringResByName("settings_wayfinding_haptics_summary_off", "Off — beacons, tracked friends, and tour stops will not trigger compass haptics")
            },
        ),
        checked = wayfindingEnabled,
        onCheckedChange = { enabled -> haptics.setWayfindingHapticsEnabled(enabled) },
        enabled = hapticsEnabled,
        modifier = Modifier.testTag(toggleTestTag),
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_wayfinding_haptics_intensity_label", "Wayfinding Intensity"),
        value = wayfindingIntensity,
        onValueChange = { haptics.setWayfindingHapticsIntensity(it) },
        sliderModifier = Modifier.testTag(sliderTestTag),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = viewerStringResource("settings_wayfinding_haptics_intensity_summary", "Scales the strength of bearing-lock detents, proximity pulses, and arrival cues"),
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
        title = viewerStringResource("settings_music_beat_haptics_title", "Beat-Reactive Music Haptics"),
        summary = stringResource(
            if (beatHapticsEnabled) {
                ViewerResourceBridge.stringResByName("settings_music_beat_haptics_summary_on", "Enabled — live parcel music bass onsets pulse on your phone or gamepad while in the foreground")
            } else {
                ViewerResourceBridge.stringResByName("settings_music_beat_haptics_summary_off", "Off — parcel music streams will not trigger rhythmic beat vibrations")
            },
        ),
        checked = beatHapticsEnabled,
        onCheckedChange = { enabled -> haptics.setMusicBeatHapticsEnabled(enabled) },
        enabled = hapticsEnabled,
        modifier = Modifier.testTag(toggleTestTag),
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_music_beat_haptics_intensity_label", "Beat Haptics Intensity"),
        value = beatHapticsIntensity,
        onValueChange = { haptics.setMusicBeatHapticsIntensity(it) },
        sliderModifier = Modifier.testTag(sliderTestTag),
        valueRange = 0f..1f,
        steps = 9,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = viewerStringResource("settings_music_beat_haptics_intensity_summary", "Scales the strength of rhythmic bass pulses on your phone or Bluetooth gamepad"),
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
