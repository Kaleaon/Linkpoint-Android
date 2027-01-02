package app.linkpoint.viewer.ui

import app.linkpoint.core.RegionBorderDirection
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.RegionBorderRiskLevel
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.CameraMode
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
    fun dutyCycledSteeringTrimEmitsDeterministicPulsesAcrossAllTrimLevels() {
        val slots = listOf(0L, 96L, 192L, 288L, 384L)

        // Trim 0 emits no turn pulses.
        assertEquals(
            listOf(0, 0, 0, 0, 0),
            slots.map { elapsed ->
                resolveVehicleSteeringTrimPulse(
                    controlState = VehicleCockpitControlState(steeringTrim = 0),
                    vehicleControlActive = true,
                    elapsedMs = elapsed,
                )
            },
        )

        // Positive trim levels (L1..L3) emit 1/4, 2/4, and 3/4 duty-cycled +1 pulses aligned to 96ms slots.
        assertEquals(
            listOf(1, 0, 0, 0, 1),
            slots.map { elapsed ->
                resolveVehicleSteeringTrimPulse(
                    controlState = VehicleCockpitControlState(steeringTrim = 1),
                    vehicleControlActive = true,
                    elapsedMs = elapsed,
                )
            },
        )
        assertEquals(
            listOf(1, 1, 0, 0, 1),
            slots.map { elapsed ->
                resolveVehicleSteeringTrimPulse(
                    controlState = VehicleCockpitControlState(steeringTrim = 2),
                    vehicleControlActive = true,
                    elapsedMs = elapsed,
                )
            },
        )
        assertEquals(
            listOf(1, 1, 1, 0, 1),
            slots.map { elapsed ->
                resolveVehicleSteeringTrimPulse(
                    controlState = VehicleCockpitControlState(steeringTrim = 3),
                    vehicleControlActive = true,
                    elapsedMs = elapsed,
                )
            },
        )

        // Negative trim levels (R1..R3) emit 1/4, 2/4, and 3/4 duty-cycled -1 pulses aligned to 96ms slots.
        assertEquals(
            listOf(-1, 0, 0, 0, -1),
            slots.map { elapsed ->
                resolveVehicleSteeringTrimPulse(
                    controlState = VehicleCockpitControlState(steeringTrim = -1),
                    vehicleControlActive = true,
                    elapsedMs = elapsed,
                )
            },
        )
        assertEquals(
            listOf(-1, -1, 0, 0, -1),
            slots.map { elapsed ->
                resolveVehicleSteeringTrimPulse(
                    controlState = VehicleCockpitControlState(steeringTrim = -2),
                    vehicleControlActive = true,
                    elapsedMs = elapsed,
                )
            },
        )
        assertEquals(
            listOf(-1, -1, -1, 0, -1),
            slots.map { elapsed ->
                resolveVehicleSteeringTrimPulse(
                    controlState = VehicleCockpitControlState(steeringTrim = -3),
                    vehicleControlActive = true,
                    elapsedMs = elapsed,
                )
            },
        )

        // Negative elapsedMs safely clamps to slot 0.
        assertEquals(
            1,
            resolveVehicleSteeringTrimPulse(
                controlState = VehicleCockpitControlState(steeringTrim = 1),
                vehicleControlActive = true,
                elapsedMs = -50L,
            ),
        )
    }

    @Test
    fun effectiveVehicleTurnPrioritizesManualSteeringAndSuppressesTrimWhenInactive() {
        val trimLeft = VehicleCockpitControlState(steeringTrim = 2)

        // Active trim emits during ON slot when manualTurn == 0.
        assertEquals(
            1,
            resolveEffectiveVehicleTurnInput(
                controlState = trimLeft,
                vehicleControlActive = true,
                manualTurn = 0,
                elapsedMs = 0L,
            ),
        )

        // Manual right steering overrides active left trim on every tick.
        assertEquals(
            -1,
            resolveEffectiveVehicleTurnInput(
                controlState = trimLeft,
                vehicleControlActive = true,
                manualTurn = -1,
                elapsedMs = 0L,
            ),
        )

        // Manual steering still works during trim OFF slots.
        assertEquals(
            1,
            resolveEffectiveVehicleTurnInput(
                controlState = trimLeft,
                vehicleControlActive = true,
                manualTurn = 1,
                elapsedMs = 288L,
            ),
        )

        // Trim is inactive when vehicleControlActive is false or preferStandardPad is true.
        assertEquals(
            0,
            resolveEffectiveVehicleTurnInput(
                controlState = trimLeft,
                vehicleControlActive = false,
                manualTurn = 0,
                elapsedMs = 0L,
            ),
        )
        assertEquals(
            0,
            resolveEffectiveVehicleTurnInput(
                controlState = trimLeft.copy(preferStandardPad = true),
                vehicleControlActive = true,
                manualTurn = 0,
                elapsedMs = 0L,
            ),
        )
    }

    @Test
    fun mouselookCockpitSteeringPreservesHoldAndTapTurnAndOverridesTrim() {
        val trimLeft = VehicleCockpitControlState(steeringTrim = 2)

        // Held left and right cockpit steering stay on turn with zero strafe in Mouselook.
        val holdLeft = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 1,
            stepStrafe = 0,
            stepTurn = 0,
            dpadStrafeActive = false,
            preserveTurnInMouselook = true,
        )
        assertEquals(0, holdLeft.strafe)
        assertEquals(1, holdLeft.turn)
        assertEquals(1f, holdLeft.activeTurnRate, 1e-5f)
        assertEquals(0, holdLeft.stepTurn)

        val holdRight = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = -1,
            stepStrafe = 0,
            stepTurn = 0,
            dpadStrafeActive = false,
            preserveTurnInMouselook = true,
        )
        assertEquals(0, holdRight.strafe)
        assertEquals(-1, holdRight.turn)
        assertEquals(-1f, holdRight.activeTurnRate, 1e-5f)
        assertEquals(0, holdRight.stepTurn)

        // Tap steering pulses stay on turn and stepTurn with zero strafe in Mouselook.
        val tapLeft = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = 1,
            dpadStrafeActive = false,
            preserveTurnInMouselook = true,
        )
        assertEquals(0, tapLeft.strafe)
        assertEquals(1, tapLeft.turn)
        assertEquals(1, tapLeft.stepTurn)
        assertEquals(0f, tapLeft.activeTurnRate, 1e-5f)

        val tapRight = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = -1,
            dpadStrafeActive = false,
            preserveTurnInMouselook = true,
        )
        assertEquals(0, tapRight.strafe)
        assertEquals(-1, tapRight.turn)
        assertEquals(-1, tapRight.stepTurn)
        assertEquals(0f, tapRight.activeTurnRate, 1e-5f)

        // Non-zero manualTurn from both hold and tap overrides active opposite steeringTrim on ON slots.
        assertEquals(
            -1,
            resolveEffectiveVehicleTurnInput(
                controlState = trimLeft,
                vehicleControlActive = true,
                manualTurn = holdRight.turn,
                elapsedMs = 0L,
            ),
        )
        assertEquals(
            -1,
            resolveEffectiveVehicleTurnInput(
                controlState = trimLeft,
                vehicleControlActive = true,
                manualTurn = tapRight.turn,
                elapsedMs = 0L,
            ),
        )

        // Script yaw blocks still suppress local yaw rotation even when cockpit turn is preserved.
        val yawBlocked = ScriptControlState(
            capturedMask = AgentControl.YAW_POS or AgentControl.YAW_NEG,
            passOnMask = 0L,
        )
        assertEquals(0f, resolveLocalTurnRate(holdLeft.activeTurnRate, yawBlocked), 1e-5f)
        assertEquals(0f, resolveLocalTurnRate(holdRight.activeTurnRate, yawBlocked), 1e-5f)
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
