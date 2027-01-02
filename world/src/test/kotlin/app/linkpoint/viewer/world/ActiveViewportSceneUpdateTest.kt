package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.SHADOW_SPLIT_EXPONENT_DEFAULT
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.resolveSunShadowOptions
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.SecondaryPassVisibilityVolumes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM behavioral tests verifying active viewport context resolution and downstream culling,
 * occlusion, reflection, sky pixel angle, sun-shadow sizing, and throttle-invalidation behavior
 * when a portrait phone drives a widescreen external display in external-display-only mode.
 */
class ActiveViewportSceneUpdateTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveActiveViewportContextUsesExternalDimensionsInExternalOnlyModeWithoutMutatingPrimary() {
        val primaryWidth = 1080
        val primaryHeight = 2400
        val primaryAspect = primaryWidth.toDouble() / primaryHeight

        val externalCtx = resolveActiveViewportContext(
            externalDisplayOnlyMode = true,
            primaryWidth = primaryWidth,
            primaryHeight = primaryHeight,
            primaryAspect = primaryAspect,
            externalWidth = 1920,
            externalHeight = 1080,
        )

        assertEquals(1920, externalCtx.width)
        assertEquals(1080, externalCtx.height)
        assertEquals(16.0 / 9.0, externalCtx.aspect, 1e-6)

        val primaryCtx = resolveActiveViewportContext(
            externalDisplayOnlyMode = false,
            primaryWidth = primaryWidth,
            primaryHeight = primaryHeight,
            primaryAspect = primaryAspect,
            externalWidth = 1920,
            externalHeight = 1080,
        )

        assertEquals(primaryWidth, primaryCtx.width)
        assertEquals(primaryHeight, primaryCtx.height)
        assertEquals(primaryAspect, primaryCtx.aspect, 1e-6)
    }

    @Test
    fun resolveActiveViewportContextFallsBackToPrimaryWhenExternalDimensionsNotReady() {
        val primaryAspect = 1080.0 / 2400.0
        val ctx = resolveActiveViewportContext(
            externalDisplayOnlyMode = true,
            primaryWidth = 1080,
            primaryHeight = 2400,
            primaryAspect = primaryAspect,
            externalWidth = 0,
            externalHeight = 0,
        )

        assertEquals(1080, ctx.width)
        assertEquals(2400, ctx.height)
        assertEquals(primaryAspect, ctx.aspect, 1e-6)
    }

    @Test
    fun widescreenExternalViewportPreservesEdgeObjectsAndProducesDistinctOcclusionAndReflectionFrustums() {
        val pose = CameraPose(
            eye = Vec3(0f, 0f, 25f),
            center = Vec3(10f, 0f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val portraitCtx = resolveActiveViewportContext(
            externalDisplayOnlyMode = false,
            primaryWidth = 1080,
            primaryHeight = 2400,
            primaryAspect = 1080.0 / 2400.0,
            externalWidth = 1920,
            externalHeight = 1080,
        )
        val externalCtx = resolveActiveViewportContext(
            externalDisplayOnlyMode = true,
            primaryWidth = 1080,
            primaryHeight = 2400,
            primaryAspect = 1080.0 / 2400.0,
            externalWidth = 1920,
            externalHeight = 1080,
        )

        val portraitAspect = resolveSafeViewportAspect(portraitCtx.aspect)
        val externalAspect = resolveSafeViewportAspect(externalCtx.aspect)

        val portraitCuller = FrustumCuller.fromCamera(pose = pose, aspect = portraitAspect, near = 0.2f, far = 256f)
        val externalCuller = FrustumCuller.fromCamera(pose = pose, aspect = externalAspect, near = 0.2f, far = 256f)

        // Object 10m ahead and 7m laterally: outside 9:20 portrait horizontal frustum, inside 16:9 widescreen frustum.
        val edgeObjectX = 10f
        val edgeObjectY = 7f
        val edgeObjectZ = 25f
        val radius = 0.5f
        assertFalse(
            "Portrait phone frustum clips widescreen edge object",
            portraitCuller.intersectsSphere(edgeObjectX, edgeObjectY, edgeObjectZ, radius),
        )
        assertTrue(
            "Widescreen external frustum keeps edge object visible",
            externalCuller.intersectsSphere(edgeObjectX, edgeObjectY, edgeObjectZ, radius),
        )

        val portraitWaterReflection = SecondaryPassVisibilityVolumes.buildWaterReflectionFrustum(
            cameraPose = pose,
            waterHeight = 20f,
            cullFovDegrees = 68f,
            aspect = portraitAspect,
            cameraNear = 0.2f,
            far = 256f,
        )
        val externalWaterReflection = SecondaryPassVisibilityVolumes.buildWaterReflectionFrustum(
            cameraPose = pose,
            waterHeight = 20f,
            cullFovDegrees = 68f,
            aspect = externalAspect,
            cameraNear = 0.2f,
            far = 256f,
        )
        assertFalse(
            "Portrait reflection frustum clips reflected widescreen edge object",
            portraitWaterReflection.intersectsSphere(edgeObjectX, edgeObjectY, 15f, radius),
        )
        assertTrue(
            "Widescreen reflection frustum retains reflected edge object",
            externalWaterReflection.intersectsSphere(edgeObjectX, edgeObjectY, 15f, radius),
        )

        val portraitVp = FloatArray(16)
        val externalVp = FloatArray(16)
        assertTrue(OcclusionViewProj.buildFromCamera(pose, portraitAspect, 0.2f, 256f, portraitVp))
        assertTrue(OcclusionViewProj.buildFromCamera(pose, externalAspect, 0.2f, 256f, externalVp))

        // Project the lateral edge object into NDC X using each column-major view-projection matrix:
        // clipped (|ndcX| > 1) in 9:20 portrait, visible (|ndcX| < 1) in 16:9 widescreen.
        fun projectNdcX(vp: FloatArray, x: Float, y: Float, z: Float): Float {
            val clipX = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
            val clipW = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
            return clipX / clipW
        }

        val portraitNdcX = kotlin.math.abs(projectNdcX(portraitVp, edgeObjectX, edgeObjectY, edgeObjectZ))
        val externalNdcX = kotlin.math.abs(projectNdcX(externalVp, edgeObjectX, edgeObjectY, edgeObjectZ))
        assertTrue("Portrait occlusion VP clips edge object (|ndcX|=$portraitNdcX)", portraitNdcX > 1f)
        assertTrue("Widescreen occlusion VP keeps edge object in bounds (|ndcX|=$externalNdcX)", externalNdcX < 1f)
        assertNotEquals(portraitNdcX, externalNdcX, 0.1f)
    }

    @Test
    fun activeViewportDrivesBackgroundCullingSkyPixelAngleStereoAspectAndSunShadowOptions() {
        val pose = CameraPose(
            eye = Vec3(0f, 0f, 25f),
            center = Vec3(10f, 0f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )

        val externalCtx = resolveActiveViewportContext(
            externalDisplayOnlyMode = true,
            primaryWidth = 1080,
            primaryHeight = 2400,
            primaryAspect = 1080.0 / 2400.0,
            externalWidth = 1920,
            externalHeight = 1080,
        )

        val bgParams = CubemapCaptureCoordinator.resolveCullingParams(
            cubemapOverride = null,
            monoPose = pose,
            monoCamPos = pose.eye,
            stereoEyes = null,
            stereoPreviewEnabled = false,
            viewportWidth = externalCtx.width,
            viewportHeight = externalCtx.height,
            fovDegrees = 60f,
        )
        assertEquals(1080, bgParams.viewportHeightPx)
        assertFalse(bgParams.bypassBackgroundPrepCache)

        assertEquals(
            (Math.toRadians(60.0) / 1080.0).toFloat(),
            resolveSkyPixelAngleRadians(externalCtx.height),
            1e-7f,
        )
        assertEquals(
            (960f / 1080f),
            resolveActiveStereoAspect(externalCtx.width, externalCtx.height),
            1e-6f,
        )

        val lightDir = Vec3(0f, -0.5f, -0.866f)
        val up = Vec3(0f, 0f, 1f)
        val left = Vec3(0f, 1f, 0f)
        val externalShadows = resolveSunShadowOptions(
            viewportWidth = externalCtx.width,
            viewportHeight = externalCtx.height,
            nearClip = 0.2f,
            farClip = 128f,
            cameraFar = 512f,
            splitExponent = SHADOW_SPLIT_EXPONENT_DEFAULT,
            lightDir = lightDir,
            up = up,
            leftAxis = left,
        )
        val smallExternalShadows = resolveSunShadowOptions(
            viewportWidth = 1280,
            viewportHeight = 720,
            nearClip = 0.2f,
            farClip = 128f,
            cameraFar = 512f,
            splitExponent = SHADOW_SPLIT_EXPONENT_DEFAULT,
            lightDir = lightDir,
            up = up,
            leftAxis = left,
        )
        assertTrue(externalShadows.mapSize >= smallExternalShadows.mapSize)
    }

    @Test
    fun resizeAndModeToggleInvalidationTriggersImmediateEnvironmentSync() {
        assertFalse(
            shouldInvalidateViewportEnvironmentAndShadows(
                previousWidth = 1920,
                previousHeight = 1080,
                nextWidth = 1920,
                nextHeight = 1080,
            ),
        )
        assertTrue(
            shouldInvalidateViewportEnvironmentAndShadows(
                previousWidth = 1920,
                previousHeight = 1080,
                nextWidth = 2560,
                nextHeight = 1440,
            ),
        )
        assertTrue(
            shouldInvalidateViewportEnvironmentAndShadows(
                previousWidth = 1920,
                previousHeight = 1080,
                nextWidth = 1920,
                nextHeight = 1200,
            ),
        )

        // When lastEnv is recent, environment sync is throttled.
        val nowNanos = 5_000_000_000L
        assertTrue(
            shouldThrottleEnvironmentSync(
                nowNanos = nowNanos,
                lastEnvNanos = nowNanos - 100_000_000L,
                lastSyncedDynamicSkyIbl = true,
                dynamicSkyIbl = true,
            ),
        )
        // Resetting lastEnv to 0L on externalDisplayOnlyMode toggle or external surface resize bypasses throttling.
        assertFalse(
            shouldThrottleEnvironmentSync(
                nowNanos = nowNanos,
                lastEnvNanos = 0L,
                lastSyncedDynamicSkyIbl = true,
                dynamicSkyIbl = true,
            ),
        )
    }
}
