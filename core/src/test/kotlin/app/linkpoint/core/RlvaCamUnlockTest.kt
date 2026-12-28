package app.linkpoint.core

import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapAngle
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Verifies RLVa `@camunlock=n` query semantics in [RlvaEngine] and enforcement across all
 * decoupling entry points, live reconciliation, mouselook precedence, and backend-swap copy in
 * [CameraRig].
 */
class RlvaCamUnlockTest {

    @Test
    fun rlvaEngineCanUnlockCameraLifecycleAndDisabledBypass() {
        val rlva = RlvaEngine(enabled = true)
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()

        assertTrue(rlva.canUnlockCamera())

        // @camunlock=n restricts camera unlocking.
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=n")
        assertFalse(rlva.canUnlockCamera())

        // @camunlock=y removes the restriction for objA.
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=y")
        assertTrue(rlva.canUnlockCamera())

        // @camunlock=add restricts; @camunlock=rem removes.
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=add")
        assertFalse(rlva.canUnlockCamera())
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=rem")
        assertTrue(rlva.canUnlockCamera())

        // @clear clears restrictions for the issuing object.
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=n")
        assertFalse(rlva.canUnlockCamera())
        val _ = rlva.processCommand(objA, "Collar", "@clear")
        assertTrue(rlva.canUnlockCamera())

        // Multiple objects: releasing one leaves the other active until released or cleared.
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=n")
        val _ = rlva.processCommand(objB, "Blindfold", "@camunlock=add")
        assertFalse(rlva.canUnlockCamera())
        rlva.releaseObject(objA)
        assertFalse(rlva.canUnlockCamera())
        rlva.releaseObject(objB)
        assertTrue(rlva.canUnlockCamera())

        // clearAll immediately restores canUnlockCamera().
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=n")
        assertFalse(rlva.canUnlockCamera())
        rlva.clearAll()
        assertTrue(rlva.canUnlockCamera())

        // Disabled RLVa engine always reports canUnlockCamera() == true even when restrictions exist.
        val _ = rlva.processCommand(objA, "Collar", "@camunlock=n")
        assertFalse(rlva.canUnlockCamera())
        rlva.enabled = false
        assertTrue(rlva.canUnlockCamera())
        rlva.enabled = true
        assertFalse(rlva.canUnlockCamera())
    }

    @Test
    fun cameraRigBlocksAllDecouplingEntryPointsWhenCameraUnlockDisallowed() {
        val rig = CameraRig()
        assertTrue(rig.cameraUnlockAllowed)
        rig.applyDistanceLimits(minMeters = null, maxMeters = null, allowCameraUnlock = false)
        assertFalse(rig.cameraUnlockAllowed)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Direct mode setter rejects FOCUS and FREE_PAN while staying coupled.
        rig.mode = CameraMode.FOCUS
        assertEquals(CameraMode.ORBIT, rig.mode)
        rig.mode = CameraMode.FREE_PAN
        assertEquals(CameraMode.ORBIT, rig.mode)

        // pan and two-finger pan cannot enter FREE_PAN or accumulate freeOffset.
        rig.pan(deltaRight = 2.5f, deltaUp = 1.0f)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(Vec3.ZERO, rig.freeOffset)
        rig.handleTwoFingerPan(deltaXPx = 120f, deltaYPx = -80f)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(Vec3.ZERO, rig.freeOffset)

        // focusOn (both Vec3 and CameraFocusTarget overloads) cannot enter FOCUS.
        rig.focusOn(Vec3(10f, 20f, 30f), focusDistance = 4f)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertNull(rig.focusTarget)
        rig.focusOn(CameraFocusTarget(fallbackPosition = Vec3(1f, 2f, 3f), localId = 42L), focusDistance = 5f)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertNull(rig.focusTarget)

        // enterCameraOnlyOrbit and selectMode(FOCUS/FREE_PAN) stay in ORBIT.
        rig.enterCameraOnlyOrbit()
        assertEquals(CameraMode.ORBIT, rig.mode)
        rig.selectMode(CameraMode.FOCUS)
        assertEquals(CameraMode.ORBIT, rig.mode)
        rig.selectMode(CameraMode.FREE_PAN)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // selectMode allows ORBIT -> MOUSELOOK -> ORBIT when mouselook is allowed while rejecting FOCUS/FREE_PAN.
        rig.selectMode(CameraMode.MOUSELOOK, avatarYaw = 0.5f)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        rig.mode = CameraMode.FOCUS
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        rig.mode = CameraMode.FREE_PAN
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        rig.selectMode(CameraMode.ORBIT, avatarYaw = 0.5f)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // snapToPreset with decoupling presets stays in ORBIT with coupled lockedYawOffset.
        val avatarYaw = 0.4f
        for (preset in listOf(CameraSnapPreset.FRONT, CameraSnapPreset.LEFT, CameraSnapPreset.RIGHT)) {
            assertTrue(preset.decouplesAvatar)
            rig.snapToPreset(preset, avatarYaw = avatarYaw)
            assertEquals(CameraMode.ORBIT, rig.mode)
            assertEquals(preset.yawOffsetRad, rig.lockedYawOffset, 1e-5f)
            val presetStep = CameraRig.resolveMovementStep(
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
            assertEquals(CameraRig.wrapAngle(avatarYaw), presetStep.avatarYaw, 1e-5f)
            assertNull(rig.focusTarget)
            assertEquals(Vec3.ZERO, rig.freeOffset)
        }

        // snapToCustomAngle with decouplesAvatar = true stays in ORBIT with coupled lockedYawOffset.
        val customAngle = CameraSnapAngle(
            yawOffsetRad = 1.1f,
            pitchRad = 0.25f,
            distanceMeters = 5.0f,
            decouplesAvatar = true,
        )
        rig.snapToCustomAngle(customAngle, avatarYaw = avatarYaw)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(1.1f, rig.lockedYawOffset, 1e-5f)
        val customStep = CameraRig.resolveMovementStep(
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
        assertEquals(CameraRig.wrapAngle(avatarYaw), customStep.avatarYaw, 1e-5f)
        assertEquals(5.0f, rig.distance, 1e-5f)

        // applyBookmark coerces FOCUS and FREE_PAN to ORBIT, clears focusTarget/freeOffset, and preserves pitch sign.
        rig.applyBookmark(
            CameraBookmark(
                id = "focus-bm",
                name = "Focus Bookmark",
                yaw = 0.9f,
                pitch = 0.42f,
                distance = 6.0f,
                mode = CameraMode.FOCUS,
                focusTarget = Vec3(50f, 60f, 25f),
            ),
        )
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertNull(rig.focusTarget)
        assertEquals(Vec3.ZERO, rig.freeOffset)
        assertEquals(0.42f, rig.pitch, 1e-5f)

        rig.applyBookmark(
            CameraBookmark(
                id = "pan-bm",
                name = "Pan Bookmark",
                yaw = -0.7f,
                pitch = 0.31f,
                distance = 5.5f,
                mode = CameraMode.FREE_PAN,
                freeOffset = Vec3(3f, -4f, 2f),
            ),
        )
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertNull(rig.focusTarget)
        assertEquals(Vec3.ZERO, rig.freeOffset)
        assertEquals(0.31f, rig.pitch, 1e-5f)
    }

    @Test
    fun selectModeStaysInOrbitWhenBothMouselookAndCameraUnlockAreDisallowed() {
        val rig = CameraRig()
        rig.applyDistanceLimits(minMeters = 3.0f, maxMeters = null, allowCameraUnlock = false)
        assertEquals(CameraMode.ORBIT, rig.mode)
        for (target in listOf(CameraMode.FOCUS, CameraMode.FREE_PAN, CameraMode.MOUSELOOK, CameraMode.ORBIT)) {
            rig.selectMode(target, avatarYaw = 0.2f)
            assertEquals(CameraMode.ORBIT, rig.mode)
        }
    }

    @Test
    fun liveActivationSnapsFocusAndFreePanToOrbitAndRespectsForcedMouselook() {
        // 1. Live activation from FOCUS snaps to ORBIT and clears focusTarget & freeOffset.
        val focusRig = CameraRig()
        focusRig.focusOn(Vec3(20f, 30f, 40f), focusDistance = 6f)
        assertEquals(CameraMode.FOCUS, focusRig.mode)
        assertEquals(Vec3(20f, 30f, 40f), focusRig.focusTarget?.fallbackPosition)

        focusRig.applyDistanceLimits(minMeters = null, maxMeters = null, allowCameraUnlock = false)
        assertEquals(CameraMode.ORBIT, focusRig.mode)
        assertNull(focusRig.focusTarget)
        assertEquals(Vec3.ZERO, focusRig.freeOffset)
        assertEquals(0f, focusRig.lockedYawOffset, 1e-5f)

        // 2. Live activation from FREE_PAN snaps to ORBIT and clears freeOffset.
        val panRig = CameraRig()
        panRig.pan(deltaRight = 3f, deltaUp = 2f)
        assertEquals(CameraMode.FREE_PAN, panRig.mode)
        assertTrue(panRig.freeOffset != Vec3.ZERO)

        panRig.applyDistanceLimits(minMeters = null, maxMeters = null, allowCameraUnlock = false)
        assertEquals(CameraMode.ORBIT, panRig.mode)
        assertNull(panRig.focusTarget)
        assertEquals(Vec3.ZERO, panRig.freeOffset)

        // 3. Forced mouselook (@camdistmax:0) keeps higher precedence over @camunlock=n.
        val forcedRig = CameraRig()
        forcedRig.focusOn(Vec3(5f, 5f, 5f), focusDistance = 4f)
        forcedRig.applyDistanceLimits(minMeters = null, maxMeters = 0f, allowCameraUnlock = false)
        assertTrue(forcedRig.isMouselookForced())
        assertEquals(CameraMode.MOUSELOOK, forcedRig.mode)
        assertNull(forcedRig.focusTarget)
        assertEquals(Vec3.ZERO, forcedRig.freeOffset)

        // 4. Clearing @camunlock=n restores normal FOCUS and FREE_PAN behavior without restart.
        focusRig.applyDistanceLimits(minMeters = null, maxMeters = null, allowCameraUnlock = true)
        assertTrue(focusRig.cameraUnlockAllowed)
        focusRig.focusOn(Vec3(12f, 14f, 16f), focusDistance = 5f)
        assertEquals(CameraMode.FOCUS, focusRig.mode)
        assertEquals(Vec3(12f, 14f, 16f), focusRig.focusTarget?.fallbackPosition)
        focusRig.pan(deltaRight = 1.5f, deltaUp = 0.5f)
        assertEquals(CameraMode.FREE_PAN, focusRig.mode)
        assertTrue(focusRig.freeOffset != Vec3.ZERO)
    }

    @Test
    fun coupledOrbitZoomAndMouselookToggleContinueWorkingWhileCameraLocked() {
        val rig = CameraRig()
        rig.applyDistanceLimits(minMeters = null, maxMeters = 10f, allowCameraUnlock = false)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Coupled orbit rotation still updates yaw and pitch.
        val initialYaw = rig.yaw
        val initialPitch = rig.pitch
        rig.orbit(deltaYaw = 0.5f, deltaPitch = -0.2f)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(CameraRig.wrapAngle(initialYaw + 0.5f), rig.yaw, 1e-5f)
        assertEquals(initialPitch + 0.2f, rig.pitch, 1e-5f)

        // Zoom works within distance bounds.
        rig.distance = 4.0f
        rig.zoom(2.5f)
        assertEquals(6.5f, rig.distance, 1e-5f)
        rig.zoom(10.0f)
        assertEquals(10.0f, rig.distance, 1e-5f)

        // Allowed mouselook toggle still works.
        rig.toggleMouselook(avatarYaw = 0.3f)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        rig.toggleMouselook(avatarYaw = 0.3f)
        assertEquals(CameraMode.ORBIT, rig.mode)
    }

    @Test
    fun copyFromPreservesCameraUnlockAllowed() {
        val source = CameraRig()
        source.applyDistanceLimits(minMeters = 2.0f, maxMeters = 8.0f, allowCameraUnlock = false)
        assertFalse(source.cameraUnlockAllowed)

        val dest = CameraRig()
        assertTrue(dest.cameraUnlockAllowed)
        dest.copyFrom(source)
        assertFalse(dest.cameraUnlockAllowed)
        assertEquals(2.0f, dest.minDistanceLimit)
        assertEquals(8.0f, dest.maxDistanceLimit)

        // Copied rig enforces the preserved lock immediately.
        dest.enterCameraOnlyOrbit()
        assertEquals(CameraMode.ORBIT, dest.mode)
    }

    @Test
    fun camzoomminAndCamzoommaxClampFovWithoutTriggeringMouselook() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()

        // Small @camzoommax factor must NOT map to orbit distance meters or force mouselook.
        val _ = rlva.processCommand(collarId, "Collar", "@camzoommax:0.05=n")
        assertNull(rlva.maxCameraDistanceMeters())
        assertNull(rlva.minCameraDistanceMeters())
        assertEquals(0.05f, rlva.maxCameraZoomFactor() ?: -1f, 1e-5f)

        val rig = CameraRig()
        rig.applyDistanceLimits(
            minMeters = rlva.minCameraDistanceMeters(),
            maxMeters = rlva.maxCameraDistanceMeters(),
            allowCameraUnlock = rlva.canUnlockCamera(),
            minZoomFactor = rlva.minCameraZoomFactor(),
            maxZoomFactor = rlva.maxCameraZoomFactor(),
        )
        assertFalse("Small @camzoommax must not trigger mouselook", rig.isMouselookForced())
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(CameraRig.MAX_FOV_DEGREES, rig.fovDegrees, 1e-4f)

        // Normal zoom factor range: [0.5, 2.0] -> FOV [30°, 120°].
        val _ = rlva.processCommand(collarId, "Collar", "@clear,camzoommin:0.5=n,camzoommax:2.0=n")
        assertEquals(0.5f, rlva.minCameraZoomFactor() ?: -1f, 1e-5f)
        assertEquals(2.0f, rlva.maxCameraZoomFactor() ?: -1f, 1e-5f)

        rig.applyZoomLimits(rlva.minCameraZoomFactor(), rlva.maxCameraZoomFactor())
        assertEquals(30f, rig.effectiveMinFovDegrees(), 1e-4f)
        assertEquals(120f, rig.effectiveMaxFovDegrees(), 1e-4f)
        rig.fovDegrees = 15f
        assertEquals(30f, rig.fovDegrees, 1e-4f)
        rig.fovDegrees = 140f
        assertEquals(120f, rig.fovDegrees, 1e-4f)
        rig.fovDegrees = 60f
        assertEquals(60f, rig.fovDegrees, 1e-4f)

        // Non-positive and non-finite zoom values are ignored.
        val _ = rlva.processCommand(collarId, "Collar", "@clear,camzoommin:0=n,camzoommin:-2=n,camzoommin:NaN=n,camzoommax:0=n,camzoommax:-0.5=n,camzoommax:Infinity=n")
        assertNull(rlva.minCameraZoomFactor())
        assertNull(rlva.maxCameraZoomFactor())
        rig.applyZoomLimits(rlva.minCameraZoomFactor(), rlva.maxCameraZoomFactor())
        assertEquals(CameraRig.MIN_FOV_DEGREES, rig.effectiveMinFovDegrees(), 1e-4f)
        assertEquals(CameraRig.MAX_FOV_DEGREES, rig.effectiveMaxFovDegrees(), 1e-4f)

        // Inverted bounds (minZoom > maxZoom) clamp safely inside [MIN_FOV_DEGREES, MAX_FOV_DEGREES].
        val _ = rlva.processCommand(collarId, "Collar", "@clear,camzoommin:4.0=n,camzoommax:2.0=n")
        rig.applyZoomLimits(rlva.minCameraZoomFactor(), rlva.maxCameraZoomFactor())
        assertTrue(rig.effectiveMinFovDegrees() >= CameraRig.MIN_FOV_DEGREES)
        assertTrue(rig.effectiveMaxFovDegrees() <= CameraRig.MAX_FOV_DEGREES)
        assertTrue(rig.effectiveMinFovDegrees() <= rig.effectiveMaxFovDegrees())
        assertTrue(rig.fovDegrees in CameraRig.MIN_FOV_DEGREES..CameraRig.MAX_FOV_DEGREES)

        // distanceFlow tracks live distance mutations and copyFrom.
        rig.distance = 4.25f
        assertEquals(4.25f, rig.distanceFlow.value, 1e-5f)
        rig.zoom(1.5f)
        assertEquals(5.75f, rig.distanceFlow.value, 1e-5f)
        val copied = CameraRig()
        copied.copyFrom(rig)
        assertEquals(5.75f, copied.distanceFlow.value, 1e-5f)
        assertEquals(rig.effectiveMinFovDegrees(), copied.effectiveMinFovDegrees(), 1e-4f)
        assertEquals(rig.effectiveMaxFovDegrees(), copied.effectiveMaxFovDegrees(), 1e-4f)
    }

    @Test
    fun resolvedEyeDistanceFlowTracksOrbitFreePanFocusMouselookAndCopyFrom() {
        val rig = CameraRig()
        val avatarPos = Vec3(100f, 100f, 25f)
        val eyeHeight = 1.62f
        val head = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + eyeHeight)

        // ORBIT: resolvedEyeDistanceFlow matches resolved (eye - head).length().
        rig.distance = 3.5f
        val orbitPose = rig.resolveMono(avatarPos, eyeHeight)
        assertEquals((orbitPose.eye - head).length(), rig.resolvedEyeDistanceFlow.value, 1e-4f)
        assertEquals(3.5f, rig.resolvedEyeDistanceFlow.value, 1e-4f)

        // FREE_PAN: small orbit distance with large freeOffset emits actual eye-to-head distance (~30m).
        rig.distance = 2.0f
        rig.mode = CameraMode.FREE_PAN
        rig.freeOffset = Vec3(30f, 0f, 0f)
        val freePanPose = rig.resolveMono(avatarPos, eyeHeight)
        assertEquals(2.0f, rig.distanceFlow.value, 1e-5f)
        assertEquals((freePanPose.eye - head).length(), rig.resolvedEyeDistanceFlow.value, 1e-4f)
        assertTrue(
            "Expected FREE_PAN resolved eye distance > 25m, got ${rig.resolvedEyeDistanceFlow.value}",
            rig.resolvedEyeDistanceFlow.value > 25f,
        )

        // FOCUS: focusing far away with small focusDistance emits actual eye-to-head distance.
        rig.focusOn(Vec3(head.x + 40f, head.y, head.z), focusDistance = 2.0f)
        val focusPose = rig.resolveMono(avatarPos, eyeHeight)
        assertEquals(2.0f, rig.distanceFlow.value, 1e-5f)
        assertEquals((focusPose.eye - head).length(), rig.resolvedEyeDistanceFlow.value, 1e-4f)
        assertTrue(
            "Expected FOCUS resolved eye distance > 35m, got ${rig.resolvedEyeDistanceFlow.value}",
            rig.resolvedEyeDistanceFlow.value > 35f,
        )

        // copyFrom preserves resolvedEyeDistanceFlow across backend swaps.
        val copied = CameraRig()
        copied.copyFrom(rig)
        assertEquals(rig.resolvedEyeDistanceFlow.value, copied.resolvedEyeDistanceFlow.value, 1e-5f)

        // MOUSELOOK: mode transition immediately updates resolvedEyeDistanceFlow to 0f before resolveMono.
        rig.distance = 12.0f
        rig.selectMode(CameraMode.MOUSELOOK)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(12.0f, rig.distanceFlow.value, 1e-5f)
        assertEquals(0f, rig.resolvedEyeDistanceFlow.value, 1e-5f)

        val mouselookPose = rig.resolveMono(avatarPos, eyeHeight)
        assertEquals((mouselookPose.eye - head).length(), rig.resolvedEyeDistanceFlow.value, 1e-4f)
        assertEquals(0f, rig.resolvedEyeDistanceFlow.value, 1e-5f)
    }
}
