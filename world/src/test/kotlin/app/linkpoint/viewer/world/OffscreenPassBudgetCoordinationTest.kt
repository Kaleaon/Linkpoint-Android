package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.OffscreenPassKind
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral unit tests for:
 * - [OffscreenPassFrameCoordinator] sharing one per-frame budget across `runPreViewFramePasses`
 *   and `renderMonoOffscreenPassesAndMainView` (including `renderExternalOnlyFrame`).
 * - Cached texture preservation and `framesSinceLastRedraw` increments when passes are deferred.
 * - [WaterRefractionPassScope.renderMonoPasses] and [resolveParticleSceneDepthPlan] staying aligned
 *   with arbitrated redraw flags.
 * - [shouldUnbindParticleSceneDepthBeforeOffscreenPasses] decoupling `bindParticleSceneDepthMap(null)`
 *   from `anyOffscreenSceneRedraw`.
 */
class OffscreenPassBudgetCoordinationTest {

    @Test
    fun coordinatorSharesSingleBudgetAcrossPreViewAndMonoPassesAndPreservesDeferredState() {
        val coordinator = OffscreenPassFrameCoordinator()

        // Track simulated cached textures and framesSinceLastRedraw counters mirroring
        // WorldRendererFrameLoopDelegate across pre-view + mono passes.
        val cachedShadowTex = "shadow_tex_v1"
        val cachedRefractionTex = "refraction_tex_v1"
        val cachedMirrorTex = "mirror_tex_v1"
        val cachedWaterReflTex = "water_refl_tex_v1"

        var boundShadowTex: String? = cachedShadowTex
        var boundRefractionTex: String? = cachedRefractionTex
        var boundMirrorTex: String? = cachedMirrorTex
        var boundWaterReflTex: String? = cachedWaterReflTex

        var shadowFramesSinceRedraw = 0
        var refractionFramesSinceRedraw = 0
        var mirrorFramesSinceRedraw = 0
        var waterReflFramesSinceRedraw = 0

        val remainingDirty = linkedSetOf(
            OffscreenPassKind.SKY_GGX_PREFILTER,
            OffscreenPassKind.PROJECTOR_SHADOW,
            OffscreenPassKind.WATER_REFRACTION,
            OffscreenPassKind.PLANAR_MIRROR,
            OffscreenPassKind.WATER_PLANAR_REFLECTION,
            OffscreenPassKind.LOCAL_PROBE,
        )

        // Frame 0: all 6 passes report eligible simultaneously on a camera snap + structural change
        // under FULL (cap = 2 units).
        val frame0Plan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                skyGgxPrefilterEligible = true,
                projectorShadowEligible = true,
                projectorShadowSlotCount = 2,
                waterRefractionEligible = true,
                planarMirrorEligible = true,
                waterPlanarReflectionEligible = true,
                localProbeEligible = true,
                localProbePrefiltering = false,
            ),
        )
        assertEquals(2, frame0Plan.budgetCapUnits)
        assertEquals(2, frame0Plan.usedCostUnits)
        assertEquals(
            setOf(OffscreenPassKind.WATER_REFRACTION, OffscreenPassKind.PLANAR_MIRROR),
            frame0Plan.executedPasses,
        )
        assertFalse("Pre-view ProjectorShadow must share frame 0 budget and defer", frame0Plan.shouldExecute(OffscreenPassKind.PROJECTOR_SHADOW))
        assertFalse("Pre-view SkyGGX must share frame 0 budget and defer", frame0Plan.shouldExecute(OffscreenPassKind.SKY_GGX_PREFILTER))

        // Simulate runPreViewFramePasses + renderMonoOffscreenPassesAndMainView for frame 0:
        if (frame0Plan.shouldExecute(OffscreenPassKind.PROJECTOR_SHADOW)) {
            boundShadowTex = "shadow_tex_v2"
            shadowFramesSinceRedraw = 0
        } else {
            shadowFramesSinceRedraw++
        }
        if (frame0Plan.shouldExecute(OffscreenPassKind.WATER_REFRACTION)) {
            boundRefractionTex = "refraction_tex_v2"
            refractionFramesSinceRedraw = 0
        } else {
            refractionFramesSinceRedraw++
        }
        if (frame0Plan.shouldExecute(OffscreenPassKind.PLANAR_MIRROR)) {
            boundMirrorTex = "mirror_tex_v2"
            mirrorFramesSinceRedraw = 0
        } else {
            mirrorFramesSinceRedraw++
        }
        if (frame0Plan.shouldExecute(OffscreenPassKind.WATER_PLANAR_REFLECTION)) {
            boundWaterReflTex = "water_refl_tex_v2"
            waterReflFramesSinceRedraw = 0
        } else {
            waterReflFramesSinceRedraw++
        }
        remainingDirty.removeAll(frame0Plan.executedPasses)

        // Deferred passes preserve cached textures and increment framesSinceLastRedraw.
        assertSame(cachedShadowTex, boundShadowTex)
        assertSame(cachedWaterReflTex, boundWaterReflTex)
        assertEquals(1, shadowFramesSinceRedraw)
        assertEquals(1, waterReflFramesSinceRedraw)
        assertEquals(0, refractionFramesSinceRedraw)
        assertEquals(0, mirrorFramesSinceRedraw)
        assertEquals("refraction_tex_v2", boundRefractionTex)
        assertEquals("mirror_tex_v2", boundMirrorTex)

        // Drain the remaining 4 passes across subsequent frames under the same coordinator.
        var frames = 1
        while (remainingDirty.isNotEmpty() && frames < 8) {
            val plan = coordinator.planFrame(
                OffscreenFramePassCandidates(
                    deviceTier = DeviceTier.HIGH_END,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                    powerPolicy = FilamentPowerLoadPolicy(),
                    moderateLoad = false,
                    gpuBackpressure = false,
                    skyGgxPrefilterEligible = OffscreenPassKind.SKY_GGX_PREFILTER in remainingDirty,
                    projectorShadowEligible = OffscreenPassKind.PROJECTOR_SHADOW in remainingDirty,
                    projectorShadowSlotCount = 2,
                    waterRefractionEligible = OffscreenPassKind.WATER_REFRACTION in remainingDirty,
                    planarMirrorEligible = OffscreenPassKind.PLANAR_MIRROR in remainingDirty,
                    waterPlanarReflectionEligible = OffscreenPassKind.WATER_PLANAR_REFLECTION in remainingDirty,
                    localProbeEligible = OffscreenPassKind.LOCAL_PROBE in remainingDirty,
                    localProbePrefiltering = false,
                ),
            )
            assertTrue("Frame $frames exceeded 2-unit cap", plan.usedCostUnits <= 2)
            remainingDirty.removeAll(plan.executedPasses)
            frames++
        }
        assertTrue("All 6 passes must drain across subsequent frames", remainingDirty.isEmpty())
    }

    @Test
    fun deferredMonoPassesSkipRefractionUnbindAndRunSceneDepthPassForActiveParticles() {
        val coordinator = OffscreenPassFrameCoordinator()

        // Pre-view 2-slot ProjectorShadow with missing target consumes the 2-unit FULL budget,
        // deferring mono RefractionPass and PlanarMirrorPass on this frame.
        val plan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                projectorShadowEligible = true,
                projectorShadowSlotCount = 2,
                projectorShadowMissingTarget = true,
                waterRefractionEligible = true,
                planarMirrorEligible = true,
            ),
        )
        assertTrue(plan.shouldExecute(OffscreenPassKind.PROJECTOR_SHADOW))
        assertTrue(plan.isDeferred(OffscreenPassKind.WATER_REFRACTION))
        assertTrue(plan.isDeferred(OffscreenPassKind.PLANAR_MIRROR))

        val redrawRefraction = plan.shouldExecute(OffscreenPassKind.WATER_REFRACTION)
        val redrawMirror = plan.shouldExecute(OffscreenPassKind.PLANAR_MIRROR)
        var unbindRefractionCalls = 0
        var unbindWaterReflCalls = 0
        var refractionFramesSinceRedraw = 0
        var mirrorFramesSinceRedraw = 0

        WaterRefractionPassScope.renderMonoPasses(
            runRefraction = true,
            redrawRefraction = redrawRefraction,
            redrawLocalProbe = false,
            redrawPlanarMirror = redrawMirror,
            redrawWaterPlanarReflection = false,
            unbindRefraction = { unbindRefractionCalls++ },
            unbindWaterPlanarReflection = { unbindWaterReflCalls++ },
            renderRefractionPass = {
                if (!redrawRefraction) refractionFramesSinceRedraw++
            },
            renderLocalProbePass = {},
            renderPlanarMirrorPass = {
                if (!redrawMirror) mirrorFramesSinceRedraw++
            },
            renderWaterPlanarReflectionPass = {},
            bindMonoRefraction = {},
            renderMainView = {},
        )

        assertEquals(0, unbindRefractionCalls)
        assertEquals(0, unbindWaterReflCalls)
        assertEquals(1, refractionFramesSinceRedraw)
        assertEquals(1, mirrorFramesSinceRedraw)

        // When refraction is deferred and particles are active, resolveParticleSceneDepthPlan
        // still selects SceneDepthPass (Requirement 9).
        val depthDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionRedrawnThisFrame = redrawRefraction,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
        )
        assertEquals(ParticleSceneDepthSource.SCENE_DEPTH_PASS, depthDecision.source)
        assertTrue(depthDecision.shouldRunSceneDepthPass)
    }

    @Test
    fun particleDepthUnbindSkippedWhenRefractionNotRedrawingAndNoBoundDepthOrNoActiveParticles() {
        // RefractionPass skipped + mirror/probe/water reflection redraws, but bound depth is null -> skip unbind.
        assertFalse(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = true,
                redrawPlanarMirror = true,
                redrawWaterPlanarReflection = true,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = true,
            ),
        )

        // RefractionPass skipped + mirror/probe/water reflection redraws, depth bound, but no active particles -> skip unbind.
        assertFalse(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = true,
                redrawPlanarMirror = true,
                redrawWaterPlanarReflection = true,
                hasBoundParticleSceneDepthTexture = true,
                hasActiveParticles = false,
            ),
        )

        // No offscreen scene pass redraws at all -> skip unbind.
        assertFalse(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = true,
                hasActiveParticles = true,
            ),
        )

        // RefractionPass redraws -> ALWAYS unbind (even if no bound depth or no active particles).
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = true,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
            ),
        )

        // RefractionPass skipped + active particles + bound depth + any secondary scene pass redraws -> unbind.
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = true,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = true,
                hasActiveParticles = true,
            ),
        )
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = false,
                redrawPlanarMirror = true,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = true,
                hasActiveParticles = true,
            ),
        )
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = true,
                hasBoundParticleSceneDepthTexture = true,
                hasActiveParticles = true,
            ),
        )
    }

    @Test
    fun deferredPlanarMirrorDoesNotReuseAnotherMirrorsReflection() {
        assertTrue(canReuseDeferredPlanarMirror(true, 101L, 101L))
        assertFalse(canReuseDeferredPlanarMirror(true, 101L, 102L))
        assertFalse(canReuseDeferredPlanarMirror(false, 101L, 101L))
        assertFalse(canReuseDeferredPlanarMirror(true, null, 101L))
    }
}
