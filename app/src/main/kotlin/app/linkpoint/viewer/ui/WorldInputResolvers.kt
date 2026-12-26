package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.input.InputAxesState
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.effectiveFontScale
import kotlin.math.abs

internal fun resolveWorldToolsGridColumns(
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

internal data class RemappedHardwareAxes(
    val strafeAxis: Float,
    val turnAxis: Float,
)

internal fun remapHardwareTurnRateForCameraMode(mode: CameraMode, turnYaw: Float): Float = if (mode == CameraMode.MOUSELOOK) 0f else turnYaw

internal fun remapHardwareMoveAxesForCameraMode(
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

internal fun remapHardwareMovementPulseForCameraMode(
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

internal fun effectiveJoystickHorizontalMode(
    mode: CameraMode,
    preferred: JoystickHorizontalMode,
): JoystickHorizontalMode = if (mode == CameraMode.MOUSELOOK) {
    JoystickHorizontalMode.STRAFE
} else {
    preferred
}

internal data class ResolvedTouchHorizontalMovement(
    val activeTurnRate: Float,
    val strafe: Int,
    val turn: Int,
    val stepTurn: Int,
)

internal fun resolveDpadStrafeActive(
    theaterCockpitActive: Boolean,
    mode: CameraMode,
    preferredHorizontalMode: JoystickHorizontalMode,
): Boolean = theaterCockpitActive &&
    effectiveJoystickHorizontalMode(mode, preferredHorizontalMode) == JoystickHorizontalMode.STRAFE

internal fun resolveTouchHorizontalMovementForCameraMode(
    mode: CameraMode,
    stick: TouchJoystickState,
    uiTurn: Int,
    stepStrafe: Int,
    stepTurn: Int,
    dpadStrafeActive: Boolean = false,
): ResolvedTouchHorizontalMovement {
    val stickTurnDir = if (stick.active) analogTurnDirection(stick.turnRate) else 0
    return if (mode == CameraMode.MOUSELOOK) {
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

internal fun resolveTouchJoystickDiscreteStep(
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

internal fun resolveDpadHorizontalTapAction(
    mode: CameraMode,
    isLeft: Boolean,
): WorldAction = remapHardwareMovementPulseForCameraMode(
    mode = mode,
    action = if (isLeft) WorldAction.TURN_LEFT else WorldAction.TURN_RIGHT,
)

internal fun shouldDispatchWorldInput(
    isWorldResumed: Boolean,
    isWindowFocused: Boolean,
    overlaySuppressed: Boolean = false,
): Boolean = isWorldResumed && isWindowFocused && !overlaySuppressed

internal fun shouldShowReleaseKeysChip(scriptControls: ScriptControlState): Boolean = scriptControls.hasCapturedControls

internal fun shouldShowFireButton(
    isMouselook: Boolean,
    scriptControls: ScriptControlState,
): Boolean = isMouselook || scriptControls.hasButtonCapture

internal fun shouldShowVerticalButtons(
    isSeated: Boolean,
    scriptControls: ScriptControlState,
): Boolean = !isSeated || scriptControls.hasVerticalCapture

internal fun shouldUseFlightVerticalLabels(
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
internal fun resolvePrimaryFireActive(
    touchFirePressed: Boolean,
    hardwarePrimaryFire: Boolean,
    rightTriggerPressed: Boolean,
    isMouselook: Boolean,
    scriptControls: ScriptControlState,
): Boolean = touchFirePressed ||
    hardwarePrimaryFire ||
    ((isMouselook || scriptControls.hasButtonCapture) && rightTriggerPressed)

internal fun resolveActiveZoomRate(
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

internal fun isLocalTurnBlocked(
    turnDirection: Int,
    scriptControls: ScriptControlState,
): Boolean = when {
    turnDirection > 0 -> scriptControls.isBlocked(AgentControl.YAW_POS)
    turnDirection < 0 -> scriptControls.isBlocked(AgentControl.YAW_NEG)
    else -> false
}

internal fun resolveLocalTurnRate(
    activeTurnRate: Float,
    scriptControls: ScriptControlState,
): Float = when {
    activeTurnRate > 0f && scriptControls.isBlocked(AgentControl.YAW_POS) -> 0f
    activeTurnRate < 0f && scriptControls.isBlocked(AgentControl.YAW_NEG) -> 0f
    else -> activeTurnRate
}
