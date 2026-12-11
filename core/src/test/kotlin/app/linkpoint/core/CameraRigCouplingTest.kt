package app.linkpoint.core

import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapAngle
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.Vec3
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraRigCouplingTest {

    @Test
    fun movementModeIsLockedBehindAvatarHeadAndTurnsAvatarOnCameraDrag() {
        val rig = CameraRig()
        val avatarPos = Vec3(128f, 128f, 25f)
        val initialAvatarYaw = 0f

        rig.enterMovementFollow(initialAvatarYaw)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertTrue(rig.mode.couplesAvatarHeading)
        assertEquals(0f, rig.lockedYawOffset, 1e-5f)

        // Directly behind the avatar's head along -X when yaw == 0 (facing +X).
        val poseBehind = rig.resolveMono(avatarPos)
        assertTrue(poseBehind.eye.x < avatarPos.x)
        assertEquals(avatarPos.y, poseBehind.eye.y, 1e-4f)
        assertEquals(avatarPos.x, poseBehind.center.x, 1e-4f)
        assertEquals(avatarPos.y, poseBehind.center.y, 1e-4f)

        // Dragging camera horizontally turns camera yaw and produces a coupled avatar turn step.
        rig.handleTouchDrag(deltaXPx = -60f, deltaYPx = 0f)
        assertTrue(rig.yaw > 0.2f)

        val turnStep = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = initialAvatarYaw,
            lastDispatchedAvatarYaw = initialAvatarYaw,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertTrue(turnStep.shouldDispatch)
        assertEquals(rig.yaw, turnStep.avatarYaw, 1e-4f)
        assertEquals(1, turnStep.effectiveTurn)

        // Once the drag ends, one clean turn=0 settle tick is dispatched so the simulator locks onto the new yaw.
        val settleStep = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = turnStep.avatarYaw,
            lastDispatchedAvatarYaw = turnStep.avatarYaw,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = true,
        )
        assertTrue(settleStep.shouldDispatch)
        assertEquals(0, settleStep.effectiveTurn)
        assertEquals(rig.yaw, settleStep.avatarYaw, 1e-4f)

        // After settling, idle ticks do not spam updates.
        val idleStep = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = turnStep.avatarYaw,
            lastDispatchedAvatarYaw = turnStep.avatarYaw,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertFalse(idleStep.shouldDispatch)
        assertEquals(0, idleStep.effectiveTurn)
    }

    @Test
    fun cameraOnlyPanAndOrbitNeverMoveOrTurnAvatar() {
        val rig = CameraRig()
        val avatarYaw = 0.75f
        rig.enterMovementFollow(avatarYaw)

        // Switch to Camera Pan mode and drag aggressively.
        rig.enterCameraOnlyPan()
        assertEquals(CameraMode.FREE_PAN, rig.mode)
        assertFalse(rig.mode.couplesAvatarHeading)
        val yawBeforePan = rig.yaw
        rig.handleTouchDrag(deltaXPx = 120f, deltaYPx = -80f)
        assertEquals(yawBeforePan, rig.yaw, 1e-5f)
        assertTrue(abs(rig.freeOffset.x) > 1e-3f || abs(rig.freeOffset.y) > 1e-3f)
        assertTrue(abs(rig.freeOffset.z) > 1e-3f)

        val panStep = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = avatarYaw,
            lastDispatchedAvatarYaw = avatarYaw,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertFalse(panStep.shouldDispatch)
        assertEquals(0, panStep.effectiveTurn)
        assertEquals(avatarYaw, panStep.avatarYaw, 1e-5f)

        // Switch to Free Orbit mode and orbit camera 90° around the avatar.
        rig.enterCameraOnlyOrbit()
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertFalse(rig.mode.couplesAvatarHeading)
        rig.handleTouchDrag(deltaXPx = -200f, deltaYPx = 40f)
        assertTrue(abs(CameraRig.wrapAngle(rig.yaw - avatarYaw)) > 0.5f)

        val orbitStep = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = avatarYaw,
            lastDispatchedAvatarYaw = avatarYaw,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertFalse(orbitStep.shouldDispatch)
        assertEquals(0, orbitStep.effectiveTurn)
        assertEquals(avatarYaw, orbitStep.avatarYaw, 1e-5f)
        assertEquals(avatarYaw, rig.avatarHeadingForMovement(avatarYaw), 1e-5f)
    }

    @Test
    fun snapPresetsAreDeterministicRelativeToAvatarYawAndRespectDecoupling() {
        val rig = CameraRig()
        val avatarYaw = 1.0f

        // FRONT snaps to face the avatar without turning the avatar, and repeating FRONT does NOT drift.
        rig.snapToPreset(CameraSnapPreset.FRONT, avatarYaw)
        val frontYaw1 = rig.yaw
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertEquals(CameraRig.wrapAngle(avatarYaw + PI.toFloat()), frontYaw1, 1e-4f)
        rig.snapToPreset(CameraSnapPreset.FRONT, avatarYaw)
        assertEquals(frontYaw1, rig.yaw, 1e-5f)
        assertEquals(avatarYaw, rig.avatarHeadingForMovement(avatarYaw), 1e-5f)

        // LEFT & RIGHT snap to 90° side views in decoupled camera-only mode.
        rig.snapToPreset(CameraSnapPreset.LEFT, avatarYaw)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertEquals(CameraRig.wrapAngle(avatarYaw + (PI / 2.0).toFloat()), rig.yaw, 1e-4f)

        rig.snapToPreset(CameraSnapPreset.RIGHT, avatarYaw)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertEquals(CameraRig.wrapAngle(avatarYaw - (PI / 2.0).toFloat()), rig.yaw, 1e-4f)

        // SHOULDER stays coupled to avatar heading while preserving its subtle yaw offset.
        rig.snapToPreset(CameraSnapPreset.SHOULDER, avatarYaw)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(avatarYaw, rig.avatarHeadingForMovement(avatarYaw), 1e-4f)

        // BEHIND & Reset restore default locked-behind-head movement camera.
        rig.snapToPreset(CameraSnapPreset.OVERHEAD, avatarYaw)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(12.0f, rig.distance, 1e-4f)

        rig.resetToDefault(avatarYaw)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(avatarYaw, rig.yaw, 1e-4f)
        assertEquals(0f, rig.lockedYawOffset, 1e-5f)
        assertEquals(CameraRig.DEFAULT_PITCH, rig.pitch, 1e-4f)
        assertEquals(CameraRig.DEFAULT_DISTANCE, rig.distance, 1e-4f)
        assertEquals(Vec3.ZERO, rig.freeOffset)
    }

    @Test
    fun customCameraSnapAngleRoundTripsAndRejectsMalformedData() {
        val rig = CameraRig()
        val avatarYaw = -0.6f
        rig.enterCameraOnlyOrbit()
        rig.yaw = CameraRig.wrapAngle(avatarYaw + 1.25f)
        rig.pitch = 0.55f
        rig.distance = 9.25f

        val captured = rig.captureCustomAngle(avatarYaw)
        val encoded = captured.serialize()
        val parsed = CameraSnapAngle.parse(encoded)
        assertNotNull(parsed)
        assertEquals(captured.yawOffsetRad, parsed!!.yawOffsetRad, 1e-4f)
        assertEquals(captured.pitchRad, parsed.pitchRad, 1e-4f)
        assertEquals(captured.distanceMeters, parsed.distanceMeters, 1e-4f)
        assertEquals(captured.decouplesAvatar, parsed.decouplesAvatar)

        // Applying the saved custom angle at a new avatar yaw preserves the exact relative offset.
        val newAvatarYaw = 2.0f
        rig.resetToDefault(newAvatarYaw)
        rig.snapToCustomAngle(parsed, newAvatarYaw)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertEquals(CameraRig.wrapAngle(newAvatarYaw + 1.25f), rig.yaw, 1e-4f)
        assertEquals(0.55f, rig.pitch, 1e-4f)
        assertEquals(9.25f, rig.distance, 1e-4f)

        // Malformed or out-of-range serialized values are safely rejected or clamped.
        assertNull(CameraSnapAngle.parse(""))
        assertNull(CameraSnapAngle.parse("bad|data"))
        assertNull(CameraSnapAngle.parse("NaN|0.2|5.0|1"))
        assertNull(CameraSnapAngle.parse("0.2|0.2|5.0|maybe"))
        val clamped = CameraSnapAngle.parse("0.0|9.0|500.0|0")
        assertNotNull(clamped)
        assertEquals(1.42f, clamped!!.pitchRad, 1e-4f)
        assertEquals(CameraRig.MAX_DISTANCE, clamped.distanceMeters, 1e-4f)
        assertFalse(clamped.decouplesAvatar)
    }

    @Test
    fun copyFromPreservesPoseModeOffsetsAndStereoAcrossEngineSwap() {
        val source = CameraRig().apply {
            mode = CameraMode.FREE_PAN
            yaw = 1.35f
            pitch = 0.42f
            distance = 11.5f
            fovDegrees = 52f
            focusTarget = app.linkpoint.core.scene.Vec3(120f, 130f, 28f)
            freeOffset = app.linkpoint.core.scene.Vec3(1.5f, -2.0f, 0.75f)
            lockedYawOffset = 0.25f
            stereo = app.linkpoint.core.scene.StereoConfig(enabled = true, ipdMeters = 0.068f)
        }

        val target = CameraRig()
        target.copyFrom(source)

        assertEquals(source.mode, target.mode)
        assertEquals(source.yaw, target.yaw, 1e-5f)
        assertEquals(source.pitch, target.pitch, 1e-5f)
        assertEquals(source.distance, target.distance, 1e-5f)
        assertEquals(source.fovDegrees, target.fovDegrees, 1e-5f)
        assertEquals(source.focusTarget, target.focusTarget)
        assertEquals(source.freeOffset, target.freeOffset)
        assertEquals(source.lockedYawOffset, target.lockedYawOffset, 1e-5f)
        assertEquals(source.stereo, target.stereo)
        assertEquals(source.yaw, target.yawFlow.value, 1e-5f)
    }

    @Test
    fun yawFlowEmitsOnStationaryOrbitAndCameraMutations() {
        val rig = CameraRig()
        assertEquals(0f, rig.yawFlow.value, 1e-5f)

        // Direct assignment updates yawFlow immediately.
        rig.yaw = 0.5f
        assertEquals(0.5f, rig.yawFlow.value, 1e-5f)

        // Stationary camera orbit via touch drag updates yawFlow and changes minimap tap projection.
        val tapBefore = app.linkpoint.core.scene.MiniMapNavigation.normalizedTapToRegionCoord(
            u = 0.5f,
            v = 0.25f,
            centerX = 128f,
            centerY = 128f,
            zoom = app.linkpoint.core.scene.MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = rig.yawFlow.value,
        )
        rig.handleTouchDrag(deltaXPx = -120f, deltaYPx = 0f)
        assertEquals(rig.yaw, rig.yawFlow.value, 1e-5f)
        assertTrue("Stationary orbit drag must update yawFlow", abs(rig.yawFlow.value - 0.5f) > 0.2f)

        val tapAfter = app.linkpoint.core.scene.MiniMapNavigation.normalizedTapToRegionCoord(
            u = 0.5f,
            v = 0.25f,
            centerX = 128f,
            centerY = 128f,
            zoom = app.linkpoint.core.scene.MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = rig.yawFlow.value,
        )
        assertTrue(
            "Minimap tap world coordinates must rotate with yawFlow",
            abs(tapAfter.first - tapBefore.first) > 1f || abs(tapAfter.second - tapBefore.second) > 1f,
        )

        // Snap preset and reset also keep yawFlow synchronized.
        rig.snapToPreset(CameraSnapPreset.LEFT, avatarYaw = 0f)
        assertEquals(rig.yaw, rig.yawFlow.value, 1e-5f)

        rig.resetToDefault(avatarYaw = 1.1f)
        assertEquals(1.1f, rig.yawFlow.value, 1e-5f)
    }

    @Test
    fun coupledContinuousTurnsRespectMoveRefreshDueAndSettleImmediately() {
        val rig = CameraRig()
        rig.enterMovementFollow(0f)
        rig.handleTouchDrag(deltaXPx = -60f, deltaYPx = 0f)
        val firstYaw = rig.yaw

        // Initial camera drag edge starts the turn pulse immediately.
        val startStep = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = firstYaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = 0f,
            lastDispatchedAvatarYaw = 0f,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertTrue(startStep.shouldDispatch)
        assertEquals(1, startStep.effectiveTurn)

        // Subsequent 16ms frames during a continuous camera drag must wait for moveRefreshDue (96ms cadence).
        rig.handleTouchDrag(deltaXPx = -60f, deltaYPx = 0f)
        val midDragThrottled = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = firstYaw,
            lastDispatchedAvatarYaw = firstYaw,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = true,
        )
        assertFalse("Continuous coupled camera drag must not flood at 60 Hz", midDragThrottled.shouldDispatch)

        // Once the 96ms refresh is due, dispatch occurs with the latest yaw.
        val midDragDue = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = firstYaw,
            lastDispatchedAvatarYaw = firstYaw,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = true,
            autoPilotIdle = true,
            cameraTurnPulseActive = true,
        )
        assertTrue(midDragDue.shouldDispatch)
        assertEquals(rig.yaw, midDragDue.avatarYaw, 1e-4f)
        assertEquals(1, midDragDue.effectiveTurn)

        // Held explicit turn in coupled mode (hasMovementInput=true, stateChanged=false) also respects moveRefreshDue.
        rig.orbit(deltaYaw = 0.2f, deltaPitch = 0f)
        val heldTurnThrottled = CameraRig.resolveMovementStep(
            mode = CameraMode.ORBIT,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = midDragDue.avatarYaw,
            lastDispatchedAvatarYaw = midDragDue.avatarYaw,
            hasMovementInput = true,
            explicitTurn = 1,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertFalse("Held coupled turn must gate on moveRefreshDue", heldTurnThrottled.shouldDispatch)

        val heldTurnDue = CameraRig.resolveMovementStep(
            mode = CameraMode.ORBIT,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = midDragDue.avatarYaw,
            lastDispatchedAvatarYaw = midDragDue.avatarYaw,
            hasMovementInput = true,
            explicitTurn = 1,
            stateChanged = false,
            moveRefreshDue = true,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertTrue(heldTurnDue.shouldDispatch)
        assertEquals(rig.yaw, heldTurnDue.avatarYaw, 1e-4f)
        assertEquals(1, heldTurnDue.effectiveTurn)
    }

    @Test
    fun decoupledExplicitTurnsDispatchOnCadenceWhileCameraOnlyDragsNeverTurnAvatar() {
        val rig = CameraRig()
        rig.enterCameraOnlyOrbit()
        assertEquals(CameraMode.FOCUS, rig.mode)
        rig.handleTouchDrag(deltaXPx = -180f, deltaYPx = 0f)

        // Camera-only drag in FOCUS mode must never dispatch even when moveRefreshDue is true.
        val cameraOnlyStep = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = 0.5f,
            lastDispatchedAvatarYaw = 0.5f,
            hasMovementInput = false,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = true,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertFalse(cameraOnlyStep.shouldDispatch)
        assertEquals(0, cameraOnlyStep.effectiveTurn)
        assertEquals(0.5f, cameraOnlyStep.avatarYaw, 1e-5f)

        // Explicit turn start in decoupled mode dispatches immediately on stateChanged.
        val decoupledStart = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = 0.54f,
            lastDispatchedAvatarYaw = 0.5f,
            hasMovementInput = true,
            explicitTurn = 1,
            stateChanged = true,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertTrue(decoupledStart.shouldDispatch)
        assertEquals(0.54f, decoupledStart.avatarYaw, 1e-5f)
        assertEquals(1, decoupledStart.effectiveTurn)

        // Intermediate 16ms tick waits for moveRefreshDue, then dispatches accumulated yaw on cadence.
        val decoupledMid = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = 0.65f,
            lastDispatchedAvatarYaw = 0.54f,
            hasMovementInput = true,
            explicitTurn = 1,
            stateChanged = false,
            moveRefreshDue = false,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertFalse(decoupledMid.shouldDispatch)

        val decoupledDue = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = 0.74f,
            lastDispatchedAvatarYaw = 0.54f,
            hasMovementInput = true,
            explicitTurn = 1,
            stateChanged = false,
            moveRefreshDue = true,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertTrue(decoupledDue.shouldDispatch)
        assertEquals(0.74f, decoupledDue.avatarYaw, 1e-5f)
        assertEquals(1, decoupledDue.effectiveTurn)
    }
}
