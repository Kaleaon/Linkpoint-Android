package app.linkpoint.viewer.world

import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesPostBloomPlanner
import app.linkpoint.viewer.world.gles.buildGlesPostBloomShader
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

        // Active vision sphere on CONSTRAINED + Battery Saver + CONSERVE still activates SceneDepthPass.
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
}
