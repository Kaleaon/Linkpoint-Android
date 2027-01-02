package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.FlycamState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal fun buildAppearanceUiAndControlsCatalogEntries(): List<QuickPrefsCatalogEntry> = listOf(
    // ---- Appearance & UI ----
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED,
        titleRes = R.string.world_quick_prefs_privacy_shield_title,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                QuickPrefsToggleState(
                    checked = privacyShield.isActive,
                    enabled = !privacyShield.screenRecordingActive,
                    summary = if (privacyShield.screenRecordingActive) {
                        stringResource(R.string.world_quick_prefs_privacy_shield_recording_summary)
                    } else {
                        null
                    },
                )
            },
            write = { host, enabled -> host.setPrivacyShieldManualEnabled(enabled) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS,
        titleRes = R.string.world_quick_prefs_lookat_hide_others_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.hideLookAtFromOthers.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setHideLookAtFromOthers(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_LOOKAT_DONT_SEND_ANY,
        titleRes = R.string.world_quick_prefs_lookat_dont_send_any_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.dontSendAnyLookAt.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setDontSendAnyLookAt(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_SHOW_SELECTION_BEAM,
        titleRes = R.string.world_quick_prefs_pointat_show_beam_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.showSelectionBeam.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setShowSelectionBeam(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_POINTAT_PRIVATE_TARGET,
        titleRes = R.string.world_quick_prefs_pointat_private_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.privatePointAtTarget.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setPrivatePointAtTarget(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_COMPACT_DENSITY_ENABLED,
        titleRes = R.string.world_quick_prefs_catalog_item_compact_density,
        control = quickPrefsSimpleToggle(
            read = { host -> host.compactDensityEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setCompactDensityEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "large_type_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_large_type,
        control = quickPrefsSimpleToggle(
            read = { host -> host.largeTypeEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setLargeTypeEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "reduce_motion_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_reduce_motion,
        control = quickPrefsSimpleToggle(
            read = { host -> host.reduceMotionEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setReduceMotionEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_favorites_bar",
        titleRes = R.string.world_quick_prefs_catalog_item_show_favorites_bar,
        control = quickPrefsSimpleToggle(
            read = { host -> host.showFavoritesBar.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setShowFavoritesBar(v) },
        ),
    ),
    // ---- Controls & Audio ----
    quickPrefsCatalogEntry(
        prefKey = "master_muted",
        titleRes = R.string.world_quick_prefs_audio_master_mute,
        control = quickPrefsSimpleToggle(
            read = { host -> host.audioSettings.collectAsStateWithLifecycle().value.masterMuted },
            write = { host, muted -> host.setAudio { it.copy(masterMuted = muted) } },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "ui_sounds_on",
        titleRes = R.string.world_quick_prefs_audio_ui_chimes,
        control = quickPrefsSimpleToggle(
            read = { host -> host.audioSettings.collectAsStateWithLifecycle().value.uiSoundsOn },
            write = { host, on -> host.setAudio { it.copy(uiSoundsOn = on) } },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "spoken_readout_enabled",
        titleRes = R.string.world_quick_prefs_audio_spoken_readout,
        control = quickPrefsSimpleToggle(
            read = { host -> host.audioSettings.collectAsStateWithLifecycle().value.spokenReadoutEnabled },
            write = { host, on -> host.setAudio { it.copy(spokenReadoutEnabled = on) } },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "handheld_gyro_enabled",
        titleRes = R.string.world_quick_prefs_gyro_look_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.handheldGyroEnabled.collectAsStateWithLifecycle().value },
            write = { host, on -> host.setHandheldGyroEnabled(on) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "disable_camera_constraints",
        titleRes = R.string.world_quick_prefs_disable_camera_constraints_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.disableCameraConstraints.collectAsStateWithLifecycle().value },
            write = { host, on -> host.setDisableCameraConstraints(on) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "flycam_enabled",
        titleRes = R.string.world_quick_prefs_flycam_enabled_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.flycamEnabled.collectAsStateWithLifecycle().value },
            write = { host, on -> host.setFlycamEnabled(on) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "flycam_speed_mps",
        titleRes = R.string.world_quick_prefs_flycam_speed_title,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = FlycamState.MIN_SPEED_METERS_PER_SEC,
            defaultMax = FlycamState.MAX_SPEED_METERS_PER_SEC,
            defaultStep = 0.5f,
            unit = SliderValueUnit.METERS,
            readValue = { host ->
                val v by host.flycamSpeedMetersPerSec.collectAsStateWithLifecycle()
                v
            },
            writeValue = { host, value -> host.setFlycamSpeedMetersPerSec(value) },
            valueFormatter = { value, locale ->
                String.format(locale, "%.1f m/s", value)
            },
            rangeFormatter = { min, max, locale ->
                "${String.format(locale, "%.1f", min)}–${String.format(locale, "%.1f", max)} m/s"
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "flycam_feathering",
        titleRes = R.string.world_quick_prefs_flycam_feathering_title,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = FlycamState.MIN_FEATHERING,
            defaultMax = FlycamState.MAX_FEATHERING,
            defaultStep = 0.05f,
            unit = SliderValueUnit.PERCENT,
            readValue = { host ->
                val v by host.flycamFeathering.collectAsStateWithLifecycle()
                v
            },
            writeValue = { host, value -> host.setFlycamFeathering(value) },
            valueFormatter = { value, locale ->
                "${LocaleFormatters.formatInteger((value * 100f).roundToInt(), locale)}%"
            },
            rangeFormatter = { min, max, locale ->
                "${LocaleFormatters.formatInteger((min * 100f).roundToInt(), locale)}–" +
                    "${LocaleFormatters.formatInteger((max * 100f).roundToInt(), locale)}%"
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "thumbstick_placement",
        titleRes = R.string.world_quick_prefs_thumbstick_section,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = ThumbstickPlacement.entries.map { placement ->
                QuickPrefsChoiceOption(id = placement.name.lowercase(), labelRes = placement.labelRes)
            },
            readSelectedId = { host ->
                val placement by host.thumbstickPlacement.collectAsStateWithLifecycle()
                placement.name.lowercase()
            },
            writeSelectedId = { host, id ->
                ThumbstickPlacement.entries.firstOrNull { it.name.lowercase() == id }
                    ?.let(host::setThumbstickPlacement)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "joystick_horizontal_mode",
        titleRes = R.string.world_quick_prefs_joystick_horizontal_section,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = JoystickHorizontalMode.entries.map { mode ->
                QuickPrefsChoiceOption(
                    id = mode.name.lowercase(),
                    labelRes = if (mode == JoystickHorizontalMode.STRAFE) {
                        FeatureWorldToolsR.string.world_joystick_mode_strafe
                    } else {
                        FeatureWorldToolsR.string.world_joystick_mode_turn
                    },
                )
            },
            readSelectedId = { host ->
                val mode by host.joystickHorizontalMode.collectAsStateWithLifecycle()
                mode.name.lowercase()
            },
            writeSelectedId = { host, id ->
                JoystickHorizontalMode.entries.firstOrNull { it.name.lowercase() == id }
                    ?.let(host::setJoystickHorizontalMode)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "double_tap_land_action",
        titleRes = R.string.world_quick_prefs_double_tap_land_section,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = DoubleTapLandAction.entries.map { action ->
                QuickPrefsChoiceOption(id = action.name.lowercase(), labelRes = action.labelRes)
            },
            readSelectedId = { host ->
                val action by host.doubleTapLandAction.collectAsStateWithLifecycle()
                action.name.lowercase()
            },
            writeSelectedId = { host, id ->
                DoubleTapLandAction.entries.firstOrNull { it.name.lowercase() == id }
                    ?.let(host::setDoubleTapLandAction)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "world_map_double_tap_teleport",
        titleRes = R.string.world_map_double_tap_teleport_title,
        control = quickPrefsSimpleToggle(
            read = { host -> host.worldMapDoubleTapTeleport.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setWorldMapDoubleTapTeleport(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_HUD_ONE_HANDED_MODE,
        titleRes = R.string.hud_layout_one_handed_label,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = OneHandedHudMode.entries.map { mode ->
                QuickPrefsChoiceOption(id = mode.key, labelRes = oneHandedModeLabelRes(mode))
            },
            readSelectedId = { host ->
                val hudLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
                hudLayout.oneHandedMode.key
            },
            writeSelectedId = { host, id ->
                OneHandedHudMode.entries.firstOrNull { it.key == id }
                    ?.let(host::setHudOneHandedMode)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "haptic_feedback_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_haptic_feedback,
        control = quickPrefsSimpleToggle(
            read = { host -> host.haptics.hapticFeedbackEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.haptics.setHapticFeedbackEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "quick_touch_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_quick_touch,
        control = quickPrefsSimpleToggle(
            read = { host -> host.quickTouchEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setQuickTouchEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_PLAY_TYPING_ANIMATION,
        titleRes = R.string.world_quick_prefs_catalog_item_play_typing_animation,
        control = quickPrefsSimpleToggle(
            read = { host -> host.playTypingAnimation.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setPlayTypingAnimation(v) },
        ),
    ),
)
