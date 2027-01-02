package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.OffscreenPassBudgetArbiter
import app.linkpoint.core.scene.OffscreenPassFramePlan
import app.linkpoint.core.scene.OffscreenPassKind
import app.linkpoint.core.scene.OffscreenPassRequest
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.toOffscreenPassBudgetTier

/**
 * Pure-Kotlin per-frame candidate inputs for all six GLES offscreen passes coordinated within a
 * single `renderFrame` execution: sun shadows, projector shadows, water planar reflections, local
 * reflection probe capture/prefiltering, planar mirrors, and crepuscular god rays.
 */
internal data class GlesOffscreenFramePassCandidates(
    val deviceTier: DeviceTier,
    val budgetTier: AdaptiveFrameGovernor.BudgetTier,
    val powerPolicy: FilamentPowerLoadPolicy,
    val moderateLoad: Boolean,
    val gpuBackpressure: Boolean,
    val sunShadowEligible: Boolean = false,
    val sunShadowCascadeCount: Int = 1,
    val sunShadowMissingTarget: Boolean = false,
    val projectorShadowEligible: Boolean = false,
    val projectorShadowSlotCount: Int = 1,
    val projectorShadowMissingTarget: Boolean = false,
    val waterPlanarReflectionEligible: Boolean = false,
    val waterPlanarReflectionMissingTarget: Boolean = false,
    val localProbeEligible: Boolean = false,
    val localProbePrefiltering: Boolean = false,
    val localProbeMissingTarget: Boolean = false,
    val planarMirrorEligible: Boolean = false,
    val planarMirrorMissingTarget: Boolean = false,
    val godRaysEligible: Boolean = false,
)

/**
 * Coordinates the shared [OffscreenPassBudgetArbiter] across all six GLES offscreen render passes
 * so sun shadows, projector shadows, water reflections, local reflection probes, planar mirrors,
 * and crepuscular god rays consume from one tier-scaled per-frame cost budget.
 */
internal class GlesOffscreenPassCoordinator(
    private val arbiter: OffscreenPassBudgetArbiter = OffscreenPassBudgetArbiter(),
) {
    /** Current consecutive deferred frame count for [pass]. */
    fun consecutiveDeferredFrames(pass: OffscreenPassKind): Int = arbiter.consecutiveDeferredFrames(pass)

    /** Reset all per-pass deferral counters (e.g. on EGL context loss or world/region reset). */
    fun reset() {
        arbiter.reset()
    }

    /**
     * Evaluate the shared per-frame offscreen pass plan once at the start of
     * `GlesWorldRenderer.renderFrame`.
     */
    fun planFrame(candidates: GlesOffscreenFramePassCandidates): OffscreenPassFramePlan {
        val budgetCap = FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
            deviceTier = candidates.deviceTier,
            budgetTier = candidates.budgetTier.toOffscreenPassBudgetTier(),
            powerPolicy = candidates.powerPolicy,
            moderateLoad = candidates.moderateLoad,
            gpuBackpressure = candidates.gpuBackpressure,
        )
        val requests = listOf(
            OffscreenPassRequest(
                pass = OffscreenPassKind.SUN_SHADOW,
                eligible = candidates.sunShadowEligible,
                costUnits = FilamentRenderPolicy.resolveSunShadowPassCost(candidates.sunShadowCascadeCount),
                missingOrInvalidTarget = candidates.sunShadowMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.PROJECTOR_SHADOW,
                eligible = candidates.projectorShadowEligible,
                costUnits = FilamentRenderPolicy.resolveProjectorShadowPassCost(candidates.projectorShadowSlotCount),
                missingOrInvalidTarget = candidates.projectorShadowMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.WATER_PLANAR_REFLECTION,
                eligible = candidates.waterPlanarReflectionEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = candidates.waterPlanarReflectionMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.LOCAL_PROBE,
                eligible = candidates.localProbeEligible,
                costUnits = FilamentRenderPolicy.resolveLocalProbePassCost(candidates.localProbePrefiltering),
                missingOrInvalidTarget = candidates.localProbeMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.PLANAR_MIRROR,
                eligible = candidates.planarMirrorEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = candidates.planarMirrorMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.GOD_RAYS,
                eligible = candidates.godRaysEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
        )
        return arbiter.planFrame(budgetCapUnits = budgetCap, requests = requests)
    }
}

/**
 * Per-frame action for GLES crepuscular god rays, ensuring budget deferral skips `drawGodRays`
 * completely (never falling back to full-resolution inline raymarching) while preserving target
 * release when god rays are disabled.
 */
internal enum class GlesGodRaysFrameAction {
    EXECUTE,
    DEFER_SKIP_DRAW,
    DISABLE_AND_RELEASE_TARGET,
}

internal fun resolveGlesGodRaysFrameAction(
    godRaysEligible: Boolean,
    offscreenPlan: OffscreenPassFramePlan,
): GlesGodRaysFrameAction = when {
    !godRaysEligible -> GlesGodRaysFrameAction.DISABLE_AND_RELEASE_TARGET
    offscreenPlan.shouldExecute(OffscreenPassKind.GOD_RAYS) -> GlesGodRaysFrameAction.EXECUTE
    else -> GlesGodRaysFrameAction.DEFER_SKIP_DRAW
}
