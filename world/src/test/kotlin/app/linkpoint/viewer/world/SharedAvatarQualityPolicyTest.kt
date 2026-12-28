package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedAvatarQualityPolicyTest {
    @Test
    fun `avatar LOD decouples from world LOD and respects match-world and safety ceilings`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val fullBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot

        val matchWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 2.25f,
            userAvatarLodFactor = RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD,
        )
        assertEquals(2.25f, matchWorld.effectiveAvatarLodFactor, 1e-4f)
        assertFalse(matchWorld.lodClampedBySafetyCeiling)

        val decoupledLower = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 0.75f,
        )
        assertEquals(0.75f, decoupledLower.effectiveAvatarLodFactor, 1e-4f)
        assertFalse(decoupledLower.lodClampedBySafetyCeiling)

        // CONSTRAINED clamps high user avatar LOD to 1.5x.
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.CONSTRAINED).currentSnapshot
        val constrainedClamped = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = constrainedBudget,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.5f,
        )
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_AVATAR_LOD_FACTOR, constrainedClamped.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(constrainedClamped.lodClampedBySafetyCeiling)

        // Thermal protection / Battery Saver / CONSERVE clamps avatar LOD to 1.25x.
        val thermalClamped = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
            thermalProtectionActive = true,
        )
        assertEquals(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR, thermalClamped.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(thermalClamped.lodClampedBySafetyCeiling)
    }

    @Test
    fun `avatar PBR mode decouples from world PBR and gates secondary maps without affecting world prims`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val fullBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot

        val offMode = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = true,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.OFF,
        )
        assertFalse(offMode.avatarPbrEnabled)
        assertFalse(offMode.avatarSecondaryMapsAllowed)

        val baseColorOnly = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = false,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
        )
        assertTrue(baseColorOnly.avatarPbrEnabled)
        assertFalse(baseColorOnly.avatarSecondaryMapsAllowed)
        assertFalse(baseColorOnly.secondaryMapsClampedBySafetyCeiling)

        // World prims still get secondary maps while avatar attachments do not.
        val worldSecondary = SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            avatarQuality = baseColorOnly,
            isAvatarAttachment = false,
            baseTargetDimension = 1024,
            distanceMeters = 5f,
        )
        assertTrue(worldSecondary.allowSecondaryMaps)
        val avatarSecondary = SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            avatarQuality = baseColorOnly,
            isAvatarAttachment = true,
            baseTargetDimension = 1024,
            distanceMeters = 5f,
        )
        assertFalse(avatarSecondary.allowSecondaryMaps)
        assertEquals(0, avatarSecondary.targetMaxDimension)

        // Battery Saver disables avatar secondary maps even in FULL mode and flags safety ceiling.
        val fullWithBatterySaver = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = true,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            batterySaverEnabled = true,
        )
        assertTrue(fullWithBatterySaver.avatarPbrEnabled)
        assertFalse(fullWithBatterySaver.avatarSecondaryMapsAllowed)
        assertTrue(fullWithBatterySaver.secondaryMapsClampedBySafetyCeiling)
    }

    @Test
    fun `avatar draw distance clamps to world draw distance and intersects with RLVa`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val fullBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot

        val matchWorldNoRlva = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            rlvaMaxAvatarDistanceMeters = null,
        )
        assertNull(matchWorldNoRlva.effectiveAvatarDrawDistanceMeters)

        val clampedToWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 96f,
            userAvatarDrawDistanceMeters = 200f,
            rlvaMaxAvatarDistanceMeters = null,
        )
        assertEquals(96f, clampedToWorld.effectiveAvatarDrawDistanceMeters!!, 1e-4f)

        val intersectedWithRlva = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 64f,
            rlvaMaxAvatarDistanceMeters = 20f,
        )
        assertEquals(20f, intersectedWithRlva.effectiveAvatarDrawDistanceMeters!!, 1e-4f)

        val userTighterThanRlva = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 32f,
            rlvaMaxAvatarDistanceMeters = 50f,
        )
        assertEquals(32f, userTighterThanRlva.effectiveAvatarDrawDistanceMeters!!, 1e-4f)
    }

    @Test
    fun `maxAttachmentsPerAvatar enforces AUTO, UNLIMITED, explicit caps, and CONSTRAINED or CONSERVE ceilings`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val fullBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot

        val autoStandard = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            userMaxAttachmentsPerAvatar = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
        )
        assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR, autoStandard.maxAttachmentsPerAvatar)
        assertFalse(autoStandard.attachmentsClampedBySafetyCeiling)

        val explicitStandard = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            userMaxAttachmentsPerAvatar = 18,
        )
        assertEquals(18, explicitStandard.maxAttachmentsPerAvatar)
        assertFalse(explicitStandard.attachmentsClampedBySafetyCeiling)

        // CONSTRAINED clamps user cap of 32 down to 16 (or scaled under BALANCED).
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.CONSTRAINED).currentSnapshot
        val constrainedExplicit = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = constrainedBudget,
            worldLodFactor = 1.0f,
            userMaxAttachmentsPerAvatar = 32,
        )
        assertTrue(constrainedExplicit.maxAttachmentsPerAvatar <= RenderTierPolicy.CONSTRAINED_MAX_ATTACHMENTS_PER_AVATAR)
        assertTrue(constrainedExplicit.attachmentsClampedBySafetyCeiling)

        // CONSERVE / thermal protection on STANDARD clamps user cap of 32 down to 12.
        val thermalExplicit = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            userMaxAttachmentsPerAvatar = 32,
            thermalProtectionActive = true,
        )
        assertEquals(RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR, thermalExplicit.maxAttachmentsPerAvatar)
        assertTrue(thermalExplicit.attachmentsClampedBySafetyCeiling)
    }

    @Test
    fun `GraphicsPreset defines expected tier defaults for avatar quality budgets`() {
        val low = GraphicsPreset.LOW.toSnapshot()
        assertEquals(0.75f, low.avatarLodFactor, 1e-4f)
        assertEquals(AvatarPbrMaterialsMode.OFF, low.avatarPbrMaterialsMode)
        assertEquals(48f, low.avatarDrawDistanceMeters, 1e-4f)
        assertEquals(12, low.maxAttachmentsPerAvatar)

        val lowMid = GraphicsPreset.LOW_MID.toSnapshot()
        assertEquals(1.0f, lowMid.avatarLodFactor, 1e-4f)
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, lowMid.avatarPbrMaterialsMode)
        assertEquals(64f, lowMid.avatarDrawDistanceMeters, 1e-4f)
        assertEquals(20, lowMid.maxAttachmentsPerAvatar)

        val high = GraphicsPreset.HIGH.toSnapshot()
        assertEquals(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD, high.avatarLodFactor, 0f)
        assertEquals(AvatarPbrMaterialsMode.MATCH_WORLD, high.avatarPbrMaterialsMode)
        assertEquals(RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD, high.avatarDrawDistanceMeters, 0f)
        assertEquals(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO, high.maxAttachmentsPerAvatar)
    }
}
