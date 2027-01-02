package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import android.view.ViewParent
import android.view.Window
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.ActionCategory
import app.linkpoint.viewer.input.ActionWheelActivationMode
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.input.CapturedInput
import app.linkpoint.viewer.input.GamepadButtonCatalog
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

private enum class ControlsSectionFilter(
    val label: String,
    @param:StringRes val labelRes: Int,
) {
    ALL("All", labelRes = FeatureSettingsR.string.enum_controls_section_filter_all),
    CONTROLLER("Visual Controller", labelRes = FeatureSettingsR.string.enum_controls_section_filter_controller),
    TUNING("Sensitivity & Axes", labelRes = FeatureSettingsR.string.enum_controls_section_filter_tuning),
    BINDINGS("Action List", labelRes = FeatureSettingsR.string.enum_controls_section_filter_bindings),
}

private sealed class CaptureTarget {
    data class KeyboardSlot(
        val action: WorldAction,
        val slot: Int,
    ) : CaptureTarget()

    data class GamepadSlot(
        val action: WorldAction,
    ) : CaptureTarget()
}

private data class PendingConflict(
    val target: CaptureTarget,
    val captured: CapturedInput,
    val conflictingAction: WorldAction? = null,
    val conflictingDesktopShortcut: DesktopShortcutEntry? = null,
)

/**
 * Full-featured **Controls & Keybindings** screen for hardware keyboards (defaulting to standard
 * Second Life viewer controls) and Bluetooth/USB game controllers with an interactive visual mapper.
 */
@Composable
fun ControlsSettingsScreen(host: ViewerHost) {
    val config by host.worldInput.config.collectAsStateWithLifecycle()
    val doubleTapLandAction by host.doubleTapLandAction.collectAsStateWithLifecycle()
    val alwaysFlyAfterTeleport by host.alwaysFlyAfterTeleport.collectAsStateWithLifecycle()
    val worldMapDoubleTapTeleport by host.worldMapDoubleTapTeleport.collectAsStateWithLifecycle()
    val gamepads by host.worldInput.connectedGamepads.collectAsStateWithLifecycle()
    val gamepadLive by host.worldInput.gamepadLive.collectAsStateWithLifecycle()
    val mouselookSelfVisibility by host.mouselookSelfVisibility.collectAsStateWithLifecycle()
    val showHudsInMouselook by host.showHudsInMouselook.collectAsStateWithLifecycle()
    val disableCameraConstraints by host.disableCameraConstraints.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    var sectionFilter by rememberSaveable { mutableStateOf(ControlsSectionFilter.ALL) }
    var selectedPadButtonCode by remember { mutableStateOf<Int?>(null) }
    var captureTarget by remember { mutableStateOf<CaptureTarget?>(null) }
    var conflict by remember { mutableStateOf<PendingConflict?>(null) }

    DisposableEffect(host.worldInput) {
        host.worldInput.visualMapperActive = true
        host.worldInput.refreshConnectedGamepads()
        onDispose {
            host.worldInput.visualMapperActive = false
        }
    }

    fun applyCapturedKeyboardChord(
        target: CaptureTarget.KeyboardSlot,
        chord: KeyChord,
    ) {
        val existing = config.findKeyConflict(target.action, chord)
        val desktopConflict = DesktopShortcutCatalog.findConflict(target.action, chord)
        if (existing != null || desktopConflict != null) {
            conflict = PendingConflict(
                target = target,
                captured = CapturedInput.Keyboard(chord),
                conflictingAction = existing,
                conflictingDesktopShortcut = desktopConflict,
            )
        } else {
            host.updateInputConfig(config.withKeyBinding(target.action, chord, target.slot))
        }
        captureTarget = null
    }

    fun applyCapturedGamepadButton(
        target: CaptureTarget.GamepadSlot,
        buttonCode: Int,
    ) {
        val existing = config.findGamepadConflict(target.action, buttonCode)
        if (existing != null) {
            conflict = PendingConflict(
                target = target,
                captured = CapturedInput.Gamepad(buttonCode),
                conflictingAction = existing,
            )
        } else {
            host.updateInputConfig(config.withGamepadBinding(target.action, buttonCode))
        }
        captureTarget = null
    }

    // Wire live hardware capture whenever a rebind dialog is open.
    DisposableEffect(captureTarget, config) {
        val target = captureTarget
        if (target != null) {
            host.worldInput.captureDialogButtonFocused = false
            host.worldInput.captureGamepadOnly = target is CaptureTarget.GamepadSlot
            host.worldInput.captureCancelListener = {
                captureTarget = null
            }
            host.worldInput.captureListener = { captured ->
                when (target) {
                    is CaptureTarget.KeyboardSlot -> {
                        if (captured is CapturedInput.Keyboard) {
                            applyCapturedKeyboardChord(target, captured.chord)
                        }
                    }

                    is CaptureTarget.GamepadSlot -> {
                        if (captured is CapturedInput.Gamepad) {
                            applyCapturedGamepadButton(target, captured.buttonCode)
                        }
                    }
                }
            }
        } else {
            host.worldInput.captureListener = null
            host.worldInput.captureCancelListener = null
            host.worldInput.captureDialogButtonFocused = false
            host.worldInput.captureGamepadOnly = false
        }
        onDispose {
            host.worldInput.captureListener = null
            host.worldInput.captureCancelListener = null
            host.worldInput.captureDialogButtonFocused = false
            host.worldInput.captureGamepadOnly = false
        }
    }

    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val disclosure = rememberSettingsSubSectionDisclosureState()
    val showController = sectionFilter == ControlsSectionFilter.ALL || sectionFilter == ControlsSectionFilter.CONTROLLER
    val showTuning = sectionFilter == ControlsSectionFilter.ALL || sectionFilter == ControlsSectionFilter.TUNING
    val showBindings = sectionFilter == ControlsSectionFilter.ALL || sectionFilter == ControlsSectionFilter.BINDINGS

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        ResponsiveLazyColumn(
            modifier = Modifier.fillMaxSize(),
            widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE, // guardrail-allow-wide-single-column: VisualControllerDiagram and VisualGamepadButtonPickerGrid need full workspace width
            applyShellOverlayBottomPadding = true,
        ) {
            item(key = "controls_section_filter") {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .then(
                            if (look.cardStackSpacing == 0.dp) {
                                Modifier.padding(bottom = look.listSpacing)
                            } else {
                                Modifier
                            },
                        ),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    for (tab in ControlsSectionFilter.entries) {
                        ThemedChip(
                            selected = sectionFilter == tab,
                            onClick = { sectionFilter = tab },
                            label = { Text(stringResource(tab.labelRes)) },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("controls_tab_${tab.name.lowercase()}"),
                        )
                    }
                }
            }

            item(key = "controls_device_status") {
                val hardwareInputOverrides = (if (!config.keyboardEnabled) 1 else 0) +
                    (if (!config.gamepadEnabled) 1 else 0) +
                    (if (config.automaticFly != InputConfig.DEFAULT.automaticFly) 1 else 0) +
                    (if (alwaysFlyAfterTeleport) 1 else 0) +
                    (if (config.tapTapHoldRun != InputConfig.DEFAULT.tapTapHoldRun) 1 else 0)
                ThemedAccordionSection(
                    title = stringResource(FeatureSettingsR.string.settings_controls_hardware_input_title),
                    summary =
                    if (gamepads.isEmpty()) {
                        stringResource(FeatureSettingsR.string.settings_controls_hardware_input_no_gamepad)
                    } else {
                        stringResource(
                            FeatureSettingsR.string.settings_controls_hardware_input_connected,
                            gamepads.joinToString(", "),
                        )
                    },
                    expanded = disclosure.isExpanded(SettingsSubSectionIds.CONTROLS_HARDWARE_INPUT),
                    onToggle = { disclosure.toggle(SettingsSubSectionIds.CONTROLS_HARDWARE_INPUT) },
                    activeCount = hardwareInputOverrides,
                    hasActiveOverride = hardwareInputOverrides > 0,
                    headerAccessory = {
                        ThemedIconButton(
                            onClick = { host.worldInput.refreshConnectedGamepads() },
                            modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("controls_refresh_gamepads"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(FeatureSettingsR.string.settings_controls_scan_controllers_cd))
                        }
                    },
                    modifier = Modifier.testTag("controls_accordion_hardware_input"),
                ) {
                    val onOffState = viewerStringResource("world_always_run_state_on", "On") to viewerStringResource("world_always_run_state_off", "Off")
                    ThemedSwitchRow(
                        title = stringResource(FeatureSettingsR.string.settings_controls_settings_hardware_keyboard_sl_standard),
                        summary = stringResource(FeatureSettingsR.string.settings_controls_settings_wasd_arrows_move_shift_a),
                        checked = config.keyboardEnabled,
                        onCheckedChange = { host.updateInputConfig(config.copy(keyboardEnabled = it)) },
                        leadingContent = {
                            Icon(LinkpointIcons.Comms.TypingInput, contentDescription = null, tint = cs.primary)
                        },
                        modifier = Modifier
                            .semantics(mergeDescendants = true) { stateDescription = if (config.keyboardEnabled) onOffState.first else onOffState.second }
                            .testTag("controls_keyboard_toggle"),
                    )

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    ThemedSwitchRow(
                        title = stringResource(FeatureSettingsR.string.settings_controls_settings_game_controller_second_life_twin),
                        summary = stringResource(FeatureSettingsR.string.settings_controls_settings_left_stick_moves_right_stick),
                        checked = config.gamepadEnabled,
                        onCheckedChange = { host.updateInputConfig(config.copy(gamepadEnabled = it)) },
                        leadingContent = {
                            Icon(LinkpointIcons.System.Gamepad, contentDescription = null, tint = cs.secondary)
                        },
                        modifier = Modifier
                            .semantics(mergeDescendants = true) { stateDescription = if (config.gamepadEnabled) onOffState.first else onOffState.second }
                            .testTag("controls_gamepad_toggle"),
                    )

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    ThemedSwitchRow(
                        title = viewerStringResource("settings_controls_automatic_fly_title", "Hold jump or crouch to fly"),
                        summary = viewerStringResource(
                            "settings_controls_automatic_fly_summary",
                            "Hold Jump while grounded to start flying, or hold Crouch while flying to land",
                        ),
                        checked = config.automaticFly,
                        onCheckedChange = { host.updateInputConfig(config.copy(automaticFly = it)) },
                        leadingContent = {
                            Icon(LinkpointIcons.Avatar.Fly, contentDescription = null, tint = cs.primary)
                        },
                        modifier = Modifier
                            .semantics(mergeDescendants = true) { stateDescription = if (config.automaticFly) onOffState.first else onOffState.second }
                            .testTag("controls_automatic_fly_toggle"),
                    )

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    ThemedSwitchRow(
                        title = stringResource(FeatureSettingsR.string.settings_controls_always_fly_after_teleport_title),
                        summary = stringResource(FeatureSettingsR.string.settings_controls_always_fly_after_teleport_summary),
                        checked = alwaysFlyAfterTeleport,
                        onCheckedChange = { host.setAlwaysFlyAfterTeleport(it) },
                        leadingContent = {
                            Icon(LinkpointIcons.Avatar.Fly, contentDescription = null, tint = cs.primary)
                        },
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {
                                stateDescription = if (alwaysFlyAfterTeleport) onOffState.first else onOffState.second
                            }
                            .testTag("controls_always_fly_after_teleport_toggle"),
                    )

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    ThemedSwitchRow(
                        title = viewerStringResource("settings_controls_tap_tap_hold_run_title", "Tap-tap-hold to run"),
                        summary = viewerStringResource(
                            "settings_controls_tap_tap_hold_run_summary",
                            "Double-tap and hold Forward on keyboard or controller to sprint temporarily",
                        ),
                        checked = config.tapTapHoldRun,
                        onCheckedChange = { host.updateInputConfig(config.copy(tapTapHoldRun = it)) },
                        leadingContent = {
                            Icon(LinkpointIcons.Avatar.Walk, contentDescription = null, tint = cs.secondary)
                        },
                        modifier = Modifier
                            .semantics(mergeDescendants = true) { stateDescription = if (config.tapTapHoldRun) onOffState.first else onOffState.second }
                            .testTag("controls_tap_tap_hold_run_toggle"),
                    )
                }
            }

            item(key = "controls_double_tap_land") {
                val doubleTapOverrides = (if (doubleTapLandAction != DoubleTapLandAction.NONE) 1 else 0) +
                    (if (worldMapDoubleTapTeleport) 1 else 0)
                ThemedAccordionSection(
                    title = viewerStringResource("world_quick_prefs_double_tap_land_section", "Double-Tap on Land"),
                    summary = stringResource(FeatureSettingsR.string.world_quick_prefs_double_tap_land_summary),
                    expanded = disclosure.isExpanded(SettingsSubSectionIds.CONTROLS_DOUBLE_TAP_LAND),
                    onToggle = { disclosure.toggle(SettingsSubSectionIds.CONTROLS_DOUBLE_TAP_LAND) },
                    activeCount = doubleTapOverrides,
                    hasActiveOverride = doubleTapOverrides > 0,
                    modifier = Modifier.testTag("controls_accordion_double_tap_land"),
                ) {
                    FlowRow(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        for (action in DoubleTapLandAction.entries) {
                            ThemedChip(
                                selected = doubleTapLandAction == action,
                                onClick = { host.setDoubleTapLandAction(action) },
                                label = { Text(stringResource(action.labelRes)) },
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("controls_double_tap_land_${action.name.lowercase()}"),
                            )
                        }
                    }

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    val onOffState = viewerStringResource("world_always_run_state_on", "On") to viewerStringResource("world_always_run_state_off", "Off")
                    ThemedSwitchRow(
                        title = viewerStringResource("world_map_double_tap_teleport_title", "Double-tap World Map to teleport"),
                        summary = viewerStringResource(
                            "world_map_double_tap_teleport_summary",
                            "Teleport immediately when you double-tap an online region",
                        ),
                        checked = worldMapDoubleTapTeleport,
                        onCheckedChange = host::setWorldMapDoubleTapTeleport,
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {
                                stateDescription = if (worldMapDoubleTapTeleport) onOffState.first else onOffState.second
                            }
                            .testTag("controls_world_map_double_tap_teleport_toggle"),
                    )
                }
            }

            if (showController) {
                item(key = "controls_visual_gamepad") {
                    VisualGameControllerPanel(
                        config = config,
                        connectedGamepads = gamepads,
                        liveState = gamepadLive,
                        selectedButtonCode = selectedPadButtonCode,
                        onSelectButton = { buttonCode -> selectedPadButtonCode = buttonCode },
                        onApplyPreset = { preset -> host.updateInputConfig(config.withGamepadPreset(preset)) },
                        onChangeLeftStickMode = { mode -> host.updateInputConfig(config.copy(leftStickMode = mode)) },
                        onClearAllGamepad = {
                            val previousConfig = config
                            host.updateInputConfig(
                                config.copy(gamepadBindings = WorldAction.entries.associateWith { 0 }),
                            )
                            val msg = ctx.getString(FeatureSettingsR.string.settings_controls_clear_pad_undo)
                            val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                            scope.launch {
                                showUndoSnackbar(snack, msg, undoLabel) {
                                    host.updateInputConfig(previousConfig)
                                }
                            }
                        },
                    )
                }

                item(key = "controls_action_wheel") {
                    ControlsActionWheelAccordion(
                        config = config,
                        disclosure = disclosure,
                        onUpdateConfig = host::updateInputConfig,
                    )
                }
            }

            if (showTuning) {
                item(key = "controls_tuning") {
                    val tuningOverrides = (if (config.stickDeadzone != InputConfig.DEFAULT.stickDeadzone) 1 else 0) +
                        (if (config.lookSensitivity != InputConfig.DEFAULT.lookSensitivity) 1 else 0) +
                        (if (config.turnSpeedRadPerSec != InputConfig.DEFAULT.turnSpeedRadPerSec) 1 else 0) +
                        (if (config.invertLookY) 1 else 0) +
                        (if (config.invertLookX) 1 else 0) +
                        (if (disableCameraConstraints) 1 else 0) +
                        (if (mouselookSelfVisibility != MouselookSelfVisibility.HIDE_ALL) 1 else 0) +
                        (if (!showHudsInMouselook) 1 else 0)
                    ThemedAccordionSection(
                        title = stringResource(FeatureSettingsR.string.settings_controls_sensitivity_axes_title),
                        expanded = disclosure.isExpanded(SettingsSubSectionIds.CONTROLS_SENSITIVITY_AXES),
                        onToggle = { disclosure.toggle(SettingsSubSectionIds.CONTROLS_SENSITIVITY_AXES) },
                        activeCount = tuningOverrides,
                        hasActiveOverride = tuningOverrides > 0,
                        modifier = Modifier.testTag("controls_accordion_sensitivity_axes"),
                    ) {
                        val deadzonePct = (config.stickDeadzone * 100f).roundToInt()
                        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                            Text(
                                stringResource(FeatureSettingsR.string.settings_controls_settings_stick_deadzone, deadzonePct),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            ThemedLabeledSlider(
                                label = stringResource(FeatureSettingsR.string.settings_controls_stick_deadzone),
                                value = config.stickDeadzone,
                                onValueChange = { host.updateInputConfig(config.copy(stickDeadzone = it)) },
                                valueRange = 0.04f..0.40f,
                                valueFormatter = { "$deadzonePct%" },
                                showHeader = false,
                                sliderModifier = Modifier.testTag("controls_deadzone_slider"),
                            )
                        }

                        val sensitivityFormatted = viewerStringResource("settings_controls_unit_multiplier", "%1\$s×", LocaleFormatters.formatDecimal(config.lookSensitivity, decimals = 2))
                        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                            Text(
                                stringResource(
                                    FeatureSettingsR.string.settings_controls_settings_camera_look_sensitivity,
                                    sensitivityFormatted,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            ThemedLabeledSlider(
                                label = stringResource(FeatureSettingsR.string.settings_controls_camera_look_sensitivity),
                                value = config.lookSensitivity,
                                onValueChange = { host.updateInputConfig(config.copy(lookSensitivity = it)) },
                                valueRange = 0.25f..2.5f,
                                valueFormatter = { sensitivityFormatted },
                                showHeader = false,
                                sliderModifier = Modifier.testTag("controls_sensitivity_slider"),
                            )
                        }

                        val turnSpeedFormatted = viewerStringResource("settings_controls_unit_rad_per_sec", "%1\$s rad/s", LocaleFormatters.formatDecimal(config.turnSpeedRadPerSec, decimals = 1))
                        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                            Text(
                                stringResource(
                                    FeatureSettingsR.string.settings_controls_settings_keyboard_stick_turn_speed,
                                    turnSpeedFormatted,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            ThemedLabeledSlider(
                                label = stringResource(FeatureSettingsR.string.settings_controls_keyboard_turn_speed),
                                value = config.turnSpeedRadPerSec,
                                onValueChange = { host.updateInputConfig(config.copy(turnSpeedRadPerSec = it)) },
                                valueRange = 0.8f..4.0f,
                                valueFormatter = { turnSpeedFormatted },
                                showHeader = false,
                                sliderModifier = Modifier.testTag("controls_turn_speed_slider"),
                            )
                        }

                        val onOffState = viewerStringResource("world_always_run_state_on", "On") to viewerStringResource("world_always_run_state_off", "Off")
                        ThemedSwitchRow(
                            title = stringResource(FeatureSettingsR.string.settings_controls_settings_invert_look_y_pitch),
                            checked = config.invertLookY,
                            onCheckedChange = { host.updateInputConfig(config.copy(invertLookY = it)) },
                            modifier = Modifier
                                .semantics(mergeDescendants = true) { stateDescription = if (config.invertLookY) onOffState.first else onOffState.second }
                                .testTag("controls_invert_y_toggle"),
                        )

                        ThemedSwitchRow(
                            title = stringResource(FeatureSettingsR.string.settings_controls_settings_invert_look_x_yaw),
                            checked = config.invertLookX,
                            onCheckedChange = { host.updateInputConfig(config.copy(invertLookX = it)) },
                            modifier = Modifier
                                .semantics(mergeDescendants = true) { stateDescription = if (config.invertLookX) onOffState.first else onOffState.second }
                                .testTag("controls_invert_x_toggle"),
                        )

                        ThemedSwitchRow(
                            title = viewerStringResource("world_quick_prefs_disable_camera_constraints_title", "Disable Camera Constraints"),
                            summary = viewerStringResource("world_quick_prefs_disable_camera_constraints_summary", "Zoom up to 496m and bypass simulator barriers. RLVa locks still apply."),
                            checked = disableCameraConstraints,
                            onCheckedChange = host::setDisableCameraConstraints,
                            modifier = Modifier
                                .semantics(mergeDescendants = true) { stateDescription = if (disableCameraConstraints) onOffState.first else onOffState.second }
                                .testTag("controls_disable_camera_constraints_toggle"),
                        )

                        ThemedHorizontalDivider()

                        MouselookVisibilitySelector(
                            selected = mouselookSelfVisibility,
                            onSelect = host::setMouselookSelfVisibility,
                            testTagPrefix = "controls_mouselook_visibility",
                        )

                        ThemedHorizontalDivider()

                        ThemedSwitchRow(
                            title = stringResource(FeatureSettingsR.string.settings_show_huds_in_mouselook_title),
                            summary = stringResource(FeatureSettingsR.string.settings_show_huds_in_mouselook_summary),
                            checked = showHudsInMouselook,
                            onCheckedChange = host::setShowHudsInMouselook,
                            modifier = Modifier
                                .semantics(mergeDescendants = true) { stateDescription = if (showHudsInMouselook) onOffState.first else onOffState.second }
                                .testTag("controls_show_huds_in_mouselook_toggle"),
                        )
                    }
                }
            }

            if (showBindings) {
                item(key = "controls_reset_bar") {
                    AdaptiveCompactEntityHeader(
                        title = {
                            Text(
                                stringResource(FeatureSettingsR.string.settings_controls_settings_tap_any_key_or_controller),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        },
                        trailing = {
                            ThemedButton(
                                onClick = {
                                    val previousConfig = config
                                    host.updateInputConfig(InputConfig.DEFAULT)
                                    val msg = ctx.getString(FeatureSettingsR.string.settings_controls_reset_defaults_undo)
                                    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                                    scope.launch {
                                        showUndoSnackbar(snack, msg, undoLabel) {
                                            host.updateInputConfig(previousConfig)
                                        }
                                    }
                                },
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("controls_reset_defaults_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(FeatureSettingsR.string.settings_controls_settings_reset_sl_defaults))
                            }
                        },
                    )
                }

                for (cat in ActionCategory.entries) {
                    item(key = "cat_${cat.name}") {
                        ThemedSectionTitle(
                            stringResource(cat.labelRes),
                            modifier = Modifier.padding(top = LocalLinkpointDensity.current.compactSpacing),
                        )
                    }
                    val actionsInCat = WorldAction.entries.filter { it.category == cat }
                    items(actionsInCat, key = { it.name }) { action ->
                        val chords = config.keyBindings[action].orEmpty()
                        val gpCode = config.gamepadBindings[action] ?: 0
                        BindingRow(
                            action = action,
                            primaryKey = chords.getOrNull(0),
                            secondaryKey = chords.getOrNull(1),
                            gamepadCode = gpCode,
                            onEditPrimary = { captureTarget = CaptureTarget.KeyboardSlot(action, 0) },
                            onEditSecondary = { captureTarget = CaptureTarget.KeyboardSlot(action, 1) },
                            onEditGamepad = { captureTarget = CaptureTarget.GamepadSlot(action) },
                        )
                    }
                }
            }

            item(key = "controls_bottom_spacer") { Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing)) }
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    // Visual controller hotspot -> action assignment dialog
    val activePadCode = selectedPadButtonCode
    val activePadSpec = activePadCode?.let { GamepadButtonCatalog.byKeyCode(it) }
    if (activePadSpec != null) {
        AssignGamepadButtonDialog(
            buttonSpec = activePadSpec,
            config = config,
            onBindAction = { chosenAction ->
                host.updateInputConfig(config.withGamepadButtonMapped(activePadSpec.keyCode, chosenAction))
                selectedPadButtonCode = null
            },
            onDismiss = { selectedPadButtonCode = null },
        )
    }

    // Live hardware key/button capture modal (Escape/Back cancels; Tab navigates buttons)
    val activeCapture = captureTarget
    if (activeCapture != null) {
        val focusedButtons = remember(activeCapture) { HashSet<String>() }

        fun trackButtonFocus(
            buttonId: String,
            focused: Boolean,
        ) {
            if (focused) focusedButtons.add(buttonId) else focusedButtons.remove(buttonId)
            host.worldInput.captureDialogButtonFocused = focusedButtons.isNotEmpty()
        }

        val actionLabel =
            when (activeCapture) {
                is CaptureTarget.KeyboardSlot -> {
                    val slotLabel =
                        stringResource(
                            if (activeCapture.slot == 0) {
                                ViewerResourceBridge.stringResByName("settings_controls_capture_slot_primary", "Primary")
                            } else {
                                ViewerResourceBridge.stringResByName("settings_controls_capture_slot_alt", "Alt")
                            },
                        )
                    viewerStringResource(
                        "settings_controls_capture_action_keyboard",
                        "%1\$s (%2\$s Key)",
                        stringResource(activeCapture.action.labelRes),
                        slotLabel,
                    )
                }

                is CaptureTarget.GamepadSlot -> {
                    viewerStringResource(
                        "settings_controls_capture_action_controller",
                        "%1\$s (Controller Button)",
                        stringResource(activeCapture.action.labelRes),
                    )
                }
            }
        val prompt =
            stringResource(
                when (activeCapture) {
                    is CaptureTarget.KeyboardSlot -> ViewerResourceBridge.stringResByName("settings_controls_capture_keyboard_prompt", "Press any hardware key or modifier chord (Ctrl / Alt / Shift + Key). Press Esc to cancel or Tab to navigate dialog actions.")
                    is CaptureTarget.GamepadSlot -> ViewerResourceBridge.stringResByName("settings_controls_capture_gamepad_prompt", "Press any button on your Bluetooth or USB controller, or pick a button visually below.")
                },
            )
        ThemedDialog(
            title = stringResource(FeatureSettingsR.string.settings_controls_settings_rebind, actionLabel),
            onDismissRequest = { captureTarget = null },
            dismissButton = {
                ThemedButton(
                    onClick = {
                        when (activeCapture) {
                            is CaptureTarget.KeyboardSlot -> {
                                host.updateInputConfig(
                                    config.withKeyBinding(activeCapture.action, null, activeCapture.slot),
                                )
                            }

                            is CaptureTarget.GamepadSlot -> {
                                host.updateInputConfig(
                                    config.withGamepadBinding(activeCapture.action, 0),
                                )
                            }
                        }
                        captureTarget = null
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .onFocusChanged { trackButtonFocus("clear", it.isFocused) }
                        .testTag("controls_capture_clear"),
                    variant = ThemedButtonVariant.TEXT,
                ) { Text(stringResource(FeatureSettingsR.string.settings_controls_settings_clear_binding)) }
            },
            confirmButton = {
                ThemedButton(
                    onClick = { captureTarget = null },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .onFocusChanged { trackButtonFocus("cancel", it.isFocused) }
                        .testTag("controls_capture_cancel"),
                    variant = ThemedButtonVariant.TEXT,
                ) { Text(viewerStringResource("settings_cache_settings_cancel", "Cancel")) }
            },
        ) {
            val contentCs = MaterialTheme.colorScheme
            val dialogView = LocalView.current
            val dialogWindow = remember(dialogView) { findDialogWindow(dialogView) }
            DisposableEffect(dialogWindow, host.worldInput) {
                val baseCallback = dialogWindow?.callback
                if (dialogWindow == null || baseCallback == null) {
                    onDispose { }
                } else {
                    val wrappedCallback =
                        FeatureSettingsHostBridge.host.wrapKeyInterceptingWindowCallback(
                            baseCallback = baseCallback,
                            onGenericMotionEvent = host.worldInput::onGenericMotionEvent,
                            onKeyEvent = host.worldInput::onKeyEvent,
                        )
                    dialogWindow.callback = wrappedCallback
                    onDispose {
                        if (dialogWindow.callback === wrappedCallback) {
                            dialogWindow.callback = baseCallback
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                Text(prompt, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(FeatureSettingsR.string.settings_controls_settings_listening_for_hardware_input),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.primary,
                )
                if (activeCapture is CaptureTarget.KeyboardSlot) {
                    ThemedFlowActionRow(
                        horizontalSpacing = density.listSpacing,
                        verticalSpacing = density.listSpacing,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedButton(
                            onClick = {
                                applyCapturedKeyboardChord(
                                    activeCapture,
                                    KeyChord(KeyEvent.KEYCODE_ESCAPE),
                                )
                            },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .onFocusChanged { trackButtonFocus("bind_esc", it.isFocused) }
                                .testTag("controls_capture_bind_esc"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) { Text(stringResource(FeatureSettingsR.string.settings_controls_settings_bind_esc)) }
                        ThemedButton(
                            onClick = {
                                applyCapturedKeyboardChord(
                                    activeCapture,
                                    KeyChord(KeyEvent.KEYCODE_ESCAPE, shift = true),
                                )
                            },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .onFocusChanged { trackButtonFocus("bind_shift_esc", it.isFocused) }
                                .testTag("controls_capture_bind_shift_esc"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) { Text(stringResource(FeatureSettingsR.string.settings_controls_settings_bind_shift_esc)) }
                        ThemedButton(
                            onClick = { applyCapturedKeyboardChord(activeCapture, KeyChord(KeyEvent.KEYCODE_TAB)) },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .onFocusChanged { trackButtonFocus("bind_tab", it.isFocused) }
                                .testTag("controls_capture_bind_tab"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) { Text(stringResource(FeatureSettingsR.string.settings_controls_settings_bind_tab)) }
                    }
                } else if (activeCapture is CaptureTarget.GamepadSlot) {
                    VisualGamepadButtonPickerGrid(
                        action = activeCapture.action,
                        config = config,
                        pressedButtons = gamepadLive.pressedButtons,
                        onPickButtonCode = { code -> applyCapturedGamepadButton(activeCapture, code) },
                        onButtonFocusChanged = { code, focused -> trackButtonFocus("visual_pick_pad_$code", focused) },
                    )
                }
            }
        }
    }

    // Binding conflict resolution dialog (Overwrite / Cancel)
    val activeConflict = conflict
    if (activeConflict != null) {
        val inputDesc =
            when (val c = activeConflict.captured) {
                is CapturedInput.Keyboard -> c.chord.displayLabel()
                is CapturedInput.Gamepad -> KeyChord.gamepadButtonLabel(c.buttonCode)
            }
        ThemedDialog(
            title = stringResource(FeatureSettingsR.string.settings_controls_settings_binding_conflict),
            onDismissRequest = { conflict = null },
            dismissButton = {
                ThemedButton(
                    onClick = { conflict = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.TEXT,
                ) { Text(viewerStringResource("settings_cache_settings_cancel", "Cancel")) }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        when (val t = activeConflict.target) {
                            is CaptureTarget.KeyboardSlot -> {
                                val chord = (activeConflict.captured as CapturedInput.Keyboard).chord
                                host.updateInputConfig(
                                    config.withKeyBinding(t.action, chord, t.slot, replaceConflict = true),
                                )
                            }

                            is CaptureTarget.GamepadSlot -> {
                                val btn = (activeConflict.captured as CapturedInput.Gamepad).buttonCode
                                host.updateInputConfig(config.withGamepadBinding(t.action, btn, replaceConflict = true))
                            }
                        }
                        conflict = null
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("controls_conflict_overwrite"),
                ) { Text(stringResource(FeatureSettingsR.string.settings_controls_settings_overwrite)) }
            },
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                val conflictingAction = activeConflict.conflictingAction
                if (conflictingAction != null) {
                    Text(
                        stringResource(
                            FeatureSettingsR.string.settings_controls_settings_is_already_assigned_to_reassign,
                            inputDesc,
                            stringResource(conflictingAction.labelRes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                val conflictingDesktop = activeConflict.conflictingDesktopShortcut
                if (conflictingDesktop != null) {
                    Text(
                        stringResource(
                            FeatureSettingsR.string.settings_controls_settings_desktop_shortcut_conflict,
                            inputDesc,
                            stringResource(conflictingDesktop.labelRes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = frostedCs.error,
                        modifier = Modifier.testTag("controls_desktop_conflict_warning"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ControlsActionWheelAccordion(
    config: InputConfig,
    disclosure: SettingsSubSectionDisclosureState,
    onUpdateConfig: (InputConfig) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val normalizedSlots = remember(config.actionWheelSlots) {
        ActionWheelCategory.normalizeSlots(config.actionWheelSlots)
    }
    val actionWheelOverrides = (if (config.actionWheelMode != InputConfig.DEFAULT.actionWheelMode) 1 else 0) +
        (if (normalizedSlots != ActionWheelCategory.DEFAULT_SLOTS) 1 else 0)
    ThemedAccordionSection(
        title = stringResource(FeatureSettingsR.string.settings_controls_action_wheel_title),
        summary = stringResource(FeatureSettingsR.string.settings_controls_action_wheel_subtitle),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.CONTROLS_ACTION_WHEEL),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.CONTROLS_ACTION_WHEEL) },
        activeCount = actionWheelOverrides,
        hasActiveOverride = actionWheelOverrides > 0,
        modifier = Modifier.testTag("controls_accordion_action_wheel"),
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_controls_action_wheel_mode_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            for (mode in ActionWheelActivationMode.entries) {
                ThemedChip(
                    selected = config.actionWheelMode == mode,
                    onClick = { onUpdateConfig(config.copy(actionWheelMode = mode)) },
                    label = { Text(stringResource(mode.labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("controls_action_wheel_mode_${mode.name.lowercase()}"),
                )
            }
        }
        Text(
            text = stringResource(config.actionWheelMode.summaryRes),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_controls_action_wheel_slots_label),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_controls_action_wheel_slots_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            ThemedButton(
                onClick = {
                    onUpdateConfig(
                        config.withActionWheelSlots(ActionWheelCategory.DEFAULT_SLOTS),
                    )
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("controls_action_wheel_reset_slots"),
            ) {
                Text(stringResource(FeatureSettingsR.string.settings_controls_action_wheel_reset_slots))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
            normalizedSlots.forEachIndexed { index, category ->
                val slotLabel = stringResource(actionWheelCategoryLabelRes(category))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("controls_action_wheel_slot_row_$index"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = "${index + 1}. $slotLabel",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedIconButton(
                        onClick = {
                            val prevIndex = (index + normalizedSlots.size - 1) % normalizedSlots.size
                            onUpdateConfig(config.swapActionWheelSlots(index, prevIndex))
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("controls_action_wheel_slot_prev_$index"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronLeft,
                            contentDescription = stringResource(
                                FeatureSettingsR.string.settings_controls_action_wheel_move_prev_cd,
                                slotLabel,
                            ),
                        )
                    }
                    ThemedIconButton(
                        onClick = {
                            val nextIndex = (index + 1) % normalizedSlots.size
                            onUpdateConfig(config.swapActionWheelSlots(index, nextIndex))
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("controls_action_wheel_slot_next_$index"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = stringResource(
                                FeatureSettingsR.string.settings_controls_action_wheel_move_next_cd,
                                slotLabel,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BindingRow(
    action: WorldAction,
    primaryKey: KeyChord?,
    secondaryKey: KeyChord?,
    gamepadCode: Int,
    onEditPrimary: () -> Unit,
    onEditSecondary: () -> Unit,
    onEditGamepad: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val unboundLabel = viewerStringResource("settings_controls_binding_unbound", "Unbound")
    val boundLabel = viewerStringResource("settings_controls_binding_bound", "Bound")
    val primaryVisibleLabel = primaryKey?.displayLabel() ?: unboundLabel
    val secondaryVisibleLabel = secondaryKey?.displayLabel() ?: viewerStringResource("settings_controls_binding_add_alt", "+ Alt")
    val gamepadVisibleLabel = if (gamepadCode != 0) KeyChord.gamepadButtonLabel(gamepadCode) else viewerStringResource("settings_controls_binding_pad_none", "Pad —")
    val primaryState = if (primaryKey != null) boundLabel else unboundLabel
    val secondaryState = if (secondaryKey != null) boundLabel else unboundLabel
    val gamepadState = if (gamepadCode != 0) boundLabel else unboundLabel

    ThemedSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = density.cardPadding,
                ),
                vertical = density.rowVerticalPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val actionText = stringResource(action.labelRes)
            Text(
                text = actionText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {},
            )
            val primaryKeyCd = viewerStringResource("settings_controls_primary_key_cd", "%1\$s, %2\$s Primary Key", primaryVisibleLabel, actionText)
            val alternateKeyCd = viewerStringResource("settings_controls_alternate_key_cd", "%1\$s, %2\$s Alternate Key", secondaryVisibleLabel, actionText)
            val gamepadButtonCd = viewerStringResource("settings_controls_gamepad_button_cd", "%1\$s, %2\$s Controller Button", gamepadVisibleLabel, actionText)
            val rebindPrimaryLabel = viewerStringResource("settings_controls_rebind_primary_action", "Rebind %1\$s Primary Key", actionText)
            val rebindAlternateLabel = viewerStringResource("settings_controls_rebind_alternate_action", "Rebind %1\$s Alternate Key", actionText)
            val rebindControllerLabel = viewerStringResource("settings_controls_rebind_controller_action", "Rebind %1\$s Controller Button", actionText)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    label = primaryVisibleLabel,
                    onClick = onEditPrimary,
                    icon = LinkpointIcons.Comms.TypingInput,
                    active = primaryKey != null,
                    role = Role.Button,
                    accessibilityLabel = primaryKeyCd,
                    stateDescription = primaryState,
                    onClickLabel = rebindPrimaryLabel,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bind_key_primary_${action.name.lowercase()}"),
                )
                ThemedChip(
                    label = secondaryVisibleLabel,
                    onClick = onEditSecondary,
                    active = secondaryKey != null,
                    role = Role.Button,
                    accessibilityLabel = alternateKeyCd,
                    stateDescription = secondaryState,
                    onClickLabel = rebindAlternateLabel,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bind_key_secondary_${action.name.lowercase()}"),
                )
                ThemedChip(
                    label = gamepadVisibleLabel,
                    onClick = onEditGamepad,
                    icon = LinkpointIcons.System.Gamepad,
                    active = gamepadCode != 0,
                    role = Role.Button,
                    accessibilityLabel = gamepadButtonCd,
                    stateDescription = gamepadState,
                    onClickLabel = rebindControllerLabel,
                    accent = contentCs.secondary,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bind_gamepad_${action.name.lowercase()}"),
                )
            }
            val desktopConflictPair = listOfNotNull(primaryKey, secondaryKey)
                .firstNotNullOfOrNull { chord ->
                    DesktopShortcutCatalog.findConflict(action, chord)?.let { entry -> chord to entry }
                }
            if (desktopConflictPair != null) {
                val (conflictChord, conflictEntry) = desktopConflictPair
                Text(
                    text = stringResource(
                        FeatureSettingsR.string.settings_controls_settings_desktop_shortcut_conflict_inline,
                        conflictChord.displayLabel(),
                        stringResource(conflictEntry.labelRes),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.error,
                    modifier = Modifier.testTag("bind_desktop_conflict_${action.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
fun MouselookVisibilitySelector(
    selected: MouselookSelfVisibility,
    onSelect: (MouselookSelfVisibility) -> Unit,
    testTagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val summaryRes = when (selected) {
        MouselookSelfVisibility.HIDE_ALL -> FeatureSettingsR.string.settings_mouselook_self_visibility_summary_hide_all
        MouselookSelfVisibility.HIDE_HEAD_ONLY -> FeatureSettingsR.string.settings_mouselook_self_visibility_summary_hide_head_only
        MouselookSelfVisibility.SHOW_ALL -> FeatureSettingsR.string.settings_mouselook_self_visibility_summary_show_all
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTagPrefix),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_mouselook_self_visibility_title),
            style = MaterialTheme.typography.titleSmall,
            color = cs.onSurface,
        )
        Text(
            text = stringResource(summaryRes),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            for (mode in MouselookSelfVisibility.entries) {
                val labelRes = when (mode) {
                    MouselookSelfVisibility.HIDE_ALL -> FeatureSettingsR.string.settings_mouselook_self_visibility_hide_all
                    MouselookSelfVisibility.HIDE_HEAD_ONLY -> FeatureSettingsR.string.settings_mouselook_self_visibility_hide_head_only
                    MouselookSelfVisibility.SHOW_ALL -> FeatureSettingsR.string.settings_mouselook_self_visibility_show_all
                }
                ThemedChip(
                    selected = selected == mode,
                    onClick = { onSelect(mode) },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_${mode.storageKey}"),
                )
            }
        }
    }
}

private fun findDialogWindow(view: View): Window? {
    var current: ViewParent? = view.parent
    while (current != null) {
        if (current is DialogWindowProvider) return current.window
        current = current.parent
    }
    return null
}

@StringRes
private fun actionWheelCategoryLabelRes(category: ActionWheelCategory): Int = when (category) {
    ActionWheelCategory.GESTURES -> FeatureSettingsR.string.settings_controls_action_wheel_slot_gestures
    ActionWheelCategory.OUTFITS -> FeatureSettingsR.string.settings_controls_action_wheel_slot_outfits
    ActionWheelCategory.CAMERA_PRESETS -> FeatureSettingsR.string.settings_controls_action_wheel_slot_camera_presets
    ActionWheelCategory.LANDMARKS -> FeatureSettingsR.string.settings_controls_action_wheel_slot_landmarks
    ActionWheelCategory.QUICK_TOOLS -> FeatureSettingsR.string.settings_controls_action_wheel_slot_quick_tools
    ActionWheelCategory.VOICE -> FeatureSettingsR.string.settings_controls_action_wheel_slot_voice
    ActionWheelCategory.SIT_STAND -> FeatureSettingsR.string.settings_controls_action_wheel_slot_sit_stand
    ActionWheelCategory.AUDIO_MUTE -> FeatureSettingsR.string.settings_controls_action_wheel_slot_audio_mute
}
