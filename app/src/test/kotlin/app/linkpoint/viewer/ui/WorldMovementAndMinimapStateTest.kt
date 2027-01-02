package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.core.scene.PhysicsLocomotionResolver
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

class WorldMovementAndMinimapStateTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun decoupledTurningIntegratesFullTurnSpeedAcross16msTicks() {
        val worldInput = loadPackage("viewer-host", "app.linkpoint.viewer.input")
        assertTrue("val turnSpeedRadPerSec: Float = 2.1f" in worldInput)
        val turnSpeed = 2.1f
        val accumulator = DecoupledYawAccumulator(0f)
        var sessionBodyYaw = 0f
        var lastDispatchedYaw = 0f
        var moveRefreshAccumMs = 0L
        var lastTurn = 0
        var dispatchCount = 0

        // Simulate 7 x 16ms ticks: tick 1 dispatches on stateChanged (resetting moveRefreshAccumMs to 0),
        // ticks 2..6 accumulate yaw without dispatching, and tick 7 (6 * 16ms = 96ms later) dispatches.
        for (tick in 1..7) {
            val dt = 0.016f
            val decoupledYaw = accumulator.step(
                sessionBodyYaw = sessionBodyYaw,
                coupled = false,
                activeTurnRate = 1f,
                turnSpeedRadPerSec = turnSpeed,
                dt = dt,
                decoupledTurnActive = true,
            )
            moveRefreshAccumMs += 16L
            val stateChanged = 1 != lastTurn
            val step = CameraRig.resolveMovementStep(
                mode = CameraMode.FOCUS,
                cameraYaw = 0f,
                lockedYawOffset = 0f,
                currentAvatarYaw = decoupledYaw,
                lastDispatchedAvatarYaw = lastDispatchedYaw,
                hasMovementInput = true,
                explicitTurn = 1,
                stateChanged = stateChanged,
                moveRefreshDue = moveRefreshAccumMs >= 96L,
                autoPilotIdle = true,
                cameraTurnPulseActive = false,
            )
            if (step.shouldDispatch) {
                dispatchCount++
                moveRefreshAccumMs = 0L
                lastTurn = 1
                lastDispatchedYaw = step.avatarYaw
                sessionBodyYaw = step.avatarYaw
                accumulator.onDispatched(step.avatarYaw)
            }
        }

        // Tick 1 dispatches on stateChanged, tick 7 dispatches on 96ms refresh (total 2 dispatches, not 7).
        // Accumulated yaw equals full 7 * 0.016s * turnSpeedRadPerSec (~0.2352 rad), not 1/6th.
        val expectedYaw = 7 * 0.016f * turnSpeed
        assertEquals(2, dispatchCount)
        assertEquals(expectedYaw, accumulator.yaw, 1e-4f)
        assertEquals(expectedYaw, sessionBodyYaw, 1e-4f)
    }

    @Test
    fun decoupledYawResyncsWhenIdleOrOnExternalHeadingChange() {
        val accumulator = DecoupledYawAccumulator(0.2f)
        accumulator.step(
            sessionBodyYaw = 0.2f,
            coupled = false,
            activeTurnRate = 1f,
            turnSpeedRadPerSec = 2.1f,
            dt = 0.016f,
            decoupledTurnActive = true,
        )
        assertTrue(accumulator.yaw > 0.23f)

        // External heading update (e.g. autopilot or teleport) resyncs immediately.
        val resynced = accumulator.step(
            sessionBodyYaw = 1.5f,
            coupled = false,
            activeTurnRate = 1f,
            turnSpeedRadPerSec = 2.1f,
            dt = 0.016f,
            decoupledTurnActive = true,
        )
        assertEquals(1.5f, resynced, 1e-5f)

        // When no decoupled turn is active and no unflushed delta exists, tracks session heading.
        val idleSynced = accumulator.step(
            sessionBodyYaw = -0.8f,
            coupled = false,
            activeTurnRate = 0f,
            turnSpeedRadPerSec = 2.1f,
            dt = 0.016f,
            decoupledTurnActive = false,
        )
        assertEquals(-0.8f, idleSynced, 1e-5f)
    }

    @Test
    fun pulseTurnStepAccumulatesDecoupledDeltaWhilePreservingForwardMovement() {
        val accumulator = DecoupledYawAccumulator(0.5f)
        val pulsedYaw = accumulator.applyPulse(deltaYaw = 0.28f, sessionBodyYaw = 0.5f)
        assertEquals(0.78f, pulsedYaw, 1e-5f)

        // Next movement loop tick sees active forward=1 + stepTurn=1 -> dispatches updated yaw without zeroing forward.
        val steppedYaw = accumulator.step(
            sessionBodyYaw = 0.5f,
            coupled = false,
            activeTurnRate = 0f,
            turnSpeedRadPerSec = 2.1f,
            dt = 0.016f,
            decoupledTurnActive = true,
        )
        assertEquals(0.78f, steppedYaw, 1e-5f)

        val step = CameraRig.resolveMovementStep(
            mode = CameraMode.FOCUS,
            cameraYaw = 0f,
            lockedYawOffset = 0f,
            currentAvatarYaw = steppedYaw,
            lastDispatchedAvatarYaw = 0.5f,
            hasMovementInput = true,
            explicitTurn = 1,
            stateChanged = true,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertTrue(step.shouldDispatch)
        assertEquals(0.78f, step.avatarYaw, 1e-5f)
        assertEquals(1, step.effectiveTurn)

        // Guardrail: WorldScreen.pulseTurnStep must not call host.session.setMovement with zeroed movement.
        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        val fnStart = worldScreen.indexOf("fun WorldScreenState.pulseTurnStep(")
        val fnEnd = worldScreen.indexOf("fun WorldScreenState.pulseVerticalStep(", fnStart)
        assertTrue(fnStart > 0 && fnEnd > fnStart)
        val pulseTurnBody = worldScreen.substring(fnStart, fnEnd)
        assertTrue("pulseTurnStep must apply decoupled delta via decoupledYawState", "decoupledYawState.applyPulse(" in pulseTurnBody)
        assertFalse("pulseTurnStep must not zero movement via host.session.setMovement", "host.session.setMovement(" in pulseTurnBody)
    }

    @Test
    fun analogTurnThresholdMatchesActiveTurnRate() {
        assertEquals(0.01f, ANALOG_TURN_THRESHOLD, 1e-6f)
        assertEquals(1, analogTurnDirection(0.05f))
        assertEquals(-1, analogTurnDirection(-0.05f))
        assertEquals(1, analogTurnDirection(0.02f))
        assertEquals(-1, analogTurnDirection(-0.02f))
        assertEquals(0, analogTurnDirection(0.005f))
        assertEquals(0, analogTurnDirection(-0.005f))
        assertEquals(0, analogTurnDirection(0f))
    }

    @Test
    fun viewerHostObservesAutoPilotToClearWaypointAndPreservesNullableZ() {
        val viewerHost = loadPackage("viewer-host", "app.linkpoint.viewer")
        assertTrue(
            "ViewerHost must collect session.autoPilot to clear activeWaypoint on Idle",
            "session.autoPilot.collect" in viewerHost,
        )
        assertTrue(
            "ViewerHost must clear activeWaypoint when AutoPilotState.Idle",
            "ap is AutoPilotState.Idle && miniMapState.value.activeWaypoint != null" in viewerHost,
        )
        val startFn = viewerHost.indexOf("fun startWalkToWaypoint(")
        val stopFn = viewerHost.indexOf("fun stopWalkToWaypoint(", startFn)
        assertTrue(startFn > 0 && stopFn > startFn)
        val startBody = viewerHost.substring(startFn, stopFn)
        assertTrue(
            "startWalkToWaypoint must forward nullable z directly to startAutoPilotTo",
            "session.startAutoPilotTo(cx, cy, z, label = label)" in startBody,
        )

        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "WorldScreen minimap onTapWalk must pass z = null with localized label",
            "host.startWalkToWaypoint(x, y, z = null, label = miniMapWaypointLabel)" in worldScreen,
        )
    }

    @Test
    fun minimapOverlayStabilizesPointerInputWithUnitKeyAndUpdatedState() {
        val overlay = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("pointerInput must be keyed on Unit so motion/rotation never cancels gestures", ".pointerInput(Unit)" in overlay)
        assertTrue("rememberUpdatedState(selfPos)" in overlay)
        assertTrue("rememberUpdatedState(cameraYawRad)" in overlay)
        assertTrue("rememberUpdatedState(state.effectiveSpanMeters)" in overlay)
        assertTrue("rememberUpdatedState(state.rotateWithCamera)" in overlay)
        assertTrue("rememberUpdatedState(onTapWalk)" in overlay)
        assertTrue("rememberUpdatedState(onLongPressTeleport)" in overlay)

        // Verify coordinate projection stays accurate as selfPos and cameraYawRad evolve continuously.
        val pos1 = Vec3(100f, 100f, 25f)
        val pos2 = Vec3(112f, 108f, 25f)
        val (rx1, ry1) = MiniMapNavigation.normalizedTapToRegionCoord(
            u = 0.75f,
            v = 0.5f,
            centerX = pos1.x,
            centerY = pos1.y,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        val (rx2, ry2) = MiniMapNavigation.normalizedTapToRegionCoord(
            u = 0.75f,
            v = 0.5f,
            centerX = pos2.x,
            centerY = pos2.y,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = (PI / 2.0).toFloat(),
        )
        assertEquals(132f, rx1, 0.01f)
        assertEquals(100f, ry1, 0.01f)
        assertEquals(144f, rx2, 0.01f)
        assertEquals(108f, ry2, 0.01f)
    }

    @Test
    fun worldScreenGatesMovementLoopOnLifecycleResumeAndHaltsInputsOnPause() {
        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "WorldScreen must track isLifecycleResumed from Lifecycle.State.RESUMED",
            "var isLifecycleResumed by mutableStateOf(initialLifecycleResumed)" in worldScreen &&
                "owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)" in worldScreen,
        )
        assertTrue(
            "WorldScreen must derive isWorldResumed from isActive && isLifecycleResumed",
            "val isWorldResumed: Boolean get() = isActive && isLifecycleResumed" in worldScreen,
        )
        assertTrue(
            "syncWorldRenderState must update isLifecycleResumed and stop renderer when hidden",
            "isLifecycleResumed = resumed" in worldScreen &&
                "val shouldWarmInBackground =" !in worldScreen &&
                "renderer.stop()" in worldScreen,
        )

        val stateHost = loadPackage("app", "app.linkpoint.viewer.ui")
        val haltFnStart = stateHost.indexOf("fun haltWorldInputs(")
        val haltFnEnd = stateHost.indexOf("fun setTouchFirePressedWithHaptic(", haltFnStart)
        assertTrue("Extracted state holder must retain haltWorldInputs helper", haltFnStart >= 0 && haltFnEnd > haltFnStart)
        val haltBody = stateHost.substring(haltFnStart, haltFnEnd)
        for (expected in listOf(
            "fwdStepJob?.cancel()",
            "strafeStepJob?.cancel()",
            "turnStepJob?.cancel()",
            "upStepJob?.cancel()",
            "stepFwd = 0",
            "stepStrafe = 0",
            "stepTurn = 0",
            "stepUp = 0",
            "touchFirePressed = false",
            "touchJoystickState = TouchJoystickState.NEUTRAL",
            "vehicleCockpitState.latchedThrottle != 0 || vehicleCockpitState.autoSlowTriggered",
            "latchedThrottle = 0",
            "autoSlowTriggered = false",
            "host.worldInput.clearHeld()",
            "host.session.haltMovement()",
        )) {
            assertTrue("haltWorldInputs must contain '$expected'", expected in haltBody)
        }

        val syncBlock = stateHost
            .substringAfter("val syncWorldRenderState = remember(", missingDelimiterValue = "")
            .substringBefore("this.syncWorldRenderState = syncWorldRenderState", missingDelimiterValue = "")
        assertTrue(
            "Hidden viewport state must halt world input before stopping rendering",
            syncBlock.contains("haltWorldInputs()") && syncBlock.indexOf("renderer.stop()") > syncBlock.indexOf("haltWorldInputs()"),
        )
        val lifecycleEffects = loadPackage("app", "app.linkpoint.viewer.ui")
        val lifecycleBlock = lifecycleEffects
            .substringAfter("DisposableEffect(owner, isActive, renderer, keepWorldInBackground, batterySaver)", missingDelimiterValue = "")
            .substringBefore("// Destroy Filament engine", missingDelimiterValue = "")
        val requiredLifecycleTransitions = listOf(
            "Lifecycle.Event.ON_PAUSE -> syncWorldRenderState(\n                    false,",
            "Lifecycle.Event.ON_STOP -> syncWorldRenderState(false, false, latestIsInPip)",
            "onDispose {\n            owner.lifecycle.removeObserver(obs)\n            host.worldInput.worldActive = false\n            haltWorldInputs()",
        )
        for (transition in requiredLifecycleTransitions) {
            assertTrue("Lifecycle observer must handle $transition", lifecycleBlock.contains(transition))
        }

        assertTrue(
            "60 Hz movement loop must be keyed on (isWorldInputActive, renderer)",
            "LaunchedEffect(isWorldInputActive, renderer)" in worldScreen,
        )
        assertFalse(
            "60 Hz movement loop must not be keyed only on (isActive, renderer)",
            "LaunchedEffect(isActive, renderer)" in worldScreen,
        )
        assertTrue(
            "movementPulses and actions collectors must be keyed on (host.worldInput, isWorldInputActive, renderer)",
            "LaunchedEffect(host.worldInput, isWorldInputActive, renderer)" in worldScreen &&
                "val isWorldInputActive: Boolean get() = shouldDispatchWorldInput(" in worldScreen &&
                "isWorldResumed = isWorldResumed," in worldScreen,
        )
        assertFalse(
            "movementPulses and actions collectors must not be keyed on (host.worldInput, isActive, renderer)",
            "LaunchedEffect(host.worldInput, isActive, renderer)" in worldScreen,
        )
    }

    @Test
    fun syncCameraRigForCreatedEngineSeedsInitialYawAndPreventsFirstTickSnapBack() {
        val arrivalYaw = (PI / 2.0).toFloat() // North

        for (mode in listOf(CameraMode.ORBIT, CameraMode.MOUSELOOK)) {
            for (offset in listOf(0f, 0.25f)) {
                val rig = CameraRig()
                rig.selectMode(mode)
                rig.lockedYawOffset = offset

                syncCameraRigForCreatedEngine(
                    cameraRig = rig,
                    previousCameraRig = null,
                    sessionBodyYawRadians = arrivalYaw,
                )

                val step = CameraRig.resolveMovementStep(
                    mode = rig.mode,
                    cameraYaw = rig.yaw,
                    lockedYawOffset = rig.lockedYawOffset,
                    currentAvatarYaw = arrivalYaw,
                    lastDispatchedAvatarYaw = arrivalYaw,
                    hasMovementInput = false,
                    explicitTurn = 0,
                    stateChanged = false,
                    moveRefreshDue = true,
                    autoPilotIdle = true,
                    cameraTurnPulseActive = false,
                )
                assertFalse("Initial creation in $mode offset $offset must not dispatch snap-back", step.shouldDispatch)
                assertEquals(arrivalYaw, step.avatarYaw, 1e-4f)
            }
        }
    }

    @Test
    fun syncCameraRigForCreatedEnginePreservesPreviousCameraStateOnRecreation() {
        val previous = CameraRig()
        previous.selectMode(CameraMode.FREE_PAN)
        previous.yaw = -1.2f
        previous.pitch = 0.45f
        previous.distance = 8.5f
        previous.lockedYawOffset = 0.3f

        val recreated = CameraRig()
        syncCameraRigForCreatedEngine(
            cameraRig = recreated,
            previousCameraRig = previous,
            sessionBodyYawRadians = (PI / 2.0).toFloat(),
        )

        assertEquals(CameraMode.FREE_PAN, recreated.mode)
        assertEquals(-1.2f, recreated.yaw, 1e-5f)
        assertEquals(0.45f, recreated.pitch, 1e-5f)
        assertEquals(8.5f, recreated.distance, 1e-5f)
        assertEquals(0.3f, recreated.lockedYawOffset, 1e-5f)
    }

    @Test
    fun worldInputLoopStepHandlesSteady16ms33msFirstTickAndNegativeDelta() {
        val seed16 = measureWorldInputLoopStep(
            previousTickNs = null,
            currentTickNs = 1_000_000_000L,
            nominalStepMs = 16L,
        )
        assertEquals(16L, seed16.elapsedMs)
        assertEquals(0.016f, seed16.dtSeconds, 1e-6f)

        val seed33 = measureWorldInputLoopStep(
            previousTickNs = null,
            currentTickNs = 1_000_000_000L,
            nominalStepMs = 33L,
        )
        assertEquals(33L, seed33.elapsedMs)
        assertEquals(0.033f, seed33.dtSeconds, 1e-6f)

        val steady16 = measureWorldInputLoopStep(
            previousTickNs = 1_000_000_000L,
            currentTickNs = 1_016_000_000L,
            nominalStepMs = 16L,
        )
        assertEquals(16L, steady16.elapsedMs)
        assertEquals(0.016f, steady16.dtSeconds, 1e-6f)

        val steady33 = measureWorldInputLoopStep(
            previousTickNs = 1_000_000_000L,
            currentTickNs = 1_033_000_000L,
            nominalStepMs = 33L,
        )
        assertEquals(33L, steady33.elapsedMs)
        assertEquals(0.033f, steady33.dtSeconds, 1e-6f)

        val negativeDelta = measureWorldInputLoopStep(
            previousTickNs = 2_000_000_000L,
            currentTickNs = 1_990_000_000L,
            nominalStepMs = 16L,
        )
        assertEquals(0L, negativeDelta.elapsedMs)
        assertEquals(0f, negativeDelta.dtSeconds, 1e-6f)
    }

    @Test
    fun worldInputLoop50msStallsPreserveTurnAngleAnd96msRefreshCadence() {
        val turnSpeed = 2.1f
        val rig = CameraRig()
        rig.selectMode(CameraMode.ORBIT)
        val initialRigYaw = rig.yaw

        val accumulator = DecoupledYawAccumulator(0f)
        var sessionBodyYaw = 0f
        var lastDispatchedYaw = 0f
        var moveRefreshAccumMs = 0L
        var lastTurn = 0
        var dispatchCount = 0

        // Simulate 16 ms initial tick followed by four 50 ms frame-drop stalls (total 216 ms):
        // - Tick 1 (seed 16 ms): dispatches on stateChanged, resetting moveRefreshAccumMs to 0.
        // - Tick 2 (+50 ms): accum 50 ms (< 96 ms), no dispatch.
        // - Tick 3 (+50 ms): accum 100 ms (>= 96 ms), dispatches and resets to 0.
        // - Tick 4 (+50 ms): accum 50 ms (< 96 ms), no dispatch.
        // - Tick 5 (+50 ms): accum 100 ms (>= 96 ms), dispatches and resets to 0.
        val timestampsNs = listOf(
            1_000_000_000L,
            1_050_000_000L,
            1_100_000_000L,
            1_150_000_000L,
            1_200_000_000L,
        )
        var previousTickNs: Long? = null
        var totalDtSeconds = 0f
        for (nowNs in timestampsNs) {
            val tickStep = measureWorldInputLoopStep(
                previousTickNs = previousTickNs,
                currentTickNs = nowNs,
                nominalStepMs = 16L,
            )
            previousTickNs = nowNs
            totalDtSeconds += tickStep.dtSeconds

            rig.applyLocomotionTurn(deltaYaw = turnSpeed * tickStep.dtSeconds)
            val decoupledYaw = accumulator.step(
                sessionBodyYaw = sessionBodyYaw,
                coupled = false,
                activeTurnRate = 1f,
                turnSpeedRadPerSec = turnSpeed,
                dt = tickStep.dtSeconds,
                decoupledTurnActive = true,
            )
            moveRefreshAccumMs += tickStep.elapsedMs
            val stateChanged = 1 != lastTurn
            val step = CameraRig.resolveMovementStep(
                mode = CameraMode.FOCUS,
                cameraYaw = 0f,
                lockedYawOffset = 0f,
                currentAvatarYaw = decoupledYaw,
                lastDispatchedAvatarYaw = lastDispatchedYaw,
                hasMovementInput = true,
                explicitTurn = 1,
                stateChanged = stateChanged,
                moveRefreshDue = moveRefreshAccumMs >= 96L,
                autoPilotIdle = true,
                cameraTurnPulseActive = false,
            )
            if (step.shouldDispatch) {
                dispatchCount++
                moveRefreshAccumMs = 0L
                lastTurn = 1
                lastDispatchedYaw = step.avatarYaw
                sessionBodyYaw = step.avatarYaw
                accumulator.onDispatched(step.avatarYaw)
            }
        }

        val expectedTotalYaw = 0.216f * turnSpeed
        assertEquals(0.216f, totalDtSeconds, 1e-5f)
        assertEquals(3, dispatchCount)
        assertEquals(expectedTotalYaw, accumulator.yaw, 1e-4f)
        assertEquals(expectedTotalYaw, sessionBodyYaw, 1e-4f)
        assertEquals(expectedTotalYaw, rig.yaw - initialRigYaw, 1e-4f)
    }

    @Test
    fun worldInputLoopClamps500msPauseTo100msMaxStep() {
        val stalledStep = measureWorldInputLoopStep(
            previousTickNs = 1_000_000_000L,
            currentTickNs = 1_500_000_000L,
            nominalStepMs = 16L,
        )
        assertEquals(MAX_WORLD_INPUT_STEP_MS, stalledStep.elapsedMs)
        assertEquals(0.1f, stalledStep.dtSeconds, 1e-6f)

        val rig = CameraRig()
        val initialYaw = rig.yaw
        rig.orbit(deltaYaw = -2.2f * stalledStep.dtSeconds, deltaPitch = 0f)
        assertEquals(-0.22f, rig.yaw - initialYaw, 1e-4f)
    }

    @Test
    fun worldInputLoopDelayCompensatesWorkTimeWith1msFloor() {
        val startNs = 5_000_000_000L
        assertEquals(16L, computeWorldInputLoopDelayMs(16L, startNs, startNs))
        assertEquals(11L, computeWorldInputLoopDelayMs(16L, startNs, startNs + 5_000_000L))
        assertEquals(1L, computeWorldInputLoopDelayMs(16L, startNs, startNs + 16_000_000L))
        assertEquals(1L, computeWorldInputLoopDelayMs(16L, startNs, startNs + 50_000_000L))
        assertEquals(23L, computeWorldInputLoopDelayMs(33L, startNs, startNs + 10_000_000L))
        assertEquals(16L, computeWorldInputLoopDelayMs(16L, startNs, startNs - 4_000_000L))
    }

    @Test
    fun automaticFlyHoldTrackerTriggersAfter500msAndLatchesUntilRelease() {
        val tracker = AutomaticFlyHoldTracker()

        // Holding jump while grounded accumulates until 500 ms threshold.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = 1,
                elapsedMs = 499L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )
        assertEquals(
            AutomaticFlyTransition.START_FLYING,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = 1,
                elapsedMs = 1L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )

        // Remains latched while verticalInput stays non-zero (even if flight was rejected by RLVa).
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = 1,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )

        // Releasing vertical input resets latch so holding crouch while flying with ground contact can land.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = 0,
                elapsedMs = 16L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 250L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        assertEquals(
            AutomaticFlyTransition.STOP_FLYING,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 250L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )

        // Latched until crouch is released.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
    }

    @Test
    fun automaticFlyHoldTrackerSuppressesWhenDisabledDisconnectedSeatedOrScriptCaptured() {
        val tracker = AutomaticFlyHoldTracker()

        assertEquals(
            null,
            tracker.step(
                enabled = false,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = 1,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = false,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = 1,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = true,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = 1,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = true,
                verticalInput = 1,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = true,
                verticalInput = -1,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
    }

    @Test
    fun resolveAutomaticFlyVerticalInputHandlesTouchHoldsOppositePressesAndHardwarePrecedence() {
        // Touch jump and crouch holds when hardware input is idle.
        assertEquals(1, resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = true, downPressed = false))
        assertEquals(-1, resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = false, downPressed = true))

        // Idle and opposite touch presses cancel to 0.
        assertEquals(0, resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = false, downPressed = false))
        assertEquals(0, resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = true, downPressed = true))

        // Hardware vertical input takes precedence over touch presses.
        assertEquals(1, resolveAutomaticFlyVerticalInput(hwUp = 1, upPressed = false, downPressed = true))
        assertEquals(-1, resolveAutomaticFlyVerticalInput(hwUp = -1, upPressed = true, downPressed = false))
        assertEquals(1, resolveAutomaticFlyVerticalInput(hwUp = 1, upPressed = true, downPressed = true))
    }

    @Test
    fun automaticFlyTouchHoldsTriggerTakeoffLandingAndIgnoreTapPulses() {
        val tracker = AutomaticFlyHoldTracker()

        // Short tap pulses (stepUp only, neither upPressed nor downPressed held) never advance the timer.
        val tapOnlyInput = resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = false, downPressed = false)
        assertEquals(0, tapOnlyInput)
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = tapOnlyInput,
                elapsedMs = 600L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )

        // Holding touch Jump starts accumulating; pressing Crouch simultaneously resets the hold timer.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = true, downPressed = false),
                elapsedMs = 300L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = true, downPressed = true),
                elapsedMs = 250L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )
        // After opposite-press reset, a fresh 300 ms hold is still below the 500 ms threshold.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = true, downPressed = false),
                elapsedMs = 300L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )
        assertEquals(
            AutomaticFlyTransition.START_FLYING,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = false,
                hasVerticalScriptCapture = false,
                verticalInput = resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = true, downPressed = false),
                elapsedMs = 200L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )

        // Release touch Jump, then hold touch Crouch while flying with ground contact to land.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = false, downPressed = false),
                elapsedMs = 16L,
                groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            ),
        )
        assertEquals(
            AutomaticFlyTransition.STOP_FLYING,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = resolveAutomaticFlyVerticalInput(hwUp = 0, upPressed = false, downPressed = true),
                elapsedMs = 500L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
    }

    @Test
    fun automaticFlyHoldTrackerSuppressesStopFlyingWhileAirborneOrUnknownGroundContact() {
        val tracker = AutomaticFlyHoldTracker()

        repeat(40) {
            assertEquals(
                null,
                tracker.step(
                    enabled = true,
                    connected = true,
                    isSeated = false,
                    isFlying = true,
                    hasVerticalScriptCapture = false,
                    verticalInput = -1,
                    elapsedMs = 50L,
                    groundContact = PhysicsLocomotionResolver.GroundContact.AIRBORNE,
                ),
            )
        }

        repeat(40) {
            assertEquals(
                null,
                tracker.step(
                    enabled = true,
                    connected = true,
                    isSeated = false,
                    isFlying = true,
                    hasVerticalScriptCapture = false,
                    verticalInput = -1,
                    elapsedMs = 50L,
                    groundContact = PhysicsLocomotionResolver.GroundContact.UNKNOWN,
                ),
            )
        }
    }

    @Test
    fun automaticFlyHoldTrackerStartsLandingTimerOnlyAfterEnteringGroundContact() {
        val tracker = AutomaticFlyHoldTracker()

        // Continuous airborne descent does not accumulate landing hold time or latch.
        repeat(20) {
            assertEquals(
                null,
                tracker.step(
                    enabled = true,
                    connected = true,
                    isSeated = false,
                    isFlying = true,
                    hasVerticalScriptCapture = false,
                    verticalInput = -1,
                    elapsedMs = 50L,
                    groundContact = PhysicsLocomotionResolver.GroundContact.AIRBORNE,
                ),
            )
        }

        // Entering GROUNDED mid-hold starts a fresh 500 ms landing timer.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 499L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        assertEquals(
            AutomaticFlyTransition.STOP_FLYING,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 1L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
    }

    @Test
    fun automaticFlyHoldTrackerResetsLandingTimerOnBriefLossOfGroundContact() {
        val tracker = AutomaticFlyHoldTracker()

        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 300L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        // Brief loss of ground contact resets the hold timer.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 16L,
                groundContact = PhysicsLocomotionResolver.GroundContact.AIRBORNE,
            ),
        )
        // Returning to GROUNDED requires a fresh 500 ms hold.
        assertEquals(
            null,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 300L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
        assertEquals(
            AutomaticFlyTransition.STOP_FLYING,
            tracker.step(
                enabled = true,
                connected = true,
                isSeated = false,
                isFlying = true,
                hasVerticalScriptCapture = false,
                verticalInput = -1,
                elapsedMs = 200L,
                groundContact = PhysicsLocomotionResolver.GroundContact.GROUNDED,
            ),
        )
    }

    @Test
    fun automaticFlyHoldTrackerKeepsStartFlyingUngatedByGroundContact() {
        for (contact in PhysicsLocomotionResolver.GroundContact.entries) {
            val tracker = AutomaticFlyHoldTracker()
            assertEquals(
                null,
                tracker.step(
                    enabled = true,
                    connected = true,
                    isSeated = false,
                    isFlying = false,
                    hasVerticalScriptCapture = false,
                    verticalInput = 1,
                    elapsedMs = 499L,
                    groundContact = contact,
                ),
            )
            assertEquals(
                AutomaticFlyTransition.START_FLYING,
                tracker.step(
                    enabled = true,
                    connected = true,
                    isSeated = false,
                    isFlying = false,
                    hasVerticalScriptCapture = false,
                    verticalInput = 1,
                    elapsedMs = 1L,
                    groundContact = contact,
                ),
            )
        }
    }

    @Test
    fun resolveAutomaticFlyGroundContactEvaluatesOnlyWhenFlyingAndDescending() {
        val selfId = UUID.randomUUID()
        val scene = SceneStore()
        // Ground plane at z = 20 (0*x + 0*y + 1*z - 20 = 0), avatar at z = 21 -> 1 m above plane (GROUNDED).
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                position = Vec3(128f, 128f, 21f),
                collisionPlane = Vec4(0f, 0f, 1f, -20f),
            ),
        )

        // Not flying or not descending short-circuits to UNKNOWN.
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            resolveAutomaticFlyGroundContact(isFlying = false, verticalInput = -1, selfId = selfId, scene = scene),
        )
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            resolveAutomaticFlyGroundContact(isFlying = true, verticalInput = 0, selfId = selfId, scene = scene),
        )
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            resolveAutomaticFlyGroundContact(isFlying = true, verticalInput = 1, selfId = selfId, scene = scene),
        )
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            resolveAutomaticFlyGroundContact(isFlying = true, verticalInput = -1, selfId = null, scene = scene),
        )

        // Flying and descending with grounded collision plane -> GROUNDED.
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.GROUNDED,
            resolveAutomaticFlyGroundContact(isFlying = true, verticalInput = -1, selfId = selfId, scene = scene),
        )

        // Flying and descending with Vec4.ZERO collision plane -> AIRBORNE.
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                position = Vec3(128f, 128f, 80f),
                collisionPlane = Vec4.ZERO,
            ),
        )
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.AIRBORNE,
            resolveAutomaticFlyGroundContact(isFlying = true, verticalInput = -1, selfId = selfId, scene = scene),
        )

        // Missing collision plane -> UNKNOWN.
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                position = Vec3(128f, 128f, 80f),
                collisionPlane = null,
            ),
        )
        assertEquals(
            PhysicsLocomotionResolver.GroundContact.UNKNOWN,
            resolveAutomaticFlyGroundContact(isFlying = true, verticalInput = -1, selfId = selfId, scene = scene),
        )
    }
}
