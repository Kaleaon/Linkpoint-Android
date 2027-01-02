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

        // When refraction is deferred on a frame where RefractionPass already holds a valid cached
        // depth texture, resolveParticleSceneDepthPlan reuses REFRACTION_DEPTH, skips SceneDepthPass,
        // and releases any duplicate SceneDepthPass target.
        val depthDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = true,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = true,
        )
        assertEquals(ParticleSceneDepthSource.REFRACTION_DEPTH, depthDecision.source)
        assertFalse(depthDecision.shouldRunSceneDepthPass)
        assertTrue(depthDecision.shouldReleaseSceneDepthTarget)
    }

    @Test
    fun coordinatorBudgetsSceneDepthPassUnderFullBalancedModerateLoadAndGpuBackpressure() {
        val coordinator = OffscreenPassFrameCoordinator()

        // Under gpuBackpressure, budgetCap = 0 -> optional SCENE_DEPTH is deferred.
        val backpressurePlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = true,
                sceneDepthEligible = true,
                sceneDepthMissingTarget = true,
            ),
        )
        assertEquals(0, backpressurePlan.budgetCapUnits)
        assertEquals(0, backpressurePlan.usedCostUnits)
        assertTrue(backpressurePlan.isDeferred(OffscreenPassKind.SCENE_DEPTH))

        // Under CONSERVE, budgetCap = 0 -> SCENE_DEPTH is deferred.
        val conservePlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                sceneDepthEligible = true,
                sceneDepthMissingTarget = false,
            ),
        )
        assertEquals(0, conservePlan.budgetCapUnits)
        assertTrue(conservePlan.isDeferred(OffscreenPassKind.SCENE_DEPTH))

        // Under BALANCED (1 unit) or moderateLoad (1 unit), SCENE_DEPTH shares the 1-unit cap
        // with other offscreen passes and never exceeds budgetCap.
        coordinator.reset()
        val balancedPlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                planarMirrorEligible = true,
                sceneDepthEligible = true,
                projectorShadowEligible = true,
            ),
        )
        assertEquals(1, balancedPlan.budgetCapUnits)
        assertEquals(1, balancedPlan.usedCostUnits)
        assertEquals(setOf(OffscreenPassKind.PLANAR_MIRROR), balancedPlan.executedPasses)
        assertTrue(balancedPlan.isDeferred(OffscreenPassKind.SCENE_DEPTH))

        // On the next frame under moderateLoad (1 unit), deferred SCENE_DEPTH advances ahead of
        // freshly-eligible passes due to deferral-age fairness.
        val moderatePlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = true,
                gpuBackpressure = false,
                planarMirrorEligible = true,
                sceneDepthEligible = true,
            ),
        )
        assertEquals(1, moderatePlan.budgetCapUnits)
        assertEquals(1, moderatePlan.usedCostUnits)
        assertEquals(setOf(OffscreenPassKind.SCENE_DEPTH), moderatePlan.executedPasses)
        assertTrue(moderatePlan.isDeferred(OffscreenPassKind.PLANAR_MIRROR))

        // Under FULL (2 units), SCENE_DEPTH executes alongside another 1-unit camera pass.
        coordinator.reset()
        val fullPlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                planarMirrorEligible = true,
                sceneDepthEligible = true,
                localProbeEligible = true,
            ),
        )
        assertEquals(2, fullPlan.budgetCapUnits)
        assertEquals(2, fullPlan.usedCostUnits)
        assertEquals(
            setOf(OffscreenPassKind.PLANAR_MIRROR, OffscreenPassKind.SCENE_DEPTH),
            fullPlan.executedPasses,
        )
        assertTrue(fullPlan.isDeferred(OffscreenPassKind.LOCAL_PROBE))
    }

    @Test
    fun unbindBeforeWriteOrderingIsPreservedBeforeSceneDepthAndRefractionPasses() {
        val events = mutableListOf<String>()
        val refractionDepth = "refraction_depth"
        val sceneDepth = "scene_depth"
        var boundDepth: String? = sceneDepth

        // Frame with active particles in a dry region where coordinator grants SCENE_DEPTH redraw:
        // particle depth must be unbound before sceneDepthPass.render and rebound afterward.
        val decision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = true,
            hasValidSceneDepthTexture = true,
        )
        assertTrue(decision.shouldRunSceneDepthPass)
        if (decision.shouldRunSceneDepthPass) {
            boundDepth = null
            events += "unbindParticleDepth"
            events += "renderSceneDepthPass"
        }
        boundDepth = selectParticleSceneDepthTexture(decision, refractionDepth, sceneDepth)
        events += "bindParticleDepth:$boundDepth"

        assertEquals(
            listOf("unbindParticleDepth", "renderSceneDepthPass", "bindParticleDepth:scene_depth"),
            events,
        )
        assertSame(sceneDepth, boundDepth)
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

    @Test
    fun coordinatorBudgetsProjectorGoboAtlasPassAndPreservesPendingCompositeWhenDeferred() {
        val coordinator = OffscreenPassFrameCoordinator()
        val goboState = ProjectorGoboAtlas.State<String>()
        val tex0 = "gobo_slot_0"
        val tex1 = "gobo_slot_1"
        val atlas = "gobo_atlas"

        // Resolving two distinct gobos sets pendingCompositeRequest and falls back to slot0 direct + slot1 3f.
        val initialPlan = goboState.resolvePlan(
            hasProjector0 = true,
            tex0 = tex0,
            srgb0 = false,
            hasProjector1 = true,
            tex1 = tex1,
            srgb1 = true,
        )
        assertTrue(initialPlan.needsComposite)
        assertEquals(1f, initialPlan.useFlag0, 0f)
        assertEquals(3f, initialPlan.useFlag1, 0f)
        val pendingReq = goboState.pendingCompositeRequest
        assertTrue(pendingReq != null)

        // Frame 0: gpuBackpressure yields budgetCap = 0 -> PROJECTOR_GOBO_ATLAS is deferred and pending request stays intact.
        val deferredBackpressure = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = true,
                projectorGoboAtlasEligible = true,
                projectorGoboAtlasMissingTarget = true,
            ),
        )
        assertEquals(0, deferredBackpressure.budgetCapUnits)
        assertTrue(deferredBackpressure.isDeferred(OffscreenPassKind.PROJECTOR_GOBO_ATLAS))
        assertSame(pendingReq, goboState.pendingCompositeRequest)

        // Frame 1: under BALANCED (cap = 1) with a higher-urgency missing-target camera pass,
        // PROJECTOR_GOBO_ATLAS defers and slot 1 keeps its 3f fallback with pending request intact.
        val deferredContention = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                projectorGoboAtlasEligible = true,
                projectorGoboAtlasMissingTarget = true,
                waterRefractionEligible = true,
                waterRefractionMissingTarget = true,
            ),
        )
        assertEquals(1, deferredContention.budgetCapUnits)
        assertEquals(1, deferredContention.usedCostUnits)
        assertEquals(setOf(OffscreenPassKind.WATER_REFRACTION), deferredContention.executedPasses)
        assertTrue(deferredContention.isDeferred(OffscreenPassKind.PROJECTOR_GOBO_ATLAS))
        assertSame(pendingReq, goboState.pendingCompositeRequest)

        // Frame 2: when budget opens up (FULL = 2 units), PROJECTOR_GOBO_ATLAS executes at single-view cost (1).
        val grantedPlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = false,
                gpuBackpressure = false,
                projectorGoboAtlasEligible = true,
                projectorGoboAtlasMissingTarget = true,
                planarMirrorEligible = true,
            ),
        )
        assertEquals(2, grantedPlan.budgetCapUnits)
        assertEquals(2, grantedPlan.usedCostUnits)
        assertTrue(grantedPlan.shouldExecute(OffscreenPassKind.PROJECTOR_GOBO_ATLAS))
        assertTrue(grantedPlan.shouldExecute(OffscreenPassKind.PLANAR_MIRROR))

        // Completing the composite clears pendingCompositeRequest and switches both slots to atlas sub-rects.
        goboState.markComposited(atlas, tex0, false, tex1, true)
        assertEquals(null, goboState.pendingCompositeRequest)
        val compositedPlan = goboState.resolvePlan(true, tex0, false, true, tex1, true)
        assertTrue(compositedPlan.usesAtlas)
        assertSame(atlas, compositedPlan.boundTexture)
    }

    @Test
    fun coordinatorBudgetsGodRaysWithAllOtherEightPassesAndKeepsDirectFallbackSuppressedWhenDeferred() {
        val coordinator = OffscreenPassFrameCoordinator()

        // 1. Under gpuBackpressure (cap = 0), GOD_RAYS is deferred and direct full-res fallback stays suppressed.
        var directFallbackSuppressed = false
        var compositeDetached = false
        var targetReleased = false
        val backpressurePlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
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
            FilamentGodRaysFrameAction.DEFER_SUPPRESS_DIRECT_FALLBACK,
            resolveFilamentGodRaysFrameAction(
                runHalfResGodRays = true,
                executeGodRaysInPlan = backpressurePlan.shouldExecute(OffscreenPassKind.GOD_RAYS),
            ),
        )
        when (
            resolveFilamentGodRaysFrameAction(
                runHalfResGodRays = true,
                executeGodRaysInPlan = backpressurePlan.shouldExecute(OffscreenPassKind.GOD_RAYS),
            )
        ) {
            FilamentGodRaysFrameAction.DEFER_SUPPRESS_DIRECT_FALLBACK -> {
                compositeDetached = true
                directFallbackSuppressed = true
            }

            FilamentGodRaysFrameAction.DISABLE_AND_RELEASE_TARGET -> {
                targetReleased = true
            }

            FilamentGodRaysFrameAction.EXECUTE_HALF_RES -> {
                error("Expected DEFER_SUPPRESS_DIRECT_FALLBACK under gpuBackpressure")
            }
        }
        assertTrue("Deferred god rays must detach half-res composite", compositeDetached)
        assertTrue("Deferred god rays must keep direct full-res fallback suppressed", directFallbackSuppressed)
        assertFalse("Transient deferral must not release/thrash offscreen target", targetReleased)

        // 2. Under CONSERVE (cap = 0), GOD_RAYS is deferred and direct fallback stays suppressed.
        coordinator.reset()
        val conservePlan = coordinator.planFrame(
            OffscreenFramePassCandidates(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                powerPolicy = FilamentPowerLoadPolicy(),
                moderateLoad = true,
                gpuBackpressure = false,
                godRaysEligible = true,
            ),
        )
        assertEquals(0, conservePlan.budgetCapUnits)
        assertTrue(conservePlan.isDeferred(OffscreenPassKind.GOD_RAYS))
        assertEquals(
            FilamentGodRaysFrameAction.DEFER_SUPPRESS_DIRECT_FALLBACK,
            resolveFilamentGodRaysFrameAction(
                runHalfResGodRays = true,
                executeGodRaysInPlan = conservePlan.shouldExecute(OffscreenPassKind.GOD_RAYS),
            ),
        )

        // 3. Under FULL (cap = 2) with all 9 Filament passes eligible, total cost never exceeds cap
        // and all 9 passes (including GOD_RAYS) drain across frames.
        coordinator.reset()
        val remaining = linkedSetOf(
            OffscreenPassKind.SKY_GGX_PREFILTER,
            OffscreenPassKind.PROJECTOR_SHADOW,
            OffscreenPassKind.PROJECTOR_GOBO_ATLAS,
            OffscreenPassKind.WATER_REFRACTION,
            OffscreenPassKind.PLANAR_MIRROR,
            OffscreenPassKind.WATER_PLANAR_REFLECTION,
            OffscreenPassKind.SCENE_DEPTH,
            OffscreenPassKind.LOCAL_PROBE,
            OffscreenPassKind.GOD_RAYS,
        )
        var godRaysExecuted = false
        var frames = 0
        while (remaining.isNotEmpty() && frames < 12) {
            val plan = coordinator.planFrame(
                OffscreenFramePassCandidates(
                    deviceTier = DeviceTier.HIGH_END,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                    powerPolicy = FilamentPowerLoadPolicy(),
                    moderateLoad = false,
                    gpuBackpressure = false,
                    skyGgxPrefilterEligible = OffscreenPassKind.SKY_GGX_PREFILTER in remaining,
                    projectorShadowEligible = OffscreenPassKind.PROJECTOR_SHADOW in remaining,
                    projectorShadowSlotCount = 2,
                    projectorGoboAtlasEligible = OffscreenPassKind.PROJECTOR_GOBO_ATLAS in remaining,
                    waterRefractionEligible = OffscreenPassKind.WATER_REFRACTION in remaining,
                    planarMirrorEligible = OffscreenPassKind.PLANAR_MIRROR in remaining,
                    waterPlanarReflectionEligible = OffscreenPassKind.WATER_PLANAR_REFLECTION in remaining,
                    sceneDepthEligible = OffscreenPassKind.SCENE_DEPTH in remaining,
                    localProbeEligible = OffscreenPassKind.LOCAL_PROBE in remaining,
                    localProbePrefiltering = false,
                    godRaysEligible = OffscreenPassKind.GOD_RAYS in remaining,
                ),
            )
            assertEquals(2, plan.budgetCapUnits)
            assertTrue("Frame $frames exceeded 2-unit cap: ${plan.usedCostUnits}", plan.usedCostUnits <= 2)
            if (frameActionForGodRays(OffscreenPassKind.GOD_RAYS in remaining, plan) == FilamentGodRaysFrameAction.EXECUTE_HALF_RES) {
                godRaysExecuted = true
            }
            remaining.removeAll(plan.executedPasses)
            frames++
        }
        assertTrue("All 9 Filament offscreen passes must drain across frames", remaining.isEmpty())
        assertTrue("GOD_RAYS must execute once headroom permits under FULL budget", godRaysExecuted)

        // 4. Feature disable / hardware unsupported releases target and clears suppression.
        assertEquals(
            FilamentGodRaysFrameAction.DISABLE_AND_RELEASE_TARGET,
            resolveFilamentGodRaysFrameAction(runHalfResGodRays = false, executeGodRaysInPlan = false),
        )
    }

    private fun frameActionForGodRays(
        eligible: Boolean,
        plan: app.linkpoint.core.scene.OffscreenPassFramePlan,
    ): FilamentGodRaysFrameAction = resolveFilamentGodRaysFrameAction(
        runHalfResGodRays = eligible,
        executeGodRaysInPlan = eligible && plan.shouldExecute(OffscreenPassKind.GOD_RAYS),
    )
}
