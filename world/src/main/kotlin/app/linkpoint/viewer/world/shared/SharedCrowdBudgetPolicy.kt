package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy

/**
 * Resolved crowd ceilings, reserved world-geometry quota, and world Animesh screen-size culling
 * flag shared across Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 */
data class CrowdBudgetResolution(
    val maxNonImpostorAvatars: Int,
    val maxActiveWorldAnimesh: Int,
    val minWorldGeometryShare: Float,
    val cullWorldAnimeshByScreenSize: Boolean,
)

/**
 * Combines static [RenderTierPolicy] hardware ceilings with live [AdaptiveFrameGovernor.BudgetSnapshot]
 * scaling into a single deterministic crowd & world-geometry budget without mutating user preferences.
 */
object SharedCrowdBudgetPolicy {
    fun resolve(
        tierPolicy: RenderTierPolicy,
        budget: AdaptiveFrameGovernor.BudgetSnapshot,
    ): CrowdBudgetResolution = CrowdBudgetResolution(
        maxNonImpostorAvatars = tierPolicy.resolveEffectiveMaxNonImpostorAvatars(
            scale = budget.crowdCapScale,
            ceiling = budget.maxNonImpostorAvatarsCeiling,
        ),
        maxActiveWorldAnimesh = tierPolicy.resolveEffectiveMaxActiveWorldAnimesh(
            scale = budget.crowdCapScale,
            ceiling = budget.maxActiveWorldAnimeshCeiling,
        ),
        minWorldGeometryShare = tierPolicy.resolveEffectiveMinWorldGeometryShare(
            floorShare = budget.minWorldGeometryShareFloor,
        ),
        cullWorldAnimeshByScreenSize = tierPolicy.tier == DeviceTier.CONSTRAINED ||
            budget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
    )
}
