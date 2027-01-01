package app.linkpoint.core.scene

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Unified multi-mode, stereo-ready, and 360°-cubemap-ready camera rig.
 *
 * Keeps all camera math pure Kotlin and unit-testable, powering:
 * - Follow (locked behind avatar head, coupled turning), Mouselook, Free Orbit, and Camera Pan
 * - Deterministic relative snap-angle presets + user-saved custom angle + reset to default
 * - 6-face cubemap poses for 360° equirectangular snapshots
 * - Dual-eye stereo left/right poses for OpenXR preparation
 */
class CameraRig {
    internal val _yawFlow = MutableStateFlow(0f)

    /** Reactive stream of the current camera [yaw] in radians for HUD overlays. */
    val yawFlow: StateFlow<Float> = _yawFlow.asStateFlow()

    internal val _modeFlow = MutableStateFlow(CameraMode.ORBIT)

    /** Reactive stream of the active [CameraMode] for HUD overlays and back-gesture handling. */
    val modeFlow: StateFlow<CameraMode> = _modeFlow.asStateFlow()

    internal val _focusTargetFlow = MutableStateFlow<CameraFocusTarget?>(null)

    /** Reactive stream of the active [CameraFocusTarget] when focused on a point or entity. */
    val focusTargetFlow: StateFlow<CameraFocusTarget?> = _focusTargetFlow.asStateFlow()

    internal val _distanceFlow = MutableStateFlow(DEFAULT_DISTANCE)

    /** Reactive stream of the current camera orbit [distance] in meters for HUD overlays. */
    val distanceFlow: StateFlow<Float> = _distanceFlow.asStateFlow()

    internal val _resolvedEyeDistanceFlow = MutableStateFlow(DEFAULT_DISTANCE)

    /** Reactive stream of the resolved eye-to-avatar-head distance in meters across all camera modes. */
    val resolvedEyeDistanceFlow: StateFlow<Float> = _resolvedEyeDistanceFlow.asStateFlow()

    internal var _mode: CameraMode = CameraMode.ORBIT
    var mode: CameraMode
        get() = _mode
        internal set(value) {
            val target = when {
                isMouselookForced() -> CameraMode.MOUSELOOK

                value == CameraMode.MOUSELOOK && !isMouselookAllowed() ->
                    if (_mode == CameraMode.MOUSELOOK || (!cameraUnlockAllowed && _mode.isDecoupled)) CameraMode.ORBIT else _mode

                value.isDecoupled && !cameraUnlockAllowed ->
                    if (_mode.isDecoupled) CameraMode.ORBIT else _mode

                else -> value
            }
            val prev = _mode
            if (prev != target) {
                mouselookZoomOutAccum = 0f
                if (prev == CameraMode.MOUSELOOK) {
                    sitForcedMouselook = false
                    sitPreviousMode = null
                }
                _mode = target
                _modeFlow.value = target
                if (target != CameraMode.FOCUS) {
                    focusTarget = null
                    pendingFocusOffset = null
                }
                if (target != CameraMode.FREE_PAN) {
                    pendingFreePanAnchor = null
                }
                if (!cameraUnlockAllowed && prev.isDecoupled) {
                    freeOffset = Vec3.ZERO
                    clearPendingAnchors()
                    lockedYawOffset = 0f
                }
                if (prev == CameraMode.MOUSELOOK) {
                    if (target == CameraMode.FLYCAM) {
                        seatedMouselook.active = false
                    } else {
                        seatedMouselook.exitToOrbitPitch(yaw, pitch, activeSeatedRotation(), ::writeWorldAnglesSilently) { pitch = it }
                        if (target == CameraMode.ORBIT && !scriptedCameraSuspended) {
                            followCam.resetIntegrator()
                        }
                    }
                } else if (target == CameraMode.MOUSELOOK) {
                    resetMotionDamping()
                    val orbitEquivalentPitch = if (prev == CameraMode.FLYCAM) -pitch else pitch
                    seatedMouselook.enterFromOrbitPitch(yaw, orbitEquivalentPitch, activeSeatedRotation(), ::writeWorldAnglesSilently) { pitch = it }
                    _resolvedEyeDistanceFlow.value = stereo.headOffset.length()
                }
                if (target == CameraMode.FLYCAM) {
                    resetMotionDamping()
                    val seedPose = lastResolvedPose
                    if (seedPose != null) {
                        val (seededYaw, seededPitch) = flycam.seedFromPose(seedPose, fallbackYaw = yaw)
                        yaw = seededYaw
                        pitch = seededPitch
                        pendingFlycamSeedMode = null
                    } else {
                        flycam.seeded = false
                        flycam.resetVelocities()
                        pendingFlycamSeedMode = prev
                        if (prev != CameraMode.MOUSELOOK) {
                            pitch = (-pitch).coerceIn(FlycamState.MIN_PITCH_RAD, FlycamState.MAX_PITCH_RAD)
                        }
                    }
                } else if (prev == CameraMode.FLYCAM) {
                    flycam.resetVelocities()
                    pendingFlycamSeedMode = null
                    if (target != CameraMode.MOUSELOOK) {
                        pitch = (-pitch).coerceIn(-0.45f, 1.42f)
                        if (target == CameraMode.ORBIT && !scriptedCameraSuspended) {
                            followCam.resetIntegrator()
                        }
                    }
                }
                if (gyroViewfinderActive) {
                    gyroAnchorYaw = if (target == CameraMode.MOUSELOOK && seatedMouselook.active) seatedMouselook.localYaw else yaw
                    gyroAnchorPitch = if (target == CameraMode.MOUSELOOK && seatedMouselook.active) seatedMouselook.localPitch else pitch
                    gyroAnchorRollDeg = rollDegrees
                }
            }
        }
    var yaw: Float = 0f
        set(value) {
            field = value
            _yawFlow.value = value
            if (!syncingWorldAnglesFromSeatedLocal && seatedMouselook.active) {
                seatedMouselook.syncLocalFromWorld(yaw, pitch, activeSeatedRotation())
            }
        }
    var pitch: Float = DEFAULT_PITCH
        set(value) {
            field = value
            if (!syncingWorldAnglesFromSeatedLocal && seatedMouselook.active) {
                seatedMouselook.syncLocalFromWorld(yaw, pitch, activeSeatedRotation())
            }
        }
    var distance: Float = DEFAULT_DISTANCE
        set(value) {
            field = value
            _distanceFlow.value = value
        }
    internal var rlvaFovBounds: CameraRlvaFovBounds = CameraRlvaFovBounds()
    var minZoomFactorLimit: Float? = null
        internal set
    var maxZoomFactorLimit: Float? = null
        internal set
    var minFovRadiansLimit: Float? = null
        internal set
    var maxFovRadiansLimit: Float? = null
        internal set
    var fovDegrees: Float = 60f
        set(value) {
            field = rlvaFovBounds.clamp(value)
        }

    /** Camera roll in degrees around the forward axis (0 = Z-up); ignored by cubemap poses. */
    var rollDegrees: Float = 0f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(MIN_ROLL_DEGREES, MAX_ROLL_DEGREES) else 0f
        }

    @Volatile
    internal var _focusTarget: CameraFocusTarget? = null
    var focusTarget: CameraFocusTarget?
        get() = _focusTarget
        set(value) {
            _focusTarget = value
            _focusTargetFlow.value = value
        }
    var freeOffset: Vec3 = Vec3.ZERO
    internal var lastResolvedHead: Vec3? = null
    internal var lastResolvedPose: CameraPose? = null
    internal var dampingInitialized: Boolean = false
    internal var dampedEye: Vec3 = Vec3.ZERO
    internal var dampedCenter: Vec3 = Vec3.ZERO
    internal var pendingFreePanAnchor: Vec3? = null
    internal var pendingFocusOffset: Vec3? = null
    internal var pendingFlycamSeedMode: CameraMode? = null

    /** Stateful pure-Kotlin 6DoF Flycam kinematics integrator. */
    internal val flycam = FlycamState()

    /** Flycam linear flight speed in meters per second (`0.5..50.0`). */
    var flycamSpeedMetersPerSec: Float
        get() = flycam.speedMetersPerSec
        set(value) {
            flycam.speedMetersPerSec = value
        }

    /** Flycam velocity damping / feathering in `[0.0, 1.0]`. */
    var flycamFeathering: Float
        get() = flycam.feathering
        set(value) {
            flycam.feathering = value
        }

    /** When true, Flycam smoothly returns [rollDegrees] toward `0°` when no roll input is active. */
    var flycamAutoLeveling: Boolean
        get() = flycam.autoLeveling
        set(value) {
            flycam.autoLeveling = value
        }

    /** Current world-space Flycam eye position. */
    val flycamEyePosition: Vec3
        get() = flycam.eyePosition

    internal fun clearPendingAnchors() {
        pendingFreePanAnchor = null
        pendingFocusOffset = null
    }

    internal fun clampFreeOffsetToDistanceLimit(offset: Vec3): Vec3 {
        if (maxDistanceLimit == null) return offset
        val maxFreeOffset = (effectiveMaxDistance() + distance).coerceAtLeast(0f)
        val len = offset.length()
        return if (len > maxFreeOffset && len > 1e-6f) {
            offset * (maxFreeOffset / len)
        } else {
            offset
        }
    }

    internal fun enterFreePanPreservingFocusAnchor() {
        val focusPos = if (mode == CameraMode.FOCUS) _focusTarget?.fallbackPosition else null
        val deferredFocusOffset = if (mode == CameraMode.FOCUS) pendingFocusOffset else null
        clearPendingAnchors()
        mode = CameraMode.FREE_PAN
        focusTarget = null
        freeOffset = when {
            focusPos != null -> {
                val head = lastResolvedHead
                if (head != null) {
                    clampFreeOffsetToDistanceLimit(focusPos - head)
                } else {
                    pendingFreePanAnchor = focusPos
                    Vec3.ZERO
                }
            }

            deferredFocusOffset != null -> clampFreeOffsetToDistanceLimit(deferredFocusOffset)

            else -> Vec3.ZERO
        }
    }

    /** Relative yaw offset maintained while in coupled follow mode (0f = directly behind avatar head). */
    var lockedYawOffset: Float = 0f
    var stereo: StereoConfig = StereoConfig()

    /** Look sensitivity and axis inversion preferences applied to drag-based camera orbits. */
    @Volatile
    var lookPreferences: CameraLookPreferences = CameraLookPreferences()

    /** Optional RLVa `@camdistmin` lower orbit-distance limit in meters, or null when unrestricted. */
    var minDistanceLimit: Float? = null

    /** Optional RLVa `@camdistmax` upper orbit-distance limit in meters, or null when unrestricted. */
    var maxDistanceLimit: Float? = null

    /** Whether RLVa `@camunlock` permits decoupled camera modes ([CameraMode.FOCUS], [CameraMode.FREE_PAN]). */
    var cameraUnlockAllowed: Boolean = true
        set(value) {
            field = value
            if (!value && mode == CameraMode.FLYCAM) {
                reconcileModeWithDistanceLimits()
            }
        }
    internal var mouselookZoomOutAccum: Float = 0f

    /** Optional simulator-supplied sit camera eye offset (from `AvatarSitResponse`). */
    var sitEyeOffset: Vec3? = null

    /** Optional simulator-supplied sit camera look-at offset (from `AvatarSitResponse`). */
    var sitAtOffset: Vec3? = null

    /** Live world-space origin of the active seat/vehicle parent prim, updated per frame by renderers. */
    var sitFrameOrigin: Vec3? = null
        internal set

    /** Live world-space rotation of the active seat/vehicle parent prim, updated per frame by renderers. */
    var sitFrameRotation: Quat? = null
        internal set

    /** Live world-space rotation of the seated avatar, updated per frame by renderers while seated. */
    @Volatile
    var seatedAvatarRotation: Quat? = null
        internal set

    internal val seatedMouselook = SeatedMouselookState()
    internal var syncingWorldAnglesFromSeatedLocal: Boolean = false

    /**
     * Live world-space horizontal heading (radians) of the seated avatar or seat prim, updated
     * per frame by renderers while seated and cleared to null when unseated.
     */
    @Volatile
    var seatedHeadingRad: Float? = null
        internal set

    /** Full UUID of the active seat target prim (from `AvatarSitResponse.targetId`), or null when unset. */
    @Volatile
    var sitTargetId: UUID? = null
        internal set

    internal var sitForcedMouselook: Boolean = false
    internal var sitPreviousMode: CameraMode? = null
    internal var appliedSitCamera: AppliedSitCamera? = null

    internal data class AppliedSitCamera(
        val eyeOffset: Vec3,
        val atOffset: Vec3,
        val forceMouselook: Boolean,
        val targetId: UUID?,
    )

    /** Stateful scripted follow-camera controller (`SetFollowCamProperties` / `ClearFollowCamProperties`). */
    internal val followCam = FollowCamController()

    /** Multi-keyframe Catmull-Rom cinematic camera rail player. */
    val railPlayer: CameraRailPlayer = CameraRailPlayer()

    /** Reactive stream of active [CameraRailPlaybackState] for Phototools UI. */
    val railPlaybackFlow: StateFlow<CameraRailPlaybackState> get() = railPlayer.stateFlow
    val currentRailDofFocusDistanceMeters: Float? get() = railPlayer.currentDofFocusDistanceMeters

    /** Active normalized simulator camera collide plane `(nx, ny, nz, d)`, or null when unconstrained. */
    @Volatile
    var cameraConstraintPlane: Vec4? = null
        internal set

    /**
     * When true, expands maximum camera distance to [UNCONSTRAINED_MAX_DISTANCE] and bypasses
     * simulator [cameraConstraintPlane] and local terrain height clamping while still enforcing
     * active RLVa distance limits.
     */
    @Volatile
    var disableCameraConstraints: Boolean = false
        internal set

    /**
     * Reset the third-person exponential camera damping integrator so the next resolved pose
     * snaps cleanly without lagging from a previous camera position (e.g. on region teleport
     * or mode transitions into first-person / Flycam).
     */
    fun resetMotionDamping() {
        dampingInitialized = false
    }

    /** True while active scripted cameras (FollowCam or sit offsets) are temporarily suspended by manual user input. */
    var scriptedCameraSuspended: Boolean = false
        internal set

    /** Temporarily suspend scripted cameras without clearing simulator-owned sit offsets or FollowCam parameters. */
    internal fun suspendScriptedCamera() {
        scriptedCameraSuspended = true
    }

    /** True while the handheld Phototools Gyro Viewfinder is actively steering this rig. */
    var gyroViewfinderActive: Boolean = false
        internal set

    internal var gyroAnchorYaw: Float = 0f
    internal var gyroAnchorPitch: Float = DEFAULT_PITCH
    internal var gyroAnchorRollDeg: Float = 0f

    /** Vertical framing offset (meters, Z-up) applied during Camera Passthrough tabletop framing. */
    @Volatile
    var passthroughVerticalOffset: Float = 0f
        internal set

    fun captureRailAnchorPose(): CameraRailAnchorPose = captureRailAnchorPoseImpl()

    internal fun restoreRailAnchorPose(pose: CameraRailAnchorPose) = restoreRailAnchorPoseImpl(pose = pose)

    fun applyTurnaroundPose(pose: TurnaroundAnglePose): Boolean = applyTurnaroundPoseImpl(pose = pose)

    fun restoreTurnaroundAnchorPose(anchor: CameraRailAnchorPose) = restoreTurnaroundAnchorPoseImpl(anchor = anchor)

    fun startCameraRail(
        rail: CameraRail,
        recordingActive: Boolean = rail.recordOnPlay,
        restorePoseOnEnd: Boolean = false,
        onCompleted: ((completedNaturally: Boolean) -> Unit)? = null,
    ): Boolean = startCameraRailImpl(rail = rail, recordingActive = recordingActive, restorePoseOnEnd = restorePoseOnEnd, onCompleted = onCompleted)

    fun cancelCameraRail() = cancelCameraRailImpl()

    fun stepCameraRail(dtSeconds: Float): Boolean = stepCameraRailImpl(dtSeconds = dtSeconds)

    internal fun applyRailPose(
        mode: CameraMode,
        yaw: Float,
        pitch: Float,
        distance: Float,
        fovDegrees: Float,
        rollDegrees: Float,
        focusTarget: Vec3?,
        freeOffset: Vec3,
    ) = applyRailPoseImpl(mode = mode, yaw = yaw, pitch = pitch, distance = distance, fovDegrees = fovDegrees, rollDegrees = rollDegrees, focusTarget = focusTarget, freeOffset = freeOffset)

    fun beginGyroViewfinder() = beginGyroViewfinderImpl()

    fun recenterGyroViewfinderAnchor() = recenterGyroViewfinderAnchorImpl()

    fun applyGyroViewfinderDelta(
        deltaYawRad: Float,
        deltaPitchRad: Float,
        deltaRollDeg: Float = 0f,
        applyRoll: Boolean = false,
    ) = applyGyroViewfinderDeltaImpl(deltaYawRad = deltaYawRad, deltaPitchRad = deltaPitchRad, deltaRollDeg = deltaRollDeg, applyRoll = applyRoll)

    fun endGyroViewfinder() = endGyroViewfinderImpl()

    fun adjustPassthroughFraming(
        deltaYawRad: Float,
        deltaVerticalMeters: Float,
    ) = adjustPassthroughFramingImpl(deltaYawRad = deltaYawRad, deltaVerticalMeters = deltaVerticalMeters)

    fun scalePassthroughSubject(pinchRatio: Float) = scalePassthroughSubjectImpl(pinchRatio = pinchRatio)

    fun recenterPassthroughFraming() = recenterPassthroughFramingImpl()

    fun resetPassthroughFraming() = resetPassthroughFramingImpl()

    fun updateSitFrame(origin: Vec3?, rotation: Quat?) = updateSitFrameImpl(origin = origin, rotation = rotation)

    fun updateSeatedAvatarRotation(rotation: Quat?) = updateSeatedAvatarRotationImpl(rotation = rotation)

    fun updateSeatedHeading(headingRad: Float?) = updateSeatedHeadingImpl(headingRad = headingRad)

    fun updateSitFrame(
        scene: SceneStore,
        fallbackParentLocalId: Long = 0L,
        nowNanos: Long = System.nanoTime(),
    ): Pair<Vec3, Quat>? = updateSitFrameImpl(scene = scene, fallbackParentLocalId = fallbackParentLocalId, nowNanos = nowNanos)

    fun applySitCamera(
        eyeOffset: Vec3,
        atOffset: Vec3,
        forceMouselook: Boolean,
        targetId: UUID? = null,
    ) = applySitCameraImpl(eyeOffset = eyeOffset, atOffset = atOffset, forceMouselook = forceMouselook, targetId = targetId)

    fun clearSitCamera() = clearSitCameraImpl()

    fun applyFollowCam(params: FollowCamParams?) = applyFollowCamImpl(params = params)

    fun clearFollowCam() = clearFollowCamImpl()

    fun applyCameraConstraint(plane: Vec4?) = applyCameraConstraintImpl(plane = plane)

    fun stepFollowCam(
        dtSeconds: Float,
        avatarPos: Vec3,
        avatarEyeHeight: Float = 1.62f,
        avatarHeadingRad: Float = yaw,
    ) = stepFollowCamImpl(dtSeconds = dtSeconds, avatarPos = avatarPos, avatarEyeHeight = avatarEyeHeight, avatarHeadingRad = avatarHeadingRad)

    fun setDisableCameraConstraints(enabled: Boolean) = setDisableCameraConstraintsImpl(enabled = enabled)

    fun effectiveMinDistance(): Float = effectiveMinDistanceImpl()

    fun effectiveMaxDistance(): Float = effectiveMaxDistanceImpl()

    fun isMouselookForced(): Boolean = isMouselookForcedImpl()

    fun isMouselookAllowed(): Boolean = isMouselookAllowedImpl()

    fun effectiveMinFovDegrees(): Float = effectiveMinFovDegreesImpl()

    fun effectiveMaxFovDegrees(): Float = effectiveMaxFovDegreesImpl()

    fun applyZoomLimits(
        minZoomFactor: Float?,
        maxZoomFactor: Float?,
        minFovRadians: Float? = minFovRadiansLimit,
        maxFovRadians: Float? = maxFovRadiansLimit,
    ) = applyZoomLimitsImpl(minZoomFactor = minZoomFactor, maxZoomFactor = maxZoomFactor, minFovRadians = minFovRadians, maxFovRadians = maxFovRadians)

    fun applyDistanceLimits(
        minMeters: Float?,
        maxMeters: Float?,
        allowCameraUnlock: Boolean = true,
        minZoomFactor: Float? = minZoomFactorLimit,
        maxZoomFactor: Float? = maxZoomFactorLimit,
        minFovRadians: Float? = minFovRadiansLimit,
        maxFovRadians: Float? = maxFovRadiansLimit,
    ) = applyDistanceLimitsImpl(minMeters = minMeters, maxMeters = maxMeters, allowCameraUnlock = allowCameraUnlock, minZoomFactor = minZoomFactor, maxZoomFactor = maxZoomFactor, minFovRadians = minFovRadians, maxFovRadians = maxFovRadians)

    fun clampDistance() = clampDistanceImpl()

    /** Copy camera pose, mode, offsets, and stereo configuration from another rig (e.g. during backend swap). */
    fun copyFrom(other: CameraRig) {
        _mode = other.mode
        _modeFlow.value = other.mode
        yaw = other.yaw
        pitch = other.pitch
        distance = other.distance
        _resolvedEyeDistanceFlow.value = other.resolvedEyeDistanceFlow.value
        fovDegrees = other.fovDegrees
        rollDegrees = other.rollDegrees
        focusTarget = other.focusTarget
        freeOffset = other.freeOffset
        lastResolvedHead = other.lastResolvedHead
        lastResolvedPose = other.lastResolvedPose
        dampingInitialized = other.dampingInitialized
        dampedEye = other.dampedEye
        dampedCenter = other.dampedCenter
        pendingFreePanAnchor = other.pendingFreePanAnchor
        pendingFocusOffset = other.pendingFocusOffset
        pendingFlycamSeedMode = other.pendingFlycamSeedMode
        flycam.copyFrom(other.flycam)
        lockedYawOffset = other.lockedYawOffset
        stereo = other.stereo
        minDistanceLimit = other.minDistanceLimit
        maxDistanceLimit = other.maxDistanceLimit
        minZoomFactorLimit = other.minZoomFactorLimit
        maxZoomFactorLimit = other.maxZoomFactorLimit
        minFovRadiansLimit = other.minFovRadiansLimit
        maxFovRadiansLimit = other.maxFovRadiansLimit
        rlvaFovBounds = other.rlvaFovBounds
        fovDegrees = other.fovDegrees
        cameraUnlockAllowed = other.cameraUnlockAllowed
        mouselookZoomOutAccum = 0f
        sitEyeOffset = other.sitEyeOffset
        sitAtOffset = other.sitAtOffset
        sitFrameOrigin = other.sitFrameOrigin
        sitFrameRotation = other.sitFrameRotation
        seatedAvatarRotation = other.seatedAvatarRotation
        seatedMouselook.copyFrom(other.seatedMouselook)
        seatedHeadingRad = other.seatedHeadingRad
        sitTargetId = other.sitTargetId
        sitForcedMouselook = other.sitForcedMouselook
        sitPreviousMode = other.sitPreviousMode
        appliedSitCamera = other.appliedSitCamera
        followCam.copyFrom(other.followCam)
        cameraConstraintPlane = other.cameraConstraintPlane
        disableCameraConstraints = other.disableCameraConstraints
        scriptedCameraSuspended = other.scriptedCameraSuspended
        gyroViewfinderActive = other.gyroViewfinderActive
        gyroAnchorYaw = other.gyroAnchorYaw
        gyroAnchorPitch = other.gyroAnchorPitch
        gyroAnchorRollDeg = other.gyroAnchorRollDeg
        cancelCameraRail()
    }

    fun orbit(deltaYaw: Float, deltaPitch: Float) {
        cancelCameraRail()
        if (mode != CameraMode.MOUSELOOK) {
            suspendScriptedCamera()
        }
        val isLookUpPitchMode = mode == CameraMode.MOUSELOOK || mode == CameraMode.FLYCAM
        val signedPitchDelta = if (isLookUpPitchMode) deltaPitch else -deltaPitch
        val minPitch = when (mode) {
            CameraMode.FLYCAM -> FlycamState.MIN_PITCH_RAD
            CameraMode.MOUSELOOK -> -1.42f
            else -> -0.45f
        }
        val maxPitch = if (mode == CameraMode.FLYCAM) FlycamState.MAX_PITCH_RAD else 1.42f
        if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) {
            seatedMouselook.localYaw = wrapAngle(seatedMouselook.localYaw + deltaYaw)
            seatedMouselook.localPitch = (seatedMouselook.localPitch + signedPitchDelta).coerceIn(minPitch, maxPitch)
            seatedMouselook.syncWorldFromLocal(yaw, activeSeatedRotation(), ::writeWorldAnglesSilently)
        } else {
            yaw = wrapAngle(yaw + deltaYaw)
            pitch = (pitch + signedPitchDelta).coerceIn(minPitch, maxPitch)
        }
        if (gyroViewfinderActive) {
            gyroAnchorYaw = wrapAngle(gyroAnchorYaw + deltaYaw)
            gyroAnchorPitch = (gyroAnchorPitch + signedPitchDelta).coerceIn(minPitch, maxPitch)
        }
    }

    /**
     * Apply an avatar locomotion yaw delta in coupled camera modes ([CameraMode.ORBIT],
     * [CameraMode.MOUSELOOK]) without suspending active scripted cameras (FollowCam or prim sit
     * offsets). Keeps [gyroAnchorYaw] synchronized when [gyroViewfinderActive] is true.
     */
    fun applyLocomotionTurn(deltaYaw: Float) {
        if (!mode.couplesAvatarHeading) return
        if (!deltaYaw.isFinite() || deltaYaw == 0f) return
        if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) {
            seatedMouselook.localYaw = wrapAngle(seatedMouselook.localYaw + deltaYaw)
            seatedMouselook.syncWorldFromLocal(yaw, activeSeatedRotation(), ::writeWorldAnglesSilently)
        } else {
            yaw = wrapAngle(yaw + deltaYaw)
        }
        if (gyroViewfinderActive) {
            gyroAnchorYaw = wrapAngle(gyroAnchorYaw + deltaYaw)
        }
    }

    /**
     * Apply incremental handheld gyroscope yaw and pitch deltas (in radians) to the camera rig.
     * Ignored while Phototools [gyroViewfinderActive] or a scripted sit camera ([sitEyeOffset] /
     * [sitAtOffset]) is active so queued callbacks never fight the viewfinder or clear sit poses.
     * In coupled modes ([CameraMode.ORBIT], [CameraMode.MOUSELOOK]), advances [lockedYawOffset]
     * in step with [deltaYaw] so handheld look stays decoupled from avatar heading and does not
     * emit unintended turn pulses. Preserves existing mode-aware pitch limits (`-1.42..1.42` in
     * [CameraMode.MOUSELOOK], `-0.45..1.42` in [CameraMode.ORBIT]/[CameraMode.FOCUS]/[CameraMode.FREE_PAN])
     * and enforces active RLVa distance bounds without disturbing touch drag or zoom state.
     */
    fun applyGyroDelta(deltaYaw: Float, deltaPitch: Float) {
        if (gyroViewfinderActive) return
        if (!scriptedCameraSuspended) {
            if (mode == CameraMode.ORBIT && (sitEyeOffset != null || sitAtOffset != null)) return
            if (followCam.isActive && mode == CameraMode.ORBIT) return
        }
        if (!deltaYaw.isFinite() || !deltaPitch.isFinite()) return
        if (deltaYaw == 0f && deltaPitch == 0f) return
        cancelCameraRail()
        if (mode.couplesAvatarHeading) {
            lockedYawOffset = wrapAngle(lockedYawOffset + deltaYaw)
        }
        val isLookUpPitchMode = mode == CameraMode.MOUSELOOK || mode == CameraMode.FLYCAM
        val signedPitchDelta = if (isLookUpPitchMode) deltaPitch else -deltaPitch
        val minPitch = when (mode) {
            CameraMode.FLYCAM -> FlycamState.MIN_PITCH_RAD
            CameraMode.MOUSELOOK -> -1.42f
            else -> -0.45f
        }
        val maxPitch = if (mode == CameraMode.FLYCAM) FlycamState.MAX_PITCH_RAD else 1.42f
        if (mode == CameraMode.MOUSELOOK && seatedMouselook.active) {
            seatedMouselook.localYaw = wrapAngle(seatedMouselook.localYaw + deltaYaw)
            seatedMouselook.localPitch = (seatedMouselook.localPitch + signedPitchDelta).coerceIn(minPitch, maxPitch)
            seatedMouselook.syncWorldFromLocal(yaw, activeSeatedRotation(), ::writeWorldAnglesSilently)
        } else {
            yaw = wrapAngle(yaw + deltaYaw)
            pitch = (pitch + signedPitchDelta).coerceIn(minPitch, maxPitch)
        }
        clampDistance()
    }

    internal fun resolveEffectiveAvatarYaw(avatarYaw: Float): Float {
        seatedHeadingRad?.let { return wrapAngle(it) }
        sitFrameRotation?.let { return yawFromRotation(it, avatarYaw) }
        return wrapAngle(avatarYaw)
    }

    /**
     * Recenter accumulated handheld gyroscope rotation back behind the avatar while preserving the
     * active [mode], zoom [distance], and [fovDegrees].
     *
     * Ignored while Phototools [gyroViewfinderActive] or a scripted sit camera ([sitEyeOffset] /
     * [sitAtOffset]) is active so recentering never fights the viewfinder or disturbs sit poses.
     * Clears [lockedYawOffset] to `0f` so coupled modes stay aligned with [avatarYaw] with zero
     * unintended avatar turn, resets [pitch] to `0f` in [CameraMode.MOUSELOOK] or [DEFAULT_PITCH]
     * in other modes, and enforces active RLVa distance bounds via [clampDistance].
     */
    fun recenterGyro(avatarYaw: Float) {
        if (gyroViewfinderActive) return
        if (!scriptedCameraSuspended) {
            if (mode == CameraMode.ORBIT && (sitEyeOffset != null || sitAtOffset != null)) return
            if (followCam.isActive && mode == CameraMode.ORBIT) return
        }
        yaw = resolveEffectiveAvatarYaw(avatarYaw)
        lockedYawOffset = 0f
        pitch = if (mode == CameraMode.MOUSELOOK) 0f else DEFAULT_PITCH
        clampDistance()
    }

    /**
     * Handle a single-finger viewport drag gesture according to the active [mode]:
     * - [CameraMode.FREE_PAN]: pans the camera smoothly without changing yaw or turning the avatar.
     * - [CameraMode.FOCUS]: orbits the camera around the avatar/target without turning the avatar.
     * - [CameraMode.ORBIT] / [CameraMode.MOUSELOOK]: turns camera yaw & pitch (which turns the avatar).
     */
    fun handleTouchDrag(deltaXPx: Float, deltaYPx: Float) {
        if (!deltaXPx.isFinite() || !deltaYPx.isFinite()) return
        if (deltaXPx == 0f && deltaYPx == 0f) return
        if (mode == CameraMode.FREE_PAN) {
            val panScale = (distance * 0.0022f).coerceIn(0.006f, 0.09f)
            pan(deltaRight = -deltaXPx * panScale, deltaUp = deltaYPx * panScale)
        } else {
            val prefs = lookPreferences
            val sensitivity = prefs.sanitizedSensitivity()
            val xSign = if (prefs.invertX) -1f else 1f
            val ySign = if (prefs.invertY) -1f else 1f
            orbit(
                deltaYaw = -deltaXPx * xSign * sensitivity * 0.006f,
                deltaPitch = -deltaYPx * ySign * sensitivity * 0.004f,
            )
        }
    }

    /**
     * Handle a direct two-finger viewport pan gesture, scaling pixel deltas to lateral/vertical
     * world offsets and entering [CameraMode.FREE_PAN]. Ignored in [CameraMode.MOUSELOOK] so
     * first-person mouselook never accidentally transitions to free pan.
     */
    fun handleTwoFingerPan(deltaXPx: Float, deltaYPx: Float) {
        if (mode == CameraMode.MOUSELOOK) return
        if (!deltaXPx.isFinite() || !deltaYPx.isFinite()) return
        if (deltaXPx == 0f && deltaYPx == 0f) return
        if (mode == CameraMode.FLYCAM) {
            cancelCameraRail()
            suspendScriptedCamera()
            val panScale = (flycam.speedMetersPerSec * 0.002f).coerceIn(0.006f, 0.09f)
            flycam.nudgeLocalPan(
                currentYaw = yaw,
                currentPitch = pitch,
                currentRollDegrees = rollDegrees,
                deltaRight = -deltaXPx * panScale,
                deltaUp = deltaYPx * panScale,
            )
            clampFlycamEyePositionToLimits()
            return
        }
        val panScale = (distance * 0.0022f).coerceIn(0.006f, 0.09f)
        pan(deltaRight = -deltaXPx * panScale, deltaUp = deltaYPx * panScale)
    }

    fun zoom(deltaMeters: Float) {
        if (!deltaMeters.isFinite()) return
        cancelCameraRail()
        if (mode == CameraMode.FLYCAM) {
            suspendScriptedCamera()
            fovDegrees += deltaMeters * 3f
            return
        }
        val lo = effectiveMinDistance()
        val hi = effectiveMaxDistance()
        if (mode == CameraMode.MOUSELOOK) {
            if (deltaMeters > 0f) {
                if (!isMouselookForced()) {
                    mouselookZoomOutAccum += deltaMeters
                    if (mouselookZoomOutAccum > 0.2f) {
                        mouselookZoomOutAccum = 0f
                        mode = CameraMode.ORBIT
                        lockedYawOffset = 0f
                        distance = 2.5f.coerceIn(lo, hi)
                    }
                } else {
                    mouselookZoomOutAccum = 0f
                }
            } else if (deltaMeters < 0f) {
                mouselookZoomOutAccum = 0f
            }
            return
        }
        suspendScriptedCamera()
        distance = (distance + deltaMeters).coerceIn(lo, hi)
        if (isMouselookAllowed() && distance <= MIN_DISTANCE + 0.05f && deltaMeters < 0f && mode == CameraMode.ORBIT) {
            mouselookZoomOutAccum = 0f
            mode = CameraMode.MOUSELOOK
            lockedYawOffset = 0f
        }
    }

    fun pan(deltaRight: Float, deltaUp: Float) {
        if (!deltaRight.isFinite() || !deltaUp.isFinite()) return
        cancelCameraRail()
        if (isMouselookForced() || !cameraUnlockAllowed) {
            reconcileModeWithDistanceLimits()
            return
        }
        suspendScriptedCamera()
        if (mode != CameraMode.FREE_PAN) {
            enterFreePanPreservingFocusAnchor()
        }
        val rightX = sin(yaw)
        val rightY = -cos(yaw)
        val nextOffset = Vec3(
            freeOffset.x + rightX * deltaRight,
            freeOffset.y + rightY * deltaRight,
            freeOffset.z + deltaUp,
        )
        freeOffset = clampFreeOffsetToDistanceLimit(nextOffset)
    }

    fun focusOn(target: CameraFocusTarget, focusDistance: Float = 4.5f) {
        cancelCameraRail()
        if (isMouselookForced() || !cameraUnlockAllowed) {
            reconcileModeWithDistanceLimits()
            clampDistance()
            return
        }
        suspendScriptedCamera()
        clearPendingAnchors()
        freeOffset = Vec3.ZERO
        mode = CameraMode.FOCUS
        focusTarget = target
        distance = focusDistance.coerceIn(1.2f, 48f)
        clampDistance()
    }

    fun focusOn(target: Vec3, focusDistance: Float = 4.5f) {
        focusOn(CameraFocusTarget(fallbackPosition = target), focusDistance)
    }

    /**
     * Resolves the active [focusTarget] against [scene] at [nowNanos] and updates its stored
     * [CameraFocusTarget.fallbackPosition] in place while the tracked entity is present.
     * If the entity despawns or leaves the region, the last resolved coordinate is retained.
     */
    fun updateFocusTargetPosition(scene: SceneStore, nowNanos: Long = System.nanoTime()): Vec3? {
        if (mode != CameraMode.FOCUS) return null
        val current = _focusTarget ?: return null
        if (!current.isTrackedEntity) return current.fallbackPosition
        val obj = current.localId
            ?.let { scene.get(it) }
            ?.takeIf { candidate ->
                // A recycled local ID can arrive in a terse update with no full UUID yet.
                // When the target has a known UUID, do not track an unverified object.
                current.fullId == null || candidate.fullId == current.fullId
            }
            ?: current.fullId?.let { scene.findByFullId(it) }
            ?: return current.fallbackPosition
        val resolvedPos = scene.interpolatedWorldTransform(obj, nowNanos)?.first
            ?: return current.fallbackPosition
        if (resolvedPos != current.fallbackPosition) {
            _focusTarget = current.copy(fallbackPosition = resolvedPos)
        }
        return resolvedPos
    }

    /**
     * Unified camera mode transition entry point for UI controls.
     *
     * Enforces active RLVa restrictions (`@camdistmax`, `@camdistmin`, `@camunlock`), suspends
     * scripted FollowCam/sit cameras for manual third-person mode selections while preserving them
     * across mouselook entry and mouselook-to-orbit exits, clears focus targets and stale offsets,
     * aligns [yaw] to [avatarYaw] when entering coupled modes, restores a safe orbit distance when
     * leaving [CameraMode.MOUSELOOK], and preserves gyro viewfinder anchors when active.
     *
     * Re-selecting the currently active mode is idempotent (e.g. re-selecting
     * [CameraMode.MOUSELOOK] stays in Mouselook instead of toggling out).
     */
    fun selectMode(target: CameraMode, avatarYaw: Float? = null) {
        val prev = mode
        when {
            isMouselookForced() -> {
                reconcileModeWithDistanceLimits()
                if (prev != CameraMode.MOUSELOOK && avatarYaw != null) {
                    yaw = resolveEffectiveAvatarYaw(avatarYaw)
                    if (gyroViewfinderActive) {
                        recenterGyroViewfinderAnchor()
                    }
                }
                return
            }

            target == CameraMode.MOUSELOOK && !isMouselookAllowed() -> {
                reconcileModeWithDistanceLimits()
                return
            }

            target.isDecoupled && !cameraUnlockAllowed -> {
                reconcileModeWithDistanceLimits()
                return
            }
        }

        if (prev == target) {
            when (target) {
                CameraMode.MOUSELOOK -> {
                    mouselookZoomOutAccum = 0f
                    focusTarget = null
                    freeOffset = Vec3.ZERO
                    clearPendingAnchors()
                    lockedYawOffset = 0f
                    return
                }

                CameraMode.FREE_PAN -> {
                    suspendScriptedCamera()
                    return
                }

                CameraMode.FLYCAM -> {
                    suspendScriptedCamera()
                    return
                }

                CameraMode.ORBIT, CameraMode.FOCUS -> Unit
            }
        }

        val isMouselookTransition = target == CameraMode.MOUSELOOK ||
            (prev == CameraMode.MOUSELOOK && target == CameraMode.ORBIT)
        if (!isMouselookTransition) {
            suspendScriptedCamera()
        }
        mouselookZoomOutAccum = 0f
        mode = target
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
        lockedYawOffset = 0f
        if (target.couplesAvatarHeading && avatarYaw != null) {
            yaw = resolveEffectiveAvatarYaw(avatarYaw)
        }
        if (prev == CameraMode.MOUSELOOK && target != CameraMode.MOUSELOOK) {
            distance = distance.coerceAtLeast(4.5f)
            clampDistance()
        }
        if (gyroViewfinderActive) {
            recenterGyroViewfinderAnchor()
        }
    }

    /** Switch to camera-only free orbit around the active anchor or avatar without moving or turning the avatar. */
    fun enterCameraOnlyOrbit() {
        if (isMouselookForced() || !cameraUnlockAllowed) {
            reconcileModeWithDistanceLimits()
            return
        }
        suspendScriptedCamera()
        when (mode) {
            CameraMode.FOCUS -> {
                freeOffset = Vec3.ZERO
            }

            CameraMode.FREE_PAN -> {
                val pendingAnchor = pendingFreePanAnchor
                val offset = freeOffset
                clearPendingAnchors()
                mode = CameraMode.FOCUS
                freeOffset = Vec3.ZERO
                when {
                    pendingAnchor != null -> {
                        focusTarget = CameraFocusTarget(fallbackPosition = pendingAnchor + offset)
                    }

                    offset != Vec3.ZERO -> {
                        val head = lastResolvedHead
                        if (head != null) {
                            focusTarget = CameraFocusTarget(fallbackPosition = head + offset)
                        } else {
                            focusTarget = null
                            pendingFocusOffset = offset
                        }
                    }

                    else -> {
                        focusTarget = null
                    }
                }
            }

            CameraMode.ORBIT, CameraMode.MOUSELOOK, CameraMode.FLYCAM -> {
                clearPendingAnchors()
                mode = CameraMode.FOCUS
                focusTarget = null
                freeOffset = Vec3.ZERO
            }
        }
    }

    /**
     * Toggle [CameraMode.FLYCAM] on or off while enforcing active RLVa `@camunlock` and
     * `@camdistmax` restrictions. Returns `true` if [CameraMode.FLYCAM] is active after the call.
     */
    fun toggleFlycam(avatarYaw: Float? = null): Boolean {
        if (mode == CameraMode.FLYCAM) {
            selectMode(CameraMode.ORBIT, avatarYaw)
            return mode == CameraMode.FLYCAM
        }
        if (isMouselookForced() || !cameraUnlockAllowed) {
            reconcileModeWithDistanceLimits()
            return false
        }
        selectMode(CameraMode.FLYCAM, avatarYaw)
        return mode == CameraMode.FLYCAM
    }

    /**
     * Step damped 6DoF Flycam kinematics by [dtSeconds] using normalized local-axis inputs
     * (`forwardInput` = dolly, `strafeRightInput` = truck right, `verticalInput` = boom up,
     * `yawInput` = pan left/CCW, `pitchInput` = tilt up, `rollInput` = bank CW,
     * `zoomInput` = FOV zoom in/out). Enforces active RLVa distance/FOV bounds and simulator
     * [cameraConstraintPlane] limits.
     */
    fun stepFlycam(
        dtSeconds: Float,
        forwardInput: Float = 0f,
        strafeRightInput: Float = 0f,
        verticalInput: Float = 0f,
        yawInput: Float = 0f,
        pitchInput: Float = 0f,
        rollInput: Float = 0f,
        zoomInput: Float = 0f,
    ) {
        if (mode != CameraMode.FLYCAM) return
        if (isMouselookForced() || !cameraUnlockAllowed) {
            reconcileModeWithDistanceLimits()
            return
        }
        if (!dtSeconds.isFinite() || dtSeconds <= 0f) return
        if (
            forwardInput != 0f ||
            strafeRightInput != 0f ||
            verticalInput != 0f ||
            yawInput != 0f ||
            pitchInput != 0f ||
            rollInput != 0f ||
            zoomInput != 0f
        ) {
            cancelCameraRail()
            suspendScriptedCamera()
        }
        val result = flycam.step(
            dtSeconds = dtSeconds,
            currentYaw = yaw,
            currentPitch = pitch,
            currentRollDegrees = rollDegrees,
            currentFovDegrees = fovDegrees,
            forwardInput = forwardInput,
            strafeRightInput = strafeRightInput,
            verticalInput = verticalInput,
            yawInput = yawInput,
            pitchInput = pitchInput,
            rollInput = rollInput,
            zoomInput = zoomInput,
            clampFov = rlvaFovBounds::clamp,
        )
        yaw = result.yaw
        pitch = result.pitch
        rollDegrees = result.rollDegrees
        fovDegrees = result.fovDegrees
        clampFlycamEyePositionToLimits()
    }

    internal fun clampFlycamEyePositionToLimits() {
        var eye = flycam.eyePosition
        val head = lastResolvedHead
        if (head != null && (minDistanceLimit != null || maxDistanceLimit != null)) {
            val maxBound = baseMaxDistance()
            val hi = maxDistanceLimit?.takeUnless { it.isNaN() }?.coerceIn(0f, maxBound) ?: maxBound
            val lo = minOf(minDistanceLimit?.takeUnless { it.isNaN() }?.coerceIn(0f, maxBound) ?: 0f, hi)
            val offset = eye - head
            val dist = offset.length()
            val clampedDist = dist.coerceIn(lo, hi)
            if (kotlin.math.abs(clampedDist - dist) > 1e-4f || !dist.isFinite()) {
                val safeYaw = if (yaw.isFinite()) yaw else 0f
                val dir = offset.normalized(1e-6f, Vec3(-cos(safeYaw), -sin(safeYaw), 0f))
                eye = head + dir * clampedDist
            }
        }
        if (!disableCameraConstraints) {
            val plane = cameraConstraintPlane
            if (plane != null) {
                val dist = plane.x * eye.x + plane.y * eye.y + plane.z * eye.z + plane.w
                if (dist.isFinite() && dist < 0f) {
                    eye = Vec3(
                        eye.x - dist * plane.x,
                        eye.y - dist * plane.y,
                        eye.z - dist * plane.z,
                    )
                }
            }
        }
        flycam.eyePosition = eye
    }

    fun toggleMouselook(avatarYaw: Float? = null) {
        mouselookZoomOutAccum = 0f
        if (mode == CameraMode.MOUSELOOK) {
            if (isMouselookForced()) return
            mode = CameraMode.ORBIT
            lockedYawOffset = 0f
            focusTarget = null
            freeOffset = Vec3.ZERO
            clearPendingAnchors()
            distance = distance.coerceAtLeast(4.5f)
            clampDistance()
        } else {
            if (!isMouselookAllowed()) return
            mode = CameraMode.MOUSELOOK
            lockedYawOffset = 0f
            focusTarget = null
            freeOffset = Vec3.ZERO
            clearPendingAnchors()
            if (avatarYaw != null) yaw = resolveEffectiveAvatarYaw(avatarYaw)
        }
    }

    /** Snap camera cleanly to a preset angle relative to [avatarYaw] without cumulative drift. */
    fun snapToPreset(preset: CameraSnapPreset, avatarYaw: Float) {
        if (isMouselookForced()) {
            reconcileModeWithDistanceLimits()
            clampDistance()
            return
        }
        suspendScriptedCamera()
        mouselookZoomOutAccum = 0f
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
        if (preset.decouplesAvatar && cameraUnlockAllowed) {
            mode = CameraMode.FOCUS
            lockedYawOffset = 0f
        } else {
            mode = CameraMode.ORBIT
            lockedYawOffset = preset.yawOffsetRad
        }
        yaw = wrapAngle(resolveEffectiveAvatarYaw(avatarYaw) + preset.yawOffsetRad)
        pitch = preset.pitchRad.coerceIn(-0.45f, 1.42f)
        distance = preset.distanceMeters.coerceIn(MIN_DISTANCE, baseMaxDistance())
        clampDistance()
    }

    /** Snap camera to a user-saved custom angle relative to [avatarYaw]. */
    fun snapToCustomAngle(angle: CameraSnapAngle, avatarYaw: Float) {
        if (isMouselookForced()) {
            reconcileModeWithDistanceLimits()
            clampDistance()
            return
        }
        suspendScriptedCamera()
        mouselookZoomOutAccum = 0f
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
        if (angle.decouplesAvatar && cameraUnlockAllowed) {
            mode = CameraMode.FOCUS
            lockedYawOffset = 0f
        } else {
            mode = CameraMode.ORBIT
            lockedYawOffset = wrapAngle(angle.yawOffsetRad)
        }
        yaw = wrapAngle(resolveEffectiveAvatarYaw(avatarYaw) + angle.yawOffsetRad)
        pitch = angle.pitchRad.coerceIn(-0.45f, 1.42f)
        distance = angle.distanceMeters.coerceIn(MIN_DISTANCE, baseMaxDistance())
        clampDistance()
    }

    /** Capture the current camera angle relative to [avatarYaw] so the user can snap back to it later. */
    fun captureCustomAngle(avatarYaw: Float): CameraSnapAngle {
        val orbitPitch = if (mode == CameraMode.MOUSELOOK) -pitch else pitch
        val effectiveYaw = resolveEffectiveAvatarYaw(avatarYaw)
        return CameraSnapAngle(
            yawOffsetRad = wrapAngle(yaw - effectiveYaw),
            pitchRad = orbitPitch.coerceIn(-0.45f, 1.42f),
            distanceMeters = distance.coerceIn(MIN_DISTANCE, baseMaxDistance()),
            decouplesAvatar = !mode.couplesAvatarHeading,
        )
    }

    /**
     * Synchronize camera yaw to an externally forced avatar heading (such as RLVa `@setrot`).
     * In coupled modes ([CameraMode.ORBIT], [CameraMode.MOUSELOOK]), preserves [lockedYawOffset]
     * so shoulder/offset camera presets stay aligned and subsequent [resolveMovementStep] ticks
     * do not snap the avatar back to its prior heading. In decoupled modes ([CameraMode.FOCUS],
     * [CameraMode.FREE_PAN]), leaves camera [yaw] untouched.
     */
    fun applyForcedAvatarYaw(avatarYaw: Float) {
        if (mode.couplesAvatarHeading) {
            yaw = wrapAngle(avatarYaw + lockedYawOffset)
        }
    }

    fun resetToDefault(avatarYaw: Float? = null) {
        cancelCameraRail()
        mouselookZoomOutAccum = 0f
        scriptedCameraSuspended = false
        followCam.resetIntegrator()
        mode = if (isMouselookForced()) CameraMode.MOUSELOOK else CameraMode.ORBIT
        focusTarget = null
        freeOffset = Vec3.ZERO
        clearPendingAnchors()
        pendingFlycamSeedMode = null
        flycam.resetVelocities()
        flycam.seeded = false
        lockedYawOffset = 0f
        rollDegrees = 0f
        fovDegrees = 60f
        distance = DEFAULT_DISTANCE
        clampDistance()
        pitch = if (mode == CameraMode.MOUSELOOK) 0f else DEFAULT_PITCH
        if (avatarYaw != null) yaw = resolveEffectiveAvatarYaw(avatarYaw)
        if (gyroViewfinderActive) {
            recenterGyroViewfinderAnchor()
        }
    }

    fun applyBookmark(b: CameraBookmark) {
        cancelCameraRail()
        suspendScriptedCamera()
        mouselookZoomOutAccum = 0f
        val effectiveMode = when {
            isMouselookForced() -> CameraMode.MOUSELOOK
            b.mode == CameraMode.MOUSELOOK && !isMouselookAllowed() -> CameraMode.ORBIT
            b.mode.isDecoupled && !cameraUnlockAllowed -> CameraMode.ORBIT
            else -> b.mode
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
        focusTarget = if (effectiveMode == CameraMode.FOCUS) {
            b.focusTarget?.let { CameraFocusTarget(fallbackPosition = it) }
        } else {
            null
        }
        freeOffset = if (effectiveMode == CameraMode.FREE_PAN) b.freeOffset else Vec3.ZERO
        clearPendingAnchors()
        pendingFlycamSeedMode = null
        if (effectiveMode == CameraMode.FLYCAM) {
            val savedEye = b.flycamEyePosition
            if (savedEye != null) {
                flycam.seedAt(savedEye)
            } else if (lastResolvedPose != null) {
                flycam.seedAt(lastResolvedPose!!.eye)
            } else {
                flycam.seeded = false
                flycam.resetVelocities()
            }
        } else {
            flycam.resetVelocities()
        }
        lockedYawOffset = 0f
        yaw = wrapAngle(b.yaw)
        val srcLookUp = b.mode == CameraMode.MOUSELOOK || b.mode == CameraMode.FLYCAM
        val dstLookUp = effectiveMode == CameraMode.MOUSELOOK || effectiveMode == CameraMode.FLYCAM
        pitch = when {
            effectiveMode == b.mode -> b.pitch

            srcLookUp == dstLookUp -> when (effectiveMode) {
                CameraMode.MOUSELOOK -> b.pitch.coerceIn(-1.2f, 1.2f)
                CameraMode.FLYCAM -> b.pitch.coerceIn(FlycamState.MIN_PITCH_RAD, FlycamState.MAX_PITCH_RAD)
                else -> b.pitch.coerceIn(-0.45f, 1.42f)
            }

            effectiveMode == CameraMode.MOUSELOOK -> (-b.pitch).coerceIn(-1.2f, 1.2f)

            effectiveMode == CameraMode.FLYCAM -> (-b.pitch).coerceIn(FlycamState.MIN_PITCH_RAD, FlycamState.MAX_PITCH_RAD)

            else -> (-b.pitch).coerceIn(-0.45f, 1.42f)
        }
        reconcileSeatedMouselookAfterDirectModeSet(effectiveMode)
        distance = b.distance.coerceIn(MIN_DISTANCE, baseMaxDistance())
        clampDistance()
        fovDegrees = b.fovDegrees.coerceIn(MIN_FOV_DEGREES, MAX_FOV_DEGREES)
        rollDegrees = b.rollDegrees
        if (gyroViewfinderActive) {
            recenterGyroViewfinderAnchor()
        }
    }

    /**
     * Resolve the primary mono camera pose in region space given the resident's avatar anchor.
     *
     * @param avatarPos Avatar root position in region space.
     * @param avatarEyeHeight Vertical offset from [avatarPos] to avatar head/eye level in meters.
     * @param dtSeconds Frame delta in seconds for third-person exponential camera damping across
     *   [CameraMode.ORBIT], [CameraMode.FOCUS], and [CameraMode.FREE_PAN], or [Float.NaN] to
     *   resolve instantaneously without advancing the damping integrator.
     * @param terrainHeightAt Optional bilinear terrain height sampler `(x, y) -> heightZ?` used
     *   to enforce minimum ground clearance when [disableCameraConstraints] is `false`.
     */
    fun resolveMono(
        avatarPos: Vec3,
        avatarEyeHeight: Float = 1.62f,
        dtSeconds: Float = Float.NaN,
        terrainHeightAt: ((Float, Float) -> Float?)? = null,
    ): CameraPose = resolveMonoImpl(
        avatarPos = avatarPos,
        avatarEyeHeight = avatarEyeHeight,
        dtSeconds = dtSeconds,
        terrainHeightAt = terrainHeightAt,
    )

    fun resolveStereoEyes(
        avatarPos: Vec3,
        avatarEyeHeight: Float = 1.62f,
        headTrackingPaused: Boolean = false,
    ): Pair<CameraPose, CameraPose> = resolveStereoEyesImpl(avatarPos = avatarPos, avatarEyeHeight = avatarEyeHeight, headTrackingPaused = headTrackingPaused)

    fun resolveEyeViewport(
        xPx: Float,
        yPx: Float,
        viewWidth: Int,
        viewHeight: Int,
        stereoEnabled: Boolean,
        monoPose: CameraPose,
        stereoEyes: Pair<CameraPose, CameraPose>?,
    ): EyeViewportMapping = resolveEyeViewportImpl(xPx = xPx, yPx = yPx, viewWidth = viewWidth, viewHeight = viewHeight, stereoEnabled = stereoEnabled, monoPose = monoPose, stereoEyes = stereoEyes)

    fun cubemapPoses(origin: Vec3): List<CameraPose> = cubemapPosesImpl(origin = origin)

    internal fun activeSeatedRotation(): Quat? = seatedAvatarRotation ?: sitFrameRotation

    internal fun activeSeatedRotationSource(): SeatedRotationSource = when {
        seatedAvatarRotation != null -> SeatedRotationSource.AVATAR
        sitFrameRotation != null -> SeatedRotationSource.SEAT
        else -> SeatedRotationSource.NONE
    }

    internal fun writeWorldAnglesSilently(worldYaw: Float, worldPitch: Float) {
        syncingWorldAnglesFromSeatedLocal = true
        try {
            yaw = worldYaw
            pitch = worldPitch
        } finally {
            syncingWorldAnglesFromSeatedLocal = false
        }
    }

    internal fun reconcileSeatedMouselookAfterDirectModeSet(effectiveMode: CameraMode) {
        val refRot = if (effectiveMode == CameraMode.MOUSELOOK) activeSeatedRotation() else null
        seatedMouselook.active = refRot != null
        if (refRot != null) seatedMouselook.syncLocalFromWorld(yaw, pitch, refRot)
    }

    internal fun notifySeatedRotationUpdated(oldRot: Quat?, oldSource: SeatedRotationSource) {
        seatedMouselook.onRotationUpdated(
            isMouselook = mode == CameraMode.MOUSELOOK,
            oldRot = oldRot,
            oldSource = oldSource,
            newRot = activeSeatedRotation(),
            newSource = activeSeatedRotationSource(),
            worldYaw = yaw,
            worldPitch = pitch,
            writeWorldAngles = ::writeWorldAnglesSilently,
        )
    }

    companion object {
        const val MIN_DISTANCE = 1.2f
        const val MAX_DISTANCE = 64f
        const val UNCONSTRAINED_MAX_DISTANCE = 496f
        const val MOUSELOOK_LOCK_MAX_DISTANCE = 0.05f
        const val MIN_FOV_DEGREES = 10f
        const val DEFAULT_FOV_DEGREES = 60f
        const val MAX_FOV_DEGREES = 150f
        const val MIN_ROLL_DEGREES = -180f
        const val MAX_ROLL_DEGREES = 180f
        const val DEFAULT_DISTANCE = 7.5f
        const val DEFAULT_PITCH = 0.32f
        const val DEFAULT_DAMPING_TAU_SECONDS = 0.12f
        const val MAX_DAMPING_DT_SECONDS = 0.1f
        const val DAMPING_DISCONTINUITY_METERS = 64f
        const val TERRAIN_MIN_CLEARANCE_METERS = 0.5f
        const val MIN_PASSTHROUGH_DISTANCE_METERS = 0.8f
        const val MAX_PASSTHROUGH_DISTANCE_METERS = 12.0f
        const val MAX_PASSTHROUGH_VERTICAL_OFFSET_METERS = 2.0f

        /** Wrap an angle in radians into `(-PI, PI]`. */
        fun clampFovDegrees(degrees: Float): Float = if (degrees.isFinite()) degrees.coerceIn(MIN_FOV_DEGREES, MAX_FOV_DEGREES) else DEFAULT_FOV_DEGREES

        /** Extract horizontal facing yaw (radians, +X = 0, +Y = +PI/2) from [rotation], or [fallbackYaw]. */
        fun yawFromRotation(rotation: Quat?, fallbackYaw: Float): Float {
            if (rotation == null) return wrapAngle(fallbackYaw)
            val fwd = rotation.rotate(Vec3(1f, 0f, 0f))
            val horizSq = fwd.x * fwd.x + fwd.y * fwd.y
            return if (horizSq.isFinite() && horizSq > 1e-6f) {
                wrapAngle(atan2(fwd.y, fwd.x))
            } else {
                wrapAngle(fallbackYaw)
            }
        }

        fun wrapAngle(radians: Float): Float {
            if (!radians.isFinite()) return 0f
            // Identity inside (-PI, PI] so bookmark round-trips stay exact.
            if (radians > -PI.toFloat() && radians <= PI.toFloat()) return radians
            val twoPi = (2.0 * PI).toFloat()
            var a = (radians + PI.toFloat()) % twoPi
            if (a < 0f) a += twoPi
            return a - PI.toFloat()
        }

        /**
         * Pure movement-dispatch decision for one control tick.
         *
         * Guarantees:
         * 1. In coupled movement modes ([CameraMode.ORBIT], [CameraMode.MOUSELOOK]), turning the
         *    camera updates [avatarYaw] and sets [CameraMovementStep.headingChangedFromCamera]
         *    without synthesizing explicit turn flags ([CameraMovementStep.effectiveTurn]), so
         *    passive camera drags sync heading without steering vehicles or cancelling pending sits.
         * 2. Explicit turn input ([explicitTurn] != 0) is preserved verbatim in [CameraMovementStep.effectiveTurn].
         * 3. In camera-only modes ([CameraMode.FOCUS], [CameraMode.FREE_PAN]), camera panning or
         *    orbiting NEVER alters [avatarYaw] and NEVER dispatches movement/turn updates unless
         *    explicit locomotion controls ([hasMovementInput]) are pressed.
         */
        fun resolveMovementStep(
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
                    avatarYaw = wrapAngle(currentAvatarYaw),
                    effectiveTurn = 0,
                    headingChangedFromCamera = false,
                )
            }
            return resolveCameraMovementStep(
                mode = mode,
                cameraYaw = cameraYaw,
                lockedYawOffset = lockedYawOffset,
                currentAvatarYaw = currentAvatarYaw,
                lastDispatchedAvatarYaw = lastDispatchedAvatarYaw,
                hasMovementInput = hasMovementInput,
                explicitTurn = explicitTurn,
                stateChanged = stateChanged,
                moveRefreshDue = moveRefreshDue,
                autoPilotIdle = autoPilotIdle,
                cameraTurnPulseActive = cameraTurnPulseActive,
            )
        }

        internal val ZERO_UUID: UUID = UUID(0L, 0L)
    }
}
