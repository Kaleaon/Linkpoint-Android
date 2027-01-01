package app.linkpoint.viewer.world

import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesOffscreenFormatPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesPostBloomPlanner
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.buildGlesPostBloomShader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VisionSphereDepthShaderContractTest {

    private fun resolveMaterialsDir(): File {
        val candidates = listOf(
            File("materials"),
            File("../materials"),
            File("../../materials"),
        )
        return candidates.first { it.isDirectory && File(it, "vision_sphere.mat").isFile }
    }

    @Test
    fun filamentVisionSphereMaterialContractContains3dDepthReconstructionAndModes() {
        val matSource = File(resolveMaterialsDir(), "vision_sphere.mat").readText()
        assertTrue(matSource.contains("name : vision_sphere"))
        assertTrue(matSource.contains("shadingModel : unlit"))
        assertTrue(matSource.contains("blending : transparent"))
        assertTrue(matSource.contains("depthWrite : false"))
        assertTrue(matSource.contains("depthCulling : false"))
        assertTrue(matSource.contains("uSceneDepthMap"))
        assertTrue(matSource.contains("uSphereParams"))
        assertTrue(matSource.contains("uSphereTintMode"))
        assertTrue(matSource.contains("uAvatarHeadWorld"))
        assertTrue(matSource.contains("uOriginMode"))
        assertTrue(matSource.contains("getViewFromClipMatrix()"))
        assertTrue(matSource.contains("getWorldFromViewMatrix()"))
        assertTrue(matSource.contains("getWorldCameraPosition()"))
        assertTrue(matSource.contains("linearizeSceneDepth"))
        // Must not cap opacity at 0.94.
        assertFalse(matSource.contains("0.94"))
    }

    @Test
    fun glesPostBloomShaderContractEvaluatesVisionSphereFromDepthTexture() {
        val frag = buildGlesPostBloomShader(isEs3 = true).fragmentSource
        assertTrue(frag.contains("uniform float uVisionSphereEnabled;"))
        assertTrue(frag.contains("uniform highp vec4 uVisionSphereParams;"))
        assertTrue(frag.contains("uniform vec4 uVisionSphereTintMode;"))
        assertTrue(frag.contains("uniform highp vec3 uVisionSphereOriginView;"))
        assertTrue(frag.contains("vec3 applyVisionSphere(vec3 col, vec2 uv)"))
        assertTrue(frag.contains("linearizeDepth"))
        assertTrue(frag.contains("reconstructViewPos"))
        assertTrue(frag.contains("uVisionSphereOriginView"))
        assertTrue(frag.contains("applyVisionSphere(outCol, vUv)"))
    }

    @Test
    fun glesPlannerAllocatesDepthForVisionSphereEvenInBatterySaverAndFallsBackWhenUnsupported() {
        val planEs3 = GlesPostBloomPlanner.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = false,
            wantVisionSphereDepth = true,
        )
        assertTrue(planEs3.allocateSceneFbo)
        assertTrue(planEs3.allocateDepthTexture)

        val grade = CinematicLook.resolve(CinematicLookSettings.DEFAULT)
        val neutralFrame = AuroraAtmosphereFrame(
            godRaysStrength = 0f,
            sunScreenU = 0.5f,
            sunScreenV = 0.5f,
            godRaysColor = floatArrayOf(1f, 1f, 1f),
            lightIsSun = true,
            sunAlignment = 0f,
            auroraStrength = 0f,
            auroraPhase = 0f,
            auroraPrimaryColor = floatArrayOf(0f, 1f, 0.5f),
            auroraSecondaryColor = floatArrayOf(0.5f, 0f, 1f),
            fogDensity = 0f,
            fogHeightFalloff = 0f,
            fogHorizonColor = floatArrayOf(0.5f, 0.6f, 0.8f),
            fogInscatterColor = floatArrayOf(1f, 0.9f, 0.7f),
            fogInscatterPower = 4f,
            underwater = false,
            bloomEnabled = false,
            bloomStrength = 0f,
            bloomThreshold = 1f,
            exposure = 1f,
        )
        val uniformsBatterySaver = GlesPostBloomPlanner.resolveUniforms(
            frame = neutralFrame,
            grade = grade,
            isEs3 = true,
            fboBroken = false,
            depthTexAvailable = false,
            batterySaverEnabled = true,
            visionSphereEnabled = true,
            visionSphereDepthAvailable = true,
        )
        assertTrue(uniformsBatterySaver.visionSphereActive)

        // ES 2.0, broken FBO, or unsupported depth texture disables 3D depth vision sphere so 2D fallback activates.
        val uniformsEs2 = GlesPostBloomPlanner.resolveUniforms(
            frame = neutralFrame,
            grade = grade,
            isEs3 = false,
            visionSphereEnabled = true,
            visionSphereDepthAvailable = true,
        )
        assertFalse(uniformsEs2.visionSphereActive)

        val uniformsBrokenFbo = GlesPostBloomPlanner.resolveUniforms(
            frame = neutralFrame,
            grade = grade,
            isEs3 = true,
            fboBroken = true,
            visionSphereEnabled = true,
            visionSphereDepthAvailable = true,
        )
        assertFalse(uniformsBrokenFbo.visionSphereActive)

        val uniformsNoDepth = GlesPostBloomPlanner.resolveUniforms(
            frame = neutralFrame,
            grade = grade,
            isEs3 = true,
            fboBroken = false,
            visionSphereEnabled = true,
            visionSphereDepthAvailable = false,
        )
        assertFalse(uniformsNoDepth.visionSphereActive)
    }

    @Test
    fun glesInvalidationPolicyPreservesDepthPreCompositeAndDiscardsPostCompositeWhenVisionSphereActive() {
        val pre = GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
            isEs3 = true,
            dofActive = false,
            ssaoActive = false,
            ssrActive = false,
            visionSphereActive = true,
        )
        assertFalse(pre.contains(GLES30.GL_DEPTH_ATTACHMENT))

        val post = GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
            isEs3 = true,
            dofActive = false,
            ssaoActive = false,
            ssrActive = false,
            visionSphereActive = true,
        )
        assertTrue(post.contains(GLES30.GL_DEPTH_ATTACHMENT))
        assertTrue(post.contains(GLES30.GL_COLOR_ATTACHMENT0))
    }

    @Test
    fun glesOriginViewTransformHandlesCameraAndAvatarOrigins() {
        // Translation-only column-major view matrix shifting world by (-10, -20, -5).
        val viewMatrix = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            -10f, -20f, -5f, 1f,
        )
        val avatarHead = Vec3(12f, 23f, 8f)

        val avatarSphere = RlvaVisionSphereState(active = true, origin = RlvaVisionSphereState.ORIGIN_AVATAR)
        val avatarOriginView = GlesPostBloomPass.resolveVisionSphereOriginView(avatarSphere, viewMatrix, avatarHead)
        assertEquals(2f, avatarOriginView[0], 1e-5f)
        assertEquals(3f, avatarOriginView[1], 1e-5f)
        assertEquals(3f, avatarOriginView[2], 1e-5f)

        val cameraSphere = RlvaVisionSphereState(active = true, origin = RlvaVisionSphereState.ORIGIN_CAMERA)
        val cameraOriginView = GlesPostBloomPass.resolveVisionSphereOriginView(cameraSphere, viewMatrix, avatarHead)
        assertEquals(0f, cameraOriginView[0], 1e-5f)
        assertEquals(0f, cameraOriginView[1], 1e-5f)
        assertEquals(0f, cameraOriginView[2], 1e-5f)
    }

    @Test
    fun filamentSceneDepthPlanActivatesOnlyWhenNeededAndIgnoresPowerCutoffsForActiveVisionSphere() {
        // Idle frame: no particles, no god rays, no vision sphere -> NONE and release target.
        val idle = resolveParticleSceneDepthPlan(
            hasActiveParticles = false,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            hasActiveGodRays = false,
            hasActiveVisionSphere = false,
        )
        assertEquals(ParticleSceneDepthSource.NONE, idle.source)
        assertFalse(idle.shouldRunSceneDepthPass)
        assertTrue(idle.shouldReleaseSceneDepthTarget)

        // Active vision sphere on CONSTRAINED + Battery Saver + CONSERVE + thermal + GPU overload +
        // BALANCED (allowDedicatedSceneDepthPass = false) still activates SceneDepthPass.
        val activeSphere = resolveParticleSceneDepthPlan(
            hasActiveParticles = false,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
            conserveBudget = true,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = false,
            hasActiveGodRays = false,
            hasActiveVisionSphere = true,
            gpuOverloaded = true,
            thermalThrottling = true,
            allowOptionalPostFx = false,
            allowDedicatedSceneDepthPass = false,
        )
        assertEquals(ParticleSceneDepthSource.SCENE_DEPTH_PASS, activeSphere.source)
        assertTrue(activeSphere.shouldRunSceneDepthPass)
        assertFalse(activeSphere.shouldReleaseSceneDepthTarget)

        // Unbinding policy isolates active vision sphere depth during secondary offscreen passes.
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = true,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
                hasBoundGodRaysSceneDepthTexture = false,
                hasActiveGodRays = false,
                hasBoundVisionSphereSceneDepthTexture = true,
                hasActiveVisionSphere = true,
            ),
        )
    }

    @Test
    fun glesVisionSphereWithOptionalPostDisallowedAllocatesSdrDepthOnlyAndNeutralizesOptionalUniforms() {
        // Vision-sphere-only frame with allowOptionalPost = false allocates SDR GL_RGBA8 + depth only.
        val sdrPlan = GlesPostBloomPlanner.resolveAllocationPlan(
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
            wantSsao = false,
            wantSsr = false,
            wantParticleDepthSnapshot = false,
            wantVisionSphereDepth = true,
        )
        assertTrue(sdrPlan.allocateSceneFbo)
        assertTrue(sdrPlan.allocateDepthTexture)
        assertFalse(sdrPlan.preferHdrColorTarget)
        assertFalse(sdrPlan.allocateBloomFbos)
        assertFalse(sdrPlan.allocateDofFbos)
        assertFalse(sdrPlan.allocateSsaoFbos)
        assertFalse(sdrPlan.allocateSsrFbo)
        assertFalse(sdrPlan.allocateMaterialMask)

        // Switching allowOptionalPost on/off triggers clean HDR <-> SDR FBO reallocation.
        val hdrPlan = GlesPostBloomPlanner.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = true,
            depthTexUnsupported = false,
            preferHdrColorTarget = true,
            wantVisionSphereDepth = true,
        )
        assertTrue(hdrPlan.preferHdrColorTarget)
        assertTrue(
            GlesPostBloomPlanner.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = true,
                plan = sdrPlan,
            ),
        )

        val activeFrame = AuroraAtmosphereFrame(
            godRaysStrength = 0.4f,
            sunScreenU = 0.5f,
            sunScreenV = 0.5f,
            godRaysColor = floatArrayOf(1f, 1f, 1f),
            lightIsSun = true,
            sunAlignment = 0.5f,
            auroraStrength = 0f,
            auroraPhase = 0f,
            auroraPrimaryColor = floatArrayOf(0f, 1f, 0.5f),
            auroraSecondaryColor = floatArrayOf(0.5f, 0f, 1f),
            fogDensity = 0f,
            fogHeightFalloff = 0f,
            fogHorizonColor = floatArrayOf(0.5f, 0.6f, 0.8f),
            fogInscatterColor = floatArrayOf(1f, 0.9f, 0.7f),
            fogInscatterPower = 4f,
            underwater = false,
            bloomEnabled = true,
            bloomStrength = 0.65f,
            bloomThreshold = 0.85f,
            exposure = 1.25f,
        )
        val stylizedGrade = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.ACES,
                exposureEv = 0.75f,
                contrast = 1.25f,
                saturation = 1.35f,
                temperature = 0.3f,
                tint = -0.2f,
                vignetteEnabled = true,
                dofEnabled = true,
                bloomLensFlare = true,
            ),
        )
        val referenceGrade = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.NOIR,
                toneMapper = ToneMapperCurve.AGX,
                exposureEv = -0.4f,
                contrast = 1.15f,
                saturation = 0.2f,
                vignetteEnabled = true,
                dofEnabled = true,
            ),
        )
        val defaultGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT)
        val defaultThreeWay = CinematicLook.threeWayWeights(defaultGrade)

        val uniforms = GlesPostBloomPlanner.resolveUniforms(
            frame = activeFrame,
            grade = stylizedGrade,
            isEs3 = true,
            fboBroken = false,
            depthTexAvailable = true,
            batterySaverEnabled = false,
            isHdrColorTargetActive = false,
            ssaoQuality = SsaoQuality.HIGH,
            ssaoTargetsAvailable = true,
            ssrEnabled = true,
            ssrTargetsAvailable = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = 0.8f,
            referenceGrade = referenceGrade,
            splitWipeEnabled = true,
            splitWipeRatio = 0.45f,
            visionSphereEnabled = true,
            visionSphereDepthAvailable = true,
            allowOptionalPost = false,
        )

        assertTrue(uniforms.offscreenEnabled)
        assertTrue(uniforms.visionSphereActive)
        assertFalse(uniforms.hdrInputActive)
        assertFalse(uniforms.bloomActive)
        assertEquals(0f, uniforms.bloomStrength, 1e-6f)
        assertFalse(uniforms.bloomLensFlare)
        assertFalse(uniforms.dofActive)
        assertFalse(uniforms.refDofActive)
        assertFalse(uniforms.vignetteEnabled)
        assertFalse(uniforms.refVignetteEnabled)
        assertFalse(uniforms.splitWipeEnabled)
        assertFalse(uniforms.ssaoActive)
        assertFalse(uniforms.ssrActive)
        assertEquals(0f, uniforms.adaptiveExposureEv, 1e-6f)
        assertEquals(GlesPostBloomPass.TONE_MAPPER_NEUTRAL, uniforms.toneMapperId)
        assertEquals(defaultGrade.exposureEv, uniforms.gradeExposureEv, 1e-6f)
        assertEquals(defaultGrade.contrast, uniforms.contrast, 1e-6f)
        assertEquals(defaultGrade.saturation, uniforms.saturation, 1e-6f)
        assertEquals(defaultGrade.temperature, uniforms.temperature, 1e-6f)
        assertEquals(defaultGrade.tint, uniforms.tint, 1e-6f)
        assertArrayEquals(defaultThreeWay.shadows, uniforms.shadowsBalance, 1e-6f)
        assertArrayEquals(defaultThreeWay.midtones, uniforms.midtonesBalance, 1e-6f)
        assertArrayEquals(defaultThreeWay.highlights, uniforms.highlightsBalance, 1e-6f)
        assertArrayEquals(defaultThreeWay.ranges, uniforms.threeWayRanges, 1e-6f)
    }

    @Test
    fun glesFinishAndCompositeDisablesOptionalPostAndGradingWhenAllowOptionalPostIsFalse() {
        val locMode = 10
        val locHdrInput = 11
        val locToneMapper = 12
        val locBloomStrength = 13
        val locGradeExposure = 14
        val locAdaptiveExposure = 15
        val locContrast = 16
        val locSaturation = 17
        val locWhiteBalance = 18
        val locVignette = 19
        val locDofEnabled = 20
        val locSplitParams = 21
        val locVisionSphereEnabled = 22

        val postProgram = GlesProgram(
            id = GlesShaderProgramId.POST_BLOOM,
            handle = 88,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(postProgram)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        for ((name, loc) in mapOf(
            "uPassMode" to locMode,
            "uHdrInput" to locHdrInput,
            "uToneMapper" to locToneMapper,
            "uBloomStrength" to locBloomStrength,
            "uGradeExposureEv" to locGradeExposure,
            "uAdaptiveExposureEv" to locAdaptiveExposure,
            "uContrast" to locContrast,
            "uSaturation" to locSaturation,
            "uWhiteBalance" to locWhiteBalance,
            "uVignetteParams" to locVignette,
            "uDofEnabled" to locDofEnabled,
            "uSplitWipeParams" to locSplitParams,
            "uVisionSphereEnabled" to locVisionSphereEnabled,
        )) {
            check(putMethod.invoke(uniformCache, name, loc) == null)
        }

        val uniformInts = HashMap<Int, Int>()
        val uniformFloats = HashMap<Int, Float>()
        val uniformVec2 = HashMap<Int, Pair<Float, Float>>()
        val uniformVec4 = HashMap<Int, FloatArray>()
        var compositeDraws = 0

        val pass = GlesPostBloomPass(
            isEs3 = true,
            glBindFramebuffer = { _, _ -> },
            glViewport = { _, _, _, _ -> },
            glActiveTexture = { _ -> },
            glBindTexture = { _, _ -> },
            glUniform1i = { loc, value -> uniformInts[loc] = value },
            glUniform1f = { loc, value -> uniformFloats[loc] = value },
            glDrawArrays = { _, _, _ ->
                if (uniformInts[locMode] == 2) compositeDraws++
            },
            glEnable = { _ -> },
            glDisable = { _ -> },
            glDepthMask = { _ -> },
            glUniform2f = { loc, x, y -> uniformVec2[loc] = x to y },
            glUniform3f = { _, _, _, _ -> },
            glUniform4f = { loc, x, y, z, w -> uniformVec4[loc] = floatArrayOf(x, y, z, w) },
            glUniform4fv = { loc, _, v, offset ->
                uniformVec4[loc] = floatArrayOf(v[offset], v[offset + 1], v[offset + 2], v[offset + 3])
            },
        )

        fun setPassField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }
        setPassField("quadVbo", 5)
        setPassField("sceneColorTex", 11)
        setPassField("sceneDepthTex", 12)
        setPassField("depthTexAllocated", true)
        setPassField("fboWidth", 1080)
        setPassField("fboHeight", 1920)
        setPassField("activeColorTarget", GlesOffscreenFormatPolicy.SPEC_RGBA8)
        setPassField("activeOffscreen", true)

        val activeFrame = AuroraAtmosphereFrame(
            godRaysStrength = 0f,
            sunScreenU = 0.5f,
            sunScreenV = 0.5f,
            godRaysColor = floatArrayOf(1f, 1f, 1f),
            lightIsSun = true,
            sunAlignment = 0f,
            auroraStrength = 0f,
            auroraPhase = 0f,
            auroraPrimaryColor = floatArrayOf(0f, 1f, 0.5f),
            auroraSecondaryColor = floatArrayOf(0.5f, 0f, 1f),
            fogDensity = 0f,
            fogHeightFalloff = 0f,
            fogHorizonColor = floatArrayOf(0.5f, 0.6f, 0.8f),
            fogInscatterColor = floatArrayOf(1f, 0.9f, 0.7f),
            fogInscatterPower = 4f,
            underwater = false,
            bloomEnabled = true,
            bloomStrength = 0.7f,
            bloomThreshold = 0.8f,
            exposure = 1.2f,
        )
        val stylizedGrade = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.ACES,
                exposureEv = 0.65f,
                contrast = 1.3f,
                saturation = 1.4f,
                temperature = 0.25f,
                tint = -0.15f,
                vignetteEnabled = true,
                dofEnabled = true,
            ),
        )
        val visionSphere = RlvaVisionSphereState(
            active = true,
            distMinMeters = 1f,
            distMaxMeters = 8f,
            valueMin = 0f,
            valueMax = 1f,
        )

        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = activeFrame,
            grade = stylizedGrade,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = 0.75f,
            referenceGrade = stylizedGrade,
            splitWipeEnabled = true,
            splitWipeRatio = 0.5f,
            visionSphere = visionSphere,
            visionSphereEnabled = true,
            allowOptionalPost = false,
        )

        assertEquals(1, compositeDraws)
        assertTrue(pass.lastCompositeExecuted)
        assertFalse(pass.lastBloomExecuted)
        assertEquals(0f, pass.lastAppliedBloomStrength, 1e-6f)
        assertEquals(0f, requireNotNull(uniformFloats[locHdrInput]), 1e-6f)
        assertEquals(GlesPostBloomPass.TONE_MAPPER_NEUTRAL, uniformInts[locToneMapper])
        assertEquals(0f, requireNotNull(uniformFloats[locBloomStrength]), 1e-6f)
        assertEquals(0f, requireNotNull(uniformFloats[locGradeExposure]), 1e-6f)
        assertEquals(0f, requireNotNull(uniformFloats[locAdaptiveExposure]), 1e-6f)
        assertEquals(1f, requireNotNull(uniformFloats[locContrast]), 1e-6f)
        assertEquals(1f, requireNotNull(uniformFloats[locSaturation]), 1e-6f)
        assertEquals(0f, requireNotNull(uniformVec2[locWhiteBalance]).first, 1e-6f)
        assertEquals(0f, requireNotNull(uniformVec2[locWhiteBalance]).second, 1e-6f)
        assertEquals(0f, requireNotNull(uniformVec4[locVignette])[3], 1e-6f)
        assertEquals(0f, requireNotNull(uniformFloats[locDofEnabled]), 1e-6f)
        assertEquals(0f, requireNotNull(uniformVec4[locSplitParams])[0], 1e-6f)
        assertEquals(1f, requireNotNull(uniformFloats[locVisionSphereEnabled]), 1e-6f)
    }
}
