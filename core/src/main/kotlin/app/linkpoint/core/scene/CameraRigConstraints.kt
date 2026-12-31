package app.linkpoint.core.scene

import app.linkpoint.core.scene.CameraRig.AppliedSitCamera
import app.linkpoint.core.scene.CameraRig.Companion.MAX_DISTANCE
import app.linkpoint.core.scene.CameraRig.Companion.MIN_DISTANCE
import app.linkpoint.core.scene.CameraRig.Companion.MOUSELOOK_LOCK_MAX_DISTANCE
import app.linkpoint.core.scene.CameraRig.Companion.UNCONSTRAINED_MAX_DISTANCE
import app.linkpoint.core.scene.CameraRig.Companion.ZERO_UUID
import app.linkpoint.core.scene.CameraRig.Companion.wrapAngle
import java.util.UUID

/** Update the live world-space transform of the active seat/vehicle prim (or clear with nulls). */
internal fun CameraRig.updateSitFrameImpl(origin: Vec3?, rotation: Quat?) {
    val oldRot = activeSeatedRotation()
    val oldSource = seatedMouselook.rotationSource
    sitFrameOrigin = origin
    sitFrameRotation = SeatedMouselookBasis.sanitizeRotation(rotation)
    if (origin == null && rotation == null) {
        seatedHeadingRad = null
        seatedAvatarRotation = null
    }
    notifySeatedRotationUpdated(oldRot, oldSource)
}

/** Update the live world-space rotation of the seated avatar (or clear with null). */
internal fun CameraRig.updateSeatedAvatarRotationImpl(rotation: Quat?) {
    val oldRot = activeSeatedRotation()
    val oldSource = seatedMouselook.rotationSource
    seatedAvatarRotation = SeatedMouselookBasis.sanitizeRotation(rotation)
    notifySeatedRotationUpdated(oldRot, oldSource)
}

/** Update the live world-space heading (radians) of the seated avatar or seat prim (or clear with null). */
internal fun CameraRig.updateSeatedHeadingImpl(headingRad: Float?) {
    seatedHeadingRad = headingRad?.takeIf { it.isFinite() }?.let { wrapAngle(it) }
}

/**
 * Resolve and store the live world-space transform of the active seat prim from [scene]
 * at [nowNanos], preferring [sitTargetId] (O(1) lookup via [SceneStore.findByFullId]) so
 * child-prim sit targets frame correctly, and falling back to [fallbackParentLocalId]
 * (the avatar's linkset root `parentId`) when [sitTargetId] is null, zero, missing, or
 * has an incomplete parent chain.
 *
 * Returns the resolved `(origin, rotation)` pair, or null when neither prim can be resolved.
 */
internal fun CameraRig.updateSitFrameImpl(
    scene: SceneStore,
    fallbackParentLocalId: Long = 0L,
    nowNanos: Long = System.nanoTime(),
): Pair<Vec3, Quat>? {
    val targetTransform = sitTargetId
        ?.takeIf { it != ZERO_UUID }
        ?.let { scene.findByFullId(it) }
        ?.let { scene.interpolatedWorldTransform(it, nowNanos) }
    val resolved = targetTransform
        ?: fallbackParentLocalId
            .takeIf { it != 0L }
            ?.let { scene.get(it) }
            ?.let { scene.interpolatedWorldTransform(it, nowNanos) }
    updateSitFrame(resolved?.first, resolved?.second)
    return resolved
}

/** Apply simulator-supplied sit camera offsets and optional forced mouselook from `AvatarSitResponse`. */
internal fun CameraRig.applySitCameraImpl(
    eyeOffset: Vec3,
    atOffset: Vec3,
    forceMouselook: Boolean,
    targetId: UUID? = null,
) {
    val hasSitOffsets = eyeOffset != Vec3.ZERO || atOffset != Vec3.ZERO
    val incoming = AppliedSitCamera(
        eyeOffset = eyeOffset,
        atOffset = atOffset,
        forceMouselook = forceMouselook,
        targetId = targetId,
    )
    val activeOffsetsMatch = if (hasSitOffsets) {
        sitEyeOffset == eyeOffset && sitAtOffset == atOffset && sitTargetId == targetId
    } else {
        sitEyeOffset == null && sitAtOffset == null && sitTargetId == null
    }
    if (appliedSitCamera == incoming && activeOffsetsMatch) {
        return
    }
    appliedSitCamera = incoming
    if (hasSitOffsets) {
        sitEyeOffset = eyeOffset
        sitAtOffset = atOffset
        sitTargetId = targetId
        if (scriptedCameraSuspended) {
            followCam.resetIntegrator()
        }
        scriptedCameraSuspended = false
    } else {
        clearSitOffsets()
    }
    if (isMouselookForced()) {
        if (!forceMouselook) {
            sitForcedMouselook = false
            sitPreviousMode = null
        }
        mode = CameraMode.MOUSELOOK
        lockedYawOffset = 0f
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
        pitch = pitch.coerceIn(-1.2f, 1.2f)
        clampDistance()
        return
    }
    if (forceMouselook) {
        if (isMouselookAllowed()) {
            if (mode != CameraMode.MOUSELOOK) {
                sitForcedMouselook = true
                sitPreviousMode = mode
            }
            mode = CameraMode.MOUSELOOK
            lockedYawOffset = 0f
            focusTarget = null
            freeOffset = Vec3.ZERO
            clearPendingAnchors()
            pitch = pitch.coerceIn(-1.2f, 1.2f)
        } else {
            sitForcedMouselook = false
            sitPreviousMode = null
            reconcileModeWithDistanceLimits()
            clampDistance()
        }
    } else {
        sitForcedMouselook = false
        sitPreviousMode = null
        if (hasSitOffsets) {
            mode = CameraMode.ORBIT
            focusTarget = null
            freeOffset = Vec3.ZERO
            clearPendingAnchors()
            lockedYawOffset = 0f
            clampDistance()
        }
    }
}

internal fun CameraRig.clearSitOffsets() {
    sitEyeOffset = null
    sitAtOffset = null
    sitFrameOrigin = null
    sitFrameRotation = null
    seatedAvatarRotation = null
    seatedMouselook.clear()
    seatedHeadingRad = null
    sitTargetId = null
}

/** Clear any active sit camera overrides so standard orbit/follow camera resumes. */
internal fun CameraRig.clearSitCameraImpl() {
    if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) {
        val refRot = activeSeatedRotation()
        seatedMouselook.active = false
        seatedMouselook.syncWorldFromLocal(yaw, refRot, ::writeWorldAnglesSilently)
    }
    clearSitOffsets()
    appliedSitCamera = null
    val wasSitForced = sitForcedMouselook
    val priorMode = sitPreviousMode
    sitForcedMouselook = false
    sitPreviousMode = null
    if (wasSitForced && mode == CameraMode.MOUSELOOK && !isMouselookForced()) {
        val restoredMode = when {
            priorMode == null || priorMode == CameraMode.MOUSELOOK -> CameraMode.ORBIT
            priorMode.isDecoupled && !cameraUnlockAllowed -> CameraMode.ORBIT
            else -> priorMode
        }
        mode = restoredMode
        lockedYawOffset = 0f
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
        distance = distance.coerceAtLeast(4.5f)
        clampDistance()
    }
}

/** Apply an active scripted follow-camera parameter snapshot (or clear when null/inactive). */
internal fun CameraRig.applyFollowCamImpl(params: FollowCamParams?) {
    if (params != null && params.active && params == followCam.activeParams) {
        return
    }
    val wasActive = followCam.isActive
    val prevSourceId = followCam.activeParams?.sourceObjectId
    followCam.applyParams(params)
    if (params != null && params.active) {
        val activatedOrSourceChanged = !wasActive || prevSourceId != params.sourceObjectId
        if (activatedOrSourceChanged) {
            followCam.resetIntegrator()
            scriptedCameraSuspended = false
        }
    }
}

/** Clear any active scripted follow-camera override so standard camera control resumes. */
internal fun CameraRig.clearFollowCamImpl() {
    followCam.clear()
}

/** Apply a simulator camera collide plane `(nx, ny, nz, d)`, normalizing by `normalLength()`, or clear when null/degenerate. */
internal fun CameraRig.applyCameraConstraintImpl(plane: Vec4?) {
    if (plane == null ||
        !plane.x.isFinite() ||
        !plane.y.isFinite() ||
        !plane.z.isFinite() ||
        !plane.w.isFinite()
    ) {
        cameraConstraintPlane = null
        return
    }
    val len = plane.normalLength()
    cameraConstraintPlane = if (len.isFinite() && len > 1e-6f) {
        Vec4(plane.x / len, plane.y / len, plane.z / len, plane.w / len)
    } else {
        null
    }
}

/**
 * Step the scripted follow-camera integrator for one rendered frame.
 * Called by renderers before [resolveMono] and [resolveStereoEyes].
 */
internal fun CameraRig.stepFollowCamImpl(
    dtSeconds: Float,
    avatarPos: Vec3,
    avatarEyeHeight: Float = 1.62f,
    avatarHeadingRad: Float = yaw,
) {
    if (mode == CameraMode.MOUSELOOK || scriptedCameraSuspended) return
    followCam.step(
        dtSeconds = dtSeconds,
        avatarPos = avatarPos,
        avatarEyeHeight = avatarEyeHeight,
        avatarHeadingRad = avatarHeadingRad,
        minDistanceLimit = minDistanceLimit,
        maxDistanceLimit = maxDistanceLimit,
    )
}

/** Enable or disable camera constraints override, immediately re-clamping [distance]. */
internal fun CameraRig.setDisableCameraConstraintsImpl(enabled: Boolean) {
    disableCameraConstraints = enabled
    clampDistance()
}

internal fun CameraRig.baseMaxDistance(): Float = if (disableCameraConstraints) UNCONSTRAINED_MAX_DISTANCE else MAX_DISTANCE

/** Effective minimum orbit distance respecting optional [minDistanceLimit] and [maxDistanceLimit]. */
internal fun CameraRig.effectiveMinDistanceImpl(): Float {
    val hi = effectiveMaxDistance()
    val lo = minDistanceLimit?.coerceIn(0f, baseMaxDistance()) ?: MIN_DISTANCE
    return minOf(lo, hi)
}

/** Effective maximum orbit distance respecting optional [maxDistanceLimit]. */
internal fun CameraRig.effectiveMaxDistanceImpl(): Float {
    val maxBound = baseMaxDistance()
    return maxDistanceLimit?.coerceIn(0f, maxBound) ?: maxBound
}

/** True when active RLVa `@camdistmax` forces first-person [CameraMode.MOUSELOOK]. */
internal fun CameraRig.isMouselookForcedImpl(): Boolean = effectiveMaxDistance() <= MOUSELOOK_LOCK_MAX_DISTANCE

/** True when entering or staying in [CameraMode.MOUSELOOK] is permitted by active RLVa distance limits. */
internal fun CameraRig.isMouselookAllowedImpl(): Boolean {
    if (isMouselookForced()) return true
    val minLimit = minDistanceLimit
    return minLimit == null || minLimit <= MIN_DISTANCE
}

/** Effective minimum vertical FOV in degrees respecting active RLVa `@camzoommax` bounds. */
internal fun CameraRig.effectiveMinFovDegreesImpl(): Float = rlvaFovBounds.minFovDegrees

/** Effective maximum vertical FOV in degrees respecting active RLVa `@camzoommin` bounds. */
internal fun CameraRig.effectiveMaxFovDegreesImpl(): Float = rlvaFovBounds.maxFovDegrees

/** Update active RLVa camera FOV zoom and radian bounds (`@camzoom*` / `@setcam_fov*`) and clamp [fovDegrees]. */
internal fun CameraRig.applyZoomLimitsImpl(
    minZoomFactor: Float?,
    maxZoomFactor: Float?,
    minFovRadians: Float? = minFovRadiansLimit,
    maxFovRadians: Float? = maxFovRadiansLimit,
) {
    minZoomFactorLimit = minZoomFactor
    maxZoomFactorLimit = maxZoomFactor
    minFovRadiansLimit = minFovRadians
    maxFovRadiansLimit = maxFovRadians
    rlvaFovBounds = resolveRlvaFovBounds(
        minZoomFactor = minZoomFactor,
        maxZoomFactor = maxZoomFactor,
        minFovRadians = minFovRadians,
        maxFovRadians = maxFovRadians,
    )
    fovDegrees = fovDegrees
}

/** Update active RLVa camera distance bounds, optional FOV zoom/radian bounds, and unlock state, reconcile [mode], and immediately clamp [distance] and [fovDegrees]. */
internal fun CameraRig.applyDistanceLimitsImpl(
    minMeters: Float?,
    maxMeters: Float?,
    allowCameraUnlock: Boolean = true,
    minZoomFactor: Float? = minZoomFactorLimit,
    maxZoomFactor: Float? = maxZoomFactorLimit,
    minFovRadians: Float? = minFovRadiansLimit,
    maxFovRadians: Float? = maxFovRadiansLimit,
) {
    minDistanceLimit = minMeters
    maxDistanceLimit = maxMeters
    cameraUnlockAllowed = allowCameraUnlock
    applyZoomLimits(
        minZoomFactor = minZoomFactor,
        maxZoomFactor = maxZoomFactor,
        minFovRadians = minFovRadians,
        maxFovRadians = maxFovRadians,
    )
    reconcileModeWithDistanceLimits()
    if (isMouselookForced()) {
        cancelCameraRail()
    }
    clampDistance()
}

internal fun CameraRig.reconcileModeWithDistanceLimits() {
    if (isMouselookForced()) {
        if (mode != CameraMode.MOUSELOOK) {
            mode = CameraMode.MOUSELOOK
            lockedYawOffset = 0f
            focusTarget = null
            freeOffset = Vec3.ZERO
            clearPendingAnchors()
            flycam.resetVelocities()
        }
    } else if (!isMouselookAllowed() && mode == CameraMode.MOUSELOOK) {
        mode = CameraMode.ORBIT
        lockedYawOffset = 0f
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
    } else if (!cameraUnlockAllowed && mode.isDecoupled) {
        mode = CameraMode.ORBIT
        lockedYawOffset = 0f
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
        flycam.resetVelocities()
    }
}

/** Clamp [distance] into `[effectiveMinDistance(), effectiveMaxDistance()]`. */
internal fun CameraRig.clampDistanceImpl() {
    val lo = effectiveMinDistance()
    val hi = effectiveMaxDistance()
    distance = distance.coerceIn(lo, hi)
}
