package app.linkpoint.viewer.ui

import app.linkpoint.core.RegionBorderDirection
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.RegionBorderRiskLevel
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VehicleCockpitResolversTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun activatesOnlyWhenSeatedAndScriptControlsCaptured() {
        val driveMask = AgentControl.AT_POS or AgentControl.AT_NEG or AgentControl.TURN_LEFT or AgentControl.TURN_RIGHT
        val captured = ScriptControlState(capturedMask = driveMask, passOnMask = 0L)

        assertFalse(shouldActivateVehicleCockpit(isSeated = false, scriptControls = captured))
        assertFalse(shouldActivateVehicleCockpit(isSeated = true, scriptControls = ScriptControlState.NONE))
        assertTrue(shouldActivateVehicleCockpit(isSeated = true, scriptControls = captured))
        assertFalse(shouldActivateVehicleCockpit(isSeated = true, scriptControls = captured, preferStandardPad = true))
    }

    @Test
    fun resolvesCapturedMovementVerticalAndFireCapabilitiesWithoutBreakingExistingContracts() {
        val mask = AgentControl.AT_POS or AgentControl.TURN_LEFT or AgentControl.UP_POS or AgentControl.LBUTTON_DOWN
        val controls = ScriptControlState(capturedMask = mask, passOnMask = 0L)

        val caps = resolveVehicleCockpitCapabilities(isSeated = true, scriptControls = controls)
        assertTrue(caps.vehicleControlActive)
        assertTrue(caps.cockpitActive)
        assertTrue(caps.hasForwardReverseCapture)
        assertTrue(caps.hasSteeringCapture)
        assertTrue(caps.hasVerticalCapture)
        assertTrue(caps.hasFireCapture)

        // Existing contracts remain intact.
        assertTrue(shouldShowReleaseKeysChip(controls))
        assertTrue(shouldShowFireButton(isMouselook = false, scriptControls = controls))
        assertTrue(shouldShowVerticalButtons(isSeated = true, scriptControls = controls))
        assertTrue(shouldUseFlightVerticalLabels(isFlying = false, isSeated = true, scriptControls = controls))
    }

    @Test
    fun continuousLatchAndGearStepResolveForwardInputCorrectly() {
        val latchedForward = applyVehicleThrottleLatchToggle(VehicleCockpitControlState(), direction = 1)
        assertEquals(1, latchedForward.latchedThrottle)
        assertEquals(
            1,
            resolveEffectiveVehicleForwardInput(
                controlState = latchedForward,
                vehicleControlActive = true,
                manualForward = 0,
            ),
        )
        // Manual reverse overrides latched forward.
        assertEquals(
            -1,
            resolveEffectiveVehicleForwardInput(
                controlState = latchedForward,
                vehicleControlActive = true,
                manualForward = -1,
            ),
        )
        // Tapping the active forward latch again releases it.
        val toggledOff = applyVehicleThrottleLatchToggle(latchedForward, direction = 1)
        assertEquals(0, toggledOff.latchedThrottle)

        // Switching to gear-step clears sustained latch.
        val gearMode = applyVehicleThrottleModeChange(latchedForward, VehicleThrottleMode.GEAR_STEP)
        assertEquals(VehicleThrottleMode.GEAR_STEP, gearMode.throttleMode)
        assertEquals(0, gearMode.latchedThrottle)
        assertEquals(
            0,
            resolveEffectiveVehicleForwardInput(
                controlState = gearMode,
                vehicleControlActive = true,
                manualForward = 0,
            ),
        )
    }

    @Test
    fun resetClearsLatchedThrottleAndSteeringTrimOnStandReleaseOrCrossingFailure() {
        val activeControls = ScriptControlState(capturedMask = AgentControl.AT_POS)
        assertFalse(shouldResetVehicleCockpitState(isSeated = true, scriptControls = activeControls, regionCrossingFailed = false))
        assertTrue(shouldResetVehicleCockpitState(isSeated = false, scriptControls = activeControls, regionCrossingFailed = false))
        assertTrue(shouldResetVehicleCockpitState(isSeated = true, scriptControls = ScriptControlState.NONE, regionCrossingFailed = false))
        assertTrue(shouldResetVehicleCockpitState(isSeated = true, scriptControls = activeControls, regionCrossingFailed = true))

        val trimmed = applyVehicleSteeringTrimNudge(
            applyVehicleThrottleLatchToggle(VehicleCockpitControlState(preferStandardPad = true), 1),
            direction = 1,
        )
        assertEquals(1, trimmed.latchedThrottle)
        assertEquals(1, trimmed.steeringTrim)

        val reset = applyVehicleCockpitReset(trimmed, clearStandardPadPreference = true)
        assertEquals(0, reset.latchedThrottle)
        assertEquals(0, reset.steeringTrim)
        assertFalse(reset.preferStandardPad)
        assertFalse(reset.autoSlowTriggered)
    }

    @Test
    fun autoSlowReleasesLatchedForwardThrottleWhenBorderRiskExceedsSpeedThreshold() {
        val fastWarning = RegionBorderGuardState(
            riskLevel = RegionBorderRiskLevel.WARNING,
            nearestEdgeDistanceMeters = 14f,
            horizontalSpeedMps = 12.5f,
            approachingDirection = RegionBorderDirection.NORTH,
        )
        val latched = applyVehicleThrottleLatchToggle(VehicleCockpitControlState(autoSlowEnabled = true), 1)
        val slowed = applyVehicleAutoSlow(latched, fastWarning)
        assertEquals(0, slowed.latchedThrottle)
        assertTrue(slowed.autoSlowTriggered)

        // When auto-slow is disabled, latched throttle stays engaged.
        val disabled = applyVehicleThrottleLatchToggle(VehicleCockpitControlState(autoSlowEnabled = false), 1)
        val unchanged = applyVehicleAutoSlow(disabled, fastWarning)
        assertEquals(1, unchanged.latchedThrottle)
        assertFalse(unchanged.autoSlowTriggered)

        // Clearing back to safe region clears autoSlowTriggered flag.
        val cleared = applyVehicleAutoSlow(slowed, RegionBorderGuardState.SAFE)
        assertFalse(cleared.autoSlowTriggered)
    }

    @Test
    fun autoSlowReleasesLatchedReverseThrottleOnBorderWarningAndVoidRisk() {
        val fastWarning = RegionBorderGuardState(
            riskLevel = RegionBorderRiskLevel.WARNING,
            nearestEdgeDistanceMeters = 14f,
            horizontalSpeedMps = 12.5f,
            approachingDirection = RegionBorderDirection.SOUTH,
        )
        val latchedReverse = applyVehicleThrottleLatchToggle(VehicleCockpitControlState(autoSlowEnabled = true), -1)
        assertEquals(-1, latchedReverse.latchedThrottle)

        val slowed = applyVehicleAutoSlow(latchedReverse, fastWarning)
        assertEquals(0, slowed.latchedThrottle)
        assertTrue(slowed.autoSlowTriggered)

        // Critical void boundary releases latched reverse even below the speed threshold.
        val slowVoidCritical = RegionBorderGuardState(
            riskLevel = RegionBorderRiskLevel.CRITICAL,
            nearestEdgeDistanceMeters = 3f,
            horizontalSpeedMps = 2.0f,
            approachingDirection = RegionBorderDirection.WEST,
            isVoidBoundary = true,
        )
        val slowedAtVoid = applyVehicleAutoSlow(latchedReverse, slowVoidCritical)
        assertEquals(0, slowedAtVoid.latchedThrottle)
        assertTrue(slowedAtVoid.autoSlowTriggered)

        // When auto-slow is disabled, latched reverse throttle stays engaged.
        val disabledReverse = applyVehicleThrottleLatchToggle(VehicleCockpitControlState(autoSlowEnabled = false), -1)
        val unchangedDisabled = applyVehicleAutoSlow(disabledReverse, fastWarning)
        assertEquals(-1, unchangedDisabled.latchedThrottle)
        assertFalse(unchangedDisabled.autoSlowTriggered)

        // Unlatched state (e.g. manual reverse hold) is not modified by auto-slow.
        val unlatched = VehicleCockpitControlState(autoSlowEnabled = true, latchedThrottle = 0)
        val unchangedUnlatched = applyVehicleAutoSlow(unlatched, fastWarning)
        assertEquals(unlatched, unchangedUnlatched)

        // Clearing back to safe region clears autoSlowTriggered flag.
        val cleared = applyVehicleAutoSlow(slowed, RegionBorderGuardState.SAFE)
        assertFalse(cleared.autoSlowTriggered)
    }

    @Test
    fun bannerQueuePrioritizesRegionBorderGuardAboveNonSafetyBanners() {
        assertEquals(
            TopCenterBannerKind.REGION_BORDER_GUARD,
            WorldHudBannerQueue.selectHighestPriority(
                regionBorderGuardVisible = true,
                crowdDietActive = true,
                autopilotActive = true,
                cameraDecoupled = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.SAFE_ARRIVAL,
            WorldHudBannerQueue.selectHighestPriority(
                safeArrivalActive = true,
                regionBorderGuardVisible = true,
            ),
        )
        assertEquals("N", formatCompassCardinal(0))
        assertEquals("NE", formatCompassCardinal(45))
        assertEquals("E", formatCompassCardinal(90))
        assertEquals("SW", formatCompassCardinal(225))
        assertNull(formatCompassCardinal(null))
    }
}
