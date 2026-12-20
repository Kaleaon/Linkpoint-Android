package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesRenderScaleController
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/**
 * Pure-Kotlin JVM unit tests for OpenGL ES 3.0 offscreen scaled-scene FBO rendering,
 * governor-scaled draw distance, thermal/GPU governor forwarding, discrete render-scale
 * quantization with hysteresis cooldown, conditional bloom/DoF FBO allocation, and
 * renderer telemetry parity.
 */
class GlesScaledSceneFboTest {
    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file =
            candidates.firstOrNull { it.exists() }
                ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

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

        // Returning to FULL after cooldown restores 1.00f (100%).
        assertEquals(
            1.00f,
            controller.update(
                profile = fullProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = 14.0f,
                targetFrameTimeMs = 16.67f,
                nowNanos = t0 + cooldownNs * 2 + 16_000_000L,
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
    }

    @Test
    fun glesRendererAndPostPassWireScaledSceneBlitEffectiveDrawDistanceGovernorAndTelemetry() {
        val rendererSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")
        val postSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesPostBloomPass.kt")

        // Requirement 1: effectiveDrawDistanceMeters wired across all culling, label, light, particle, and preload paths.
        assertTrue(rendererSrc.contains("WorldRenderOptimization.resolveEffectiveDrawDistanceMeters("))
        assertTrue(rendererSrc.contains("far = effectiveDrawDistanceMeters()"))
        assertTrue(rendererSrc.contains("farPlane = effectiveDrawDistanceMeters()"))
        assertTrue(rendererSrc.contains("val drawDist = effectiveDrawDistanceMeters()"))
        assertTrue(rendererSrc.contains("maxRangeMeters = effectsBudget.maxLightRangeMeters"))
        assertTrue(rendererSrc.contains("drawDistanceMeters = effectiveDrawDistanceMeters()"))

        // Requirement 2: thermalPressure and gpuOverloaded forwarded via SharedFramePacingCoordinator.
        assertTrue(rendererSrc.contains("SharedFramePacingCoordinator(deviceTier = deviceTier)"))
        assertTrue(rendererSrc.contains("framePacing.recordRenderedFrame("))
        assertTrue(rendererSrc.contains("thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure"))
        assertTrue(rendererSrc.contains("gpuOverloaded = framePacing.isGpuOverloaded"))

        // Requirement 3 & 5: resolveRenderResolutionProfile, scaled scene FBO, linear blit, and composite.
        assertTrue(rendererSrc.contains("WorldRenderOptimization.resolveRenderResolutionProfile("))
        assertTrue(rendererSrc.contains("GlesRenderScaleController.scaledDimensions(viewportWidth, viewportHeight, targetScale)"))
        assertTrue(rendererSrc.contains("post.finishAndBlitToDefault("))
        assertTrue(rendererSrc.contains("directToneMap = !usePostComposite"))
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

        // 8-bit GL_RGBA8 fallback: disable post composite, route to direct tone mapping + sRGB,
        // and keep usingOffscreen = true so finishAndBlitToDefault preserves dynamic resolution scaling.
        val rgba8Composite =
            GlesPostBloomPass.resolvePostCompositeActive(
                usingOffscreen = true,
                wantOffscreenPost = true,
                isHdrColorTargetActive = false,
            )
        assertFalse(rgba8Composite)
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
    fun eightBitRgba8FallbackSkipsHdrBloomUniformsReallocationThrashAndCompositePass() {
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
                ),
            )

        // Float HDR active enables bloom and DoF uniforms as expected.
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
        assertTrue(hdrUniforms.dofActive)

        // 8-bit GL_RGBA8 fallback suppresses HDR bloom and DoF post-processing uniforms.
        val rgba8Uniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = frame,
                grade = grade,
                isEs3 = true,
                fboBroken = false,
                depthTexAvailable = true,
                isHdrColorTargetActive = false,
            )
        assertFalse(rgba8Uniforms.offscreenEnabled)
        assertFalse(rgba8Uniforms.bloomActive)
        assertEquals(0f, rgba8Uniforms.bloomStrength, 1e-6f)
        assertFalse(rgba8Uniforms.dofActive)

        // When DoF is requested on an 8-bit GL_RGBA8 fallback (depthTexAllocated = false),
        // needsSceneFboReallocation must not thrash reallocation on subsequent frames.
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
        assertFalse(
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
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 864,
                allocatedHeight = 1920,
                allocatedHdrRequested = true,
                depthTexAllocated = false,
                plan = dofPlan,
                isHdrColorTargetActive = true,
            ),
        )

        // Calling finishAndComposite on an 8-bit GL_RGBA8 target delegates to finishAndBlitToDefault
        // without running HDR bloom or cinematic tone mapping.
        val calls = mutableListOf<String>()
        val pass =
            GlesPostBloomPass(
                isEs3 = true,
                glBindFramebuffer = { target, framebuffer -> calls.add("bind:$target:$framebuffer") },
                glViewport = { x, y, width, height -> calls.add("viewport:$x:$y:$width:$height") },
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
        pass.finishAndComposite(
            program = null,
            viewportWidth = 1080,
            viewportHeight = 2400,
            frame = frame,
            grade = grade,
        )
        assertFalse(pass.isOffscreenActive)
        assertEquals(
            listOf(
                "bind:${GLES20.GL_FRAMEBUFFER}:0",
                "viewport:0:0:1080:2400",
            ),
            calls,
        )
    }
}
