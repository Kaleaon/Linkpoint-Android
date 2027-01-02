package app.linkpoint.viewer.ui

import android.os.SystemClock
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayBorderColor
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlayContentColor
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.shouldDrawHudIconButtonExplicitBorder
import app.linkpoint.viewer.ui.components.themedBorder
import kotlinx.coroutines.flow.StateFlow
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

fun shouldShowWorldMovementPadOverlay(
    showMovementPadSetting: Boolean,
    keypadActive: Boolean,
    hud2dEditLayoutMode: Boolean = false,
): Boolean = showMovementPadSetting && (!keypadActive || hud2dEditLayoutMode)

fun shouldReserveMovementPadCluster(
    showMovementPadSetting: Boolean,
    keypadActive: Boolean,
    hud2dEditLayoutMode: Boolean = false,
): Boolean = (showMovementPadSetting && !keypadActive) || hud2dEditLayoutMode

// Accessible >= 48dp Movement Pad (mirrored cleanly between BottomStart and BottomEnd via ThumbstickPlacement)
@Composable
fun BoxScope.WorldMovementPadOverlay(
    host: ViewerHost,
    isConnected: Boolean,
    bottomSlots: WorldHudBottomSlots,
    extraHudPadH: Dp,
    trailingDrawerClearance: Dp,
    hudBottomClearance: Dp,
    hudEditLayoutMode: Boolean,
    hud2dEditLayoutMode: Boolean = false,
    useExternalPlacement: Boolean = false,
    inputEnabled: Boolean = true,
    hardwareInputEnabled: Boolean,
    chatMiniFeedExpanded: Boolean,
    movementPadRevealed: Boolean,
    onMovementPadRevealedChange: (Boolean) -> Unit,
    movementControlStyle: MovementControlStyle,
    camMode: CameraMode,
    alwaysRun: Boolean,
    rlvaCanAlwaysRun: Boolean,
    hapticsEnabled: Boolean,
    joystickHorizontalMode: JoystickHorizontalMode,
    isNarrowActionStack: Boolean,
    isTabletViewport: Boolean = false,
    compactDpadToolbar: Boolean = false,
    joystickDiameter: Dp,
    dpadButtonSize: Dp,
    movementButtonSize: Dp,
    movementSpacing: Dp,
    movementPadScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    onTouchJoystickStateChange: (TouchJoystickState) -> Unit,
    onPulseForwardStep: (Int) -> Unit,
    onPulseTurnStep: (Int) -> Unit,
    onPulseStrafeStep: (Int) -> Unit,
    fwdInteraction: MutableInteractionSource,
    leftInteraction: MutableInteractionSource,
    rightInteraction: MutableInteractionSource,
    backInteraction: MutableInteractionSource,
    onSizeChanged: (Int, Int) -> Unit,
    isSeated: Boolean = false,
    scriptControls: ScriptControlState = ScriptControlState.NONE,
    vehicleCockpitState: VehicleCockpitControlState = VehicleCockpitControlState(),
    vehicleTelemetry: VehicleTelemetrySnapshot = VehicleTelemetrySnapshot(),
    regionBorderGuard: RegionBorderGuardState = RegionBorderGuardState.SAFE,
    onToggleVehicleThrottleLatch: (Int) -> Unit = {},
    onPulseVehicleGearStep: (Int) -> Unit = onPulseForwardStep,
    onStopVehicleThrottle: () -> Unit = {},
    onToggleVehicleThrottleMode: () -> Unit = {},
    onNudgeVehicleSteeringTrim: (Int) -> Unit = {},
    onCenterVehicleSteeringTrim: () -> Unit = {},
    onToggleVehicleAutoSlow: () -> Unit = {},
    onSetVehiclePreferStandardPad: (Boolean) -> Unit = {},
    onReleaseVehicleScriptControls: () -> Unit = {},
    vehicleCockpitBudget: VehicleCockpitBudget? = null,
) {
    if (LocalKeypadMode.current.isKeypadActive && !hud2dEditLayoutMode) {
        return
    }
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val hostWindowView = LocalView.current
    val performHaptic = rememberHapticPerformer()
    WorldMovementPadContainer(
        hardwareActiveFlow = host.worldInput.hardwareActive,
        hudEditLayoutMode = hudEditLayoutMode,
        hardwareInputEnabled = hardwareInputEnabled,
        chatMiniFeedExpanded = chatMiniFeedExpanded,
    ) { isRecessed ->
        val recessedColors = if (isRecessed) cs.hudRecessedOverlayColors(look, glassEnabled = glassEnabled) else null
        val padSurfaceColor = recessedColors?.surface ?: cs.hudOverlaySurface(look, glassEnabled = glassEnabled)
        val padContentColor = recessedColors?.content ?: cs.onSurface
        val padBorderColor = recessedColors?.border ?: cs.hudOverlayBorderColor(look)
        val vehicleCaps = resolveVehicleCockpitCapabilities(
            isSeated = isSeated,
            scriptControls = scriptControls,
            preferStandardPad = vehicleCockpitState.preferStandardPad,
        )
        BoxWithConstraints(
            modifier = (
                if (useExternalPlacement) {
                    Modifier
                } else {
                    Modifier.computeMovementPadPlacementModifier(
                        boxScope = this@WorldMovementPadOverlay,
                        bottomSlots = bottomSlots,
                        screenPadding = LocalLinkpointDensity.current.screenPadding,
                        cardPadding = LocalLinkpointDensity.current.cardPadding,
                        extraHudPadH = extraHudPadH,
                        trailingDrawerClearance = trailingDrawerClearance,
                        hudBottomClearance = hudBottomClearance,
                        topClearanceOverride = if (vehicleCaps.cockpitActive) vehicleCockpitBudget?.topClearanceDp else null,
                    )
                }
                )
                .onSizeChanged { onSizeChanged(it.width, it.height) },
        ) {
            val undockedDpadRequiredHeight = movementButtonSize + dpadButtonSize * 3 + layout.spacingUnit * 3
            val dockToolbarForCompactHeight = maxHeight.value.isFinite() && maxHeight < undockedDpadRequiredHeight
            Column(
                horizontalAlignment = bottomSlots.movementPadHorizontalAlignment,
                verticalArrangement = Arrangement.spacedBy(layout.spacingUnit),
            ) {
                if (bottomSlots.autoHideWhenIdle && !movementPadRevealed && !vehicleCaps.cockpitActive) {
                    MovementPadRevealButton(
                        drawExplicitBorder = drawExplicitBorder,
                        padBorderColor = padBorderColor,
                        padSurfaceColor = padSurfaceColor,
                        padContentColor = padContentColor,
                        movementButtonSize = movementButtonSize,
                        inputEnabled = inputEnabled,
                        onReveal = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onMovementPadRevealedChange(true)
                        },
                    )
                } else if (vehicleCaps.cockpitActive) {
                    VehicleCockpitOverlay(
                        controlState = vehicleCockpitState,
                        telemetry = vehicleTelemetry,
                        borderGuard = regionBorderGuard,
                        inputEnabled = inputEnabled,
                        recessed = isRecessed,
                        onToggleThrottleLatch = onToggleVehicleThrottleLatch,
                        onPulseGearStep = onPulseVehicleGearStep,
                        onStopThrottle = onStopVehicleThrottle,
                        onToggleThrottleMode = onToggleVehicleThrottleMode,
                        onNudgeSteeringTrim = onNudgeVehicleSteeringTrim,
                        onCenterSteeringTrim = onCenterVehicleSteeringTrim,
                        onToggleAutoSlow = onToggleVehicleAutoSlow,
                        onSwitchToStandardPad = { onSetVehiclePreferStandardPad(true) },
                        onReleaseScriptControls = onReleaseVehicleScriptControls,
                        leftSteerInteraction = leftInteraction,
                        rightSteerInteraction = rightInteraction,
                        onPulseSteerStep = onPulseTurnStep,
                        scale = movementPadScale,
                        sizeBudget = vehicleCockpitBudget,
                    )
                } else {
                    if (vehicleCaps.vehicleControlActive) {
                        VehicleCockpitReturnChip(
                            movementPadScale = movementPadScale,
                            inputEnabled = inputEnabled,
                            isRecessed = isRecessed,
                            onReturn = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                onSetVehiclePreferStandardPad(false)
                            },
                        )
                    }
                    val styleToggleButton: @Composable () -> Unit = {
                        val styleToggleBorderModifier = if (drawExplicitBorder) {
                            Modifier.themedBorder(
                                color = padBorderColor,
                                width = look.controlBorderWidth,
                                shape = look.buttonShape,
                            )
                        } else {
                            Modifier
                        }
                        // Non-overlapping 48dp tonal toggle above the movement pad
                        ThemedFilledTonalIconButton(
                            onClick = {
                                onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
                                val next = if (movementControlStyle == MovementControlStyle.JOYSTICK) {
                                    MovementControlStyle.DPAD
                                } else {
                                    MovementControlStyle.JOYSTICK
                                }
                                host.setMovementControlStyle(next)
                            },
                            enabled = inputEnabled,
                            shape = look.buttonShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = padSurfaceColor,
                                contentColor = padContentColor,
                            ),
                            drawBevelRim = !drawExplicitBorder,
                            modifier = Modifier
                                .size(movementButtonSize)
                                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                                .then(styleToggleBorderModifier)
                                .testTag("world_movement_style_toggle"),
                        ) {
                            Icon(
                                imageVector = if (movementControlStyle == MovementControlStyle.JOYSTICK) LinkpointIcons.Action.MoveObject else LinkpointIcons.System.Gamepad,
                                contentDescription = if (movementControlStyle == MovementControlStyle.JOYSTICK) {
                                    stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_switch_dpad", "Switch to D-Pad"))
                                } else {
                                    stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_switch_joystick", "Switch to Touch Joystick"))
                                },
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    val alwaysRunButton: @Composable () -> Unit = {
                        AlwaysRunToggleButton(
                            alwaysRun = alwaysRun,
                            enabled = inputEnabled && isConnected && rlvaCanAlwaysRun,
                            rlvaLocked = !rlvaCanAlwaysRun,
                            buttonSize = movementButtonSize,
                            recessed = isRecessed,
                            onToggle = {
                                if (host.session.state.value == ConnectionState.CONNECTED && rlvaCanAlwaysRun) {
                                    val nextRun = !alwaysRun
                                    LinkpointHaptics.performToggle(hostWindowView, nextRun, hapticsEnabled)
                                    host.session.setAlwaysRun(nextRun)
                                }
                            },
                        )
                    }
                    val effectiveHorizontalMode = effectiveJoystickHorizontalMode(
                        mode = camMode,
                        preferred = joystickHorizontalMode,
                    )
                    val horizontalModeButton: @Composable () -> Unit = {
                        val isMouselookStrafeLocked = camMode == CameraMode.MOUSELOOK
                        val isStrafe = effectiveHorizontalMode == JoystickHorizontalMode.STRAFE
                        val modeStateText = stringResource(
                            if (isStrafe) {
                                ViewerResourceBridge.stringResByName("world_joystick_mode_strafe", "Strafe")
                            } else {
                                ViewerResourceBridge.stringResByName("world_joystick_mode_turn", "Turn")
                            },
                        )
                        val horizontalModeBorderModifier = if (drawExplicitBorder) {
                            Modifier.themedBorder(
                                color = when {
                                    recessedColors != null && isStrafe -> cs.hudRecessedOverlayBorderColor(
                                        look = look,
                                        baseColor = cs.primary,
                                        surfaceBackground = recessedColors.surface,
                                    )

                                    recessedColors != null -> recessedColors.border

                                    isStrafe -> cs.hudOverlayBorderColor(
                                        look = look,
                                        baseColor = cs.primary,
                                        surfaceBackground = cs.primaryContainer,
                                    )

                                    else -> padBorderColor
                                },
                                width = look.controlBorderWidth,
                                shape = look.buttonShape,
                            )
                        } else {
                            Modifier
                        }
                        ThemedFilledTonalIconButton(
                            onClick = {
                                if (!isMouselookStrafeLocked) {
                                    val nextMode = if (isStrafe) {
                                        JoystickHorizontalMode.TURN
                                    } else {
                                        JoystickHorizontalMode.STRAFE
                                    }
                                    LinkpointHaptics.performToggle(
                                        hostWindowView,
                                        nextMode == JoystickHorizontalMode.STRAFE,
                                        hapticsEnabled,
                                    )
                                    host.setJoystickHorizontalMode(nextMode)
                                }
                            },
                            enabled = inputEnabled && !isMouselookStrafeLocked,
                            shape = look.buttonShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = when {
                                    recessedColors != null -> recessedColors.surface
                                    isStrafe -> cs.primaryContainer
                                    else -> padSurfaceColor
                                },
                                contentColor = when {
                                    recessedColors != null && isStrafe -> cs.hudRecessedOverlayContentColor(
                                        look = look,
                                        baseColor = cs.primary,
                                        surfaceBackground = recessedColors.surface,
                                    )

                                    recessedColors != null -> recessedColors.content

                                    isStrafe -> cs.onPrimaryContainer

                                    else -> padContentColor
                                },
                                disabledContainerColor = cs.primaryContainer.copy(alpha = 0.78f), // guardrail-allow-container-alpha: disabled button container alpha over 3D viewport HUD
                                disabledContentColor = cs.onPrimaryContainer.copy(alpha = 0.85f),
                            ),
                            active = isStrafe,
                            drawBevelRim = !drawExplicitBorder,
                            modifier = Modifier
                                .size(movementButtonSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET))
                                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                                .then(horizontalModeBorderModifier)
                                .semantics {
                                    stateDescription = modeStateText
                                }
                                .testTag("world_joystick_horizontal_mode_toggle"),
                        ) {
                            Icon(
                                imageVector = if (isStrafe) LinkpointIcons.Action.SwapHorizontal else LinkpointIcons.Action.Restart,
                                contentDescription = stringResource(
                                    when {
                                        isMouselookStrafeLocked -> ViewerResourceBridge.stringResByName("world_joystick_mode_strafe", "Strafe")
                                        isStrafe -> ViewerResourceBridge.stringResByName("world_joystick_mode_strafe_cd", "Joystick horizontal mode: Strafe. Tap to switch to Turn")
                                        else -> ViewerResourceBridge.stringResByName("world_joystick_mode_turn_cd", "Joystick horizontal mode: Turn. Tap to switch to Strafe")
                                    },
                                ),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    val hideMovementPadButton: @Composable () -> Unit = {
                        val drawHideExplicitBorder = drawExplicitBorder && recessedColors != null
                        ThemedFilledTonalIconButton(
                            onClick = {
                                onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
                                onMovementPadRevealedChange(false)
                            },
                            enabled = inputEnabled,
                            shape = look.buttonShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = padSurfaceColor,
                                contentColor = padContentColor,
                            ),
                            drawBevelRim = !drawHideExplicitBorder,
                            modifier = Modifier
                                .size(movementButtonSize)
                                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                                .then(
                                    if (drawHideExplicitBorder) {
                                        Modifier.themedBorder(
                                            color = recessedColors.border,
                                            width = look.controlBorderWidth,
                                            shape = look.buttonShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .testTag("world_movement_hide_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_movement_hide_cd),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    val dockToolbarIntoDpadTopRow = (compactDpadToolbar || dockToolbarForCompactHeight) &&
                        movementControlStyle == MovementControlStyle.DPAD
                    if (isTabletViewport && isNarrowActionStack && movementControlStyle == MovementControlStyle.JOYSTICK) {
                        // Narrow tablet split-pane: 2-column compact toggle grid keeps toolbar <= 102dp wide inside pad column
                        Column(
                            horizontalAlignment = bottomSlots.movementPadHorizontalAlignment,
                            verticalArrangement = Arrangement.spacedBy(movementSpacing),
                            modifier = Modifier.testTag("world_joystick_toolbar_grid"),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(movementSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                styleToggleButton()
                                alwaysRunButton()
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(movementSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                horizontalModeButton()
                                if (bottomSlots.autoHideWhenIdle) {
                                    hideMovementPadButton()
                                }
                            }
                        }
                    } else if (!dockToolbarIntoDpadTopRow) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(movementSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            styleToggleButton()
                            if (isTabletViewport && movementControlStyle == MovementControlStyle.JOYSTICK) {
                                alwaysRunButton()
                                horizontalModeButton()
                            }
                            if (bottomSlots.autoHideWhenIdle) {
                                hideMovementPadButton()
                            }
                        }
                    }
                    if (movementControlStyle == MovementControlStyle.JOYSTICK) {
                        VirtualTouchJoystick(
                            horizontalMode = effectiveHorizontalMode,
                            onStateChanged = onTouchJoystickStateChange,
                            diameter = joystickDiameter,
                            inputEnabled = inputEnabled,
                            recessed = isRecessed,
                            onDiscreteStep = { direction ->
                                when (resolveTouchJoystickDiscreteStep(camMode, joystickHorizontalMode, direction)) {
                                    WorldAction.MOVE_FORWARD -> onPulseForwardStep(1)
                                    WorldAction.MOVE_BACKWARD -> onPulseForwardStep(-1)
                                    WorldAction.TURN_LEFT -> onPulseTurnStep(1)
                                    WorldAction.TURN_RIGHT -> onPulseTurnStep(-1)
                                    WorldAction.STRAFE_LEFT -> onPulseStrafeStep(1)
                                    WorldAction.STRAFE_RIGHT -> onPulseStrafeStep(-1)
                                    else -> Unit
                                }
                            },
                            onSwitchToDpad = {
                                onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
                                host.setMovementControlStyle(MovementControlStyle.DPAD)
                            },
                        )
                    } else {
                        val isDpadStrafeMode = camMode == CameraMode.MOUSELOOK
                        Column(
                            modifier = Modifier.testTag("world_dpad"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            if (dockToolbarIntoDpadTopRow) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    styleToggleButton()
                                    DirectionalPadButton(
                                        icon = LinkpointIcons.Nav.ChevronUp,
                                        label = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_forward", "Move forward")),
                                        interactionSource = fwdInteraction,
                                        onStepClick = { onPulseForwardStep(1) },
                                        testTag = "world_move_forward",
                                        buttonSize = dpadButtonSize,
                                        enabled = inputEnabled,
                                        containerColor = padSurfaceColor,
                                        contentColor = padContentColor,
                                        borderColor = recessedColors?.border,
                                    )
                                    if (bottomSlots.autoHideWhenIdle) {
                                        hideMovementPadButton()
                                    } else {
                                        Spacer(Modifier.size(dpadButtonSize))
                                    }
                                }
                            } else {
                                DirectionalPadButton(
                                    icon = LinkpointIcons.Nav.ChevronUp,
                                    label = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_forward", "Move forward")),
                                    interactionSource = fwdInteraction,
                                    onStepClick = { onPulseForwardStep(1) },
                                    testTag = "world_move_forward",
                                    buttonSize = dpadButtonSize,
                                    enabled = inputEnabled,
                                    containerColor = padSurfaceColor,
                                    contentColor = padContentColor,
                                    borderColor = recessedColors?.border,
                                )
                            }
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    DirectionalPadButton(
                                        icon = if (isDpadStrafeMode) {
                                            LinkpointIcons.Nav.DoubleChevronLeft
                                        } else {
                                            LinkpointIcons.Nav.ChevronLeft
                                        },
                                        label = stringResource(
                                            if (isDpadStrafeMode) {
                                                ViewerResourceBridge.stringResByName("world_touch_joystick_action_strafe_left", "Strafe left")
                                            } else {
                                                ViewerResourceBridge.stringResByName("world_touch_joystick_action_turn_left", "Turn left")
                                            },
                                        ),
                                        interactionSource = leftInteraction,
                                        onStepClick = {
                                            when (resolveDpadHorizontalTapAction(camMode, isLeft = true)) {
                                                WorldAction.STRAFE_LEFT -> onPulseStrafeStep(1)
                                                WorldAction.TURN_LEFT -> onPulseTurnStep(1)
                                                else -> Unit
                                            }
                                        },
                                        testTag = "world_turn_left",
                                        buttonSize = dpadButtonSize,
                                        enabled = inputEnabled,
                                        containerColor = padSurfaceColor,
                                        contentColor = padContentColor,
                                        borderColor = recessedColors?.border,
                                    )
                                    AlwaysRunToggleButton(
                                        alwaysRun = alwaysRun,
                                        enabled = inputEnabled && isConnected && rlvaCanAlwaysRun,
                                        rlvaLocked = !rlvaCanAlwaysRun,
                                        buttonSize = dpadButtonSize,
                                        recessed = isRecessed,
                                        onToggle = {
                                            if (host.session.state.value == ConnectionState.CONNECTED && rlvaCanAlwaysRun) {
                                                val nextRun = !alwaysRun
                                                LinkpointHaptics.performToggle(hostWindowView, nextRun, hapticsEnabled)
                                                host.session.setAlwaysRun(nextRun)
                                            }
                                        },
                                    )
                                    DirectionalPadButton(
                                        icon = if (isDpadStrafeMode) {
                                            LinkpointIcons.Nav.DoubleChevronRight
                                        } else {
                                            LinkpointIcons.Nav.ChevronRight
                                        },
                                        label = stringResource(
                                            if (isDpadStrafeMode) {
                                                ViewerResourceBridge.stringResByName("world_touch_joystick_action_strafe_right", "Strafe right")
                                            } else {
                                                ViewerResourceBridge.stringResByName("world_touch_joystick_action_turn_right", "Turn right")
                                            },
                                        ),
                                        interactionSource = rightInteraction,
                                        onStepClick = {
                                            when (resolveDpadHorizontalTapAction(camMode, isLeft = false)) {
                                                WorldAction.STRAFE_RIGHT -> onPulseStrafeStep(-1)
                                                WorldAction.TURN_RIGHT -> onPulseTurnStep(-1)
                                                else -> Unit
                                            }
                                        },
                                        testTag = "world_turn_right",
                                        buttonSize = dpadButtonSize,
                                        enabled = inputEnabled,
                                        containerColor = padSurfaceColor,
                                        contentColor = padContentColor,
                                        borderColor = recessedColors?.border,
                                    )
                                }
                            }
                            DirectionalPadButton(
                                icon = LinkpointIcons.Nav.ChevronDown,
                                label = stringResource(ViewerResourceBridge.stringResByName("world_touch_joystick_action_backward", "Move backward")),
                                interactionSource = backInteraction,
                                onStepClick = { onPulseForwardStep(-1) },
                                testTag = "world_move_back",
                                buttonSize = dpadButtonSize,
                                enabled = inputEnabled,
                                containerColor = padSurfaceColor,
                                contentColor = padContentColor,
                                borderColor = recessedColors?.border,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun shouldTriggerTapStepPulse(
    pressStartedAtMs: Long,
    releaseAtMs: Long,
    holdThresholdMs: Long = DPAD_HOLD_THRESHOLD_MS,
): Boolean {
    val wasSustainedHold = pressStartedAtMs > 0L && (releaseAtMs - pressStartedAtMs) >= holdThresholdMs
    return !wasSustainedHold
}

@Composable
fun AlwaysRunToggleButton(
    alwaysRun: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    rlvaLocked: Boolean = false,
    buttonSize: Dp = HUD_MIN_TOUCH_TARGET,
    recessed: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val stateTokens = rememberThemedControlStateTokens()
    val recessedColors = if (recessed) cs.hudRecessedOverlayColors(look, glassEnabled = glassEnabled) else null
    val effectiveSize = buttonSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val runStateText = stringResource(
        when {
            rlvaLocked -> ViewerResourceBridge.stringResByName("world_always_run_state_locked", "Locked by RLVa")
            alwaysRun -> ViewerResourceBridge.stringResByName("world_always_run_state_on", "On")
            else -> ViewerResourceBridge.stringResByName("world_always_run_state_off", "Off")
        },
    )
    val alwaysRunBorderModifier = if (drawExplicitBorder) {
        Modifier.themedBorder(
            color = when {
                !enabled -> stateTokens.hudDisabledBorderColor

                recessedColors != null && alwaysRun -> cs.hudRecessedOverlayBorderColor(
                    look = look,
                    baseColor = cs.primary,
                    surfaceBackground = recessedColors.surface,
                )

                recessedColors != null -> recessedColors.border

                alwaysRun -> cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.primary,
                    surfaceBackground = cs.primaryContainer,
                )

                else -> cs.hudOverlayBorderColor(look)
            },
            width = look.controlBorderWidth,
            shape = look.buttonShape,
            enforceContrast = enabled,
        )
    } else {
        Modifier
    }
    Box(modifier = modifier.size(effectiveSize)) {
        ThemedFilledTonalIconButton(
            onClick = onToggle,
            enabled = enabled,
            shape = look.buttonShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = when {
                    recessedColors != null -> recessedColors.surface
                    alwaysRun -> cs.primaryContainer
                    else -> cs.hudOverlaySurface(look, glassEnabled = glassEnabled)
                },
                contentColor = when {
                    recessedColors != null && alwaysRun -> cs.hudRecessedOverlayContentColor(
                        look = look,
                        baseColor = cs.primary,
                        surfaceBackground = recessedColors.surface,
                    )

                    recessedColors != null -> recessedColors.content

                    alwaysRun -> cs.onPrimaryContainer

                    else -> cs.onSurface
                },
                disabledContainerColor = stateTokens.hudDisabledContainerColor,
                disabledContentColor = stateTokens.hudDisabledContentColor,
            ),
            active = alwaysRun,
            drawBevelRim = !drawExplicitBorder,
            modifier = Modifier
                .size(effectiveSize)
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                .then(alwaysRunBorderModifier)
                .semantics {
                    stateDescription = runStateText
                }
                .testTag("world_always_run_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Avatar.Walk,
                contentDescription = stringResource(
                    when {
                        rlvaLocked -> ViewerResourceBridge.stringResByName("world_always_run_locked_cd", "Always Run locked by RLVa")
                        alwaysRun -> ViewerResourceBridge.stringResByName("world_always_run_on_cd", "Always Run enabled. Tap to walk")
                        else -> ViewerResourceBridge.stringResByName("world_always_run_off_cd", "Always Run disabled. Tap to run")
                    },
                ),
                modifier = Modifier.size(22.dp),
            )
        }
        if (rlvaLocked) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = cs.surfaceContainerHigh,
                borderColor = cs.hudOverlayBorderColor(
                    look = look,
                    surfaceBackground = cs.surfaceContainerHigh,
                ),
                applySurfaceTreatment = false,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(16.dp)
                    .testTag("world_always_run_rlva_lock_badge"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = contentCs.tertiary,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun DirectionalPadButton(
    icon: ImageVector,
    label: String,
    interactionSource: MutableInteractionSource,
    onStepClick: () -> Unit,
    testTag: String,
    buttonSize: Dp = HUD_MIN_TOUCH_TARGET,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.hudOverlaySurface(
        LocalLinkpointLook.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
    ),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color? = null,
) {
    val look = LocalLinkpointLook.current
    val performHaptic = rememberHapticPerformer()
    val effectiveSize = buttonSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val isPressed by interactionSource.collectIsPressedAsState()
    var pressStartedAtMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(enabled) {
        if (!enabled) {
            pressStartedAtMs = 0L
        }
    }
    LaunchedEffect(isPressed) {
        if (isPressed && enabled) {
            pressStartedAtMs = SystemClock.uptimeMillis()
            performHaptic(HapticEffect.MOVEMENT_PRESS)
        }
    }
    val drawExplicitBorder = borderColor != null &&
        shouldDrawHudIconButtonExplicitBorder(
            surfaceTreatment = look.surfaceTreatment,
            glassEnabled = LocalGlassEffectsEnabled.current,
        )
    ThemedFilledTonalIconButton(
        onClick = {
            val started = pressStartedAtMs
            pressStartedAtMs = 0L
            if (shouldTriggerTapStepPulse(started, SystemClock.uptimeMillis())) {
                onStepClick()
            }
        },
        enabled = enabled,
        interactionSource = interactionSource,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        drawBevelRim = !drawExplicitBorder,
        modifier = Modifier
            .size(effectiveSize)
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
            .then(
                if (drawExplicitBorder) {
                    Modifier.themedBorder(
                        color = borderColor,
                        width = look.controlBorderWidth,
                        shape = look.buttonShape,
                    )
                } else {
                    Modifier
                },
            )
            .testTag(testTag),
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

@Composable
private fun VehicleCockpitReturnChip(
    movementPadScale: Float,
    inputEnabled: Boolean,
    isRecessed: Boolean,
    onReturn: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(movementPadScale)
    val returnChipMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    ThemedHudChip(
        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_return_to_cockpit),
        icon = LinkpointIcons.System.Gamepad,
        active = true,
        accent = cs.primary,
        enabled = inputEnabled,
        recessed = isRecessed,
        allowHairlineTab = false,
        scale = clampedScale,
        onClick = onReturn,
        modifier = Modifier
            .defaultMinSize(minWidth = returnChipMinSize, minHeight = returnChipMinSize)
            .testTag("world_vehicle_cockpit_return_button"),
    )
}

@Composable
private fun WorldMovementPadContainer(
    hardwareActiveFlow: StateFlow<Boolean>,
    hudEditLayoutMode: Boolean,
    hardwareInputEnabled: Boolean,
    chatMiniFeedExpanded: Boolean = false,
    content: @Composable (isRecessed: Boolean) -> Unit,
) {
    val hardwareActive by hardwareActiveFlow.collectAsStateWithLifecycle()
    val isRecessed = chatMiniFeedExpanded ||
        hudEditLayoutMode ||
        (hardwareActive && hardwareInputEnabled)
    content(isRecessed)
}

private fun Modifier.computeMovementPadPlacementModifier(
    boxScope: BoxScope,
    bottomSlots: WorldHudBottomSlots,
    screenPadding: Dp,
    cardPadding: Dp,
    extraHudPadH: Dp,
    trailingDrawerClearance: Dp,
    hudBottomClearance: Dp,
    topClearanceOverride: Dp? = null,
): Modifier = with(boxScope) {
    val baseHorizontalPad = screenPadding + extraHudPadH
    val endPad = if (bottomSlots.movementPadHorizontalAlignment == Alignment.End) {
        maxOf(baseHorizontalPad, trailingDrawerClearance)
    } else {
        baseHorizontalPad
    }
    val topPad = if (topClearanceOverride != null) {
        maxOf(cardPadding, topClearanceOverride)
    } else {
        cardPadding
    }
    this@computeMovementPadPlacementModifier
        .align(bottomSlots.movementPadAlignment)
        .padding(
            start = baseHorizontalPad,
            end = endPad,
            top = topPad,
            bottom = hudBottomClearance,
        )
}

@Composable
private fun MovementPadRevealButton(
    drawExplicitBorder: Boolean,
    padBorderColor: Color,
    padSurfaceColor: Color,
    padContentColor: Color,
    movementButtonSize: Dp,
    inputEnabled: Boolean,
    onReveal: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val revealBorderModifier = if (drawExplicitBorder) {
        Modifier.themedBorder(
            color = padBorderColor,
            width = look.controlBorderWidth,
            shape = look.buttonShape,
        )
    } else {
        Modifier
    }
    ThemedFilledTonalIconButton(
        onClick = onReveal,
        enabled = inputEnabled,
        shape = look.buttonShape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = padSurfaceColor,
            contentColor = padContentColor,
        ),
        drawBevelRim = !drawExplicitBorder,
        modifier = Modifier
            .size(movementButtonSize)
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
            .then(revealBorderModifier)
            .testTag("world_movement_reveal_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.System.Gamepad,
            contentDescription = stringResource(FeatureWorldToolsR.string.world_movement_reveal_cd),
            modifier = Modifier.size(22.dp),
        )
    }
}

private const val DPAD_HOLD_THRESHOLD_MS = 220L
