package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HudMovementActionDispatcherTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun postureToggleFlipsStateAndFiresHapticWhenStanding() {
        var state = HudMovementActionState(isConnected = true, isSeated = false, isFlying = false, postureExpanded = false)
        var postureHaptics = 0
        val dispatcher = HudMovementActionDispatcher(
            stateProvider = { state },
            onSetPostureExpanded = { state = state.copy(postureExpanded = it) },
            onSitOnGround = { true },
            onStandUp = { true },
            onSetFlying = {},
            currentIsFlying = { state.isFlying },
            onPostureHaptic = { postureHaptics++ },
        )

        assertTrue(dispatcher.togglePosture())
        assertTrue(state.postureExpanded)
        assertEquals(1, postureHaptics)

        assertTrue(dispatcher.togglePosture())
        assertFalse(state.postureExpanded)
        assertEquals(2, postureHaptics)
    }

    @Test
    fun postureToggleBlockedWhenSeatedOrFlying() {
        var state = HudMovementActionState(isConnected = true, isSeated = true, isFlying = false, postureExpanded = false)
        var postureHaptics = 0
        var setCalls = 0
        val dispatcher = HudMovementActionDispatcher(
            stateProvider = { state },
            onSetPostureExpanded = {
                setCalls++
                state = state.copy(postureExpanded = it)
            },
            onSitOnGround = { true },
            onStandUp = { true },
            onSetFlying = {},
            currentIsFlying = { state.isFlying },
            onPostureHaptic = { postureHaptics++ },
        )

        assertFalse(state.postureEnabled)
        assertFalse(dispatcher.togglePosture())
        assertEquals(0, setCalls)
        assertEquals(0, postureHaptics)

        state = state.copy(isSeated = false, isFlying = true)
        assertFalse(state.postureEnabled)
        assertFalse(dispatcher.togglePosture())
        assertEquals(0, setCalls)
        assertEquals(0, postureHaptics)
    }

    @Test
    fun sitToggleSitsOnGroundWhenStandingAndStandsUpWhenSeated() {
        var state = HudMovementActionState(isConnected = true, isSeated = false)
        var sitCalls = 0
        var standCalls = 0
        val dispatcher = HudMovementActionDispatcher(
            stateProvider = { state },
            onSetPostureExpanded = {},
            onSitOnGround = {
                sitCalls++
                state = state.copy(isSeated = true, isGroundSitting = true)
                true
            },
            onStandUp = {
                standCalls++
                state = state.copy(isSeated = false, isGroundSitting = false)
                true
            },
            onSetFlying = {},
            currentIsFlying = { state.isFlying },
        )

        assertTrue(dispatcher.toggleSit())
        assertEquals(1, sitCalls)
        assertEquals(0, standCalls)
        assertTrue(state.isSeated)

        assertTrue(dispatcher.toggleSit())
        assertEquals(1, sitCalls)
        assertEquals(1, standCalls)
        assertFalse(state.isSeated)
    }

    @Test
    fun sitToggleBlockedByRlvaLocksAirborneAndDisconnectedState() {
        var state = HudMovementActionState(isConnected = true, isSeated = false, rlvaCanSitGround = false)
        var sitCalls = 0
        var standCalls = 0
        val dispatcher = HudMovementActionDispatcher(
            stateProvider = { state },
            onSetPostureExpanded = {},
            onSitOnGround = {
                sitCalls++
                true
            },
            onStandUp = {
                standCalls++
                true
            },
            onSetFlying = {},
            currentIsFlying = { state.isFlying },
        )

        // @sit=n while standing
        assertFalse(state.sitEnabled)
        assertTrue(state.sitRlvaLocked)
        assertFalse(dispatcher.toggleSit())

        // @unsit=n while seated
        state = HudMovementActionState(isConnected = true, isSeated = true, rlvaCanSitGround = true, rlvaCanUnsit = false)
        assertFalse(state.sitEnabled)
        assertTrue(state.sitRlvaLocked)
        assertFalse(dispatcher.toggleSit())

        // Airborne (falling / jumping / flying)
        state = HudMovementActionState(isConnected = true, isSeated = false, isFalling = true)
        assertFalse(state.sitEnabled)
        assertFalse(state.sitRlvaLocked)
        assertFalse(dispatcher.toggleSit())

        state = HudMovementActionState(isConnected = true, isSeated = false, isJumping = true)
        assertFalse(state.sitEnabled)
        assertFalse(dispatcher.toggleSit())

        state = HudMovementActionState(isConnected = true, isSeated = false, isLocomotionFlying = true)
        assertFalse(state.sitEnabled)
        assertFalse(dispatcher.toggleSit())

        // Disconnected
        state = HudMovementActionState(isConnected = false, isSeated = false)
        assertFalse(state.sitEnabled)
        assertFalse(dispatcher.toggleSit())

        assertEquals(0, sitCalls)
        assertEquals(0, standCalls)
    }

    @Test
    fun flyToggleEnablesAndLandsWithHapticsAndVerticalStepCancel() {
        var state = HudMovementActionState(isConnected = true, isSeated = false, isFlying = false)
        val hapticStates = mutableListOf<Boolean>()
        var cancelVerticalSteps = 0
        val dispatcher = HudMovementActionDispatcher(
            stateProvider = { state },
            onSetPostureExpanded = {},
            onSitOnGround = { true },
            onStandUp = { true },
            onSetFlying = { next -> state = state.copy(isFlying = next) },
            currentIsFlying = { state.isFlying },
            onFlyToggleHaptic = { hapticStates += it },
            onCancelVerticalStep = { cancelVerticalSteps++ },
        )

        // Take off
        assertTrue(dispatcher.toggleFly())
        assertTrue(state.isFlying)
        assertEquals(listOf(true), hapticStates)
        assertEquals(0, cancelVerticalSteps)

        // Land
        assertTrue(dispatcher.toggleFly())
        assertFalse(state.isFlying)
        assertEquals(listOf(true, false), hapticStates)
        assertEquals(1, cancelVerticalSteps)
    }

    @Test
    fun flyToggleBlockedWhileSeatedOrRlvaLockedWhenGroundedAndAllowsLandingMidFlight() {
        var state = HudMovementActionState(isConnected = true, isSeated = true, isFlying = false)
        var setFlyingCalls = 0
        val hapticStates = mutableListOf<Boolean>()
        var cancelVerticalSteps = 0
        val dispatcher = HudMovementActionDispatcher(
            stateProvider = { state },
            onSetPostureExpanded = {},
            onSitOnGround = { true },
            onStandUp = { true },
            onSetFlying = { next ->
                setFlyingCalls++
                state = state.copy(isFlying = next)
            },
            currentIsFlying = { state.isFlying },
            onFlyToggleHaptic = { hapticStates += it },
            onCancelVerticalStep = { cancelVerticalSteps++ },
        )

        // Seated blocks flight
        assertFalse(state.flyVisible)
        assertFalse(state.flyEnabled)
        assertFalse(dispatcher.toggleFly())
        assertEquals(0, setFlyingCalls)

        // @fly=n while grounded blocks takeoff
        state = HudMovementActionState(isConnected = true, isSeated = false, isFlying = false, rlvaCanFly = false)
        assertFalse(state.flyEnabled)
        assertTrue(state.flyRlvaLocked)
        assertFalse(dispatcher.toggleFly())
        assertEquals(0, setFlyingCalls)

        // @fly=n applied mid-flight still permits landing
        state = HudMovementActionState(isConnected = true, isSeated = false, isFlying = true, rlvaCanFly = false)
        assertTrue(state.flyEnabled)
        assertFalse(state.flyRlvaLocked)
        assertTrue(dispatcher.toggleFly())
        assertFalse(state.isFlying)
        assertEquals(1, setFlyingCalls)
        assertEquals(listOf(false), hapticStates)
        assertEquals(1, cancelVerticalSteps)
    }

    @Test
    fun flyToggleSkipsHapticAndLandingCleanupWhenFlightStateDidNotChange() {
        val state = HudMovementActionState(isConnected = true, isSeated = false, isFlying = false, parcelAllowsFly = false)
        var setFlyingCalls = 0
        val hapticStates = mutableListOf<Boolean>()
        var cancelVerticalSteps = 0
        val dispatcher = HudMovementActionDispatcher(
            stateProvider = { state },
            onSetPostureExpanded = {},
            onSitOnGround = { true },
            onStandUp = { true },
            onSetFlying = { setFlyingCalls++ }, // Simulates parcel rejecting flight
            currentIsFlying = { state.isFlying },
            onFlyToggleHaptic = { hapticStates += it },
            onCancelVerticalStep = { cancelVerticalSteps++ },
        )

        assertFalse(dispatcher.toggleFly())
        assertEquals(1, setFlyingCalls)
        assertTrue(hapticStates.isEmpty())
        assertEquals(0, cancelVerticalSteps)
    }
}
