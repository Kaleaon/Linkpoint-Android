package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.viewer.world.gles.isGlesClearcoatSheenAllowed
import app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
    fun `effectiveAvatarLodFactor is highest in PROTECT_AVATARS and lowest in PROTECT_WORLD while honoring safety ceilings`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)

        // BALANCED tier: PROTECT_AVATARS > BALANCED > PROTECT_WORLD for both explicit and match-world avatar LOD.
        val balancedProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val balancedDefault = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val balancedProtectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )

        val resolvedBalancedAvatars = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectAvatars,
            worldLodFactor = 2.0f,
            userAvatarLodFactor = RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD,
        )
        val resolvedBalancedDefault = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedDefault,
            worldLodFactor = 2.0f,
            userAvatarLodFactor = RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD,
        )
        val resolvedBalancedWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectWorld,
            worldLodFactor = 2.0f,
            userAvatarLodFactor = RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD,
        )
        assertEquals(2.0f, resolvedBalancedAvatars.effectiveAvatarLodFactor, 1e-4f)
        assertEquals(2.0f * 0.84f, resolvedBalancedDefault.effectiveAvatarLodFactor, 1e-4f)
        assertEquals(2.0f * 0.72f, resolvedBalancedWorld.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(resolvedBalancedAvatars.effectiveAvatarLodFactor > resolvedBalancedDefault.effectiveAvatarLodFactor)
        assertTrue(resolvedBalancedDefault.effectiveAvatarLodFactor > resolvedBalancedWorld.effectiveAvatarLodFactor)

        // CONSERVE tier: PROTECT_AVATARS > BALANCED > PROTECT_WORLD when below CONSERVE ceiling.
        val conserveProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val conserveDefault = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val conserveProtectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )

        val resolvedConserveAvatars = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = conserveProtectAvatars,
            worldLodFactor = 1.0f,
            userAvatarLodFactor = 1.0f,
        )
        val resolvedConserveDefault = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = conserveDefault,
            worldLodFactor = 1.0f,
            userAvatarLodFactor = 1.0f,
        )
        val resolvedConserveWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = conserveProtectWorld,
            worldLodFactor = 1.0f,
            userAvatarLodFactor = 1.0f,
        )
        assertEquals(0.85f, resolvedConserveAvatars.effectiveAvatarLodFactor, 1e-4f)
        assertEquals(0.68f, resolvedConserveDefault.effectiveAvatarLodFactor, 1e-4f)
        assertEquals(0.58f, resolvedConserveWorld.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(resolvedConserveAvatars.effectiveAvatarLodFactor > resolvedConserveDefault.effectiveAvatarLodFactor)
        assertTrue(resolvedConserveDefault.effectiveAvatarLodFactor > resolvedConserveWorld.effectiveAvatarLodFactor)

        // PROTECT_AVATARS still honors CONSTRAINED, Battery Saver, thermal, and CONSERVE ceilings.
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val constrainedResolved = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = constrainedProtectAvatars,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
        )
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_AVATAR_LOD_FACTOR, constrainedResolved.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(constrainedResolved.lodClampedBySafetyCeiling)

        val batterySaverResolved = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectAvatars,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
            batterySaverEnabled = true,
        )
        assertEquals(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR, batterySaverResolved.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(batterySaverResolved.lodClampedBySafetyCeiling)

        val thermalResolved = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectAvatars,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
            thermalProtectionActive = true,
        )
        assertEquals(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR, thermalResolved.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(thermalResolved.lodClampedBySafetyCeiling)

        val safetyConserveProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        val conserveCeilingResolved = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = safetyConserveProtectAvatars,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
        )
        assertEquals(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR, conserveCeilingResolved.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(conserveCeilingResolved.lodClampedBySafetyCeiling)
    }

    @Test
    fun `PROTECT_AVATARS under frame-time CONSERVE preserves High and Ultra LOD, attachments above 12, and avatar secondary maps while shedding world maps`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val frameConserveProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val frameConserveBalanced = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val safetyConserveProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            batterySaverEnabled = true,
        )

        // 1. High (2.0f) and Ultra (3.0f) LOD remain differentiated strictly above 1.25f, while 4.0f clamps to 3.0f.
        val highProtect = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = frameConserveProtectAvatars,
            worldLodFactor = 2.0f,
            userAvatarLodFactor = 2.0f,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            userMaxAttachmentsPerAvatar = 20,
        )
        val ultraProtect = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = frameConserveProtectAvatars,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            userMaxAttachmentsPerAvatar = 32,
        )
        val maxProtect = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = frameConserveProtectAvatars,
            worldLodFactor = 4.0f,
            userAvatarLodFactor = 4.0f,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            userMaxAttachmentsPerAvatar = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
        )
        assertEquals(2.0f * 0.85f, highProtect.effectiveAvatarLodFactor, 1e-4f)
        assertEquals(3.0f * 0.85f, ultraProtect.effectiveAvatarLodFactor, 1e-4f)
        assertEquals(RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_AVATAR_LOD_FACTOR, maxProtect.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(highProtect.effectiveAvatarLodFactor > RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR)
        assertTrue(ultraProtect.effectiveAvatarLodFactor > highProtect.effectiveAvatarLodFactor)
        assertFalse(highProtect.lodClampedBySafetyCeiling)
        assertFalse(ultraProtect.lodClampedBySafetyCeiling)
        assertTrue(maxProtect.lodClampedBySafetyCeiling)

        // 2. Attachments above 12 are allowed under PROTECT_AVATARS frame-time CONSERVE up to PROTECT_AVATARS ceiling (24).
        assertEquals(20, highProtect.maxAttachmentsPerAvatar)
        assertFalse(highProtect.attachmentsClampedBySafetyCeiling)
        assertEquals(RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_ATTACHMENTS_PER_AVATAR, ultraProtect.maxAttachmentsPerAvatar)
        assertTrue(ultraProtect.maxAttachmentsPerAvatar > RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR)
        assertTrue(ultraProtect.attachmentsClampedBySafetyCeiling)
        assertEquals(RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_ATTACHMENTS_PER_AVATAR, maxProtect.maxAttachmentsPerAvatar)

        // 3. Avatar secondary maps & extended PBR passes stay enabled while world prims shed secondary maps.
        assertTrue(ultraProtect.avatarSecondaryMapsAllowed)
        assertTrue(ultraProtect.avatarPbrExtendedPassesAllowed)
        assertFalse(ultraProtect.secondaryMapsClampedBySafetyCeiling)

        val avatarSecondary = SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
            tierPolicy = standardPolicy,
            budget = frameConserveProtectAvatars,
            avatarQuality = ultraProtect,
            isAvatarAttachment = true,
            baseTargetDimension = 1024,
            distanceMeters = 5f,
        )
        val worldSecondary = SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
            tierPolicy = standardPolicy,
            budget = frameConserveProtectAvatars,
            avatarQuality = ultraProtect,
            isAvatarAttachment = false,
            baseTargetDimension = 1024,
            distanceMeters = 5f,
        )
        assertTrue(avatarSecondary.allowSecondaryMaps)
        assertTrue(avatarSecondary.targetMaxDimension > 0)
        assertFalse(worldSecondary.allowSecondaryMaps)
        assertEquals(0, worldSecondary.targetMaxDimension)

        // 4. Predictive preload policy keeps worldSecondaryMapsAllowed=false and avatarSecondaryMapsAllowed=true.
        val preloadPolicy = SharedPredictivePreloadCoordinator.buildPolicy(
            scene = SceneStore(),
            tierPolicy = standardPolicy,
            budget = frameConserveProtectAvatars,
            avatarQuality = ultraProtect,
            worldPbrEnabled = true,
            renderFriendsOnly = false,
            friendAvatarIds = emptySet(),
            isAvatarJellyDolled = { false },
        )
        assertFalse(preloadPolicy.worldSecondaryMapsAllowed)
        assertTrue(preloadPolicy.avatarSecondaryMapsAllowed)

        // 5. BALANCED frame-time CONSERVE and hardware safety CONSERVE still clamp to strict 1.25f / 12 / no secondary maps.
        val balancedResolved = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = frameConserveBalanced,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            userMaxAttachmentsPerAvatar = 32,
        )
        val safetyResolved = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = safetyConserveProtectAvatars,
            worldLodFactor = 3.0f,
            userAvatarLodFactor = 3.0f,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            userMaxAttachmentsPerAvatar = 32,
        )
        for (strict in listOf(balancedResolved, safetyResolved)) {
            assertEquals(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR, strict.effectiveAvatarLodFactor, 1e-4f)
            assertEquals(RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR, strict.maxAttachmentsPerAvatar)
            assertFalse(strict.avatarSecondaryMapsAllowed)
            assertFalse(strict.avatarPbrExtendedPassesAllowed)
            assertTrue(strict.lodClampedBySafetyCeiling)
            assertTrue(strict.attachmentsClampedBySafetyCeiling)
            assertTrue(strict.secondaryMapsClampedBySafetyCeiling)
        }
        val safetyPreloadPolicy = SharedPredictivePreloadCoordinator.buildPolicy(
            scene = SceneStore(),
            tierPolicy = standardPolicy,
            budget = safetyConserveProtectAvatars,
            avatarQuality = safetyResolved,
            worldPbrEnabled = true,
            renderFriendsOnly = false,
            friendAvatarIds = emptySet(),
            isAvatarJellyDolled = { false },
        )
        assertFalse(safetyPreloadPolicy.worldSecondaryMapsAllowed)
        assertFalse(safetyPreloadPolicy.avatarSecondaryMapsAllowed)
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
        assertTrue(offMode.avatarSecondaryMapsAllowed)
        assertFalse(offMode.avatarPbrExtendedPassesAllowed)
        assertFalse(offMode.secondaryMapsClampedBySafetyCeiling)

        // Safety ceilings still disable legacy secondary maps when avatar PBR mode is OFF.
        val offWithBatterySaver = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = true,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.OFF,
            batterySaverEnabled = true,
        )
        assertFalse(offWithBatterySaver.avatarPbrEnabled)
        assertFalse(offWithBatterySaver.avatarSecondaryMapsAllowed)
        assertFalse(offWithBatterySaver.avatarPbrExtendedPassesAllowed)
        assertTrue(offWithBatterySaver.secondaryMapsClampedBySafetyCeiling)

        val baseColorOnly = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = false,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
        )
        assertTrue(baseColorOnly.avatarPbrEnabled)
        assertFalse(baseColorOnly.avatarSecondaryMapsAllowed)
        assertFalse(baseColorOnly.avatarPbrExtendedPassesAllowed)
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

        // Battery Saver disables avatar secondary maps and extended PBR passes even in FULL mode.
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
        assertFalse(fullWithBatterySaver.avatarPbrExtendedPassesAllowed)
        assertTrue(fullWithBatterySaver.secondaryMapsClampedBySafetyCeiling)
    }

    @Test
    fun `pbrAutoDisabledForVulkan forces avatar PBR off across all modes while preserving legacy secondary maps`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val fullBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot

        for (mode in AvatarPbrMaterialsMode.entries) {
            val resolved = SharedAvatarQualityPolicy.resolve(
                tierPolicy = standardPolicy,
                budget = fullBudget,
                worldLodFactor = 1.5f,
                worldPbrMaterialsEnabled = true,
                userAvatarPbrMaterialsMode = mode,
                pbrAutoDisabledForVulkan = true,
            )
            assertFalse("Expected avatarPbrEnabled=false for $mode on Vulkan < 1.2", resolved.avatarPbrEnabled)
            assertFalse("Expected avatarPbrExtendedPassesAllowed=false for $mode on Vulkan < 1.2", resolved.avatarPbrExtendedPassesAllowed)
            val expectedSecondaryMaps = mode != AvatarPbrMaterialsMode.BASE_COLOR_ONLY
            assertEquals("Unexpected avatarSecondaryMapsAllowed for $mode on Vulkan < 1.2", expectedSecondaryMaps, resolved.avatarSecondaryMapsAllowed)
        }
    }

    @Test
    fun `BASE_COLOR_ONLY disables Filament extended PBR passes and GLES clearcoat sheen without affecting world prims or non-PBR BoM skin`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val fullBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot

        val fullMode = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = true,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
        )
        val baseColorOnly = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = fullBudget,
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = true,
            userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
        )
        assertTrue(fullMode.avatarPbrExtendedPassesAllowed)
        assertFalse(baseColorOnly.avatarPbrExtendedPassesAllowed)

        val richPbr = ResolvedPbr(
            baseColor = floatArrayOf(0.8f, 0.6f, 0.5f, 1.0f),
            metallic = 0.25f,
            roughness = 0.35f,
            emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = true,
            textures = emptyMap(),
            transforms = emptyMap(),
            clearcoatFactor = 0.8f,
            clearcoatRoughnessFactor = 0.2f,
            sheenColorFactor = floatArrayOf(0.9f, 0.4f, 0.2f),
            sheenRoughnessFactor = 0.5f,
            anisotropyStrength = 0.6f,
            anisotropyRotation = 0.4f,
            transmissionFactor = 0.7f,
            thicknessFactor = 0.5f,
            iridescenceFactor = 0.65f,
            diffuseTransmissionFactor = 0.45f,
            diffuseTransmissionColorFactor = floatArrayOf(0.9f, 0.5f, 0.4f),
            dispersion = 0.3f,
        )

        // 1. Filament refraction shader selection downgrades to standard lit when extended passes are disallowed.
        val opaqueAlpha: ResolvedFaceAlpha = AlphaResolver.resolve(
            faceAlpha = 1f,
            isInvisibleTexture = false,
            isBom = false,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
        )
        val fullRefractShader = WorldRenderOptimization.selectFilamentFaceShader(
            resolvedAlpha = opaqueAlpha,
            fullbright = false,
            allowLitRefraction = fullMode.avatarPbrExtendedPassesAllowed,
            transmissionFactor = richPbr.transmissionFactor,
            thicknessFactor = richPbr.thicknessFactor,
        )
        val downgradedRefractShader = WorldRenderOptimization.selectFilamentFaceShader(
            resolvedAlpha = opaqueAlpha,
            fullbright = false,
            allowLitRefraction = baseColorOnly.avatarPbrExtendedPassesAllowed,
            transmissionFactor = if (baseColorOnly.avatarPbrExtendedPassesAllowed) richPbr.transmissionFactor else 0f,
            thicknessFactor = if (baseColorOnly.avatarPbrExtendedPassesAllowed) richPbr.thicknessFactor else 0f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT, fullRefractShader)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, downgradedRefractShader)

        // 2. Non-PBR BoM skin remains eligible for avatar_skin_sss, while explicit PBR faces stay on lit shaders.
        assertTrue(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.UPPER_BAKED,
                pbr = null,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.UPPER_BAKED,
                pbr = richPbr,
            ),
        )

        // 3. Filament extended PBR uniforms are stripped while base-color/metallic/roughness/emissive/doubleSided stay intact.
        val fullEffective = resolveEffectiveFacePbr(
            pbr = richPbr,
            legacyMaterial = null,
            allowExtendedPbrPasses = fullMode.avatarPbrExtendedPassesAllowed,
        )
        val strippedEffective = resolveEffectiveFacePbr(
            pbr = richPbr,
            legacyMaterial = null,
            allowExtendedPbrPasses = baseColorOnly.avatarPbrExtendedPassesAllowed,
        )
        assertEquals(0.25f, strippedEffective.metallic, 1e-4f)
        assertEquals(0.35f, strippedEffective.roughness, 1e-4f)
        assertTrue(strippedEffective.doubleSided)
        assertEquals(0.8f, strippedEffective.baseColor[0], 1e-4f)
        assertEquals(0.1f, strippedEffective.emissive[0], 1e-4f)
        assertEquals(0f, strippedEffective.clearcoatFactor, 1e-4f)
        assertEquals(0f, strippedEffective.clearcoatRoughnessFactor, 1e-4f)
        assertEquals(0f, strippedEffective.sheenColorFactor[0], 1e-4f)
        assertEquals(0f, strippedEffective.sheenRoughnessFactor, 1e-4f)
        assertEquals(0f, strippedEffective.anisotropyStrength, 1e-4f)
        assertEquals(0f, strippedEffective.transmissionFactor, 1e-4f)
        assertEquals(0f, strippedEffective.thicknessFactor, 1e-4f)
        assertEquals(0f, strippedEffective.iridescenceFactor, 1e-4f)
        assertEquals(0.45f, fullEffective.diffuseTransmissionFactor, 1e-4f)
        assertEquals(0f, strippedEffective.diffuseTransmissionFactor, 1e-4f)
        assertEquals(0f, strippedEffective.dispersion, 1e-4f)
        assertNotEquals(fullEffective.clearcoatFactor, strippedEffective.clearcoatFactor)

        // 4. OpenGL ES clearcoat and sheen fields are zeroed for BASE_COLOR_ONLY avatar attachments,
        //    while world prims retain them.
        val worldGles = resolveGlesFaceMaterial(
            pbr = richPbr,
            legacyMaterial = null,
            isJelly = false,
            allowClearcoatSheen = isGlesClearcoatSheenAllowed(deviceTier = DeviceTier.STANDARD),
        )
        val avatarGles = resolveGlesFaceMaterial(
            pbr = richPbr,
            legacyMaterial = null,
            isJelly = false,
            allowClearcoatSheen = isGlesClearcoatSheenAllowed(deviceTier = DeviceTier.STANDARD) && baseColorOnly.avatarPbrExtendedPassesAllowed,
        )
        assertEquals(0.8f, worldGles.clearcoatFactor, 1e-4f)
        assertEquals(0.9f, worldGles.sheenColorR, 1e-4f)
        assertEquals(0f, avatarGles.clearcoatFactor, 1e-4f)
        assertEquals(0f, avatarGles.clearcoatRoughnessFactor, 1e-4f)
        assertEquals(0f, avatarGles.sheenColorR, 1e-4f)
        assertEquals(0f, avatarGles.sheenColorG, 1e-4f)
        assertEquals(0f, avatarGles.sheenColorB, 1e-4f)
        assertEquals(0f, avatarGles.sheenRoughnessFactor, 1e-4f)
        assertEquals(0.25f, avatarGles.metallic, 1e-4f)
        assertEquals(0.35f, avatarGles.roughness, 1e-4f)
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
    fun `effectiveAvatarDrawDistanceMeters is largest in PROTECT_AVATARS and smallest in PROTECT_WORLD while honoring floors and RLVa`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)

        val balancedProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val balancedDefault = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val balancedProtectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )

        // 1. MATCH_WORLD in BALANCED (128m unscaled world draw distance)
        val matchBalancedAvatars = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectAvatars,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        ).effectiveAvatarDrawDistanceMeters!!
        val matchBalancedDefault = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedDefault,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        ).effectiveAvatarDrawDistanceMeters!!
        val matchBalancedWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectWorld,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(128f, matchBalancedAvatars, 1e-4f)
        assertEquals(128f * 0.80f, matchBalancedDefault, 1e-4f)
        assertEquals(128f * 0.65f, matchBalancedWorld, 1e-4f)
        assertTrue(matchBalancedAvatars > matchBalancedDefault)
        assertTrue(matchBalancedDefault > matchBalancedWorld)

        // 2. Explicit avatar draw distance (96m) in BALANCED
        val explicitBalancedAvatars = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectAvatars,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 96f,
        ).effectiveAvatarDrawDistanceMeters!!
        val explicitBalancedDefault = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedDefault,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 96f,
        ).effectiveAvatarDrawDistanceMeters!!
        val explicitBalancedWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectWorld,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 96f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(96f, explicitBalancedAvatars, 1e-4f)
        assertEquals(96f * 0.80f, explicitBalancedDefault, 1e-4f)
        assertEquals(96f * 0.65f, explicitBalancedWorld, 1e-4f)
        assertTrue(explicitBalancedAvatars > explicitBalancedDefault)
        assertTrue(explicitBalancedDefault > explicitBalancedWorld)

        // 3. Explicit user avatar draw distance below 64m (32m) is not raised to the 64m MATCH_WORLD floor.
        val explicitLowAvatars = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectAvatars,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 32f,
        ).effectiveAvatarDrawDistanceMeters!!
        val explicitLowWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = balancedProtectWorld,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 32f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(32f, explicitLowAvatars, 1e-4f)
        assertEquals(32f * 0.65f, explicitLowWorld, 1e-4f)

        // 4. CONSERVE tier: MATCH_WORLD respects 64m floor while ordering PROTECT_AVATARS > BALANCED > PROTECT_WORLD.
        val conserveProtectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val conserveDefault = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val conserveProtectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        val matchConserveAvatars = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = conserveProtectAvatars,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        ).effectiveAvatarDrawDistanceMeters!!
        val matchConserveDefault = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = conserveDefault,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        ).effectiveAvatarDrawDistanceMeters!!
        val matchConserveWorld = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = conserveProtectWorld,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(128f * 0.85f, matchConserveAvatars, 1e-4f)
        assertEquals(128f * 0.60f, matchConserveDefault, 1e-4f)
        assertEquals(WorldRenderOptimization.MIN_EFFECTIVE_DRAW_DISTANCE_FLOOR_METERS, matchConserveWorld, 1e-4f)
        assertTrue(matchConserveAvatars > matchConserveDefault)
        assertTrue(matchConserveDefault > matchConserveWorld)

        // 5. RLVa limit strictly overrides PROTECT_AVATARS in both BALANCED and CONSERVE.
        val rlvaConserveAvatars = SharedAvatarQualityPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = conserveProtectAvatars,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            rlvaMaxAvatarDistanceMeters = 18f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(18f, rlvaConserveAvatars, 1e-4f)
    }

    @Test
    fun `CONSTRAINED caps explicit avatar draw distance at 64m before budget scaling while preserving lower values and RLVa`() {
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedCap = DeviceTierDefaults.CONSTRAINED.drawDistanceMeters
        val fullBudget = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.FULL,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val balancedBudget = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val conserveBudget = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )

        // 1. Explicit avatar draw distance above 64m is capped at 64m in FULL, and scaled from 64m in BALANCED/CONSERVE.
        val aboveCapFull = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = fullBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 200f,
        ).effectiveAvatarDrawDistanceMeters!!
        val aboveCapBalanced = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = balancedBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 128f,
        ).effectiveAvatarDrawDistanceMeters!!
        val aboveCapConserve = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = conserveBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 128f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(constrainedCap, aboveCapFull, 1e-4f)
        assertEquals(constrainedCap * 0.80f, aboveCapBalanced, 1e-4f)
        assertEquals(constrainedCap * 0.60f, aboveCapConserve, 1e-4f)

        // Frustum far plane stays bounded at <= 64m on CONSTRAINED.
        val effectiveWorldDraw = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
            userDrawDistanceMeters = 128f,
            drawDistanceScale = fullBudget.drawDistanceScale,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val frustumFar = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
            effectiveWorldDrawDistanceMeters = effectiveWorldDraw,
            effectiveAvatarDrawDistanceMeters = aboveCapFull,
        )
        assertEquals(constrainedCap, frustumFar, 1e-4f)

        // 2. World draw distance below 64m still clamps explicit avatar draw distance tighter than 64m.
        val tighterWorldFull = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = fullBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 48f,
            userAvatarDrawDistanceMeters = 96f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(48f, tighterWorldFull, 1e-4f)

        // 3. Explicit avatar draw distance below 64m (32m) is preserved (not raised to 64m) and scaled normally.
        val belowCapFull = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = fullBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 32f,
        ).effectiveAvatarDrawDistanceMeters!!
        val belowCapBalanced = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = balancedBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 32f,
        ).effectiveAvatarDrawDistanceMeters!!
        val belowCapConserve = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = conserveBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 32f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(32f, belowCapFull, 1e-4f)
        assertEquals(32f * 0.80f, belowCapBalanced, 1e-4f)
        assertEquals(32f * 0.60f, belowCapConserve, 1e-4f)

        // 4. Budget scaling on low explicit avatar draw distance still respects MIN_AVATAR_DRAW_DISTANCE_METERS (16m).
        val floorConserve = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = conserveBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 20f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(RenderSettingBounds.MIN_AVATAR_DRAW_DISTANCE_METERS, floorConserve, 1e-4f)

        // 5. Tighter RLVa limit still overrides the 64m cap; looser RLVa limit does not raise above 64m.
        val tighterRlva = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = fullBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 128f,
            rlvaMaxAvatarDistanceMeters = 20f,
        ).effectiveAvatarDrawDistanceMeters!!
        val looserRlva = SharedAvatarQualityPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = fullBudget,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 128f,
            rlvaMaxAvatarDistanceMeters = 80f,
        ).effectiveAvatarDrawDistanceMeters!!
        assertEquals(20f, tighterRlva, 1e-4f)
        assertEquals(constrainedCap, looserRlva, 1e-4f)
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

    @Test
    fun `DeviceTier CONSTRAINED disables avatar PBR across all modes`() {
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedBudget = AdaptiveFrameGovernor(deviceTier = DeviceTier.CONSTRAINED).currentSnapshot

        for (mode in AvatarPbrMaterialsMode.entries) {
            val resolved = SharedAvatarQualityPolicy.resolve(
                tierPolicy = constrainedPolicy,
                budget = constrainedBudget,
                worldLodFactor = GraphicsPreset.ULTRA.lodFactor,
                worldPbrMaterialsEnabled = true,
                userAvatarPbrMaterialsMode = mode,
                pbrAutoDisabledForVulkan = false,
            )
            assertFalse("Expected avatarPbrEnabled=false on CONSTRAINED for $mode", resolved.avatarPbrEnabled)
            assertFalse("Expected avatarPbrExtendedPassesAllowed=false on CONSTRAINED for $mode", resolved.avatarPbrExtendedPassesAllowed)
        }
    }
}
