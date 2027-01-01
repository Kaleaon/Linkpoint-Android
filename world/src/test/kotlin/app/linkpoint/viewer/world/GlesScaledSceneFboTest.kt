package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesContextManager
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesRenderScaleController
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSoftwareRendererCapabilities
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.MAX_GL_ERROR_DRAIN_ITERATIONS
import app.linkpoint.viewer.world.gles.resolveActiveRenderResolutionProfile
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import kotlin.math.roundToInt

/**
 * Pure-Kotlin JVM unit tests for OpenGL ES 3.0 offscreen scaled-scene FBO rendering,
 * governor-scaled draw distance, thermal/GPU governor forwarding, discrete render-scale
 * quantization with hysteresis cooldown, conditional bloom/DoF FBO allocation, and
 * renderer telemetry parity.
 */
class GlesScaledSceneFboTest {
    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun effectiveDrawDistanceAppliesGovernorScaleWith64mFloorWithoutMutatingUserPref() {
        val userPref = 160f
        assertEquals(
            160f,
            WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(userPref, 1.0f),
            1e-3f,
        )
        assertEquals(
            128f,
            WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(userPref, 0.80f),
            1e-3f,
        )
        assertEquals(
            96f,
            WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(userPref, 0.60f),
            1e-3f,
        )

        // 64 m minimum floor applies when user draw distance is >= 64 m and governor scales below 64 m.
        assertEquals(
            64f,
            WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(80f, 0.60f),
            1e-3f,
        )
        assertEquals(
            64f,
            WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(64f, 0.60f),
            1e-3f,
        )
        // If user explicitly configured < 64 m, keep the user's lower distance as the floor.
        assertEquals(
            48f,
            WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(48f, 0.60f),
            1e-3f,
        )
    }

    @Test
    fun frameGovernorReactsToThermalPressureAndGpuOverloadedSignals() {
        val governor = AdaptiveFrameGovernor(stepDownThresholdFrames = 3, stepUpThresholdFrames = 5)

        // Elevated thermal pressure immediately caps tier to BALANCED (0.80 draw distance, 0.90 res).
        val elevated =
            governor.recordFrameTimeNanos(
                frameDurationNanos = 12_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
                gpuOverloaded = false,
            )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, elevated.tier)
        assertEquals(0.80f, elevated.drawDistanceScale, 1e-4f)
        assertEquals(0.90f, elevated.dynamicResMaxScale, 1e-4f)

        // Throttling thermal pressure forces CONSERVE immediately (0.60 draw distance, 0.72 res).
        val throttling =
            governor.recordFrameTimeNanos(
                frameDurationNanos = 12_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.THROTTLING,
                gpuOverloaded = false,
            )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, throttling.tier)
        assertEquals(0.60f, throttling.drawDistanceScale, 1e-4f)
        assertEquals(0.72f, throttling.dynamicResMaxScale, 1e-4f)

        // GPU overload steps down from FULL -> BALANCED even when CPU frame duration looks healthy.
        governor.reset()
        var snap = governor.currentSnapshot
        repeat(3) {
            snap =
                governor.recordFrameTimeNanos(
                    frameDurationNanos = 10_000_000L,
                    targetFps = 60f,
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                    gpuOverloaded = true,
                )
        }
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, snap.tier)
        assertEquals(0.90f, snap.dynamicResMaxScale, 1e-4f)
    }

    @Test
    fun renderScaleControllerQuantizesToDiscreteStepsAndEnforcesHysteresisCooldown() {
        assertEquals(0.50f, GlesRenderScaleController.quantizeScale(0.42f), 1e-4f)
        assertEquals(0.65f, GlesRenderScaleController.quantizeScale(0.65f), 1e-4f)
        assertEquals(0.72f, GlesRenderScaleController.quantizeScale(0.72f), 1e-4f)
        assertEquals(0.80f, GlesRenderScaleController.quantizeScale(0.81f), 1e-4f)
        assertEquals(0.90f, GlesRenderScaleController.quantizeScale(0.90f), 1e-4f)
        assertEquals(1.00f, GlesRenderScaleController.quantizeScale(0.98f), 1e-4f)

        val cooldownNs = 500_000_000L
        val controller = GlesRenderScaleController(minTransitionCooldownNanos = cooldownNs)

        val balancedProfile =
            WorldRenderOptimization.resolveRenderResolutionProfile(
                dynamicResolutionEnabled = true,
                drawDistanceMeters = 128f,
                maxDrawnObjects = 1200,
                batterySaverEnabled = false,
                governorMaxScale = 0.90f,
                governorMinScale = 0.60f,
            )
        val conserveProfile =
            WorldRenderOptimization.resolveRenderResolutionProfile(
                dynamicResolutionEnabled = true,
                drawDistanceMeters = 128f,
                maxDrawnObjects = 1200,
                batterySaverEnabled = false,
                governorMaxScale = 0.72f,
                governorMinScale = 0.50f,
            )
        val fullProfile =
            WorldRenderOptimization.resolveRenderResolutionProfile(
                dynamicResolutionEnabled = true,
                drawDistanceMeters = 128f,
                maxDrawnObjects = 1200,
                batterySaverEnabled = false,
                governorMaxScale = 1.00f,
                governorMinScale = 0.70f,
            )

        // Initial step down to BALANCED (0.90) applies immediately on first transition.
        val t0 = 1_000_000_000L
        assertEquals(
            0.90f,
            controller.update(
                profile = balancedProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = 16.0f,
                targetFrameTimeMs = 16.67f,
                nowNanos = t0,
            ),
            1e-4f,
        )

        // Within the cooldown window, rapid load fluctuation does not reallocate the FBO.
        assertEquals(
            0.90f,
            controller.update(
                profile = conserveProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = 24.0f,
                targetFrameTimeMs = 16.67f,
                nowNanos = t0 + 100_000_000L,
            ),
            1e-4f,
        )

        // Once the cooldown expires, the transition to CONSERVE (0.72) takes effect.
        assertEquals(
            0.72f,
            controller.update(
                profile = conserveProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = 16.0f,
                targetFrameTimeMs = 16.67f,
                nowNanos = t0 + cooldownNs,
            ),
            1e-4f,
        )

        // Immediate mode switch (e.g. toggling dynamic resolution / Battery Saver / PiP) bypasses cooldown.
        val pipProfile =
            WorldRenderOptimization.resolveRenderResolutionProfile(
                dynamicResolutionEnabled = false,
                drawDistanceMeters = 128f,
                maxDrawnObjects = 1200,
                batterySaverEnabled = false,
                pictureInPictureMode = true,
            )
        assertEquals(
            0.65f,
            controller.update(
                profile = pipProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = 16.0f,
                targetFrameTimeMs = 16.67f,
                nowNanos = t0 + cooldownNs + 16_000_000L,
                forceImmediate = true,
            ),
            1e-4f,
        )

        // Returning to FULL holds during the shorter down-cooldown, then climbs one discrete step per scale-up cooldown.
        val scaleUpCooldownNs = GlesRenderScaleController.DEFAULT_SCALE_UP_COOLDOWN_NANOS
        val pipExitTime = t0 + cooldownNs + 16_000_000L
        assertEquals(
            0.65f,
            controller.update(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = 14.0f,
                targetFrameTimeMs = 16.67f,
                nowNanos = pipExitTime + cooldownNs,
            ),
            1e-4f,
        )
        var stepTime = pipExitTime
        for (expectedStep in floatArrayOf(0.72f, 0.80f, 0.90f, 1.00f)) {
            stepTime += scaleUpCooldownNs
            assertEquals(
                expectedStep,
                controller.update(
                    profile = fullProfile,
                    isEs3 = true,
                    fboBroken = false,
                    emaFrameTimeMs = 14.0f,
                    targetFrameTimeMs = 16.67f,
                    nowNanos = stepTime,
                ),
                1e-4f,
            )
        }
    }

    @Test
    fun renderScaleControllerHoldsReducedScaleIndefinitelyInModerateLoadDeadband() {
        val controller = GlesRenderScaleController()
        val fullProfile =
            WorldRenderOptimization.RenderResolutionProfile(
                enabled = true,
                maxScale = 1.00f,
                minScale = 0.50f,
                highQualityUpscaling = true,
            )
        val targetMs = 16.67f
        var nowNs = 1_000_000_000L

        // Initial overload steps down from 1.00f to 0.90f.
        val reducedScale =
            controller.update(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 1.20f,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs,
            )
        assertEquals(0.90f, reducedScale, 1e-4f)

        // Under sustained moderate load (0.95x target, inside [0.85x, 1.08x] deadband),
        // scale holds indefinitely for 60+ seconds with zero transitions.
        var transitions = 0
        var lastScale = reducedScale
        val frameStepNs = 16_666_667L
        repeat(3600) {
            nowNs += frameStepNs
            val scale =
                controller.update(
                    profile = fullProfile,
                    isEs3 = true,
                    fboBroken = false,
                    emaFrameTimeMs = targetMs * 0.95f,
                    targetFrameTimeMs = targetMs,
                    nowNanos = nowNs,
                )
            if (scale != lastScale) {
                transitions++
                lastScale = scale
            }
        }
        assertEquals(0, transitions)
        assertEquals(0.90f, controller.activeScale, 1e-4f)

        // Boundary ratios 0.85x and 1.08x also remain in the deadband without transitioning.
        nowNs += GlesRenderScaleController.DEFAULT_SCALE_UP_COOLDOWN_NANOS * 2
        assertEquals(
            0.90f,
            controller.update(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * GlesRenderScaleController.LOAD_RECOVERY_RATIO,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs,
            ),
            1e-4f,
        )
        nowNs += GlesRenderScaleController.DEFAULT_SCALE_UP_COOLDOWN_NANOS * 2
        assertEquals(
            0.90f,
            controller.update(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * GlesRenderScaleController.LOAD_PRESSURE_RATIO,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs,
            ),
            1e-4f,
        )
    }

    @Test
    fun renderScaleControllerScalesDownMonotonicallyRelativeToCurrentScaleUnderContinuedOverload() {
        val fullProfile =
            WorldRenderOptimization.RenderResolutionProfile(
                enabled = true,
                maxScale = 1.00f,
                minScale = 0.50f,
                highQualityUpscaling = true,
            )
        val targetMs = 16.67f

        // At currentScale = 0.72f with 1.20x target frame time, resolveTargetScale must compute
        // a lower scale (0.65f) instead of scaling upward to 0.90f.
        val resolvedFrom72 =
            GlesRenderScaleController.resolveTargetScale(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 1.20f,
                targetFrameTimeMs = targetMs,
                currentScale = 0.72f,
            )
        assertTrue(
            "Expected scale below 0.72f under continued overload, got $resolvedFrom72",
            resolvedFrom72 < 0.72f,
        )
        assertEquals(0.65f, GlesRenderScaleController.quantizeScale(resolvedFrom72), 1e-4f)

        // Repeated overload at each reduced rung steps monotonically downward every 500ms down to 0.50f.
        val controller = GlesRenderScaleController()
        var nowNs = 1_000_000_000L
        val expectedDownSteps = floatArrayOf(0.90f, 0.80f, 0.72f, 0.65f, 0.50f)
        for (expected in expectedDownSteps) {
            val actual =
                controller.update(
                    profile = fullProfile,
                    isEs3 = true,
                    fboBroken = false,
                    emaFrameTimeMs = targetMs * 1.15f,
                    targetFrameTimeMs = targetMs,
                    nowNanos = nowNs,
                )
            assertEquals(expected, actual, 1e-4f)
            nowNs += GlesRenderScaleController.DEFAULT_TRANSITION_COOLDOWN_NANOS
        }
        // Further overload at minScale holds at 0.50f.
        assertEquals(
            0.50f,
            controller.update(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 1.30f,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs,
            ),
            1e-4f,
        )
    }

    @Test
    fun renderScaleControllerClimbsSingleStepPerAsymmetricUpCooldownAndRespectsImmediateCeiling() {
        val downCooldownNs = 500_000_000L
        val upCooldownNs = 1_500_000_000L
        val controller =
            GlesRenderScaleController(
                minTransitionCooldownNanos = downCooldownNs,
                minScaleUpCooldownNanos = upCooldownNs,
            )
        val cappedProfile =
            WorldRenderOptimization.RenderResolutionProfile(
                enabled = true,
                maxScale = 0.90f,
                minScale = 0.50f,
                highQualityUpscaling = true,
            )
        val fullProfile =
            WorldRenderOptimization.RenderResolutionProfile(
                enabled = true,
                maxScale = 1.00f,
                minScale = 0.50f,
                highQualityUpscaling = true,
            )
        val targetMs = 16.67f
        var nowNs = 1_000_000_000L

        // Drop sharply under severe overload (4.0x target -> 0.50f).
        assertEquals(
            0.50f,
            controller.update(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 4.0f,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs,
            ),
            1e-4f,
        )

        // Under light load (< 0.85x target), 500ms down-cooldown is not enough to scale up.
        assertEquals(
            0.50f,
            controller.update(
                profile = cappedProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 0.70f,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs + downCooldownNs,
            ),
            1e-4f,
        )
        assertEquals(
            0.50f,
            controller.update(
                profile = cappedProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 0.70f,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs + upCooldownNs - 1L,
            ),
            1e-4f,
        )

        // Climbs one discrete rung per upCooldownNs until reaching cappedProfile.maxScale (0.90f).
        for (expected in floatArrayOf(0.65f, 0.72f, 0.80f, 0.90f, 0.90f)) {
            nowNs += upCooldownNs
            assertEquals(
                expected,
                controller.update(
                    profile = cappedProfile,
                    isEs3 = true,
                    fboBroken = false,
                    emaFrameTimeMs = targetMs * 0.70f,
                    targetFrameTimeMs = targetMs,
                    nowNanos = nowNs,
                ),
                1e-4f,
            )
        }

        // Immediate profile ceiling drop with forceImmediate applies even within cooldown.
        val conserveProfile =
            WorldRenderOptimization.RenderResolutionProfile(
                enabled = true,
                maxScale = 0.72f,
                minScale = 0.50f,
                highQualityUpscaling = false,
            )
        assertEquals(
            0.72f,
            controller.update(
                profile = conserveProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 0.70f,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs + 16_000_000L,
                forceImmediate = true,
            ),
            1e-4f,
        )

        // Disabling dynamic resolution with forceImmediate immediately restores 1.00f.
        val disabledProfile =
            WorldRenderOptimization.RenderResolutionProfile(
                enabled = false,
                maxScale = 1.00f,
                minScale = 1.00f,
                highQualityUpscaling = false,
            )
        assertEquals(
            1.00f,
            controller.update(
                profile = disabledProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = targetMs * 0.95f,
                targetFrameTimeMs = targetMs,
                nowNanos = nowNs + 32_000_000L,
                forceImmediate = true,
            ),
            1e-4f,
        )
    }

    @Test
    fun renderScaleControllerFallsBackToNative100OnEs2AndBrokenFboAndComputesEvenDimensions() {
        val batterySaverProfile =
            WorldRenderOptimization.resolveRenderResolutionProfile(
                dynamicResolutionEnabled = true,
                drawDistanceMeters = 128f,
                maxDrawnObjects = 1200,
                batterySaverEnabled = true,
            )
        val controller = GlesRenderScaleController()

        // ES 2.0 always reports 1.0f (100%).
        assertEquals(
            1.00f,
            controller.update(
                profile = batterySaverProfile,
                isEs3 = false,
                fboBroken = false,
                emaFrameTimeMs = 30.0f,
                targetFrameTimeMs = 33.33f,
                nowNanos = 1_000_000_000L,
            ),
            1e-4f,
        )

        // ES 3.0 scales to 0.72f in Battery Saver, then immediately reverts to 1.0f if fboBroken flips true.
        assertEquals(
            0.72f,
            controller.update(
                profile = batterySaverProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = 30.0f,
                targetFrameTimeMs = 33.33f,
                nowNanos = 2_000_000_000L,
            ),
            1e-4f,
        )
        assertEquals(
            1.00f,
            controller.update(
                profile = batterySaverProfile,
                isEs3 = true,
                fboBroken = true,
                emaFrameTimeMs = 30.0f,
                targetFrameTimeMs = 33.33f,
                nowNanos = 2_016_000_000L,
            ),
            1e-4f,
        )

        // Scaled viewport dimensions stay native at 1.0f and round to even integers when scaled.
        assertEquals(1080 to 2400, GlesRenderScaleController.scaledDimensions(1080, 2400, 1.0f))
        val (scaledW, scaledH) = GlesRenderScaleController.scaledDimensions(1080, 2400, 0.72f)
        assertEquals(0, scaledW % 2)
        assertEquals(0, scaledH % 2)
        assertTrue(scaledW in 770..780)
        assertTrue(scaledH in 1720..1732)
        assertEquals(72, (0.72f * 100f).roundToInt())
    }

    @Test
    fun postBloomAllocationPlanAllocatesOnlySceneFboWhenBloomAndDofAreOff() {
        // Battery Saver / PiP / scaled-scene-only: allocate ONLY sceneFbo (no bloom, no DoF, no depth tex).
        val scaledOnly =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 778,
                sceneHeight = 1728,
                wantOffscreenScene = true,
                wantBloom = false,
                wantDofDepth = false,
            )
        assertTrue(scaledOnly.allocateSceneFbo)
        assertFalse(scaledOnly.allocateBloomFbos)
        assertFalse(scaledOnly.allocateDofFbos)
        assertFalse(scaledOnly.allocateDepthTexture)
        assertEquals(778, scaledOnly.sceneWidth)
        assertEquals(1728, scaledOnly.sceneHeight)

        // Bloom active, DoF off: allocates sceneFbo + bloomFboA/B, skips DoF FBOs and depth texture.
        val bloomOnly =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 972,
                sceneHeight = 2160,
                wantOffscreenScene = true,
                wantBloom = true,
                wantDofDepth = false,
            )
        assertTrue(bloomOnly.allocateSceneFbo)
        assertTrue(bloomOnly.allocateBloomFbos)
        assertFalse(bloomOnly.allocateDofFbos)
        assertFalse(bloomOnly.allocateDepthTexture)

        // DoF active, bloom off: allocates sceneFbo + depth texture + DoF FBOs, skips bloom FBOs.
        val dofOnly =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 972,
                sceneHeight = 2160,
                wantOffscreenScene = true,
                wantBloom = false,
                wantDofDepth = true,
                depthTexUnsupported = false,
            )
        assertTrue(dofOnly.allocateSceneFbo)
        assertFalse(dofOnly.allocateBloomFbos)
        assertTrue(dofOnly.allocateDofFbos)
        assertTrue(dofOnly.allocateDepthTexture)

        // ES 2.0 and fboBroken allocate nothing.
        val es2Plan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = false,
                fboBroken = false,
                sceneWidth = 778,
                sceneHeight = 1728,
                wantOffscreenScene = true,
                wantBloom = true,
                wantDofDepth = true,
            )
        assertFalse(es2Plan.allocateSceneFbo)
        assertFalse(es2Plan.allocateBloomFbos)
        assertFalse(es2Plan.allocateDofFbos)

        val brokenPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = true,
                sceneWidth = 778,
                sceneHeight = 1728,
                wantOffscreenScene = true,
                wantBloom = true,
                wantDofDepth = true,
            )
        assertFalse(brokenPlan.allocateSceneFbo)
        assertFalse(brokenPlan.allocateBloomFbos)
        assertFalse(brokenPlan.allocateDofFbos)
        assertFalse(brokenPlan.preferHdrColorTarget)
    }

    @Test
    fun postBloomAllocationPlanUsesSdrTargetForScaledOnlyAndReallocatesOnlyOnHdrRequestChange() {
        val sdrScaledPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 864,
                sceneHeight = 1920,
                wantOffscreenScene = true,
                wantBloom = false,
                wantDofDepth = false,
                preferHdrColorTarget = false,
            )
        assertTrue(sdrScaledPlan.allocateSceneFbo)
        assertFalse(sdrScaledPlan.allocateBloomFbos)
        assertFalse(sdrScaledPlan.allocateDofFbos)
        assertFalse(sdrScaledPlan.preferHdrColorTarget)

        // Grading-only HDR post (no bloom, no DoF) keeps preferHdrColorTarget = true.
        val gradingHdrPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 864,
                sceneHeight = 1920,
                wantOffscreenScene = true,
                wantBloom = false,
                wantDofDepth = false,
                preferHdrColorTarget = true,
            )
        assertTrue(gradingHdrPlan.allocateSceneFbo)
        assertTrue(gradingHdrPlan.preferHdrColorTarget)

        // Bloom forces preferHdrColorTarget = true even if caller omits the flag.
        val bloomHdrPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 864,
                sceneHeight = 1920,
                wantOffscreenScene = true,
                wantBloom = true,
                wantDofDepth = false,
                preferHdrColorTarget = false,
            )
        assertTrue(bloomHdrPlan.preferHdrColorTarget)

        // Steady-state SDR does not reallocate.
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = sdrScaledPlan,
            ),
        )

        // Toggling HDR post-processing on during a scaled session triggers a single reallocation.
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = gradingHdrPlan,
            ),
        )

        // Once allocated with allocatedHdrRequested = true (even if the GPU fell back to RGBA8),
        // subsequent frames do not thrash reallocation.
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = gradingHdrPlan,
            ),
        )

        // Toggling HDR post-processing off triggers a single reallocation back to SDR RGBA8.
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = sdrScaledPlan,
            ),
        )

        // Disabling depth effects while offscreen HDR post-processing stays active triggers reallocation
        // to release sceneDepthTex and fall back to a non-sampleable depth renderbuffer.
        val dofDepthPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 864,
                sceneHeight = 1920,
                wantOffscreenScene = true,
                wantBloom = false,
                wantDofDepth = true,
                preferHdrColorTarget = true,
            )
        assertTrue(dofDepthPlan.allocateDepthTexture)
        assertFalse(gradingHdrPlan.allocateDepthTexture)
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = true,
                plan = gradingHdrPlan,
            ),
        )

        // Steady-state after depth downgrade (allocateDepthTexture == false, depthTexAllocated == false)
        // does not reallocate.
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = gradingHdrPlan,
            ),
        )

        // Fallback frames when depthTexUnsupported == true keep allocateDepthTexture == false
        // and do not thrash reallocation when depthTexAllocated == false.
        val depthUnsupportedPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 864,
                sceneHeight = 1920,
                wantOffscreenScene = true,
                wantBloom = false,
                wantDofDepth = true,
                depthTexUnsupported = true,
                preferHdrColorTarget = true,
            )
        assertFalse(depthUnsupportedPlan.allocateDepthTexture)
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = depthUnsupportedPlan,
            ),
        )
    }

    @Test
    fun glesRendererAndPostPassWireScaledSceneBlitEffectiveDrawDistanceGovernorAndTelemetry() {
        val rendererSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val postSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")

        // Requirement 1: effectiveDrawDistanceMeters wired across all culling, label, light, particle, and preload paths.
        assertTrue(rendererSrc.contains("WorldRenderOptimization.resolveEffectiveDrawDistanceMeters("))
        val expectedSnippets = listOf(
            "val drawDistForCull = effectiveDrawDistanceMeters()",
            "val frustumFarDist = WorldRenderOptimization.resolveFrustumFarDistanceMeters(",
            "far = frustumFarDist",
        )
        for (snippet in expectedSnippets) {
            assertTrue("Expected $snippet in GLES renderer scene sync", rendererSrc.contains(snippet))
        }
        assertTrue(rendererSrc.contains("farPlane = effectiveDrawDistanceMeters()"))
        assertTrue(rendererSrc.contains("val drawDist = effectiveDrawDistanceMeters()"))
        assertTrue(rendererSrc.contains("maxRangeMeters = effectsBudget.maxLightRangeMeters"))
        assertTrue(rendererSrc.contains("drawDistanceMeters = effectiveDrawDistanceMeters()"))

        // Requirement 2: thermalPressure and gpuOverloaded forwarded via SharedFramePacingCoordinator.
        val baseEngineSrc = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue((rendererSrc + "\n" + baseEngineSrc).contains("SharedFramePacingCoordinator(deviceTier = deviceTier)"))
        assertTrue(rendererSrc.contains("framePacing.recordRenderedFrame("))
        assertTrue(rendererSrc.contains("thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure"))
        assertTrue(rendererSrc.contains("gpuOverloaded = framePacing.isGpuOverloaded"))

        // Requirement 3 & 5: resolveRenderResolutionProfile, scaled scene FBO, linear blit, and composite.
        assertTrue(rendererSrc.contains("WorldRenderOptimization.resolveRenderResolutionProfile("))
        assertTrue(rendererSrc.contains("GlesRenderScaleController.scaledDimensions(viewportWidth, viewportHeight, targetScale)"))
        assertTrue(rendererSrc.contains("post.finishAndBlitToDefault("))
        assertTrue(rendererSrc.contains("directToneMap = sceneColorSpace.directToneMap"))
        assertTrue(postSrc.contains("GLES30.glBlitFramebuffer("))
        assertTrue(postSrc.contains("GLES20.GL_LINEAR"))
        assertTrue(postSrc.contains("GLES20.glViewport(0, 0, dstW, dstH)"))

        // Requirement 6: HUD pass executes after upscale/composite on framebuffer 0.
        val blitIdx = rendererSrc.indexOf("post.finishAndBlitToDefault(")
        val hudIdx = rendererSrc.indexOf("hudPass?.syncAndDraw(")
        assertTrue("HUD pass must execute after finishAndBlitToDefault", blitIdx in 0 until hudIdx)

        // Requirement 8: stats.maxRenderScalePercent and captureSceneDiagnostics use real applied scale.
        assertTrue(rendererSrc.contains("dynamicResolutionEnabled = appliedDynamicResolutionActive"))
        assertTrue(rendererSrc.contains("maxRenderScalePercent = appliedRenderScalePercent()"))
    }

    @Test
    fun finishAndCompositeEarlyReturnRestoresClampedNativeViewportAfterBindingDefaultFramebuffer() {
        val calls = mutableListOf<String>()
        val pass =
            GlesPostBloomPass(
                isEs3 = true,
                glBindFramebuffer = { target, framebuffer -> calls.add("bind:$target:$framebuffer") },
                glViewport = { x, y, width, height -> calls.add("viewport:$x:$y:$width:$height") },
            )
        val activeOffscreenField =
            GlesPostBloomPass::class.java.getDeclaredField("activeOffscreen").apply {
                isAccessible = true
            }
        val frame =
            AuroraAtmosphere.evaluate(
                sample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0),
                cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
                aspectRatio = 16f / 9f,
                waterHeight = 20f,
                timeSeconds = 1.0f,
                glowEnabled = true,
            )

        // Active offscreen pass hitting the early-return guard must bind framebuffer 0 and restore native viewport.
        activeOffscreenField.setBoolean(pass, true)
        pass.finishAndComposite(
            program = null,
            viewportWidth = 1080,
            viewportHeight = 2400,
            frame = frame,
        )
        assertFalse(pass.isOffscreenActive)
        assertEquals(
            listOf(
                "bind:${GLES20.GL_FRAMEBUFFER}:0",
                "viewport:0:0:1080:2400",
            ),
            calls,
        )

        // Zero or negative surface dimensions must be clamped to 1x1 before calling glViewport.
        calls.clear()
        activeOffscreenField.setBoolean(pass, true)
        pass.finishAndComposite(
            program = null,
            viewportWidth = 0,
            viewportHeight = -12,
            frame = frame,
        )
        assertFalse(pass.isOffscreenActive)
        assertEquals(
            listOf(
                "bind:${GLES20.GL_FRAMEBUFFER}:0",
                "viewport:0:0:1:1",
            ),
            calls,
        )

        // Inactive offscreen pass must return without mutating GL framebuffer or viewport state.
        calls.clear()
        pass.finishAndComposite(
            program = null,
            viewportWidth = 1080,
            viewportHeight = 2400,
            frame = frame,
        )
        assertTrue(calls.isEmpty())
    }

    @Test
    fun framebufferInvalidationPolicySelectsTransientAttachmentsOnEs3AndSkipsEs2WithoutAllocating() {
        val color0 = GlesFramebufferInvalidationPolicy.GL_COLOR_ATTACHMENT0
        val depth = GlesFramebufferInvalidationPolicy.GL_DEPTH_ATTACHMENT

        // Blit path: discard depth before glBlitFramebuffer and color0 on GL_READ_FRAMEBUFFER after blit.
        assertArrayEquals(intArrayOf(depth), GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true))
        assertArrayEquals(intArrayOf(color0), GlesFramebufferInvalidationPolicy.scenePostBlitAttachments(isEs3 = true))

        // Composite path with DoF inactive: discard depth before switching FBOs, discard color0 after composite.
        assertArrayEquals(
            intArrayOf(depth),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(isEs3 = true, dofActive = false),
        )
        assertArrayEquals(
            intArrayOf(color0),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(isEs3 = true, dofActive = false),
        )

        // Composite path with DoF active: preserve depth until composite finishes sampling sceneDepthTex.
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(isEs3 = true, dofActive = true),
        )
        assertArrayEquals(
            intArrayOf(color0, depth),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(isEs3 = true, dofActive = true),
        )

        // Transient bloom and DoF color-only FBOs discard COLOR_ATTACHMENT0 on ES 3.0.
        assertArrayEquals(
            intArrayOf(color0),
            GlesFramebufferInvalidationPolicy.transientColorAttachments(isEs3 = true),
        )

        // OpenGL ES 2.0 contexts never expose glInvalidateFramebuffer: every policy returns empty.
        assertArrayEquals(intArrayOf(), GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = false))
        assertArrayEquals(intArrayOf(), GlesFramebufferInvalidationPolicy.scenePostBlitAttachments(isEs3 = false))
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(isEs3 = false, dofActive = false),
        )
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(isEs3 = false, dofActive = true),
        )
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(isEs3 = false, dofActive = false),
        )
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(isEs3 = false, dofActive = true),
        )
        assertArrayEquals(intArrayOf(), GlesFramebufferInvalidationPolicy.transientColorAttachments(isEs3 = false))

        // Preallocated IntArray instances are reused across calls to avoid per-frame GL thread allocations.
        assertSame(
            GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true),
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(isEs3 = true, dofActive = false),
        )
        assertSame(
            GlesFramebufferInvalidationPolicy.scenePostBlitAttachments(isEs3 = true),
            GlesFramebufferInvalidationPolicy.transientColorAttachments(isEs3 = true),
        )
        assertSame(
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(isEs3 = true, dofActive = true),
            GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(isEs3 = true, dofActive = true),
        )
    }

    @Test
    fun sceneColorSpaceAndPostCompositeRoutingGateLinearHdrOnActiveFloatFbo() {
        // Float HDR target active (GL_RGBA16F / GL_R11F_G11F_B10F): linear HDR output + post composite.
        val hdrComposite =
            GlesPostBloomPass.resolvePostCompositeActive(
                usingOffscreen = true,
                wantOffscreenPost = true,
                isHdrColorTargetActive = true,
            )
        assertTrue(hdrComposite)
        val hdrColorSpace =
            GlesPostBloomPass.resolveSceneColorSpace(
                usePostComposite = hdrComposite,
                isHdrColorTargetActive = true,
            )
        assertTrue(hdrColorSpace.linearOutput)
        assertFalse(hdrColorSpace.directToneMap)
        assertEquals(1f, hdrColorSpace.linearOutputUniform, 1e-6f)
        assertEquals(0f, hdrColorSpace.toneMapEnabledUniform, 1e-6f)

        // 8-bit GL_RGBA8 fallback: keeps post composite active for SDR grading/vignette/DoF/bloom
        // while scene passes still output tone-mapped sRGB (linearOutput = false, directToneMap = true).
        val rgba8Composite =
            GlesPostBloomPass.resolvePostCompositeActive(
                usingOffscreen = true,
                wantOffscreenPost = true,
                isHdrColorTargetActive = false,
            )
        assertTrue(rgba8Composite)
        val rgba8ColorSpace =
            GlesPostBloomPass.resolveSceneColorSpace(
                usePostComposite = true,
                isHdrColorTargetActive = false,
            )
        assertFalse(rgba8ColorSpace.linearOutput)
        assertTrue(rgba8ColorSpace.directToneMap)
        assertEquals(0f, rgba8ColorSpace.linearOutputUniform, 1e-6f)
        assertEquals(1f, rgba8ColorSpace.toneMapEnabledUniform, 1e-6f)

        // Scaled-only offscreen (wantOffscreenPost = false) and direct-to-screen (usingOffscreen = false)
        // never enable post composite regardless of target format.
        assertFalse(
            GlesPostBloomPass.resolvePostCompositeActive(
                usingOffscreen = true,
                wantOffscreenPost = false,
                isHdrColorTargetActive = true,
            ),
        )
        assertFalse(
            GlesPostBloomPass.resolvePostCompositeActive(
                usingOffscreen = false,
                wantOffscreenPost = true,
                isHdrColorTargetActive = true,
            ),
        )
    }

    @Test
    fun eightBitRgba8FallbackRetainsPostProcessingUniformsAndRunsSdrCompositeWithHdrInputZero() {
        val frame =
            AuroraAtmosphere.evaluate(
                sample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0),
                cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
                aspectRatio = 16f / 9f,
                waterHeight = 20f,
                timeSeconds = 1.0f,
                glowEnabled = true,
            )
        val grade =
            CinematicLook.resolve(
                CinematicLookSettings.DEFAULT.copy(
                    dofEnabled = true,
                    dofApertureFStop = 2.8f,
                    vignetteEnabled = true,
                    bloomLensFlare = true,
                ),
            )

        // Float HDR active enables bloom, DoF, vignette, lens flare, and hdrInputActive = true.
        val hdrUniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = frame,
                grade = grade,
                isEs3 = true,
                fboBroken = false,
                depthTexAvailable = true,
                isHdrColorTargetActive = true,
            )
        assertTrue(hdrUniforms.offscreenEnabled)
        assertTrue(hdrUniforms.bloomActive)
        assertTrue(hdrUniforms.bloomStrength > 0f)
        assertTrue(hdrUniforms.bloomLensFlare)
        assertTrue(hdrUniforms.vignetteEnabled)
        assertTrue(hdrUniforms.dofActive)
        assertTrue(hdrUniforms.hdrInputActive)

        // 8-bit GL_RGBA8 fallback keeps post-processing active on ES 3.0 with hdrInputActive = false.
        val rgba8Uniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = frame,
                grade = grade,
                isEs3 = true,
                fboBroken = false,
                depthTexAvailable = true,
                isHdrColorTargetActive = false,
            )
        assertTrue(rgba8Uniforms.offscreenEnabled)
        assertTrue(rgba8Uniforms.bloomActive)
        assertEquals(frame.bloomStrength, rgba8Uniforms.bloomStrength, 1e-6f)
        assertTrue(rgba8Uniforms.bloomLensFlare)
        assertTrue(rgba8Uniforms.vignetteEnabled)
        assertTrue(rgba8Uniforms.dofActive)
        assertFalse(rgba8Uniforms.hdrInputActive)

        // When DoF is requested on GL_RGBA8 fallback and depthTexAllocated is false, reallocation triggers once;
        // if depth textures are unsupported, resolveAllocationPlan sets allocateDepthTexture = false so it never thrashes.
        val dofPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 864,
                sceneHeight = 1920,
                wantOffscreenScene = true,
                wantBloom = true,
                wantDofDepth = true,
                preferHdrColorTarget = true,
            )
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = dofPlan,
                isHdrColorTargetActive = false,
            ),
        )
        val unsupportedDepthPlan =
            GlesPostBloomPass.resolveAllocationPlan(
                isEs3 = true,
                fboBroken = false,
                sceneWidth = 864,
                sceneHeight = 1920,
                wantOffscreenScene = true,
                wantBloom = true,
                wantDofDepth = true,
                depthTexUnsupported = true,
                preferHdrColorTarget = true,
            )
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = unsupportedDepthPlan,
                isHdrColorTargetActive = false,
            ),
        )

        // Calling finishAndComposite on an 8-bit GL_RGBA8 target runs the composite shader with uHdrInput = 0f.
        val uniformFloats = HashMap<Int, Float>()
        var drawCalls = 0
        val locHdrInput = 91
        val postProgram =
            GlesProgram(
                id = GlesShaderProgramId.POST_BLOOM,
                handle = 42,
                glslVersionLabel = "300 es",
                maxBones = 0,
            )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(postProgram)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        check(putMethod.invoke(uniformCache, "uHdrInput", locHdrInput) == null)

        val pass =
            GlesPostBloomPass(
                isEs3 = true,
                glBindFramebuffer = { _, _ -> },
                glViewport = { _, _, _, _ -> },
                glActiveTexture = { _ -> },
                glBindTexture = { _, _ -> },
                glUniform1i = { _, _ -> },
                glUniform1f = { loc, value -> uniformFloats[loc] = value },
                glDrawArrays = { _, _, _ -> drawCalls++ },
            )
        assertFalse(pass.isHdrColorTargetActive)
        GlesPostBloomPass::class.java.getDeclaredField("activeOffscreen").apply {
            isAccessible = true
            setBoolean(pass, true)
        }
        GlesPostBloomPass::class.java.getDeclaredField("quadVbo").apply {
            isAccessible = true
            setInt(pass, 7)
        }
        GlesPostBloomPass::class.java.getDeclaredField("sceneColorTex").apply {
            isAccessible = true
            setInt(pass, 11)
        }
        GlesPostBloomPass::class.java.getDeclaredField("fboWidth").apply {
            isAccessible = true
            setInt(pass, 1080)
        }
        GlesPostBloomPass::class.java.getDeclaredField("fboHeight").apply {
            isAccessible = true
            setInt(pass, 2400)
        }
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 2400,
            frame = frame,
            grade = grade,
        )
        assertFalse(pass.isOffscreenActive)
        assertTrue("Expected finishAndComposite to draw composite quad in GL_RGBA8 SDR mode", drawCalls >= 1)
        assertEquals(0f, uniformFloats[locHdrInput] ?: -1f, 1e-6f)
    }

    @Test
    fun drainGlErrorsClearsTransientErrorsAndAbortsOnContextLostOrPersistentError() {
        // Healthy context with no prior error succeeds in a single poll.
        var healthyCalls = 0
        assertTrue(
            GlesPostBloomPass.drainGlErrors(
                getError = {
                    healthyCalls++
                    GLES20.GL_NO_ERROR
                },
            ),
        )
        assertEquals(1, healthyCalls)

        // Transient errors within the 8-iteration cap drain cleanly and return true.
        val transientQueue =
            ArrayDeque(
                listOf(
                    GLES20.GL_INVALID_ENUM,
                    GLES20.GL_INVALID_VALUE,
                    GLES20.GL_NO_ERROR,
                ),
            )
        var transientCalls = 0
        assertTrue(
            GlesPostBloomPass.drainGlErrors(
                getError = {
                    transientCalls++
                    transientQueue.removeFirst()
                },
            ),
        )
        assertEquals(3, transientCalls)
        assertTrue(transientQueue.isEmpty())

        // Exactly (MAX_GL_ERROR_DRAIN_ITERATIONS - 1) prior errors followed by GL_NO_ERROR succeeds.
        var boundaryCalls = 0
        assertTrue(
            GlesPostBloomPass.drainGlErrors(
                getError = {
                    boundaryCalls++
                    if (boundaryCalls < MAX_GL_ERROR_DRAIN_ITERATIONS) {
                        GLES20.GL_INVALID_OPERATION
                    } else {
                        GLES20.GL_NO_ERROR
                    }
                },
            ),
        )
        assertEquals(MAX_GL_ERROR_DRAIN_ITERATIONS, boundaryCalls)

        // Persistent GL_CONTEXT_LOST (0x0507) aborts immediately on the first poll.
        var contextLostCalls = 0
        assertFalse(
            GlesPostBloomPass.drainGlErrors(
                getError = {
                    contextLostCalls++
                    GlesPostBloomPass.GL_CONTEXT_LOST
                },
            ),
        )
        assertEquals(1, contextLostCalls)

        // Transient error followed by GL_CONTEXT_LOST stops immediately upon seeing GL_CONTEXT_LOST.
        val mixedQueue =
            ArrayDeque(
                listOf(
                    GLES20.GL_INVALID_VALUE,
                    GlesPostBloomPass.GL_CONTEXT_LOST,
                    GLES20.GL_NO_ERROR,
                ),
            )
        var mixedCalls = 0
        assertFalse(
            GlesPostBloomPass.drainGlErrors(
                getError = {
                    mixedCalls++
                    mixedQueue.removeFirst()
                },
            ),
        )
        assertEquals(2, mixedCalls)

        // Persistent GL_INVALID_OPERATION stops at MAX_GL_ERROR_DRAIN_ITERATIONS (8) and returns false.
        var persistentCalls = 0
        assertFalse(
            GlesPostBloomPass.drainGlErrors(
                getError = {
                    persistentCalls++
                    GLES20.GL_INVALID_OPERATION
                },
            ),
        )
        assertEquals(MAX_GL_ERROR_DRAIN_ITERATIONS, persistentCalls)

        // Non-positive maxIterations returns false without invoking getError.
        var zeroLimitCalls = 0
        assertFalse(
            GlesPostBloomPass.drainGlErrors(
                maxIterations = 0,
                getError = {
                    zeroLimitCalls++
                    GLES20.GL_NO_ERROR
                },
            ),
        )
        assertEquals(0, zeroLimitCalls)
    }

    private fun allocateGlesRendererForResolutionTest(
        glMajorVersion: Int = 3,
        softwareRendererCaps: GlesSoftwareRendererCapabilities = GlesSoftwareRendererCapabilities.HARDWARE_DEFAULT,
        postBloomPass: GlesPostBloomPass? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        dynamicResolutionEnabled: Boolean = true,
        pictureInPictureMode: Boolean = false,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        renderDebugFilter: RenderDebugFilter = RenderDebugFilter(),
    ): GlesWorldRenderer {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = unsafeField.get(null) as Unsafe
        val glContext = unsafe.allocateInstance(GlesContextManager::class.java) as GlesContextManager
        setDeclaredField(glContext, "glMajorVersion", glMajorVersion)

        val powerMonitor = unsafe.allocateInstance(DevicePowerDisplayMonitor::class.java) as DevicePowerDisplayMonitor
        val telemetryFlow = MutableStateFlow(
            DisplayPowerTelemetry(
                powerState = DevicePowerState(
                    appBatterySaver = batterySaverEnabled,
                    thermalThrottling = thermalThrottling,
                    inPictureInPicture = pictureInPictureMode,
                ),
            ),
        )
        setDeclaredField(powerMonitor, "_telemetry", telemetryFlow)
        setDeclaredField(powerMonitor, "telemetry", telemetryFlow.asStateFlow())

        val framePacing = SharedFramePacingCoordinator(deviceTier = deviceTier)
        val _ = framePacing.syncDisplayTelemetry(
            telemetry = telemetryFlow.value,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_60,
            batterySaverEnabled = batterySaverEnabled,
            forceSync = true,
        )

        val renderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
        setDeclaredField(renderer, "deviceTier", deviceTier)
        setDeclaredField(renderer, "glContext", glContext)
        setDeclaredField(renderer, "softwareRendererCaps", softwareRendererCaps)
        setDeclaredField(renderer, "postBloomPass", postBloomPass)
        setDeclaredField(renderer, "displayPowerMonitor", powerMonitor)
        setDeclaredField(renderer, "framePacing", framePacing)
        setDeclaredField(renderer, "drawDistanceMeters", 128f)
        setDeclaredField(renderer, "maxDrawnObjects", 1200)
        setDeclaredField(renderer, "dynamicResolutionEnabled", dynamicResolutionEnabled)
        setDeclaredField(renderer, "batterySaverEnabled", batterySaverEnabled)
        setDeclaredField(renderer, "pictureInPictureMode", pictureInPictureMode)
        setDeclaredField(renderer, "renderDebugFilter", renderDebugFilter)
        setDeclaredField(renderer, "projectedLabels", null)
        setDeclaredField(renderer, "renderScaleDirty", false)
        setDeclaredField(renderer, "renderScaleController", GlesRenderScaleController())
        return renderer
    }

    private fun setDeclaredField(target: Any, name: String, value: Any?) {
        var cls: Class<*>? = target.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField(name)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        error("Field '$name' not found on ${target.javaClass.name}")
    }

    @Test
    fun resolveActiveRenderResolutionProfileRespectsRenderDebugFilterDisable() {
        val renderer = allocateGlesRendererForResolutionTest(
            glMajorVersion = 3,
            postBloomPass = null,
            dynamicResolutionEnabled = true,
            renderDebugFilter = RenderDebugFilter(enableDynamicResolution = true),
        )

        val enabledProfile = renderer.resolveActiveRenderResolutionProfile()
        assertTrue(
            "Healthy ES 3.0 context with null startup postBloomPass should allow dynamic resolution",
            enabledProfile.enabled,
        )
        assertTrue(enabledProfile.minScale < 1.0f)

        renderer.renderDebugFilter = RenderDebugFilter(enableDynamicResolution = false)
        val disabledProfile = renderer.resolveActiveRenderResolutionProfile()
        assertFalse(
            "RenderDebugFilter(enableDynamicResolution = false) must disable GLES dynamic resolution",
            disabledProfile.enabled,
        )
        assertEquals(1.0f, disabledProfile.maxScale, 1e-4f)
    }

    @Test
    fun resolveActiveRenderResolutionProfileForcesNativeScaleOnUnsupportedOffscreenContexts() {
        // Software GL renderer (!allowOffscreenPostProcessing) forces native 1.0x even under PiP/battery/thermal/constrained tier.
        val softwareRenderer = allocateGlesRendererForResolutionTest(
            glMajorVersion = 3,
            softwareRendererCaps = GlesSoftwareRendererCapabilities.HARDWARE_DEFAULT.copy(
                allowOffscreenPostProcessing = false,
                isSoftwareRenderer = true,
            ),
            deviceTier = DeviceTier.CONSTRAINED,
            dynamicResolutionEnabled = true,
            pictureInPictureMode = true,
            batterySaverEnabled = true,
            thermalThrottling = true,
        )
        val softwareProfile = softwareRenderer.resolveActiveRenderResolutionProfile()
        assertFalse(softwareProfile.enabled)
        assertEquals(1.0f, softwareProfile.minScale, 1e-4f)
        assertEquals(1.0f, softwareProfile.maxScale, 1e-4f)
        assertFalse(softwareProfile.highQualityUpscaling)
        assertTrue(softwareProfile.capOptionalPostFx)

        // OpenGL ES 2.0 context (!useEs3Pipeline) forces native 1.0x even under PiP and battery saver.
        val es2Renderer = allocateGlesRendererForResolutionTest(
            glMajorVersion = 2,
            dynamicResolutionEnabled = true,
            pictureInPictureMode = true,
            batterySaverEnabled = true,
        )
        val es2Profile = es2Renderer.resolveActiveRenderResolutionProfile()
        assertFalse(es2Profile.enabled)
        assertEquals(1.0f, es2Profile.minScale, 1e-4f)
        assertEquals(1.0f, es2Profile.maxScale, 1e-4f)

        // Broken offscreen FBO (postBloomPass.isFboBroken == true) forces native 1.0x even under PiP and battery saver.
        val brokenPost = GlesPostBloomPass(isEs3 = true)
        setDeclaredField(brokenPost, "fboBroken", true)
        val brokenFboRenderer = allocateGlesRendererForResolutionTest(
            glMajorVersion = 3,
            postBloomPass = brokenPost,
            dynamicResolutionEnabled = true,
            pictureInPictureMode = true,
            batterySaverEnabled = true,
        )
        val brokenProfile = brokenFboRenderer.resolveActiveRenderResolutionProfile()
        assertFalse(brokenProfile.enabled)
        assertEquals(1.0f, brokenProfile.minScale, 1e-4f)
        assertEquals(1.0f, brokenProfile.maxScale, 1e-4f)

        // Healthy ES 3.0 hardware context with non-broken FBO still allows PiP/battery scaling.
        val healthyPost = GlesPostBloomPass(isEs3 = true)
        val healthyRenderer = allocateGlesRendererForResolutionTest(
            glMajorVersion = 3,
            postBloomPass = healthyPost,
            dynamicResolutionEnabled = true,
            pictureInPictureMode = true,
        )
        val healthyProfile = healthyRenderer.resolveActiveRenderResolutionProfile()
        assertTrue(healthyProfile.enabled)
        assertTrue(healthyProfile.maxScale < 1.0f)
    }

    @Test
    fun renderDebugFilterChangeMarksRenderScaleDirtyAndUpdatesScaleImmediately() {
        val renderer = allocateGlesRendererForResolutionTest(
            glMajorVersion = 3,
            dynamicResolutionEnabled = true,
            renderDebugFilter = RenderDebugFilter(enableDynamicResolution = true),
        )
        val controller = GlesRenderScaleController(
            minTransitionCooldownNanos = 500_000_000L,
            minScaleUpCooldownNanos = 1_500_000_000L,
        )
        val targetMs = 16.67f
        val t0 = 1_000_000_000L

        // Step down under overload while dynamic resolution is enabled.
        val scaledDown = controller.update(
            profile = renderer.resolveActiveRenderResolutionProfile(),
            isEs3 = renderer.useEs3Pipeline,
            fboBroken = renderer.postBloomPass?.isFboBroken == true,
            emaFrameTimeMs = targetMs * 1.40f,
            targetFrameTimeMs = targetMs,
            nowNanos = t0,
            forceImmediate = false,
        )
        assertTrue("Expected sub-native scale under overload, got $scaledDown", scaledDown < 1.0f)

        // Reassigning an equal filter does not mark renderScaleDirty.
        renderer.renderScaleDirty = false
        renderer.renderDebugFilter = RenderDebugFilter(enableDynamicResolution = true)
        assertFalse(renderer.renderScaleDirty)

        // Disabling dynamic resolution via RenderDebugFilter marks renderScaleDirty = true.
        renderer.renderDebugFilter = RenderDebugFilter(enableDynamicResolution = false)
        assertTrue(renderer.renderScaleDirty)

        // Consuming renderScaleDirty as forceImmediate restores 1.00f immediately inside the cooldown window.
        val forceImmediate = renderer.renderScaleDirty
        renderer.renderScaleDirty = false
        val restoredScale = controller.update(
            profile = renderer.resolveActiveRenderResolutionProfile(),
            isEs3 = renderer.useEs3Pipeline,
            fboBroken = renderer.postBloomPass?.isFboBroken == true,
            emaFrameTimeMs = targetMs * 1.40f,
            targetFrameTimeMs = targetMs,
            nowNanos = t0 + 16_000_000L,
            forceImmediate = forceImmediate,
        )
        assertEquals(1.00f, restoredScale, 1e-4f)
    }
}
