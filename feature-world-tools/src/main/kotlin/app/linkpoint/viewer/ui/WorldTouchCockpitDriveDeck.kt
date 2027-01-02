package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.shouldDrawHudIconButtonExplicitBorder
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun TouchCockpitDrivePadColumn(
    driveState: TouchCockpitDriveState,
    driveCallbacks: TouchCockpitDriveCallbacks,
    driveInteractions: TouchCockpitDriveInteractions,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false,
    enableVerticalScroll: Boolean = compactHeight,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = LocalGlassEffectsEnabled.current,
    )
    val effectiveHorizontalMode = effectiveJoystickHorizontalMode(
        mode = driveState.camMode,
        preferred = driveState.joystickHorizontalMode,
    )
    val isMouselookStrafeLocked = driveState.camMode == CameraMode.MOUSELOOK
    val isStrafe = effectiveHorizontalMode == JoystickHorizontalMode.STRAFE
    val modeStateText = stringResource(
        if (isStrafe) {
            FeatureWorldToolsR.string.world_joystick_mode_strafe
        } else {
            FeatureWorldToolsR.string.world_joystick_mode_turn
        },
    )
    val vehicleCaps = resolveVehicleCockpitCapabilities(
        isSeated = driveState.isSeated,
        scriptControls = driveState.scriptControls,
        preferStandardPad = driveState.vehicleCockpitState.preferStandardPad,
    )
    if (vehicleCaps.cockpitActive) {
        VehicleCockpitOverlay(
            controlState = driveState.vehicleCockpitState,
            telemetry = driveState.vehicleTelemetry,
            borderGuard = driveState.regionBorderGuard,
            inputEnabled = driveState.inputEnabled,
            recessed = false,
            onToggleThrottleLatch = driveCallbacks.onToggleVehicleThrottleLatch,
            onPulseGearStep = driveCallbacks.onPulseForwardStep,
            onStopThrottle = driveCallbacks.onStopVehicleThrottle,
            onToggleThrottleMode = driveCallbacks.onToggleVehicleThrottleMode,
            onNudgeSteeringTrim = driveCallbacks.onNudgeVehicleSteeringTrim,
            onCenterSteeringTrim = driveCallbacks.onCenterVehicleSteeringTrim,
            onToggleAutoSlow = driveCallbacks.onToggleVehicleAutoSlow,
            onSwitchToStandardPad = { driveCallbacks.onSetVehiclePreferStandardPad(true) },
            onReleaseScriptControls = driveCallbacks.onReleaseScriptControls,
            leftSteerInteraction = driveInteractions.left,
            rightSteerInteraction = driveInteractions.right,
            onPulseSteerStep = driveCallbacks.onPulseTurnStep,
            scale = driveState.movementPadScale,
            modifier = modifier.testTag("world_touch_cockpit_drive_deck"),
        )
        return
    }

    Column(
        modifier = modifier
            .widthIn(min = 156.dp, max = 220.dp)
            .then(if (enableVerticalScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .testTag("world_touch_cockpit_drive_deck"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(
            if (compactHeight) {
                LocalLinkpointLook.current.densityTokens.microSpacing
            } else {
                LocalLinkpointLook.current.densityTokens.compactSpacing
            },
        ),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val movementStyleBorderModifier = if (drawExplicitBorder) {
                Modifier.themedBorder(
                    color = look.controlBorder,
                    width = look.controlBorderWidth,
                    shape = look.buttonShape,
                )
            } else {
                Modifier
            }
            ThemedFilledTonalIconButton(
                onClick = {
                    driveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
                    driveCallbacks.onToggleMovementStyle()
                },
                enabled = driveState.inputEnabled,
                shape = look.buttonShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = cs.surfaceContainerHigh,
                    contentColor = cs.onSurface,
                ),
                drawBevelRim = !drawExplicitBorder,
                modifier = Modifier
                    .size(48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(movementStyleBorderModifier)
                    .testTag("world_touch_cockpit_movement_style_toggle"),
            ) {
                Icon(
                    imageVector = if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
                        LinkpointIcons.Action.MoveObject
                    } else {
                        LinkpointIcons.System.Gamepad
                    },
                    contentDescription = if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
                        stringResource(FeatureWorldToolsR.string.world_touch_joystick_action_switch_dpad)
                    } else {
                        stringResource(FeatureWorldToolsR.string.world_touch_joystick_action_switch_joystick)
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
            val horizontalModeBorderModifier = if (drawExplicitBorder) {
                Modifier.themedBorder(
                    color = if (isStrafe) cs.primary else look.controlBorder,
                    width = look.controlBorderWidth,
                    shape = look.buttonShape,
                )
            } else {
                Modifier
            }
            ThemedFilledTonalIconButton(
                onClick = {
                    if (!isMouselookStrafeLocked) {
                        driveCallbacks.onToggleHorizontalMode()
                    }
                },
                enabled = driveState.inputEnabled && !isMouselookStrafeLocked,
                shape = look.buttonShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (isStrafe) cs.primaryContainer else cs.surfaceContainerHigh,
                    contentColor = if (isStrafe) cs.onPrimaryContainer else cs.onSurface,
                ),
                active = isStrafe,
                drawBevelRim = !drawExplicitBorder,
                modifier = Modifier
                    .size(48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(horizontalModeBorderModifier)
                    .semantics { stateDescription = modeStateText }
                    .testTag("world_touch_cockpit_horizontal_mode_toggle"),
            ) {
                Icon(
                    imageVector = if (isStrafe) LinkpointIcons.Action.SwapHorizontal else LinkpointIcons.Action.Restart,
                    contentDescription = stringResource(
                        when {
                            isMouselookStrafeLocked -> FeatureWorldToolsR.string.world_joystick_mode_strafe
                            isStrafe -> FeatureWorldToolsR.string.world_joystick_mode_strafe_cd
                            else -> FeatureWorldToolsR.string.world_joystick_mode_turn_cd
                        },
                    ),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
            VirtualTouchJoystick(
                horizontalMode = effectiveHorizontalMode,
                onStateChanged = driveCallbacks.onTouchJoystickStateChange,
                diameter = 136.dp,
                inputEnabled = driveState.inputEnabled,
                onDiscreteStep = { direction ->
                    when (
                        resolveTouchJoystickDiscreteStep(
                            driveState.camMode,
                            driveState.joystickHorizontalMode,
                            direction,
                        )
                    ) {
                        WorldAction.MOVE_FORWARD -> driveCallbacks.onPulseForwardStep(1)
                        WorldAction.MOVE_BACKWARD -> driveCallbacks.onPulseForwardStep(-1)
                        WorldAction.TURN_LEFT -> driveCallbacks.onPulseTurnStep(1)
                        WorldAction.TURN_RIGHT -> driveCallbacks.onPulseTurnStep(-1)
                        WorldAction.STRAFE_LEFT -> driveCallbacks.onPulseStrafeStep(1)
                        WorldAction.STRAFE_RIGHT -> driveCallbacks.onPulseStrafeStep(-1)
                        else -> Unit
                    }
                },
                onSwitchToDpad = {
                    driveCallbacks.onTouchJoystickStateChange(TouchJoystickState.NEUTRAL)
                    driveCallbacks.onToggleMovementStyle()
                },
            )
        } else {
            val isDpadStrafeMode = isStrafe
            Column(
                modifier = Modifier.testTag("world_touch_cockpit_dpad"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                DirectionalPadButton(
                    icon = LinkpointIcons.Nav.ChevronUp,
                    label = stringResource(FeatureWorldToolsR.string.world_touch_joystick_action_forward),
                    interactionSource = driveInteractions.forward,
                    onStepClick = { driveCallbacks.onPulseForwardStep(1) },
                    testTag = "world_touch_cockpit_move_forward",
                    enabled = driveState.inputEnabled,
                    containerColor = cs.surfaceContainerHigh,
                )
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
                                    FeatureWorldToolsR.string.world_touch_joystick_action_strafe_left
                                } else {
                                    FeatureWorldToolsR.string.world_touch_joystick_action_turn_left
                                },
                            ),
                            interactionSource = driveInteractions.left,
                            onStepClick = {
                                if (isDpadStrafeMode) {
                                    driveCallbacks.onPulseStrafeStep(1)
                                } else {
                                    driveCallbacks.onPulseTurnStep(1)
                                }
                            },
                            testTag = "world_touch_cockpit_move_left",
                            enabled = driveState.inputEnabled,
                            containerColor = cs.surfaceContainerHigh,
                        )
                        Spacer(Modifier.size(LocalLinkpointDensity.current.minTouchTarget))
                        DirectionalPadButton(
                            icon = if (isDpadStrafeMode) {
                                LinkpointIcons.Nav.DoubleChevronRight
                            } else {
                                LinkpointIcons.Nav.ChevronRight
                            },
                            label = stringResource(
                                if (isDpadStrafeMode) {
                                    FeatureWorldToolsR.string.world_touch_joystick_action_strafe_right
                                } else {
                                    FeatureWorldToolsR.string.world_touch_joystick_action_turn_right
                                },
                            ),
                            interactionSource = driveInteractions.right,
                            onStepClick = {
                                if (isDpadStrafeMode) {
                                    driveCallbacks.onPulseStrafeStep(-1)
                                } else {
                                    driveCallbacks.onPulseTurnStep(-1)
                                }
                            },
                            testTag = "world_touch_cockpit_move_right",
                            enabled = driveState.inputEnabled,
                            containerColor = cs.surfaceContainerHigh,
                        )
                    }
                }
                DirectionalPadButton(
                    icon = LinkpointIcons.Nav.ChevronDown,
                    label = stringResource(FeatureWorldToolsR.string.world_touch_joystick_action_backward),
                    interactionSource = driveInteractions.back,
                    onStepClick = { driveCallbacks.onPulseForwardStep(-1) },
                    testTag = "world_touch_cockpit_move_back",
                    enabled = driveState.inputEnabled,
                    containerColor = cs.surfaceContainerHigh,
                )
            }
        }
    }
}

@Composable
fun TouchCockpitPostureRow(
    driveState: TouchCockpitDriveState,
    driveCallbacks: TouchCockpitDriveCallbacks,
    driveInteractions: TouchCockpitDriveInteractions,
    borderWidth: androidx.compose.ui.unit.Dp,
    asRow: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = LocalGlassEffectsEnabled.current,
    )
    val performHaptic = rememberHapticPerformer()
    val rlvaLockedState = stringResource(FeatureWorldToolsR.string.world_rlva_locked_state)

    val postureContent: @Composable () -> Unit = {
        if (driveState.regionBorderGuard.isWarningActive) {
            RegionBorderGuardBanner(
                borderGuard = driveState.regionBorderGuard,
                autoSlowEnabled = driveState.vehicleCockpitState.autoSlowEnabled,
                autoSlowTriggered = driveState.vehicleCockpitState.autoSlowTriggered,
                onToggleAutoSlow = driveCallbacks.onToggleVehicleAutoSlow,
                scale = driveState.movementPadScale,
            )
        }
        if (driveState.isSeated && driveState.scriptControls.hasCapturedControls && driveState.vehicleCockpitState.preferStandardPad) {
            ThemedChip(
                selected = true,
                enabled = driveState.inputEnabled,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    driveCallbacks.onSetVehiclePreferStandardPad(false)
                },
                shape = look.chipShape,
                label = {
                    Text(
                        stringResource(app.linkpoint.feature.worldtools.R.string.vehicle_cockpit_return_to_cockpit),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_vehicle_return_button"),
            )
        }
        if (shouldShowFireButton(driveState.camMode == CameraMode.MOUSELOOK, driveState.scriptControls)) {
            ContextualFireButton(
                pressed = driveState.touchFirePressed,
                onPressedChanged = driveCallbacks.onTouchFirePressedChange,
                enabled = driveState.inputEnabled,
            )
        }

        if (shouldShowVerticalButtons(driveState.isSeated, driveState.scriptControls)) {
            val useFlightLabels = shouldUseFlightVerticalLabels(
                driveState.isFlying,
                driveState.isSeated,
                driveState.scriptControls,
            )
            val upLabel = stringResource(if (useFlightLabels) UiComponentsR.string.world_world_up else FeatureWorldToolsR.string.world_world_jump)
            val downLabel = stringResource(if (useFlightLabels) FeatureWorldToolsR.string.world_world_down else FeatureWorldToolsR.string.world_world_crouch)
            VerticalMovementButton(
                label = upLabel,
                interactionSource = driveInteractions.up,
                onStepClick = { driveCallbacks.onPulseVerticalStep(1) },
                onSustainedHoldRelease = driveCallbacks.onCancelVerticalStep,
                testTag = "world_touch_cockpit_move_up",
                enabled = driveState.inputEnabled,
                shape = look.chipShape,
                maxLines = 1,
            )
            VerticalMovementButton(
                label = downLabel,
                interactionSource = driveInteractions.down,
                onStepClick = { driveCallbacks.onPulseVerticalStep(-1) },
                onSustainedHoldRelease = driveCallbacks.onCancelVerticalStep,
                testTag = "world_touch_cockpit_move_down",
                enabled = driveState.inputEnabled,
                shape = look.chipShape,
                maxLines = 1,
            )
        }

        if (!driveState.isSeated) {
            val flyEnabled = driveState.inputEnabled && isFlyChipEnabled(
                isConnected = driveState.isConnected,
                isFlying = driveState.isFlying,
                rlvaCanFly = driveState.rlvaCanFly,
            )
            val flyRlvaLocked = isFlyChipRlvaLocked(
                isFlying = driveState.isFlying,
                rlvaCanFly = driveState.rlvaCanFly,
            )
            val flyContentDescription = if (!driveState.parcelAllowsFly) {
                stringResource(FeatureWorldToolsR.string.world_fly_parcel_restricted_cd)
            } else {
                stringResource(FeatureWorldToolsR.string.world_world_fly)
            }
            ThemedChip(
                selected = driveState.isFlying,
                enabled = flyEnabled,
                onClick = {
                    performHaptic(if (driveState.isFlying) HapticEffect.TOGGLE_OFF else HapticEffect.TOGGLE_ON)
                    driveCallbacks.onToggleFly()
                },
                shape = look.chipShape,
                label = { Text(stringResource(FeatureWorldToolsR.string.world_world_fly), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        contentDescription = flyContentDescription
                        if (flyRlvaLocked) {
                            stateDescription = rlvaLockedState
                        }
                    }
                    .testTag("world_touch_cockpit_fly_toggle"),
            )
        }

        val runEnabled = driveState.inputEnabled && driveState.isConnected && driveState.rlvaCanAlwaysRun
        val runStateText = stringResource(
            when {
                !driveState.rlvaCanAlwaysRun -> FeatureWorldToolsR.string.world_always_run_state_locked
                driveState.alwaysRun -> FeatureWorldToolsR.string.world_always_run_state_on
                else -> FeatureWorldToolsR.string.world_always_run_state_off
            },
        )
        val alwaysRunBorderModifier = if (drawExplicitBorder) {
            Modifier.themedBorder(
                color = when {
                    !runEnabled -> cs.themedBorderTint(look.controlBorder, alpha = 0.5f)
                    driveState.alwaysRun -> cs.primary
                    else -> look.controlBorder
                },
                width = borderWidth,
                shape = look.buttonShape,
                enforceContrast = runEnabled,
            )
        } else {
            Modifier
        }
        Box(modifier = Modifier.size(48.dp)) {
            ThemedFilledTonalIconButton(
                onClick = {
                    performHaptic(if (driveState.alwaysRun) HapticEffect.TOGGLE_OFF else HapticEffect.TOGGLE_ON)
                    driveCallbacks.onToggleAlwaysRun()
                },
                enabled = runEnabled,
                shape = look.buttonShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (driveState.alwaysRun) cs.primaryContainer else cs.surfaceContainerHigh,
                    contentColor = if (driveState.alwaysRun) cs.onPrimaryContainer else cs.onSurface,
                ),
                active = driveState.alwaysRun,
                drawBevelRim = !drawExplicitBorder,
                modifier = Modifier
                    .size(48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(alwaysRunBorderModifier)
                    .semantics { stateDescription = runStateText }
                    .testTag("world_touch_cockpit_always_run_toggle"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Walk,
                    contentDescription = stringResource(
                        when {
                            !driveState.rlvaCanAlwaysRun -> FeatureWorldToolsR.string.world_always_run_locked_cd
                            driveState.alwaysRun -> FeatureWorldToolsR.string.world_always_run_on_cd
                            else -> FeatureWorldToolsR.string.world_always_run_off_cd
                        },
                    ),
                    modifier = Modifier.size(22.dp),
                )
            }
            if (!driveState.rlvaCanAlwaysRun) {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.surfaceContainerHigh,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp),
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

        if (!driveState.isGroundSitting && !driveState.isFlying) {
            val sitEnabled = isSitChipEnabled(
                isConnected = driveState.isConnected,
                isSeated = driveState.isSeated,
                rlvaCanSitGround = driveState.rlvaCanSitGround,
                rlvaCanUnsit = driveState.rlvaCanUnsit,
                isFlying = driveState.isFlying || driveState.isLocomotionFlying || driveState.isFlyingSlow,
                isFalling = driveState.isFalling,
                isJumping = driveState.isJumping,
            )
            val sitRlvaLocked = isSitChipRlvaLocked(
                isSeated = driveState.isSeated,
                rlvaCanSitGround = driveState.rlvaCanSitGround,
                rlvaCanUnsit = driveState.rlvaCanUnsit,
            )
            ThemedActionChip(
                enabled = driveState.inputEnabled && sitEnabled,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    driveCallbacks.onSitOnGround()
                },
                shape = look.chipShape,
                label = { Text(stringResource(FeatureWorldToolsR.string.world_world_sit), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        if (sitRlvaLocked) {
                            stateDescription = rlvaLockedState
                        }
                    }
                    .testTag("world_touch_cockpit_sit_ground"),
            )
        }
    }

    if (asRow) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            postureContent()
        }
    } else {
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            postureContent()
        }
    }
}
