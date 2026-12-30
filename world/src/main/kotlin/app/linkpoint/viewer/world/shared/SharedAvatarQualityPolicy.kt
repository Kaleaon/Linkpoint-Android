package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.effectiveWorldLodFactor

/**
 * Resolved avatar-scoped quality settings shared identically across Filament (`WorldRenderer`)
 * and OpenGL ES (`GlesWorldRenderer`).
 */
data class AvatarQualityResolution(
    /** Effective LOD factor for avatar body attachment meshes (`>= 0.25f`). */
    val effectiveAvatarLodFactor: Float,
    /** Whether glTF 2.0 PBR materials are resolved for avatar body attachments. */
    val avatarPbrEnabled: Boolean,
    /** Whether secondary material maps (normal, MR/spec, occlusion, emissive, extensions) are allowed on avatar attachments. */
    val avatarSecondaryMapsAllowed: Boolean,
    /**
     * Whether extended glTF 2.0 PBR passes (refraction, diffuse-transmission subsurface, clearcoat,
     * sheen, anisotropy, iridescence, dispersion) are allowed on avatar body attachments.
     * True only when both [avatarPbrEnabled] and [avatarSecondaryMapsAllowed] are true.
     */
    val avatarPbrExtendedPassesAllowed: Boolean = avatarPbrEnabled && avatarSecondaryMapsAllowed,
    /**
     * Effective remote-avatar culling distance in meters, or `null` when matching world draw
     * distance with no tighter RLVa limit. Never applied to the local self avatar or isolated IDs.
     */
    val effectiveAvatarDrawDistanceMeters: Float?,
    /**
     * Maximum number of rendered body attachments per remote avatar
     * ([RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR] when uncapped).
     */
    val maxAttachmentsPerAvatar: Int,
    /** True when hardware tier, governor CONSERVE, thermal protection, or Battery Saver clamped avatar LOD. */
    val lodClampedBySafetyCeiling: Boolean = false,
    /** True when hardware tier, governor CONSERVE, thermal protection, or Battery Saver disabled avatar secondary maps. */
    val secondaryMapsClampedBySafetyCeiling: Boolean = false,
    /** True when hardware tier, governor CONSERVE, thermal protection, or Battery Saver tightened attachment cap. */
    val attachmentsClampedBySafetyCeiling: Boolean = false,
)

/**
 * Combines user avatar preferences with static [RenderTierPolicy] ceilings, live
 * [AdaptiveFrameGovernor.BudgetSnapshot] scaling, Battery Saver / thermal protection, and RLVa
 * restrictions into one deterministic policy shared by Filament and OpenGL ES without mutating
 * persisted user preferences.
 */
object SharedAvatarQualityPolicy {
    fun resolve(
        tierPolicy: RenderTierPolicy,
        budget: AdaptiveFrameGovernor.BudgetSnapshot,
        worldLodFactor: Float,
        userAvatarLodFactor: Float = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR,
        worldPbrMaterialsEnabled: Boolean = true,
        userAvatarPbrMaterialsMode: AvatarPbrMaterialsMode = AvatarPbrMaterialsMode.DEFAULT,
        worldDrawDistanceMeters: Float = RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS,
        userAvatarDrawDistanceMeters: Float = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS,
        rlvaMaxAvatarDistanceMeters: Float? = null,
        userMaxAttachmentsPerAvatar: Int = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
        batterySaverEnabled: Boolean = false,
        thermalProtectionActive: Boolean = false,
        pbrAutoDisabledForVulkan: Boolean = false,
    ): AvatarQualityResolution {
        val safetyConserveActive =
            budget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE ||
                batterySaverEnabled ||
                thermalProtectionActive

        // 1. Effective avatar LOD factor (independent of world LOD, clamped by tier & thermal/memory ceilings).
        val clampedUserLod = RenderSettingBounds.clampAvatarLodFactor(userAvatarLodFactor)
        val requestedAvatarLod = if (clampedUserLod <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
            RenderSettingBounds.clampLodFactor(worldLodFactor)
        } else {
            clampedUserLod
        }
        val scaledAvatarLod = effectiveWorldLodFactor(requestedAvatarLod, budget.avatarLodScaleMultiplier)
        val baseLodCeiling = tierPolicy.resolveEffectiveMaxAvatarLodFactor(budget.maxAvatarLodFactorCeiling)
        val effectiveLodCeiling = if (safetyConserveActive) {
            minOf(baseLodCeiling, RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR)
        } else {
            baseLodCeiling
        }
        val effectiveAvatarLodFactor = scaledAvatarLod.coerceAtMost(effectiveLodCeiling).coerceAtLeast(0.25f)
        val lodClampedBySafetyCeiling = scaledAvatarLod > effectiveLodCeiling + 1e-4f

        // 2. Avatar PBR & secondary material maps (independent of world prims & terrain).
        val avatarPbrEnabled = if (pbrAutoDisabledForVulkan) {
            false
        } else {
            when (userAvatarPbrMaterialsMode) {
                AvatarPbrMaterialsMode.MATCH_WORLD -> worldPbrMaterialsEnabled
                AvatarPbrMaterialsMode.FULL -> true
                AvatarPbrMaterialsMode.BASE_COLOR_ONLY -> true
                AvatarPbrMaterialsMode.OFF -> false
            }
        }
        val userWantsAvatarSecondaryMaps = when (userAvatarPbrMaterialsMode) {
            AvatarPbrMaterialsMode.MATCH_WORLD -> true
            AvatarPbrMaterialsMode.FULL -> true
            AvatarPbrMaterialsMode.BASE_COLOR_ONLY -> false
            AvatarPbrMaterialsMode.OFF -> true
        }
        val safetyAllowsSecondaryMaps =
            tierPolicy.allowSecondaryMaterialMaps &&
                budget.allowSecondaryMaterialMaps &&
                !safetyConserveActive
        val avatarSecondaryMapsAllowed = userWantsAvatarSecondaryMaps && safetyAllowsSecondaryMaps
        val secondaryMapsClampedBySafetyCeiling = userWantsAvatarSecondaryMaps && !safetyAllowsSecondaryMaps
        val avatarPbrExtendedPassesAllowed = avatarPbrEnabled && avatarSecondaryMapsAllowed

        // 3. Effective remote avatar draw distance (scaled independently by governor
        //    avatarDrawDistanceScale from unscaled world/user limits & intersected with RLVa).
        val clampedWorldDraw = if (worldDrawDistanceMeters.isFinite() && worldDrawDistanceMeters > 0f) {
            worldDrawDistanceMeters
        } else {
            RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS
        }
        val safeAvatarDrawScale = if (budget.avatarDrawDistanceScale.isNaN()) {
            1.0f
        } else {
            budget.avatarDrawDistanceScale.coerceIn(0.1f, 1.0f)
        }
        val safeWorldDrawScale = if (budget.drawDistanceScale.isNaN()) {
            1.0f
        } else {
            budget.drawDistanceScale.coerceIn(0.1f, 1.0f)
        }
        val clampedUserAvatarDraw = RenderSettingBounds.clampAvatarDrawDistance(userAvatarDrawDistanceMeters)
        val userAvatarDrawLimit = if (clampedUserAvatarDraw > RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
            val requestedAvatarDraw = minOf(clampedUserAvatarDraw, clampedWorldDraw)
            if (safeAvatarDrawScale >= 0.999f) {
                requestedAvatarDraw
            } else {
                requestedAvatarDraw * safeAvatarDrawScale
            }
        } else if (safeAvatarDrawScale < 0.999f || safeWorldDrawScale < 0.999f) {
            if (safeAvatarDrawScale >= 0.999f) {
                clampedWorldDraw
            } else {
                val floor = minOf(clampedWorldDraw, WorldRenderOptimization.MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS)
                (clampedWorldDraw * safeAvatarDrawScale).coerceAtLeast(floor)
            }
        } else {
            null
        }
        val rlvaLimit = rlvaMaxAvatarDistanceMeters?.takeIf { it.isFinite() && it >= 0f }
        val effectiveAvatarDrawDistanceMeters = when {
            userAvatarDrawLimit != null && rlvaLimit != null -> minOf(userAvatarDrawLimit, rlvaLimit)
            userAvatarDrawLimit != null -> userAvatarDrawLimit
            else -> rlvaLimit
        }

        // 4. Effective per-avatar attachment cap on remote avatars (clamped by tier & conserve ceiling).
        val attachmentCeiling = if (safetyConserveActive) {
            minOf(budget.maxAttachmentsPerAvatarCeiling, RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR)
        } else {
            budget.maxAttachmentsPerAvatarCeiling
        }
        val tierEffectiveMaxAttachments = tierPolicy.resolveEffectiveMaxAttachmentsPerAvatar(
            scale = budget.crowdCapScale,
            ceiling = attachmentCeiling,
        )
        val clampedUserAttachments = RenderSettingBounds.clampMaxAttachmentsPerAvatar(userMaxAttachmentsPerAvatar)
        val effectiveMaxAttachments = when (clampedUserAttachments) {
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED,
            -> tierEffectiveMaxAttachments

            else -> minOf(clampedUserAttachments, tierEffectiveMaxAttachments)
        }
        val attachmentsClampedBySafetyCeiling = when (clampedUserAttachments) {
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> false

            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED ->
                tierEffectiveMaxAttachments < RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR

            else -> effectiveMaxAttachments < clampedUserAttachments
        }

        return AvatarQualityResolution(
            effectiveAvatarLodFactor = effectiveAvatarLodFactor,
            avatarPbrEnabled = avatarPbrEnabled,
            avatarSecondaryMapsAllowed = avatarSecondaryMapsAllowed,
            avatarPbrExtendedPassesAllowed = avatarPbrExtendedPassesAllowed,
            effectiveAvatarDrawDistanceMeters = effectiveAvatarDrawDistanceMeters,
            maxAttachmentsPerAvatar = effectiveMaxAttachments,
            lodClampedBySafetyCeiling = lodClampedBySafetyCeiling,
            secondaryMapsClampedBySafetyCeiling = secondaryMapsClampedBySafetyCeiling,
            attachmentsClampedBySafetyCeiling = attachmentsClampedBySafetyCeiling,
        )
    }

    /**
     * Resolves the effective far plane for frustum culling or projected world labels so remote
     * avatars within [effectiveAvatarDrawDistanceMeters] are not clipped when the governor shrinks
     * [worldDrawDistanceMeters] below the avatar draw distance.
     */
    fun resolveCullFarPlaneMeters(
        worldDrawDistanceMeters: Float,
        effectiveAvatarDrawDistanceMeters: Float?,
        marginMeters: Float = 0f,
    ): Float {
        val safeWorld = if (worldDrawDistanceMeters.isFinite() && worldDrawDistanceMeters > 0f) {
            worldDrawDistanceMeters
        } else {
            RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS
        }
        val validAvatar = effectiveAvatarDrawDistanceMeters?.takeIf { it.isFinite() && it >= 0f }
        val base = if (validAvatar != null) maxOf(safeWorld, validAvatar) else safeWorld
        val safeMargin = if (marginMeters.isFinite() && marginMeters > 0f) marginMeters else 0f
        return base + safeMargin
    }

    /**
     * Resolves secondary material map eligibility and target dimension for either a world prim
     * (`isAvatarAttachment = false`) or an avatar body attachment (`isAvatarAttachment = true`),
     * delegating to [SharedSecondaryMaterialMapPolicy.resolve] and applying [avatarQuality] gating.
     */
    fun resolveSecondaryMaterialMaps(
        tierPolicy: RenderTierPolicy,
        budget: AdaptiveFrameGovernor.BudgetSnapshot,
        avatarQuality: AvatarQualityResolution,
        isAvatarAttachment: Boolean,
        baseTargetDimension: Int,
        distanceMeters: Float,
        currentlyBound: Boolean = false,
        hysteresisMeters: Float = RenderTierPolicy.DEFAULT_SECONDARY_MAP_DISTANCE_HYSTERESIS_METERS,
        minDimension: Int = RenderTierPolicy.MIN_SECONDARY_MAP_DIMENSION,
    ): SecondaryMaterialMapResolution {
        if (isAvatarAttachment && !avatarQuality.avatarSecondaryMapsAllowed) {
            return SecondaryMaterialMapResolution(allowSecondaryMaps = false, targetMaxDimension = 0)
        }
        return SharedSecondaryMaterialMapPolicy.resolve(
            tierPolicy = tierPolicy,
            budget = budget,
            baseTargetDimension = baseTargetDimension,
            distanceMeters = distanceMeters,
            currentlyBound = currentlyBound,
            hysteresisMeters = hysteresisMeters,
            minDimension = minDimension,
        )
    }
}
