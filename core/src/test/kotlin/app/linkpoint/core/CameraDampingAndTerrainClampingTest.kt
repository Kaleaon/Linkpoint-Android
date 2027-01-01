package app.linkpoint.core

import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.PI

/**
 * Unit tests for third-person exponential camera motion damping and local bilinear terrain
 * height clamping in [CameraRig] / `CameraRigPoseResolver`.
 */
class CameraDampingAndTerrainClampingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun assertPoseFinite(pose: CameraPose) {
        assertTrue(pose.eye.x.isFinite() && pose.eye.y.isFinite() && pose.eye.z.isFinite())
        assertTrue(pose.center.x.isFinite() && pose.center.y.isFinite() && pose.center.z.isFinite())
        assertTrue(pose.up.x.isFinite() && pose.up.y.isFinite() && pose.up.z.isFinite())
        assertTrue(pose.fovYDegrees.isFinite())
    }

    private fun flatHeightmapPatch(patchX: Int, patchY: Int, height: Float): Heightmap {
        val hm = Heightmap()
        val heights = FloatArray(16 * 16) { height }
        hm.put(TerrainPatch(x = patchX, y = patchY, heights = heights))
        return hm
    }

    @Test
    fun orbitFocusAndFreePanConvergeMonotonicallyWithExponentialDamping() {
        val avatarPos = Vec3(100f, 100f, 20f)
        val eyeHeight = 1.62f

        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
            val rig = CameraRig()
            rig.mode = mode
            if (mode == CameraMode.FOCUS) {
                rig.focusTarget = CameraFocusTarget(fallbackPosition = Vec3(100f, 100f, 21.62f))
            } else if (mode == CameraMode.FREE_PAN) {
                rig.freeOffset = Vec3.ZERO
            }
            rig.yaw = 0f
            rig.pitch = 0.2f
            rig.distance = 6f

            // Seed initial damped pose.
            val startPose = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight, dtSeconds = 1f / 60f)
            assertPoseFinite(startPose)

            // Jump target position/orientation.
            when (mode) {
                CameraMode.ORBIT -> {
                    rig.yaw = (PI / 2.0).toFloat()
                    rig.distance = 10f
                }

                CameraMode.FOCUS -> {
                    rig.focusTarget = CameraFocusTarget(fallbackPosition = Vec3(108f, 104f, 24f))
                    rig.yaw = 0.8f
                }

                CameraMode.FREE_PAN -> {
                    rig.freeOffset = Vec3(6f, -5f, 2f)
                    rig.yaw = -0.7f
                }

                else -> error("Unexpected mode $mode")
            }

            // Compute exact undamped target pose (dtSeconds = Float.NaN leaves damping untouched).
            val targetPose = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
            val initialEyeError = (targetPose.eye - startPose.eye).length()
            assertTrue("$mode target must differ from start pose", initialEyeError > 1f)

            var prevEyeError = initialEyeError
            var prevCenterError = (targetPose.center - startPose.center).length()
            var lastPose = startPose
            repeat(60) { step ->
                val stepped = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight, dtSeconds = 1f / 60f)
                assertPoseFinite(stepped)
                val eyeError = (targetPose.eye - stepped.eye).length()
                val centerError = (targetPose.center - stepped.center).length()
                if (step == 0) {
                    assertTrue(
                        "$mode first damped step must not snap instantaneously (err=$eyeError, init=$initialEyeError)",
                        eyeError > initialEyeError * 0.5f && eyeError < initialEyeError,
                    )
                }
                assertTrue(
                    "$mode eye error must decrease monotonically (step=$step, cur=$eyeError, prev=$prevEyeError)",
                    eyeError <= prevEyeError + 1e-4f,
                )
                assertTrue(
                    "$mode center error must decrease monotonically (step=$step, cur=$centerError, prev=$prevCenterError)",
                    centerError <= prevCenterError + 1e-4f,
                )
                prevEyeError = eyeError
                prevCenterError = centerError
                lastPose = stepped
            }
            assertTrue(
                "$mode must converge close to target after 1s (remaining=${(targetPose.eye - lastPose.eye).length()})",
                (targetPose.eye - lastPose.eye).length() < 0.05f,
            )
            assertTrue(
                "$mode center must converge close to target after 1s",
                (targetPose.center - lastPose.center).length() < 0.05f,
            )
        }
    }

    @Test
    fun exponentialDampingIsFrameRateIndependent() {
        val avatarPos = Vec3(100f, 100f, 20f)
        val eyeHeight = 1.62f

        val rig60 = CameraRig().apply {
            yaw = 0f
            pitch = 0.25f
            distance = 6f
        }
        val rig120 = CameraRig().apply {
            yaw = 0f
            pitch = 0.25f
            distance = 6f
        }
        val _ = rig60.resolveMono(avatarPos, eyeHeight, dtSeconds = 1f / 60f)
        val _ = rig120.resolveMono(avatarPos, eyeHeight, dtSeconds = 1f / 120f)

        rig60.yaw = 1.2f
        rig60.distance = 12f
        rig120.yaw = 1.2f
        rig120.distance = 12f

        // Advance both rigs by the exact same elapsed duration (0.1s).
        var pose60 = rig60.resolveMono(avatarPos, eyeHeight, dtSeconds = 0.05f)
        pose60 = rig60.resolveMono(avatarPos, eyeHeight, dtSeconds = 0.05f)

        var pose120 = rig120.resolveMono(avatarPos, eyeHeight, dtSeconds = 0.025f)
        repeat(3) {
            pose120 = rig120.resolveMono(avatarPos, eyeHeight, dtSeconds = 0.025f)
        }

        assertEquals(pose60.eye.x, pose120.eye.x, 1e-4f)
        assertEquals(pose60.eye.y, pose120.eye.y, 1e-4f)
        assertEquals(pose60.eye.z, pose120.eye.z, 1e-4f)
        assertEquals(pose60.center.x, pose120.center.x, 1e-4f)
        assertEquals(pose60.center.y, pose120.center.y, 1e-4f)
        assertEquals(pose60.center.z, pose120.center.z, 1e-4f)
    }

    @Test
    fun dampingResetsImmediatelyOnDiscontinuityMouselookFlycamAndExplicitReset() {
        val eyeHeight = 1.62f

        // 1. Large discontinuity (> 64m) snaps immediately.
        val jumpRig = CameraRig()
        val _ = jumpRig.resolveMono(Vec3(20f, 20f, 20f), eyeHeight, dtSeconds = 1f / 60f)
        val teleportPos = Vec3(150f, 150f, 25f)
        val expectedTeleport = jumpRig.resolveMono(teleportPos, eyeHeight)
        val actualTeleport = jumpRig.resolveMono(teleportPos, eyeHeight, dtSeconds = 1f / 60f)
        assertEquals(expectedTeleport.eye.x, actualTeleport.eye.x, 1e-4f)
        assertEquals(expectedTeleport.eye.y, actualTeleport.eye.y, 1e-4f)
        assertEquals(expectedTeleport.eye.z, actualTeleport.eye.z, 1e-4f)

        // 2. Explicit resetMotionDamping() (e.g., region teleport) snaps immediately.
        val resetRig = CameraRig()
        val _ = resetRig.resolveMono(Vec3(50f, 50f, 20f), eyeHeight, dtSeconds = 1f / 60f)
        resetRig.resetMotionDamping()
        val movedPos = Vec3(60f, 50f, 20f)
        val expectedAfterReset = resetRig.resolveMono(movedPos, eyeHeight)
        val actualAfterReset = resetRig.resolveMono(movedPos, eyeHeight, dtSeconds = 1f / 60f)
        assertEquals(expectedAfterReset.eye.x, actualAfterReset.eye.x, 1e-4f)
        assertEquals(expectedAfterReset.eye.y, actualAfterReset.eye.y, 1e-4f)
        assertEquals(expectedAfterReset.eye.z, actualAfterReset.eye.z, 1e-4f)

        // 3. MOUSELOOK skips damping and resets integrator on entry so head tracking never lags.
        val mlRig = CameraRig()
        val _ = mlRig.resolveMono(Vec3(100f, 100f, 20f), eyeHeight, dtSeconds = 1f / 60f)
        mlRig.mode = CameraMode.MOUSELOOK
        val mlPos1 = Vec3(102f, 100f, 20f)
        val mlPose1 = mlRig.resolveMono(mlPos1, eyeHeight, dtSeconds = 1f / 60f)
        assertEquals(102f, mlPose1.eye.x, 1e-4f)
        val mlPos2 = Vec3(105f, 103f, 20f)
        val mlPose2 = mlRig.resolveMono(mlPos2, eyeHeight, dtSeconds = 1f / 60f)
        assertEquals(105f, mlPose2.eye.x, 1e-4f)
        assertEquals(103f, mlPose2.eye.y, 1e-4f)

        // 4. FLYCAM skips damping and resets integrator on entry.
        val flyRig = CameraRig()
        val _ = flyRig.resolveMono(Vec3(100f, 100f, 20f), eyeHeight, dtSeconds = 1f / 60f)
        flyRig.mode = CameraMode.FLYCAM
        val flyPose1 = flyRig.resolveMono(Vec3(100f, 100f, 20f), eyeHeight, dtSeconds = 1f / 60f)
        assertPoseFinite(flyPose1)
        flyRig.stepFlycam(dtSeconds = 0.05f, forwardInput = 1f)
        val flyPose2 = flyRig.resolveMono(Vec3(100f, 100f, 20f), eyeHeight, dtSeconds = 1f / 60f)
        assertEquals(flyRig.flycamEyePosition.x, flyPose2.eye.x, 1e-4f)
        assertEquals(flyRig.flycamEyePosition.y, flyPose2.eye.y, 1e-4f)
        assertEquals(flyRig.flycamEyePosition.z, flyPose2.eye.z, 1e-4f)
    }

    @Test
    fun loadedTerrainClampsThirdPersonEyeAboveGroundAndPreservesLookVector() {
        // Populate patch (6, 6) covering x=[96..111], y=[96..111] with a 30m hill.
        val hm = flatHeightmapPatch(patchX = 6, patchY = 6, height = 30f)
        val sampler: (Float, Float) -> Float? = { x, y -> hm.sampleBilinear(x, y) }

        val avatarPos = Vec3(105f, 104f, 20f)
        val eyeHeight = 1.62f

        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
            val rig = CameraRig()
            rig.mode = mode
            rig.yaw = 0f // eye at x = 105 - 5 = 100 (inside patch 6,6)
            rig.pitch = 0f
            rig.distance = 5f
            if (mode == CameraMode.FOCUS) {
                rig.focusTarget = CameraFocusTarget(fallbackPosition = Vec3(105f, 104f, 21.62f))
            }

            val pose = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight, terrainHeightAt = sampler)
            assertPoseFinite(pose)
            assertEquals("$mode eye.z must lift to terrainZ + 0.5f", 30.5f, pose.eye.z, 1e-4f)
            val fwd = pose.center - pose.eye
            assertTrue("$mode forward vector must remain non-degenerate", fwd.length() > 1e-3f)
        }

        // Degenerate case: eye lifted directly onto center (center.z == terrainZ + 0.5f, same xy).
        val degenerateRig = CameraRig().apply {
            mode = CameraMode.FOCUS
            focusTarget = CameraFocusTarget(fallbackPosition = Vec3(100f, 104f, 30.5f))
            yaw = 0f
            pitch = -0.45f
            distance = 1.2f
        }
        val degPose = degenerateRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight) { _, _ -> 30f }
        assertPoseFinite(degPose)
        assertTrue(degPose.eye.z >= 30.5f - 1e-4f)
        assertTrue((degPose.center - degPose.eye).length() > 1e-3f)
    }

    @Test
    fun unloadedTerrainPatchDoesNotSnapCameraToZero() {
        val emptyHeightmap = Heightmap()
        val rig = CameraRig().apply {
            yaw = 0f
            pitch = -0.3f
            distance = 5f
        }
        val avatarPos = Vec3(100f, 100f, -10f)
        val withoutTerrain = rig.resolveMono(avatarPos, avatarEyeHeight = 1.62f)
        val withEmptyTerrain = rig.resolveMono(
            avatarPos = avatarPos,
            avatarEyeHeight = 1.62f,
            terrainHeightAt = { x, y -> emptyHeightmap.sampleBilinear(x, y) },
        )
        assertEquals(withoutTerrain.eye.z, withEmptyTerrain.eye.z, 1e-4f)
        assertTrue("Unloaded patch must keep negative eye.z without snapping to 0m", withEmptyTerrain.eye.z < -5f)
    }

    @Test
    fun terrainClampingIsBypassedInMouselookFlycamAndWhenConstraintsDisabledWhileRlvaStillApplies() {
        val hm = flatHeightmapPatch(patchX = 6, patchY = 6, height = 40f)
        val sampler: (Float, Float) -> Float? = { x, y -> hm.sampleBilinear(x, y) }
        val avatarPos = Vec3(105f, 104f, 20f)
        val eyeHeight = 1.62f

        // 1. MOUSELOOK skips terrain clamping.
        val mlRig = CameraRig().apply { mode = CameraMode.MOUSELOOK }
        val mlPose = mlRig.resolveMono(avatarPos, eyeHeight, terrainHeightAt = sampler)
        assertEquals(21.62f, mlPose.eye.z, 1e-4f)

        // 2. FLYCAM skips terrain clamping.
        val flyRig = CameraRig().apply { mode = CameraMode.FLYCAM }
        val flyPose = flyRig.resolveMono(avatarPos, eyeHeight, terrainHeightAt = sampler)
        assertTrue("Flycam eye must not be clamped to 40.5m hill", flyPose.eye.z < 30f)

        // 3. disableCameraConstraints bypasses terrain clamping while preserving RLVa maxDistanceLimit.
        val unconstrainedRig = CameraRig().apply {
            yaw = 0f
            pitch = 0f
            distance = 10f
            applyDistanceLimits(minMeters = null, maxMeters = 4f)
            setDisableCameraConstraints(true)
        }
        val head = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + eyeHeight)
        val unconstrainedPose = unconstrainedRig.resolveMono(avatarPos, eyeHeight, terrainHeightAt = sampler)
        assertEquals(21.62f, unconstrainedPose.eye.z, 1e-4f)
        assertTrue(
            "RLVa maxDistanceLimit must still apply when disableCameraConstraints is true",
            (unconstrainedPose.eye - head).length() <= 4f + 1e-3f,
        )

        // 4. With constraints enabled and RLVa maxDistanceLimit active, terrain lift re-applies RLVa distance cap.
        val rlvaRig = CameraRig().apply {
            yaw = 0f
            pitch = 0f
            distance = 4f
            applyDistanceLimits(minMeters = null, maxMeters = 4f)
            setDisableCameraConstraints(false)
        }
        val rlvaPose = rlvaRig.resolveMono(avatarPos, eyeHeight, terrainHeightAt = sampler)
        assertPoseFinite(rlvaPose)
        val distToHead = (rlvaPose.eye - head).length()
        assertTrue(
            "RLVa maxDistanceLimit (4m) must remain enforced after terrain clamping (dist=$distToHead)",
            distToHead <= 4f + 1e-3f,
        )
        assertTrue("Eye should still be lifted upward toward terrain clearance", rlvaPose.eye.z > head.z)
        assertTrue("Forward look vector must remain valid", (rlvaPose.center - rlvaPose.eye).length() > 1e-3f)
    }

    @Test
    fun copyFromPreservesMotionDampingState() {
        val avatarPos = Vec3(100f, 100f, 20f)
        val eyeHeight = 1.62f
        val source = CameraRig().apply {
            yaw = 0f
            pitch = 0.2f
            distance = 6f
        }
        val _ = source.resolveMono(avatarPos, eyeHeight, dtSeconds = 1f / 60f)
        source.yaw = 1.0f
        val step1 = source.resolveMono(avatarPos, eyeHeight, dtSeconds = 1f / 60f)

        val dest = CameraRig()
        dest.copyFrom(source)
        val step2Source = source.resolveMono(avatarPos, eyeHeight, dtSeconds = 1f / 60f)
        val step2Dest = dest.resolveMono(avatarPos, eyeHeight, dtSeconds = 1f / 60f)

        assertTrue((step2Dest.eye - step1.eye).length() > 1e-4f)
        assertEquals(step2Source.eye.x, step2Dest.eye.x, 1e-4f)
        assertEquals(step2Source.eye.y, step2Dest.eye.y, 1e-4f)
        assertEquals(step2Source.eye.z, step2Dest.eye.z, 1e-4f)
    }
}
