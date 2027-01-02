package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.viewer.world.gles.GlesAntiAliasingPolicy
import app.linkpoint.viewer.world.gles.GlesEffectiveAntiAliasing
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.resolveGlesAdaptiveExposureEnabled
import app.linkpoint.viewer.world.gles.resolveGlesOffscreenPostProgram
import app.linkpoint.viewer.world.gles.shouldDrawGlesGodRays
import app.linkpoint.viewer.world.gles.shouldUseGlesParticleSoftDepthFade
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class ThermalPreThrottleParityTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(10)

    private fun fakeGlesShaderLibrary(): GlesShaderLibrary = GlesShaderLibrary(
        preferEs3 = true,
        compilerDelegate = { id ->
            GlesProgram(
                id = id,
                handle = 42,
                glslVersionLabel = "gles30",
                maxBones = 0,
            ) to MaterialCompileRecord(
                name = id.programName,
                source = "gles30",
                sizeBytes = 128,
                compileMs = 0L,
                error = null,
            )
        },
    )

    @Test
    fun `DevicePowerState preserves thermal headroom boundaries and AdaptiveFrameGovernor clamping`() {
        val normal = DevicePowerState(thermalHeadroom = 0.74f)
        val preLow = DevicePowerState(thermalHeadroom = 0.75f)
        val preHigh = DevicePowerState(thermalHeadroom = 0.89f)
        val throttled = DevicePowerState(thermalHeadroom = 0.90f)
        val osThrottled = DevicePowerState(thermalThrottling = true, thermalHeadroom = 0.50f)

        assertEquals(ThermalHeadroomTier.NORMAL, normal.thermalTier)
        assertFalse(normal.isThermalPreThrottle)
        assertFalse(normal.isThermalProtectionActive)

        assertEquals(ThermalHeadroomTier.PRE_THROTTLE, preLow.thermalTier)
        assertTrue(preLow.isThermalPreThrottle)
        assertFalse(preLow.isThermalProtectionActive)

        assertEquals(ThermalHeadroomTier.PRE_THROTTLE, preHigh.thermalTier)
        assertTrue(preHigh.isThermalPreThrottle)
        assertFalse(preHigh.isThermalProtectionActive)

        assertEquals(ThermalHeadroomTier.THROTTLED, throttled.thermalTier)
        assertFalse(throttled.isThermalPreThrottle)
        assertTrue(throttled.isThermalProtectionActive)

        assertEquals(ThermalHeadroomTier.THROTTLED, osThrottled.thermalTier)
        assertFalse(osThrottled.isThermalPreThrottle)
        assertTrue(osThrottled.isThermalProtectionActive)

        val governor = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD)
        val balanced = governor.recordFrameTimeNanos(
            frameDurationNanos = 10_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(BudgetTier.BALANCED, balanced.tier)
        val prePolicy = balanced.toFilamentPowerLoadPolicy(
            thermalThrottling = false,
            thermalPreThrottle = true,
        )
        assertFalse(prePolicy.isConstrained)
        assertTrue(prePolicy.thermalPreThrottle)
        assertTrue(prePolicy.allowHighViewQuality)
        assertFalse(prePolicy.allowOptionalPostFx)

        val conserve = governor.recordFrameTimeNanos(
            frameDurationNanos = 10_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(BudgetTier.CONSERVE, conserve.tier)
        val throttledPolicy = conserve.toFilamentPowerLoadPolicy(
            thermalThrottling = true,
            thermalPreThrottle = false,
        )
        assertTrue(throttledPolicy.isConstrained)
        assertFalse(throttledPolicy.allowHighViewQuality)
        assertFalse(throttledPolicy.allowOptionalPostFx)
    }

    @Test
    fun `resolveAnisotropyLevel caps at 4x in PRE_THROTTLE and drops to 0x in THROTTLED or hard constraints`() {
        val normal = WorldRenderOptimization.resolveAnisotropyLevel(
            requestedAnisotropyLevel = 16f,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            thermalThrottling = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
            conserveMode = false,
        )
        assertEquals(8f, normal, 0.001f)

        val preThrottle = WorldRenderOptimization.resolveAnisotropyLevel(
            requestedAnisotropyLevel = 16f,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            thermalThrottling = false,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            conserveMode = false,
        )
        assertEquals(4f, preThrottle, 0.001f)

        val preThrottleLowRequest = WorldRenderOptimization.resolveAnisotropyLevel(
            requestedAnisotropyLevel = 2f,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalThrottling = false,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            conserveMode = false,
        )
        assertEquals(2f, preThrottleLowRequest, 0.001f)

        val throttled = WorldRenderOptimization.resolveAnisotropyLevel(
            requestedAnisotropyLevel = 16f,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            thermalThrottling = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
            conserveMode = true,
        )
        assertEquals(0f, throttled, 0.001f)

        val constrained = WorldRenderOptimization.resolveAnisotropyLevel(
            requestedAnisotropyLevel = 16f,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalThrottling = false,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            conserveMode = false,
        )
        assertEquals(0f, constrained, 0.001f)

        val batterySaver = WorldRenderOptimization.resolveAnisotropyLevel(
            requestedAnisotropyLevel = 16f,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
            thermalThrottling = false,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            conserveMode = false,
        )
        assertEquals(0f, batterySaver, 0.001f)
    }

    @Test
    fun `Filament and OpenGL ES stay in parity across NORMAL, PRE_THROTTLE, and THROTTLED`() {
        val deviceTier = DeviceTier.STANDARD
        val lib = fakeGlesShaderLibrary()

        // PRE_THROTTLE + BALANCED:
        // Dynamic res capped at 0.90, culling at 3.0 px, optional post-FX shed, core AA preserved.
        val preDynRes = WorldRenderOptimization.resolveRenderResolutionProfile(
            dynamicResolutionEnabled = false,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            maxDrawnObjects = GraphicsPreset.HIGH.maxDrawnObjects,
            batterySaverEnabled = false,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            deviceTier = deviceTier,
        )
        assertTrue(preDynRes.enabled)
        assertEquals(0.90f, preDynRes.maxScale, 0.001f)

        val preCullPx = WorldRenderOptimization.resolveScreenSizeCullMinPx(
            deviceTier = deviceTier,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            batterySaverEnabled = false,
        )
        assertEquals(3.0f, preCullPx, 0.001f)

        val filamentPre = FilamentRenderPolicy.resolvePowerLoadPolicy(
            thermalThrottling = false,
            thermalPreThrottle = true,
        )
        assertTrue(filamentPre.allowHighViewQuality)
        assertTrue(filamentPre.allowLitWaterShadows)
        assertFalse(filamentPre.allowOptionalPostFx)
        assertFalse(filamentPre.allowWaterRefraction)

        val glesPreOptionalPost = isGlesOptionalPostAllowed(
            batterySaverEnabled = false,
            deviceTier = deviceTier,
            allowOptionalPostFx = true,
            gpuOverloaded = false,
            thermalThrottling = false,
            thermalPreThrottle = true,
        )
        assertFalse(glesPreOptionalPost)

        val glesPreCoreAaAllowed = isGlesOptionalPostAllowed(
            batterySaverEnabled = false,
            deviceTier = deviceTier,
            allowOptionalPostFx = true,
            gpuOverloaded = false,
            thermalThrottling = false,
            thermalPreThrottle = false,
        )
        assertTrue(glesPreCoreAaAllowed)

        val glesPreAa = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.FXAA,
            isEs3 = true,
            maxSamples = 4,
            fboBroken = false,
            allowOptionalPost = glesPreCoreAaAllowed,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, glesPreAa.effectiveMode)

        val glesPrePostProgram = resolveGlesOffscreenPostProgram(
            lib = lib,
            isEs3 = true,
            bloomEnabled = false,
            gradeActive = false,
            allowOptionalPost = glesPreOptionalPost,
            allowCoreAntiAliasing = glesPreCoreAaAllowed,
            fxaaActive = true,
        )
        assertNotNull(glesPrePostProgram)

        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.5f,
                batterySaverEnabled = false,
                deviceTier = deviceTier,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
                thermalThrottling = false,
                thermalPreThrottle = true,
            ),
        )
        assertFalse(
            shouldUseGlesParticleSoftDepthFade(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                hasActiveParticles = true,
                deviceTier = deviceTier,
                batterySaverEnabled = false,
                conserveBudget = false,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
                thermalThrottling = false,
                thermalPreThrottle = true,
            ),
        )
        assertFalse(
            resolveGlesAdaptiveExposureEnabled(
                requestedEnabled = true,
                isEs3 = true,
                batterySaverEnabled = false,
                thermalThrottling = false,
                thermalPreThrottle = true,
                deviceTier = deviceTier,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
            ),
        )

        // THROTTLED + CONSERVE: both backends shed shadows, optional post-FX, and core AA.
        val filamentThrottled = FilamentRenderPolicy.resolvePowerLoadPolicy(
            thermalThrottling = true,
            conserveMode = true,
        )
        assertTrue(filamentThrottled.isConstrained)
        assertFalse(filamentThrottled.allowHighViewQuality)
        assertFalse(filamentThrottled.allowLitWaterShadows)
        assertFalse(filamentThrottled.allowOptionalPostFx)

        val glesThrottledCoreAa = isGlesOptionalPostAllowed(
            batterySaverEnabled = false,
            deviceTier = deviceTier,
            allowOptionalPostFx = false,
            gpuOverloaded = false,
            thermalThrottling = true,
            thermalPreThrottle = false,
        )
        assertFalse(glesThrottledCoreAa)
        val glesThrottledPostProgram = resolveGlesOffscreenPostProgram(
            lib = lib,
            isEs3 = true,
            bloomEnabled = false,
            gradeActive = false,
            allowOptionalPost = false,
            allowCoreAntiAliasing = glesThrottledCoreAa,
            fxaaActive = true,
        )
        assertNull(glesThrottledPostProgram)
    }
}
