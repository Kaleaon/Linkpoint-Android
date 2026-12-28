package app.linkpoint.core.scene

import java.util.UUID
import kotlin.math.abs

/**
 * Shared physics-aware locomotion resolver that fuses simulator `collisionPlane`, vertical
 * `velocity` / `acceleration`, `parentId`, local control inputs, and parcel fly flags whenever
 * built-in Second Life animation UUIDs are absent (for example when a scripted HUD AO replaces
 * them via `llSetAnimationOverride`).
 *
 * Built-in animation UUIDs remain the primary signal whenever present.
 */
object PhysicsLocomotionResolver {

    /**
     * Same maximum avatar-to-ground-plane distance enforced by [AnimConstraints] (`3.0f` m).
     */
    const val MAX_GROUND_PLANE_DISTANCE: Float = 3.0f

    /** Minimum normal length for a non-degenerate collision plane (matches `AnimConstraints`). */
    private const val MIN_PLANE_NORMAL_LENGTH: Float = 1e-4f

    /** Minimum upward normal Z component (`pnz / |n|`) for a walkable/landable surface. */
    private const val MIN_UPWARD_NORMAL_Z: Float = 0.2f

    /** Sustained ground contact duration before clearing active flight when no pending fly grace is active. */
    const val GROUND_CONTACT_DEBOUNCE_MS: Long = 250L

    /**
     * Sustained ground contact duration required to clear flight while `pendingFlyState == true`
     * is still inside its confirmation grace window.
     */
    const val PENDING_FLY_GROUND_DEBOUNCE_MS: Long = 500L

    /** Sustained airborne confirmation duration while `pendingFlyState == true`. */
    const val AIRBORNE_CONFIRM_DEBOUNCE_MS: Long = 250L

    /** Sustained free-fall duration before clearing active flight or latching local `isFalling`. */
    const val FALL_DEBOUNCE_MS: Long = 200L

    /** Sustained no-fly parcel reconciliation debounce when not confirmed airborne. */
    const val NO_FLY_PARCEL_DEBOUNCE_MS: Long = 250L

    /** Remote avatar grounded <-> airborne transition debounce in seconds. */
    const val REMOTE_STATE_DEBOUNCE_SEC: Float = 0.15f

    private const val LANDING_MAX_UPWARD_VELOCITY_MPS: Float = 0.5f
    private const val LOCAL_FALL_ENTER_VELOCITY_MPS: Float = -2.0f
    private const val LOCAL_FALL_EXIT_VELOCITY_MPS: Float = -0.8f
    private const val FLIGHT_DROP_GRAVITY_ACCEL_MPS2: Float = -4.0f
    private const val FLIGHT_DROP_FALL_VELOCITY_MPS: Float = -3.0f
    private const val LOCAL_JUMP_ENTER_VELOCITY_MPS: Float = 1.2f
    private const val LOCAL_JUMP_INPUT_VELOCITY_MPS: Float = 0.3f
    private const val LOCAL_JUMP_EXIT_VELOCITY_MPS: Float = 0.2f

    private const val REMOTE_FALL_ENTER_VELOCITY_MPS: Float = -2.5f
    private const val REMOTE_FALL_EXIT_VELOCITY_MPS: Float = -1.0f
    private const val REMOTE_GRAVITY_FALL_VELOCITY_MPS: Float = -1.5f
    private const val REMOTE_FLY_HORIZONTAL_SPEED_MPS: Float = 0.5f
    private const val REMOTE_FLY_VERTICAL_SPEED_MPS: Float = 0.5f

    /** Result of validating an avatar's simulator `collisionPlane` against its world position. */
    enum class GroundContact {
        /** Valid upward-facing foot collision plane within [MAX_GROUND_PLANE_DISTANCE]. */
        GROUNDED,

        /** Simulator explicitly reported a finite non-ground plane (e.g. `Vec4.ZERO`, wall, or out of range). */
        AIRBORNE,

        /** Collision plane or avatar world position is absent or non-finite. */
        UNKNOWN,
    }

    /** Result of resolving local flight state from built-in animations or fused physics/parcel signals. */
    data class LocalFlightResolution(
        val simFlying: Boolean,
        val bypassPendingGrace: Boolean = false,
        val fromBuiltInAnimation: Boolean = false,
    )

    /**
     * Mutable per-session hysteresis state for local avatar physics reconciliation.
     * Call [reset] on session disconnect/teardown.
     */
    class LocalLocomotionHysteresis {
        internal var groundContactSinceMs: Long = 0L
        internal var airborneSinceMs: Long = 0L
        internal var flightDropSinceMs: Long = 0L
        internal var postureFallSinceMs: Long = 0L
        internal var noFlySinceMs: Long = 0L
        internal var wasFalling: Boolean = false
        internal var wasJumping: Boolean = false

        fun reset() {
            groundContactSinceMs = 0L
            airborneSinceMs = 0L
            flightDropSinceMs = 0L
            noFlySinceMs = 0L
            postureFallSinceMs = 0L
            wasFalling = false
            wasJumping = false
        }

        internal fun resetFlightTimers() {
            groundContactSinceMs = 0L
            airborneSinceMs = 0L
            flightDropSinceMs = 0L
            noFlySinceMs = 0L
        }
    }

    /**
     * Allocation-free mutable per-avatar hysteresis state embedded inside `SharedAvatarPoseCoordinator.AvatarState`.
     */
    class RemoteMotionHysteresis {
        internal var initialized: Boolean = false
        internal var airborne: Boolean = false
        internal var falling: Boolean = false
        internal var pendingAirborneSeconds: Float = 0f
        internal var pendingGroundedSeconds: Float = 0f

        fun reset() {
            initialized = false
            airborne = false
            falling = false
            pendingAirborneSeconds = 0f
            pendingGroundedSeconds = 0f
        }
    }

    /**
     * Validates [collisionPlane] against [avatarWorldPos] using the same normal, finiteness, and
     * ground distance safety checks as `AnimConstraints.prepareGroundPlane`.
     */
    fun evaluateGroundContact(
        collisionPlane: Vec4?,
        avatarWorldPos: Vec3?,
    ): GroundContact {
        if (collisionPlane == null || avatarWorldPos == null) return GroundContact.UNKNOWN
        val pnx = collisionPlane.x
        val pny = collisionPlane.y
        val pnz = collisionPlane.z
        val pd = collisionPlane.w
        if (!pnx.isFinite() || !pny.isFinite() || !pnz.isFinite() || !pd.isFinite()) {
            return GroundContact.UNKNOWN
        }
        if (!avatarWorldPos.x.isFinite() || !avatarWorldPos.y.isFinite() || !avatarWorldPos.z.isFinite()) {
            return GroundContact.UNKNOWN
        }
        val nLen = collisionPlane.normalLength()
        if (!nLen.isFinite() || nLen < MIN_PLANE_NORMAL_LENGTH) {
            return GroundContact.AIRBORNE
        }
        if (pnz / nLen < MIN_UPWARD_NORMAL_Z) {
            return GroundContact.AIRBORNE
        }
        val dLocal = pnx * avatarWorldPos.x + pny * avatarWorldPos.y + pnz * avatarWorldPos.z + pd
        val groundLocalZ = -dLocal / pnz
        if (!groundLocalZ.isFinite()) {
            return GroundContact.UNKNOWN
        }
        return if (abs(groundLocalZ) <= MAX_GROUND_PLANE_DISTANCE) {
            GroundContact.GROUNDED
        } else {
            GroundContact.AIRBORNE
        }
    }

    /**
     * Resolves local flight state by checking built-in animation UUIDs first, then fusing
     * `collisionPlane`, vertical `velocity` / `acceleration`, `parentId`, and [parcelAllowsFly]
     * with monotonic-clock debounce hysteresis when built-in UUIDs are absent.
     *
     * Returns `null` when neither built-in animations nor debounced physics/parcel signals justify
     * changing the current flight state.
     */
    fun resolveLocalFlight(
        activeAnimations: List<UUID>,
        collisionPlane: Vec4?,
        avatarWorldPos: Vec3?,
        velocity: Vec3,
        acceleration: Vec3,
        parentId: Long,
        parcelAllowsFly: Boolean,
        currentlyFlying: Boolean,
        pendingFlyState: Boolean?,
        pendingFlyExpired: Boolean,
        nowMs: Long,
        hysteresis: LocalLocomotionHysteresis,
    ): LocalFlightResolution? {
        val builtIn = AvatarAnimations.inferFlightState(activeAnimations)
        if (builtIn != null) {
            hysteresis.resetFlightTimers()
            return LocalFlightResolution(
                simFlying = builtIn,
                bypassPendingGrace = false,
                fromBuiltInAnimation = true,
            )
        }

        if (parentId != 0L) {
            hysteresis.resetFlightTimers()
            return LocalFlightResolution(simFlying = false, bypassPendingGrace = true)
        }

        val groundContact = evaluateGroundContact(collisionPlane, avatarWorldPos)
        val vz = if (velocity.z.isFinite()) velocity.z else 0f
        val az = if (acceleration.z.isFinite()) acceleration.z else 0f

        // Track sustained ground contact when not actively ascending.
        val groundedSettled = groundContact == GroundContact.GROUNDED && vz <= LANDING_MAX_UPWARD_VELOCITY_MPS
        if (groundedSettled) {
            if (hysteresis.groundContactSinceMs == 0L) {
                hysteresis.groundContactSinceMs = nowMs
            }
        } else {
            hysteresis.groundContactSinceMs = 0L
        }

        // Track sustained airborne non-falling motion (for confirming pendingFlyState == true).
        val airborneFlyingCandidate = groundContact == GroundContact.AIRBORNE &&
            vz >= -1.0f &&
            abs(az) < abs(FLIGHT_DROP_GRAVITY_ACCEL_MPS2)
        if (airborneFlyingCandidate) {
            if (hysteresis.airborneSinceMs == 0L) {
                hysteresis.airborneSinceMs = nowMs
            }
        } else {
            hysteresis.airborneSinceMs = 0L
        }

        // Track sustained free-fall (simulator dropped avatar out of flight, e.g. no-fly parcel).
        val fallingOutOfFlight = currentlyFlying &&
            groundContact != GroundContact.GROUNDED &&
            (
                (!parcelAllowsFly && vz <= LOCAL_FALL_ENTER_VELOCITY_MPS) ||
                    (vz <= FLIGHT_DROP_FALL_VELOCITY_MPS && az <= FLIGHT_DROP_GRAVITY_ACCEL_MPS2)
                )
        if (fallingOutOfFlight) {
            if (hysteresis.flightDropSinceMs == 0L) {
                hysteresis.flightDropSinceMs = nowMs
            }
        } else {
            hysteresis.flightDropSinceMs = 0L
        }

        // Track sustained no-fly parcel condition when not confirmed airborne.
        val noFlyNotAirborne = currentlyFlying &&
            !parcelAllowsFly &&
            groundContact != GroundContact.AIRBORNE &&
            vz <= LANDING_MAX_UPWARD_VELOCITY_MPS &&
            (pendingFlyState == null || pendingFlyExpired)
        if (noFlyNotAirborne) {
            if (hysteresis.noFlySinceMs == 0L) {
                hysteresis.noFlySinceMs = nowMs
            }
        } else {
            hysteresis.noFlySinceMs = 0L
        }

        // 1. Sustained ground contact clears flight (even inside pendingFlyState grace once past pending debounce).
        if (groundedSettled && (currentlyFlying || pendingFlyState == true)) {
            val requiredDebounceMs = if (pendingFlyState == true && !pendingFlyExpired) {
                PENDING_FLY_GROUND_DEBOUNCE_MS
            } else {
                GROUND_CONTACT_DEBOUNCE_MS
            }
            if (nowMs - hysteresis.groundContactSinceMs >= requiredDebounceMs) {
                return LocalFlightResolution(
                    simFlying = false,
                    bypassPendingGrace = true,
                )
            }
        }

        // 2. Sustained free-fall while marked flying (simulator dropped flight).
        if (fallingOutOfFlight && nowMs - hysteresis.flightDropSinceMs >= FALL_DEBOUNCE_MS) {
            return LocalFlightResolution(
                simFlying = false,
                bypassPendingGrace = pendingFlyExpired || !parcelAllowsFly,
            )
        }

        // 3. No-fly parcel without airborne confirmation after pending flight expires (or when not pending).
        if (noFlyNotAirborne && nowMs - hysteresis.noFlySinceMs >= NO_FLY_PARCEL_DEBOUNCE_MS) {
            return LocalFlightResolution(
                simFlying = false,
                bypassPendingGrace = false,
            )
        }

        // 4. Confirm pending flight once sustained airborne motion is observed.
        if (pendingFlyState == true && airborneFlyingCandidate &&
            nowMs - hysteresis.airborneSinceMs >= AIRBORNE_CONFIRM_DEBOUNCE_MS
        ) {
            return LocalFlightResolution(
                simFlying = true,
                bypassPendingGrace = false,
            )
        }

        return null
    }

    /**
     * Resolves local posture flags by checking built-in animation UUIDs first, then deriving
     * fallback falling, jumping, and crouch flags from simulator physics and local control inputs
     * whenever built-in animation UUIDs are absent and physics signals are available.
     *
     * Returns `null` when built-in animations are absent and no physics signal is available yet
     * (e.g. avatar object has no `collisionPlane` and zero velocity/acceleration), preserving
     * existing posture state until simulator physics updates arrive.
     */
    fun resolveLocalPosture(
        activeAnimations: List<UUID>,
        customTypingAnimationId: UUID?,
        collisionPlane: Vec4?,
        avatarWorldPos: Vec3?,
        velocity: Vec3,
        acceleration: Vec3,
        parentId: Long,
        isFlying: Boolean,
        isSeated: Boolean,
        isGroundSitting: Boolean,
        forwardInput: Int,
        strafeInput: Int,
        upInput: Int,
        nowMs: Long,
        hysteresis: LocalLocomotionHysteresis,
    ): AvatarAnimations.InferredPostureState? {
        val isTyping = AvatarAnimations.isTypingActive(
            activeAnimations = activeAnimations,
            customTypingAnimationId = customTypingAnimationId,
        )
        val builtIn = AvatarAnimations.inferPostureState(
            activeAnimations = activeAnimations,
            customTypingAnimationId = customTypingAnimationId,
        )
        if (builtIn != null) {
            hysteresis.postureFallSinceMs = 0L
            hysteresis.wasFalling = builtIn.isFalling
            hysteresis.wasJumping = builtIn.isJumping
            return builtIn
        }

        val groundContact = evaluateGroundContact(collisionPlane, avatarWorldPos)
        val vz = if (velocity.z.isFinite()) velocity.z else 0f
        val az = if (acceleration.z.isFinite()) acceleration.z else 0f
        val hasMotionSignal = abs(vz) > 0.1f || abs(az) > 0.1f
        val hasCrouchInput = upInput < 0 && !isFlying && !isSeated && !isGroundSitting

        // If we have no physics data at all and no seated/flying override or crouch input,
        // preserve existing state (matching legacy custom-only packet behavior before object updates).
        if (groundContact == GroundContact.UNKNOWN && !hasMotionSignal && parentId == 0L &&
            !isFlying && !isSeated && !isGroundSitting && !hasCrouchInput
        ) {
            hysteresis.postureFallSinceMs = 0L
            return null
        }

        if (isFlying || isSeated || isGroundSitting || parentId != 0L) {
            hysteresis.postureFallSinceMs = 0L
            hysteresis.wasFalling = false
            hysteresis.wasJumping = false
            return AvatarAnimations.InferredPostureState(isTyping = isTyping)
        }

        val fallingRaw = groundContact != GroundContact.GROUNDED &&
            if (hysteresis.wasFalling) {
                vz <= LOCAL_FALL_EXIT_VELOCITY_MPS
            } else {
                vz <= LOCAL_FALL_ENTER_VELOCITY_MPS
            }
        val nextFalling = if (fallingRaw) {
            if (hysteresis.postureFallSinceMs == 0L) {
                hysteresis.postureFallSinceMs = nowMs
            }
            hysteresis.wasFalling || (nowMs - hysteresis.postureFallSinceMs >= FALL_DEBOUNCE_MS) ||
                vz <= FLIGHT_DROP_FALL_VELOCITY_MPS
        } else {
            hysteresis.postureFallSinceMs = 0L
            false
        }
        hysteresis.wasFalling = nextFalling

        val nextJumping = if (nextFalling || groundContact == GroundContact.GROUNDED) {
            false
        } else if (hysteresis.wasJumping) {
            vz > LOCAL_JUMP_EXIT_VELOCITY_MPS || (upInput > 0 && vz > 0f)
        } else {
            vz >= LOCAL_JUMP_ENTER_VELOCITY_MPS || (upInput > 0 && vz >= LOCAL_JUMP_INPUT_VELOCITY_MPS)
        }
        hysteresis.wasJumping = nextJumping

        val movingHorizontally = forwardInput != 0 || strafeInput != 0 ||
            (velocity.x.isFinite() && velocity.y.isFinite() && (velocity.x * velocity.x + velocity.y * velocity.y) > 0.25f * 0.25f)
        val canCrouch = !nextFalling && !nextJumping && upInput < 0
        val nextCrouchWalking = canCrouch && movingHorizontally
        val nextCrouching = canCrouch && !movingHorizontally

        return AvatarAnimations.InferredPostureState(
            isFalling = nextFalling,
            isJumping = nextJumping,
            isCrouching = nextCrouching,
            isCrouchWalking = nextCrouchWalking,
            isPreJumping = false,
            isLanding = false,
            isSoftLanding = false,
            isFlyingSlow = false,
            isTyping = isTyping,
        )
    }

    /**
     * Allocation-free remote avatar motion classifier for `SharedAvatarPoseCoordinator`.
     *
     * Priority:
     * 1. Built-in Second Life locomotion animation UUIDs (primary signal).
     * 2. Seated parent (`parentId != 0L`) -> [AvatarMotionPose.SIT].
     * 3. Physics fusion of [collisionPlane], [avatarWorldPos], [velocity], and [acceleration]
     *    with [dt]-based debounce hysteresis in [hysteresis].
     */
    fun classifyRemoteMotion(
        activeAnimations: List<UUID>,
        horizontalSpeedMps: Float,
        collisionPlane: Vec4?,
        avatarWorldPos: Vec3?,
        velocity: Vec3,
        acceleration: Vec3,
        parentId: Long,
        dt: Float,
        hysteresis: RemoteMotionHysteresis,
        isInitial: Boolean = false,
    ): AvatarMotionPose {
        val builtIn = AvatarAnimations.classifyBuiltInOrNull(activeAnimations, horizontalSpeedMps)
        if (builtIn != null) {
            val resolved = if (parentId != 0L && (builtIn == AvatarMotionPose.STAND || builtIn == AvatarMotionPose.WALK || builtIn == AvatarMotionPose.RUN)) {
                AvatarMotionPose.SIT
            } else {
                builtIn
            }
            hysteresis.initialized = true
            hysteresis.airborne = resolved == AvatarMotionPose.FLY ||
                resolved == AvatarMotionPose.HOVER ||
                resolved == AvatarMotionPose.FALL ||
                resolved == AvatarMotionPose.JUMP
            hysteresis.falling = resolved == AvatarMotionPose.FALL
            hysteresis.pendingAirborneSeconds = 0f
            hysteresis.pendingGroundedSeconds = 0f
            return resolved
        }

        if (parentId != 0L) {
            hysteresis.initialized = true
            hysteresis.airborne = false
            hysteresis.falling = false
            hysteresis.pendingAirborneSeconds = 0f
            hysteresis.pendingGroundedSeconds = 0f
            return AvatarMotionPose.SIT
        }

        val groundContact = evaluateGroundContact(collisionPlane, avatarWorldPos)
        val vz = if (velocity.z.isFinite()) velocity.z else 0f
        val az = if (acceleration.z.isFinite()) acceleration.z else 0f
        val safeDt = if (dt.isFinite() && dt > 0f) dt else 0f

        val rawAirborne = when (groundContact) {
            GroundContact.AIRBORNE -> true
            GroundContact.GROUNDED -> false
            GroundContact.UNKNOWN -> vz <= REMOTE_FALL_ENTER_VELOCITY_MPS
        }

        if (isInitial || !hysteresis.initialized) {
            hysteresis.initialized = true
            hysteresis.airborne = rawAirborne
            hysteresis.pendingAirborneSeconds = 0f
            hysteresis.pendingGroundedSeconds = 0f
        } else if (rawAirborne != hysteresis.airborne) {
            if (rawAirborne) {
                hysteresis.pendingAirborneSeconds += safeDt
                hysteresis.pendingGroundedSeconds = 0f
                if (hysteresis.pendingAirborneSeconds >= REMOTE_STATE_DEBOUNCE_SEC ||
                    vz <= REMOTE_FALL_ENTER_VELOCITY_MPS
                ) {
                    hysteresis.airborne = true
                    hysteresis.pendingAirborneSeconds = 0f
                }
            } else {
                hysteresis.pendingGroundedSeconds += safeDt
                hysteresis.pendingAirborneSeconds = 0f
                if (hysteresis.pendingGroundedSeconds >= REMOTE_STATE_DEBOUNCE_SEC) {
                    hysteresis.airborne = false
                    hysteresis.falling = false
                    hysteresis.pendingGroundedSeconds = 0f
                }
            }
        } else {
            hysteresis.pendingAirborneSeconds = 0f
            hysteresis.pendingGroundedSeconds = 0f
        }

        if (!hysteresis.airborne) {
            hysteresis.falling = false
            return when {
                horizontalSpeedMps > 3.6f -> AvatarMotionPose.RUN
                horizontalSpeedMps > 0.25f -> AvatarMotionPose.WALK
                else -> AvatarMotionPose.STAND
            }
        }

        // Airborne classification: FALL vs FLY vs HOVER.
        val isFallingNow = if (hysteresis.falling) {
            vz <= REMOTE_FALL_EXIT_VELOCITY_MPS
        } else {
            (vz <= REMOTE_FALL_ENTER_VELOCITY_MPS && abs(vz) >= horizontalSpeedMps * 0.5f) ||
                (az <= FLIGHT_DROP_GRAVITY_ACCEL_MPS2 && vz <= REMOTE_GRAVITY_FALL_VELOCITY_MPS)
        }
        hysteresis.falling = isFallingNow
        if (isFallingNow) {
            return AvatarMotionPose.FALL
        }

        return if (horizontalSpeedMps > REMOTE_FLY_HORIZONTAL_SPEED_MPS || abs(vz) > REMOTE_FLY_VERTICAL_SPEED_MPS) {
            AvatarMotionPose.FLY
        } else {
            AvatarMotionPose.HOVER
        }
    }
}
