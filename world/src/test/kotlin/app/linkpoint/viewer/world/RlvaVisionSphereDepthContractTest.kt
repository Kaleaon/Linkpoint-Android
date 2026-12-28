package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPlanner
import app.linkpoint.viewer.world.gles.buildGlesPostBloomShader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract and unit tests for the 3D depth-buffer RLVa `@setsphere` / `@camdraw*` vision sphere
 * across both Filament (`materials/rlva_vision_sphere.mat`, `SceneDepthPass`) and OpenGL ES 3.0
 * (`GlesPostBloomShaders`, `GlesPostBloomPlanner`, `GlesFramebufferInvalidationPolicy`).
 *
 * Inspecting `.mat` shader assets is exempt from Kotlin source-scraping rules.
 */
class RlvaVisionSphereDepthContractTest {

    private fun readVisionSphereMat(): String {
        val candidates = listOf(
            File("../materials/rlva_vision_sphere.mat"),
            File("materials/rlva_vision_sphere.mat"),
        )
        val matFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate materials/rlva_vision_sphere.mat from ${File(".").absolutePath}")
        return matFile.readText()
    }

    @Test
    fun filamentVisionSphereMaterialSamplesSceneDepthAndSupportsAllModes() {
        val src = readVisionSphereMat()
        assertTrue("rlva_vision_sphere.mat must disable hardware depthCulling", src.contains("depthCulling : false"))
        assertTrue("rlva_vision_sphere.mat must disable depthWrite", src.contains("depthWrite : false"))
        assertTrue("rlva_vision_sphere.mat must use transparent blending", src.contains("blending : transparent"))
        assertTrue("rlva_vision_sphere.mat must use unlit shadingModel", src.contains("shadingModel : unlit"))
        assertTrue("rlva_vision_sphere.mat must declare uSceneDepthMap sampler", src.contains("name : uSceneDepthMap"))
        assertTrue("rlva_vision_sphere.mat must declare uSphereParams uniform", src.contains("name : uSphereParams"))
        assertTrue("rlva_vision_sphere.mat must declare uSphereTint uniform", src.contains("name : uSphereTint"))
        assertTrue("rlva_vision_sphere.mat must declare uSphereOrigin uniform", src.contains("name : uSphereOrigin"))
        assertTrue("rlva_vision_sphere.mat must reconstruct view space via getViewFromClipMatrix()", src.contains("getViewFromClipMatrix()"))
        assertTrue("rlva_vision_sphere.mat must reconstruct world space via getWorldFromViewMatrix()", src.contains("getWorldFromViewMatrix()"))
        assertTrue("rlva_vision_sphere.mat must convert sRGB tint to linear", src.contains("srgbToLinear"))
        assertTrue("rlva_vision_sphere.mat must normalize pre-exposure via getExposure()", src.contains("getExposure()"))
        assertTrue("rlva_vision_sphere.mat must handle mode 1 (luma) and mode 2 (chromakey)", src.contains("mode == 2") && src.contains("mode == 1"))
    }

    @Test
    fun glesPostBloomEs3ShaderReconstructs3dDepthForVisionSphereAndEs2ExcludesDepth() {
        val es3 = buildGlesPostBloomShader(isEs3 = true).fragmentSource
        assertTrue("ES3 post shader must declare uVisionSphereParams", es3.contains("uniform vec4 uVisionSphereParams;"))
        assertTrue("ES3 post shader must declare uVisionSphereTint", es3.contains("uniform vec4 uVisionSphereTint;"))
        assertTrue("ES3 post shader must declare uVisionSphereOrigin", es3.contains("vec4 uVisionSphereOrigin;"))
        assertTrue("ES3 post shader must linearize scene depth via linearizeDepth", es3.contains("linearizeDepth("))
        assertTrue("ES3 post shader must reconstruct 3D view-space position", es3.contains("reconstructViewPos("))
        assertTrue("ES3 post shader must apply vision sphere in composite", es3.contains("applyVisionSphere("))
        assertTrue("ES3 post shader must guard against distMin == distMax division by zero", es3.contains("span <= 1e-4"))
    }

    @Test
    fun glesPlannerAndInvalidationPolicyActivateDepthOnlyOnEs3AndFallbackOnEs2OrBrokenFbo() {
        val activePlanEs3 = GlesPostBloomPlanner.resolveAllocationPlan(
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
        assertTrue("ES3 with active vision sphere must allocate depth texture", activePlanEs3.allocateDepthTexture)
        assertTrue("ES3 with active vision sphere must allocate scene FBO", activePlanEs3.allocateSceneFbo)

        val idlePlanEs3 = GlesPostBloomPlanner.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = false,
            wantVisionSphereDepth = false,
        )
        assertFalse("ES3 with idle vision sphere and no DoF/SSAO must not allocate depth texture", idlePlanEs3.allocateDepthTexture)

        val es2Plan = GlesPostBloomPlanner.resolveAllocationPlan(
            isEs3 = false,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = false,
            wantVisionSphereDepth = true,
        )
        assertFalse("ES2 must not allocate depth texture", es2Plan.allocateDepthTexture)
        assertFalse("ES2 must not allocate scene FBO", es2Plan.allocateSceneFbo)

        val brokenFboPlan = GlesPostBloomPlanner.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = true,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = false,
            wantVisionSphereDepth = true,
        )
        assertFalse("Broken FBO must not allocate depth texture", brokenFboPlan.allocateDepthTexture)

        val unsupportedDepthPlan = GlesPostBloomPlanner.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = true,
            wantVisionSphereDepth = true,
        )
        assertFalse("Unsupported depth texture must not allocate depth texture", unsupportedDepthPlan.allocateDepthTexture)

        val preKeepDepth = GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
            isEs3 = true,
            dofActive = false,
            visionSphereActive = true,
        )
        assertEquals(0, preKeepDepth.size)

        val postDiscardDepth = GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
            isEs3 = true,
            dofActive = false,
            visionSphereActive = true,
        )
        assertEquals(2, postDiscardDepth.size)
    }

    @Test
    fun filamentSceneDepthPlanActivatesForVisionSphereEvenUnderConstrainedPowerTiersAndReleasesWhenIdle() {
        val activeDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = false,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
            conserveBudget = true,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = false,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = false,
            hasActiveGodRays = false,
            hasActiveVisionSphere = true,
        )
        assertEquals(ParticleSceneDepthSource.SCENE_DEPTH_PASS, activeDecision.source)
        assertTrue("Active vision sphere must run SceneDepthPass when target is missing", activeDecision.shouldRunSceneDepthPass)
        assertFalse(activeDecision.shouldReleaseSceneDepthTarget)

        val reuseRefractionDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = false,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = true,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = true,
            hasValidSceneDepthTexture = true,
            hasActiveGodRays = false,
            hasActiveVisionSphere = true,
        )
        assertEquals(ParticleSceneDepthSource.REFRACTION_DEPTH, reuseRefractionDecision.source)
        assertFalse(reuseRefractionDecision.shouldRunSceneDepthPass)
        assertTrue(reuseRefractionDecision.shouldReleaseSceneDepthTarget)

        val idleDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = false,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = true,
            hasValidSceneDepthTexture = true,
            hasActiveGodRays = false,
            hasActiveVisionSphere = false,
        )
        assertEquals(ParticleSceneDepthSource.NONE, idleDecision.source)
        assertFalse(idleDecision.shouldRunSceneDepthPass)
        assertTrue("Idle scene must release SceneDepthPass target", idleDecision.shouldReleaseSceneDepthTarget)
    }

    @Test
    fun visionSphereMathResolvesOriginTransformsToViewSpaceAndHandlesEdgeCasesWithoutNaN() {
        val avatarHead = Vec3(10f, 20f, 30f)
        val pose = CameraPose(
            eye = Vec3(10f, 16f, 30f),
            center = Vec3(10f, 20f, 30f),
            up = Vec3(0f, 0f, 1f),
        )
        val avatarOriginState = RlvaVisionSphereState(active = true, origin = RlvaVisionSphereState.ORIGIN_AVATAR)
        val cameraOriginState = RlvaVisionSphereState(active = true, origin = RlvaVisionSphereState.ORIGIN_CAMERA)

        assertEquals(avatarHead, RlvaVisionSphereMath.resolveOriginWorldPos(avatarOriginState, avatarHead, pose))
        assertEquals(pose.eye, RlvaVisionSphereMath.resolveOriginWorldPos(cameraOriginState, avatarHead, pose))

        val outView = FloatArray(3)
        RlvaVisionSphereMath.worldToViewSpace(avatarHead, pose, outView)
        // Avatar head is 4m straight ahead of camera eye along forward -> view-space (0, 0, -4).
        assertEquals(0f, outView[0], 1e-4f)
        assertEquals(0f, outView[1], 1e-4f)
        assertEquals(-4f, outView[2], 1e-4f)

        // Camera eye itself maps to (0, 0, 0) in view space.
        RlvaVisionSphereMath.worldToViewSpace(pose.eye, pose, outView)
        assertEquals(0f, outView[0], 1e-4f)
        assertEquals(0f, outView[1], 1e-4f)
        assertEquals(0f, outView[2], 1e-4f)

        // Edge cases: distMin == distMax, distMin == 0, valueMax == 1.0f, non-finite inputs.
        val zeroStep = RlvaVisionSphereState(active = true, distMinMeters = 0f, distMaxMeters = 0f, valueMin = 0f, valueMax = 1.0f)
        val positiveStep = RlvaVisionSphereState(active = true, distMinMeters = 3f, distMaxMeters = 3f, valueMin = 0.25f, valueMax = 1.0f)
        assertEquals(1.0f, RlvaVisionSphereMath.evaluateDepthAlpha(zeroStep, 0f), 1e-4f)
        assertEquals(1.0f, RlvaVisionSphereMath.evaluateDepthAlpha(zeroStep, 5f), 1e-4f)
        assertEquals(0.25f, RlvaVisionSphereMath.evaluateDepthAlpha(positiveStep, 2f), 1e-4f)
        assertEquals(1.0f, RlvaVisionSphereMath.evaluateDepthAlpha(positiveStep, 3f), 1e-4f)
        assertFalse(RlvaVisionSphereMath.evaluateDepthAlpha(zeroStep, Float.NaN).isNaN())
    }
}
