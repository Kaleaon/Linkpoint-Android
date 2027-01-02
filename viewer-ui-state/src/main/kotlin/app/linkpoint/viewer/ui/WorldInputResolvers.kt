package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.input.InputAxesState
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.effectiveFontScale
import kotlin.math.abs

fun resolveWorldToolsGridColumns(
    availableWidthDp: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Int {
    val effectiveScale = effectiveFontScale(fontScale, largeTypeEnabled)
    return when {
        availableWidthDp < 240.dp || effectiveScale >= 1.75f -> 1
        availableWidthDp < 360.dp || effectiveScale >= 1.15f -> 2
        else -> 3
    }
}

data class RemappedHardwareAxes(
    val strafeAxis: Float,
    val turnAxis: Float,
)

fun remapHardwareTurnRateForCameraMode(mode: CameraMode, turnYaw: Float): Float = if (mode == CameraMode.MOUSELOOK) 0f else turnYaw

fun remapHardwareMoveAxesForCameraMode(
    mode: CameraMode,
    moveStrafe: Float,
    turnYaw: Float,
): RemappedHardwareAxes = if (mode == CameraMode.MOUSELOOK) {
    RemappedHardwareAxes(
        strafeAxis = (moveStrafe + turnYaw).coerceIn(-1f, 1f),
        turnAxis = 0f,
    )
} else {
    RemappedHardwareAxes(
        strafeAxis = moveStrafe,
        turnAxis = turnYaw,
    )
}

fun remapHardwareMovementPulseForCameraMode(
    mode: CameraMode,
    action: WorldAction,
): WorldAction = if (mode == CameraMode.MOUSELOOK) {
    when (action) {
        WorldAction.TURN_LEFT -> WorldAction.STRAFE_LEFT
        WorldAction.TURN_RIGHT -> WorldAction.STRAFE_RIGHT
        else -> action
    }
} else {
    action
}

fun effectiveJoystickHorizontalMode(
    mode: CameraMode,
    preferred: JoystickHorizontalMode,
): JoystickHorizontalMode = if (mode == CameraMode.MOUSELOOK) {
    JoystickHorizontalMode.STRAFE
} else {
    preferred
}

data class ResolvedTouchHorizontalMovement(
    val activeTurnRate: Float,
    val strafe: Int,
    val turn: Int,
    val stepTurn: Int,
)

fun resolveDpadStrafeActive(
    theaterCockpitActive: Boolean,
    mode: CameraMode,
    preferredHorizontalMode: JoystickHorizontalMode,
): Boolean = theaterCockpitActive &&
    effectiveJoystickHorizontalMode(mode, preferredHorizontalMode) == JoystickHorizontalMode.STRAFE

fun resolveTouchHorizontalMovementForCameraMode(
    mode: CameraMode,
    stick: TouchJoystickState,
    uiTurn: Int,
    stepStrafe: Int,
    stepTurn: Int,
    dpadStrafeActive: Boolean = false,
    preserveTurnInMouselook: Boolean = false,
): ResolvedTouchHorizontalMovement {
    val stickTurnDir = if (stick.active) analogTurnDirection(stick.turnRate) else 0
    return if (mode == CameraMode.MOUSELOOK && !preserveTurnInMouselook) {
        val strafe = when {
            stick.active && stick.strafeDir != 0 -> stick.strafeDir
            stickTurnDir != 0 -> stickTurnDir
            uiTurn != 0 -> uiTurn
            stepStrafe != 0 -> stepStrafe
            else -> stepTurn
        }
        ResolvedTouchHorizontalMovement(
            activeTurnRate = 0f,
            strafe = strafe,
            turn = 0,
            stepTurn = 0,
        )
    } else {
        val activeTurnRate = when {
            stick.active && abs(stick.turnRate) > ANALOG_TURN_THRESHOLD -> stick.turnRate
            !dpadStrafeActive && uiTurn != 0 -> uiTurn.toFloat()
            else -> 0f
        }
        val strafe = when {
            stick.active && stick.strafeDir != 0 -> stick.strafeDir
            dpadStrafeActive && uiTurn != 0 -> uiTurn
            else -> stepStrafe
        }
        val turn = when {
            stickTurnDir != 0 -> stickTurnDir
            !dpadStrafeActive && uiTurn != 0 -> uiTurn
            else -> stepTurn
        }
        ResolvedTouchHorizontalMovement(
            activeTurnRate = activeTurnRate,
            strafe = strafe,
            turn = turn,
            stepTurn = stepTurn,
        )
    }
}

fun resolveTouchJoystickDiscreteStep(
    mode: CameraMode,
    preferred: JoystickHorizontalMode,
    direction: JoystickDirection,
): WorldAction = when (direction) {
    JoystickDirection.FORWARD -> WorldAction.MOVE_FORWARD

    JoystickDirection.BACKWARD -> WorldAction.MOVE_BACKWARD

    JoystickDirection.LEFT -> if (effectiveJoystickHorizontalMode(mode, preferred) == JoystickHorizontalMode.TURN) {
        WorldAction.TURN_LEFT
    } else {
        WorldAction.STRAFE_LEFT
    }

    JoystickDirection.RIGHT -> if (effectiveJoystickHorizontalMode(mode, preferred) == JoystickHorizontalMode.TURN) {
        WorldAction.TURN_RIGHT
    } else {
        WorldAction.STRAFE_RIGHT
    }
}

fun resolveDpadHorizontalTapAction(
    mode: CameraMode,
    isLeft: Boolean,
): WorldAction = remapHardwareMovementPulseForCameraMode(
    mode = mode,
    action = if (isLeft) WorldAction.TURN_LEFT else WorldAction.TURN_RIGHT,
)

fun shouldDispatchWorldInput(
    isWorldResumed: Boolean,
    isWindowFocused: Boolean,
    overlaySuppressed: Boolean = false,
): Boolean = isWorldResumed && isWindowFocused && !overlaySuppressed

fun shouldShowReleaseKeysChip(scriptControls: ScriptControlState): Boolean = scriptControls.hasCapturedControls

fun shouldShowFireButton(
    isMouselook: Boolean,
    scriptControls: ScriptControlState,
): Boolean = isMouselook || scriptControls.hasButtonCapture

fun shouldShowVerticalButtons(
    isSeated: Boolean,
    scriptControls: ScriptControlState,
): Boolean = !isSeated || scriptControls.hasVerticalCapture

fun shouldUseFlightVerticalLabels(
    isFlying: Boolean,
    isSeated: Boolean,
    scriptControls: ScriptControlState,
): Boolean = isFlying || (isSeated && scriptControls.hasVerticalCapture)

/**
 * Resolves whether primary fire is active for the current frame.
 *
 * [rightTriggerPressed] is the contextual Mouselook / script button-capture fire fallback emitted
 * only when `KEYCODE_BUTTON_R2` keeps its default [WorldAction.ZOOM_IN] binding; explicit
 * [WorldAction.PRIMARY_FIRE] bindings (on R2 or any other control) arrive via [hardwarePrimaryFire].
 */
fun resolvePrimaryFireActive(
    touchFirePressed: Boolean,
    hardwarePrimaryFire: Boolean,
    rightTriggerPressed: Boolean,
    isMouselook: Boolean,
    scriptControls: ScriptControlState,
): Boolean = touchFirePressed ||
    hardwarePrimaryFire ||
    ((isMouselook || scriptControls.hasButtonCapture) && rightTriggerPressed)

fun resolveActiveZoomRate(
    axes: InputAxesState,
    uiZoom: Float,
    isMouselook: Boolean,
    scriptControls: ScriptControlState,
): Float {
    val hardwareZoomDelta = if (isMouselook || scriptControls.hasButtonCapture) {
        axes.zoomDeltaWithoutRightTrigger
    } else {
        axes.zoomDelta
    }
    return if (abs(hardwareZoomDelta) > 0.01f) hardwareZoomDelta else uiZoom
}

fun isLocalTurnBlocked(
    turnDirection: Int,
    scriptControls: ScriptControlState,
): Boolean = when {
    turnDirection > 0 -> scriptControls.isBlocked(AgentControl.YAW_POS)
    turnDirection < 0 -> scriptControls.isBlocked(AgentControl.YAW_NEG)
    else -> false
}

fun resolveLocalTurnRate(
    activeTurnRate: Float,
    scriptControls: ScriptControlState,
): Float = when {
    activeTurnRate > 0f && scriptControls.isBlocked(AgentControl.YAW_POS) -> 0f
    activeTurnRate < 0f && scriptControls.isBlocked(AgentControl.YAW_NEG) -> 0f
    else -> activeTurnRate
}

/** Throttle interaction mode for the adaptive vehicle cockpit HUD. */
enum class VehicleThrottleMode {
    /** Sustains forward (`AT_POS`) or reverse (`AT_NEG`) input hands-free until released or auto-slowed. */
    CONTINUOUS_LATCH,

    /** Sends discrete forward/reverse pulses for tap-for-gear scripted vehicles. */
    GEAR_STEP,
}

/**
 * Resolved adaptive vehicle cockpit activation state and captured `AgentControl` capabilities.
 *
 * Preserves existing Release Keys, Fire, and vertical button contracts while allowing the HUD
 * to switch from walking controls to a vehicle cockpit whenever `isSeated && scriptControls.hasCapturedControls`.
 */
data class VehicleCockpitCapabilities(
    val vehicleControlActive: Boolean,
    val cockpitActive: Boolean,
    val hasForwardReverseCapture: Boolean,
    val hasSteeringCapture: Boolean,
    val hasVerticalCapture: Boolean,
    val hasFireCapture: Boolean,
)

/** Interactive state for the adaptive vehicle cockpit HUD and border-guard auto-slow protection. */
data class VehicleCockpitControlState(
    val throttleMode: VehicleThrottleMode = VehicleThrottleMode.CONTINUOUS_LATCH,
    val latchedThrottle: Int = 0,
    val steeringTrim: Int = 0,
    val preferStandardPad: Boolean = false,
    val autoSlowEnabled: Boolean = true,
    val autoSlowSpeedThresholdMps: Float = RegionBorderGuardState.DEFAULT_AUTO_SLOW_SPEED_MPS,
    val autoSlowTriggered: Boolean = false,
) {
    companion object {
        const val MAX_STEERING_TRIM_STEPS: Int = 3
    }
}

/** Compact vehicle telemetry snapshot shown inside the cockpit HUD strip. */
data class VehicleTelemetrySnapshot(
    val horizontalSpeedMps: Float? = null,
    val headingDegrees: Int? = null,
    val altitudeMeters: Float? = null,
)

private const val VEHICLE_FORWARD_REVERSE_MASK: Long =
    AgentControl.AT_POS or AgentControl.AT_NEG or AgentControl.NUDGE_AT_POS or AgentControl.NUDGE_AT_NEG

private const val VEHICLE_STEERING_MASK: Long =
    AgentControl.LEFT_POS or
        AgentControl.LEFT_NEG or
        AgentControl.TURN_LEFT or
        AgentControl.TURN_RIGHT or
        AgentControl.YAW_POS or
        AgentControl.YAW_NEG or
        AgentControl.NUDGE_LEFT_POS or
        AgentControl.NUDGE_LEFT_NEG

fun resolveVehicleCockpitCapabilities(
    isSeated: Boolean,
    scriptControls: ScriptControlState,
    preferStandardPad: Boolean = false,
): VehicleCockpitCapabilities {
    val vehicleActive = isSeated && scriptControls.hasCapturedControls
    return VehicleCockpitCapabilities(
        vehicleControlActive = vehicleActive,
        cockpitActive = vehicleActive && !preferStandardPad,
        hasForwardReverseCapture = (scriptControls.capturedMask and VEHICLE_FORWARD_REVERSE_MASK) != 0L,
        hasSteeringCapture = (scriptControls.capturedMask and VEHICLE_STEERING_MASK) != 0L,
        hasVerticalCapture = scriptControls.hasVerticalCapture,
        hasFireCapture = scriptControls.hasButtonCapture,
    )
}

fun shouldActivateVehicleCockpit(
    isSeated: Boolean,
    scriptControls: ScriptControlState,
    preferStandardPad: Boolean = false,
): Boolean = resolveVehicleCockpitCapabilities(
    isSeated = isSeated,
    scriptControls = scriptControls,
    preferStandardPad = preferStandardPad,
).cockpitActive

const val VEHICLE_STEERING_TRIM_SLOT_MS: Long = 96L
const val VEHICLE_STEERING_TRIM_CYCLE_SLOTS: Int = 4

fun resolveEffectiveVehicleForwardInput(
    controlState: VehicleCockpitControlState,
    vehicleControlActive: Boolean,
    manualForward: Int,
): Int {
    if (manualForward != 0) return manualForward.coerceIn(-1, 1)
    if (!vehicleControlActive || controlState.preferStandardPad) return 0
    if (controlState.throttleMode != VehicleThrottleMode.CONTINUOUS_LATCH) return 0
    return controlState.latchedThrottle.coerceIn(-1, 1)
}

fun resolveVehicleSteeringTrimPulse(
    controlState: VehicleCockpitControlState,
    vehicleControlActive: Boolean,
    elapsedMs: Long,
): Int {
    if (!vehicleControlActive || controlState.preferStandardPad) return 0
    val clampedTrim = controlState.steeringTrim.coerceIn(
        -VehicleCockpitControlState.MAX_STEERING_TRIM_STEPS,
        VehicleCockpitControlState.MAX_STEERING_TRIM_STEPS,
    )
    if (clampedTrim == 0) return 0
    val slotIndex = ((elapsedMs.coerceAtLeast(0L) / VEHICLE_STEERING_TRIM_SLOT_MS) % VEHICLE_STEERING_TRIM_CYCLE_SLOTS).toInt()
    val activeSlots = abs(clampedTrim)
    return if (slotIndex < activeSlots) {
        if (clampedTrim > 0) 1 else -1
    } else {
        0
    }
}

fun resolveEffectiveVehicleTurnInput(
    controlState: VehicleCockpitControlState,
    vehicleControlActive: Boolean,
    manualTurn: Int,
    elapsedMs: Long,
): Int {
    if (manualTurn != 0) return manualTurn.coerceIn(-1, 1)
    return resolveVehicleSteeringTrimPulse(
        controlState = controlState,
        vehicleControlActive = vehicleControlActive,
        elapsedMs = elapsedMs,
    )
}

fun applyVehicleThrottleLatchToggle(
    controlState: VehicleCockpitControlState,
    direction: Int,
): VehicleCockpitControlState {
    val normalized = direction.coerceIn(-1, 1)
    val nextLatch = if (normalized == 0 || controlState.latchedThrottle == normalized) 0 else normalized
    return controlState.copy(
        latchedThrottle = nextLatch,
        autoSlowTriggered = false,
    )
}

fun applyVehicleThrottleModeChange(
    controlState: VehicleCockpitControlState,
    mode: VehicleThrottleMode,
): VehicleCockpitControlState = controlState.copy(
    throttleMode = mode,
    latchedThrottle = if (mode == VehicleThrottleMode.GEAR_STEP) 0 else controlState.latchedThrottle,
    autoSlowTriggered = false,
)

fun applyVehicleSteeringTrimNudge(
    controlState: VehicleCockpitControlState,
    direction: Int,
): VehicleCockpitControlState {
    val step = direction.coerceIn(-1, 1)
    val nextTrim = (controlState.steeringTrim + step).coerceIn(
        -VehicleCockpitControlState.MAX_STEERING_TRIM_STEPS,
        VehicleCockpitControlState.MAX_STEERING_TRIM_STEPS,
    )
    return controlState.copy(steeringTrim = nextTrim)
}

fun shouldResetVehicleCockpitState(
    isSeated: Boolean,
    scriptControls: ScriptControlState,
    regionCrossingFailed: Boolean = false,
): Boolean = !isSeated || !scriptControls.hasCapturedControls || regionCrossingFailed

fun applyVehicleCockpitReset(
    controlState: VehicleCockpitControlState,
    clearStandardPadPreference: Boolean = false,
): VehicleCockpitControlState = controlState.copy(
    latchedThrottle = 0,
    steeringTrim = 0,
    preferStandardPad = if (clearStandardPadPreference) false else controlState.preferStandardPad,
    autoSlowTriggered = false,
)

fun applyVehicleAutoSlow(
    controlState: VehicleCockpitControlState,
    borderGuard: RegionBorderGuardState,
): VehicleCockpitControlState {
    if (!controlState.autoSlowEnabled) {
        return if (controlState.autoSlowTriggered) controlState.copy(autoSlowTriggered = false) else controlState
    }
    if (controlState.latchedThrottle != 0 && borderGuard.shouldTriggerAutoSlow(controlState.autoSlowSpeedThresholdMps)) {
        return controlState.copy(
            latchedThrottle = 0,
            autoSlowTriggered = true,
        )
    }
    if (!borderGuard.isWarningActive && controlState.autoSlowTriggered) {
        return controlState.copy(autoSlowTriggered = false)
    }
    return controlState
}

fun formatCompassCardinal(headingDegrees: Int?): String? {
    val deg = headingDegrees ?: return null
    val normalized = ((deg % 360) + 360) % 360
    val index = ((normalized + 22) / 45) % 8
    return when (index) {
        0 -> "N"
        1 -> "NE"
        2 -> "E"
        3 -> "SE"
        4 -> "S"
        5 -> "SW"
        6 -> "W"
        else -> "NW"
    }
}
