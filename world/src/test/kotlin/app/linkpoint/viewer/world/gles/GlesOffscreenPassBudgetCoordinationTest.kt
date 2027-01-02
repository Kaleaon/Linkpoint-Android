package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.OffscreenPassKind
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM behavioral unit tests for [GlesOffscreenPassCoordinator], deferral-safe cached target
 * reuse across GLES offscreen passes, local probe starvation promotion without staging loss, and
 * 90-degree cubemap face [FrustumCuller] construction.
 */
class GlesOffscreenPassBudgetCoordinationTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allFiveGlesPassesDirtyUnderFullCapAtTwoUnitsAndDrainAcrossFrames() {
        val coordinator = GlesOffscreenPassCoordinator()
        val remaining = linkedSetOf(
            OffscreenPassKind.SUN_SHADOW,
            OffscreenPassKind.PROJECTOR_SHADOW,
            OffscreenPassKind.WATER_PLANAR_REFLECTION,
            OffscreenPassKind.LOCAL_PROBE,
            OffscreenPassKind.PLANAR_MIRROR,
        )

        var frames = 0
        while (remaining.isNotEmpty() && frames < 10) {
            val plan = coordinator.planFrame(
                GlesOffscreenFramePassCandidates(
                    deviceTier = DeviceTier.STANDARD,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                    powerPolicy = FilamentPowerLoadPolicy(),
                    moderateLoad = false,
                    gpuBackpressure = false,
                    sunShadowEligible = OffscreenPassKind.SUN_SHADOW in remaining,
                    sunShadowCascadeCount = 2,
                    projectorShadowEligible = OffscreenPassKind.PROJECTOR_SHADOW in remaining,
                    projectorShadowSlotCount = 2,
                    waterPlanarReflectionEligible = OffscreenPassKind.WATER_PLANAR_REFLECTION in remaining,
                    localProbeEligible = OffscreenPassKind.LOCAL_PROBE in remaining,
                    localProbePrefiltering = false,
                    planarMirrorEligible = OffscreenPassKind.PLANAR_MIRROR in remaining,
                ),
            )
            assertEquals(2, plan.budgetCapUnits)
            assertTrue("Frame $frames exceeded 2-unit cap: ${plan.usedCostUnits}", plan.usedCostUnits <= 2)
            assertTrue("Frame $frames must execute at least one pass", plan.executedPasses.isNotEmpty())
            remaining.removeAll(plan.executedPasses)
            frames++
        }

        assertTrue("All five GLES offscreen passes must drain across subsequent frames", remaining.isEmpty())
        assertTrue("Draining 5 passes with 2-unit cap should span multiple frames", frames >= 3)
    }

    @Test
    fun coordinatorBudgetsGodRaysWithAllOtherFiveGlesPassesAndSkipsDrawWhenDeferred() {
        val coordinator = GlesOffscreenPassCoordinator()

        // 1. Under gpuBackpressure (cap = 0), GOD_RAYS is deferred and GLES skips drawGodRays
        // completely instead of falling back to full-resolution raymarching.
        val backpressurePlan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = true,
                godRaysEligible = true,
            ),
        )
        assertEquals(0, backpressurePlan.budgetCapUnits)
        assertEquals(0, backpressurePlan.usedCostUnits)
        assertTrue(backpressurePlan.isDeferred(OffscreenPassKind.GOD_RAYS))
        assertEquals(
            GlesGodRaysFrameAction.DEFER_SKIP_DRAW,
            resolveGlesGodRaysFrameAction(godRaysEligible = true, offscreenPlan = backpressurePlan),
        )

        // 2. Under BALANCED contention (cap = 1) with SUN_SHADOW eligible, SUN_SHADOW runs and
        // GOD_RAYS defers, skipping drawGodRays (no full-resolution fallback).
        coordinator.reset()
        val balancedPlan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = true,
                gpuBackpressure = false,
                sunShadowEligible = true,
                sunShadowCascadeCount = 1,
                godRaysEligible = true,
            ),
        )
        assertEquals(1, balancedPlan.budgetCapUnits)
        assertEquals(1, balancedPlan.usedCostUnits)
        assertEquals(setOf(OffscreenPassKind.SUN_SHADOW), balancedPlan.executedPasses)
        assertTrue(balancedPlan.isDeferred(OffscreenPassKind.GOD_RAYS))
        assertEquals(
            GlesGodRaysFrameAction.DEFER_SKIP_DRAW,
            resolveGlesGodRaysFrameAction(godRaysEligible = true, offscreenPlan = balancedPlan),
        )

        // 3. Under FULL (cap = 2) with all 6 GLES passes eligible, total cost never exceeds cap
        // and all 6 passes (including GOD_RAYS) drain across frames.
        coordinator.reset()
        val remaining = linkedSetOf(
            OffscreenPassKind.SUN_SHADOW,
            OffscreenPassKind.PROJECTOR_SHADOW,
            OffscreenPassKind.WATER_PLANAR_REFLECTION,
            OffscreenPassKind.LOCAL_PROBE,
            OffscreenPassKind.PLANAR_MIRROR,
            OffscreenPassKind.GOD_RAYS,
        )
        var godRaysExecuted = false
        var frames = 0
        while (remaining.isNotEmpty() && frames < 12) {
            val plan = coordinator.planFrame(
                GlesOffscreenFramePassCandidates(
                    deviceTier = DeviceTier.HIGH_END,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                    powerPolicy = FilamentPowerLoadPolicy(),
                    moderateLoad = false,
                    gpuBackpressure = false,
                    sunShadowEligible = OffscreenPassKind.SUN_SHADOW in remaining,
                    sunShadowCascadeCount = 2,
                    projectorShadowEligible = OffscreenPassKind.PROJECTOR_SHADOW in remaining,
                    projectorShadowSlotCount = 2,
                    waterPlanarReflectionEligible = OffscreenPassKind.WATER_PLANAR_REFLECTION in remaining,
                    localProbeEligible = OffscreenPassKind.LOCAL_PROBE in remaining,
                    localProbePrefiltering = false,
                    planarMirrorEligible = OffscreenPassKind.PLANAR_MIRROR in remaining,
                    godRaysEligible = OffscreenPassKind.GOD_RAYS in remaining,
                ),
            )
            assertEquals(2, plan.budgetCapUnits)
            assertTrue("Frame $frames exceeded 2-unit cap: ${plan.usedCostUnits}", plan.usedCostUnits <= 2)
            if (OffscreenPassKind.GOD_RAYS in remaining &&
                resolveGlesGodRaysFrameAction(godRaysEligible = true, offscreenPlan = plan) == GlesGodRaysFrameAction.EXECUTE
            ) {
                godRaysExecuted = true
            }
            remaining.removeAll(plan.executedPasses)
            frames++
        }
        assertTrue("All 6 GLES offscreen passes must drain across frames", remaining.isEmpty())
        assertTrue("GOD_RAYS must execute under FULL budget when headroom permits", godRaysExecuted)

        // 4. Disabled god rays release target.
        assertEquals(
            GlesGodRaysFrameAction.DISABLE_AND_RELEASE_TARGET,
            resolveGlesGodRaysFrameAction(godRaysEligible = false, offscreenPlan = backpressurePlan),
        )
    }

    @Test
    fun coordinatorResolvesBudgetCapsForFullBalancedConstrainedConserveAndOverload() {
        val coordinator = GlesOffscreenPassCoordinator()

        val fullPlan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                sunShadowEligible = true,
                sunShadowCascadeCount = 1,
                waterPlanarReflectionEligible = true,
                planarMirrorEligible = true,
            ),
        )
        assertEquals(2, fullPlan.budgetCapUnits)
        assertEquals(2, fullPlan.usedCostUnits)

        coordinator.reset()
        val balancedPlan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = true,
                gpuBackpressure = false,
                sunShadowEligible = true,
                sunShadowCascadeCount = 1,
                waterPlanarReflectionEligible = true,
            ),
        )
        assertEquals(1, balancedPlan.budgetCapUnits)
        assertEquals(1, balancedPlan.usedCostUnits)

        coordinator.reset()
        val constrainedPlan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.CONSTRAINED,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                sunShadowEligible = true,
                sunShadowCascadeCount = 1,
                waterPlanarReflectionEligible = true,
            ),
        )
        assertEquals(1, constrainedPlan.budgetCapUnits)
        assertEquals(1, constrainedPlan.usedCostUnits)

        coordinator.reset()
        val conservePlan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = true,
                gpuBackpressure = false,
                sunShadowEligible = true,
                waterPlanarReflectionEligible = true,
                localProbeEligible = true,
            ),
        )
        assertEquals(0, conservePlan.budgetCapUnits)
        assertEquals(0, conservePlan.usedCostUnits)
        assertTrue(conservePlan.executedPasses.isEmpty())

        coordinator.reset()
        val overloadPlan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = true,
                sunShadowEligible = true,
                waterPlanarReflectionEligible = true,
            ),
        )
        assertEquals(0, overloadPlan.budgetCapUnits)
        assertTrue(overloadPlan.executedPasses.isEmpty())
    }

    @Test
    fun resetClearsConsecutiveDeferredCountersOnContextLossOrWorldReset() {
        val coordinator = GlesOffscreenPassCoordinator()
        val plan = coordinator.planFrame(
            GlesOffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                sunShadowEligible = true,
                sunShadowCascadeCount = 2,
                localProbeEligible = true,
            ),
        )
        assertTrue(plan.isDeferred(OffscreenPassKind.LOCAL_PROBE))
        assertEquals(1, coordinator.consecutiveDeferredFrames(OffscreenPassKind.LOCAL_PROBE))

        coordinator.reset()
        assertEquals(0, coordinator.consecutiveDeferredFrames(OffscreenPassKind.LOCAL_PROBE))
    }

    @Test
    fun deferredWaterReflectionPreservesCachedTextureAndIncrementsFramesSinceRedraw() {
        val gl = createFakeOffscreenGlHooks()
        val pass = GlesWaterPlanarReflectionPass(isEs3 = true, gpuMipmapsSupported = true, gl = gl.hooks)
        val initialPose = CameraPose(Vec3(128f, 120f, 25f), Vec3(128f, 128f, 22f))

        assertTrue(pass.beginPass(viewportWidth = 1080, viewportHeight = 2400, wantHdrColorTarget = true, restoreFbo = 0))
        pass.endPass(
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 2400,
            cameraPose = initialPose,
            waterHeight = 20f,
            structuralVersion = 1L,
        )
        val cachedTex = pass.reflectionTextureId
        assertTrue(cachedTex > 0)
        assertEquals(0, pass.framesSinceRedraw)
        val bindsBeforeDefer = gl.fboBindCount

        // Camera moves significantly -> shouldRedrawForFrame is true, but arbiter defers -> reuse cached target.
        val movedPose = CameraPose(Vec3(140f, 120f, 25f), Vec3(140f, 128f, 22f))
        assertTrue(
            pass.shouldRedrawForFrame(
                viewportWidth = 1080,
                viewportHeight = 2400,
                wantHdrColorTarget = true,
                currentWaterHeight = 20f,
                currentPose = movedPose,
                structuralVersion = 1L,
                moderateLoad = false,
            ),
        )
        assertTrue(pass.reuseCachedTarget())
        assertEquals(cachedTex, pass.reflectionTextureId)
        assertTrue(pass.wasReusedThisFrame)
        assertFalse(pass.wasRenderedThisFrame)
        assertEquals(1, pass.framesSinceRedraw)
        assertEquals("Deferred reuse must not bind FBOs", bindsBeforeDefer, gl.fboBindCount)
    }

    @Test
    fun deferredPlanarMirrorReusesOnlyMatchingMirrorIdAndNeverReleasesTargets() {
        val gl = createFakeOffscreenGlHooks()
        val pass = GlesPlanarMirrorPass(isEs3 = true, gpuMipmapsSupported = true, gl = gl.hooks)
        val pose = CameraPose(Vec3(128f, 120f, 25f), Vec3(128f, 128f, 25f))
        val mirrorA = ResolvedPlanarMirror(
            localId = 500L,
            planePoint = Vec3(128f, 130f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
            scale = Vec3(4f, 0.2f, 4f),
            clipDistance = 0.25f,
            ambiance = 1f,
            isDynamic = true,
            distSq = 100f,
        )
        val mirrorB = mirrorA.copy(localId = 501L)

        assertTrue(pass.beginPass(viewportWidth = 1080, viewportHeight = 2400, wantHdrColorTarget = true, restoreFbo = 0))
        pass.endPass(
            activeMirror = mirrorA,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 2400,
            cameraPose = pose,
            structuralVersion = 1L,
        )
        val cachedTex = pass.reflectionTextureId
        assertTrue(cachedTex > 0)
        assertEquals(500L, pass.lastRenderedMirrorLocalId)
        val bindsBeforeDefer = gl.fboBindCount

        // Same mirror ID deferred -> reuses cached texture and increments framesSinceRedraw.
        assertTrue(pass.reuseDeferredCachedTarget(mirrorA))
        assertEquals(cachedTex, pass.reflectionTextureId)
        assertEquals(500L, pass.bindingState.activeMirrorLocalId)
        assertEquals(1, pass.framesSinceRedraw)
        assertEquals(bindsBeforeDefer, gl.fboBindCount)

        // Different mirror ID deferred -> refuses stale mirrorA texture, unbinds, but preserves allocated FBO targets.
        assertFalse(pass.reuseDeferredCachedTarget(mirrorB))
        assertEquals(0, pass.reflectionTextureId)
        assertNull(pass.bindingState.activeMirrorLocalId)
        assertTrue("Deferral must never release allocated mirror FBO targets", pass.hasAllocatedTargets)
        assertEquals(bindsBeforeDefer, gl.fboBindCount)
    }

    @Test
    fun continuousCameraMotionPromotesLocalProbeAtSixFrameCeilingAndCompletesSixFaceCapture() {
        val coordinator = GlesOffscreenPassCoordinator()
        val gl = createFakeOffscreenGlHooks()
        val probePass = GlesLocalProbeCapturePass(
            isEs3 = true,
            enableGgxPrefilter = false,
            gl = gl.hooks,
        )
        val probe = ReflectionProbeParams(
            ambiance = 1f,
            clipDistance = 0.25f,
            isBox = true,
            isDynamic = false,
            isMirror = false,
        )
        val probeCenter = Vec3(128f, 128f, 25f)
        val observedCullers = ArrayList<FrustumCuller?>()
        var firstProbeExecutionFrame = -1
        var readyTex = 0

        // Simulate continuous camera motion keeping sun shadow (1u), water reflection (1u),
        // and planar mirror (1u) dirty every frame under FULL (cap = 2u).
        for (frame in 0 until 60) {
            val pending = probePass.peekPendingWork(
                probeLocalId = 77L,
                probeCenter = probeCenter,
                probe = probe,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
            )
            val probeEligible = pending != LocalProbeCaptureScheduler.PendingWork.NONE
            val plan = coordinator.planFrame(
                GlesOffscreenFramePassCandidates(
                    deviceTier = DeviceTier.STANDARD,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                    powerPolicy = FilamentPowerLoadPolicy(),
                    moderateLoad = false,
                    gpuBackpressure = false,
                    sunShadowEligible = true,
                    sunShadowCascadeCount = 1,
                    waterPlanarReflectionEligible = true,
                    planarMirrorEligible = true,
                    localProbeEligible = probeEligible,
                    localProbePrefiltering = pending == LocalProbeCaptureScheduler.PendingWork.PREFILTER_MIP,
                    // Pretend a prior cached target exists so LOCAL_PROBE competes purely via starvation ceiling.
                    localProbeMissingTarget = false,
                ),
            )
            assertTrue("Frame $frame exceeded 2-unit cap", plan.usedCostUnits <= 2)
            val allowCapture = plan.shouldExecute(OffscreenPassKind.LOCAL_PROBE)
            if (allowCapture && firstProbeExecutionFrame < 0) {
                firstProbeExecutionFrame = frame
                assertTrue(
                    "LOCAL_PROBE must promote via starvation ceiling",
                    OffscreenPassKind.LOCAL_PROBE in plan.starvedPromotedPasses,
                )
            }
            readyTex = probePass.stepAndRender(
                probeLocalId = 77L,
                probeCenter = probeCenter,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 256f,
                moderateLoad = false,
                allowCapture = allowCapture,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1080,
                restoreHeight = 2400,
            ) { _, _, _ ->
                observedCullers.add(probePass.activeFaceFrustumCuller)
            }
            assertNull("activeFaceFrustumCuller must reset after renderFaceScene", probePass.activeFaceFrustumCuller)
            if (readyTex > 0) break
        }

        assertEquals(
            "Deferred LOCAL_PROBE must promote at its 6-frame starvation ceiling",
            6,
            firstProbeExecutionFrame,
        )
        assertEquals("All 6 cubemap faces must complete without losing staging progress", 6, observedCullers.size)
        assertTrue("Every face capture must provide a non-null 90-degree FrustumCuller", observedCullers.all { it != null })
        assertTrue("Completed 6-face probe capture must promote a ready cubemap texture", readyTex > 0)
    }

    @Test
    fun buildFaceFrustumCullerMatchesAllSixCubemapFacesAndCullsOutOfFrustumTerrainChunks() {
        val center = Vec3(100f, 100f, 30f)
        val near = 0.5f
        val far = 128f
        val faceDirections = listOf(
            Vec3(1f, 0f, 0f),
            Vec3(-1f, 0f, 0f),
            Vec3(0f, 1f, 0f),
            Vec3(0f, -1f, 0f),
            Vec3(0f, 0f, 1f),
            Vec3(0f, 0f, -1f),
        )

        for (face in 0 until 6) {
            val culler = GlesLocalProbeCapturePass.buildFaceFrustumCuller(
                center = center,
                faceIndex = face,
                near = near,
                far = far,
            )
            assertNotNull(culler)
            val fwd = faceDirections[face]

            // Chunk directly in front of this face at 20m -> visible.
            val inFront = Vec3(center.x + fwd.x * 20f, center.y + fwd.y * 20f, center.z + fwd.z * 20f)
            assertTrue(
                "Face $face must include terrain chunk directly in front",
                culler.intersectsAabb(
                    inFront.x - 2f,
                    inFront.y - 2f,
                    inFront.z - 2f,
                    inFront.x + 2f,
                    inFront.y + 2f,
                    inFront.z + 2f,
                ),
            )

            // Chunk directly behind this face at 20m -> culled.
            val behind = Vec3(center.x - fwd.x * 20f, center.y - fwd.y * 20f, center.z - fwd.z * 20f)
            assertFalse(
                "Face $face must cull terrain chunk directly behind",
                culler.intersectsAabb(
                    behind.x - 2f,
                    behind.y - 2f,
                    behind.z - 2f,
                    behind.x + 2f,
                    behind.y + 2f,
                    behind.z + 2f,
                ),
            )

            // Chunk beyond far clip plane -> culled.
            val beyondFar = Vec3(center.x + fwd.x * (far + 20f), center.y + fwd.y * (far + 20f), center.z + fwd.z * (far + 20f))
            assertFalse(
                "Face $face must cull terrain chunk beyond far clip distance",
                culler.intersectsAabb(
                    beyondFar.x - 2f,
                    beyondFar.y - 2f,
                    beyondFar.z - 2f,
                    beyondFar.x + 2f,
                    beyondFar.y + 2f,
                    beyondFar.z + 2f,
                ),
            )
        }
    }

    private class FakeOffscreenGl(val hooks: GlesOffscreenGlHooks) {
        var fboBindCount = 0
    }

    private fun createFakeOffscreenGlHooks(): FakeOffscreenGl {
        var nextId = 1
        lateinit var wrapper: FakeOffscreenGl
        val hooks = GlesOffscreenGlHooks(
            glGetError = { GLES20.GL_NO_ERROR },
            glGenFramebuffers = { n, ids, offset ->
                for (i in 0 until n) ids[offset + i] = nextId++
            },
            glDeleteFramebuffers = { _, _, _ -> },
            glBindFramebuffer = { _, _ -> wrapper.fboBindCount++ },
            glFramebufferTexture2D = { _, _, _, _, _ -> },
            glFramebufferRenderbuffer = { _, _, _, _ -> },
            glCheckFramebufferStatus = { GLES20.GL_FRAMEBUFFER_COMPLETE },
            glGenTextures = { n, ids, offset ->
                for (i in 0 until n) ids[offset + i] = nextId++
            },
            glDeleteTextures = { _, _, _ -> },
            glBindTexture = { _, _ -> },
            glActiveTexture = { _ -> },
            glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
            glTexParameteri = { _, _, _ -> },
            glGenerateMipmap = { _ -> },
            glGenRenderbuffers = { n, ids, offset ->
                for (i in 0 until n) ids[offset + i] = nextId++
            },
            glDeleteRenderbuffers = { _, _, _ -> },
            glBindRenderbuffer = { _, _ -> },
            glRenderbufferStorage = { _, _, _, _ -> },
            glViewport = { _, _, _, _ -> },
            glInvalidateFramebuffer = { _, _ -> },
        )
        wrapper = FakeOffscreenGl(hooks)
        return wrapper
    }
}
