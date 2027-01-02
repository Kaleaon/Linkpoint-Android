package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveFrameGovernorPriorityModeTest {

    @Test
    fun `PROTECT_AVATARS in BALANCED keeps avatar scales at 1_0 while trimming world scales more aggressively`() {
        val balancedDefault = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectAvatars = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )

        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, protectAvatars.degradationPriority)
        assertEquals(1.0f, protectAvatars.avatarComplexityScale, 1e-6f)
        assertEquals(1.0f, protectAvatars.crowdCapScale, 1e-6f)
        assertEquals(0.60f, protectAvatars.worldAnimeshCapScale, 1e-6f)
        assertEquals(1.0f, protectAvatars.avatarLodScaleMultiplier, 1e-6f)
        assertEquals(1.0f, protectAvatars.avatarDrawDistanceScale, 1e-6f)
        assertTrue(
            "PROTECT_AVATARS must reduce worldAnimeshCapScale more than BALANCED",
            protectAvatars.worldAnimeshCapScale < balancedDefault.worldAnimeshCapScale,
        )
        assertTrue(
            "PROTECT_AVATARS must keep avatarLodScaleMultiplier higher than BALANCED",
            protectAvatars.avatarLodScaleMultiplier > balancedDefault.avatarLodScaleMultiplier,
        )
        assertTrue(
            "PROTECT_AVATARS must keep avatarDrawDistanceScale higher than BALANCED",
            protectAvatars.avatarDrawDistanceScale > balancedDefault.avatarDrawDistanceScale,
        )
        assertTrue(
            "PROTECT_AVATARS must reduce drawDistanceScale more than BALANCED",
            protectAvatars.drawDistanceScale < balancedDefault.drawDistanceScale,
        )
        assertTrue(
            "PROTECT_AVATARS must reduce drawnObjectsScale more than BALANCED",
            protectAvatars.drawnObjectsScale < balancedDefault.drawnObjectsScale,
        )
        assertTrue(
            "PROTECT_AVATARS must reduce lodScaleMultiplier more than BALANCED",
            protectAvatars.lodScaleMultiplier < balancedDefault.lodScaleMultiplier,
        )
    }

    @Test
    fun `PROTECT_WORLD in BALANCED preserves world draw distance and LOD while trimming avatars more aggressively`() {
        val balancedDefault = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )

        assertEquals(GovernorDegradationPriority.PROTECT_WORLD, protectWorld.degradationPriority)
        assertTrue(
            "PROTECT_WORLD must keep drawDistanceScale higher than BALANCED",
            protectWorld.drawDistanceScale > balancedDefault.drawDistanceScale,
        )
        assertTrue(
            "PROTECT_WORLD must keep lodScaleMultiplier higher than BALANCED",
            protectWorld.lodScaleMultiplier > balancedDefault.lodScaleMultiplier,
        )
        assertTrue(
            "PROTECT_WORLD must keep drawnObjectsScale higher than BALANCED",
            protectWorld.drawnObjectsScale > balancedDefault.drawnObjectsScale,
        )
        assertTrue(
            "PROTECT_WORLD must reduce avatarComplexityScale more than BALANCED",
            protectWorld.avatarComplexityScale < balancedDefault.avatarComplexityScale,
        )
        assertTrue(
            "PROTECT_WORLD must reduce crowdCapScale more than BALANCED",
            protectWorld.crowdCapScale < balancedDefault.crowdCapScale,
        )
        assertEquals(1.0f, protectWorld.worldAnimeshCapScale, 1e-6f)
        assertEquals(0.75f, balancedDefault.worldAnimeshCapScale, 1e-6f)
        assertTrue(
            "PROTECT_WORLD must keep worldAnimeshCapScale higher than BALANCED",
            protectWorld.worldAnimeshCapScale > balancedDefault.worldAnimeshCapScale,
        )
        assertTrue(
            "PROTECT_WORLD must reduce avatarLodScaleMultiplier more than BALANCED",
            protectWorld.avatarLodScaleMultiplier < balancedDefault.avatarLodScaleMultiplier,
        )
        assertEquals(0.65f, protectWorld.avatarDrawDistanceScale, 1e-6f)
        assertTrue(
            "PROTECT_WORLD must reduce avatarDrawDistanceScale more than BALANCED",
            protectWorld.avatarDrawDistanceScale < balancedDefault.avatarDrawDistanceScale,
        )
        assertEquals(0, protectWorld.sunCascadeReduction)
        assertTrue(protectWorld.allowWaterRefraction)
        assertEquals(0.75f, protectWorld.localLightScale, 1e-6f)
        assertEquals(1152, protectWorld.maxParticles)

        // Elevated thermal pressure or CONSTRAINED tier disables PROTECT_WORLD BALANCED relaxations.
        val elevatedProtectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        val constrainedProtectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        for (restricted in listOf(elevatedProtectWorld, constrainedProtectWorld)) {
            assertEquals(1, restricted.sunCascadeReduction)
            assertFalse(restricted.allowWaterRefraction)
            assertEquals(0.5f, restricted.localLightScale, 1e-6f)
            assertEquals(768, restricted.maxParticles)
        }
    }

    @Test
    fun `FULL tier keeps all scales at 1_0 regardless of priority mode`() {
        for (priority in GovernorDegradationPriority.entries) {
            val fullSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.FULL,
                deviceTier = DeviceTier.HIGH_END,
                degradationPriority = priority,
            )
            assertEquals(priority, fullSnap.degradationPriority)
            assertEquals(1.0f, fullSnap.drawDistanceScale, 1e-6f)
            assertEquals(1.0f, fullSnap.avatarDrawDistanceScale, 1e-6f)
            assertEquals(1.0f, fullSnap.drawnObjectsScale, 1e-6f)
            assertEquals(1.0f, fullSnap.lodScaleMultiplier, 1e-6f)
            assertEquals(1.0f, fullSnap.avatarLodScaleMultiplier, 1e-6f)
            assertEquals(1.0f, fullSnap.avatarComplexityScale, 1e-6f)
            assertEquals(1.0f, fullSnap.crowdCapScale, 1e-6f)
            assertEquals(1.0f, fullSnap.worldAnimeshCapScale, 1e-6f)
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
                fullSnap.maxActiveWorldAnimeshCeiling,
            )
        }
    }

    @Test
    fun `CONSERVE tier respects priority trade-offs while still reducing budgets`() {
        val balancedConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectAvatarsConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val protectWorldConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )

        assertTrue(protectAvatarsConserve.avatarComplexityScale > balancedConserve.avatarComplexityScale)
        assertTrue(protectAvatarsConserve.avatarLodScaleMultiplier > balancedConserve.avatarLodScaleMultiplier)
        assertEquals(0.85f, protectAvatarsConserve.avatarDrawDistanceScale, 1e-6f)
        assertEquals(0.60f, balancedConserve.avatarDrawDistanceScale, 1e-6f)
        assertEquals(0.48f, protectWorldConserve.avatarDrawDistanceScale, 1e-6f)
        assertTrue(protectAvatarsConserve.avatarDrawDistanceScale > balancedConserve.avatarDrawDistanceScale)
        assertTrue(protectAvatarsConserve.drawDistanceScale < balancedConserve.drawDistanceScale)
        assertTrue(protectAvatarsConserve.drawnObjectsScale < balancedConserve.drawnObjectsScale)
        assertTrue(protectAvatarsConserve.lodScaleMultiplier < balancedConserve.lodScaleMultiplier)

        assertTrue(protectWorldConserve.drawDistanceScale > balancedConserve.drawDistanceScale)
        assertTrue(protectWorldConserve.drawnObjectsScale > balancedConserve.drawnObjectsScale)
        assertTrue(protectWorldConserve.lodScaleMultiplier > balancedConserve.lodScaleMultiplier)
        assertTrue(protectWorldConserve.avatarComplexityScale < balancedConserve.avatarComplexityScale)
        assertTrue(protectWorldConserve.crowdCapScale < balancedConserve.crowdCapScale)
        assertEquals(0.75f, protectWorldConserve.worldAnimeshCapScale, 1e-6f)
        assertEquals(0.50f, balancedConserve.worldAnimeshCapScale, 1e-6f)
        assertEquals(0.40f, protectAvatarsConserve.worldAnimeshCapScale, 1e-6f)
        assertTrue(protectWorldConserve.worldAnimeshCapScale > balancedConserve.worldAnimeshCapScale)
        assertTrue(balancedConserve.worldAnimeshCapScale > protectAvatarsConserve.worldAnimeshCapScale)
        assertTrue(protectWorldConserve.avatarLodScaleMultiplier < balancedConserve.avatarLodScaleMultiplier)
        assertTrue(protectWorldConserve.avatarDrawDistanceScale < balancedConserve.avatarDrawDistanceScale)
    }

    @Test
    fun `updateDegradationPriority updates live snapshot immediately without altering active tier`() {
        val governor = AdaptiveFrameGovernor(
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val elevated = governor.recordFrameTimeNanos(
            frameDurationNanos = 16_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, elevated.tier)
        assertTrue(elevated.avatarComplexityScale < 1.0f)
        assertTrue(elevated.avatarLodScaleMultiplier < 1.0f)

        val updated = governor.updateDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, updated.tier)
        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, updated.degradationPriority)
        assertEquals(1.0f, updated.avatarComplexityScale, 1e-6f)
        assertEquals(1.0f, updated.crowdCapScale, 1e-6f)
        assertEquals(1.0f, updated.avatarLodScaleMultiplier, 1e-6f)
        assertEquals(1.0f, updated.avatarDrawDistanceScale, 1e-6f)
        assertTrue(updated.lodScaleMultiplier < elevated.lodScaleMultiplier)
        assertTrue(updated.drawDistanceScale < elevated.drawDistanceScale)
        assertEquals(updated, governor.currentSnapshot)

        val protectWorld = governor.updateDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, protectWorld.tier)
        assertTrue(protectWorld.avatarLodScaleMultiplier < elevated.avatarLodScaleMultiplier)
        assertTrue(protectWorld.avatarDrawDistanceScale < elevated.avatarDrawDistanceScale)
        assertTrue(protectWorld.lodScaleMultiplier > elevated.lodScaleMultiplier)
        assertTrue(protectWorld.drawDistanceScale > elevated.drawDistanceScale)
        assertEquals(protectWorld, governor.currentSnapshot)
    }

    @Test
    fun `hard guardrails remain enforced across all degradation priority modes`() {
        for (priority in GovernorDegradationPriority.entries) {
            // Battery Saver forces CONSERVE immediately.
            val batteryGov = AdaptiveFrameGovernor(
                deviceTier = DeviceTier.HIGH_END,
                degradationPriority = priority,
            )
            val batterySnap = batteryGov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = true,
                thermalPressure = ThermalPressure.NONE,
            )
            assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, batterySnap.tier)

            // ThermalPressure.THROTTLING forces CONSERVE immediately.
            val thermalGov = AdaptiveFrameGovernor(
                deviceTier = DeviceTier.HIGH_END,
                degradationPriority = priority,
            )
            val thermalSnap = thermalGov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.THROTTLING,
            )
            assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, thermalSnap.tier)

            // ThermalPressure.ELEVATED caps at BALANCED.
            val elevatedGov = AdaptiveFrameGovernor(
                deviceTier = DeviceTier.HIGH_END,
                degradationPriority = priority,
            )
            val elevatedSnap = elevatedGov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )
            assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, elevatedSnap.tier)

            // DeviceTier.CONSTRAINED starts and caps at BALANCED.
            val constrainedGov = AdaptiveFrameGovernor(
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = priority,
            )
            assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, constrainedGov.currentSnapshot.tier)
            var snap = constrainedGov.currentSnapshot
            repeat(200) {
                snap = constrainedGov.recordFrameTimeNanos(
                    frameDurationNanos = 6_000_000L,
                    targetFps = 60f,
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                )
            }
            assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, snap.tier)
        }
    }

    @Test
    fun `frame-time CONSERVE with PROTECT_AVATARS clears safetyConserveActive, preserves avatar secondary maps, and raises avatar ceilings`() {
        val protectAvatarsGov = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 2,
            stepUpThresholdFrames = 4,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        var protectAvatarsSnap = protectAvatarsGov.currentSnapshot
        repeat(20) {
            protectAvatarsSnap = protectAvatarsGov.recordFrameTimeNanos(
                frameDurationNanos = 45_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
        }
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, protectAvatarsSnap.tier)
        assertFalse(protectAvatarsSnap.safetyConserveActive)
        assertFalse(protectAvatarsSnap.allowSecondaryMaterialMaps)
        assertTrue(protectAvatarsSnap.allowAvatarSecondaryMaterialMaps)

        val balancedSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectWorldSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )

        assertFalse(balancedSnap.safetyConserveActive)
        assertFalse(balancedSnap.allowSecondaryMaterialMaps)
        assertFalse(balancedSnap.allowAvatarSecondaryMaterialMaps)
        assertFalse(protectWorldSnap.safetyConserveActive)
        assertTrue(protectWorldSnap.allowSecondaryMaterialMaps)
        assertFalse(protectWorldSnap.allowAvatarSecondaryMaterialMaps)

        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
            protectAvatarsSnap.maxNonImpostorAvatarsCeiling,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY,
            protectAvatarsSnap.exemptMaxAvatarComplexityCeiling,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_MORPHED_REMOTE_AVATARS,
            protectAvatarsSnap.maxMorphedRemoteAvatarsCeiling,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS,
            protectAvatarsSnap.avatarMorphMaxDistanceCeilingMeters,
            1e-4f,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_AVATAR_LOD_FACTOR,
            protectAvatarsSnap.maxAvatarLodFactorCeiling,
            1e-4f,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_ATTACHMENTS_PER_AVATAR,
            protectAvatarsSnap.maxAttachmentsPerAvatarCeiling,
        )

        for (other in listOf(balancedSnap, protectWorldSnap)) {
            assertTrue(protectAvatarsSnap.maxNonImpostorAvatarsCeiling > other.maxNonImpostorAvatarsCeiling)
            assertTrue(protectAvatarsSnap.exemptMaxAvatarComplexityCeiling > other.exemptMaxAvatarComplexityCeiling)
            assertTrue(protectAvatarsSnap.maxMorphedRemoteAvatarsCeiling > other.maxMorphedRemoteAvatarsCeiling)
            assertTrue(protectAvatarsSnap.avatarMorphMaxDistanceCeilingMeters > other.avatarMorphMaxDistanceCeilingMeters)
            assertTrue(protectAvatarsSnap.maxAvatarLodFactorCeiling > other.maxAvatarLodFactorCeiling)
            assertTrue(protectAvatarsSnap.maxAttachmentsPerAvatarCeiling > other.maxAttachmentsPerAvatarCeiling)
        }

        // DeviceTier.CONSTRAINED never relaxes CONSERVE ceilings or avatar secondary maps under PROTECT_AVATARS.
        val constrainedProtectAvatarsConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertFalse(constrainedProtectAvatarsConserve.allowSecondaryMaterialMaps)
        assertFalse(constrainedProtectAvatarsConserve.allowAvatarSecondaryMaterialMaps)
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
            constrainedProtectAvatarsConserve.maxNonImpostorAvatarsCeiling,
        )
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR,
            constrainedProtectAvatarsConserve.maxAvatarLodFactorCeiling,
            1e-4f,
        )
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR,
            constrainedProtectAvatarsConserve.maxAttachmentsPerAvatarCeiling,
        )
    }

    @Test
    fun `frame-time CONSERVE with PROTECT_WORLD preserves world secondary maps and raises world ceilings`() {
        for (deviceTier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val protectWorldGov = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 2,
                stepUpThresholdFrames = 4,
                deviceTier = deviceTier,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            )
            var protectWorldSnap = protectWorldGov.currentSnapshot
            repeat(20) {
                protectWorldSnap = protectWorldGov.recordFrameTimeNanos(
                    frameDurationNanos = 45_000_000L,
                    targetFps = 60f,
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                )
            }
            val balancedSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = deviceTier,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            )

            assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, protectWorldSnap.tier)
            assertFalse(protectWorldSnap.safetyConserveActive)
            assertTrue(protectWorldSnap.allowSecondaryMaterialMaps)
            assertFalse(protectWorldSnap.allowAvatarSecondaryMaterialMaps)
            assertFalse(protectWorldSnap.allowWaterRefraction)
            assertFalse(protectWorldSnap.allowSpotShadows)
            assertEquals(1, protectWorldSnap.sunCascadeReduction)
            assertEquals(0.50f, protectWorldSnap.localLightScale, 1e-6f)
            assertEquals(768, protectWorldSnap.maxParticles)
            assertEquals(2, protectWorldSnap.particleStepDivisor)
            assertEquals(
                RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                protectWorldSnap.maxActiveWorldAnimeshCeiling,
            )
            assertEquals(
                RenderTierPolicy.PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE,
                protectWorldSnap.minWorldGeometryShareFloor,
                1e-6f,
            )

            assertTrue(protectWorldSnap.maxActiveWorldAnimeshCeiling > balancedSnap.maxActiveWorldAnimeshCeiling)
            assertTrue(protectWorldSnap.minWorldGeometryShareFloor > balancedSnap.minWorldGeometryShareFloor)
            assertTrue(protectWorldSnap.localLightScale > balancedSnap.localLightScale)
            assertTrue(protectWorldSnap.maxParticles > balancedSnap.maxParticles)
            assertTrue(protectWorldSnap.sunCascadeReduction < balancedSnap.sunCascadeReduction)
        }

        // DeviceTier.CONSTRAINED never relaxes CONSERVE world ceilings or secondary maps under PROTECT_WORLD.
        val constrainedProtectWorldConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        assertFalse(constrainedProtectWorldConserve.allowSecondaryMaterialMaps)
        assertFalse(constrainedProtectWorldConserve.allowAvatarSecondaryMaterialMaps)
        assertFalse(constrainedProtectWorldConserve.allowWaterRefraction)
        assertEquals(2, constrainedProtectWorldConserve.sunCascadeReduction)
        assertEquals(0.25f, constrainedProtectWorldConserve.localLightScale, 1e-6f)
        assertEquals(384, constrainedProtectWorldConserve.maxParticles)
        assertEquals(3, constrainedProtectWorldConserve.particleStepDivisor)
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            constrainedProtectWorldConserve.maxActiveWorldAnimeshCeiling,
        )
        assertEquals(
            RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
            constrainedProtectWorldConserve.minWorldGeometryShareFloor,
            1e-6f,
        )
    }

    @Test
    fun `Battery Saver and ThermalPressure THROTTLING set safetyConserveActive and enforce identical CONSERVE ceilings across all priorities`() {
        for (priority in GovernorDegradationPriority.entries) {
            val batteryGov = AdaptiveFrameGovernor(
                deviceTier = DeviceTier.HIGH_END,
                degradationPriority = priority,
            )
            val batterySnap = batteryGov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = true,
                thermalPressure = ThermalPressure.NONE,
            )
            val thermalGov = AdaptiveFrameGovernor(
                deviceTier = DeviceTier.HIGH_END,
                degradationPriority = priority,
            )
            val thermalSnap = thermalGov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.THROTTLING,
            )

            // Switching priority at runtime while Battery Saver is active must keep safety conserve enforced.
            val batteryAfterAvatarSwitch = batteryGov.updateDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
            val batteryAfterWorldSwitch = batteryGov.updateDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)

            for (snap in listOf(batterySnap, thermalSnap, batteryAfterAvatarSwitch, batteryAfterWorldSwitch)) {
                assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, snap.tier)
                assertTrue(snap.safetyConserveActive)
                assertFalse(snap.allowSecondaryMaterialMaps)
                assertFalse(snap.allowAvatarSecondaryMaterialMaps)
                assertFalse(snap.allowWaterRefraction)
                assertEquals(2, snap.sunCascadeReduction)
                assertEquals(0.25f, snap.localLightScale, 1e-6f)
                assertEquals(384, snap.maxParticles)
                assertEquals(3, snap.particleStepDivisor)
                assertEquals(RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS, snap.maxNonImpostorAvatarsCeiling)
                assertEquals(RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH, snap.maxActiveWorldAnimeshCeiling)
                assertEquals(RenderTierPolicy.CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY, snap.exemptMaxAvatarComplexityCeiling)
                assertEquals(RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS, snap.maxMorphedRemoteAvatarsCeiling)
                assertEquals(
                    RenderTierPolicy.CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS,
                    snap.avatarMorphMaxDistanceCeilingMeters,
                    1e-4f,
                )
                assertEquals(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR, snap.maxAvatarLodFactorCeiling, 1e-4f)
                assertEquals(RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR, snap.maxAttachmentsPerAvatarCeiling)
            }
            assertEquals(
                RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
                batteryAfterWorldSwitch.minWorldGeometryShareFloor,
                1e-6f,
            )
        }
    }

    @Test
    fun `frame-time CONSERVE with PROTECT_WORLD raises maxActiveWorldAnimeshCeiling on STANDARD while CONSTRAINED and safety conserve enforce strict ceiling`() {
        val protectWorldGov = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 2,
            stepUpThresholdFrames = 4,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        var protectWorldSnap = protectWorldGov.currentSnapshot
        repeat(20) {
            protectWorldSnap = protectWorldGov.recordFrameTimeNanos(
                frameDurationNanos = 45_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
        }
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, protectWorldSnap.tier)
        assertFalse(protectWorldSnap.safetyConserveActive)
        assertEquals(0.75f, protectWorldSnap.worldAnimeshCapScale, 1e-6f)
        assertEquals(
            RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            protectWorldSnap.maxActiveWorldAnimeshCeiling,
        )

        val balancedSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectAvatarsSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals(RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH, balancedSnap.maxActiveWorldAnimeshCeiling)
        assertEquals(RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH, protectAvatarsSnap.maxActiveWorldAnimeshCeiling)
        assertTrue(protectWorldSnap.maxActiveWorldAnimeshCeiling > balancedSnap.maxActiveWorldAnimeshCeiling)

        // DeviceTier.CONSTRAINED never relaxes CONSERVE maxActiveWorldAnimeshCeiling under PROTECT_WORLD.
        val constrainedProtectWorldConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        assertFalse(constrainedProtectWorldConserve.safetyConserveActive)
        assertEquals(0.75f, constrainedProtectWorldConserve.worldAnimeshCapScale, 1e-6f)
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            constrainedProtectWorldConserve.maxActiveWorldAnimeshCeiling,
        )

        // Battery Saver and ThermalPressure.THROTTLING enforce strict CONSERVE ceiling even after switching to PROTECT_WORLD.
        val batteryGov = AdaptiveFrameGovernor(
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        batteryGov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.NONE,
        )
        val batteryProtectWorld = batteryGov.updateDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
        assertTrue(batteryProtectWorld.safetyConserveActive)
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            batteryProtectWorld.maxActiveWorldAnimeshCeiling,
        )

        val thermalProtectWorld = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertTrue(thermalProtectWorld.safetyConserveActive)
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            thermalProtectWorld.maxActiveWorldAnimeshCeiling,
        )
    }
}
