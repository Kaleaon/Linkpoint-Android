package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesParticleDepthSource
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.resolveGlesParticleDepthPlan
import app.linkpoint.viewer.world.gles.shouldUseGlesParticleSoftDepthFade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesParticleSoftFadeAndFogTest {
    @Test
    fun es3ParticleShaderDeclaresSoftDepthFadeAndLinearAwareFog() {
        val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PARTICLE, useEs3 = true)
        val vs = pair.vertexSource
        val fs = pair.fragmentSource

        assertTrue("ES3 VS must pass vWorldPos", "out vec3 vWorldPos;" in vs && "vWorldPos = aPosition;" in vs)
        assertTrue("ES3 FS must receive highp vWorldPos", "in highp vec3 vWorldPos;" in fs)
        assertTrue("ES3 FS must declare uSceneDepthMap", "uniform highp sampler2D uSceneDepthMap;" in fs)
        assertTrue("ES3 FS must declare uUseSceneDepth", "uniform float uUseSceneDepth;" in fs)
        assertTrue("ES3 FS must declare uViewportNearFar", "uniform highp vec4 uViewportNearFar;" in fs)
        assertTrue("ES3 FS must declare uSoftFadeDistance", "uniform float uSoftFadeDistance;" in fs)
        assertTrue("ES3 FS must declare uParticleFogMode", "uniform float uParticleFogMode;" in fs)
        assertTrue(
            "ES3 FS must linearize depth with perspective formula",
            "highp float linearizeSceneDepth(highp float depthSample)" in fs &&
                "(2.0 * nearP * farP) / max(farP + nearP - zNdc * (farP - nearP), 1e-4)" in fs,
        )
        assertTrue(
            "ES3 FS must compute smoothstep soft fade and scale alpha",
            "float softFade = smoothstep(0.0, fadeDist, max(sceneViewZ - fragViewZ, 0.0));" in fs &&
                "outCol.a *= softFade;" in fs,
        )
        assertTrue(
            "ES3 FS must also scale RGB by softFade when uUseSceneDepth > 1.5",
            "if (uUseSceneDepth > 1.5)" in fs && "outCol.rgb *= softFade;" in fs,
        )
        assertTrue("ES3 FS must include FrameUniforms block", "uniform FrameUniforms {" in fs)
        assertTrue("ES3 FS must call applyWaterFog", "applyWaterFog(" in fs)
        assertTrue(
            "ES3 FS must convert sRGB fog colors to linear when uLinearOutput > 0.5",
            "srgbToLinear(uFogColor)" in fs &&
                "srgbToLinear(uFogInscatterColor)" in fs &&
                "srgbToLinear(uWaterFogColor)" in fs,
        )
        assertTrue(
            "ES3 FS must gate fog color addition on uParticleFogMode for additive transmittance-only fog",
            "float addFogColor = (uParticleFogMode < 1.5) ? 1.0 : 0.0;" in fs,
        )
    }

    @Test
    fun es2ParticleShaderIncludesFogAndWorldPosWhileOmittingSceneDepth() {
        val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PARTICLE, useEs3 = false)
        val vs = pair.vertexSource
        val fs = pair.fragmentSource

        assertTrue("ES2 VS must pass vWorldPos", "varying vec3 vWorldPos;" in vs && "vWorldPos = aPosition;" in vs)
        assertTrue("ES2 FS must receive vWorldPos", "varying HIGHP vec3 vWorldPos;" in fs)
        assertTrue("ES2 FS must declare uParticleFogMode", "uniform float uParticleFogMode;" in fs)
        for (uniformName in listOf(
            "uFogColor",
            "uFogDensity",
            "uFogHeightFalloff",
            "uFogInscatterColor",
            "uWaterHeight",
            "uWaterFogColor",
            "uWaterFogDensity",
            "uWaterFogKS",
            "uCameraPos",
        )) {
            assertTrue("ES2 FS must declare $uniformName", uniformName in fs)
        }
        assertTrue("ES2 FS must call applyWaterFog", "applyWaterFog(" in fs)
        assertTrue("ES2 FS must support additive transmittance-only fog", "uParticleFogMode < 1.5" in fs)

        assertFalse("ES2 FS must omit uSceneDepthMap", "uSceneDepthMap" in fs)
        assertFalse("ES2 FS must omit uUseSceneDepth", "uUseSceneDepth" in fs)
        assertFalse("ES2 FS must omit uViewportNearFar", "uViewportNearFar" in fs)
        assertFalse("ES2 FS must omit uSoftFadeDistance", "uSoftFadeDistance" in fs)
        assertFalse("ES2 FS must omit linearizeSceneDepth", "linearizeSceneDepth" in fs)
        assertFalse("ES2 FS must omit uLinearOutput", "uLinearOutput" in fs)
    }

    @Test
    fun softDepthPolicyDisablesOnConstrainedBatterySaverGpuOverloadConserveAndEs2() {
        assertTrue(
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                conserveBudget = false,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        assertTrue(
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        assertFalse(
            "Must disable on ES 2.0",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = false,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "Must disable on constrained devices",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = false,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "Must disable in Battery Saver",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = true,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "Must disable under CONSERVE budget",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = true,
            ),
        )
        assertFalse(
            "Must disable when GPU is overloaded",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            "Must disable under thermal throttling",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                thermalThrottling = true,
            ),
        )
        assertFalse(
            "Must disable when depth textures are unsupported",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = true,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "Must disable when no particles are active",
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = false,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
            ),
        )
    }

    @Test
    fun particleDepthPlanReusesWaterSnapshotAndSkipsDuplicateBlit() {
        val reused = resolveGlesParticleDepthPlan(
            isEs3 = true,
            allowSoftDepthFade = true,
            hasActiveParticles = true,
            waterDepthCapturedThisFrame = true,
            refractDepthTexReady = true,
        )
        assertEquals(GlesParticleDepthSource.REUSE_WATER_REFRACTION, reused.source)
        assertTrue(reused.enabled)
        assertFalse("Must skip duplicate depth blit when water already captured depth", reused.shouldBlitDepthOnly)

        val depthOnly = resolveGlesParticleDepthPlan(
            isEs3 = true,
            allowSoftDepthFade = true,
            hasActiveParticles = true,
            waterDepthCapturedThisFrame = false,
            refractDepthTexReady = true,
        )
        assertEquals(GlesParticleDepthSource.CAPTURE_DEPTH_ONLY, depthOnly.source)
        assertTrue(depthOnly.enabled)
        assertTrue("Must blit depth-only when water did not capture depth", depthOnly.shouldBlitDepthOnly)

        val disabledNoTarget = resolveGlesParticleDepthPlan(
            isEs3 = true,
            allowSoftDepthFade = true,
            hasActiveParticles = true,
            waterDepthCapturedThisFrame = false,
            refractDepthTexReady = false,
        )
        assertEquals(GlesParticleDepthSource.NONE, disabledNoTarget.source)
        assertFalse(disabledNoTarget.enabled)
        assertFalse(disabledNoTarget.shouldBlitDepthOnly)

        val disabledEs2 = resolveGlesParticleDepthPlan(
            isEs3 = false,
            allowSoftDepthFade = true,
            hasActiveParticles = true,
            waterDepthCapturedThisFrame = true,
            refractDepthTexReady = true,
        )
        assertEquals(GlesParticleDepthSource.NONE, disabledEs2.source)
        assertFalse(disabledEs2.enabled)
    }

    @Test
    fun offscreenAllocationPlanAllocatesRefractDepthForParticlesWhenWaterIsHidden() {
        val plan = GlesPostBloomPass.resolveAllocationPlan(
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
            wantParticleDepthSnapshot = true,
        )
        assertTrue(plan.allocateSceneFbo)
        assertTrue(plan.allocateDepthTexture)
        assertTrue(plan.allocateWaterRefractionFbo)

        val unsupportedPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = true,
            preferHdrColorTarget = false,
            wantWaterRefraction = false,
            wantParticleDepthSnapshot = true,
        )
        assertFalse(unsupportedPlan.allocateDepthTexture)
        assertFalse(unsupportedPlan.allocateWaterRefractionFbo)
    }

    @Test
    fun blendModeClassificationSeparatesAdditiveDestinationFromAlphaMixing() {
        val standardAlpha = ParticleParams.packBlendMode(
            ParticleParams.BF_SOURCE_ALPHA,
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
        )
        val additiveAlphaSrc = ParticleParams.packBlendMode(
            ParticleParams.BF_SOURCE_ALPHA,
            ParticleParams.BF_ONE,
        )
        val additiveOneOne = ParticleParams.packBlendMode(
            ParticleParams.BF_ONE,
            ParticleParams.BF_ONE,
        )
        val multiplyBlend = ParticleParams.packBlendMode(
            ParticleParams.BF_DEST_COLOR,
            ParticleParams.BF_ZERO,
        )

        assertEquals(
            GlesEnvironmentPasses.PARTICLE_FOG_MODE_ALPHA,
            GlesEnvironmentPasses.resolveParticleFogMode(standardAlpha),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_FOG_MODE_ADDITIVE,
            GlesEnvironmentPasses.resolveParticleFogMode(additiveAlphaSrc),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_FOG_MODE_ADDITIVE,
            GlesEnvironmentPasses.resolveParticleFogMode(additiveOneOne),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_FOG_MODE_ALPHA,
            GlesEnvironmentPasses.resolveParticleFogMode(multiplyBlend),
            0f,
        )
        assertEquals(0f, GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED, 0f)
    }

    @Test
    fun softFadeModeScalesRgbForOneSourceBlendAndAlphaOnlyOtherwise() {
        val standardAlpha = ParticleParams.packBlendMode(
            ParticleParams.BF_SOURCE_ALPHA,
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
        )
        val additiveAlphaSrc = ParticleParams.packBlendMode(
            ParticleParams.BF_SOURCE_ALPHA,
            ParticleParams.BF_ONE,
        )
        val additiveOneOne = ParticleParams.packBlendMode(
            ParticleParams.BF_ONE,
            ParticleParams.BF_ONE,
        )
        val premultiplied = ParticleParams.packBlendMode(
            ParticleParams.BF_ONE,
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
        )
        val screen = ParticleParams.packBlendMode(
            ParticleParams.BF_ONE,
            ParticleParams.BF_ONE_MINUS_SOURCE_COLOR,
        )
        val multiplyBlend = ParticleParams.packBlendMode(
            ParticleParams.BF_DEST_COLOR,
            ParticleParams.BF_ZERO,
        )

        assertEquals(0f, GlesEnvironmentPasses.PARTICLE_SOFT_FADE_DISABLED, 0f)
        assertEquals(1f, GlesEnvironmentPasses.PARTICLE_SOFT_FADE_ALPHA, 0f)
        assertEquals(2f, GlesEnvironmentPasses.PARTICLE_SOFT_FADE_RGB_AND_ALPHA, 0f)

        for (blendMode in listOf(
            standardAlpha,
            additiveAlphaSrc,
            additiveOneOne,
            premultiplied,
            screen,
            multiplyBlend,
        )) {
            assertEquals(
                GlesEnvironmentPasses.PARTICLE_SOFT_FADE_DISABLED,
                GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = false, blendMode = blendMode),
                0f,
            )
        }

        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = standardAlpha),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = additiveAlphaSrc),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_RGB_AND_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = additiveOneOne),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_RGB_AND_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = premultiplied),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_RGB_AND_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = screen),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = multiplyBlend),
            0f,
        )
    }
}
