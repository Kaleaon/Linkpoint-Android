package app.linkpoint.core.scene

import app.linkpoint.core.scene.CameraRig.Companion.DEFAULT_DISTANCE
import app.linkpoint.core.scene.CameraRig.Companion.DEFAULT_PITCH
import app.linkpoint.core.scene.CameraRig.Companion.MAX_PASSTHROUGH_DISTANCE_METERS
import app.linkpoint.core.scene.CameraRig.Companion.MAX_PASSTHROUGH_VERTICAL_OFFSET_METERS
import app.linkpoint.core.scene.CameraRig.Companion.MAX_ROLL_DEGREES
import app.linkpoint.core.scene.CameraRig.Companion.MIN_DISTANCE
import app.linkpoint.core.scene.CameraRig.Companion.MIN_PASSTHROUGH_DISTANCE_METERS
import app.linkpoint.core.scene.CameraRig.Companion.MIN_ROLL_DEGREES
import app.linkpoint.core.scene.CameraRig.Companion.clampFovDegrees
import app.linkpoint.core.scene.CameraRig.Companion.wrapAngle

/** Capture an immutable [CameraRailAnchorPose] from this rig's current pose and limits. */
internal fun CameraRig.captureRailAnchorPoseImpl(): CameraRailAnchorPose = CameraRailAnchorPose(
    mode = _mode,
    yaw = yaw,
    pitch = pitch,
    distance = distance,
    fovDegrees = fovDegrees,
    rollDegrees = rollDegrees,
    focusTarget = if (_mode == CameraMode.FOCUS) focusTarget?.fallbackPosition else null,
    freeOffset = if (_mode == CameraMode.FREE_PAN) freeOffset else Vec3.ZERO,
    maxDistance = baseMaxDistance(),
)

/** Restore a previously captured [CameraRailAnchorPose] while enforcing active RLVa limits. */
internal fun CameraRig.restoreRailAnchorPoseImpl(pose: CameraRailAnchorPose) {
    applyRailPose(
        mode = pose.mode,
        yaw = pose.yaw,
        pitch = pose.pitch,
        distance = pose.distance,
        fovDegrees = pose.fovDegrees,
        rollDegrees = pose.rollDegrees,
        focusTarget = pose.focusTarget,
        freeOffset = pose.freeOffset,
    )
}

/**
 * Apply one stepped [TurnaroundAnglePose] in decoupled [CameraMode.FOCUS] mode while strictly
 * enforcing RLVa `@camunlock=n` and forced-mouselook restrictions.
 *
 * Returns `false` without mutating the camera when turnaround orbiting is blocked by RLVa.
 */
internal fun CameraRig.applyTurnaroundPoseImpl(pose: TurnaroundAnglePose): Boolean {
    if (!TurnaroundCapture.canRunTurnaround(cameraUnlockAllowed = cameraUnlockAllowed, mouselookForced = isMouselookForced())) {
        return false
    }
    cancelCameraRail()
    applyRailPose(
        mode = CameraMode.FOCUS,
        yaw = pose.yawRad,
        pitch = pose.pitchRad,
        distance = pose.distanceMeters,
        fovDegrees = pose.fovDegrees,
        rollDegrees = pose.rollDegrees,
        focusTarget = pose.focusTarget,
        freeOffset = pose.freeOffset,
    )
    return true
}

/** Restore a pre-turnaround [CameraRailAnchorPose] captured via [captureRailAnchorPose]. */
internal fun CameraRig.restoreTurnaroundAnchorPoseImpl(anchor: CameraRailAnchorPose) {
    restoreRailAnchorPose(anchor)
}

/** Start playing a multi-keyframe [CameraRail] on this rig. */
internal fun CameraRig.startCameraRailImpl(
    rail: CameraRail,
    recordingActive: Boolean = rail.recordOnPlay,
    restorePoseOnEnd: Boolean = false,
    onCompleted: ((completedNaturally: Boolean) -> Unit)? = null,
): Boolean {
    if (isMouselookForced()) return false
    return railPlayer.start(
        rail = rail,
        recordingActive = recordingActive,
        restorePoseOnEnd = restorePoseOnEnd,
        rig = this,
        onCompleted = onCompleted,
    )
}

/** Cancel any active [CameraRail] playback immediately. */
internal fun CameraRig.cancelCameraRailImpl() {
    railPlayer.cancel()
}

/**
 * Step active [CameraRail] playback for one rendered frame.
 * Called by renderers alongside [stepFollowCam] before [resolveMono].
 */
internal fun CameraRig.stepCameraRailImpl(dtSeconds: Float): Boolean = railPlayer.step(dtSeconds, this)

/**
 * Apply one interpolated [CameraRail] frame while strictly enforcing active RLVa distance,
 * camera-unlock, and mouselook limits. Does not cancel rail playback.
 */
internal fun CameraRig.applyRailPoseImpl(
    mode: CameraMode,
    yaw: Float,
    pitch: Float,
    distance: Float,
    fovDegrees: Float,
    rollDegrees: Float,
    focusTarget: Vec3?,
    freeOffset: Vec3,
) {
    suspendScriptedCamera()
    mouselookZoomOutAccum = 0f
    val effectiveMode = when {
        isMouselookForced() -> CameraMode.MOUSELOOK
        mode == CameraMode.MOUSELOOK && !isMouselookAllowed() -> CameraMode.ORBIT
        mode.isDecoupled && !cameraUnlockAllowed -> CameraMode.ORBIT
        else -> mode
    }
    _mode = effectiveMode
    _modeFlow.value = effectiveMode
    if (effectiveMode == CameraMode.MOUSELOOK || effectiveMode == CameraMode.FLYCAM) {
        resetMotionDamping()
    }
    if (effectiveMode != CameraMode.MOUSELOOK) {
        sitForcedMouselook = false
        sitPreviousMode = null
    }
    this.focusTarget = if (effectiveMode == CameraMode.FOCUS) {
        focusTarget?.let { CameraFocusTarget(fallbackPosition = it) }
    } else {
        null
    }
    this.freeOffset = if (effectiveMode == CameraMode.FREE_PAN) freeOffset else Vec3.ZERO
    clearPendingAnchors()
    lockedYawOffset = 0f
    this.yaw = wrapAngle(yaw)
    val minPitch = when (effectiveMode) {
        CameraMode.MOUSELOOK -> -1.2f
        CameraMode.FLYCAM -> FlycamState.MIN_PITCH_RAD
        else -> -0.45f
    }
    val maxPitch = when (effectiveMode) {
        CameraMode.MOUSELOOK -> 1.2f
        CameraMode.FLYCAM -> FlycamState.MAX_PITCH_RAD
        else -> 1.42f
    }
    this.pitch = if (pitch.isFinite()) pitch.coerceIn(minPitch, maxPitch) else DEFAULT_PITCH
    reconcileSeatedMouselookAfterDirectModeSet(effectiveMode)
    this.distance = if (distance.isFinite()) distance.coerceIn(MIN_DISTANCE, baseMaxDistance()) else DEFAULT_DISTANCE
    clampDistance()
    this.fovDegrees = clampFovDegrees(fovDegrees)
    this.rollDegrees = rollDegrees
}

/**
 * Begin handheld gyro viewfinder steering, anchoring the current `(yaw, pitch, rollDegrees)`
 * as the zero-delta reference pose.
 */
internal fun CameraRig.beginGyroViewfinderImpl() {
    cancelCameraRail()
    gyroAnchorYaw = if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) seatedMouselook.localYaw else yaw
    gyroAnchorPitch = if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) seatedMouselook.localPitch else pitch
    gyroAnchorRollDeg = rollDegrees
    gyroViewfinderActive = true
}

/**
 * Re-anchor the gyro viewfinder onto the current `(yaw, pitch, rollDegrees)` without
 * altering the camera pose.
 */
internal fun CameraRig.recenterGyroViewfinderAnchorImpl() {
    gyroAnchorYaw = if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) seatedMouselook.localYaw else yaw
    gyroAnchorPitch = if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) seatedMouselook.localPitch else pitch
    gyroAnchorRollDeg = rollDegrees
}

/**
 * Apply smoothed handheld gyro deltas relative to the viewfinder anchor.
 * No-op when [gyroViewfinderActive] is false so standard touch orbit gestures remain unaffected.
 *
 * @param deltaYawRad Horizontal pan delta in radians (positive turns left / CCW around +Z).
 * @param deltaPitchRad Vertical tilt delta in radians (positive tilts camera upward).
 * @param deltaRollDeg Optional Dutch-angle roll delta in degrees (positive tilts clockwise).
 * @param applyRoll Whether to map [deltaRollDeg] onto [rollDegrees].
 */
internal fun CameraRig.applyGyroViewfinderDeltaImpl(
    deltaYawRad: Float,
    deltaPitchRad: Float,
    deltaRollDeg: Float = 0f,
    applyRoll: Boolean = false,
) {
    if (!gyroViewfinderActive) return
    if (!deltaYawRad.isFinite() || !deltaPitchRad.isFinite() || !deltaRollDeg.isFinite()) return
    if (deltaYawRad != 0f || deltaPitchRad != 0f || (applyRoll && deltaRollDeg != 0f)) {
        cancelCameraRail()
        suspendScriptedCamera()
    }
    val isLookUpPitchMode = mode == CameraMode.MOUSELOOK || mode == CameraMode.FLYCAM
    val signedPitchDelta = if (isLookUpPitchMode) deltaPitchRad else -deltaPitchRad
    val minPitch = when (mode) {
        CameraMode.FLYCAM -> FlycamState.MIN_PITCH_RAD
        CameraMode.MOUSELOOK -> -1.42f
        else -> -0.45f
    }
    val maxPitch = if (mode == CameraMode.FLYCAM) FlycamState.MAX_PITCH_RAD else 1.42f
    if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) {
        seatedMouselook.localYaw = wrapAngle(gyroAnchorYaw + deltaYawRad)
        seatedMouselook.localPitch = (gyroAnchorPitch + signedPitchDelta).coerceIn(minPitch, maxPitch)
        seatedMouselook.syncWorldFromLocal(yaw, activeSeatedRotation(), { wYaw, wPitch -> writeWorldAnglesSilently(wYaw, wPitch) })
    } else {
        yaw = wrapAngle(gyroAnchorYaw + deltaYawRad)
        pitch = (gyroAnchorPitch + signedPitchDelta).coerceIn(minPitch, maxPitch)
    }
    if (applyRoll) {
        rollDegrees = (gyroAnchorRollDeg + deltaRollDeg).coerceIn(MIN_ROLL_DEGREES, MAX_ROLL_DEGREES)
    }
}

/**
 * Stop handheld gyro viewfinder steering while preserving the current framed
 * `(yaw, pitch, rollDegrees)` pose.
 */
internal fun CameraRig.endGyroViewfinderImpl() {
    gyroViewfinderActive = false
}

/**
 * Adjust Camera Passthrough tabletop framing from a single-finger drag gesture without
 * fighting [applyGyroViewfinderDelta]: horizontal drag rotates both [gyroAnchorYaw] and [yaw]
 * around +Z, and vertical drag shifts [passthroughVerticalOffset] within safe tabletop bounds.
 */
internal fun CameraRig.adjustPassthroughFramingImpl(
    deltaYawRad: Float,
    deltaVerticalMeters: Float,
) {
    if (!deltaYawRad.isFinite() || !deltaVerticalMeters.isFinite()) return
    if (deltaYawRad == 0f && deltaVerticalMeters == 0f) return
    cancelCameraRail()
    suspendScriptedCamera()
    if (mode == CameraMode.ORBIT || mode == CameraMode.MOUSELOOK) {
        mode = CameraMode.FOCUS
    }
    if (deltaYawRad != 0f) {
        gyroAnchorYaw = wrapAngle(gyroAnchorYaw + deltaYawRad)
        yaw = wrapAngle(yaw + deltaYawRad)
    }
    if (deltaVerticalMeters != 0f) {
        passthroughVerticalOffset = (passthroughVerticalOffset + deltaVerticalMeters)
            .coerceIn(-MAX_PASSTHROUGH_VERTICAL_OFFSET_METERS, MAX_PASSTHROUGH_VERTICAL_OFFSET_METERS)
    }
}

/**
 * Scale the 3D subject in Camera Passthrough mode via a two-finger pinch ratio
 * (`> 1f` enlarges the subject by moving closer; `< 1f` shrinks it by moving farther)
 * while staying within safe tabletop distance bounds and never entering [CameraMode.MOUSELOOK].
 */
internal fun CameraRig.scalePassthroughSubjectImpl(pinchRatio: Float) {
    if (!pinchRatio.isFinite() || pinchRatio <= 0f) return
    cancelCameraRail()
    suspendScriptedCamera()
    if (mode == CameraMode.MOUSELOOK) {
        mode = CameraMode.FOCUS
    }
    val clampedRatio = pinchRatio.coerceIn(0.5f, 2.0f)
    val lo = maxOf(effectiveMinDistance(), MIN_PASSTHROUGH_DISTANCE_METERS)
    val hi = minOf(effectiveMaxDistance(), MAX_PASSTHROUGH_DISTANCE_METERS).coerceAtLeast(lo)
    distance = (distance / clampedRatio).coerceIn(lo, hi)
}

/**
 * Recenter Camera Passthrough framing: clears [passthroughVerticalOffset], resets pitch and
 * roll to level tabletop defaults, and re-anchors the gyro viewfinder.
 */
internal fun CameraRig.recenterPassthroughFramingImpl() {
    passthroughVerticalOffset = 0f
    pitch = DEFAULT_PITCH
    rollDegrees = 0f
    recenterGyroViewfinderAnchor()
}

/** Clear transient Camera Passthrough framing offsets when exiting passthrough mode. */
internal fun CameraRig.resetPassthroughFramingImpl() {
    passthroughVerticalOffset = 0f
}
