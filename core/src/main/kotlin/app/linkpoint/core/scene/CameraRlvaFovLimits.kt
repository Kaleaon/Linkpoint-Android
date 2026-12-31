package app.linkpoint.core.scene

import kotlin.math.abs

internal const val RLVA_DEFAULT_FOV_DEGREES = 60f

/**
 * Resolved vertical FOV degree bounds enforced by active RLVa `@camzoommin` and `@camzoommax`
 * restrictions.
 */
internal data class CameraRlvaFovBounds(
    val minFovDegrees: Float = CameraRig.MIN_FOV_DEGREES,
    val maxFovDegrees: Float = CameraRig.MAX_FOV_DEGREES,
) {
    fun clamp(fovDegrees: Float): Float {
        val finite = if (fovDegrees.isFinite()) fovDegrees else RLVA_DEFAULT_FOV_DEGREES
        return finite.coerceIn(minFovDegrees, maxFovDegrees)
    }
}

/**
 * Convert RLVa camera zoom factors (`60° / zoomFactor`) and optional `@setcam_fovmin` /
 * `@setcam_fovmax` radian bounds into clamped vertical FOV degree bounds.
 *
 * Non-positive or non-finite values are ignored. When zoom and radian constraints combine,
 * the most restrictive lower and upper FOV bounds win; inverted ranges collapse cleanly inside
 * `[CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES]`.
 */
internal fun resolveRlvaFovBounds(
    minZoomFactor: Float?,
    maxZoomFactor: Float?,
    minFovRadians: Float? = null,
    maxFovRadians: Float? = null,
): CameraRlvaFovBounds {
    val zoomMinFov = maxZoomFactor
        ?.takeIf { it.isFinite() && it > 0f }
        ?.let { (RLVA_DEFAULT_FOV_DEGREES / it).coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES) }
        ?: CameraRig.MIN_FOV_DEGREES
    val zoomMaxFov = minZoomFactor
        ?.takeIf { it.isFinite() && it > 0f }
        ?.let { (RLVA_DEFAULT_FOV_DEGREES / it).coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES) }
        ?: CameraRig.MAX_FOV_DEGREES
    val radMinFov = minFovRadians
        ?.takeIf { it.isFinite() && it > 0f }
        ?.let { Math.toDegrees(it.toDouble()).toFloat().coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES) }
        ?: CameraRig.MIN_FOV_DEGREES
    val radMaxFov = maxFovRadians
        ?.takeIf { it.isFinite() && it > 0f }
        ?.let { Math.toDegrees(it.toDouble()).toFloat().coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES) }
        ?: CameraRig.MAX_FOV_DEGREES
    val rawMinFov = maxOf(zoomMinFov, radMinFov)
    val rawMaxFov = minOf(zoomMaxFov, radMaxFov)
    return CameraRlvaFovBounds(
        minFovDegrees = minOf(rawMinFov, rawMaxFov),
        maxFovDegrees = rawMaxFov,
    )
}

internal fun buildCubemapPoses(origin: Vec3): List<CameraPose> = listOf(
    CameraPose(origin, origin + Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f), 90f), // +X East (Front)
    CameraPose(origin, origin + Vec3(-1f, 0f, 0f), Vec3(0f, 0f, 1f), 90f), // -X West (Back)
    CameraPose(origin, origin + Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f), 90f), // +Y North (Left)
    CameraPose(origin, origin + Vec3(0f, -1f, 0f), Vec3(0f, 0f, 1f), 90f), // -Y South (Right)
    CameraPose(origin, origin + Vec3(0f, 0f, 1f), Vec3(-1f, 0f, 0f), 90f), // +Z Zenith (Up)
    CameraPose(origin, origin + Vec3(0f, 0f, -1f), Vec3(1f, 0f, 0f), 90f), // -Z Nadir (Down)
)

internal fun resolveCameraMovementStep(
    mode: CameraMode,
    cameraYaw: Float,
    lockedYawOffset: Float,
    currentAvatarYaw: Float,
    lastDispatchedAvatarYaw: Float,
    hasMovementInput: Boolean,
    explicitTurn: Int,
    stateChanged: Boolean,
    moveRefreshDue: Boolean,
    autoPilotIdle: Boolean,
    cameraTurnPulseActive: Boolean,
): CameraMovementStep {
    if (mode == CameraMode.FLYCAM) {
        return CameraMovementStep(
            shouldDispatch = false,
            avatarYaw = CameraRig.wrapAngle(currentAvatarYaw),
            effectiveTurn = 0,
            headingChangedFromCamera = false,
        )
    }
    val coupled = mode.couplesAvatarHeading
    val targetAvatarYaw = if (coupled) {
        CameraRig.wrapAngle(cameraYaw - lockedYawOffset)
    } else {
        CameraRig.wrapAngle(currentAvatarYaw)
    }
    val yawDelta = CameraRig.wrapAngle(targetAvatarYaw - lastDispatchedAvatarYaw)
    val yawThreshold = if (hasMovementInput) 0.02f else 0.03f
    val coupledYawChanged = coupled && abs(yawDelta) > yawThreshold
    val decoupledYawChanged = !coupled && hasMovementInput && abs(yawDelta) > yawThreshold
    val headingChangedFromCamera = coupledYawChanged && autoPilotIdle && explicitTurn == 0

    // When a passive camera-heading drag finishes, dispatch one final settle update so the
    // simulator locks onto the final bodyYaw (only while Auto-Pilot is idle).
    val turnSettled = !coupledYawChanged && !hasMovementInput && autoPilotIdle && cameraTurnPulseActive
    val coupledDragStarted = coupledYawChanged && autoPilotIdle && !hasMovementInput && !cameraTurnPulseActive
    val continuousYawDue = ((coupledYawChanged && autoPilotIdle) || decoupledYawChanged) && moveRefreshDue
    val shouldDispatch = (stateChanged && (autoPilotIdle || hasMovementInput)) ||
        (hasMovementInput && moveRefreshDue) ||
        coupledDragStarted ||
        continuousYawDue ||
        turnSettled

    return CameraMovementStep(
        shouldDispatch = shouldDispatch,
        avatarYaw = targetAvatarYaw,
        effectiveTurn = explicitTurn,
        headingChangedFromCamera = headingChangedFromCamera,
    )
}
