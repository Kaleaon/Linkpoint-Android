package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.sqrt

class PhysicsLocomotionResolverTest {

    private val customAoUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val builtInFlyUuid = UUID.fromString("aec4610c-757f-bc4e-c092-c6e9caf18daf")
    private val builtInStandUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")

    private fun flatGroundPlane(groundZ: Float): Vec4 = Vec4(0f, 0f, 1f, -groundZ)

    @Test
    fun evaluateGroundContactMatchesAnimConstraintsSafetyRules() {
        val pos = Vec3(128f, 128f, 21.0f)

        assertEquals(
            PhysicsLocomotionResolver.GroundContact.GROUNDED,
            PhysicsLocomotionResolver.evaluateGroundContact(flatGroundPlane(20.0f), pos),
        )

        // Sloped walkable plane (nz >= 0.2).
        val nx = 0.5f
        val nz = sqrt(1f - nx * nx)
        val d = -(nx * 128f + nz * 20.0f)
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.GROUNDED,
            PhysicsLocomotionResolver.evaluateGroundContact(Vec4(nx, 0f, nz, d), pos),
        )

        // Zero collision plane (simulator airborne indicator).
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.AIRBORNE,
            PhysicsLocomotionResolver.evaluateGroundContact(Vec4.ZERO, pos),
        )

        // Vertical wall normal (nz < 0.2).
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.AIRBORNE,
            PhysicsLocomotionResolver.evaluateGroundContact(Vec4(1f, 0f, 0.1f, -128f), pos),
        )

        // Ground plane beyond MAX_GROUND_PLANE_DISTANCE (3.0m).
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.AIRBORNE,
            PhysicsLocomotionResolver.evaluateGroundContact(flatGroundPlane(15.0f), pos),
        )

        // Null or non-finite values return UNKNOWN.
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            PhysicsLocomotionResolver.evaluateGroundContact(null, pos),
        )
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            PhysicsLocomotionResolver.evaluateGroundContact(Vec4(Float.NaN, 0f, 1f, -20f), pos),
        )
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            PhysicsLocomotionResolver.evaluateGroundContact(flatGroundPlane(20.0f), Vec3(128f, Float.POSITIVE_INFINITY, 21f)),
        )
    }

    @Test
    fun resolveLocalFlightDebouncesGroundContactAndIgnoresBriefTerrainBumps() {
        val hysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()
        val pos = Vec3(128f, 128f, 21.0f)
        val ground = flatGroundPlane(20.0f)

        // Initial touch at t=1000ms does not clear flight yet.
        assertNull(
            PhysicsLocomotionResolver.resolveLocalFlight(
                activeAnimations = listOf(customAoUuid),
                collisionPlane = ground,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 0L,
                parcelAllowsFly = true,
                currentlyFlying = true,
                pendingFlyState = null,
                pendingFlyExpired = false,
                nowMs = 1_000L,
                hysteresis = hysteresis,
            ),
        )

        // Brief bump ends at t=1150ms (airborne again) -> timer resets.
        assertNull(
            PhysicsLocomotionResolver.resolveLocalFlight(
                activeAnimations = listOf(customAoUuid),
                collisionPlane = Vec4.ZERO,
                avatarWorldPos = Vec3(128f, 128f, 23.0f),
                velocity = Vec3(0f, 0f, 1.0f),
                acceleration = Vec3.ZERO,
                parentId = 0L,
                parcelAllowsFly = true,
                currentlyFlying = true,
                pendingFlyState = null,
                pendingFlyExpired = false,
                nowMs = 1_150L,
                hysteresis = hysteresis,
            ),
        )

        // Real landing starts at t=2000ms, still within debounce at t=2100ms, clears at t=2300ms.
        assertNull(
            PhysicsLocomotionResolver.resolveLocalFlight(
                activeAnimations = listOf(customAoUuid),
                collisionPlane = ground,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 0L,
                parcelAllowsFly = true,
                currentlyFlying = true,
                pendingFlyState = null,
                pendingFlyExpired = false,
                nowMs = 2_000L,
                hysteresis = hysteresis,
            ),
        )
        assertNull(
            PhysicsLocomotionResolver.resolveLocalFlight(
                activeAnimations = listOf(customAoUuid),
                collisionPlane = ground,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 0L,
                parcelAllowsFly = true,
                currentlyFlying = true,
                pendingFlyState = null,
                pendingFlyExpired = false,
                nowMs = 2_100L,
                hysteresis = hysteresis,
            ),
        )
        val landed = PhysicsLocomotionResolver.resolveLocalFlight(
            activeAnimations = listOf(customAoUuid),
            collisionPlane = ground,
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 0L,
            parcelAllowsFly = true,
            currentlyFlying = true,
            pendingFlyState = null,
            pendingFlyExpired = false,
            nowMs = 2_300L,
            hysteresis = hysteresis,
        )
        assertNotNull(landed)
        assertFalse(landed!!.simFlying)
        assertFalse(landed.fromBuiltInAnimation)
    }

    @Test
    fun resolveLocalFlightRespectsPendingFlyGraceUntilSustainedGroundDebounce() {
        val hysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()
        val pos = Vec3(128f, 128f, 21.0f)
        val ground = flatGroundPlane(20.0f)

        // At t=1000ms and t=1300ms (< PENDING_FLY_GROUND_DEBOUNCE_MS = 500ms), pendingFlyState=true is preserved.
        assertNull(
            PhysicsLocomotionResolver.resolveLocalFlight(
                activeAnimations = listOf(customAoUuid),
                collisionPlane = ground,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 0L,
                parcelAllowsFly = true,
                currentlyFlying = true,
                pendingFlyState = true,
                pendingFlyExpired = false,
                nowMs = 1_000L,
                hysteresis = hysteresis,
            ),
        )
        assertNull(
            PhysicsLocomotionResolver.resolveLocalFlight(
                activeAnimations = listOf(customAoUuid),
                collisionPlane = ground,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 0L,
                parcelAllowsFly = true,
                currentlyFlying = true,
                pendingFlyState = true,
                pendingFlyExpired = false,
                nowMs = 1_300L,
                hysteresis = hysteresis,
            ),
        )

        // Once sustained past PENDING_FLY_GROUND_DEBOUNCE_MS (t=1550ms), clears flight with bypassPendingGrace=true.
        val resolved = PhysicsLocomotionResolver.resolveLocalFlight(
            activeAnimations = listOf(customAoUuid),
            collisionPlane = ground,
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 0L,
            parcelAllowsFly = true,
            currentlyFlying = true,
            pendingFlyState = true,
            pendingFlyExpired = false,
            nowMs = 1_550L,
            hysteresis = hysteresis,
        )
        assertNotNull(resolved)
        assertFalse(resolved!!.simFlying)
        assertTrue(resolved.bypassPendingGrace)
    }

    @Test
    fun resolveLocalFlightPrioritizesBuiltInAnimationsOverPhysics() {
        val hysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()
        val pos = Vec3(128f, 128f, 21.0f)
        val ground = flatGroundPlane(20.0f)

        val resolved = PhysicsLocomotionResolver.resolveLocalFlight(
            activeAnimations = listOf(builtInFlyUuid, customAoUuid),
            collisionPlane = ground,
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 0L,
            parcelAllowsFly = false,
            currentlyFlying = true,
            pendingFlyState = null,
            pendingFlyExpired = false,
            nowMs = 5_000L,
            hysteresis = hysteresis,
        )
        assertNotNull(resolved)
        assertTrue(resolved!!.simFlying)
        assertTrue(resolved.fromBuiltInAnimation)
    }

    @Test
    fun flightAndPostureDebouncesRemainIndependentAcrossInterleavedTicks() {
        val hysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()
        val pos = Vec3(128f, 128f, 40f)
        val velocity = Vec3(0f, 0f, -2.5f)
        val acceleration = Vec3(0f, 0f, -5f)

        fun flight(nowMs: Long, flying: Boolean) = PhysicsLocomotionResolver.resolveLocalFlight(
            activeAnimations = listOf(customAoUuid),
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = pos,
            velocity = velocity,
            acceleration = acceleration,
            parentId = 0L,
            parcelAllowsFly = !flying,
            currentlyFlying = flying,
            pendingFlyState = null,
            pendingFlyExpired = false,
            nowMs = nowMs,
            hysteresis = hysteresis,
        )

        fun posture(nowMs: Long, flying: Boolean) = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = pos,
            velocity = velocity,
            acceleration = acceleration,
            parentId = 0L,
            isFlying = flying,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = nowMs,
            hysteresis = hysteresis,
        )

        // followOwnAvatar reconciles flight before posture every tick. Moderate
        // falling requires debounce and must not be reset by the non-flying path.
        val start = 1_000L
        val debounce = PhysicsLocomotionResolver.FALL_DEBOUNCE_MS
        assertNull(flight(start, flying = false))
        assertFalse(posture(start, flying = false)!!.isFalling)
        assertNull(flight(start + debounce - 1L, flying = false))
        assertFalse(posture(start + debounce - 1L, flying = false)!!.isFalling)
        assertNull(flight(start + debounce, flying = false))
        assertTrue(posture(start + debounce, flying = false)!!.isFalling)

        // Conversely a suppressed flying posture must not reset the flight-drop
        // debounce when the simulator drops flight in a no-fly parcel.
        hysteresis.reset()
        val next = 2_000L
        assertNull(flight(next, flying = true))
        assertFalse(posture(next, flying = true)!!.isFalling)
        assertNull(flight(next + debounce - 1L, flying = true))
        assertFalse(posture(next + debounce - 1L, flying = true)!!.isFalling)
        val resolution = flight(next + debounce, flying = true)
        assertNotNull(resolution)
        assertFalse(resolution!!.simFlying)
    }

    @Test
    fun resolveLocalPostureDerivesFallJumpAndCrouchAndClearsStaleFlags() {
        val hysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()
        val pos = Vec3(128f, 128f, 21.0f)

        // Falling when airborne with strong downward velocity.
        val fall = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = Vec3(128f, 128f, 40f),
            velocity = Vec3(0f, 0f, -4.5f),
            acceleration = Vec3(0f, 0f, -9.8f),
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 1_000L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isFalling = true), fall)

        // Grounded with crouch input -> isCrouching (and clears isFalling).
        val crouch = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = null,
            collisionPlane = flatGroundPlane(20.0f),
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = -1,
            nowMs = 1_500L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isCrouching = true), crouch)

        // Grounded with crouch + forward input -> isCrouchWalking.
        val crouchWalk = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = null,
            collisionPlane = flatGroundPlane(20.0f),
            avatarWorldPos = pos,
            velocity = Vec3(1.2f, 0f, 0f),
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 1,
            strafeInput = 0,
            upInput = -1,
            nowMs = 1_600L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isCrouchWalking = true), crouchWalk)

        // Airborne upward velocity -> isJumping.
        val jump = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = Vec3(128f, 128f, 22.5f),
            velocity = Vec3(0f, 0f, 3.0f),
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 1,
            nowMs = 1_700L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isJumping = true), jump)

        // Grounded with no inputs -> all posture flags cleared.
        val cleared = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = null,
            collisionPlane = flatGroundPlane(20.0f),
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 2_000L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(), cleared)
    }

    @Test
    fun resolveLocalPosturePreservesPhysicsPostureAndHysteresisWhileTypingWithCustomAo() {
        val hysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()
        val customTypingUuid = UUID.randomUUID()
        val pos = Vec3(128f, 128f, 21.0f)
        val airbornePos = Vec3(128f, 128f, 40.0f)
        val debounce = PhysicsLocomotionResolver.FALL_DEBOUNCE_MS

        // Moderate falling starts before typing; typing mid-debounce must not reset postureFallSinceMs.
        val fallStart = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = airbornePos,
            velocity = Vec3(0f, 0f, -2.0f),
            acceleration = Vec3(0f, 0f, -9.8f),
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 1_000L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isFalling = false, isTyping = false), fallStart)

        val fallMidDebounceTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, AvatarAnimations.TYPE_ANIM_ID),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = airbornePos,
            velocity = Vec3(0f, 0f, -2.0f),
            acceleration = Vec3(0f, 0f, -9.8f),
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 1_000L + debounce - 1L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isFalling = false, isTyping = true), fallMidDebounceTyping)

        val fallConfirmedTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, AvatarAnimations.TYPE_ANIM_ID),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = airbornePos,
            velocity = Vec3(0f, 0f, -2.0f),
            acceleration = Vec3(0f, 0f, -9.8f),
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 1_000L + debounce,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isFalling = true, isTyping = true), fallConfirmedTyping)

        // Custom typing override UUID also preserves falling state and sets isTyping = true.
        val fallCustomTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, customTypingUuid),
            customTypingAnimationId = customTypingUuid,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = airbornePos,
            velocity = Vec3(0f, 0f, -4.5f),
            acceleration = Vec3(0f, 0f, -9.8f),
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 2_000L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isFalling = true, isTyping = true), fallCustomTyping)

        // Jumping while typing with custom AO.
        val jumpTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, AvatarAnimations.TYPE_ANIM_ID),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = Vec3(128f, 128f, 22.5f),
            velocity = Vec3(0f, 0f, 3.0f),
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 1,
            nowMs = 2_200L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isJumping = true, isTyping = true), jumpTyping)

        // Crouching and crouch-walking while typing with custom AO.
        val crouchTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, AvatarAnimations.TYPE_ANIM_ID),
            customTypingAnimationId = null,
            collisionPlane = flatGroundPlane(20.0f),
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = -1,
            nowMs = 2_400L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isCrouching = true, isTyping = true), crouchTyping)

        val crouchWalkCustomTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, customTypingUuid),
            customTypingAnimationId = customTypingUuid,
            collisionPlane = flatGroundPlane(20.0f),
            avatarWorldPos = pos,
            velocity = Vec3(1.2f, 0f, 0f),
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 1,
            strafeInput = 0,
            upInput = -1,
            nowMs = 2_500L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isCrouchWalking = true, isTyping = true), crouchWalkCustomTyping)

        // Seated and flying branches preserve isTyping when active and clear it when typing stops.
        val flyingTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, AvatarAnimations.TYPE_ANIM_ID),
            customTypingAnimationId = null,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = airbornePos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 0L,
            isFlying = true,
            isSeated = false,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 2_600L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isTyping = true), flyingTyping)

        val seatedTyping = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid, customTypingUuid),
            customTypingAnimationId = customTypingUuid,
            collisionPlane = flatGroundPlane(20.0f),
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 77L,
            isFlying = false,
            isSeated = true,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 2_700L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isTyping = true), seatedTyping)

        val seatedTypingStopped = PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = listOf(customAoUuid),
            customTypingAnimationId = customTypingUuid,
            collisionPlane = flatGroundPlane(20.0f),
            avatarWorldPos = pos,
            velocity = Vec3.ZERO,
            acceleration = Vec3.ZERO,
            parentId = 77L,
            isFlying = false,
            isSeated = true,
            isGroundSitting = false,
            forwardInput = 0,
            strafeInput = 0,
            upInput = 0,
            nowMs = 2_800L,
            hysteresis = hysteresis,
        )
        assertEquals(AvatarAnimations.InferredPostureState(isTyping = false), seatedTypingStopped)
    }

    @Test
    fun classifyRemoteMotionInfersFlyHoverFallAndGroundedForCustomAoAndPreservesBuiltIns() {
        val pos = Vec3(128f, 128f, 40f)

        // Custom AO flying forward with zero collision plane -> FLY.
        val flyHyst = PhysicsLocomotionResolver.RemoteMotionHysteresis()
        assertEquals(
            AvatarMotionPose.FLY,
            PhysicsLocomotionResolver.classifyRemoteMotion(
                activeAnimations = listOf(customAoUuid),
                horizontalSpeedMps = 6.0f,
                collisionPlane = Vec4.ZERO,
                avatarWorldPos = pos,
                velocity = Vec3(6.0f, 0f, 0f),
                acceleration = Vec3.ZERO,
                parentId = 0L,
                dt = 0f,
                hysteresis = flyHyst,
                isInitial = true,
            ),
        )

        // Custom AO hovering in place with zero collision plane -> HOVER.
        val hoverHyst = PhysicsLocomotionResolver.RemoteMotionHysteresis()
        assertEquals(
            AvatarMotionPose.HOVER,
            PhysicsLocomotionResolver.classifyRemoteMotion(
                activeAnimations = listOf(customAoUuid),
                horizontalSpeedMps = 0f,
                collisionPlane = Vec4.ZERO,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 0L,
                dt = 0f,
                hysteresis = hoverHyst,
                isInitial = true,
            ),
        )

        // Custom AO falling with strong negative vertical velocity -> FALL.
        val fallHyst = PhysicsLocomotionResolver.RemoteMotionHysteresis()
        assertEquals(
            AvatarMotionPose.FALL,
            PhysicsLocomotionResolver.classifyRemoteMotion(
                activeAnimations = listOf(customAoUuid),
                horizontalSpeedMps = 0.2f,
                collisionPlane = Vec4.ZERO,
                avatarWorldPos = pos,
                velocity = Vec3(0.2f, 0f, -5.0f),
                acceleration = Vec3(0f, 0f, -9.8f),
                parentId = 0L,
                dt = 0f,
                hysteresis = fallHyst,
                isInitial = true,
            ),
        )

        // Built-in STAND overrides zero collisionPlane -> STAND.
        val builtInHyst = PhysicsLocomotionResolver.RemoteMotionHysteresis()
        assertEquals(
            AvatarMotionPose.STAND,
            PhysicsLocomotionResolver.classifyRemoteMotion(
                activeAnimations = listOf(builtInStandUuid),
                horizontalSpeedMps = 0f,
                collisionPlane = Vec4.ZERO,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 0L,
                dt = 0f,
                hysteresis = builtInHyst,
                isInitial = true,
            ),
        )

        // Seated parentId != 0 with custom AO -> SIT.
        val sitHyst = PhysicsLocomotionResolver.RemoteMotionHysteresis()
        assertEquals(
            AvatarMotionPose.SIT,
            PhysicsLocomotionResolver.classifyRemoteMotion(
                activeAnimations = listOf(customAoUuid),
                horizontalSpeedMps = 0f,
                collisionPlane = Vec4.ZERO,
                avatarWorldPos = pos,
                velocity = Vec3.ZERO,
                acceleration = Vec3.ZERO,
                parentId = 99L,
                dt = 0f,
                hysteresis = sitHyst,
                isInitial = true,
            ),
        )
    }
}
