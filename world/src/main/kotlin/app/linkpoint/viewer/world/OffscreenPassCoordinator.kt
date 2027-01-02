package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.OffscreenPassBudgetArbiter
import app.linkpoint.core.scene.OffscreenPassBudgetTier
import app.linkpoint.core.scene.OffscreenPassFramePlan
import app.linkpoint.core.scene.OffscreenPassKind
import app.linkpoint.core.scene.OffscreenPassRequest
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

/** Map [AdaptiveFrameGovernor.BudgetTier] to the pure-Kotlin `:core` [OffscreenPassBudgetTier]. */
internal fun AdaptiveFrameGovernor.BudgetTier.toOffscreenPassBudgetTier(): OffscreenPassBudgetTier = when (this) {
    AdaptiveFrameGovernor.BudgetTier.FULL -> OffscreenPassBudgetTier.FULL
    AdaptiveFrameGovernor.BudgetTier.BALANCED -> OffscreenPassBudgetTier.BALANCED
    AdaptiveFrameGovernor.BudgetTier.CONSERVE -> OffscreenPassBudgetTier.CONSERVE
}

/**
 * Pure-Kotlin per-frame candidate inputs for all nine offscreen passes coordinated within a single
 * `beginFrame`..`endFrame` command buffer.
 */
internal data class OffscreenFramePassCandidates(
    val deviceTier: DeviceTier,
    val budgetTier: AdaptiveFrameGovernor.BudgetTier,
    val powerPolicy: FilamentPowerLoadPolicy,
    val moderateLoad: Boolean,
    val gpuBackpressure: Boolean,
    val skyGgxPrefilterEligible: Boolean = false,
    val skyGgxPrefilterMissingTarget: Boolean = false,
    val projectorShadowEligible: Boolean = false,
    val projectorShadowSlotCount: Int = 1,
    val projectorShadowMissingTarget: Boolean = false,
    val projectorGoboAtlasEligible: Boolean = false,
    val projectorGoboAtlasMissingTarget: Boolean = false,
    val waterRefractionEligible: Boolean = false,
    val waterRefractionMissingTarget: Boolean = false,
    val planarMirrorEligible: Boolean = false,
    val planarMirrorMissingTarget: Boolean = false,
    val waterPlanarReflectionEligible: Boolean = false,
    val waterPlanarReflectionMissingTarget: Boolean = false,
    val sceneDepthEligible: Boolean = false,
    val sceneDepthMissingTarget: Boolean = false,
    val localProbeEligible: Boolean = false,
    val localProbePrefiltering: Boolean = false,
    val localProbeMissingTarget: Boolean = false,
    val godRaysEligible: Boolean = false,
)

/**
 * Coordinates the shared [OffscreenPassBudgetArbiter] across `runPreViewFramePasses` and
 * `renderMonoOffscreenPassesAndMainView` (including `renderExternalOnlyFrame`) so all nine
 * offscreen passes consume from one per-frame cost budget.
 */
internal class OffscreenPassFrameCoordinator(
    private val arbiter: OffscreenPassBudgetArbiter = OffscreenPassBudgetArbiter(),
) {
    fun consecutiveDeferredFrames(pass: OffscreenPassKind): Int = arbiter.consecutiveDeferredFrames(pass)

    fun reset() {
        arbiter.reset()
    }

    /**
     * Evaluate the shared per-frame offscreen pass plan once per `beginFrame`..`endFrame` window.
     */
    fun planFrame(candidates: OffscreenFramePassCandidates): OffscreenPassFramePlan {
        val budgetCap = FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
            deviceTier = candidates.deviceTier,
            budgetTier = candidates.budgetTier.toOffscreenPassBudgetTier(),
            powerPolicy = candidates.powerPolicy,
            moderateLoad = candidates.moderateLoad,
            gpuBackpressure = candidates.gpuBackpressure,
        )
        val requests = listOf(
            OffscreenPassRequest(
                pass = OffscreenPassKind.SKY_GGX_PREFILTER,
                eligible = candidates.skyGgxPrefilterEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST,
                missingOrInvalidTarget = candidates.skyGgxPrefilterMissingTarget,
                isOptional = !candidates.skyGgxPrefilterMissingTarget,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.PROJECTOR_SHADOW,
                eligible = candidates.projectorShadowEligible,
                costUnits = FilamentRenderPolicy.resolveProjectorShadowPassCost(candidates.projectorShadowSlotCount),
                missingOrInvalidTarget = candidates.projectorShadowMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.PROJECTOR_GOBO_ATLAS,
                eligible = candidates.projectorGoboAtlasEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = candidates.projectorGoboAtlasMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.WATER_REFRACTION,
                eligible = candidates.waterRefractionEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = candidates.waterRefractionMissingTarget,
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
                pass = OffscreenPassKind.WATER_PLANAR_REFLECTION,
                eligible = candidates.waterPlanarReflectionEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = candidates.waterPlanarReflectionMissingTarget,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.SCENE_DEPTH,
                eligible = candidates.sceneDepthEligible,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = candidates.sceneDepthMissingTarget,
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
 * Per-frame action for Filament half-resolution god rays, separating budget deferral (which
 * detaches the half-res composite while keeping the heavier direct full-res fallback suppressed)
 * from feature disable or hardware-unsupported fallback.
 */
internal enum class FilamentGodRaysFrameAction {
    EXECUTE_HALF_RES,
    DEFER_SUPPRESS_DIRECT_FALLBACK,
    DISABLE_AND_RELEASE_TARGET,
}

internal fun resolveFilamentGodRaysFrameAction(
    runHalfResGodRays: Boolean,
    executeGodRaysInPlan: Boolean,
): FilamentGodRaysFrameAction = when {
    !runHalfResGodRays -> FilamentGodRaysFrameAction.DISABLE_AND_RELEASE_TARGET
    executeGodRaysInPlan -> FilamentGodRaysFrameAction.EXECUTE_HALF_RES
    else -> FilamentGodRaysFrameAction.DEFER_SUPPRESS_DIRECT_FALLBACK
}

/** A deferred pass may retain the previous reflection only for the same mirror. */
internal fun canReuseDeferredPlanarMirror(
    hasValidTarget: Boolean,
    renderedMirrorLocalId: Long?,
    visibleMirrorLocalId: Long,
): Boolean = hasValidTarget && renderedMirrorLocalId == visibleMirrorLocalId
