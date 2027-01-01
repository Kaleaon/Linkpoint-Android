package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Resolve the primary mono camera pose in region space given the resident's avatar anchor. */
internal fun CameraRig.resolveMonoImpl(
    avatarPos: Vec3,
    avatarEyeHeight: Float = 1.62f,
    dtSeconds: Float = Float.NaN,
    terrainHeightAt: ((Float, Float) -> Float?)? = null,
): CameraPose {
    clampDistance()
    val seatedRot = activeSeatedRotation()
    val head = SeatedMouselookBasis.resolveHeadAnchor(avatarPos, avatarEyeHeight, seatedRot)
    lastResolvedHead = head
    if (mode == CameraMode.FREE_PAN && pendingFreePanAnchor != null) {
        val pendingAnchor = pendingFreePanAnchor!!
        pendingFreePanAnchor = null
        freeOffset = clampFreeOffsetToDistanceLimit((pendingAnchor - head) + freeOffset)
    } else if (mode == CameraMode.FOCUS && pendingFocusOffset != null) {
        val deferredOffset = pendingFocusOffset!!
        pendingFocusOffset = null
        focusTarget = CameraFocusTarget(fallbackPosition = head + deferredOffset)
    }
    val pose = when (mode) {
        CameraMode.MOUSELOOK -> {
            val eye = head + stereo.headOffset
            if (seatedRot != null) {
                if (!seatedMouselook.active) {
                    seatedMouselook.syncLocalFromWorld(yaw, pitch, seatedRot)
                    seatedMouselook.active = true
                }
                SeatedMouselookBasis.resolveMouselookPose(eye, seatedMouselook.localYaw, seatedMouselook.localPitch, seatedRot, fovDegrees)
            } else {
                val cp = cos(pitch)
                val lookDir = Vec3(cos(yaw) * cp, sin(yaw) * cp, sin(pitch))
                CameraPose(eye = eye, center = eye + lookDir, fovYDegrees = fovDegrees)
            }
        }

        CameraMode.FOCUS -> {
            val baseAnchor = _focusTarget?.fallbackPosition ?: head
            val anchor = if (passthroughVerticalOffset != 0f) {
                Vec3(baseAnchor.x, baseAnchor.y, baseAnchor.z + passthroughVerticalOffset)
            } else {
                baseAnchor
            }
            orbitPoseAround(anchor)
        }

        CameraMode.FREE_PAN -> {
            val anchor = if (passthroughVerticalOffset != 0f) {
                Vec3(
                    head.x + freeOffset.x,
                    head.y + freeOffset.y,
                    head.z + freeOffset.z + passthroughVerticalOffset,
                )
            } else {
                head + freeOffset
            }
            orbitPoseAround(anchor)
        }

        CameraMode.FLYCAM -> {
            if (!flycam.seeded) {
                val seedFrom = pendingFlycamSeedMode
                pendingFlycamSeedMode = null
                val seedPose = when (seedFrom) {
                    CameraMode.MOUSELOOK -> {
                        val eye = head + stereo.headOffset
                        val cp = cos(pitch)
                        val lookDir = Vec3(cos(yaw) * cp, sin(yaw) * cp, sin(pitch))
                        CameraPose(eye = eye, center = eye + lookDir, fovYDegrees = fovDegrees)
                    }

                    else -> {
                        val orbitPitch = (-pitch).coerceIn(-0.45f, 1.42f)
                        val horiz = distance * cos(orbitPitch)
                        val eye = Vec3(
                            head.x - cos(yaw) * horiz,
                            head.y - sin(yaw) * horiz,
                            head.z + distance * sin(orbitPitch),
                        )
                        CameraPose(eye = eye, center = head, fovYDegrees = fovDegrees)
                    }
                }
                val (seededYaw, seededPitch) = flycam.seedFromPose(seedPose, fallbackYaw = yaw)
                yaw = seededYaw
                pitch = seededPitch
            }
            val cp = cos(pitch)
            val lookDir = Vec3(cos(yaw) * cp, sin(yaw) * cp, sin(pitch))
            CameraPose(
                eye = flycam.eyePosition,
                center = flycam.eyePosition + lookDir,
                fovYDegrees = fovDegrees,
            )
        }

        CameraMode.ORBIT -> {
            if (!scriptedCameraSuspended) {
                val followPose = followCam.resolvePose(
                    avatarPos = avatarPos,
                    avatarEyeHeight = avatarEyeHeight,
                    fallbackHeadingRad = yaw,
                    fovDegrees = fovDegrees,
                    minDistanceLimit = minDistanceLimit,
                    maxDistanceLimit = maxDistanceLimit,
                )
                if (followPose != null) {
                    followPose
                } else {
                    val eyeOff = sitEyeOffset
                    val atOff = sitAtOffset
                    if (eyeOff != null && atOff != null && (eyeOff != Vec3.ZERO || atOff != Vec3.ZERO)) {
                        val frameOrigin = sitFrameOrigin ?: avatarPos
                        val frameRot = sitFrameRotation
                        val eye = frameOrigin + (frameRot?.rotate(eyeOff) ?: eyeOff)
                        val center = if (atOff != Vec3.ZERO) {
                            frameOrigin + (frameRot?.rotate(atOff) ?: atOff)
                        } else {
                            head
                        }
                        CameraPose(eye = eye, center = center, fovYDegrees = fovDegrees)
                    } else {
                        orbitPoseAround(head)
                    }
                }
            } else {
                orbitPoseAround(head)
            }
        }
    }
    val damped = dampThirdPersonPose(pose, dtSeconds)
    val distanceClamped = if (mode == CameraMode.MOUSELOOK) {
        damped
    } else {
        clampPoseToHeadDistanceLimits(damped, head)
    }
    val terrainClamped = if (
        disableCameraConstraints ||
        mode == CameraMode.MOUSELOOK ||
        mode == CameraMode.FLYCAM
    ) {
        distanceClamped
    } else {
        clampPoseToTerrain(distanceClamped, terrainHeightAt)
    }
    val postTerrainDistanceClamped = if (terrainClamped !== distanceClamped && mode != CameraMode.MOUSELOOK) {
        clampPoseToHeadDistanceLimits(terrainClamped, head)
    } else {
        terrainClamped
    }
    val constrained = if (disableCameraConstraints) {
        postTerrainDistanceClamped
    } else {
        clampPoseToConstraint(postTerrainDistanceClamped)
    }
    val resolvedDistance = (constrained.eye - head).length()
    _resolvedEyeDistanceFlow.value = if (resolvedDistance.isFinite()) resolvedDistance else 0f
    val rolled = constrained.withRoll(rollDegrees)
    lastResolvedPose = rolled
    return rolled
}

/**
 * Apply frame-rate independent exponential smoothing (`1 - exp(-dt / tau)`) to third-person
 * camera eye and center positions across [CameraMode.ORBIT], [CameraMode.FOCUS], and
 * [CameraMode.FREE_PAN]. Resets immediately on [CameraMode.MOUSELOOK]/[CameraMode.FLYCAM] or
 * discontinuities exceeding [CameraRig.DAMPING_DISCONTINUITY_METERS].
 */
internal fun CameraRig.dampThirdPersonPose(target: CameraPose, dtSeconds: Float): CameraPose {
    if (mode == CameraMode.MOUSELOOK || mode == CameraMode.FLYCAM) {
        resetMotionDamping()
        return target
    }
    if (dtSeconds.isNaN()) return target
    if (!isFiniteVec3(target.eye) || !isFiniteVec3(target.center)) {
        resetMotionDamping()
        return target
    }
    val dt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0f, CameraRig.MAX_DAMPING_DT_SECONDS) else 0f
    val eyeJump = (target.eye - dampedEye).length()
    val centerJump = (target.center - dampedCenter).length()
    val hasDiscontinuity = !dampingInitialized ||
        !isFiniteVec3(dampedEye) ||
        !isFiniteVec3(dampedCenter) ||
        !eyeJump.isFinite() ||
        !centerJump.isFinite() ||
        eyeJump > CameraRig.DAMPING_DISCONTINUITY_METERS ||
        centerJump > CameraRig.DAMPING_DISCONTINUITY_METERS
    if (hasDiscontinuity) {
        dampedEye = target.eye
        dampedCenter = target.center
        dampingInitialized = true
        return target
    }
    val alpha = if (dt <= 0f) {
        0f
    } else {
        (1.0 - exp((-dt / CameraRig.DEFAULT_DAMPING_TAU_SECONDS).toDouble())).toFloat().coerceIn(0f, 1f)
    }
    val nextEye = dampedEye + (target.eye - dampedEye) * alpha
    val nextCenter = dampedCenter + (target.center - dampedCenter) * alpha
    dampedEye = nextEye
    dampedCenter = nextCenter
    val safeCenter = if ((nextCenter - nextEye).length() < 1e-4f) {
        val targetFwd = (target.center - target.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        nextEye + targetFwd
    } else {
        nextCenter
    }
    return if (nextEye == target.eye && safeCenter == target.center) {
        target
    } else {
        target.copy(eye = nextEye, center = safeCenter)
    }
}

/**
 * Lift [pose.eye.z] to at least `terrainHeight + CameraRig.TERRAIN_MIN_CLEARANCE_METERS`
 * (`0.5m`) when [terrainHeightAt] returns a loaded finite elevation, preserving a valid forward
 * look vector if lifting moves `eye` onto `center`.
 */
internal fun CameraRig.clampPoseToTerrain(
    pose: CameraPose,
    terrainHeightAt: ((Float, Float) -> Float?)?,
): CameraPose {
    if (terrainHeightAt == null) return pose
    val terrainZ = terrainHeightAt(pose.eye.x, pose.eye.y) ?: return pose
    if (!terrainZ.isFinite()) return pose
    val minEyeZ = terrainZ + CameraRig.TERRAIN_MIN_CLEARANCE_METERS
    if (!minEyeZ.isFinite() || pose.eye.z >= minEyeZ) return pose
    val origFwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
    val clampedEye = Vec3(pose.eye.x, pose.eye.y, minEyeZ)
    val newCenter = if ((pose.center - clampedEye).length() < 1e-4f) {
        clampedEye + origFwd
    } else {
        pose.center
    }
    return pose.copy(eye = clampedEye, center = newCenter)
}

private fun isFiniteVec3(v: Vec3): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()

/**
 * Enforce active RLVa `@camdistmin` / `@camdistmax` bounds on the resolved world-space
 * distance between camera [CameraPose.eye] and avatar [head] for all non-mouselook modes,
 * repairing degenerate view vectors if clamping places `eye` onto `center`.
 */
internal fun CameraRig.clampPoseToHeadDistanceLimits(pose: CameraPose, head: Vec3): CameraPose {
    if (minDistanceLimit == null && maxDistanceLimit == null) return pose
    val maxBound = baseMaxDistance()
    val hi = maxDistanceLimit?.takeUnless { it.isNaN() }?.coerceIn(0f, maxBound) ?: maxBound
    val lo = minOf(minDistanceLimit?.takeUnless { it.isNaN() }?.coerceIn(0f, maxBound) ?: 0f, hi)
    val safeYaw = if (yaw.isFinite()) yaw else 0f
    val offset = pose.eye - head
    val dist = offset.length()
    val clampedDist = dist.coerceIn(lo, hi)
    val clampedEye = if (abs(clampedDist - dist) > 1e-4f || !dist.isFinite()) {
        val dir = offset.normalized(1e-6f, Vec3(-cos(safeYaw), -sin(safeYaw), 0f))
        head + dir * clampedDist
    } else {
        pose.eye
    }
    val center = if ((pose.center - clampedEye).length() < 1e-4f) {
        clampedEye + (head - clampedEye).normalized(1e-6f, Vec3(cos(safeYaw), sin(safeYaw), 0f))
    } else {
        pose.center
    }
    return if (clampedEye == pose.eye && center == pose.center) {
        pose
    } else {
        pose.copy(eye = clampedEye, center = center)
    }
}

/**
 * Project [pose.eye] onto the permitted half-space `n · p + d >= 0` of [cameraConstraintPlane].
 * Preserves the original unit forward look vector when clamping moves the eye within `1e-4f` meters
 * of [pose.center] so renderer `lookAt` matrices never become degenerate.
 */
internal fun CameraRig.clampPoseToConstraint(pose: CameraPose): CameraPose {
    val plane = cameraConstraintPlane ?: return pose
    val dist = plane.x * pose.eye.x + plane.y * pose.eye.y + plane.z * pose.eye.z + plane.w
    if (!dist.isFinite() || dist >= 0f) return pose
    val origFwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
    val clampedEye = Vec3(
        pose.eye.x - dist * plane.x,
        pose.eye.y - dist * plane.y,
        pose.eye.z - dist * plane.z,
    )
    val newCenter = if ((pose.center - clampedEye).length() < 1e-4f) {
        clampedEye + origFwd
    } else {
        pose.center
    }
    return pose.copy(eye = clampedEye, center = newCenter)
}

/** Rotate the pose up vector around its forward axis by [roll] degrees. */
internal fun CameraPose.withRoll(roll: Float): CameraPose = SeatedMouselookBasis.applyRollRelativeToUp(this, roll)

internal fun CameraRig.orbitPoseAround(anchor: Vec3): CameraPose {
    val horiz = distance * cos(pitch)
    val eye = Vec3(
        anchor.x - cos(yaw) * horiz,
        anchor.y - sin(yaw) * horiz,
        anchor.z + distance * sin(pitch),
    )
    return CameraPose(eye = eye, center = anchor, fovYDegrees = fovDegrees)
}

/**
 * Resolve stereo Left & Right eye poses for OpenXR / side-by-side stereo rendering,
 * applying [StereoConfig.headRotation] in the camera's local orthonormal basis
 * (`+X` forward, `+Y` left, `+Z` up), offsetting each eye by `±ipd/2` along the rotated
 * right vector, and preserving head roll via the rotated up vector.
 */
internal fun CameraRig.resolveStereoEyesImpl(
    avatarPos: Vec3,
    avatarEyeHeight: Float = 1.62f,
    headTrackingPaused: Boolean = false,
): Pair<CameraPose, CameraPose> {
    val mono = resolveMono(avatarPos, avatarEyeHeight)
    val baseFwd = (mono.center - mono.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
    val rawRight = baseFwd.cross(mono.up)
    val baseRight = if (rawRight.length() > 1e-6f) {
        rawRight.normalized(1e-6f, Vec3(0f, -1f, 0f))
    } else {
        val altUp = if (abs(baseFwd.z) < 0.9f) Vec3(0f, 0f, 1f) else Vec3(1f, 0f, 0f)
        baseFwd.cross(altUp).normalized(1e-6f, Vec3(0f, -1f, 0f))
    }
    val baseUp = baseRight.cross(baseFwd).normalized(1e-6f, Vec3(0f, 0f, 1f))

    val rotatedFwd: Vec3
    val rotatedRight: Vec3
    val rotatedUp: Vec3
    if (!headTrackingPaused && stereo.headRotation != Quat.IDENTITY) {
        val q = stereo.headRotation.normalized()
        val localFwd = q.rotate(Vec3(1f, 0f, 0f))
        val localRight = q.rotate(Vec3(0f, -1f, 0f))
        val localUp = q.rotate(Vec3(0f, 0f, 1f))
        rotatedFwd = (baseFwd * localFwd.x - baseRight * localFwd.y + baseUp * localFwd.z)
            .normalized(1e-6f, baseFwd)
        rotatedRight = (baseFwd * localRight.x - baseRight * localRight.y + baseUp * localRight.z)
            .normalized(1e-6f, baseRight)
        rotatedUp = (baseFwd * localUp.x - baseRight * localUp.y + baseUp * localUp.z)
            .normalized(1e-6f, baseUp)
    } else {
        rotatedFwd = baseFwd
        rotatedRight = baseRight
        rotatedUp = baseUp
    }

    val halfIpd = stereo.ipdMeters * 0.5f
    val leftEye = Vec3(
        mono.eye.x - rotatedRight.x * halfIpd,
        mono.eye.y - rotatedRight.y * halfIpd,
        mono.eye.z - rotatedRight.z * halfIpd,
    )
    val rightEye = Vec3(
        mono.eye.x + rotatedRight.x * halfIpd,
        mono.eye.y + rotatedRight.y * halfIpd,
        mono.eye.z + rotatedRight.z * halfIpd,
    )
    val convergence = if (mode == CameraMode.MOUSELOOK) 10f else distance.coerceAtLeast(2f)
    val leftCenter = leftEye + rotatedFwd * convergence
    val rightCenter = rightEye + rotatedFwd * convergence
    val leftPose = CameraPose(leftEye, leftCenter, rotatedUp, mono.fovYDegrees)
    val rightPose = CameraPose(rightEye, rightCenter, rotatedUp, mono.fovYDegrees)
    return if (disableCameraConstraints) {
        leftPose to rightPose
    } else {
        clampPoseToConstraint(leftPose) to clampPoseToConstraint(rightPose)
    }
}

/**
 * Map a screen-space tap `(xPx, yPx)` onto either the mono viewport or the active left/right
 * stereo eye viewport when side-by-side stereo preview is active.
 */
internal fun CameraRig.resolveEyeViewportImpl(
    xPx: Float,
    yPx: Float,
    viewWidth: Int,
    viewHeight: Int,
    stereoEnabled: Boolean,
    monoPose: CameraPose,
    stereoEyes: Pair<CameraPose, CameraPose>?,
): EyeViewportMapping {
    val safeW = viewWidth.coerceAtLeast(1)
    val safeH = viewHeight.coerceAtLeast(1)
    val normY = (yPx / safeH.toFloat()).coerceIn(0f, 1f)
    if (!stereoEnabled || stereoEyes == null || viewWidth < 2) {
        return EyeViewportMapping(
            pose = monoPose,
            normX = (xPx / safeW.toFloat()).coerceIn(0f, 1f),
            normY = normY,
            aspect = safeW.toFloat() / safeH.toFloat(),
            viewportOffsetX = 0,
            viewportWidth = safeW,
            isRightEye = false,
        )
    }
    val halfW = viewWidth / 2
    val isRight = xPx >= halfW.toFloat()
    return if (isRight) {
        val rightW = (viewWidth - halfW).coerceAtLeast(1)
        EyeViewportMapping(
            pose = stereoEyes.second,
            normX = ((xPx - halfW.toFloat()) / rightW.toFloat()).coerceIn(0f, 1f),
            normY = normY,
            aspect = rightW.toFloat() / safeH.toFloat(),
            viewportOffsetX = halfW,
            viewportWidth = rightW,
            isRightEye = true,
        )
    } else {
        val leftW = halfW.coerceAtLeast(1)
        EyeViewportMapping(
            pose = stereoEyes.first,
            normX = (xPx / leftW.toFloat()).coerceIn(0f, 1f),
            normY = normY,
            aspect = leftW.toFloat() / safeH.toFloat(),
            viewportOffsetX = 0,
            viewportWidth = leftW,
            isRightEye = false,
        )
    }
}

/**
 * Return the 6 aligned 90° FOV camera poses (+X, -X, +Y, -Y, +Z, -Z) around [origin]
 * used to capture a seamless 360° cubemap for equirectangular panorama stitching.
 */
internal fun CameraRig.cubemapPosesImpl(origin: Vec3): List<CameraPose> = buildCubemapPoses(origin)
