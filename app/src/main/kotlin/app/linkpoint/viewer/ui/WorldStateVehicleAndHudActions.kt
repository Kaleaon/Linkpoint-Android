package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun WorldScreenState.currentVehicleTelemetrySnapshot(): VehicleTelemetrySnapshot = VehicleTelemetrySnapshot(
    horizontalSpeedMps = regionBorderGuard.horizontalSpeedMps,
    headingDegrees = headingDegrees,
    altitudeMeters = agentPosition?.z,
)

internal fun WorldScreenState.resetVehicleCockpitInputs(clearStandardPadPreference: Boolean = false) {
    vehicleCockpitState = applyVehicleCockpitReset(
        controlState = vehicleCockpitState,
        clearStandardPadPreference = clearStandardPadPreference,
    )
    turnStepJob?.cancel()
    turnStepJob = null
    stepTurn = 0
}

internal fun WorldScreenState.toggleVehicleThrottleLatch(direction: Int) {
    vehicleCockpitState = applyVehicleThrottleLatchToggle(vehicleCockpitState, direction)
}

internal fun WorldScreenState.stopVehicleThrottle() {
    vehicleCockpitState = vehicleCockpitState.copy(
        latchedThrottle = 0,
        autoSlowTriggered = false,
    )
    fwdStepJob?.cancel()
    stepFwd = 0
}

internal fun WorldScreenState.toggleVehicleThrottleMode() {
    val nextMode = if (vehicleCockpitState.throttleMode == VehicleThrottleMode.CONTINUOUS_LATCH) {
        VehicleThrottleMode.GEAR_STEP
    } else {
        VehicleThrottleMode.CONTINUOUS_LATCH
    }
    vehicleCockpitState = applyVehicleThrottleModeChange(vehicleCockpitState, nextMode)
}

internal fun WorldScreenState.nudgeVehicleSteeringTrim(direction: Int) {
    vehicleCockpitState = applyVehicleSteeringTrimNudge(vehicleCockpitState, direction)
    pulseTurnStep(direction)
}

internal fun WorldScreenState.centerVehicleSteeringTrim() {
    vehicleCockpitState = vehicleCockpitState.copy(steeringTrim = 0)
    turnStepJob?.cancel()
    turnStepJob = null
    stepTurn = 0
}

internal fun WorldScreenState.toggleVehicleAutoSlow() {
    vehicleCockpitState = vehicleCockpitState.copy(
        autoSlowEnabled = !vehicleCockpitState.autoSlowEnabled,
        autoSlowTriggered = false,
    )
}

internal fun WorldScreenState.setVehiclePreferStandardPad(preferStandard: Boolean) {
    vehicleCockpitState = vehicleCockpitState.copy(
        preferStandardPad = preferStandard,
        latchedThrottle = if (preferStandard) 0 else vehicleCockpitState.latchedThrottle,
    )
    if (preferStandard) {
        turnStepJob?.cancel()
        turnStepJob = null
        stepTurn = 0
    }
}

internal fun WorldScreenState.releaseScriptControlsWithHaptic() {
    resetVehicleCockpitInputs(clearStandardPadPreference = true)
    if (host.session.state.value == ConnectionState.CONNECTED) {
        performHaptic(HapticEffect.CHIP_TAP)
        host.session.releaseScriptControls()
    }
}

internal fun WorldScreenState.toggleMouselookWithHaptic() {
    if (!rlvaMouselookForced && !renderer.cameraRig.isMouselookForced()) {
        performHaptic(HapticEffect.CHIP_TAP)
        renderer.cameraRig.toggleMouselook(host.session.bodyYawRadians)
    }
}

internal fun WorldScreenState.pulseForwardStep(dir: Int, durationMs: Long = STEP_NUDGE_MS) {
    fwdStepJob?.cancel()
    stepFwd = dir
    fwdStepJob = scope.launch {
        delay(durationMs)
        stepFwd = 0
    }
}

internal fun WorldScreenState.pulseStrafeStep(dir: Int, durationMs: Long = STEP_NUDGE_MS) {
    strafeStepJob?.cancel()
    stepStrafe = dir
    strafeStepJob = scope.launch {
        delay(durationMs)
        stepStrafe = 0
    }
}

internal fun WorldScreenState.pulseTurnStep(
    dir: Int,
    durationMs: Long = STEP_NUDGE_MS,
    orbitStepRad: Float = STEP_TURN_RAD,
) {
    if (orbitStepRad != 0f && !isLocalTurnBlocked(dir, host.session.scriptControls.value)) {
        if (renderer.cameraRig.mode.couplesAvatarHeading) {
            renderer.cameraRig.applyLocomotionTurn(deltaYaw = dir * orbitStepRad)
        } else {
            decoupledYawState.applyPulse(
                deltaYaw = dir * orbitStepRad,
                sessionBodyYaw = host.session.bodyYawRadians,
            )
        }
    }
    turnStepJob?.cancel()
    stepTurn = dir
    turnStepJob = scope.launch {
        delay(durationMs)
        stepTurn = 0
    }
}

internal fun WorldScreenState.pulseVerticalStep(dir: Int, durationMs: Long = STEP_NUDGE_MS) {
    upStepJob?.cancel()
    stepUp = dir
    upStepJob = scope.launch {
        delay(durationMs)
        stepUp = 0
    }
}

internal fun WorldScreenState.cancelVerticalStep() {
    upStepJob?.cancel()
    upStepJob = null
    stepUp = 0
}

internal fun WorldScreenState.currentHudMovementActionState(
    locomotion: AoLocomotionState = host.session.locomotion.value,
): HudMovementActionState = HudMovementActionState(
    isConnected = isConnected,
    isSeated = isSeated,
    isGroundSitting = isGroundSitting,
    isFlying = isFlying,
    isLocomotionFlying = locomotion.isFlying || locomotion.isFlyingSlow,
    isFalling = locomotion.isFalling,
    isJumping = locomotion.isJumping,
    parcelAllowsFly = parcelAllowsFly,
    rlvaCanFly = rlvaCanFly,
    rlvaCanSitGround = rlvaCanSitGround,
    rlvaCanUnsit = rlvaCanUnsit,
    postureExpanded = postureExpanded,
)

internal fun WorldScreenState.currentHudToolbarActiveIndicators(): HudToolbarActiveIndicators = HudToolbarActiveIndicators(
    activeTool = activeTool,
    postureExpanded = postureExpanded,
    camControlsExpanded = camControlsExpanded,
    isSeated = isSeated,
    isFlying = isFlying,
    hasVisibleWornHuds = visibleHudIds.isNotEmpty(),
    miniMapVisible = miniMapState.visible,
    aoEnabled = aoRuntime.enabled,
    poserEnabled = avatarPoseState.enabled,
)

internal fun WorldScreenState.createHudMovementActionDispatcher(
    locomotionProvider: () -> AoLocomotionState = { host.session.locomotion.value },
): HudMovementActionDispatcher = createHudMovementActionDispatcher(
    host = host,
    stateProvider = { currentHudMovementActionState(locomotionProvider()) },
    onSetPostureExpanded = { postureExpanded = it },
    onCancelVerticalStep = this::cancelVerticalStep,
    onPostureHaptic = { performHaptic(HapticEffect.CHIP_TAP) },
    onFlyToggleHaptic = { nextFly -> LinkpointHaptics.performToggle(hostWindowView, nextFly, hapticsEnabled) },
)

internal fun WorldScreenState.dispatchHudToolbarAction(actionId: String) {
    val movementDispatcher = createHudMovementActionDispatcher()
    dispatchHudToolbarCatalogAction(
        actionId = actionId,
        host = host,
        onOpenMoreDestination = onOpenMoreDestination,
        onOpenWorldMap = onOpenWorldMap,
        onToggleWorldTool = { tool ->
            if (activeTool == tool) {
                activeTool = ActiveWorldTool.NONE
            } else {
                openTool(tool)
            }
        },
        onToggleCameraControls = { setCameraControlsExpanded(!camControlsExpanded) },
        onToggleFly = {
            val _ = movementDispatcher.toggleFly()
        },
        onToggleSit = {
            val _ = movementDispatcher.toggleSit()
        },
        onOpenHudMenu = { hudMenuOpen = true },
        onTogglePosture = {
            val _ = movementDispatcher.togglePosture()
        },
    )
}
