package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.RenderSettingBounds

/**
 * Resolved avatar-scoped rendering quality and resource budget shared across Filament
 * (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 */
data class AvatarQualityResolution(
    val effectiveAvatarLodFactor: Float,
    val avatarPbrEnabled: Boolean,
    val allowAvatarSecondaryMaps: Boolean,
    val effectiveAvatarDrawDistanceMeters: Float?,
    val effectiveMaxAttachmentsPerAvatar: Int,
    val clampedBySafetyCeiling: Boolean,
)

/**
 * Resolves avatar-scoped quality settings (`avatarLodFactor`, `avatarPbrMaterialsMode`,
 * `avatarDrawDistanceMeters`, `maxAttachmentsPerAvatar`) against global world settings,
 * RLVa avatar distance restrictions, static [RenderTierPolicy] ceilings, and dynamic
 * [AdaptiveFrameGovernor.BudgetSnapshot] shedding.
 */
object SharedAvatarQualityPolicy {
    fun resolve(
        worldLodFactor: Float,
        worldPbrMaterialsEnabled: Boolean,
        worldDrawDistanceMeters: Float,
        avatarLodFactorOverride: Float,
        avatarPbrMaterialsMode: AvatarPbrMaterialsMode,
        avatarDrawDistanceOverrideMeters: Float,
        userMaxAttachmentsPerAvatar: Int,
        rlvaMaxAvatarDistanceMeters: Float?,
        tierPolicy: RenderTierPolicy,
        budget: AdaptiveFrameGovernor.BudgetSnapshot,
    ): AvatarQualityResolution {
        val safeWorldLod = RenderSettingBounds.clampLodFactor(worldLodFactor)
        val clampedAvatarLodSetting = RenderSettingBounds.clampAvatarLodFactor(avatarLodFactorOverride)
        val requestedAvatarLod = if (clampedAvatarLodSetting == RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
            safeWorldLod
        } else {
            clampedAvatarLodSetting
        }
        val scaledAvatarLod = (requestedAvatarLod * budget.lodScaleMultiplier).coerceAtLeast(0.25f)
        val lodCeiling = tierPolicy.resolveEffectiveMaxAvatarLodFactor(budget.maxAvatarLodFactorCeiling)
        val effectiveAvatarLodFactor = scaledAvatarLod.coerceAtMost(lodCeiling)
        val lodClamped = requestedAvatarLod > lodCeiling + 1e-4f || scaledAvatarLod > effectiveAvatarLodFactor + 1e-4f

        val requestedPbrEnabled = when (avatarPbrMaterialsMode) {
            AvatarPbrMaterialsMode.MATCH_WORLD -> worldPbrMaterialsEnabled
            AvatarPbrMaterialsMode.FULL -> true
            AvatarPbrMaterialsMode.BASE_COLOR_ONLY -> true
            AvatarPbrMaterialsMode.OFF -> false
        }
        val requestedSecondaryMaps = when (avatarPbrMaterialsMode) {
            AvatarPbrMaterialsMode.MATCH_WORLD -> worldPbrMaterialsEnabled
            AvatarPbrMaterialsMode.FULL -> true
            AvatarPbrMaterialsMode.BASE_COLOR_ONLY -> false
            AvatarPbrMaterialsMode.OFF -> false
        }
        val safetyAllowsSecondaryMaps = tierPolicy.allowSecondaryMaterialMaps && budget.allowSecondaryMaterialMaps
        val allowAvatarSecondaryMaps = requestedSecondaryMaps && safetyAllowsSecondaryMaps
        val secondaryMapsClamped = requestedSecondaryMaps && !allowAvatarSecondaryMaps

        val clampedAvatarDrawSetting = RenderSettingBounds.clampAvatarDrawDistance(avatarDrawDistanceOverrideMeters)
        val safeWorldDraw = worldDrawDistanceMeters.coerceAtLeast(1f)
        val userAvatarDrawMeters: Float? = if (clampedAvatarDrawSetting == RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
            null
        } else {
            clampedAvatarDrawSetting.coerceAtMost(safeWorldDraw)
        }
        val validRlvaMeters = rlvaMaxAvatarDistanceMeters?.takeIf { it.isFinite() && it >= 0f }
        val effectiveAvatarDrawDistanceMeters: Float? = when {
            userAvatarDrawMeters != null && validRlvaMeters != null -> minOf(userAvatarDrawMeters, validRlvaMeters)
            userAvatarDrawMeters != null -> userAvatarDrawMeters
            validRlvaMeters != null -> validRlvaMeters
            else -> null
        }

        val clampedMaxAttachmentsSetting = RenderSettingBounds.clampMaxAttachmentsPerAvatar(userMaxAttachmentsPerAvatar)
        val tierAttachmentsCeiling = tierPolicy.resolveEffectiveMaxAttachmentsPerAvatar(
            scale = budget.crowdCapScale,
            ceiling = budget.maxAttachmentsPerAvatarCeiling,
        )
        val effectiveMaxAttachmentsPerAvatar: Int
        val attachmentsClamped: Boolean
        when (clampedMaxAttachmentsSetting) {
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> {
                effectiveMaxAttachmentsPerAvatar = tierAttachmentsCeiling
                attachmentsClamped = false
            }

            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> {
                effectiveMaxAttachmentsPerAvatar = tierAttachmentsCeiling
                attachmentsClamped = tierAttachmentsCeiling != RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR
            }

            else -> {
                effectiveMaxAttachmentsPerAvatar = minOf(clampedMaxAttachmentsSetting, tierAttachmentsCeiling)
                attachmentsClamped = clampedMaxAttachmentsSetting > effectiveMaxAttachmentsPerAvatar
            }
        }

        return AvatarQualityResolution(
            effectiveAvatarLodFactor = effectiveAvatarLodFactor,
            avatarPbrEnabled = requestedPbrEnabled,
            allowAvatarSecondaryMaps = allowAvatarSecondaryMaps,
            effectiveAvatarDrawDistanceMeters = effectiveAvatarDrawDistanceMeters,
            effectiveMaxAttachmentsPerAvatar = effectiveMaxAttachmentsPerAvatar,
            clampedBySafetyCeiling = lodClamped || secondaryMapsClamped || attachmentsClamped,
        )
    }
}
