package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.RenderSettingBounds

/**
 * Resolved crowd ceilings, reserved world-geometry quota, and world Animesh screen-size culling
 * flag shared across Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 */
data class CrowdBudgetResolution(
    val maxNonImpostorAvatars: Int,
    val maxActiveWorldAnimesh: Int,
    val minWorldGeometryShare: Float,
    val cullWorldAnimeshByScreenSize: Boolean,
    val exemptMaxAvatarComplexity: Int = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
    val maxMorphedRemoteAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
    val avatarMorphMaxDistanceMeters: Float = RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
) {
    fun allowsAvatarVertexMorphAtDistance(
        distanceMeters: Float,
        isSelf: Boolean = false,
        currentlyMorphed: Boolean = false,
        hysteresisMeters: Float = RenderTierPolicy.DEFAULT_AVATAR_MORPH_DISTANCE_HYSTERESIS_METERS,
    ): Boolean = RenderTierPolicy.allowsAvatarVertexMorphAtDistance(
        distanceMeters = distanceMeters,
        isSelf = isSelf,
        currentlyMorphed = currentlyMorphed,
        maxDistanceMeters = avatarMorphMaxDistanceMeters,
        hysteresisMeters = hysteresisMeters,
    )
}

/**
 * Combines static [RenderTierPolicy] hardware ceilings with live [AdaptiveFrameGovernor.BudgetSnapshot]
 * scaling into a single deterministic crowd & world-geometry budget without mutating user preferences.
 */
object SharedCrowdBudgetPolicy {
    fun resolve(
        tierPolicy: RenderTierPolicy,
        budget: AdaptiveFrameGovernor.BudgetSnapshot,
        userMaxNonImpostorAvatars: Int = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
    ): CrowdBudgetResolution {
        val tierEffectiveMaxNonImpostors = tierPolicy.resolveEffectiveMaxNonImpostorAvatars(
            scale = budget.crowdCapScale,
            ceiling = budget.maxNonImpostorAvatarsCeiling,
        )
        val clampedUserCap = RenderSettingBounds.clampMaxNonImpostorAvatars(userMaxNonImpostorAvatars)
        val effectiveMaxNonImpostors = when (clampedUserCap) {
            RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> tierEffectiveMaxNonImpostors

            RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> if (tierPolicy.tier == DeviceTier.CONSTRAINED) {
                tierEffectiveMaxNonImpostors
            } else {
                RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS
            }

            else -> minOf(clampedUserCap, tierEffectiveMaxNonImpostors)
        }
        return CrowdBudgetResolution(
            maxNonImpostorAvatars = effectiveMaxNonImpostors,
            maxActiveWorldAnimesh = tierPolicy.resolveEffectiveMaxActiveWorldAnimesh(
                scale = budget.worldAnimeshCapScale,
                ceiling = budget.maxActiveWorldAnimeshCeiling,
            ),
            minWorldGeometryShare = tierPolicy.resolveEffectiveMinWorldGeometryShare(
                floorShare = budget.minWorldGeometryShareFloor,
                degradationPriority = budget.degradationPriority,
            ),
            cullWorldAnimeshByScreenSize = tierPolicy.tier == DeviceTier.CONSTRAINED ||
                budget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            exemptMaxAvatarComplexity = tierPolicy.resolveEffectiveExemptMaxAvatarComplexity(
                scale = budget.avatarComplexityScale,
                ceiling = budget.exemptMaxAvatarComplexityCeiling,
            ),
            maxMorphedRemoteAvatars = tierPolicy.resolveEffectiveMaxMorphedRemoteAvatars(
                scale = budget.crowdCapScale,
                ceiling = budget.maxMorphedRemoteAvatarsCeiling,
            ),
            avatarMorphMaxDistanceMeters = tierPolicy.resolveEffectiveAvatarMorphMaxDistanceMeters(
                ceilingMeters = budget.avatarMorphMaxDistanceCeilingMeters,
            ),
        )
    }
}
