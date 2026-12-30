package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BOUNCE_LIGHT_STRONG
import app.linkpoint.core.scene.BOUNCE_LIGHT_TINT
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.exposureLuminanceProxy
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesOffscreenFormatPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.resolveGlesOffscreenPostProgram
import app.linkpoint.viewer.world.gles.resolveGlesQualityPostOptions
import app.linkpoint.viewer.world.gles.syncGlesInteriorLighting
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral JVM unit tests for OpenGL ES parity of `bounceLightLevel`,
 * `adaptiveExposureEnabled`, `ssaoQuality`, and `ssrEnabled`:
 * - [syncGlesInteriorLighting] applying [BounceLight] to [Lighting.ambient] and [AdaptiveExposure] EV
 * - [resolveGlesOffscreenPostProgram] gating for SSAO, SSR, adaptive exposure, and fallbacks
 * - [GlesPostBloomPass.resolveAllocationPlan] requesting `sceneDepthTex`, SSAO FBOs, and SSR FBO
 * - [GlesPostBloomPass.resolveUniforms] across [SsaoQuality] tiers, SSR, and adaptive exposure
 * - [GlesFramebufferInvalidationPolicy] preserving `GL_DEPTH_ATTACHMENT` for DoF, SSAO, and SSR
 * - [GlesShaderCatalog.shaderPair] `POST_BLOOM` shader contracts on ES 3.0 and ES 2.0
 * - [GlesPostBloomPass.finishAndComposite] pass execution without FBO texture feedback loops
 */
class GlesSsaoSsrBounceExposureTest {
    private fun sampleAuroraFrame(bloomEnabled: Boolean = false) = AuroraAtmosphere.evaluate(
        sample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0),
        cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
        aspectRatio = 16f / 9f,
        waterHeight = 20f,
        timeSeconds = 1.0f,
        glowEnabled = bloomEnabled,
    )

    private fun createTrackingLibrary(
        preferEs3: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Pair<GlesShaderLibrary, MutableList<GlesShaderProgramId>> {
        val compiled = mutableListOf<GlesShaderProgramId>()
        var nextHandle = 100
        val versionLabel = if (preferEs3) "glsl_300_es" else "glsl_100"
        val maxBones = if (preferEs3) GlesShaderCatalog.MAX_GPU_BONES_ES3 else GlesShaderCatalog.MAX_GPU_BONES_ES2
        val lib = GlesShaderLibrary(
            preferEs3 = preferEs3,
            deviceTier = deviceTier,
            shadowDetail = 0,
            compilerDelegate = { id ->
                compiled += id
                GlesProgram(id, nextHandle++, versionLabel, maxBones) to
                    MaterialCompileRecord(id.programName, versionLabel, 256, 1L, error = null)
            },
        )
        lib.beginFrame(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET)
        return lib to compiled
    }

    @Test
    fun syncGlesInteriorLightingAppliesBounceTintAndAdaptiveExposureMatchingCoreControllers() {
        val lighting = Lighting().apply {
            ambient = floatArrayOf(0.08f, 0.08f, 0.10f)
            lightColor = floatArrayOf(0.95f, 0.90f, 0.80f)
            sky = floatArrayOf(0.35f, 0.55f, 0.95f)
        }
        val bounce = BounceLight()
        val exposure = AdaptiveExposure()

        // Disabled bounce & adaptive exposure leave ambient unchanged and return 0 EV.
        val rawAmbient = lighting.ambient.copyOf()
        val offEv = syncGlesInteriorLighting(
            lighting = lighting,
            bounceLight = bounce,
            adaptiveExposure = exposure,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f,
        )
        assertArrayEquals(rawAmbient, lighting.ambient, 1e-6f)
        assertEquals(0f, offEv, 1e-6f)

        // BOUNCE_LIGHT_TINT lifts ambient toward sky/light dominant color; BOUNCE_LIGHT_STRONG lifts further.
        lighting.ambient = rawAmbient.copyOf()
        val tintEv = syncGlesInteriorLighting(
            lighting = lighting,
            bounceLight = bounce,
            adaptiveExposure = exposure,
            bounceLightLevel = BOUNCE_LIGHT_TINT,
            adaptiveExposureEnabled = true,
            dtSeconds = 1f,
        )
        val tintedAmbient = lighting.ambient.copyOf()
        assertTrue("Tint should lift blue sky bounce channel", tintedAmbient[2] > rawAmbient[2] + 0.01f)
        assertTrue("Tint should lift red channel", tintedAmbient[0] > rawAmbient[0])

        val expectedAdaptive = AdaptiveExposure()
        val expectedEv = expectedAdaptive.update(
            exposureLuminanceProxy(tintedAmbient, lighting.lightColor),
            1f,
        )
        assertEquals(expectedEv, tintEv, 1e-5f)

        // Bright noon sky drives adaptive exposure negative; dark night sky drives it positive.
        val brightLighting = Lighting().apply {
            ambient = floatArrayOf(0.85f, 0.85f, 0.85f)
            lightColor = floatArrayOf(1.2f, 1.15f, 1.1f)
            sky = floatArrayOf(0.6f, 0.75f, 1.0f)
        }
        val brightExp = AdaptiveExposure()
        val brightEv = syncGlesInteriorLighting(
            lighting = brightLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = brightExp,
            bounceLightLevel = BOUNCE_LIGHT_STRONG,
            adaptiveExposureEnabled = true,
            dtSeconds = 2f,
        )
        assertTrue("Bright scene should pull adaptive exposure negative, got $brightEv", brightEv < 0f)

        val darkLighting = Lighting().apply {
            ambient = floatArrayOf(0.03f, 0.03f, 0.05f)
            lightColor = floatArrayOf(0.06f, 0.06f, 0.09f)
            sky = floatArrayOf(0.04f, 0.05f, 0.12f)
        }
        val darkExp = AdaptiveExposure()
        val darkEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = darkExp,
            bounceLightLevel = BOUNCE_LIGHT_STRONG,
            adaptiveExposureEnabled = true,
            dtSeconds = 3f,
        )
        assertTrue("Dark scene should lift adaptive exposure positive, got $darkEv", darkEv > 0f)

        // Disabling adaptive exposure resets controller and returns 0 EV immediately.
        val resetEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = darkExp,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f,
        )
        assertEquals(0f, resetEv, 1e-6f)
        assertEquals(0f, darkExp.ev, 1e-6f)
    }

    @Test
    fun resolveGlesOffscreenPostProgramEnablesForSsaoSsrAndAdaptiveExposureWhileHonoringGuards() {
        // SSAO alone enables POST_BLOOM on ES 3.0.
        run {
            val (lib, compiled) = createTrackingLibrary(preferEs3 = true)
            val prog = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = true,
                ssaoActive = true,
            )
            assertNotNull(prog)
            assertEquals(listOf(GlesShaderProgramId.POST_BLOOM), compiled)
        }

        // SSR alone enables POST_BLOOM on ES 3.0.
        run {
            val (lib, compiled) = createTrackingLibrary(preferEs3 = true)
            val prog = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = true,
                ssrEnabled = true,
            )
            assertNotNull(prog)
            assertEquals(listOf(GlesShaderProgramId.POST_BLOOM), compiled)
        }

        // Adaptive exposure alone enables POST_BLOOM on ES 3.0 even when depth textures are unsupported.
        run {
            val (lib, compiled) = createTrackingLibrary(preferEs3 = true)
            val prog = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = true,
                adaptiveExposureActive = true,
                depthTexUnsupported = true,
            )
            assertNotNull(prog)
            assertEquals(listOf(GlesShaderProgramId.POST_BLOOM), compiled)
        }

        // When depthTexUnsupported is true and only SSAO/SSR are active, skip POST_BLOOM compilation.
        run {
            val (lib, compiled) = createTrackingLibrary(preferEs3 = true)
            val prog = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = true,
                ssaoActive = true,
                ssrEnabled = true,
                depthTexUnsupported = true,
            )
            assertNull(prog)
            assertTrue(compiled.isEmpty())
        }

        // ES 2.0, CONSTRAINED, Battery Saver, and fboBroken all block POST_BLOOM cleanly.
        run {
            val (es2Lib, es2Compiled) = createTrackingLibrary(preferEs3 = false)
            assertNull(
                resolveGlesOffscreenPostProgram(
                    lib = es2Lib,
                    isEs3 = false,
                    bloomEnabled = false,
                    gradeActive = false,
                    allowOptionalPost = true,
                    ssaoActive = true,
                    ssrEnabled = true,
                    adaptiveExposureActive = true,
                ),
            )
            assertTrue(es2Compiled.isEmpty())

            val constrainedAllowed = isGlesOptionalPostAllowed(
                batterySaverEnabled = false,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalThrottling = false,
            )
            assertFalse(constrainedAllowed)
            val batterySaverAllowed = isGlesOptionalPostAllowed(
                batterySaverEnabled = true,
                deviceTier = DeviceTier.HIGH_END,
                thermalThrottling = false,
            )
            assertFalse(batterySaverAllowed)

            val (es3Lib, es3Compiled) = createTrackingLibrary(preferEs3 = true)
            assertNull(
                resolveGlesOffscreenPostProgram(
                    lib = es3Lib,
                    isEs3 = true,
                    fboBroken = true,
                    bloomEnabled = false,
                    gradeActive = false,
                    allowOptionalPost = true,
                    ssaoActive = true,
                    ssrEnabled = true,
                    adaptiveExposureActive = true,
                ),
            )
            assertNull(
                resolveGlesOffscreenPostProgram(
                    lib = es3Lib,
                    isEs3 = true,
                    fboBroken = false,
                    bloomEnabled = false,
                    gradeActive = false,
                    allowOptionalPost = constrainedAllowed,
                    ssaoActive = true,
                    ssrEnabled = true,
                    adaptiveExposureActive = true,
                ),
            )
            assertTrue(es3Compiled.isEmpty())
        }
    }

    @Test
    fun allocationPlanRequestsDepthTextureAndTargetsForSsaoAndSsrOnlyWhenSupported() {
        val ssaoOnly = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            wantSsao = true,
            wantSsr = false,
        )
        assertTrue(ssaoOnly.allocateSceneFbo)
        assertTrue(ssaoOnly.allocateDepthTexture)
        assertTrue(ssaoOnly.allocateSsaoFbos)
        assertFalse(ssaoOnly.allocateSsrFbo)
        assertFalse(ssaoOnly.allocateMaterialMask)
        assertFalse(ssaoOnly.allocateDofFbos)
        assertFalse(ssaoOnly.allocateBloomFbos)
        assertTrue(ssaoOnly.preferHdrColorTarget)

        val ssrOnly = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            wantSsao = false,
            wantSsr = true,
        )
        assertTrue(ssrOnly.allocateSceneFbo)
        assertTrue(ssrOnly.allocateDepthTexture)
        assertFalse(ssrOnly.allocateSsaoFbos)
        assertTrue(ssrOnly.allocateSsrFbo)
        assertTrue(ssrOnly.allocateMaterialMask)
        assertTrue(ssrOnly.preferHdrColorTarget)

        // Driver rejects depth texture: falls back to bloom/grading without SSAO/SSR FBOs or MRT mask.
        val depthRejected = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = true,
            depthTexUnsupported = true,
            wantSsao = true,
            wantSsr = true,
        )
        assertTrue(depthRejected.allocateSceneFbo)
        assertTrue(depthRejected.allocateBloomFbos)
        assertFalse(depthRejected.allocateDepthTexture)
        assertFalse(depthRejected.allocateDofFbos)
        assertFalse(depthRejected.allocateSsaoFbos)
        assertFalse(depthRejected.allocateSsrFbo)
        assertFalse(depthRejected.allocateMaterialMask)

        // ES 2.0 and broken FBO allocate nothing (zero MRT allocations).
        val es2Plan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = false,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = true,
            wantSsao = true,
            wantSsr = true,
        )
        assertFalse(es2Plan.allocateSceneFbo)
        assertFalse(es2Plan.allocateDepthTexture)
        assertFalse(es2Plan.allocateSsaoFbos)
        assertFalse(es2Plan.allocateSsrFbo)
        assertFalse(es2Plan.allocateMaterialMask)

        val brokenPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = true,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = true,
            wantSsao = true,
            wantSsr = true,
        )
        assertFalse(brokenPlan.allocateSceneFbo)
        assertFalse(brokenPlan.allocateMaterialMask)
        assertFalse(brokenPlan.allocateSsrFbo)

        // Toggling SSR triggers sceneFbo reallocation to attach/detach GL_COLOR_ATTACHMENT1.
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = true,
                plan = ssrOnly,
                materialMaskAllocated = false,
            ),
        )
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = true,
                plan = ssrOnly,
                materialMaskAllocated = true,
            ),
        )
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = true,
                plan = ssaoOnly,
                materialMaskAllocated = true,
            ),
        )
    }

    @Test
    fun dofFboFailureLatchesDedicatedFlagWithoutPoisoningSharedDepthPassesAndResetsOnTeardown() {
        val pass = GlesPostBloomPass(isEs3 = true)

        fun setField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }

        fun getBooleanField(name: String): Boolean = GlesPostBloomPass::class.java.getDeclaredField(name).apply {
            isAccessible = true
        }.getBoolean(pass)

        // Seed an active offscreen scene FBO with depth texture, SSAO, SSR, and water refraction ready,
        // but DoF FBOs unallocated so beginScenePass attempts allocateDofFbos and fails under JVM GL stubs.
        setField("quadVbo", 7)
        setField("fboWidth", 1080)
        setField("fboHeight", 1920)
        setField("sceneFbo", 100)
        setField("sceneColorTex", 101)
        setField("sceneDepthTex", 102)
        setField("sceneMaterialTex", 103)
        setField("depthTexAllocated", true)
        setField("materialMaskAllocated", true)
        setField("allocatedHdrRequested", true)
        setField("ssaoFboA", 201)
        setField("ssaoTexA", 202)
        setField("ssaoFboB", 203)
        setField("ssaoTexB", 204)
        setField("ssrFbo", 301)
        setField("ssrTex", 302)
        setField("refractFbo", 401)
        setField("refractColorTex", 402)
        setField("refractDepthTex", 403)
        setField("refractFboAllocated", true)

        val offscreenActive = pass.beginScenePass(
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = true,
            wantHdrColorTarget = true,
            wantWaterRefraction = true,
            wantSsao = true,
            wantSsr = true,
            wantParticleDepthSnapshot = true,
        )
        assertTrue(offscreenActive)
        assertTrue("Failed allocateDofFbos must latch dofFboUnsupported", getBooleanField("dofFboUnsupported"))
        assertFalse("DoF failure must not poison shared depthTexUnsupported", pass.isDepthTexUnsupported)
        assertTrue("DoF failure must preserve sceneDepthTex allocation state", pass.isSceneDepthTexAllocated)
        assertFalse("isDepthTexReady must be false when DoF FBOs are unallocated", pass.isDepthTexReady)
        assertTrue("SSAO must remain ready after DoF FBO failure", pass.isSsaoReady)
        assertTrue("SSR must remain ready after DoF FBO failure", pass.isSsrReady)
        assertTrue("Water refraction must remain ready after DoF FBO failure", pass.isWaterRefractionReady)

        // With dofFboUnsupported latched, beginScenePass gates wantDofDepth = false while keeping
        // depthTexUnsupported = false so SSAO, SSR, particle depth snapshot, and refraction keep depth.
        val dofLatched = getBooleanField("dofFboUnsupported")
        val sharedDepthPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = true && !dofLatched,
            depthTexUnsupported = pass.isDepthTexUnsupported,
            preferHdrColorTarget = true,
            wantWaterRefraction = true,
            wantSsao = true,
            wantSsr = true,
            wantParticleDepthSnapshot = true,
        )
        assertFalse(sharedDepthPlan.allocateDofFbos)
        assertTrue(sharedDepthPlan.allocateDepthTexture)
        assertTrue(sharedDepthPlan.allocateSsaoFbos)
        assertTrue(sharedDepthPlan.allocateSsrFbo)
        assertTrue(sharedDepthPlan.allocateMaterialMask)
        assertTrue(sharedDepthPlan.allocateWaterRefractionFbo)

        // When DoF was the sole depth consumer, gating wantDofDepth off drops allocateDepthTexture
        // so needsSceneFboReallocation triggers once to release the orphaned sceneDepthTex.
        val soleDofPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = true && !dofLatched,
            depthTexUnsupported = pass.isDepthTexUnsupported,
            preferHdrColorTarget = true,
            wantWaterRefraction = false,
            wantSsao = false,
            wantSsr = false,
            wantParticleDepthSnapshot = false,
        )
        assertFalse(soleDofPlan.allocateDofFbos)
        assertFalse(soleDofPlan.allocateDepthTexture)
        assertTrue(
            "Sole-consumer DoF latch must trigger one-time sceneFbo reallocation to free sceneDepthTex",
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = true,
                plan = soleDofPlan,
                materialMaskAllocated = false,
            ),
        )
        assertFalse(
            "After sceneDepthTex is released, steady-state frames must not reallocate sceneFbo",
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = soleDofPlan,
                materialMaskAllocated = false,
            ),
        )

        // Resize teardown via destroyFbos must preserve dofFboUnsupported mid-session.
        val destroyFbosMethod = GlesPostBloomPass::class.java.getDeclaredMethod("destroyFbos").apply {
            isAccessible = true
        }
        check(destroyFbosMethod.invoke(pass) == null)
        assertTrue("destroyFbos must not clear dofFboUnsupported on resize", getBooleanField("dofFboUnsupported"))

        // Explicit releaseTargets and destroy must clear dofFboUnsupported for fresh context / reallocation.
        pass.releaseTargets()
        assertFalse("releaseTargets must reset dofFboUnsupported", getBooleanField("dofFboUnsupported"))

        setField("dofFboUnsupported", true)
        pass.destroy()
        assertFalse("destroy must reset dofFboUnsupported", getBooleanField("dofFboUnsupported"))
    }

    @Test
    fun resolveUniformsScalesAcrossSsaoQualityTiersAndHandlesSsrAndAdaptiveExposure() {
        val frame = sampleAuroraFrame(bloomEnabled = false)
        val defaultGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT)

        val offU = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            depthTexAvailable = true,
            ssaoQuality = SsaoQuality.OFF,
        )
        val lowU = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            depthTexAvailable = true,
            ssaoQuality = SsaoQuality.LOW,
        )
        val medU = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            depthTexAvailable = true,
            ssaoQuality = SsaoQuality.MEDIUM,
        )
        val highU = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            depthTexAvailable = true,
            ssaoQuality = SsaoQuality.HIGH,
        )

        assertFalse(offU.offscreenEnabled)
        assertFalse(offU.ssaoActive)
        assertEquals(0, offU.ssaoSampleCount)

        assertTrue(lowU.offscreenEnabled)
        assertTrue(lowU.ssaoActive)
        assertTrue(medU.ssaoActive)
        assertTrue(highU.ssaoActive)

        assertTrue(lowU.ssaoSampleCount in 1 until medU.ssaoSampleCount)
        assertTrue(medU.ssaoSampleCount < highU.ssaoSampleCount)
        assertTrue(lowU.ssaoRadius < medU.ssaoRadius)
        assertTrue(medU.ssaoRadius < highU.ssaoRadius)
        assertTrue(lowU.ssaoIntensity < medU.ssaoIntensity)
        assertTrue(medU.ssaoIntensity < highU.ssaoIntensity)

        // SSR and adaptive exposure activate offscreen post and populate uniforms.
        val ssrAndExp = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            depthTexAvailable = true,
            ssrEnabled = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = -0.45f,
        )
        assertTrue(ssrAndExp.offscreenEnabled)
        assertTrue(ssrAndExp.ssrActive)
        assertEquals(GlesPostBloomPass.DEFAULT_SSR_STRENGTH, ssrAndExp.ssrStrength, 1e-5f)
        assertEquals(-0.45f, ssrAndExp.adaptiveExposureEv, 1e-5f)

        // Missing depth texture disables SSAO/SSR while preserving adaptive exposure.
        val noDepth = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            depthTexAvailable = false,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = 0.35f,
        )
        assertTrue(noDepth.offscreenEnabled)
        assertFalse(noDepth.ssaoActive)
        assertFalse(noDepth.ssrActive)
        assertEquals(0f, noDepth.ssrStrength, 1e-6f)
        assertEquals(0.35f, noDepth.adaptiveExposureEv, 1e-5f)

        // Battery Saver and ES 2.0 disable SSAO, SSR, and adaptive exposure cleanly.
        val batterySaver = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            depthTexAvailable = true,
            batterySaverEnabled = true,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = 0.50f,
        )
        assertFalse(batterySaver.offscreenEnabled)
        assertFalse(batterySaver.ssaoActive)
        assertFalse(batterySaver.ssrActive)
        assertEquals(0f, batterySaver.adaptiveExposureEv, 1e-6f)

        val es2 = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = false,
            depthTexAvailable = false,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = 0.50f,
        )
        assertFalse(es2.offscreenEnabled)
        assertFalse(es2.ssaoActive)
        assertFalse(es2.ssrActive)
        assertEquals(0f, es2.adaptiveExposureEv, 1e-6f)
    }

    @Test
    fun framebufferInvalidationPolicyPreservesDepthForSsaoAndSsr() {
        val color0 = GlesFramebufferInvalidationPolicy.GL_COLOR_ATTACHMENT0
        val depth = GlesFramebufferInvalidationPolicy.GL_DEPTH_ATTACHMENT

        // SSAO active preserves depth pre-composite and discards color+depth post-composite.
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
                isEs3 = true,
                dofActive = false,
                ssaoActive = true,
                ssrActive = false,
            ),
        )
        assertArrayEquals(
            intArrayOf(color0, depth),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
                isEs3 = true,
                dofActive = false,
                ssaoActive = true,
                ssrActive = false,
            ),
        )

        // SSR active preserves depth pre-composite and discards color+depth post-composite.
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
                isEs3 = true,
                dofActive = false,
                ssaoActive = false,
                ssrActive = true,
            ),
        )
        assertArrayEquals(
            intArrayOf(color0, depth),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
                isEs3 = true,
                dofActive = false,
                ssaoActive = false,
                ssrActive = true,
            ),
        )

        // ES 2.0 always returns empty arrays.
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
                isEs3 = false,
                dofActive = false,
                ssaoActive = true,
                ssrActive = true,
            ),
        )
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
                isEs3 = false,
                dofActive = false,
                ssaoActive = true,
                ssrActive = true,
            ),
        )

        // Post-SSR invalidation discards GL_COLOR_ATTACHMENT1 on ES 3.0 only.
        val color1 = GlesFramebufferInvalidationPolicy.GL_COLOR_ATTACHMENT1
        assertArrayEquals(
            intArrayOf(color1),
            GlesFramebufferInvalidationPolicy.scenePostSsrAttachments(
                isEs3 = true,
                materialMaskActive = true,
            ),
        )
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePostSsrAttachments(
                isEs3 = true,
                materialMaskActive = false,
            ),
        )
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePostSsrAttachments(
                isEs3 = false,
                materialMaskActive = true,
            ),
        )
        assertArrayEquals(
            intArrayOf(color0, color1, depth),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
                isEs3 = true,
                dofActive = false,
                ssaoActive = false,
                ssrActive = true,
                materialMaskActive = true,
            ),
        )
    }

    @Test
    fun materialMaskFormatPolicyPrefersRg8AtSixBytesPerPixelCombinedWithHdrSceneColor() {
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RG8, GlesOffscreenFormatPolicy.SPEC_RGBA8),
            GlesOffscreenFormatPolicy.materialMaskTargetCandidates(isEs3 = true),
        )
        assertTrue(GlesOffscreenFormatPolicy.materialMaskTargetCandidates(isEs3 = false).isEmpty())

        // HDR sceneColorTex stays on GL_R11F_G11F_B10F (4 BPP) + GL_RG8 (2 BPP) = 6 BPP total.
        val primaryColor = GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = true, requireHdr = true).first()
        val primaryMask = GlesOffscreenFormatPolicy.materialMaskTargetCandidates(isEs3 = true).first()
        assertEquals(GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F, primaryColor)
        assertEquals(GlesOffscreenFormatPolicy.SPEC_RG8, primaryMask)
        assertEquals(6, primaryColor.bytesPerPixel + primaryMask.bytesPerPixel)

        // Exact byte accounting for 1000x500 scene with R11F_G11F_B10F (4 BPP) + RG8 (2 BPP) + DEPTH24 (3 BPP).
        val bytesWithRg8 = GlesPostBloomPass.computeAllocatedTargetBytes(
            fboWidth = 1000,
            fboHeight = 500,
            hasSceneColor = true,
            colorBytesPerPixel = primaryColor.bytesPerPixel,
            hasSceneDepth = true,
            sceneDepthBytesPerPixel = 3,
            hasMaterialMask = true,
            materialMaskBytesPerPixel = primaryMask.bytesPerPixel,
        )
        assertEquals(500_000L * (4L + 2L + 3L), bytesWithRg8)

        val bytesWithRgba8Fallback = GlesPostBloomPass.computeAllocatedTargetBytes(
            fboWidth = 1000,
            fboHeight = 500,
            hasSceneColor = true,
            colorBytesPerPixel = primaryColor.bytesPerPixel,
            hasSceneDepth = true,
            sceneDepthBytesPerPixel = 3,
            hasMaterialMask = true,
            materialMaskBytesPerPixel = GlesOffscreenFormatPolicy.SPEC_RGBA8.bytesPerPixel,
        )
        assertEquals(500_000L * (4L + 4L + 3L), bytesWithRgba8Fallback)
    }

    @Test
    fun ssrTargetCandidatesProbeRgba16fForAllHdrSceneTargetsAndFallbackCleanly() {
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA16F, GlesOffscreenFormatPolicy.SPEC_RGBA8),
            GlesOffscreenFormatPolicy.ssrTargetCandidates(
                isEs3 = true,
                sceneColorTarget = GlesOffscreenFormatPolicy.SPEC_RGBA16F,
            ),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA16F, GlesOffscreenFormatPolicy.SPEC_RGBA8),
            GlesOffscreenFormatPolicy.ssrTargetCandidates(
                isEs3 = true,
                sceneColorTarget = GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F,
            ),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA8),
            GlesOffscreenFormatPolicy.ssrTargetCandidates(
                isEs3 = true,
                sceneColorTarget = GlesOffscreenFormatPolicy.SPEC_RGBA8,
            ),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA_ES2),
            GlesOffscreenFormatPolicy.ssrTargetCandidates(
                isEs3 = false,
                sceneColorTarget = GlesOffscreenFormatPolicy.SPEC_RGBA16F,
            ),
        )
    }

    @Test
    fun postBloomShaderDeclaresPortableEs3SsaoSsrAndAdaptiveExposurePasses() {
        val es3Fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = true).fragmentSource
        assertTrue(es3Fs.contains("#version 300 es"))
        assertFalse("Must not require vendor GL extensions", es3Fs.contains("#extension"))
        assertTrue(es3Fs.contains("uniform sampler2D uSsaoTex;"))
        assertTrue(es3Fs.contains("uniform sampler2D uSsrTex;"))
        assertTrue(es3Fs.contains("uniform sampler2D uMaterialMaskTex;"))
        assertTrue(es3Fs.contains("uniform float uAdaptiveExposureEv;"))
        assertTrue(es3Fs.contains("uniform highp vec2 uProjScale;"))
        assertTrue(es3Fs.contains("uniform vec4 uSsaoParams;"))
        assertTrue(es3Fs.contains("uniform float uSsrStrength;"))
        assertTrue(es3Fs.contains("uniform float uSsrHdrTarget;"))
        assertTrue(es3Fs.contains("exp2(uGradeExposureEv + uAdaptiveExposureEv)"))
        assertTrue(es3Fs.contains("uPassMode == 5"))
        assertTrue(es3Fs.contains("uPassMode == 6"))
        assertTrue(es3Fs.contains("uPassMode == 7"))
        assertTrue(es3Fs.contains("uPassMode == 8"))
        assertTrue(es3Fs.contains("reconstructViewNormal"))
        assertTrue("Pass 8 must sample uMaterialMaskTex for (roughness, metallic)", es3Fs.contains("texture(uMaterialMaskTex, vUv).rg"))
        assertTrue("Pass 8 must early-out on rough matte surfaces", es3Fs.contains("roughness >= ssrMaxRoughness"))
        assertTrue("Pass 8 must weight Fresnel by metallic F0 and smoothness", es3Fs.contains("float f0 = mix(0.04, 0.85, metallic);"))
        assertTrue("Pass 8 must apply per-pixel dither jitter", es3Fs.contains("gl_FragCoord.xy") && es3Fs.contains("jitter"))
        assertTrue("Pass 8 must bound hit thickness below thin-wall depth", es3Fs.contains("clamp(stepLen * 0.45, 0.08, 0.45)"))
        assertTrue("Pass 8 must refine hits with binary search", es3Fs.contains("for (int b = 0; b < 5; b++)"))
        assertTrue("Pass 8 must keep 0.45 SSR alpha cap", es3Fs.contains("clamp(ssr.a, 0.0, 0.45)"))
        assertTrue("Pass 8 must compress fallback SSR hits reversibly", es3Fs.contains("sqrt(safeHit / (vec3(1.0) + safeHit))"))
        assertTrue("Pass 8 must premultiply SSR output by hitWeight", es3Fs.contains("vec4(ssrRgb * hitWeight, hitWeight)"))
        assertTrue(
            "Pass 2 must composite premultiplied HDR SSR without dark halos",
            es3Fs.contains("sceneCol = sceneCol * (1.0 - ssrAlpha) + ssr.rgb;"),
        )
        assertTrue(
            "Pass 2 must guard miss pixels and clamp unpremultiplied RGBA8 SSR before inverting",
            es3Fs.contains("else if (ssr.a > 1e-4)") &&
                es3Fs.contains("clamp(ssr.rgb / max(ssr.a, 1e-4), 0.0, 0.992)") &&
                es3Fs.contains("ssrSq / max(vec3(1.0) - ssrSq, vec3(1e-4))"),
        )
    }

    @Test
    fun finishAndCompositeUploadsSsrHdrTargetFlagMatchingActiveSsrTarget() {
        val locSsrHdrTarget = 21
        val postProgram = GlesProgram(
            id = GlesShaderProgramId.POST_BLOOM,
            handle = 43,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(postProgram)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        check(putMethod.invoke(uniformCache, "uSsrHdrTarget", locSsrHdrTarget) == null)

        val uniformFloats = HashMap<Int, Float>()
        val pass = GlesPostBloomPass(
            isEs3 = true,
            glBindFramebuffer = { _, _ -> },
            glViewport = { _, _, _, _ -> },
            glActiveTexture = { _ -> },
            glBindTexture = { _, _ -> },
            glUniform1i = { _, _ -> },
            glUniform1f = { location, value -> uniformFloats[location] = value },
            glDrawArrays = { _, _, _ -> },
        )

        fun setField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }

        setField("quadVbo", 7)
        setField("fboWidth", 640)
        setField("fboHeight", 360)
        setField("sceneFbo", 100)
        setField("sceneColorTex", 101)
        setField("sceneMaterialTex", 103)
        setField("materialMaskAllocated", true)
        setField("sceneDepthTex", 102)
        setField("depthTexAllocated", true)
        setField("ssrFbo", 501)
        setField("ssrTex", 502)
        setField("activeColorTarget", GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F)
        setField("activeMaterialMaskTarget", GlesOffscreenFormatPolicy.SPEC_RG8)

        // Verify allocatedTargetBytes includes RG8 material mask (640x360 * 2 BPP).
        val expectedSceneAndMask = 640L * 360L * (4L + 2L)
        assertEquals(expectedSceneAndMask, pass.allocatedTargetBytes)

        // Missing material mask disables isSsrReady cleanly (MRT driver rejection fallback).
        setField("materialMaskAllocated", false)
        assertFalse(pass.isSsrReady)
        setField("materialMaskAllocated", true)
        assertTrue(pass.isSsrReady)

        // HDR RGBA16F SSR target uploads uSsrHdrTarget = 1f.
        setField("activeSsrTarget", GlesOffscreenFormatPolicy.SPEC_RGBA16F)
        assertTrue(pass.isHdrSsrTargetActive)
        setField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = sampleAuroraFrame(bloomEnabled = false),
            grade = CinematicLook.resolve(CinematicLookSettings.DEFAULT),
            ssrEnabled = true,
        )
        assertEquals(1f, uniformFloats[locSsrHdrTarget] ?: -1f, 1e-6f)

        // RGBA8 fallback SSR target uploads uSsrHdrTarget = 0f.
        uniformFloats.clear()
        setField("activeSsrTarget", GlesOffscreenFormatPolicy.SPEC_RGBA8)
        assertFalse(pass.isHdrSsrTargetActive)
        setField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = sampleAuroraFrame(bloomEnabled = false),
            grade = CinematicLook.resolve(CinematicLookSettings.DEFAULT),
            ssrEnabled = true,
        )
        assertEquals(0f, uniformFloats[locSsrHdrTarget] ?: -1f, 1e-6f)
    }

    @Test
    fun finishAndCompositeExecutesSsaoAndSsrPassesWithoutTextureFeedbackLoops() {
        val sceneColorTexId = 101
        val sceneDepthTexId = 102
        val sceneMaterialTexId = 103
        val ssaoFboAId = 401
        val ssaoTexAId = 402
        val ssaoFboBId = 403
        val ssaoTexBId = 404
        val ssrFboId = 501
        val ssrTexId = 502

        val fboColorAttachments = mapOf(
            ssaoFboAId to ssaoTexAId,
            ssaoFboBId to ssaoTexBId,
            ssrFboId to ssrTexId,
        )

        val locScene = 10
        val locBloom = 11
        val locDepth = 12
        val locDof = 13
        val locSsao = 14
        val locSsr = 15
        val locMode = 16
        val locToneMapper = 17
        val locMaterialMask = 18

        val postProgram = GlesProgram(
            id = GlesShaderProgramId.POST_BLOOM,
            handle = 42,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(postProgram)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        for ((name, loc) in mapOf(
            "uSceneTex" to locScene,
            "uBloomTex" to locBloom,
            "uDepthTex" to locDepth,
            "uDofTex" to locDof,
            "uSsaoTex" to locSsao,
            "uSsrTex" to locSsr,
            "uMaterialMaskTex" to locMaterialMask,
            "uPassMode" to locMode,
            "uToneMapper" to locToneMapper,
        )) {
            check(putMethod.invoke(uniformCache, name, loc) == null)
        }

        var boundFbo = 0
        var activeTexture = GLES20.GL_TEXTURE0
        val boundTextures = IntArray(7)
        val uniformInts = HashMap<Int, Int>()
        val executedModes = mutableListOf<Int>()

        val pass = GlesPostBloomPass(
            isEs3 = true,
            glBindFramebuffer = { target, framebuffer ->
                if (target == GLES20.GL_FRAMEBUFFER) {
                    boundFbo = framebuffer
                }
            },
            glViewport = { _, _, _, _ -> },
            glActiveTexture = { texture -> activeTexture = texture },
            glBindTexture = { target, texture ->
                if (target == GLES20.GL_TEXTURE_2D) {
                    val unit = activeTexture - GLES20.GL_TEXTURE0
                    if (unit in boundTextures.indices) {
                        boundTextures[unit] = texture
                    }
                }
            },
            glUniform1i = { location, value -> uniformInts[location] = value },
            glDrawArrays = { _, _, _ ->
                executedModes += (uniformInts[locMode] ?: -1)
                val attachedTex = fboColorAttachments[boundFbo]
                if (attachedTex != null) {
                    for ((samplerName, loc) in listOf(
                        "uSceneTex" to locScene,
                        "uBloomTex" to locBloom,
                        "uDepthTex" to locDepth,
                        "uDofTex" to locDof,
                        "uSsaoTex" to locSsao,
                        "uSsrTex" to locSsr,
                        "uMaterialMaskTex" to locMaterialMask,
                    )) {
                        val unit = uniformInts[loc] ?: 0
                        val sampledTex = boundTextures.getOrElse(unit) { 0 }
                        assertFalse(
                            "Feedback loop on FBO $boundFbo (attachment $attachedTex): " +
                                "$samplerName points to GL_TEXTURE$unit which binds $sampledTex",
                            sampledTex == attachedTex,
                        )
                    }
                }
            },
        )

        fun setField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }

        setField("quadVbo", 7)
        setField("fboWidth", 640)
        setField("fboHeight", 360)
        setField("sceneFbo", 100)
        setField("sceneColorTex", sceneColorTexId)
        setField("sceneMaterialTex", sceneMaterialTexId)
        setField("materialMaskAllocated", true)
        setField("sceneDepthTex", sceneDepthTexId)
        setField("depthTexAllocated", true)
        setField("ssaoFboA", ssaoFboAId)
        setField("ssaoTexA", ssaoTexAId)
        setField("ssaoFboB", ssaoFboBId)
        setField("ssaoTexB", ssaoTexBId)
        setField("ssrFbo", ssrFboId)
        setField("ssrTex", ssrTexId)
        setField("activeColorTarget", GlesOffscreenFormatPolicy.SPEC_RGBA16F)

        // Pre-seed stale unit 5 & 6 bindings to verify feedback-loop prevention across frames.
        boundTextures[5] = ssaoTexAId
        boundTextures[6] = ssrTexId
        uniformInts[locSsao] = 5
        uniformInts[locSsr] = 6
        setField("activeOffscreen", true)

        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = sampleAuroraFrame(bloomEnabled = false),
            grade = CinematicLook.resolve(CinematicLookSettings.DEFAULT),
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = -0.25f,
        )

        // Expected pass order: SSAO (6), bilateral H (7), bilateral V (7), SSR (8), composite (2).
        assertEquals(listOf(6, 7, 7, 8, 2), executedModes)
        // Units 1..6 must be unbound after composite to avoid leaking FBO attachments.
        for (unit in 1..6) {
            assertEquals("GL_TEXTURE$unit must be unbound after composite", 0, boundTextures[unit])
        }
    }

    @Test
    fun finishAndCompositeBindsSsaoAndSsrTexturesForDofPass3WithoutFeedbackLoops() {
        val sceneColorTexId = 101
        val sceneDepthTexId = 102
        val sceneMaterialTexId = 103
        val dofFboAId = 301
        val dofTexAId = 302
        val dofFboBId = 303
        val dofTexBId = 304
        val ssaoFboAId = 401
        val ssaoTexAId = 402
        val ssaoFboBId = 403
        val ssaoTexBId = 404
        val ssrFboId = 501
        val ssrTexId = 502

        val fboColorAttachments = mapOf(
            dofFboAId to dofTexAId,
            dofFboBId to dofTexBId,
            ssaoFboAId to ssaoTexAId,
            ssaoFboBId to ssaoTexBId,
            ssrFboId to ssrTexId,
        )

        val locScene = 10
        val locBloom = 11
        val locDepth = 12
        val locDof = 13
        val locSsao = 14
        val locSsr = 15
        val locMode = 16
        val locToneMapper = 17
        val locMaterialMask = 18

        val postProgram = GlesProgram(
            id = GlesShaderProgramId.POST_BLOOM,
            handle = 42,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(postProgram)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        for ((name, loc) in mapOf(
            "uSceneTex" to locScene,
            "uBloomTex" to locBloom,
            "uDepthTex" to locDepth,
            "uDofTex" to locDof,
            "uSsaoTex" to locSsao,
            "uSsrTex" to locSsr,
            "uMaterialMaskTex" to locMaterialMask,
            "uPassMode" to locMode,
            "uToneMapper" to locToneMapper,
        )) {
            check(putMethod.invoke(uniformCache, name, loc) == null)
        }

        data class Pass3BindingSnapshot(
            val fbo: Int,
            val sceneTex: Int,
            val ssaoUnit: Int,
            val ssaoTex: Int,
            val ssrUnit: Int,
            val ssrTex: Int,
        )

        var boundFbo = 0
        var activeTexture = GLES20.GL_TEXTURE0
        val boundTextures = IntArray(7)
        val uniformInts = HashMap<Int, Int>()
        val executedModes = mutableListOf<Int>()
        val pass3Snapshots = mutableListOf<Pass3BindingSnapshot>()

        val pass = GlesPostBloomPass(
            isEs3 = true,
            glBindFramebuffer = { target, framebuffer ->
                if (target == GLES20.GL_FRAMEBUFFER) {
                    boundFbo = framebuffer
                }
            },
            glViewport = { _, _, _, _ -> },
            glActiveTexture = { texture -> activeTexture = texture },
            glBindTexture = { target, texture ->
                if (target == GLES20.GL_TEXTURE_2D) {
                    val unit = activeTexture - GLES20.GL_TEXTURE0
                    if (unit in boundTextures.indices) {
                        boundTextures[unit] = texture
                    }
                }
            },
            glUniform1i = { location, value -> uniformInts[location] = value },
            glDrawArrays = { _, _, _ ->
                val mode = uniformInts[locMode] ?: -1
                executedModes += mode
                val attachedTex = fboColorAttachments[boundFbo]
                if (attachedTex != null) {
                    for ((samplerName, loc) in listOf(
                        "uSceneTex" to locScene,
                        "uBloomTex" to locBloom,
                        "uDepthTex" to locDepth,
                        "uDofTex" to locDof,
                        "uSsaoTex" to locSsao,
                        "uSsrTex" to locSsr,
                        "uMaterialMaskTex" to locMaterialMask,
                    )) {
                        val unit = uniformInts[loc] ?: 0
                        val sampledTex = boundTextures.getOrElse(unit) { 0 }
                        assertFalse(
                            "Feedback loop on FBO $boundFbo (attachment $attachedTex): " +
                                "$samplerName points to GL_TEXTURE$unit which binds $sampledTex",
                            sampledTex == attachedTex,
                        )
                    }
                }
                if (mode == 3) {
                    val sceneUnit = uniformInts[locScene] ?: -1
                    val ssaoUnit = uniformInts[locSsao] ?: -1
                    val ssrUnit = uniformInts[locSsr] ?: -1
                    pass3Snapshots += Pass3BindingSnapshot(
                        fbo = boundFbo,
                        sceneTex = boundTextures.getOrElse(sceneUnit) { 0 },
                        ssaoUnit = ssaoUnit,
                        ssaoTex = boundTextures.getOrElse(ssaoUnit) { 0 },
                        ssrUnit = ssrUnit,
                        ssrTex = boundTextures.getOrElse(ssrUnit) { 0 },
                    )
                }
            },
        )

        fun setField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }

        setField("quadVbo", 7)
        setField("fboWidth", 640)
        setField("fboHeight", 360)
        setField("sceneFbo", 100)
        setField("sceneColorTex", sceneColorTexId)
        setField("sceneMaterialTex", sceneMaterialTexId)
        setField("materialMaskAllocated", true)
        setField("sceneDepthTex", sceneDepthTexId)
        setField("depthTexAllocated", true)
        setField("dofFboA", dofFboAId)
        setField("dofTexA", dofTexAId)
        setField("dofFboB", dofFboBId)
        setField("dofTexB", dofTexBId)
        setField("ssaoFboA", ssaoFboAId)
        setField("ssaoTexA", ssaoTexAId)
        setField("ssaoFboB", ssaoFboBId)
        setField("ssaoTexB", ssaoTexBId)
        setField("ssrFbo", ssrFboId)
        setField("ssrTex", ssrTexId)
        setField("activeColorTarget", GlesOffscreenFormatPolicy.SPEC_RGBA16F)

        val dofGrade = CinematicLook.resolve(
            CinematicLookSettings.DEFAULT.copy(
                dofEnabled = true,
                dofApertureFStop = 2.8f,
            ),
        )
        val noDofGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT.copy(dofEnabled = false))

        // Frame 1: SSAO + SSR + DoF all active; Pass 3 must bind ssaoTexA on unit 5 and ssrTex on unit 6.
        setField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = sampleAuroraFrame(bloomEnabled = false),
            grade = dofGrade,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
        )

        assertEquals(listOf(6, 7, 7, 8, 3, 4, 2), executedModes)
        assertEquals(
            listOf(
                Pass3BindingSnapshot(
                    fbo = dofFboAId,
                    sceneTex = sceneColorTexId,
                    ssaoUnit = 5,
                    ssaoTex = ssaoTexAId,
                    ssrUnit = 6,
                    ssrTex = ssrTexId,
                ),
            ),
            pass3Snapshots,
        )
        for (unit in 1..6) {
            assertEquals("GL_TEXTURE$unit must be unbound after composite", 0, boundTextures[unit])
        }

        // Frame 2: Split-wipe where only reference look enables DoF and SSAO/SSR are disabled;
        // Pass 3 must still bind sceneColorTex fallback on units 5 and 6 instead of stale FBO attachments.
        executedModes.clear()
        pass3Snapshots.clear()
        boundTextures[5] = ssaoTexAId
        boundTextures[6] = ssrTexId
        setField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = sampleAuroraFrame(bloomEnabled = false),
            grade = noDofGrade,
            ssaoQuality = SsaoQuality.OFF,
            ssrEnabled = false,
            referenceGrade = dofGrade,
            splitWipeEnabled = true,
            splitWipeRatio = 0.5f,
        )

        assertEquals(listOf(3, 4, 2), executedModes)
        assertEquals(
            listOf(
                Pass3BindingSnapshot(
                    fbo = dofFboAId,
                    sceneTex = sceneColorTexId,
                    ssaoUnit = 5,
                    ssaoTex = sceneColorTexId,
                    ssrUnit = 6,
                    ssrTex = sceneColorTexId,
                ),
            ),
            pass3Snapshots,
        )
        for (unit in 1..6) {
            assertEquals("GL_TEXTURE$unit must be unbound after split-wipe composite", 0, boundTextures[unit])
        }
    }

    @Test
    fun isGlesOptionalPostAllowedShedsOnThermalPreThrottling() {
        assertTrue(
            isGlesOptionalPostAllowed(
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        assertTrue(
            isGlesOptionalPostAllowed(
                batterySaverEnabled = false,
                deviceTier = DeviceTier.HIGH_END,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        for (tier in listOf(ThermalHeadroomTier.PRE_THROTTLE, ThermalHeadroomTier.THROTTLED)) {
            val thermalThrottling = tier != ThermalHeadroomTier.NORMAL
            assertFalse(
                "Optional post must be shed under thermal tier $tier",
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = false,
                    deviceTier = DeviceTier.HIGH_END,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = thermalThrottling,
                ),
            )
        }
    }

    @Test
    fun resolveGlesQualityPostOptionsShedsSsaoAndSsrUnderPolicyGuards() {
        // Unthrottled ES 3.0 with dynamicSkyIbl = true keeps requested SSAO quality and SSR enabled.
        for (quality in listOf(SsaoQuality.LOW, SsaoQuality.MEDIUM, SsaoQuality.HIGH)) {
            val unthrottled = resolveGlesQualityPostOptions(
                ssaoQuality = quality,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                batterySaverEnabled = false,
                thermalThrottling = false,
                allowOptionalPostFx = true,
                deviceTier = DeviceTier.STANDARD,
                gpuOverloaded = false,
                postProcessingSupported = true,
            )
            assertEquals(quality, unthrottled.ssaoQuality)
            assertTrue(unthrottled.ssrEnabled)
        }

        // Thermal pre-throttling sheds both SSAO and SSR even if governor allowOptionalPostFx stays true.
        val thermalPreThrottle = resolveGlesQualityPostOptions(
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            batterySaverEnabled = false,
            thermalThrottling = ThermalHeadroomTier.PRE_THROTTLE != ThermalHeadroomTier.NORMAL,
            allowOptionalPostFx = true,
            deviceTier = DeviceTier.HIGH_END,
            gpuOverloaded = false,
            postProcessingSupported = true,
        )
        assertEquals(SsaoQuality.OFF, thermalPreThrottle.ssaoQuality)
        assertFalse(thermalPreThrottle.ssrEnabled)

        // Battery saver sheds both SSAO and SSR.
        val batterySaver = resolveGlesQualityPostOptions(
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            batterySaverEnabled = true,
            thermalThrottling = false,
            allowOptionalPostFx = true,
            deviceTier = DeviceTier.HIGH_END,
            gpuOverloaded = false,
            postProcessingSupported = true,
        )
        assertEquals(SsaoQuality.OFF, batterySaver.ssaoQuality)
        assertFalse(batterySaver.ssrEnabled)

        // Constrained device tier sheds both SSAO and SSR.
        val constrained = resolveGlesQualityPostOptions(
            ssaoQuality = SsaoQuality.MEDIUM,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            batterySaverEnabled = false,
            thermalThrottling = false,
            allowOptionalPostFx = true,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloaded = false,
            postProcessingSupported = true,
        )
        assertEquals(SsaoQuality.OFF, constrained.ssaoQuality)
        assertFalse(constrained.ssrEnabled)

        // Governor pressure (allowOptionalPostFx = false) sheds both SSAO and SSR.
        val governorPressure = resolveGlesQualityPostOptions(
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            batterySaverEnabled = false,
            thermalThrottling = false,
            allowOptionalPostFx = false,
            deviceTier = DeviceTier.HIGH_END,
            gpuOverloaded = false,
            postProcessingSupported = true,
        )
        assertEquals(SsaoQuality.OFF, governorPressure.ssaoQuality)
        assertFalse(governorPressure.ssrEnabled)

        // GPU overload sheds both SSAO and SSR.
        val gpuOverloaded = resolveGlesQualityPostOptions(
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            batterySaverEnabled = false,
            thermalThrottling = false,
            allowOptionalPostFx = true,
            deviceTier = DeviceTier.HIGH_END,
            gpuOverloaded = true,
            postProcessingSupported = true,
        )
        assertEquals(SsaoQuality.OFF, gpuOverloaded.ssaoQuality)
        assertFalse(gpuOverloaded.ssrEnabled)

        // Unsupported post-processing (e.g. ES 2.0 / software rasterizer / broken FBO) sheds both.
        val unsupportedPost = resolveGlesQualityPostOptions(
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            batterySaverEnabled = false,
            thermalThrottling = false,
            allowOptionalPostFx = true,
            deviceTier = DeviceTier.HIGH_END,
            gpuOverloaded = false,
            postProcessingSupported = false,
        )
        assertEquals(SsaoQuality.OFF, unsupportedPost.ssaoQuality)
        assertFalse(unsupportedPost.ssrEnabled)

        // Disabled dynamicSkyIbl sheds SSR while keeping unthrottled SSAO active.
        val noIbl = resolveGlesQualityPostOptions(
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = false,
            batterySaverEnabled = false,
            thermalThrottling = false,
            allowOptionalPostFx = true,
            deviceTier = DeviceTier.HIGH_END,
            gpuOverloaded = false,
            postProcessingSupported = true,
        )
        assertEquals(SsaoQuality.HIGH, noIbl.ssaoQuality)
        assertFalse(noIbl.ssrEnabled)
    }

    @Test
    fun es3LitShadersWriteEffectiveClearcoatRoughnessAndDielectricMetallicToRg8MaterialMask() {
        val standardLitShaders = listOf(
            "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true),
            "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT)!!,
            "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true),
        )
        for ((label, pair) in standardLitShaders) {
            val fs = pair.fragmentSource
            assertTrue("$label must declare vec2 fragMaterial for GL_RG8 MRT", fs.contains("layout(location = 1) out vec2 fragMaterial;"))
            assertTrue(
                "$label must compute effective clearcoat outRoughness",
                fs.contains("outRoughness = mix(roughness, min(roughness, clearcoatRoughness), clearcoat);"),
            )
            assertTrue(
                "$label must attenuate outMetallic toward dielectric 0.0 when clearcoat is smoother than base",
                fs.contains("if (clearcoatRoughness < roughness)") &&
                    fs.contains("outMetallic *= (1.0 - clearcoat);"),
            )
            assertTrue("$label must write outRoughness and outMetallic to fragMaterial", fs.contains("fragMaterial = vec2(outRoughness, outMetallic);"))
        }

        // Verify the effective RG8 material mask math against SSR pass mode 8 threshold (0.65).
        fun effectiveMaterialMask(
            roughness: Float,
            metallic: Float,
            clearcoat: Float,
            clearcoatRoughness: Float,
        ): Pair<Float, Float> {
            var outRoughness = roughness
            var outMetallic = metallic
            if (clearcoat > 0.001f) {
                outRoughness = roughness + (minOf(roughness, clearcoatRoughness) - roughness) * clearcoat
                if (clearcoatRoughness < roughness) {
                    outMetallic *= (1f - clearcoat)
                }
            }
            return outRoughness to outMetallic
        }

        // Rough matte wood (0.85) with smooth clearcoat (0.08) passes SSR threshold (< 0.65).
        val (lacquerRoughness, lacquerMetallic) = effectiveMaterialMask(0.85f, 0.0f, 1.0f, 0.08f)
        assertEquals(0.08f, lacquerRoughness, 1e-6f)
        assertTrue("Smooth clearcoat over rough base must pass SSR max roughness 0.65", lacquerRoughness < 0.65f)
        assertEquals(0.0f, lacquerMetallic, 1e-6f)

        // Rough metal (0.80, metallic 1.0) with smooth clearcoat (0.10) becomes smooth dielectric for SSR Fresnel.
        val (coatedMetalRoughness, coatedMetalMetallic) = effectiveMaterialMask(0.80f, 1.0f, 1.0f, 0.10f)
        assertEquals(0.10f, coatedMetalRoughness, 1e-6f)
        assertEquals(0.0f, coatedMetalMetallic, 1e-6f)

        // Already-smooth chrome (0.10, metallic 1.0) with rougher clearcoat (0.40) preserves base roughness and metallic.
        val (smoothMetalRoughness, smoothMetalMetallic) = effectiveMaterialMask(0.10f, 1.0f, 1.0f, 0.40f)
        assertEquals(0.10f, smoothMetalRoughness, 1e-6f)
        assertEquals(1.0f, smoothMetalMetallic, 1e-6f)

        val constrainedFs = GlesShaderCatalog.shaderPair(
            GlesShaderProgramId.PRIM_LIT,
            useEs3 = true,
            profile = app.linkpoint.viewer.world.gles.GlesShaderProfile.CONSTRAINED,
        ).fragmentSource
        assertFalse("CONSTRAINED lit shader must omit outRoughness", constrainedFs.contains("outRoughness"))
        assertFalse("CONSTRAINED lit shader must omit fragMaterial", constrainedFs.contains("fragMaterial"))
    }
}
