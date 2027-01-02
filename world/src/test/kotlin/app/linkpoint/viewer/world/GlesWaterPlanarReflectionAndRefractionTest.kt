package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.Env
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RefractionMode
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.scene.WaterPrimRefraction
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesOffscreenGlHooks
import app.linkpoint.viewer.world.gles.GlesPlanarReflectionCullingState
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTransparentSortScratch
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.GlesWaterPlanarReflectionPass
import app.linkpoint.viewer.world.gles.GlesWaterPrimRenderer
import app.linkpoint.viewer.world.gles.MAX_GL_ERROR_DRAIN_ITERATIONS
import app.linkpoint.viewer.world.gles.combineGlesReflectionCacheVersion
import app.linkpoint.viewer.world.gles.filterDrawItemsForMainPass
import app.linkpoint.viewer.world.gles.filterOpaqueDrawItemsForReflectionPass
import app.linkpoint.viewer.world.gles.filterTransparentDrawItemsForReflectionPass
import app.linkpoint.viewer.world.gles.handleGlesWaterPlanarReflectionDisabled
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.shouldUseGlesWaterRefraction
import app.linkpoint.viewer.world.gles.sortTransparentDrawItemsBackToFront
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin behavioral JVM unit tests covering:
 * - planar water reflection matrix math and half-res target sizing,
 * - tier, Battery Saver, GPU overload, underwater, stereo, cubemap, PiP, and ES 2.0 gating,
 * - `GlesPostBloomPass` pre-water refraction + depth allocation rules,
 * - `GlesWaterPrimRenderer` `WaterPrimRefraction` sync and eye-side resolution,
 * - ES 3.0 and ES 2.0 water and opaque clip shader contracts.
 */
class GlesWaterPlanarReflectionAndRefractionTest {
    private fun transformVec4(
        m: FloatArray,
        x: Float,
        y: Float,
        z: Float,
        w: Float = 1f,
    ): FloatArray = floatArrayOf(
        m[0] * x + m[4] * y + m[8] * z + m[12] * w,
        m[1] * x + m[5] * y + m[9] * z + m[13] * w,
        m[2] * x + m[6] * y + m[10] * z + m[14] * w,
        m[3] * x + m[7] * y + m[11] * z + m[15] * w,
    )

    private fun det3x3(m: FloatArray): Float = m[0] * (m[5] * m[10] - m[9] * m[6]) -
        m[4] * (m[1] * m[10] - m[9] * m[2]) +
        m[8] * (m[1] * m[6] - m[5] * m[2])

    @Test
    fun planarReflectionMatrixReflectsAcrossWaterPlaneWithNegativeDeterminant() {
        val waterHeight = 20f
        val refl = FloatArray(16)
        GlesWaterPlanarReflectionPass.buildReflectionMatrix(waterHeight, refl)

        // Reflection flips handedness (det = -1), requiring GL_CW front-face winding.
        assertEquals(-1f, det3x3(refl), 1e-6f)

        // Points on the water plane z = 20 are invariant.
        val onPlane = transformVec4(refl, 128f, 64f, 20f)
        assertArrayEquals(floatArrayOf(128f, 64f, 20f, 1f), onPlane, 1e-5f)

        // Point 12m above water reflects to 12m below water (z = 8).
        val above = transformVec4(refl, 100f, 150f, 32f)
        assertArrayEquals(floatArrayOf(100f, 150f, 8f, 1f), above, 1e-5f)

        // Reflection is an involution: M * M = I.
        val squared = FloatArray(16)
        GlesWaterPlanarReflectionPass.multiplyMat4(refl, refl, squared)
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        assertArrayEquals(identity, squared, 1e-5f)
    }

    @Test
    fun mirroredViewProjMatchesMainViewProjOnWaterPlaneAndMirrorsSkyZ() {
        val waterHeight = 20f
        // Simple translated view matrix + simple perspective-like matrix (pure Kotlin, no Android SDK).
        val view = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 0f, -1f, 0f,
            0f, 1f, 0f, 0f,
            -128f, -30f, 100f, 1f,
        )
        val proj = floatArrayOf(
            1.2f, 0f, 0f, 0f,
            0f, 1.8f, 0f, 0f,
            0f, 0f, -1.001f, -1f,
            0f, 0f, -0.5f, 0f,
        )
        val mainVp = FloatArray(16)
        GlesWaterPlanarReflectionPass.multiplyMat4(proj, view, mainVp)

        val mirroredView = FloatArray(16)
        val mirroredVp = FloatArray(16)
        GlesWaterPlanarReflectionPass.buildMirroredViewProj(view, proj, waterHeight, mirroredView, mirroredVp)

        // Any point on the water plane projects identically in main and mirrored passes.
        val mainClip = transformVec4(mainVp, 134f, 140f, waterHeight)
        val reflClip = transformVec4(mirroredVp, 134f, 140f, waterHeight)
        assertArrayEquals(mainClip, reflClip, 1e-4f)

        // An object 5m above water projects to the same clip position as its mirror 5m below water in mainVp.
        val reflectedPointInMain = transformVec4(mainVp, 134f, 140f, waterHeight - 5f)
        val objectInMirrored = transformVec4(mirroredVp, 134f, 140f, waterHeight + 5f)
        assertArrayEquals(reflectedPointInMain, objectInMirrored, 1e-4f)

        // Sky dome reflection negates Z while preserving X and Y and zeroing translation.
        val skyView = view.copyOf().also {
            it[12] = 0f
            it[13] = 0f
            it[14] = 0f
        }
        val mirroredSkyView = FloatArray(16)
        val mirroredSkyVp = FloatArray(16)
        GlesWaterPlanarReflectionPass.buildMirroredSkyViewProj(skyView, proj, mirroredSkyView, mirroredSkyVp)
        val mainSkyClip = transformVec4(
            FloatArray(16).also { GlesWaterPlanarReflectionPass.multiplyMat4(proj, skyView, it) },
            0.3f,
            0.8f,
            -0.5f,
        )
        val reflSkyClip = transformVec4(mirroredSkyVp, 0.3f, 0.8f, 0.5f)
        assertArrayEquals(mainSkyClip, reflSkyClip, 1e-4f)
    }

    @Test
    fun planarReflectionTargetDimensionsScaleHalfResAndCapAtMaxDim() {
        assertEquals(0 to 0, GlesWaterPlanarReflectionPass.computeTargetDimensions(0, 1080))
        assertEquals(540 to 960, GlesWaterPlanarReflectionPass.computeTargetDimensions(1080, 1920))
        // 4K viewport (3840x2160) half-res would be 1920x1080 -> capped at 1024 on long side.
        val (w, h) = GlesWaterPlanarReflectionPass.computeTargetDimensions(3840, 2160)
        assertEquals(GlesWaterPlanarReflectionPass.MAX_TARGET_DIM, w)
        assertEquals(576, h)
    }

    @Test
    fun planarReflectionGatingRespectsAllTierPowerCameraAndModeGuardrails() {
        fun eligible(
            isEs3: Boolean = true,
            fboBroken: Boolean = false,
            batterySaver: Boolean = false,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            allowOptionalPostFx: Boolean = true,
            allowPlanarMirrorsBudget: Boolean = true,
            gpuOverloaded: Boolean = false,
            pip: Boolean = false,
            stereo: Boolean = false,
            cubemap: Boolean = false,
            showWater: Boolean = true,
            isolatedLocalId: Long? = null,
            cameraZ: Float = 24f,
            waterHeight: Float = 20f,
            shadowDetail: Int = 1,
        ): Boolean = GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
            isEs3 = isEs3,
            fboBroken = fboBroken,
            optionalPostAllowed = isGlesOptionalPostAllowed(
                batterySaverEnabled = batterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = allowOptionalPostFx,
                gpuOverloaded = gpuOverloaded,
                thermalThrottling = false,
            ),
            pictureInPictureMode = pip,
            stereoPreviewEnabled = stereo,
            cubemapOverrideActive = cubemap,
            showWater = showWater,
            isolatedLocalId = isolatedLocalId,
            cameraZ = cameraZ,
            waterHeight = waterHeight,
            allowPlanarMirrorsBudget = allowPlanarMirrorsBudget,
            shadowDetail = shadowDetail,
        )

        assertTrue("Standard ES 3.0 above water must be eligible", eligible(deviceTier = DeviceTier.STANDARD))
        assertTrue("High-end ES 3.0 above water must be eligible", eligible(deviceTier = DeviceTier.HIGH_END))
        assertTrue("Positive shadowDetail = 1 must allow planar reflection", eligible(shadowDetail = 1))
        assertTrue("Positive shadowDetail = 2 must allow planar reflection", eligible(shadowDetail = 2))

        assertFalse("ES 2.0 must disable planar reflection", eligible(isEs3 = false))
        assertFalse("Broken FBO must disable planar reflection", eligible(fboBroken = true))
        assertFalse("Constrained tier must disable planar reflection", eligible(deviceTier = DeviceTier.CONSTRAINED))
        assertFalse("Battery Saver must disable planar reflection", eligible(batterySaver = true))
        assertFalse("GPU overload must disable planar reflection", eligible(gpuOverloaded = true))
        assertFalse("Governor optional post shedding must disable planar reflection", eligible(allowOptionalPostFx = false))
        assertFalse("Governor planar mirror budget shedding must disable planar reflection", eligible(allowPlanarMirrorsBudget = false))
        assertFalse("shadowDetail = 0 must disable planar reflection", eligible(shadowDetail = 0))
        assertFalse("Negative shadowDetail must disable planar reflection", eligible(shadowDetail = -1))
        assertFalse("GraphicsPreset.LOW must disable planar reflection", eligible(shadowDetail = GraphicsPreset.LOW.shadowDetail))
        assertFalse("GraphicsPreset.LOW_MID must disable planar reflection", eligible(shadowDetail = GraphicsPreset.LOW_MID.shadowDetail))
        assertFalse("PiP mode must disable planar reflection", eligible(pip = true))
        assertFalse("Stereo preview must disable planar reflection", eligible(stereo = true))
        assertFalse("Cubemap capture must disable planar reflection", eligible(cubemap = true))
        assertFalse("Hidden water must disable planar reflection", eligible(showWater = false))
        assertFalse("Isolated object view must disable planar reflection", eligible(isolatedLocalId = 42L))
        assertFalse("Underwater camera must disable planar reflection", eligible(cameraZ = 18f, waterHeight = 20f))
        assertFalse("Camera on water plane must disable planar reflection", eligible(cameraZ = 20.02f, waterHeight = 20f))

        // Verify integration with AdaptiveFrameGovernor FULL, BALANCED, and CONSERVE snapshots.
        val governor = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 2,
            stepUpThresholdFrames = 3,
            deviceTier = DeviceTier.STANDARD,
        )
        val fullBudget = governor.currentSnapshot
        assertEquals(AdaptiveFrameGovernor.BudgetTier.FULL, fullBudget.tier)
        assertTrue(
            "Governor FULL budget must allow water planar reflection on STANDARD",
            eligible(
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = fullBudget.allowOptionalPostFx,
                allowPlanarMirrorsBudget = fullBudget.allowPlanarMirrors,
            ),
        )

        val balancedBudget = governor.recordFrameTimeNanos(
            frameDurationNanos = 10_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedBudget.tier)
        assertTrue("BALANCED keeps optional post FX enabled", balancedBudget.allowOptionalPostFx)
        assertFalse("BALANCED disables planar mirrors", balancedBudget.allowPlanarMirrors)
        assertFalse(
            "Governor BALANCED budget must disable water planar reflection",
            eligible(
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = balancedBudget.allowOptionalPostFx,
                allowPlanarMirrorsBudget = balancedBudget.allowPlanarMirrors,
            ),
        )

        val conserveBudget = governor.recordFrameTimeNanos(
            frameDurationNanos = 10_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveBudget.tier)
        assertFalse(
            "Governor CONSERVE budget must disable water planar reflection",
            eligible(
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = conserveBudget.allowOptionalPostFx,
                allowPlanarMirrorsBudget = conserveBudget.allowPlanarMirrors,
            ),
        )
    }

    @Test
    fun waterRefractionGatingRespectsTierGovernorBatterySaverGpuOverloadPipEs2AndFbo() {
        fun eligible(
            isEs3: Boolean = true,
            fboBroken: Boolean = false,
            allowOffscreenPostProcessing: Boolean = true,
            batterySaver: Boolean = false,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            allowOptionalPostFx: Boolean = true,
            allowWaterRefractionBudget: Boolean = true,
            gpuOverloaded: Boolean = false,
            pip: Boolean = false,
            showWater: Boolean = true,
            isolatedLocalId: Long? = null,
        ): Boolean {
            val allowOptionalPost = allowOffscreenPostProcessing &&
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = batterySaver,
                    deviceTier = deviceTier,
                    allowOptionalPostFx = allowOptionalPostFx,
                    gpuOverloaded = gpuOverloaded,
                    thermalThrottling = false,
                ) && !pip
            return shouldUseGlesWaterRefraction(
                isEs3 = isEs3,
                fboBroken = fboBroken,
                allowOptionalPost = allowOptionalPost,
                deviceTier = deviceTier,
                allowWaterRefractionBudget = allowWaterRefractionBudget,
                showWater = showWater,
                isolatedLocalId = isolatedLocalId,
            )
        }

        assertTrue("Standard ES 3.0 in FULL budget must enable water refraction", eligible(deviceTier = DeviceTier.STANDARD))
        assertTrue("High-end ES 3.0 in FULL budget must enable water refraction", eligible(deviceTier = DeviceTier.HIGH_END))

        assertFalse("Constrained tier must disable water refraction", eligible(deviceTier = DeviceTier.CONSTRAINED))
        assertFalse(
            "Constrained tier must disable water refraction even if allowOptionalPost is forced true",
            shouldUseGlesWaterRefraction(
                isEs3 = true,
                fboBroken = false,
                allowOptionalPost = true,
                deviceTier = DeviceTier.CONSTRAINED,
                allowWaterRefractionBudget = true,
                showWater = true,
                isolatedLocalId = null,
            ),
        )
        assertFalse("Battery Saver must disable water refraction", eligible(batterySaver = true))
        assertFalse("GPU overload must disable water refraction", eligible(gpuOverloaded = true))
        assertFalse("PiP mode must disable water refraction", eligible(pip = true))
        assertFalse("Software renderer cap must disable water refraction", eligible(allowOffscreenPostProcessing = false))
        assertFalse("ES 2.0 must disable water refraction", eligible(isEs3 = false))
        assertFalse("Broken FBO must disable water refraction", eligible(fboBroken = true))
        assertFalse("Hidden water must disable water refraction", eligible(showWater = false))
        assertFalse("Isolated object view must disable water refraction", eligible(isolatedLocalId = 42L))

        // Verify integration with AdaptiveFrameGovernor FULL, BALANCED, and CONSERVE snapshots.
        val governor = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 2,
            stepUpThresholdFrames = 3,
            deviceTier = DeviceTier.STANDARD,
        )
        val fullBudget = governor.currentSnapshot
        assertEquals(AdaptiveFrameGovernor.BudgetTier.FULL, fullBudget.tier)
        assertTrue(
            "Governor FULL budget must allow water refraction on STANDARD",
            eligible(
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = fullBudget.allowOptionalPostFx,
                allowWaterRefractionBudget = fullBudget.allowWaterRefraction,
            ),
        )

        val balancedBudget = governor.recordFrameTimeNanos(
            frameDurationNanos = 10_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedBudget.tier)
        assertFalse(
            "Governor BALANCED budget must disable water refraction",
            eligible(
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = balancedBudget.allowOptionalPostFx,
                allowWaterRefractionBudget = balancedBudget.allowWaterRefraction,
            ),
        )

        val conserveBudget = governor.recordFrameTimeNanos(
            frameDurationNanos = 10_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveBudget.tier)
        assertFalse(
            "Governor CONSERVE budget must disable water refraction",
            eligible(
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = conserveBudget.allowOptionalPostFx,
                allowWaterRefractionBudget = conserveBudget.allowWaterRefraction,
            ),
        )
    }

    @Test
    fun planarReflectionPassNoOpsOnEs2AndRestoresBindingsOnEndPass() {
        val calls = mutableListOf<String>()
        val es2Pass = GlesWaterPlanarReflectionPass(
            isEs3 = false,
            gl = GlesOffscreenGlHooks(
                glBindFramebuffer = { _, fbo -> calls += "bind:$fbo" },
                glViewport = { x, y, w, h -> calls += "vp:$x,$y,$w,$h" },
                glInvalidateFramebuffer = { _, att -> calls += "inv:${att.joinToString(",")}" },
            ),
        )
        assertFalse(es2Pass.beginPass(1080, 1920, wantHdrColorTarget = false))
        assertFalse(es2Pass.hasAllocatedTargets)
        assertFalse(es2Pass.isReadyThisFrame)
        assertEquals(0, es2Pass.reflectionTextureId)
        es2Pass.endPass(restoreFbo = 7, restoreViewportX = 0, restoreViewportY = 0, restoreWidth = 1080, restoreHeight = 1920)
        assertEquals(listOf("bind:7", "vp:0,0,1080,1920"), calls)

        // Verify TBDR depth invalidation attachment policy returns GL_DEPTH_ATTACHMENT on ES 3.0.
        assertArrayEquals(
            intArrayOf(GlesFramebufferInvalidationPolicy.GL_DEPTH_ATTACHMENT),
            GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true),
        )
    }

    @Test
    fun planarReflectionAllocationFailureRestoresCallerFboAndFreesPartialResources() {
        val sceneFbo = 42
        val glFramebufferComplete = 0x8CD5
        val glFramebufferIncompleteAttachment = 0x8CD6

        fun runFailureCase(
            genFboId: Int,
            genTexId: Int,
            colorFboComplete: Boolean,
            genRbId: Int,
            depthFboComplete: Boolean,
            restoreFbo: Int = sceneFbo,
        ): Triple<GlesWaterPlanarReflectionPass, List<Int>, List<String>> {
            val boundFbos = mutableListOf<Int>()
            val deleted = mutableListOf<String>()
            var nextTexId = genTexId
            var colorAttached = false
            var depthAttached = false

            val pass = GlesWaterPlanarReflectionPass(
                isEs3 = true,
                gl = GlesOffscreenGlHooks(
                    glBindFramebuffer = { _, fbo -> boundFbos += fbo },
                    glViewport = { _, _, _, _ -> },
                    glInvalidateFramebuffer = { _, _ -> },
                    glGenFramebuffers = { _, out, off -> out[off] = genFboId },
                    glDeleteFramebuffers = { _, ids, off -> deleted += "fbo:${ids[off]}" },
                    glGenTextures = { _, out, off ->
                        out[off] = if (genTexId == 0) 0 else nextTexId++
                    },
                    glDeleteTextures = { _, ids, off -> deleted += "tex:${ids[off]}" },
                    glGenRenderbuffers = { _, out, off -> out[off] = genRbId },
                    glDeleteRenderbuffers = { _, ids, off -> deleted += "rb:${ids[off]}" },
                    glFramebufferTexture2D = { _, _, _, texture, _ -> colorAttached = texture != 0 },
                    glCheckFramebufferStatus = {
                        when {
                            depthAttached -> if (depthFboComplete) glFramebufferComplete else glFramebufferIncompleteAttachment
                            colorAttached -> if (colorFboComplete) glFramebufferComplete else glFramebufferIncompleteAttachment
                            else -> glFramebufferIncompleteAttachment
                        }
                    },
                    glGetError = { 0 },
                    glBindRenderbuffer = { _, _ -> },
                    glRenderbufferStorage = { _, _, _, _ -> },
                    glFramebufferRenderbuffer = { _, _, _, rb -> depthAttached = rb != 0 },
                    glActiveTexture = { },
                    glBindTexture = { _, _ -> },
                    glTexParameteri = { _, _, _ -> },
                    glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
                ),
            )

            assertFalse(
                pass.beginPass(
                    viewportWidth = 1080,
                    viewportHeight = 1920,
                    wantHdrColorTarget = false,
                    restoreFbo = restoreFbo,
                ),
            )
            return Triple(pass, boundFbos, deleted)
        }

        // 1. glGenFramebuffers returns 0: marks broken, allocates nothing, restores sceneFbo (never 0).
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 0,
                genTexId = 10,
                colorFboComplete = true,
                genRbId = 20,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(emptyList<String>(), deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 2. Color texture allocation fails (glGenTextures returns 0): frees FBO and restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 7,
                genTexId = 0,
                colorFboComplete = false,
                genRbId = 20,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertTrue("Partial FBO must be deleted", "fbo:7" in deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 3. Color attachment completeness fails: deletes candidate textures and FBO, restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 8,
                genTexId = 10,
                colorFboComplete = false,
                genRbId = 20,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertTrue("Partial FBO must be deleted", "fbo:8" in deleted)
            assertTrue("Candidate color texture must be deleted", "tex:10" in deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 4. Depth renderbuffer generation returns 0: deletes FBO and color texture, restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 9,
                genTexId = 11,
                colorFboComplete = true,
                genRbId = 0,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(listOf("fbo:9", "tex:11"), deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 5. Depth renderbuffer completeness fails: deletes FBO, color texture, and depth RB, restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 12,
                genTexId = 13,
                colorFboComplete = true,
                genRbId = 14,
                depthFboComplete = false,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(listOf("fbo:12", "tex:13", "rb:14"), deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 6. When offscreen post-processing is inactive (restoreFbo = 0), failure restores framebuffer 0.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 15,
                genTexId = 16,
                colorFboComplete = true,
                genRbId = 17,
                depthFboComplete = false,
                restoreFbo = 0,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(listOf("fbo:15", "tex:16", "rb:17"), deleted)
            assertEquals(0, boundFbos.last())
        }
    }

    @Test
    fun postBloomAllocationPlanSupportsWaterRefractionDepthRulesWithoutEs2Allocation() {
        // ES 3.0 with water refraction only (no bloom, no DoF, SDR target):
        // allocates sceneFbo + sceneDepthTex + waterRefractionFbo, skips bloom & DoF FBOs.
        val refractOnly = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = false,
            preferHdrColorTarget = false,
            wantWaterRefraction = true,
        )
        assertTrue(refractOnly.allocateSceneFbo)
        assertTrue(refractOnly.allocateWaterRefractionFbo)
        assertTrue(refractOnly.allocateDepthTexture)
        assertFalse(refractOnly.allocateBloomFbos)
        assertFalse(refractOnly.allocateDofFbos)
        assertFalse(refractOnly.preferHdrColorTarget)

        // When sceneFbo was allocated without depth on SDR, enabling water refraction triggers reallocation once.
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = refractOnly,
                isHdrColorTargetActive = false,
            ),
        )
        // Once depthTexAllocated = true, steady-state does not reallocate.
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = true,
                plan = refractOnly,
                isHdrColorTargetActive = false,
            ),
        )

        // Disabling water refraction while offscreen SDR rendering stays active triggers a single
        // reallocation to release sceneDepthTex and attach a non-sampleable depth renderbuffer.
        val refractDisabled = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = false,
            preferHdrColorTarget = false,
            wantWaterRefraction = false,
        )
        assertTrue(refractDisabled.allocateSceneFbo)
        assertFalse(refractDisabled.allocateWaterRefractionFbo)
        assertFalse(refractDisabled.allocateDepthTexture)
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = true,
                plan = refractDisabled,
                isHdrColorTargetActive = false,
            ),
        )
        // Steady-state after depth downgrade does not reallocate.
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = refractDisabled,
                isHdrColorTargetActive = false,
            ),
        )

        // If depth textures are unsupported on an ES 3.0 GPU, color-only refraction still allocates without depth.
        val colorOnlyRefract = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = true,
            preferHdrColorTarget = false,
            wantWaterRefraction = true,
        )
        assertTrue(colorOnlyRefract.allocateWaterRefractionFbo)
        assertFalse(colorOnlyRefract.allocateDepthTexture)
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = colorOnlyRefract,
                isHdrColorTargetActive = false,
            ),
        )

        // ES 2.0 allocates zero FBOs even when water refraction is requested.
        val es2Plan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = false,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = true,
            wantWaterRefraction = true,
        )
        assertFalse(es2Plan.allocateSceneFbo)
        assertFalse(es2Plan.allocateWaterRefractionFbo)
        assertFalse(es2Plan.allocateDepthTexture)
        assertFalse(es2Plan.allocateBloomFbos)
        assertFalse(es2Plan.allocateDofFbos)
    }

    @Test
    fun waterPrimRendererSyncsWaterPrimRefractionParamsAndResolvesEyeSide() {
        val id = UUID.randomUUID()
        val settings = WaterPrim.parseDescription("Ri a0.08 b0.35 D4.5 P0.25 C3.0")
        val pos = Vec3(128f, 128f, 40f)
        val rot = Quat(0f, 0f, 0f, 1f)
        val scale = Vec3(12f, 10f, 2f)
        val obj = SimObject(
            localId = 101L,
            fullId = id,
            pcode = PCode.PRIM,
            position = pos,
            rotation = rot,
            scale = scale,
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.1f, 0.4f, 0.6f, 0.7f), 1f, 1f, 0f),
                faces = emptyMap(),
            ),
        )
        val mesh = PrimVolume.build(obj.params)
        val plan = WaterPrimRender.planFor(obj, settings, mesh, Env.DEFAULT_WATER, pos, rot) as WaterPrimRender.Plan.Water
        val geom = WaterPrimRender.surfaceFootprint(plan, mesh, pos, rot, scale)
        val walls = WaterPrimRender.wallGeometry(plan, mesh, pos, rot, scale)

        var nextId = 1
        val renderer = GlesWaterPrimRenderer(
            uploadFace = { face: MeshFace, isEs3: Boolean, _ ->
                val handle = nextId++
                GlesMeshBuffer(
                    vbo = handle * 10 + 1,
                    ibo = handle * 10 + 2,
                    indexCount = face.indices.size,
                    indexType = 0x1403,
                    vertexCount = face.vertexCount,
                    faceIndex = 0,
                    isRigged = false,
                    boundsCenter = Vec3(128f, 128f, 40f),
                    boundsHalfExtents = Vec3(6f, 5f, 1f),
                    vao = if (isEs3) handle * 10 + 3 else 0,
                )
            },
            destroyBuffer = {},
        )
        renderer.sync(listOf(GlesWaterPrimRenderer.Entry(plan, geom, obj.rotation, walls)), isEs3 = true)

        val prim = renderer.activePrims.single()
        assertEquals(0.08f, prim.refractionAbove, 1e-5f)
        assertEquals(0.35f, prim.refractionBelow, 1e-5f)
        assertEquals(RefractionMode.IOR, prim.refractionMode)
        assertEquals(4.5f, prim.refractionDepth ?: 0f, 1e-5f)
        assertEquals(0.25f, prim.refractionDispersion ?: 0f, 1e-5f)
        assertEquals(3.0f, prim.caustics, 1e-5f)

        val abovePlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, cameraZ = prim.waterLevel + 3f)
        assertEquals(RefractionMode.IOR, abovePlan.mode)
        assertEquals(0.08f, abovePlan.offsetScale, 1e-5f)
        assertEquals(4.5f, abovePlan.depthMeters, 1e-5f)
        assertEquals(0.25f, abovePlan.dispersion, 1e-5f)
        assertNotNull(abovePlan.eta)
        assertEquals(1f / WaterPrimRefraction.IOR, abovePlan.eta!!, 1e-5f)
        assertArrayEquals(floatArrayOf(1.25f, 1f, 0.75f), abovePlan.channelScales, 1e-5f)

        val belowPlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, cameraZ = prim.waterLevel - 1f)
        assertEquals(0.35f, belowPlan.offsetScale, 1e-5f)
        assertEquals(WaterPrimRefraction.IOR, belowPlan.eta!!, 1e-5f)

        // Default SIMPLE mode leaves eta null.
        prim.refractionMode = null
        val simplePlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, cameraZ = prim.waterLevel + 3f)
        assertEquals(RefractionMode.SIMPLE, simplePlan.mode)
        assertNull(simplePlan.eta)
    }

    @Test
    fun waterAndOpaqueClipShadersMeetEs3AndEs2ContractsAndPackClipUniform() {
        val waterEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = true)
        val waterEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = false)

        // ES 3.0 water shader includes planar reflection, view-space reflection UV perturbation,
        // pre-water color/depth refraction, and foreground rejection.
        assertTrue(waterEs3.fragmentSource.startsWith("#version 300 es"))
        assertTrue(waterEs3.fragmentSource.contains("uPlanarReflectionMap"))
        assertTrue(
            "ES 3.0 water shader must project reflection wave offsets through mat3(uViewMatrix)",
            waterEs3.fragmentSource.contains("(mat3(uViewMatrix) * vec3(nRefl.xy, 0.0)).xy"),
        )
        assertFalse(
            "ES 3.0 water shader must not apply raw world-space n.xy directly to reflUv",
            waterEs3.fragmentSource.contains("screenUv + n.xy * 0.038"),
        )
        assertTrue(waterEs3.fragmentSource.contains("uRefractionColorMap"))
        assertTrue(waterEs3.fragmentSource.contains("uRefractionDepthMap"))
        assertTrue(waterEs3.fragmentSource.contains("linearizeWaterDepth"))
        assertTrue(waterEs3.fragmentSource.contains("if (depthG < waterDepth)"))
        assertTrue(waterEs3.fragmentSource.contains("out vec4 fragColor"))

        // ES 2.0 water shader stays strictly #version 100 with analytic sky and terrain-height shore fade.
        assertTrue(waterEs2.fragmentSource.startsWith("#version 100"))
        assertTrue(waterEs2.fragmentSource.contains("uZenithColor"))
        assertTrue(waterEs2.fragmentSource.contains("uTerrainHeightMap"))
        assertTrue(waterEs2.fragmentSource.contains("texture2D(uTerrainHeightMap"))
        assertFalse(waterEs2.fragmentSource.contains("uPlanarReflectionMap"))
        assertFalse(waterEs2.fragmentSource.contains("uRefractionColorMap"))
        assertFalse(waterEs2.fragmentSource.contains("texture("))

        // Opaque ES 3.0 shaders discard below uWaterClipZ after derivatives/texture lookups; ES 2.0 terrain fallback
        // also enforces uWaterClipZ discard so driver fallbacks on ES 3.0 never bleed underwater terrain.
        val waterClipStmt = "if (vWorldPos.z < uWaterClipZ) discard;"
        val terrainEs2Fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = false).fragmentSource
        assertTrue("TERRAIN ES2 must declare uWaterClipZ", terrainEs2Fs.contains("uniform HIGHP float uWaterClipZ;"))
        assertTrue("TERRAIN ES2 must discard below uWaterClipZ", terrainEs2Fs.contains(waterClipStmt))
        for (id in listOf(
            GlesShaderProgramId.TERRAIN,
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_UNLIT,
            GlesShaderProgramId.RIGGED_MESH,
        )) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            val waterClipIdx = es3Fs.indexOf(waterClipStmt)
            assertTrue("${id.name} ES3 must discard below uWaterClipZ", waterClipIdx >= 0)
            if (id != GlesShaderProgramId.TERRAIN) {
                val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
                assertFalse("${id.name} ES2 must not reference uWaterClipZ", es2Fs.contains("uWaterClipZ"))
            }

            when (id) {
                GlesShaderProgramId.PRIM_LIT,
                GlesShaderProgramId.RIGGED_MESH,
                -> {
                    val mainIdx = es3Fs.indexOf("void main()")
                    assertTrue("${id.name} ES3 must define main()", mainIdx >= 0)
                    val baseTexIdx = es3Fs.indexOf("texture(uTex,", startIndex = mainIdx)
                    val normalTexIdx = es3Fs.indexOf("texture(uNormalMap,", startIndex = mainIdx)
                    val tangentFrameIdx = es3Fs.indexOf("tangentFrame(", startIndex = mainIdx)
                    val emissiveTexIdx = es3Fs.indexOf("texture(uEmissiveMap,", startIndex = mainIdx)
                    val lastMrTexIdx = es3Fs.lastIndexOf("texture(uMetallicRoughnessMap,")
                    val occlusionTexIdx = es3Fs.lastIndexOf("texture(uOcclusionMap,")
                    val alphaDiscardIdx = es3Fs.indexOf("if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;", startIndex = mainIdx)
                    val shadowPcfIdx = es3Fs.indexOf("sampleShadowPcf(", startIndex = mainIdx)

                    assertTrue("${id.name} ES3 water clip must occur after base texture() sample", baseTexIdx in 0 until waterClipIdx)
                    assertTrue("${id.name} ES3 water clip must occur after normal texture() sample", normalTexIdx in 0 until waterClipIdx)
                    assertTrue("${id.name} ES3 water clip must occur after tangentFrame()", tangentFrameIdx in 0 until waterClipIdx)
                    assertTrue("${id.name} ES3 water clip must occur after emissive texture() sample", emissiveTexIdx in 0 until waterClipIdx)
                    assertTrue("${id.name} ES3 water clip must occur after metallic-roughness texture() samples", lastMrTexIdx in (mainIdx + 1) until waterClipIdx)
                    assertTrue("${id.name} ES3 water clip must occur after occlusion texture() sample", occlusionTexIdx in (mainIdx + 1) until waterClipIdx)
                    assertTrue("${id.name} ES3 alpha cutoff discard must occur after tangentFrame()", alphaDiscardIdx > tangentFrameIdx)
                    assertTrue("${id.name} ES3 water clip must occur before sampleShadowPcf()", shadowPcfIdx > waterClipIdx)
                }

                GlesShaderProgramId.PRIM_UNLIT -> {
                    val mainIdx = es3Fs.indexOf("void main()")
                    assertTrue("${id.name} ES3 must define main()", mainIdx >= 0)
                    val texIdx = es3Fs.indexOf("texture(uTex,", startIndex = mainIdx)
                    assertTrue("${id.name} ES3 water clip must occur after texture() sample", texIdx in 0 until waterClipIdx)
                }

                else -> Unit
            }
        }

        // FrameUniforms UBO packs waterClipZ into slot 39 (uLightDirPad.w).
        val packedDefault = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
        val packedClip = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
        val ident = FloatArray(16)
        val v3 = floatArrayOf(0.5f, 0.5f, 0.5f)
        val lights = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
        GlesUniformBuffers.packFrameArray(
            out = packedDefault,
            viewProj = ident,
            fogColor = v3,
            waterHeight = 20f,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = v3,
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
        )
        assertEquals(GlesUniformBuffers.NO_WATER_CLIP_Z, packedDefault[39], 1e-3f)

        GlesUniformBuffers.packFrameArray(
            out = packedClip,
            viewProj = ident,
            fogColor = v3,
            waterHeight = 20f,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = v3,
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
            waterClipZ = 19.97f,
        )
        assertEquals(19.97f, packedClip[39], 1e-5f)

        // Resetting frame UBO after the reflection pass restores NO_WATER_CLIP_Z.
        GlesUniformBuffers.packFrameArray(
            out = packedClip,
            viewProj = ident,
            fogColor = v3,
            waterHeight = 20f,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = v3,
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
            waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
        )
        assertEquals(GlesUniformBuffers.NO_WATER_CLIP_Z, packedClip[39], 1e-3f)
    }

    @Test
    fun drainGlErrorsAbortsOnContextLostAndPersistentErrorsPastCap() {
        // Immediate GL_NO_ERROR succeeds in 1 call.
        var cleanCalls = 0
        assertTrue(
            GlesWaterPlanarReflectionPass.drainGlErrors(
                glNoError = 0,
                getError = {
                    cleanCalls++
                    0
                },
            ),
        )
        assertEquals(1, cleanCalls)

        // Transient errors below cap drain cleanly.
        var transientCalls = 0
        assertTrue(
            GlesWaterPlanarReflectionPass.drainGlErrors(
                glNoError = 0,
                getError = {
                    transientCalls++
                    if (transientCalls <= 2) 0x0502 else 0
                },
            ),
        )
        assertEquals(3, transientCalls)

        // GL_CONTEXT_LOST (0x0507) aborts immediately on the first call.
        var lostCalls = 0
        assertFalse(
            GlesWaterPlanarReflectionPass.drainGlErrors(
                glNoError = 0,
                glContextLost = 0x0507,
                getError = {
                    lostCalls++
                    0x0507
                },
            ),
        )
        assertEquals(1, lostCalls)
        assertEquals(0x0507, GlesWaterPlanarReflectionPass.GL_CONTEXT_LOST)

        // Persistent errors stop at MAX_GL_ERROR_DRAIN_ITERATIONS and return false.
        var persistentCalls = 0
        assertFalse(
            GlesWaterPlanarReflectionPass.drainGlErrors(
                glNoError = 0,
                getError = {
                    persistentCalls++
                    0x0502
                },
            ),
        )
        assertEquals(MAX_GL_ERROR_DRAIN_ITERATIONS, persistentCalls)
    }

    @Test
    fun mirroredCameraPosReflectsZAcrossWaterHeightWithoutModifyingSource() {
        val camPos = floatArrayOf(128.5f, 96.25f, 27.5f)
        val out = FloatArray(3)
        GlesWaterPlanarReflectionPass.buildMirroredCameraPos(camPos, waterHeight = 20f, out = out)

        assertArrayEquals(floatArrayOf(128.5f, 96.25f, 12.5f), out, 1e-5f)
        assertArrayEquals(floatArrayOf(128.5f, 96.25f, 27.5f), camPos, 1e-5f)

        // Reflecting twice recovers the original camera position.
        val roundTrip = FloatArray(3)
        GlesWaterPlanarReflectionPass.buildMirroredCameraPos(out, waterHeight = 20f, out = roundTrip)
        assertArrayEquals(camPos, roundTrip, 1e-5f)
    }

    @Test
    fun mirroredReflectionFrustumIncludesAboveHorizonOpaqueObjectsAndAvatarsWhileExcludingThemFromMainPass() {
        val waterHeight = 20f
        // Camera above water pitching downward toward the water surface at +Y.
        val pose = CameraPose(
            eye = Vec3(128f, 100f, 26f),
            center = Vec3(128f, 114f, 19f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 55f,
        )
        val mainCuller = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.25f, far = 128f)
        val reflCuller = FrustumCuller.fromMirroredCamera(pose, waterHeight = waterHeight, aspect = 16f / 9f, near = 0.25f, far = 128f)

        // Tall tower and elevated avatar well above the downward-pitched main camera top plane,
        // but directly visible in the upward-looking mirrored reflection frustum.
        val towerPos = Vec3(128f, 128f, 34f)
        val highAvatarPos = Vec3(132f, 126f, 32f)
        // Ground-level prop visible in the main camera frustum.
        val shorePropPos = Vec3(128f, 118f, 21f)

        assertFalse("Tower above horizon must be outside main frustum", mainCuller.intersectsSphere(towerPos, 2f))
        assertTrue("Tower above horizon must be inside mirrored reflection frustum", reflCuller.intersectsSphere(towerPos, 2f))
        assertFalse("Elevated avatar must be outside main frustum", mainCuller.intersectsSphere(highAvatarPos, SharedSceneCuller.AVATAR_FRUSTUM_RADIUS))
        assertTrue("Elevated avatar must be inside mirrored reflection frustum", reflCuller.intersectsSphere(highAvatarPos, SharedSceneCuller.AVATAR_FRUSTUM_RADIUS))
        assertTrue("Shore prop must be inside main frustum", mainCuller.intersectsSphere(shorePropPos, 1.5f))

        val store = SceneStore()
        val tower = SimObject(
            localId = 1001L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = towerPos,
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(3f, 3f, 4f),
        )
        val highAvatar = SimObject(
            localId = 1002L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = highAvatarPos,
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val shoreProp = SimObject(
            localId = 1003L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = shorePropPos,
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        store.putForTest(tower)
        store.putForTest(highAvatar)
        store.putForTest(shoreProp)

        // Verify both SceneStore (spatial octree) and List overloads of SharedSceneCuller.collectCandidates.
        for (result in listOf(
            SharedSceneCuller.collectCandidates(
                scene = store,
                camX = pose.eye.x,
                camY = pose.eye.y,
                camZ = pose.eye.z,
                drawDistanceMeters = 128f,
                culler = mainCuller,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                reflectionCuller = reflCuller,
            ),
            SharedSceneCuller.collectCandidates(
                all = listOf(tower, highAvatar, shoreProp),
                scene = store,
                camX = pose.eye.x,
                camY = pose.eye.y,
                camZ = pose.eye.z,
                drawDistanceMeters = 128f,
                culler = mainCuller,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                reflectionCuller = reflCuller,
            ),
        )) {
            val byId = result.candidates.associateBy { it.obj.localId }
            assertEquals(3, byId.size)
            assertTrue("Tower must be marked reflectionOnly", byId.getValue(1001L).reflectionOnly)
            assertTrue("High avatar must be marked reflectionOnly", byId.getValue(1002L).reflectionOnly)
            assertFalse("Shore prop must remain in main pass", byId.getValue(1003L).reflectionOnly)
        }

        // Verify draw-list filtering keeps above-horizon reflectors out of main opaque pass
        // while including them in the planar reflection opaque pass.
        fun makeOpaqueItem(
            localId: Long,
            pos: Vec3,
            radius: Float,
        ): GlesDrawItem<Int> {
            val m = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                pos.x, pos.y, pos.z, 1f,
            )
            return GlesDrawItem(
                localId = localId,
                mesh = localId.toInt(),
                modelMatrix = m,
                textureGlId = 1,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 1f,
                worldBoundingRadius = radius,
            )
        }

        val allOpaque = listOf(
            makeOpaqueItem(1001L, towerPos, 2f),
            makeOpaqueItem(1002L, highAvatarPos, 2.5f),
            makeOpaqueItem(1003L, shorePropPos, 1.5f),
        )
        val reflectionOnlyIds = setOf(1001L, 1002L)
        val mainOut = ArrayList<GlesDrawItem<Int>>()
        val reflOut = ArrayList<GlesDrawItem<Int>>()

        val mainOpaque = filterDrawItemsForMainPass(allOpaque, reflectionOnlyIds, mainOut)
        assertEquals(listOf(1003L), mainOpaque.map { it.localId })

        val reflOpaque = filterOpaqueDrawItemsForReflectionPass(allOpaque, reflCuller, reflectionOnlyIds, reflOut)
        assertTrue("Tower must be drawn in planar reflection pass", reflOpaque.any { it.localId == 1001L })
        assertTrue("Elevated avatar must be drawn in planar reflection pass", reflOpaque.any { it.localId == 1002L })
    }

    @Test
    fun transparentReflectionFilteringPreservesOrderMasksAndFrustumRulesAndRespectsBudgetGate() {
        val waterHeight = 20f
        val pose = CameraPose(
            eye = Vec3(128f, 100f, 26f),
            center = Vec3(128f, 114f, 19f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 55f,
        )
        val reflCuller = FrustumCuller.fromMirroredCamera(
            pose = pose,
            waterHeight = waterHeight,
            aspect = 16f / 9f,
            near = 0.25f,
            far = 128f,
        )

        fun makeTransparentItem(
            localId: Long,
            pos: Vec3,
            radius: Float,
            isRigged: Boolean = false,
        ): GlesDrawItem<Int> {
            val m = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                pos.x, pos.y, pos.z, 1f,
            )
            return GlesDrawItem(
                localId = localId,
                mesh = localId.toInt(),
                modelMatrix = m,
                textureGlId = 2,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 0.6f,
                isRigged = isRigged,
                worldBoundingRadius = radius,
            )
        }

        // Back-to-front sorted transparent items:
        // 1. Water-reflection-only glass facade above horizon -> KEEP
        // 2. Mirror-only off-frustum transparent prop -> EXCLUDE from water reflection
        // 3. Static main-pass foliage inside mirrored frustum -> KEEP
        // 4. Static main-pass glass behind camera (outside mirrored frustum) -> EXCLUDE
        // 5. Rigged avatar hair -> KEEP conservatively
        val farWaterReflGlass = makeTransparentItem(2001L, Vec3(128f, 128f, 34f), 2f)
        val mirrorOnlyGlass = makeTransparentItem(2002L, Vec3(128f, 128f, 34f), 2f)
        val shoreFoliage = makeTransparentItem(2003L, Vec3(128f, 118f, 22f), 2f)
        val behindCameraGlass = makeTransparentItem(2004L, Vec3(128f, 60f, 24f), 1f)
        val riggedHair = makeTransparentItem(2005L, Vec3(128f, 60f, 24f), 1f, isRigged = true)

        val transparentInput = listOf(
            farWaterReflGlass,
            mirrorOnlyGlass,
            shoreFoliage,
            behindCameraGlass,
            riggedHair,
        )
        val scratch = ArrayList<GlesDrawItem<Int>>()
        val filtered = filterTransparentDrawItemsForReflectionPass(
            transparentItems = transparentInput,
            reflectionCuller = reflCuller,
            reflectionOnlyLocalIds = setOf(2001L),
            out = scratch,
            allReflectionOnlyLocalIds = setOf(2001L, 2002L),
        )

        assertEquals(listOf(2001L, 2003L, 2005L), filtered.map { it.localId })
        assertTrue("Filter must reuse caller scratch list", filtered === scratch)

        // Verify GlesPlanarReflectionCullingState records visibility masks and reuses reflTransparentScratch.
        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.updateFrustum(
            eligible = true,
            pose = pose,
            fovDegrees = 55f,
            safeAspect = 16f / 9f,
            near = 0.25f,
            farDist = 128f,
            waterHeight = waterHeight,
        )
        val waterOnlyObj = SimObject(
            localId = 2001L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 34f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        val mirrorOnlyObj = SimObject(
            localId = 2002L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 34f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        cullingState.recordReflectionOnlyCandidates(
            listOf(
                SceneDrawCandidate(
                    obj = waterOnlyObj,
                    pos = waterOnlyObj.position,
                    rot = waterOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
                ),
                SceneDrawCandidate(
                    obj = mirrorOnlyObj,
                    pos = mirrorOnlyObj.position,
                    rot = mirrorOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR,
                ),
            ),
        )
        assertTrue(2001L in cullingState.waterReflectionOnlyLocalIds)
        assertFalse(2002L in cullingState.waterReflectionOnlyLocalIds)
        assertTrue(2002L in cullingState.planarMirrorOnlyLocalIds)

        // Verify transparent reflection performance/tier gate.
        assertTrue(
            GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                deviceTier = DeviceTier.STANDARD,
                gpuOverloaded = false,
                thermalThrottling = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertTrue(
            GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                deviceTier = DeviceTier.HIGH_END,
                gpuOverloaded = false,
                thermalThrottling = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            "Constrained tier must skip transparent reflection draws",
            GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                deviceTier = DeviceTier.CONSTRAINED,
                gpuOverloaded = false,
                thermalThrottling = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            "GPU overload must skip transparent reflection draws",
            GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                deviceTier = DeviceTier.HIGH_END,
                gpuOverloaded = true,
                thermalThrottling = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            "Thermal throttling must skip transparent reflection draws",
            GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                deviceTier = DeviceTier.HIGH_END,
                gpuOverloaded = false,
                thermalThrottling = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            "BALANCED budget tier must shed transparent reflection draws while keeping opaque reflections",
            GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                deviceTier = DeviceTier.STANDARD,
                gpuOverloaded = false,
                thermalThrottling = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            ),
        )
    }

    @Test
    fun planarReflectionPassAllocatesMipmapsGeneratesThemInEndPassAndAccountsMipBytes() {
        val glFramebufferComplete = 0x8CD5
        val glTextureMinFilter = 0x2801
        val glLinear = 0x2601
        val glLinearMipmapLinear = 0x2703

        assertEquals(1, GlesWaterPlanarReflectionPass.computeMipLevels(0, 0))
        assertEquals(1, GlesWaterPlanarReflectionPass.computeMipLevels(1, 1))
        assertEquals(10, GlesWaterPlanarReflectionPass.computeMipLevels(540, 960))
        assertEquals(11, GlesWaterPlanarReflectionPass.computeMipLevels(1024, 576))

        // Verify computeAllocatedTargetBytes accounts for mip levels accurately.
        val singleLevelBytes = GlesWaterPlanarReflectionPass.computeAllocatedTargetBytes(
            width = 512,
            height = 256,
            hasColorTexture = true,
            colorBytesPerPixel = 4,
            hasDepthRenderbuffer = true,
            depthBytesPerPixel = 4,
            mipLevels = 1,
        )
        val fullMipLevels = GlesWaterPlanarReflectionPass.computeMipLevels(512, 256)
        assertEquals(10, fullMipLevels)
        val mipmappedBytes = GlesWaterPlanarReflectionPass.computeAllocatedTargetBytes(
            width = 512,
            height = 256,
            hasColorTexture = true,
            colorBytesPerPixel = 4,
            hasDepthRenderbuffer = true,
            depthBytesPerPixel = 4,
            mipLevels = fullMipLevels,
        )
        assertTrue(
            "Mipmapped allocation ($mipmappedBytes) must exceed single-level ($singleLevelBytes)",
            mipmappedBytes > singleLevelBytes,
        )

        fun runLifecycle(
            isEs3: Boolean,
            gpuMipmapsSupported: Boolean,
        ): Triple<GlesWaterPlanarReflectionPass, List<Int>, List<String>> {
            val minFilters = mutableListOf<Int>()
            val events = mutableListOf<String>()
            var nextId = 10
            val pass = GlesWaterPlanarReflectionPass(
                isEs3 = isEs3,
                gpuMipmapsSupported = gpuMipmapsSupported,
                gl = GlesOffscreenGlHooks(
                    glBindFramebuffer = { _, fbo -> events += "bindFbo:$fbo" },
                    glViewport = { _, _, _, _ -> },
                    glInvalidateFramebuffer = { _, _ -> events += "invalidate" },
                    glGenFramebuffers = { _, out, off -> out[off] = nextId++ },
                    glDeleteFramebuffers = { _, _, _ -> },
                    glGenTextures = { _, out, off -> out[off] = nextId++ },
                    glDeleteTextures = { _, _, _ -> },
                    glGenRenderbuffers = { _, out, off -> out[off] = nextId++ },
                    glDeleteRenderbuffers = { _, _, _ -> },
                    glFramebufferTexture2D = { _, _, _, _, _ -> },
                    glCheckFramebufferStatus = { glFramebufferComplete },
                    glGetError = { 0 },
                    glBindRenderbuffer = { _, _ -> },
                    glRenderbufferStorage = { _, _, _, _ -> },
                    glFramebufferRenderbuffer = { _, _, _, _ -> },
                    glActiveTexture = { },
                    glBindTexture = { _, tex -> events += "bindTex:$tex" },
                    glTexParameteri = { _, pname, param ->
                        if (pname == glTextureMinFilter) {
                            minFilters += param
                        }
                    },
                    glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
                    glGenerateMipmap = { events += "genMipmap" },
                ),
            )
            val began = pass.beginPass(
                viewportWidth = 1080,
                viewportHeight = 1920,
                wantHdrColorTarget = false,
                restoreFbo = 7,
            )
            if (began) {
                pass.endPass(
                    restoreFbo = 7,
                    restoreViewportX = 0,
                    restoreViewportY = 0,
                    restoreWidth = 1080,
                    restoreHeight = 1920,
                )
            }
            return Triple(pass, minFilters, events)
        }

        // 1. ES 3.0 with GPU mipmaps enabled: configures GL_LINEAR_MIPMAP_LINEAR, calls glGenerateMipmap after unbinding FBO.
        val (mipPass, mipFilters, mipEvents) = runLifecycle(isEs3 = true, gpuMipmapsSupported = true)
        assertTrue(mipPass.isReadyThisFrame)
        assertTrue("Expected GL_LINEAR_MIPMAP_LINEAR min filter", glLinearMipmapLinear in mipFilters)
        assertEquals(9f, mipPass.maxLod, 1e-5f)
        val genMipIdx = mipEvents.indexOf("genMipmap")
        val restoreFboIdx = mipEvents.lastIndexOf("bindFbo:7")
        assertTrue("endPass must call glGenerateMipmap when GPU mipmaps are supported", genMipIdx >= 0)
        assertTrue("glGenerateMipmap must occur after unbinding reflection FBO", genMipIdx > restoreFboIdx)
        val singleTargetBytes = GlesWaterPlanarReflectionPass.computeAllocatedTargetBytes(
            width = 540,
            height = 960,
            hasColorTexture = true,
            colorBytesPerPixel = 4,
            hasDepthRenderbuffer = true,
            depthBytesPerPixel = 4,
            mipLevels = 1,
        )
        assertTrue(
            "Allocated target bytes (${mipPass.allocatedTargetBytes}) must include mip chain (> $singleTargetBytes)",
            mipPass.allocatedTargetBytes > singleTargetBytes,
        )

        // 2. ES 3.0 with GPU mipmaps disabled (e.g., software renderer guardrail): single-level fallback, maxLod = 0, no glGenerateMipmap.
        val (noMipPass, noMipFilters, noMipEvents) = runLifecycle(isEs3 = true, gpuMipmapsSupported = false)
        assertTrue(noMipPass.isReadyThisFrame)
        assertTrue("Expected GL_LINEAR min filter without GPU mipmaps", glLinear in noMipFilters)
        assertFalse("Must not request GL_LINEAR_MIPMAP_LINEAR when mipmaps disabled", glLinearMipmapLinear in noMipFilters)
        assertEquals(0f, noMipPass.maxLod, 1e-5f)
        assertFalse("Must not call glGenerateMipmap when gpuMipmapsSupported is false", "genMipmap" in noMipEvents)
        assertTrue(
            "Single-level fallback must allocate fewer bytes than mipmapped target",
            noMipPass.allocatedTargetBytes < mipPass.allocatedTargetBytes,
        )

        // 3. ES 2.0 allocates zero resources and never calls glGenerateMipmap.
        val (es2Pass, es2Filters, es2Events) = runLifecycle(isEs3 = false, gpuMipmapsSupported = true)
        assertFalse(es2Pass.hasAllocatedTargets)
        assertEquals(0f, es2Pass.maxLod, 1e-5f)
        assertEquals(0L, es2Pass.allocatedTargetBytes)
        assertTrue(es2Filters.isEmpty())
        assertFalse("genMipmap" in es2Events)
    }

    @Test
    fun es3WaterShaderUsesMatrixProjectedTextureLodReflectionsAndAnimatedShorelineFoamWhileEs2StaysClean() {
        val waterEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = true)
        val waterEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = false)

        // ES 3.0 matrix-projected roughness-scaled textureLod planar reflection contract.
        assertTrue(waterEs3.fragmentSource.contains("uniform highp mat4 uPlanarReflectionMatrix;"))
        assertTrue(waterEs3.fragmentSource.contains("uniform vec4 uPlanarReflectionParams;"))
        assertTrue(waterEs3.fragmentSource.contains("highp vec4 planarClip = uPlanarReflectionMatrix * vec4(vWorldPos, 1.0);"))
        assertTrue(waterEs3.fragmentSource.contains("float planarLod = clamp(uPlanarReflectionParams.x, 0.0, 1.0) * max(uPlanarReflectionParams.y, 0.0);"))
        assertTrue(waterEs3.fragmentSource.contains("textureLod(uPlanarReflectionMap, reflUv, planarLod)"))

        // ES 3.0 animated shoreline foam contract from columnDepth, n.xy, and wakeSlope.
        assertTrue(waterEs3.fragmentSource.contains("float shoreFoam = 0.0;"))
        assertTrue(waterEs3.fragmentSource.contains("float foamDepthBand = 1.0 - smoothstep(0.02, max(uPlanarReflectionParams.z, 0.05), columnDepth);"))
        assertTrue(waterEs3.fragmentSource.contains("float slopeBoost = clamp(length(n.xy) * 2.5 + length(wakeSlope) * 6.0, 0.0, 1.0);"))
        assertTrue(waterEs3.fragmentSource.contains("vec3 foamTint = clamp(uUnderwaterOptics.yzw + uLightColor * 0.85, vec3(0.0), vec3(1.5));"))
        assertTrue(waterEs3.fragmentSource.contains("waterSurface = mix(waterSurface, foamTint, clamp(shoreFoam, 0.0, 0.85));"))

        // ES 2.0 must remain free of ES 3.0 textureLod and planar reflection / foam uniforms.
        assertFalse(waterEs2.fragmentSource.contains("textureLod"))
        assertFalse(waterEs2.fragmentSource.contains("uPlanarReflectionMatrix"))
        assertFalse(waterEs2.fragmentSource.contains("uPlanarReflectionParams"))
        assertFalse(waterEs2.fragmentSource.contains("shoreFoam"))
    }

    @Test
    fun waterReflectionSuppressesUnderwaterCameraFogAndPacksFrameUniformSlot43() {
        val waterHeight = 20f

        // Above-water viewer + mirrored reflection camera below water -> suppress underwater fog.
        assertTrue(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = 25f,
                passCameraZ = 15f,
                waterHeight = waterHeight,
            ),
        )
        // Exact waterline passCameraZ with above-water viewer -> suppress underwater fog.
        assertTrue(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = 20.1f,
                passCameraZ = 20f,
                waterHeight = waterHeight,
            ),
        )
        // Main pass above water -> do not suppress.
        assertFalse(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = 25f,
                passCameraZ = 25f,
                waterHeight = waterHeight,
            ),
        )
        // Truly submerged viewer -> do not suppress.
        assertFalse(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = 18f,
                passCameraZ = 15f,
                waterHeight = waterHeight,
            ),
        )
        // Viewer at waterline -> do not suppress.
        assertFalse(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = 20f,
                passCameraZ = 15f,
                waterHeight = waterHeight,
            ),
        )
        // NaN inputs fail closed to false.
        assertFalse(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = Float.NaN,
                passCameraZ = 15f,
                waterHeight = waterHeight,
            ),
        )

        // FrameUniforms UBO packs suppressUnderwaterCamFog into slot 43 (uLightColorPad.w).
        val packed = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
        val ident = FloatArray(16)
        val v3 = floatArrayOf(0.5f, 0.5f, 0.5f)
        val lights = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)

        GlesUniformBuffers.packFrameArray(
            out = packed,
            viewProj = ident,
            fogColor = v3,
            waterHeight = waterHeight,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = floatArrayOf(128f, 128f, 15f),
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
        )
        assertEquals(0f, packed[43], 1e-6f)

        GlesUniformBuffers.packFrameArray(
            out = packed,
            viewProj = ident,
            fogColor = v3,
            waterHeight = waterHeight,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = floatArrayOf(128f, 128f, 15f),
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
            waterClipZ = 19.97f,
            suppressUnderwaterCamFog = true,
        )
        assertEquals(1f, packed[43], 1e-6f)

        // Restoring main pass resets slot 43 back to 0f.
        GlesUniformBuffers.packFrameArray(
            out = packed,
            viewProj = ident,
            fogColor = v3,
            waterHeight = waterHeight,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = floatArrayOf(128f, 128f, 25f),
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
            suppressUnderwaterCamFog = false,
        )
        assertEquals(0f, packed[43], 1e-6f)
    }

    @Test
    fun planarReflectionFrustumVisibilityAndDisabledTargetReleaseContract() {
        val waterHeight = 20f
        val lookingAtWaterPose = CameraPose(
            eye = Vec3(128f, 128f, 24f),
            center = Vec3(128f, 148f, 20f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val skyboxLookingUpPose = CameraPose(
            eye = Vec3(128f, 128f, 600f),
            center = Vec3(128f, 138f, 620f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )

        assertTrue(
            "Water slab in front of camera must be visible in frustum",
            FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = lookingAtWaterPose,
                aspect = 16f / 9f,
                fovDegrees = 60f,
                drawDistanceMeters = 128f,
                waterHeight = waterHeight,
                near = 0.1f,
            ),
        )
        assertFalse(
            "Elevated skybox camera looking upward must cull off-screen region water",
            FilamentRenderPolicy.isWaterVisibleInFrustum(
                pose = skyboxLookingUpPose,
                aspect = 16f / 9f,
                fovDegrees = 60f,
                drawDistanceMeters = 128f,
                waterHeight = waterHeight,
                near = 0.1f,
            ),
        )

        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.updateFrustum(
            eligible = true,
            pose = lookingAtWaterPose,
            fovDegrees = 60f,
            safeAspect = 16f / 9f,
            near = 0.1f,
            farDist = 128f,
            waterHeight = waterHeight,
        )
        assertNotNull(cullingState.reflectionFrustumCuller)
        cullingState.updateFrustum(
            eligible = false,
            pose = skyboxLookingUpPose,
            fovDegrees = 60f,
            safeAspect = 16f / 9f,
            near = 0.1f,
            farDist = 128f,
            waterHeight = waterHeight,
        )
        assertNull("Off-screen water or BALANCED budget must clear reflectionFrustumCuller", cullingState.reflectionFrustumCuller)

        // Verify handleGlesWaterPlanarReflectionDisabled releases allocated FBO targets on disable.
        val glFramebufferComplete = 0x8CD5
        var nextId = 1
        var deleteCalls = 0
        val pass = GlesWaterPlanarReflectionPass(
            isEs3 = true,
            gpuMipmapsSupported = true,
            gl = GlesOffscreenGlHooks(
                glBindFramebuffer = { _, _ -> },
                glViewport = { _, _, _, _ -> },
                glInvalidateFramebuffer = { _, _ -> },
                glGenFramebuffers = { _, out, off -> out[off] = nextId++ },
                glDeleteFramebuffers = { _, _, _ -> deleteCalls++ },
                glGenTextures = { _, out, off -> out[off] = nextId++ },
                glDeleteTextures = { _, _, _ -> deleteCalls++ },
                glGenRenderbuffers = { _, out, off -> out[off] = nextId++ },
                glDeleteRenderbuffers = { _, _, _ -> deleteCalls++ },
                glFramebufferTexture2D = { _, _, _, _, _ -> },
                glCheckFramebufferStatus = { glFramebufferComplete },
                glGetError = { 0 },
                glBindRenderbuffer = { _, _ -> },
                glRenderbufferStorage = { _, _, _, _ -> },
                glFramebufferRenderbuffer = { _, _, _, _ -> },
                glActiveTexture = { },
                glBindTexture = { _, _ -> },
                glTexParameteri = { _, _, _ -> },
                glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
                glGenerateMipmap = { },
            ),
        )
        assertTrue(pass.beginPass(1920, 1080, wantHdrColorTarget = true, restoreFbo = 0))
        pass.endPass(
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1920,
            restoreHeight = 1080,
            cameraPose = lookingAtWaterPose,
            waterHeight = waterHeight,
            structuralVersion = 1L,
        )
        assertTrue(pass.hasAllocatedTargets)
        assertTrue(pass.allocatedTargetBytes > 0L)

        // Enabled pass is a no-op.
        assertFalse(
            handleGlesWaterPlanarReflectionDisabled(
                canRunWaterReflection = true,
                hasAllocatedTargets = pass.hasAllocatedTargets,
                releaseTargets = pass::releaseTargets,
                markSkippedThisFrame = pass::markSkippedThisFrame,
            ),
        )
        assertTrue(pass.hasAllocatedTargets)
        assertEquals(0, deleteCalls)

        // Transition to disabled (e.g. BALANCED) releases FBO targets immediately.
        assertTrue(
            handleGlesWaterPlanarReflectionDisabled(
                canRunWaterReflection = false,
                hasAllocatedTargets = pass.hasAllocatedTargets,
                releaseTargets = pass::releaseTargets,
                markSkippedThisFrame = pass::markSkippedThisFrame,
            ),
        )
        assertFalse(pass.hasAllocatedTargets)
        assertEquals(0L, pass.allocatedTargetBytes)
        assertFalse(pass.isReadyThisFrame)
        assertEquals(0, pass.reflectionTextureId)
        assertEquals(3, deleteCalls)

        // Subsequent disabled frames mark skipped without issuing extra GL deletes.
        assertFalse(
            handleGlesWaterPlanarReflectionDisabled(
                canRunWaterReflection = false,
                hasAllocatedTargets = pass.hasAllocatedTargets,
                releaseTargets = pass::releaseTargets,
                markSkippedThisFrame = pass::markSkippedThisFrame,
            ),
        )
        assertEquals(3, deleteCalls)
    }

    @Test
    fun planarReflectionDisablesAndReleasesFboTargetsWhenShadowDetailIsZero() {
        val glFramebufferComplete = 0x8CD5
        var nextId = 1
        var deleteCalls = 0
        val pass = GlesWaterPlanarReflectionPass(
            isEs3 = true,
            gpuMipmapsSupported = true,
            gl = GlesOffscreenGlHooks(
                glBindFramebuffer = { _, _ -> },
                glViewport = { _, _, _, _ -> },
                glInvalidateFramebuffer = { _, _ -> },
                glGenFramebuffers = { _, out, off -> out[off] = nextId++ },
                glDeleteFramebuffers = { _, _, _ -> deleteCalls++ },
                glGenTextures = { _, out, off -> out[off] = nextId++ },
                glDeleteTextures = { _, _, _ -> deleteCalls++ },
                glGenRenderbuffers = { _, out, off -> out[off] = nextId++ },
                glDeleteRenderbuffers = { _, _, _ -> deleteCalls++ },
                glFramebufferTexture2D = { _, _, _, _, _ -> },
                glCheckFramebufferStatus = { glFramebufferComplete },
                glGetError = { 0 },
                glBindRenderbuffer = { _, _ -> },
                glRenderbufferStorage = { _, _, _, _ -> },
                glFramebufferRenderbuffer = { _, _, _, _ -> },
                glActiveTexture = { },
                glBindTexture = { _, _ -> },
                glTexParameteri = { _, _, _ -> },
                glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
                glGenerateMipmap = { },
            ),
        )
        assertTrue(pass.beginPass(1920, 1080, wantHdrColorTarget = true, restoreFbo = 0))
        assertTrue(pass.hasAllocatedTargets)
        assertTrue(pass.allocatedTargetBytes > 0L)

        val canRunWithShadowsDisabled = GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
            isEs3 = true,
            fboBroken = false,
            optionalPostAllowed = true,
            pictureInPictureMode = false,
            stereoPreviewEnabled = false,
            cubemapOverrideActive = false,
            showWater = true,
            isolatedLocalId = null,
            cameraZ = 24f,
            waterHeight = 20f,
            allowPlanarMirrorsBudget = true,
            shadowDetail = GraphicsPreset.LOW.shadowDetail,
        )
        assertFalse(canRunWithShadowsDisabled)

        assertTrue(
            "Disabling shadows must release allocated water reflection FBO targets immediately",
            handleGlesWaterPlanarReflectionDisabled(
                canRunWaterReflection = canRunWithShadowsDisabled,
                hasAllocatedTargets = pass.hasAllocatedTargets,
                releaseTargets = pass::releaseTargets,
                markSkippedThisFrame = pass::markSkippedThisFrame,
            ),
        )
        assertFalse(pass.hasAllocatedTargets)
        assertEquals(0L, pass.allocatedTargetBytes)
        assertFalse(pass.isReadyThisFrame)
        assertEquals(3, deleteCalls)
    }

    @Test
    fun planarReflectionTemporalReuseCachesStaticFramesAndInvalidatesOnStateChanges() {
        val glFramebufferComplete = 0x8CD5
        var nextId = 10
        var invalidateCalls = 0
        var mipmapCalls = 0
        var deleteCalls = 0
        val pass = GlesWaterPlanarReflectionPass(
            isEs3 = true,
            gpuMipmapsSupported = true,
            gl = GlesOffscreenGlHooks(
                glBindFramebuffer = { _, _ -> },
                glViewport = { _, _, _, _ -> },
                glInvalidateFramebuffer = { _, _ -> invalidateCalls++ },
                glGenFramebuffers = { _, out, off -> out[off] = nextId++ },
                glDeleteFramebuffers = { _, _, _ -> deleteCalls++ },
                glGenTextures = { _, out, off -> out[off] = nextId++ },
                glDeleteTextures = { _, _, _ -> deleteCalls++ },
                glGenRenderbuffers = { _, out, off -> out[off] = nextId++ },
                glDeleteRenderbuffers = { _, _, _ -> deleteCalls++ },
                glFramebufferTexture2D = { _, _, _, _, _ -> },
                glCheckFramebufferStatus = { glFramebufferComplete },
                glGetError = { 0 },
                glBindRenderbuffer = { _, _ -> },
                glRenderbufferStorage = { _, _, _, _ -> },
                glFramebufferRenderbuffer = { _, _, _, _ -> },
                glActiveTexture = { },
                glBindTexture = { _, _ -> },
                glTexParameteri = { _, _, _ -> },
                glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
                glGenerateMipmap = { mipmapCalls++ },
            ),
        )

        val vw = 1920
        val vh = 1080
        val waterHeight = 20f
        val pose = CameraPose(
            eye = Vec3(128f, 128f, 24f),
            center = Vec3(128f, 148f, 20f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val verEpoch0 = combineGlesReflectionCacheVersion(structuralVersion = 1L, rlvaVisualEpoch = 0L)
        val verEpoch1 = combineGlesReflectionCacheVersion(structuralVersion = 1L, rlvaVisualEpoch = 1L)

        fun renderOnce(
            width: Int = vw,
            height: Int = vh,
            hdr: Boolean = true,
            hWater: Float = waterHeight,
            camPose: CameraPose = pose,
            version: Long = verEpoch0,
        ) {
            assertTrue(pass.beginPass(width, height, wantHdrColorTarget = hdr, restoreFbo = 5))
            pass.endPass(
                restoreFbo = 5,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = width,
                restoreHeight = height,
                cameraPose = camPose,
                waterHeight = hWater,
                structuralVersion = version,
            )
        }

        // Frame 0: initial redraw.
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))
        renderOnce()
        val initialTex = pass.reflectionTextureId
        assertTrue(initialTex > 0)
        assertTrue(pass.isReadyThisFrame)
        assertTrue(pass.wasRenderedThisFrame)
        assertFalse(pass.wasReusedThisFrame)
        assertTrue(pass.hasValidCachedTarget)
        assertEquals(0, pass.framesSinceRedraw)
        assertEquals(1, invalidateCalls)
        assertEquals(1, mipmapCalls)

        // Frames 1..(WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES - 1): reuse cached target with zero GL redraws.
        val expectedReuseFrames = FilamentRenderPolicy.WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES - 1
        assertTrue(expectedReuseFrames > 0)
        for (reuseIndex in 1..expectedReuseFrames) {
            assertFalse(
                "Stationary frame $reuseIndex must reuse cached water reflection target",
                pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false),
            )
            assertTrue(pass.reuseCachedTarget())
            assertTrue(pass.isReadyThisFrame)
            assertFalse(pass.wasRenderedThisFrame)
            assertTrue(pass.wasReusedThisFrame)
            assertEquals(initialTex, pass.reflectionTextureId)
            assertEquals(reuseIndex, pass.framesSinceRedraw)
        }
        assertEquals("Zero extra depth invalidations during reuse frames", 1, invalidateCalls)
        assertEquals("Zero extra glGenerateMipmap calls during reuse frames", 1, mipmapCalls)

        // Frame WATER_PLANAR_REFLECTION_MAX_STALE_FRAMES: triggers fresh redraw and resets staleness counter.
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))
        renderOnce()
        assertTrue(pass.wasRenderedThisFrame)
        assertFalse(pass.wasReusedThisFrame)
        assertEquals(0, pass.framesSinceRedraw)
        assertEquals(2, invalidateCalls)
        assertEquals(2, mipmapCalls)

        // Baseline stationary reuse holds.
        assertFalse(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))

        // 1. Water height change forces redraw.
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight + 1f, pose, verEpoch0, moderateLoad = false))

        // 2. Camera snap forces redraw even under moderate load.
        val snappedPose = pose.copy(eye = Vec3(132f, 128f, 24f))
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, snappedPose, verEpoch0, moderateLoad = true))

        // 3. Viewport resize invalidates cached target.
        assertFalse(pass.hasValidTargetFor(1280, 720, wantHdrColorTarget = true))
        assertTrue(pass.shouldRedrawForFrame(1280, 720, true, waterHeight, pose, verEpoch0, moderateLoad = false))

        // 4. HDR target toggle invalidates cached target.
        assertFalse(pass.hasValidTargetFor(vw, vh, wantHdrColorTarget = false))
        assertTrue(pass.shouldRedrawForFrame(vw, vh, false, waterHeight, pose, verEpoch0, moderateLoad = false))

        // 5. Structural / RLVa version change forces redraw.
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch1, moderateLoad = false))

        // 6. RLVa invalidation clears cached readiness while retaining allocated FBOs.
        val deletesBeforeInvalidate = deleteCalls
        pass.invalidateCachedReflection()
        assertFalse(pass.hasValidCachedTarget)
        assertFalse(pass.isReadyThisFrame)
        assertEquals(0, pass.reflectionTextureId)
        assertTrue(pass.hasAllocatedTargets)
        assertEquals(deletesBeforeInvalidate, deleteCalls)
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))

        // 7. Off-screen skip (markSkippedThisFrame) invalidates cached readiness while preserving FBOs.
        renderOnce()
        assertFalse(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))
        val deletesBeforeSkip = deleteCalls
        pass.markSkippedThisFrame()
        assertFalse(pass.hasValidCachedTarget)
        assertFalse(pass.isReadyThisFrame)
        assertEquals(0, pass.reflectionTextureId)
        assertTrue(pass.hasAllocatedTargets)
        assertEquals(deletesBeforeSkip, deleteCalls)
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))

        // 8. releaseTargets frees GPU handles and invalidates cached readiness.
        renderOnce()
        pass.releaseTargets()
        assertFalse(pass.hasValidCachedTarget)
        assertFalse(pass.hasAllocatedTargets)
        assertFalse(pass.reuseCachedTarget())
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))

        // 9. resetAfterContextLoss clears cached readiness without issuing glDelete*.
        renderOnce()
        val deletesBeforeContextLoss = deleteCalls
        pass.resetAfterContextLoss()
        assertEquals(deletesBeforeContextLoss, deleteCalls)
        assertFalse(pass.hasValidCachedTarget)
        assertFalse(pass.hasAllocatedTargets)
        assertTrue(pass.shouldRedrawForFrame(vw, vh, true, waterHeight, pose, verEpoch0, moderateLoad = false))
    }

    @Test
    fun reflectionOnlyDrawItemsAreExcludedFromMainPassAndKeptInWaterReflectionPass() {
        val ident = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
            this[12] = 128f
            this[13] = 128f
            this[14] = 25f
        }
        val bodyFace = GlesDrawItem(
            localId = 1L,
            mesh = "body",
            modelMatrix = ident,
            textureGlId = 1,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            isRigged = true,
            worldBoundingRadius = 1f,
            reflectionOnly = false,
        )
        val headFace = bodyFace.copy(mesh = "head", reflectionOnly = true)
        val transparentHeadSilhouette = headFace.copy(mesh = "head_silhouette", isTransparent = true)

        val mainOpaqueOut = ArrayList<GlesDrawItem<String>>()
        val mainOpaque = filterDrawItemsForMainPass(
            items = listOf(bodyFace, headFace),
            reflectionOnlyLocalIds = emptySet(),
            out = mainOpaqueOut,
        )
        assertEquals(listOf(bodyFace), mainOpaque)

        val mainTransOut = ArrayList<GlesDrawItem<String>>()
        val mainTrans = filterDrawItemsForMainPass(
            items = listOf(transparentHeadSilhouette),
            reflectionOnlyLocalIds = emptySet(),
            out = mainTransOut,
        )
        assertTrue(mainTrans.isEmpty())

        val reflOpaqueOut = ArrayList<GlesDrawItem<String>>()
        val reflOpaque = filterOpaqueDrawItemsForReflectionPass(
            opaqueItems = listOf(bodyFace, headFace),
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = reflOpaqueOut,
        )
        assertEquals(listOf(bodyFace, headFace), reflOpaque)

        val reflTransOut = ArrayList<GlesDrawItem<String>>()
        val reflTrans = filterTransparentDrawItemsForReflectionPass(
            transparentItems = listOf(transparentHeadSilhouette),
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = reflTransOut,
        )
        assertEquals(listOf(transparentHeadSilhouette), reflTrans)
    }

    @Test
    fun waterReflectionTransparentFilterSortsByReflectedCameraWithoutMutatingSourceOrDistSq() {
        val waterHeight = 20f
        val mainCamPos = floatArrayOf(128f, 128f, 30f)
        val reflCamPos = FloatArray(3)
        GlesWaterPlanarReflectionPass.buildMirroredCameraPos(mainCamPos, waterHeight, reflCamPos)
        assertArrayEquals(floatArrayOf(128f, 128f, 10f), reflCamPos, 1e-5f)

        fun itemAt(
            localId: Long,
            x: Float,
            y: Float,
            z: Float,
            mainDistSq: Float,
            localSortCenterZ: Float = 0f,
            dynamicLocalSortCenter: FloatArray? = null,
        ): GlesDrawItem<Int> = GlesDrawItem(
            localId = localId,
            mesh = localId.toInt(),
            modelMatrix = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                x, y, z, 1f,
            ),
            textureGlId = 1,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 0.5f,
            distSq = mainDistSq,
            worldBoundingRadius = 2f,
            localSortCenterZ = localSortCenterZ,
            dynamicLocalSortCenter = dynamicLocalSortCenter,
        )

        // Relative to main camera (128, 128, 30):
        // - lowFoliage (z=21): main distSq = 181 (farther), refl distSq = 221 (closer)
        // - midGlass via localSortCenterZ=+5 from z=20 (world z=25): main distSq = 125, refl distSq = 325
        // - dynamicRigged via dynamicLocalSortCenter=[0,0,+8] from z=20 (world z=28): main distSq = 104, refl distSq = 424
        // - highGlass (z=29): main distSq = 101 (closest), refl distSq = 461 (farthest)
        val dynamicCenter = floatArrayOf(0f, 0f, 8f)
        val lowFoliage = itemAt(1L, 128f, 138f, 21f, mainDistSq = 181f)
        val midGlass = itemAt(2L, 128f, 138f, 20f, mainDistSq = 125f, localSortCenterZ = 5f)
        val dynamicRigged = itemAt(3L, 128f, 138f, 20f, mainDistSq = 104f, localSortCenterZ = -2f, dynamicLocalSortCenter = dynamicCenter)
        val highGlass = itemAt(4L, 128f, 138f, 29f, mainDistSq = 101f)
        val sourceBuckets = mutableListOf(lowFoliage, midGlass, dynamicRigged, highGlass)

        // Null culler + empty reflectionOnlyLocalIds must copy into out and sort without mutating sourceBuckets.
        val out = ArrayList<GlesDrawItem<Int>>()
        val sortScratch = GlesTransparentSortScratch(initialCapacity = 16)
        val initialDistBuf = sortScratch.distSq
        val initialIdxBuf = sortScratch.indices
        val initialAuxBuf = sortScratch.auxIndices

        val sorted = filterTransparentDrawItemsForReflectionPass(
            transparentItems = sourceBuckets,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = out,
            allReflectionOnlyLocalIds = emptySet(),
            cameraPos = reflCamPos,
            sortScratch = sortScratch,
        )

        assertSame("Null-culler sort must write into caller scratch list", out, sorted)
        assertEquals(
            "Reflected camera at z=10 must reverse vertical transparent depth order",
            listOf(4L, 3L, 2L, 1L),
            sorted.map { it.localId },
        )
        assertEquals(
            "Source buckets.transparent must remain in original main-camera order",
            listOf(1L, 2L, 3L, 4L),
            sourceBuckets.map { it.localId },
        )
        assertEquals(181f, lowFoliage.distSq, 0f)
        assertEquals(125f, midGlass.distSq, 0f)
        assertEquals(104f, dynamicRigged.distSq, 0f)
        assertEquals(101f, highGlass.distSq, 0f)
        assertSame("Sort scratch distSq array must be reused", initialDistBuf, sortScratch.distSq)
        assertSame("Sort scratch indices array must be reused", initialIdxBuf, sortScratch.indices)
        assertSame("Sort scratch auxIndices array must be reused", initialAuxBuf, sortScratch.auxIndices)

        // Mutating dynamicLocalSortCenter updates reflected sort order on the next frame without reallocating scratch.
        dynamicCenter[2] = 0.5f // world z = 20.5 -> closer to reflCamPos than lowFoliage (z = 21)
        val resorted = filterTransparentDrawItemsForReflectionPass(
            transparentItems = sourceBuckets,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = out,
            allReflectionOnlyLocalIds = emptySet(),
            cameraPos = reflCamPos,
            sortScratch = sortScratch,
        )
        assertEquals(listOf(4L, 2L, 1L, 3L), resorted.map { it.localId })
        assertSame(initialDistBuf, sortScratch.distSq)

        // Invalid / short / non-finite cameraPos skips sorting and preserves incoming order.
        val invalidCamOut = ArrayList<GlesDrawItem<Int>>()
        val shortCamResult = filterTransparentDrawItemsForReflectionPass(
            transparentItems = sourceBuckets,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = invalidCamOut,
            allReflectionOnlyLocalIds = emptySet(),
            cameraPos = floatArrayOf(128f, 128f),
            sortScratch = sortScratch,
        )
        assertSame("Short cameraPos should skip sorting and return source list directly", sourceBuckets, shortCamResult)
        val nanCamResult = filterTransparentDrawItemsForReflectionPass(
            transparentItems = sourceBuckets,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = invalidCamOut,
            allReflectionOnlyLocalIds = emptySet(),
            cameraPos = floatArrayOf(Float.NaN, 128f, 10f),
            sortScratch = sortScratch,
        )
        assertSame("Non-finite cameraPos should skip sorting and return source list directly", sourceBuckets, nanCamResult)

        // Single-item list skips sorting safely.
        val singleSource = listOf(lowFoliage)
        val singleResult = filterTransparentDrawItemsForReflectionPass(
            transparentItems = singleSource,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = invalidCamOut,
            allReflectionOnlyLocalIds = emptySet(),
            cameraPos = reflCamPos,
            sortScratch = sortScratch,
        )
        assertSame(singleSource, singleResult)
    }

    @Test
    fun sortTransparentDrawItemsBackToFrontIsStableAcrossMergeRunsAndGrowsScratch() {
        // 40 items (> 16 insertion-sort run threshold) with grouped equal distances to verify merge stability & buffer growth.
        val camPos = floatArrayOf(0f, 0f, 0f)
        val items = ArrayList<GlesDrawItem<Int>>(40)
        // Assign 4 distance tiers (z = 2, 4, 6, 8) repeated 10 times so equidistant items span merge runs.
        for (i in 0 until 40) {
            val tier = (i % 4) + 1
            val z = tier * 2f
            items += GlesDrawItem(
                localId = i.toLong(),
                mesh = i,
                modelMatrix = floatArrayOf(
                    1f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f,
                    0f, 0f, 1f, 0f,
                    0f, 0f, z, 1f,
                ),
                textureGlId = 1,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 0.5f,
                distSq = 999f,
            )
        }
        val scratch = GlesTransparentSortScratch(initialCapacity = 16)
        sortTransparentDrawItemsBackToFront(items, camPos, scratch)

        assertTrue("Scratch buffer must grow to fit 40 items", scratch.distSq.size >= 40)
        val grownDistBuf = scratch.distSq

        // Expected order: tier 4 (i = 3, 7, 11, ...), tier 3 (2, 6, 10, ...), tier 2 (1, 5, 9, ...), tier 1 (0, 4, 8, ...).
        val expectedIds = buildList {
            for (tierRem in 3 downTo 0) {
                for (i in 0 until 40) {
                    if (i % 4 == tierRem) add(i.toLong())
                }
            }
        }
        assertEquals(expectedIds, items.map { it.localId })
        assertTrue("GlesDrawItem.distSq must never be mutated", items.all { it.distSq == 999f })

        // Re-running on already-sorted list reuses grown scratch buffers without reallocating or changing order.
        sortTransparentDrawItemsBackToFront(items, camPos, scratch)
        assertEquals(expectedIds, items.map { it.localId })
        assertSame("Grown scratch distSq array must be reused on subsequent calls", grownDistBuf, scratch.distSq)
    }

    private fun testMeshBuffer(id: Int): GlesMeshBuffer = GlesMeshBuffer(
        vbo = id * 10 + 1,
        ibo = id * 10 + 2,
        indexCount = 3,
        indexType = 0x1403,
        vertexCount = 3,
        faceIndex = 0,
        isRigged = false,
        boundsCenter = Vec3(0f, 0f, 0f),
        boundsHalfExtents = Vec3(1f, 1f, 1f),
        vao = id * 10 + 3,
    )

    private fun transmissiveDrawItem(
        localId: Long,
        pos: Vec3,
        radius: Float = 1f,
        isRigged: Boolean = false,
        isMirror: Boolean = false,
        mainDistSq: Float = 42f,
    ): GlesDrawItem<GlesMeshBuffer> = GlesDrawItem(
        localId = localId,
        mesh = testMeshBuffer(localId.toInt()),
        modelMatrix = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            pos.x, pos.y, pos.z, 1f,
        ),
        textureGlId = 1,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        distSq = mainDistSq,
        isRigged = isRigged,
        worldBoundingRadius = radius,
        transmissionFactor = 0.85f,
        isMirror = isMirror,
    )

    @Test
    fun waterReflectionTransmissiveFilterCullsSortsAndIsolatesScratchFromOpaqueAndTransparent() {
        val waterHeight = 20f
        val pose = CameraPose(
            eye = Vec3(128f, 100f, 30f),
            center = Vec3(128f, 128f, 20f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 55f,
        )
        val reflCamPos = FloatArray(3)
        GlesWaterPlanarReflectionPass.buildMirroredCameraPos(
            floatArrayOf(pose.eye.x, pose.eye.y, pose.eye.z),
            waterHeight,
            reflCamPos,
        )

        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.updateFrustum(
            eligible = true,
            pose = pose,
            fovDegrees = 55f,
            safeAspect = 16f / 9f,
            near = 0.25f,
            farDist = 128f,
            waterHeight = waterHeight,
        )

        val waterOnlyObj = SimObject(
            localId = 3001L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 34f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        val mirrorOnlyObj = SimObject(
            localId = 3002L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 34f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        cullingState.recordReflectionOnlyCandidates(
            listOf(
                SceneDrawCandidate(
                    obj = waterOnlyObj,
                    pos = waterOnlyObj.position,
                    rot = waterOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
                ),
                SceneDrawCandidate(
                    obj = mirrorOnlyObj,
                    pos = mirrorOnlyObj.position,
                    rot = mirrorOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR,
                ),
            ),
        )

        // Reflected camera is at (128, 100, 10).
        // - lowGlass (128, 118, 22): distSq = 18^2 + 12^2 = 468 (closest)
        // - highGlass (128, 122, 28): distSq = 22^2 + 18^2 = 808 (mid)
        // - waterOnlyGlass (128, 128, 34): distSq = 28^2 + 24^2 = 1360 (farthest, kept via waterReflectionOnlyLocalIds)
        // - mirrorOnlyGlass (3002): excluded (belongs only to planarMirrorOnlyLocalIds)
        // - behindCameraGlass (128, 60, 24): excluded by mirrored frustum
        // - riggedGlass (128, 110, 21): distSq = 10^2 + 11^2 = 221 (rigged kept conservatively)
        val lowGlass = transmissiveDrawItem(3003L, Vec3(128f, 118f, 22f), radius = 2f, mainDistSq = 11f)
        val highGlass = transmissiveDrawItem(3004L, Vec3(128f, 122f, 28f), radius = 2f, mainDistSq = 22f)
        val waterOnlyGlass = transmissiveDrawItem(3001L, Vec3(128f, 128f, 34f), radius = 2f, mainDistSq = 33f)
        val mirrorOnlyGlass = transmissiveDrawItem(3002L, Vec3(128f, 128f, 34f), radius = 2f, mainDistSq = 44f)
        val behindCameraGlass = transmissiveDrawItem(3005L, Vec3(128f, 60f, 24f), radius = 1f, mainDistSq = 55f)
        val riggedGlass = transmissiveDrawItem(3006L, Vec3(128f, 110f, 21f), radius = 1f, isRigged = true, mainDistSq = 66f)
        val sourceTransmissive = listOf(lowGlass, mirrorOnlyGlass, highGlass, behindCameraGlass, riggedGlass, waterOnlyGlass)

        val opaqueItem = transmissiveDrawItem(3010L, Vec3(128f, 118f, 22f), radius = 2f)
        val transparentItem = transmissiveDrawItem(3011L, Vec3(128f, 118f, 22f), radius = 2f)

        val reflOpaque = cullingState.filterReflectionOpaque(listOf(opaqueItem))
        val reflTransmissive = cullingState.filterReflectionTransmissive(sourceTransmissive, reflCamPos)
        val reflTransparent = cullingState.filterReflectionTransparent(listOf(transparentItem), reflCamPos)

        assertSame(cullingState.reflOpaqueScratch, reflOpaque)
        assertSame(cullingState.reflTransmissiveScratch, reflTransmissive)
        assertSame(cullingState.reflTransparentScratch, reflTransparent)
        assertEquals(listOf(3010L), reflOpaque.map { it.localId })
        assertEquals(listOf(3001L, 3004L, 3003L, 3006L), reflTransmissive.map { it.localId })
        assertEquals(listOf(3011L), reflTransparent.map { it.localId })
        // Source list order and distSq must remain untouched.
        assertEquals(listOf(3003L, 3002L, 3004L, 3005L, 3006L, 3001L), sourceTransmissive.map { it.localId })
        assertEquals(11f, lowGlass.distSq, 0f)
        assertEquals(22f, highGlass.distSq, 0f)
        assertEquals(33f, waterOnlyGlass.distSq, 0f)
    }

    @Test
    fun planarMirrorTransmissiveFilterExcludesMirrorsCullsSortsAndIsolatesScratch() {
        val pose = CameraPose(
            eye = Vec3(128f, 120f, 25f),
            center = Vec3(128f, 130f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val mirror = ResolvedPlanarMirror(
            localId = 4000L,
            planePoint = Vec3(128f, 130f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
            scale = Vec3(6f, 0.1f, 4f),
            clipDistance = 0f,
            ambiance = 1f,
            isDynamic = true,
            distSq = 100f,
        )
        // Reflected camera across y=130 is at (128, 140, 25) looking toward -Y (128, 130, 25).
        val mirrorCamPos = floatArrayOf(128f, 140f, 25f)

        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.updatePlanarMirrorFrustum(
            eligible = true,
            mirror = mirror,
            pose = pose,
            fovDegrees = 60f,
            safeAspect = 16f / 9f,
            near = 0.25f,
            farDist = 128f,
        )

        val mirrorOnlyObj = SimObject(
            localId = 4001L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 105f, 25f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        val waterOnlyObj = SimObject(
            localId = 4002L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 115f, 25f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        cullingState.recordReflectionOnlyCandidates(
            listOf(
                SceneDrawCandidate(
                    obj = mirrorOnlyObj,
                    pos = mirrorOnlyObj.position,
                    rot = mirrorOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR,
                ),
                SceneDrawCandidate(
                    obj = waterOnlyObj,
                    pos = waterOnlyObj.position,
                    rot = waterOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
                ),
            ),
        )

        // From mirrorCamPos (128, 140, 25) looking toward -Y:
        // - nearGlass (128, 125, 25): distSq = 225 (closest)
        // - farGlass (128, 112, 25): distSq = 784 (mid)
        // - mirrorOnlyGlass (128, 105, 25): distSq = 1225 (farthest, kept via planarMirrorOnlyLocalIds)
        // - waterOnlyGlass (4002): excluded
        // - mirrorSelf (4006, isMirror = true): excluded
        // - behindMirrorCamGlass (128, 175, 25): excluded by mirror frustum
        val nearGlass = transmissiveDrawItem(4003L, Vec3(128f, 125f, 25f), radius = 1f, mainDistSq = 7f)
        val farGlass = transmissiveDrawItem(4004L, Vec3(128f, 112f, 25f), radius = 1f, mainDistSq = 8f)
        val mirrorOnlyGlass = transmissiveDrawItem(4001L, Vec3(128f, 105f, 25f), radius = 1f, mainDistSq = 9f)
        val waterOnlyGlass = transmissiveDrawItem(4002L, Vec3(128f, 115f, 25f), radius = 1f, mainDistSq = 10f)
        val behindMirrorCamGlass = transmissiveDrawItem(4005L, Vec3(128f, 175f, 25f), radius = 1f, mainDistSq = 11f)
        val mirrorSelf = transmissiveDrawItem(4006L, Vec3(128f, 125f, 25f), radius = 1f, isMirror = true, mainDistSq = 12f)
        val sourceTransmissive = listOf(nearGlass, mirrorSelf, waterOnlyGlass, farGlass, behindMirrorCamGlass, mirrorOnlyGlass)

        val opaqueItem = transmissiveDrawItem(4010L, Vec3(128f, 125f, 25f), radius = 1f)
        val transparentItem = transmissiveDrawItem(4011L, Vec3(128f, 125f, 25f), radius = 1f)

        val mirrorOpaque = cullingState.filterPlanarMirrorOpaque(listOf(opaqueItem))
        val mirrorTransmissive = cullingState.filterPlanarMirrorTransmissive(sourceTransmissive, mirrorCamPos)
        val mirrorTransparent = cullingState.filterPlanarMirrorTransparent(listOf(transparentItem), mirrorCamPos)

        assertSame(cullingState.planarMirrorOpaqueScratch, mirrorOpaque)
        assertSame(cullingState.planarMirrorTransmissiveScratch, mirrorTransmissive)
        assertSame(cullingState.planarMirrorTransparentScratch, mirrorTransparent)
        assertEquals(listOf(4010L), mirrorOpaque.map { it.localId })
        assertEquals(listOf(4001L, 4004L, 4003L), mirrorTransmissive.map { it.localId })
        assertEquals(listOf(4011L), mirrorTransparent.map { it.localId })
        assertEquals(listOf(4003L, 4006L, 4002L, 4004L, 4005L, 4001L), sourceTransmissive.map { it.localId })
        assertEquals(7f, nearGlass.distSq, 0f)
        assertEquals(8f, farGlass.distSq, 0f)
    }

    @Test
    fun localProbeTransmissiveFilterExcludesMirrorsCullsByProbeVolumeSortsAndIsolatesScratch() {
        val probeCenter = Vec3(128f, 128f, 25f)
        val faceCamPos = floatArrayOf(128f, 128f, 25f)

        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.updateLocalProbeVolume(
            eligible = true,
            probeLocalId = 5000L,
            probeCenter = probeCenter,
            probeScale = Vec3(10f, 10f, 10f),
            drawDistanceMeters = 32f,
        )

        val probeOnlyObj = SimObject(
            localId = 5001L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 140f, 25f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        val mirrorOnlyObj = SimObject(
            localId = 5002L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 132f, 25f),
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = Vec3(2f, 2f, 2f),
        )
        cullingState.recordReflectionOnlyCandidates(
            listOf(
                SceneDrawCandidate(
                    obj = probeOnlyObj,
                    pos = probeOnlyObj.position,
                    rot = probeOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_LOCAL_PROBE,
                ),
                SceneDrawCandidate(
                    obj = mirrorOnlyObj,
                    pos = mirrorOnlyObj.position,
                    rot = mirrorOnlyObj.rotation,
                    distSq = 100f,
                    priorityTier = 1,
                    reflectionOnly = true,
                    visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR,
                ),
            ),
        )

        // From probeCenter (128, 128, 25):
        // - nearCrystal (128, 131, 25): distSq = 9 (inside probe volume)
        // - midCrystal (128, 136, 25): distSq = 64 (inside probe volume)
        // - probeOnlyCrystal (128, 140, 25): distSq = 144 (kept via localProbeOnlyLocalIds)
        // - mirrorOnlyCrystal (5002): excluded
        // - mirrorItem (5005, isMirror = true): excluded
        // - outsideVolumeCrystal (128, 240, 25): dist = 112m -> excluded by LocalProbeCullingVolume
        // - riggedCrystal (128, 130, 25): distSq = 4 (rigged kept conservatively)
        val nearCrystal = transmissiveDrawItem(5003L, Vec3(128f, 131f, 25f), radius = 1f, mainDistSq = 15f)
        val midCrystal = transmissiveDrawItem(5004L, Vec3(128f, 136f, 25f), radius = 1f, mainDistSq = 16f)
        val probeOnlyCrystal = transmissiveDrawItem(5001L, Vec3(128f, 140f, 25f), radius = 1f, mainDistSq = 17f)
        val mirrorOnlyCrystal = transmissiveDrawItem(5002L, Vec3(128f, 132f, 25f), radius = 1f, mainDistSq = 18f)
        val mirrorItem = transmissiveDrawItem(5005L, Vec3(128f, 131f, 25f), radius = 1f, isMirror = true, mainDistSq = 19f)
        val outsideVolumeCrystal = transmissiveDrawItem(5006L, Vec3(128f, 240f, 25f), radius = 1f, mainDistSq = 20f)
        val riggedCrystal = transmissiveDrawItem(5007L, Vec3(128f, 130f, 25f), radius = 1f, isRigged = true, mainDistSq = 21f)
        val sourceTransmissive = listOf(
            nearCrystal,
            mirrorItem,
            mirrorOnlyCrystal,
            midCrystal,
            outsideVolumeCrystal,
            riggedCrystal,
            probeOnlyCrystal,
        )

        val opaqueItem = transmissiveDrawItem(5010L, Vec3(128f, 131f, 25f), radius = 1f)

        val probeOpaque = cullingState.filterLocalProbeOpaque(listOf(opaqueItem))
        val probeTransmissive = cullingState.filterLocalProbeTransmissive(sourceTransmissive, faceCamPos)

        assertSame(cullingState.localProbeOpaqueScratch, probeOpaque)
        assertSame(cullingState.localProbeTransmissiveScratch, probeTransmissive)
        assertEquals(listOf(5010L), probeOpaque.map { it.localId })
        assertEquals(listOf(5001L, 5004L, 5003L, 5007L), probeTransmissive.map { it.localId })
        assertEquals(
            listOf(5003L, 5005L, 5002L, 5004L, 5006L, 5007L, 5001L),
            sourceTransmissive.map { it.localId },
        )
        assertEquals(15f, nearCrystal.distSq, 0f)
        assertEquals(16f, midCrystal.distSq, 0f)
        assertEquals(17f, probeOnlyCrystal.distSq, 0f)
    }
}
