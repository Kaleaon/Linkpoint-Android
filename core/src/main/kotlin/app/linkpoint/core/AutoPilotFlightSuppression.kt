package app.linkpoint.core

import app.linkpoint.core.tools.AoLocomotionState

internal enum class AutoPilotFlightSuppressionReason {
    SIM_FORCED_LANDING,
    VERTICAL_STALL,
}

internal data class AutoPilotFlightSuppression(
    val reason: AutoPilotFlightSuppressionReason,
    val suppressedAtMs: Long,
    val targetX: Float,
    val targetY: Float,
    val targetZ: Float,
)

internal fun reconcileLocomotionPosture(
    cur: AoLocomotionState,
    seated: Boolean,
    groundSitting: Boolean,
    nextSwimming: Boolean,
): AoLocomotionState {
    val clearPosture = seated || groundSitting
    val nextFalling = if (clearPosture) false else cur.isFalling
    val nextPreJumping = if (clearPosture) false else cur.isPreJumping
    val nextJumping = if (clearPosture) false else cur.isJumping
    val nextLanding = if (clearPosture) false else cur.isLanding
    val nextSoftLanding = if (clearPosture) false else cur.isSoftLanding
    val nextFlyingSlow = if (clearPosture) false else cur.isFlyingSlow
    val nextCrouching = if (clearPosture) false else cur.isCrouching
    val nextCrouchWalking = if (clearPosture) false else cur.isCrouchWalking
    return if (
        cur.isSeated == seated &&
        cur.isGroundSitting == groundSitting &&
        cur.isFalling == nextFalling &&
        cur.isPreJumping == nextPreJumping &&
        cur.isJumping == nextJumping &&
        cur.isLanding == nextLanding &&
        cur.isSoftLanding == nextSoftLanding &&
        cur.isFlyingSlow == nextFlyingSlow &&
        cur.isCrouching == nextCrouching &&
        cur.isCrouchWalking == nextCrouchWalking &&
        cur.isSwimming == nextSwimming
    ) {
        cur
    } else {
        cur.copy(
            isSeated = seated,
            isGroundSitting = groundSitting,
            isFalling = nextFalling,
            isPreJumping = nextPreJumping,
            isJumping = nextJumping,
            isLanding = nextLanding,
            isSoftLanding = nextSoftLanding,
            isFlyingSlow = nextFlyingSlow,
            isCrouching = nextCrouching,
            isCrouchWalking = nextCrouchWalking,
            isSwimming = nextSwimming,
        )
    }
}
