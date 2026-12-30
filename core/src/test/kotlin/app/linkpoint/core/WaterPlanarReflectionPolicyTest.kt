package app.linkpoint.core

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterPlanarReflectionPolicyTest {

    @Test
    fun renderTierPolicyGatesWaterPlanarReflectionOffOnConstrainedDevices() {
        assertFalse(RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).allowWaterPlanarReflection)
        assertTrue(RenderTierPolicy.forTier(DeviceTier.STANDARD).allowWaterPlanarReflection)
        assertTrue(RenderTierPolicy.forTier(DeviceTier.HIGH_END).allowWaterPlanarReflection)
    }

    @Test
    fun shouldRunWaterPlanarReflectionPassEnforcesTierPresetPowerPipAndClearanceGates() {
        assertTrue(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                shadowDetail = 0,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                showWater = false,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                isolatedObject = true,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                pictureInPictureMode = true,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                batterySaver = true,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                powerPolicy = FilamentPowerLoadPolicy(thermalThrottling = true),
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                powerPolicy = FilamentPowerLoadPolicy(batterySaverEnabled = true),
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 22f,
                waterHeight = 20f,
                allowWaterPlanarReflection = false,
            ),
        )
        // Underwater and at/below waterHeight + clearance (0.05m) are gated off.
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 19.5f,
                waterHeight = 20f,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 20.05f,
                waterHeight = 20f,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = 20.06f,
                waterHeight = 20f,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRunWaterPlanarReflectionPass(
                cameraZ = Float.NaN,
                waterHeight = 20f,
            ),
        )
    }

    @Test
    fun shouldReleaseWaterPlanarReflectionTargetReleasesWhenGatedOff() {
        assertFalse(
            FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                shadowDetail = 2,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                shadowDetail = 0,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                shadowDetail = 2,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                shadowDetail = 2,
                powerPolicy = FilamentPowerLoadPolicy(thermalThrottling = true),
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                shadowDetail = 2,
                pictureInPictureMode = true,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                shadowDetail = 2,
                allowWaterPlanarReflection = false,
            ),
        )
    }

    @Test
    fun shouldRedrawWaterPlanarReflectionPassEnforcesCadenceWaterHeightAndSnapRules() {
        val basePose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(138f, 128f, 22f),
            up = Vec3(0f, 0f, 1f),
        )
        // Invalid target or inactive previous frame triggers immediate redraw.
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = false,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = basePose,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = false,
                framesSinceLastRedraw = 0,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = basePose,
            ),
        )
        // Water height change triggers immediate redraw.
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousWaterHeight = 20f,
                currentWaterHeight = 20.5f,
                previousPose = basePose,
                currentPose = basePose,
            ),
        )
        // Stationary camera reuses cached target until MAX_STALE_FRAMES.
        assertFalse(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = FilamentRenderPolicy.WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES - 1,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = basePose,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = FilamentRenderPolicy.WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = basePose,
            ),
        )
        // Moving camera under moderate load throttles to every 2nd frame.
        val movedPose = basePose.copy(
            eye = Vec3(128.2f, 128f, 25f),
            center = Vec3(138.2f, 128f, 22f),
        )
        assertFalse(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 1,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = movedPose,
                moderateLoad = true,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 2,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = movedPose,
                moderateLoad = true,
            ),
        )
        // Large camera snap bypasses moderate-load cadence throttling.
        val snappedPose = basePose.copy(
            eye = Vec3(132f, 128f, 25f),
            center = Vec3(142f, 128f, 22f),
        )
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = snappedPose,
                moderateLoad = true,
            ),
        )
    }

    @Test
    fun waterPlanarReflectionPassRedrawsImmediatelyOnFovRollAndDegenerateUpAndReusesSubEpsilonJitter() {
        val basePose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(138f, 128f, 22f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )

        val immediateRedrawPoses = listOf(
            basePose.copy(fovYDegrees = 45f),
            basePose.copy(fovYDegrees = Float.NaN),
            basePose.copy(up = Vec3(0f, 0.03f, 1f)),
            basePose.copy(up = Vec3(0f, 0f, 0f)),
            basePose.copy(up = Vec3(Float.NaN, 0f, 1f)),
            basePose.copy(up = Vec3(0f, Float.POSITIVE_INFINITY, 1f)),
        )
        for (pose in immediateRedrawPoses) {
            assertTrue(
                FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                    hasValidTarget = true,
                    wasActivePreviousFrame = true,
                    framesSinceLastRedraw = 0,
                    previousWaterHeight = 20f,
                    currentWaterHeight = 20f,
                    previousPose = basePose,
                    currentPose = pose,
                    moderateLoad = true,
                ),
            )
        }
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose.copy(up = Vec3(Float.NaN, 0f, 1f)),
                currentPose = basePose,
                moderateLoad = true,
            ),
        )

        // Sub-epsilon up jitter (1 - dot ~= 5e-5 < 2e-4) keeps stationary reuse.
        val subEpsilonUpPose = basePose.copy(up = Vec3(0f, 0.01f, 1f))
        assertFalse(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = FilamentRenderPolicy.WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES - 1,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = basePose,
                currentPose = subEpsilonUpPose,
                moderateLoad = false,
            ),
        )
    }

    @Test
    fun reflectCameraPoseAndObliqueProjectionAcrossWaterPlaneZEqualsWaterHeight() {
        val waterHeight = 20f
        val planePoint = Vec3(100f, 50f, waterHeight)
        val planeNormal = Vec3(0f, 0f, 1f)
        val mainPose = CameraPose(
            eye = Vec3(100f, 50f, 25f),
            center = Vec3(110f, 50f, 20f),
            up = Vec3(0f, 0f, 1f),
        )
        val reflected = PlanarMirrorMath.reflectCameraPose(mainPose, planePoint, planeNormal)
        // Eye at z=25 reflects across z=20 to z=15; center on z=20 stays on z=20; up flips to -Z.
        assertEquals(100f, reflected.eye.x, 1e-4f)
        assertEquals(50f, reflected.eye.y, 1e-4f)
        assertEquals(15f, reflected.eye.z, 1e-4f)
        assertEquals(110f, reflected.center.x, 1e-4f)
        assertEquals(50f, reflected.center.y, 1e-4f)
        assertEquals(20f, reflected.center.z, 1e-4f)
        assertEquals(0f, reflected.up.x, 1e-4f)
        assertEquals(0f, reflected.up.y, 1e-4f)
        assertEquals(-1f, reflected.up.z, 1e-4f)

        val standardProj = PlanarMirrorMath.buildPerspectiveProjectionMatrix(
            fovYDegrees = 60.0,
            aspect = 16.0 / 9.0,
            near = 0.1,
            far = 512.0,
        )
        val oblique = PlanarMirrorMath.buildObliqueProjectionMatrix(
            reflectedPose = reflected,
            planePoint = planePoint,
            planeNormal = planeNormal,
            standardProjection = standardProj,
        )
        assertNotNull("Downward water view should produce a valid oblique projection matrix", oblique)
        // Rows 1, 2, and 4 remain bit-identical to standardProj so UV projection is preserved.
        for (idx in intArrayOf(0, 1, 3, 4, 5, 7, 8, 9, 11, 12, 13, 15)) {
            assertEquals(standardProj[idx], oblique!![idx], 1e-12)
        }

        // Grazing horizontal view nearly parallel to z = waterHeight falls back to null.
        val grazingPose = CameraPose(
            eye = Vec3(100f, 50f, 25f),
            center = Vec3(200f, 50f, 25f),
            up = Vec3(0f, 0f, 1f),
        )
        val grazingReflected = PlanarMirrorMath.reflectCameraPose(grazingPose, planePoint, planeNormal)
        val grazingOblique = PlanarMirrorMath.buildObliqueProjectionMatrix(
            reflectedPose = grazingReflected,
            planePoint = planePoint,
            planeNormal = planeNormal,
            standardProjection = standardProj,
        )
        assertNull("Grazing horizontal view must fall back to standard perspective projection", grazingOblique)
    }

    @Test
    fun shouldUseWaterPlanarReflectionShadowsEnforcesTierLoadAndShadowDetailGates() {
        assertTrue(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = false,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaver = true,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                powerPolicy = FilamentPowerLoadPolicy(gpuOverloaded = true),
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                powerPolicy = FilamentPowerLoadPolicy(thermalThrottling = true),
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                powerPolicy = FilamentPowerLoadPolicy(conserveMode = true),
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                shadowDetail = 0,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                shadowDetail = 2,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                shadowDetail = 2,
                deviceTier = DeviceTier.STANDARD,
                gpuOverloaded = true,
            ),
        )
    }

    @Test
    fun markingWaterPlanarReflectionTargetDirtyOnShadowToggleForcesImmediateRedraw() {
        val stationaryPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(138f, 128f, 22f),
            up = Vec3(0f, 0f, 1f),
        )
        var waterPlanarReflectionTargetValid = true

        // Stationary frame with valid cached target does not churn.
        assertFalse(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = waterPlanarReflectionTargetValid,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = stationaryPose,
                currentPose = stationaryPose,
            ),
        )

        // Shadow state transition marks waterPlanarReflectionTargetValid = false.
        waterPlanarReflectionTargetValid = false

        // Next visible frame forces an immediate redraw even with identical camera pose and water height.
        assertTrue(
            FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
                hasValidTarget = waterPlanarReflectionTargetValid,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousWaterHeight = 20f,
                currentWaterHeight = 20f,
                previousPose = stationaryPose,
                currentPose = stationaryPose,
            ),
        )
    }
}
