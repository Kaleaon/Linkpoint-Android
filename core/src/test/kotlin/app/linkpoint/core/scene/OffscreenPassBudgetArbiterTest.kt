package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral JVM unit tests for [OffscreenPassBudgetArbiter], tier-scaled budget caps, cost-weight
 * accounting, visual urgency ordering, single-pass floor for 2-unit passes, starvation promotion,
 * and [LocalProbeCaptureScheduler.peekPendingWork].
 */
class OffscreenPassBudgetArbiterTest {

    @Test
    fun resolveOffscreenPassBudgetCapScalesAcrossDeviceTierBudgetTierPowerPolicyAndBackpressure() {
        val normalPolicy = FilamentPowerLoadPolicy()

        // FULL tier on STANDARD / HIGH_END under normal load -> 2 units.
        assertEquals(
            2,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.FULL,
                powerPolicy = normalPolicy,
                moderateLoad = false,
                gpuBackpressure = false,
            ),
        )
        assertEquals(
            2,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = OffscreenPassBudgetTier.FULL,
                powerPolicy = normalPolicy,
                moderateLoad = false,
                gpuBackpressure = false,
            ),
        )

        // CONSTRAINED device tier, BALANCED tier, or moderateLoad -> 1 unit.
        assertEquals(
            1,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.CONSTRAINED,
                budgetTier = OffscreenPassBudgetTier.FULL,
                powerPolicy = normalPolicy,
            ),
        )
        assertEquals(
            1,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.BALANCED,
                powerPolicy = normalPolicy,
            ),
        )
        assertEquals(
            1,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.FULL,
                powerPolicy = normalPolicy,
                moderateLoad = true,
            ),
        )

        // CONSERVE tier, any constrained power policy, or active GPU backoff -> 0 optional units.
        assertEquals(
            0,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.CONSERVE,
                powerPolicy = normalPolicy,
            ),
        )
        assertEquals(
            0,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(batterySaverEnabled = true),
            ),
        )
        assertEquals(
            0,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.FULL,
                powerPolicy = FilamentPowerLoadPolicy(thermalThrottling = true),
            ),
        )
        assertEquals(
            0,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.FULL,
                powerPolicy = normalPolicy,
                gpuBackpressure = true,
            ),
        )
    }

    @Test
    fun costWeightHelpersDistinguishSingleViewFromMultiViewPasses() {
        assertEquals(1, FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST)
        assertEquals(2, FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST)
        assertEquals(1, FilamentRenderPolicy.resolveProjectorShadowPassCost(activeSlotCount = 1))
        assertEquals(2, FilamentRenderPolicy.resolveProjectorShadowPassCost(activeSlotCount = 2))
        assertEquals(1, FilamentRenderPolicy.resolveLocalProbePassCost(isPrefiltering = false))
        assertEquals(2, FilamentRenderPolicy.resolveLocalProbePassCost(isPrefiltering = true))
    }

    @Test
    fun simultaneousSixPassSnapPrioritizesCameraCoupledThenDrainsAllPassesAcrossFrames() {
        val arbiter = OffscreenPassBudgetArbiter()
        val remaining = linkedSetOf(
            OffscreenPassKind.SKY_GGX_PREFILTER,
            OffscreenPassKind.PROJECTOR_SHADOW,
            OffscreenPassKind.WATER_REFRACTION,
            OffscreenPassKind.PLANAR_MIRROR,
            OffscreenPassKind.WATER_PLANAR_REFLECTION,
            OffscreenPassKind.LOCAL_PROBE,
        )

        val frameExecutions = mutableListOf<Set<OffscreenPassKind>>()
        var safetyFrames = 0
        while (remaining.isNotEmpty() && safetyFrames < 10) {
            val plan = arbiter.planFrame(
                budgetCapUnits = 2,
                requests = listOf(
                    OffscreenPassRequest(OffscreenPassKind.SKY_GGX_PREFILTER, eligible = OffscreenPassKind.SKY_GGX_PREFILTER in remaining, costUnits = 2),
                    OffscreenPassRequest(OffscreenPassKind.PROJECTOR_SHADOW, eligible = OffscreenPassKind.PROJECTOR_SHADOW in remaining, costUnits = 2),
                    OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = OffscreenPassKind.WATER_REFRACTION in remaining, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.PLANAR_MIRROR, eligible = OffscreenPassKind.PLANAR_MIRROR in remaining, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.WATER_PLANAR_REFLECTION, eligible = OffscreenPassKind.WATER_PLANAR_REFLECTION in remaining, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.LOCAL_PROBE, eligible = OffscreenPassKind.LOCAL_PROBE in remaining, costUnits = 1),
                ),
            )
            assertTrue(
                "Frame $safetyFrames exceeded 2-unit cap: ${plan.usedCostUnits}",
                plan.usedCostUnits <= 2,
            )
            assertTrue("Frame $safetyFrames must make forward progress", plan.executedPasses.isNotEmpty())
            frameExecutions.add(plan.executedPasses)
            remaining.removeAll(plan.executedPasses)
            safetyFrames++
        }

        assertTrue("All six passes must drain cleanly without dropping updates", remaining.isEmpty())
        assertEquals(4, frameExecutions.size)
        // Frame 0: highest-urgency camera-coupled passes (Refraction + PlanarMirror).
        assertEquals(
            setOf(OffscreenPassKind.WATER_REFRACTION, OffscreenPassKind.PLANAR_MIRROR),
            frameExecutions[0],
        )
        // Frame 1: remaining camera-coupled pass (WaterPlanarReflection) + 1-unit LocalProbe.
        assertEquals(
            setOf(OffscreenPassKind.WATER_PLANAR_REFLECTION, OffscreenPassKind.LOCAL_PROBE),
            frameExecutions[1],
        )
        // Frame 2: 2-unit ProjectorShadow.
        assertEquals(setOf(OffscreenPassKind.PROJECTOR_SHADOW), frameExecutions[2])
        // Frame 3: 2-unit Sky GGX prefilter.
        assertEquals(setOf(OffscreenPassKind.SKY_GGX_PREFILTER), frameExecutions[3])
    }

    @Test
    fun missingOrInvalidTargetsOutrankValidCachedCameraCoupledPasses() {
        val arbiter = OffscreenPassBudgetArbiter()
        val plan = arbiter.planFrame(
            budgetCapUnits = 2,
            requests = listOf(
                OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1, missingOrInvalidTarget = false),
                OffscreenPassRequest(OffscreenPassKind.PLANAR_MIRROR, eligible = true, costUnits = 1, missingOrInvalidTarget = false),
                OffscreenPassRequest(OffscreenPassKind.LOCAL_PROBE, eligible = true, costUnits = 1, missingOrInvalidTarget = true),
                OffscreenPassRequest(OffscreenPassKind.WATER_PLANAR_REFLECTION, eligible = true, costUnits = 1, missingOrInvalidTarget = true),
            ),
        )

        assertEquals(
            setOf(OffscreenPassKind.WATER_PLANAR_REFLECTION, OffscreenPassKind.LOCAL_PROBE),
            plan.executedPasses,
        )
        assertEquals(2, plan.usedCostUnits)
        assertTrue(plan.isDeferred(OffscreenPassKind.WATER_REFRACTION))
        assertTrue(plan.isDeferred(OffscreenPassKind.PLANAR_MIRROR))
    }

    @Test
    fun singlePassFloorAllowsTwoUnitPassUnderBalancedOneUnitCapWithoutDeadlock() {
        val arbiter = OffscreenPassBudgetArbiter()

        // Sole eligible pass costs 2 units under 1-unit BALANCED cap -> allowed via single-pass floor.
        val solePlan = arbiter.planFrame(
            budgetCapUnits = 1,
            requests = listOf(
                OffscreenPassRequest(OffscreenPassKind.PROJECTOR_SHADOW, eligible = true, costUnits = 2),
            ),
        )
        assertEquals(setOf(OffscreenPassKind.PROJECTOR_SHADOW), solePlan.executedPasses)
        assertEquals(2, solePlan.usedCostUnits)
        assertEquals(0, arbiter.consecutiveDeferredFrames(OffscreenPassKind.PROJECTOR_SHADOW))

        // When a 1-unit camera pass and a non-starved 2-unit pass compete under cap=1, the 1-unit pass runs first.
        val mixedPlan = arbiter.planFrame(
            budgetCapUnits = 1,
            requests = listOf(
                OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1),
                OffscreenPassRequest(OffscreenPassKind.SKY_GGX_PREFILTER, eligible = true, costUnits = 2),
            ),
        )
        assertEquals(setOf(OffscreenPassKind.WATER_REFRACTION), mixedPlan.executedPasses)
        assertEquals(1, mixedPlan.usedCostUnits)
        assertTrue(mixedPlan.isDeferred(OffscreenPassKind.SKY_GGX_PREFILTER))
        assertEquals(1, arbiter.consecutiveDeferredFrames(OffscreenPassKind.SKY_GGX_PREFILTER))

        // When only 2-unit passes are eligible under cap=1, the higher-urgency one runs (no deadlock).
        val twoMultiViewPlan = arbiter.planFrame(
            budgetCapUnits = 1,
            requests = listOf(
                OffscreenPassRequest(OffscreenPassKind.PROJECTOR_SHADOW, eligible = true, costUnits = 2),
                OffscreenPassRequest(OffscreenPassKind.SKY_GGX_PREFILTER, eligible = true, costUnits = 2),
            ),
        )
        assertEquals(setOf(OffscreenPassKind.PROJECTOR_SHADOW), twoMultiViewPlan.executedPasses)
        assertTrue(twoMultiViewPlan.isDeferred(OffscreenPassKind.SKY_GGX_PREFILTER))
    }

    @Test
    fun starvationPromotionPreventsBackgroundPassesFromStarvingDuringContinuousCameraMotion() {
        val arbiter = OffscreenPassBudgetArbiter()
        var localProbeExecutedCount = 0
        var skyPrefilterExecutedCount = 0

        // Simulate 16 frames of continuous camera motion where all 3 camera-coupled passes +
        // LocalProbe (1 unit) + Sky GGX prefilter (2 units) are eligible every frame under FULL (cap = 2).
        for (frame in 0 until 16) {
            val plan = arbiter.planFrame(
                budgetCapUnits = 2,
                requests = listOf(
                    OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.PLANAR_MIRROR, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.WATER_PLANAR_REFLECTION, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.LOCAL_PROBE, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.SKY_GGX_PREFILTER, eligible = true, costUnits = 2),
                ),
            )
            assertTrue("Frame $frame must stay within 2-unit cap", plan.usedCostUnits <= 2)
            if (plan.shouldExecute(OffscreenPassKind.LOCAL_PROBE)) localProbeExecutedCount++
            if (plan.shouldExecute(OffscreenPassKind.SKY_GGX_PREFILTER)) skyPrefilterExecutedCount++
        }

        assertTrue("LocalProbe must be promoted and execute at least twice in 16 frames", localProbeExecutedCount >= 2)
        assertTrue("Sky GGX prefilter must be promoted and execute at least once in 16 frames", skyPrefilterExecutedCount >= 1)
    }

    @Test
    fun starvationPromotionPromotesTwoUnitPassEvenUnderBalancedOneUnitCap() {
        val arbiter = OffscreenPassBudgetArbiter(
            starvationCeilings = mapOf(OffscreenPassKind.SKY_GGX_PREFILTER to 3),
        )
        var skyExecutedOnFrame = -1
        for (frame in 0 until 5) {
            val plan = arbiter.planFrame(
                budgetCapUnits = 1,
                requests = listOf(
                    OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.SKY_GGX_PREFILTER, eligible = true, costUnits = 2),
                ),
            )
            if (plan.shouldExecute(OffscreenPassKind.SKY_GGX_PREFILTER)) {
                skyExecutedOnFrame = frame
                assertTrue(OffscreenPassKind.SKY_GGX_PREFILTER in plan.starvedPromotedPasses)
                assertFalse(plan.shouldExecute(OffscreenPassKind.WATER_REFRACTION))
                break
            }
        }
        assertEquals("Sky GGX prefilter must execute on frame 3 after 3 deferrals", 3, skyExecutedOnFrame)
    }

    @Test
    fun zeroBudgetCapDefersAllOptionalPassesWhilePermittingMandatoryBootstrap() {
        val arbiter = OffscreenPassBudgetArbiter()
        val optionalOnly = arbiter.planFrame(
            budgetCapUnits = 0,
            requests = listOf(
                OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1, isOptional = true),
                OffscreenPassRequest(OffscreenPassKind.PROJECTOR_SHADOW, eligible = true, costUnits = 2, isOptional = true),
            ),
        )
        assertTrue(optionalOnly.executedPasses.isEmpty())
        assertEquals(0, optionalOnly.usedCostUnits)
        assertEquals(setOf(OffscreenPassKind.WATER_REFRACTION, OffscreenPassKind.PROJECTOR_SHADOW), optionalOnly.deferredPasses)

        val withMandatoryBootstrap = arbiter.planFrame(
            budgetCapUnits = 0,
            requests = listOf(
                OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1, isOptional = true),
                OffscreenPassRequest(
                    OffscreenPassKind.SKY_GGX_PREFILTER,
                    eligible = true,
                    costUnits = 2,
                    missingOrInvalidTarget = true,
                    isOptional = false,
                ),
            ),
        )
        assertEquals(setOf(OffscreenPassKind.SKY_GGX_PREFILTER), withMandatoryBootstrap.executedPasses)
        assertTrue(withMandatoryBootstrap.isDeferred(OffscreenPassKind.WATER_REFRACTION))
    }

    @Test
    fun localProbeSchedulerPeekPendingWorkDistinguishesCaptureAndPrefilterWithoutMutatingState() {
        val scheduler = LocalProbeCaptureScheduler<String>(prefilterMipLevels = 3)
        // Before any step: initial capture needed -> CAPTURE_FACE, and state remains IDLE.
        assertEquals(
            LocalProbeCaptureScheduler.PendingWork.CAPTURE_FACE,
            scheduler.peekPendingWork(
                probeLocalId = 42L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )
        assertEquals(LocalProbeCaptureScheduler.StagingPhase.IDLE, scheduler.stagingPhase)

        // Advance through all 6 faces to enter PREFILTERING phase.
        for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
            val action = scheduler.step(
                probeLocalId = 42L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            )
            assertTrue(action is LocalProbeCaptureScheduler.StepAction.CaptureFace)
            val _ = scheduler.onFaceRendered(42L, face, promotedTexture = null)
        }
        assertEquals(LocalProbeCaptureScheduler.StagingPhase.PREFILTERING, scheduler.stagingPhase)

        // Now peekPendingWork must report PREFILTER_MIP (2-unit cost) while willCaptureFace is false.
        assertEquals(
            LocalProbeCaptureScheduler.PendingWork.PREFILTER_MIP,
            scheduler.peekPendingWork(
                probeLocalId = 42L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )
        assertFalse(
            scheduler.willCaptureFace(
                probeLocalId = 42L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )
        // Confirm peekPendingWork did not advance nextPrefilterMipLevel.
        assertEquals(0, scheduler.nextPrefilterMipLevel)
    }

    @Test
    fun sceneDepthPassUsesCameraUrgencyBandStarvationCeilingAndRespectsBudgetCap() {
        assertEquals(0, OffscreenPassKind.SCENE_DEPTH.urgencyBand)
        assertEquals(
            FilamentRenderPolicy.OFFSCREEN_CAMERA_PASS_STARVATION_CEILING_FRAMES,
            FilamentRenderPolicy.defaultOffscreenPassStarvationCeiling(OffscreenPassKind.SCENE_DEPTH),
        )

        val arbiter = OffscreenPassBudgetArbiter()

        // Under budgetCap = 0 (e.g. gpuBackpressure / CONSERVE), optional SCENE_DEPTH defers.
        val backpressurePlan = arbiter.planFrame(
            budgetCapUnits = 0,
            requests = listOf(
                OffscreenPassRequest(
                    pass = OffscreenPassKind.SCENE_DEPTH,
                    eligible = true,
                    costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                    missingOrInvalidTarget = true,
                    isOptional = true,
                ),
            ),
        )
        assertTrue(backpressurePlan.executedPasses.isEmpty())
        assertTrue(backpressurePlan.isDeferred(OffscreenPassKind.SCENE_DEPTH))
        assertEquals(1, arbiter.consecutiveDeferredFrames(OffscreenPassKind.SCENE_DEPTH))

        // Under cap = 1 with competing camera-coupled passes, SCENE_DEPTH is promoted when it hits
        // the camera-pass starvation ceiling.
        arbiter.reset()
        val ceiling = arbiter.starvationCeilingFor(OffscreenPassKind.SCENE_DEPTH)
        var sceneDepthPromotedFrame = -1
        for (frame in 0..(ceiling + 2)) {
            val plan = arbiter.planFrame(
                budgetCapUnits = 1,
                requests = listOf(
                    OffscreenPassRequest(OffscreenPassKind.PLANAR_MIRROR, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.WATER_PLANAR_REFLECTION, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.SCENE_DEPTH, eligible = true, costUnits = 1),
                ),
            )
            assertEquals(1, plan.usedCostUnits)
            if (plan.shouldExecute(OffscreenPassKind.SCENE_DEPTH)) {
                sceneDepthPromotedFrame = frame
                break
            }
        }
        assertTrue(
            "SCENE_DEPTH must execute within its starvation ceiling ($ceiling), ran on frame $sceneDepthPromotedFrame",
            sceneDepthPromotedFrame in 0..ceiling,
        )
    }

    @Test
    fun projectorGoboAtlasPassUsesProjectorUrgencyBandStarvationCeilingAndRespectsBudgetCap() {
        assertEquals(1, OffscreenPassKind.PROJECTOR_GOBO_ATLAS.urgencyBand)
        assertEquals(
            FilamentRenderPolicy.OFFSCREEN_PROJECTOR_SHADOW_STARVATION_CEILING_FRAMES,
            FilamentRenderPolicy.defaultOffscreenPassStarvationCeiling(OffscreenPassKind.PROJECTOR_GOBO_ATLAS),
        )

        val arbiter = OffscreenPassBudgetArbiter()

        // Under budgetCap = 0 (e.g. gpuBackpressure / CONSERVE), optional PROJECTOR_GOBO_ATLAS defers.
        val backpressurePlan = arbiter.planFrame(
            budgetCapUnits = 0,
            requests = listOf(
                OffscreenPassRequest(
                    pass = OffscreenPassKind.PROJECTOR_GOBO_ATLAS,
                    eligible = true,
                    costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                    missingOrInvalidTarget = true,
                    isOptional = true,
                ),
            ),
        )
        assertTrue(backpressurePlan.executedPasses.isEmpty())
        assertTrue(backpressurePlan.isDeferred(OffscreenPassKind.PROJECTOR_GOBO_ATLAS))
        assertEquals(1, arbiter.consecutiveDeferredFrames(OffscreenPassKind.PROJECTOR_GOBO_ATLAS))

        // Under cap = 1 with higher-urgency camera passes continuously eligible, PROJECTOR_GOBO_ATLAS
        // is promoted when it reaches the projector starvation ceiling.
        arbiter.reset()
        val ceiling = arbiter.starvationCeilingFor(OffscreenPassKind.PROJECTOR_GOBO_ATLAS)
        var goboPromotedFrame = -1
        for (frame in 0..(ceiling + 2)) {
            val plan = arbiter.planFrame(
                budgetCapUnits = 1,
                requests = listOf(
                    OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.PLANAR_MIRROR, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.PROJECTOR_GOBO_ATLAS, eligible = true, costUnits = 1),
                ),
            )
            assertEquals(1, plan.usedCostUnits)
            if (plan.shouldExecute(OffscreenPassKind.PROJECTOR_GOBO_ATLAS)) {
                goboPromotedFrame = frame
                break
            }
        }
        assertTrue(
            "PROJECTOR_GOBO_ATLAS must execute within its starvation ceiling ($ceiling), ran on frame $goboPromotedFrame",
            goboPromotedFrame in 0..ceiling,
        )
    }

    @Test
    fun sunShadowPassUsesCameraUrgencyBandCascadeCostWeightsAndTwoFrameStarvationCeiling() {
        assertEquals(0, OffscreenPassKind.SUN_SHADOW.urgencyBand)
        assertEquals(
            FilamentRenderPolicy.OFFSCREEN_CAMERA_PASS_STARVATION_CEILING_FRAMES,
            FilamentRenderPolicy.defaultOffscreenPassStarvationCeiling(OffscreenPassKind.SUN_SHADOW),
        )
        assertEquals(1, FilamentRenderPolicy.resolveSunShadowPassCost(cascadeCount = 1))
        assertEquals(2, FilamentRenderPolicy.resolveSunShadowPassCost(cascadeCount = 2))

        val arbiter = OffscreenPassBudgetArbiter()
        // Dual-cascade SUN_SHADOW (2 units) under FULL cap = 2 executes alone when dirty.
        val dualCascadePlan = arbiter.planFrame(
            budgetCapUnits = 2,
            requests = listOf(
                OffscreenPassRequest(
                    pass = OffscreenPassKind.SUN_SHADOW,
                    eligible = true,
                    costUnits = FilamentRenderPolicy.resolveSunShadowPassCost(cascadeCount = 2),
                ),
                OffscreenPassRequest(
                    pass = OffscreenPassKind.WATER_PLANAR_REFLECTION,
                    eligible = true,
                    costUnits = 1,
                ),
            ),
        )
        assertEquals(setOf(OffscreenPassKind.SUN_SHADOW), dualCascadePlan.executedPasses)
        assertEquals(2, dualCascadePlan.usedCostUnits)
        assertTrue(dualCascadePlan.isDeferred(OffscreenPassKind.WATER_PLANAR_REFLECTION))

        // Under BALANCED cap = 1 with continuously eligible 1-unit passes, a 2-unit SUN_SHADOW
        // promotes at its 2-frame starvation ceiling.
        arbiter.reset()
        val ceiling = arbiter.starvationCeilingFor(OffscreenPassKind.SUN_SHADOW)
        assertEquals(2, ceiling)
        var sunPromotedFrame = -1
        for (frame in 0..(ceiling + 2)) {
            val plan = arbiter.planFrame(
                budgetCapUnits = 1,
                requests = listOf(
                    OffscreenPassRequest(OffscreenPassKind.SUN_SHADOW, eligible = true, costUnits = 2),
                    OffscreenPassRequest(OffscreenPassKind.PLANAR_MIRROR, eligible = true, costUnits = 1, missingOrInvalidTarget = true),
                ),
            )
            if (plan.shouldExecute(OffscreenPassKind.SUN_SHADOW)) {
                sunPromotedFrame = frame
                break
            }
        }
        assertEquals("SUN_SHADOW must promote at its 2-frame starvation ceiling", ceiling, sunPromotedFrame)
    }

    @Test
    fun godRaysPassUsesLowerUrgencyBandDefersUnderBackpressureAndBalancedAndPromotesAtStarvationCeiling() {
        assertEquals(2, OffscreenPassKind.GOD_RAYS.urgencyBand)
        assertTrue(OffscreenPassKind.GOD_RAYS.urgencyBand > OffscreenPassKind.SUN_SHADOW.urgencyBand)
        assertTrue(OffscreenPassKind.GOD_RAYS.urgencyBand > OffscreenPassKind.WATER_REFRACTION.urgencyBand)
        assertTrue(OffscreenPassKind.GOD_RAYS.urgencyBand > OffscreenPassKind.PROJECTOR_SHADOW.urgencyBand)
        assertEquals(
            FilamentRenderPolicy.OFFSCREEN_BACKGROUND_PASS_STARVATION_CEILING_FRAMES,
            FilamentRenderPolicy.defaultOffscreenPassStarvationCeiling(OffscreenPassKind.GOD_RAYS),
        )

        val arbiter = OffscreenPassBudgetArbiter()

        // Under budgetCap = 0 (gpuBackpressure / CONSERVE), optional GOD_RAYS is deferred.
        val backpressureCap = FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = OffscreenPassBudgetTier.FULL,
            gpuBackpressure = true,
        )
        assertEquals(0, backpressureCap)
        val backpressurePlan = arbiter.planFrame(
            budgetCapUnits = backpressureCap,
            requests = listOf(
                OffscreenPassRequest(
                    pass = OffscreenPassKind.GOD_RAYS,
                    eligible = true,
                    costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                    missingOrInvalidTarget = false,
                    isOptional = true,
                ),
            ),
        )
        assertEquals(0, backpressurePlan.usedCostUnits)
        assertTrue(backpressurePlan.executedPasses.isEmpty())
        assertTrue(backpressurePlan.isDeferred(OffscreenPassKind.GOD_RAYS))
        assertEquals(1, arbiter.consecutiveDeferredFrames(OffscreenPassKind.GOD_RAYS))

        // Under CONSERVE (budgetCap = 0), optional GOD_RAYS is also deferred.
        arbiter.reset()
        val conserveCap = FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = OffscreenPassBudgetTier.CONSERVE,
        )
        assertEquals(0, conserveCap)
        val conservePlan = arbiter.planFrame(
            budgetCapUnits = conserveCap,
            requests = listOf(
                OffscreenPassRequest(
                    pass = OffscreenPassKind.GOD_RAYS,
                    eligible = true,
                    costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                    isOptional = true,
                ),
            ),
        )
        assertTrue(conservePlan.executedPasses.isEmpty())
        assertTrue(conservePlan.isDeferred(OffscreenPassKind.GOD_RAYS))

        // Under BALANCED (cap = 1) with higher-urgency passes continuously eligible, GOD_RAYS defers
        // initially and promotes once it reaches its starvation ceiling while staying within cap.
        arbiter.reset()
        val ceiling = arbiter.starvationCeilingFor(OffscreenPassKind.GOD_RAYS)
        var godRaysPromotedFrame = -1
        for (frame in 0..(ceiling + 2)) {
            val plan = arbiter.planFrame(
                budgetCapUnits = 1,
                requests = listOf(
                    OffscreenPassRequest(OffscreenPassKind.WATER_REFRACTION, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.PROJECTOR_SHADOW, eligible = true, costUnits = 1),
                    OffscreenPassRequest(OffscreenPassKind.GOD_RAYS, eligible = true, costUnits = 1),
                ),
            )
            assertEquals(1, plan.usedCostUnits)
            if (frame == 0) {
                assertEquals(setOf(OffscreenPassKind.WATER_REFRACTION), plan.executedPasses)
                assertTrue(plan.isDeferred(OffscreenPassKind.GOD_RAYS))
            }
            if (plan.shouldExecute(OffscreenPassKind.GOD_RAYS)) {
                godRaysPromotedFrame = frame
                assertTrue(OffscreenPassKind.GOD_RAYS in plan.starvedPromotedPasses)
                break
            }
        }
        assertEquals(
            "GOD_RAYS must promote at its starvation ceiling ($ceiling)",
            ceiling,
            godRaysPromotedFrame,
        )
    }
}
