package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedCrowdBudgetPolicyTest {
    @Test
    fun `HIGH_END and STANDARD under FULL stay unconstrained and keep world Animesh exempt from size culling`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val governor = AdaptiveFrameGovernor(deviceTier = tier)
            val snap = governor.currentSnapshot
            assertEquals(AdaptiveFrameGovernor.BudgetTier.FULL, snap.tier)
            assertEquals(1.0f, snap.crowdCapScale, 0f)

            val resolved = SharedCrowdBudgetPolicy.resolve(RenderTierPolicy.forTier(tier), snap)
            assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS, resolved.maxNonImpostorAvatars)
            assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH, resolved.maxActiveWorldAnimesh)
            assertEquals(0f, resolved.minWorldGeometryShare, 0f)
            assertFalse(resolved.cullWorldAnimeshByScreenSize)
            assertEquals(RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY, resolved.exemptMaxAvatarComplexity)

            // Stepping down to BALANCED still preserves unrestricted crowd & exempt ARC caps on STANDARD/HIGH_END.
            val balancedSnap = governor.recordFrameTimeNanos(
                frameDurationNanos = 16_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )
            assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedSnap.tier)
            val balancedResolved = SharedCrowdBudgetPolicy.resolve(RenderTierPolicy.forTier(tier), balancedSnap)
            assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS, balancedResolved.maxNonImpostorAvatars)
            assertEquals(RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY, balancedResolved.exemptMaxAvatarComplexity)
        }
    }

    @Test
    fun `CONSTRAINED starts at BALANCED and tightens further under CONSERVE`() {
        val governor = AdaptiveFrameGovernor(deviceTier = DeviceTier.CONSTRAINED)
        val policy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)

        val balancedSnap = governor.currentSnapshot
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedSnap.tier)
        val balancedResolved = SharedCrowdBudgetPolicy.resolve(policy, balancedSnap)
        assertEquals(6, balancedResolved.maxNonImpostorAvatars)
        assertEquals(5, balancedResolved.maxActiveWorldAnimesh)
        assertEquals(RenderTierPolicy.CONSTRAINED_MIN_WORLD_GEOMETRY_SHARE, balancedResolved.minWorldGeometryShare, 1e-6f)
        assertTrue(balancedResolved.cullWorldAnimeshByScreenSize)
        assertEquals(75_000, balancedResolved.exemptMaxAvatarComplexity)

        // Force CONSERVE via battery saver / thermal throttling.
        val conserveSnap = governor.recordFrameTimeNanos(
            frameDurationNanos = 16_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveSnap.tier)
        val conserveResolved = SharedCrowdBudgetPolicy.resolve(policy, conserveSnap)
        assertEquals(4, conserveResolved.maxNonImpostorAvatars)
        assertEquals(3, conserveResolved.maxActiveWorldAnimesh)
        assertEquals(RenderTierPolicy.CONSTRAINED_MIN_WORLD_GEOMETRY_SHARE, conserveResolved.minWorldGeometryShare, 1e-6f)
        assertTrue(conserveResolved.cullWorldAnimeshByScreenSize)
        assertEquals(RenderTierPolicy.MIN_CONSTRAINED_EXEMPT_MAX_AVATAR_COMPLEXITY, conserveResolved.exemptMaxAvatarComplexity)
        assertTrue(conserveResolved.maxNonImpostorAvatars < balancedResolved.maxNonImpostorAvatars)
        assertTrue(conserveResolved.maxActiveWorldAnimesh < balancedResolved.maxActiveWorldAnimesh)
        assertTrue(conserveResolved.exemptMaxAvatarComplexity < balancedResolved.exemptMaxAvatarComplexity)
    }

    @Test
    fun `STANDARD and HIGH_END stepping down to CONSERVE activate crowd caps, exempt ARC cap, world share, and Animesh size culling`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val governor = AdaptiveFrameGovernor(deviceTier = tier)
            val policy = RenderTierPolicy.forTier(tier)

            val conserveSnap = governor.recordFrameTimeNanos(
                frameDurationNanos = 16_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.THROTTLING,
            )
            assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveSnap.tier)

            val resolved = SharedCrowdBudgetPolicy.resolve(policy, conserveSnap)
            assertEquals(RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS, resolved.maxNonImpostorAvatars)
            assertEquals(RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH, resolved.maxActiveWorldAnimesh)
            assertEquals(RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE, resolved.minWorldGeometryShare, 1e-6f)
            assertTrue(resolved.cullWorldAnimeshByScreenSize)
            assertEquals(RenderTierPolicy.CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY, resolved.exemptMaxAvatarComplexity)
        }
    }

    @Test
    fun `user maxNonImpostorAvatars respects AUTO, numeric caps, UNLIMITED, and clamps against CONSTRAINED and CONSERVE ceilings`() {
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val standardGov = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD)
        val fullSnap = standardGov.currentSnapshot

        // AUTO (-1) and UNLIMITED (0) preserve unrestricted cap on STANDARD under FULL.
        assertEquals(
            RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
            SharedCrowdBudgetPolicy.resolve(
                standardPolicy,
                fullSnap,
                userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
            ).maxNonImpostorAvatars,
        )
        assertEquals(
            RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
            SharedCrowdBudgetPolicy.resolve(
                standardPolicy,
                fullSnap,
                userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED,
            ).maxNonImpostorAvatars,
        )
        // Numeric caps (1..65) apply directly on STANDARD under FULL.
        assertEquals(
            12,
            SharedCrowdBudgetPolicy.resolve(
                standardPolicy,
                fullSnap,
                userMaxNonImpostorAvatars = 12,
            ).maxNonImpostorAvatars,
        )
        assertEquals(
            RenderSettingBounds.MAX_MAX_NON_IMPOSTOR_AVATARS,
            SharedCrowdBudgetPolicy.resolve(
                standardPolicy,
                fullSnap,
                userMaxNonImpostorAvatars = 999,
            ).maxNonImpostorAvatars,
        )

        // Under CONSERVE on STANDARD and HIGH_END, AUTO and higher numeric caps clamp to the CONSERVE ceiling,
        // lower numeric caps win, and UNLIMITED stays unrestricted.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val tierPolicy = RenderTierPolicy.forTier(tier)
            val tierGov = AdaptiveFrameGovernor(deviceTier = tier)
            val conserveSnap = tierGov.recordFrameTimeNanos(
                frameDurationNanos = 16_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.THROTTLING,
            )
            assertEquals(
                RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
                SharedCrowdBudgetPolicy.resolve(
                    tierPolicy,
                    conserveSnap,
                    userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
                ).maxNonImpostorAvatars,
            )
            assertEquals(
                RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
                SharedCrowdBudgetPolicy.resolve(
                    tierPolicy,
                    conserveSnap,
                    userMaxNonImpostorAvatars = 40,
                ).maxNonImpostorAvatars,
            )
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
                SharedCrowdBudgetPolicy.resolve(
                    tierPolicy,
                    conserveSnap,
                    userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED,
                ).maxNonImpostorAvatars,
            )
            assertEquals(
                5,
                SharedCrowdBudgetPolicy.resolve(
                    tierPolicy,
                    conserveSnap,
                    userMaxNonImpostorAvatars = 5,
                ).maxNonImpostorAvatars,
            )
        }

        // On CONSTRAINED, AUTO, UNLIMITED, and higher numeric caps stay clamped to BALANCED (6) and CONSERVE (4).
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedGov = AdaptiveFrameGovernor(deviceTier = DeviceTier.CONSTRAINED)
        val constrainedBalanced = constrainedGov.currentSnapshot
        assertEquals(
            6,
            SharedCrowdBudgetPolicy.resolve(
                constrainedPolicy,
                constrainedBalanced,
                userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
            ).maxNonImpostorAvatars,
        )
        assertEquals(
            6,
            SharedCrowdBudgetPolicy.resolve(
                constrainedPolicy,
                constrainedBalanced,
                userMaxNonImpostorAvatars = 30,
            ).maxNonImpostorAvatars,
        )
        assertEquals(
            6,
            SharedCrowdBudgetPolicy.resolve(
                constrainedPolicy,
                constrainedBalanced,
                userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED,
            ).maxNonImpostorAvatars,
        )
        assertEquals(
            3,
            SharedCrowdBudgetPolicy.resolve(
                constrainedPolicy,
                constrainedBalanced,
                userMaxNonImpostorAvatars = 3,
            ).maxNonImpostorAvatars,
        )
        val constrainedConserve = constrainedGov.recordFrameTimeNanos(
            frameDurationNanos = 16_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        assertEquals(
            4,
            SharedCrowdBudgetPolicy.resolve(
                constrainedPolicy,
                constrainedConserve,
                userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
            ).maxNonImpostorAvatars,
        )
        assertEquals(
            4,
            SharedCrowdBudgetPolicy.resolve(
                constrainedPolicy,
                constrainedConserve,
                userMaxNonImpostorAvatars = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED,
            ).maxNonImpostorAvatars,
        )
        assertEquals(
            4,
            SharedCrowdBudgetPolicy.resolve(
                constrainedPolicy,
                constrainedConserve,
                userMaxNonImpostorAvatars = 20,
            ).maxNonImpostorAvatars,
        )
    }

    @Test
    fun `PROTECT_AVATARS lowers world geometry share floor to 0_15 while preserving CONSERVE and CONSTRAINED avatar safety ceilings`() {
        // STANDARD under CONSERVE + PROTECT_AVATARS lowers world share to 0.15f but keeps CONSERVE avatar ceilings.
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val standardGov = AdaptiveFrameGovernor(
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val standardConserve = standardGov.recordFrameTimeNanos(
            frameDurationNanos = 16_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, standardConserve.tier)
        val standardResolved = SharedCrowdBudgetPolicy.resolve(
            tierPolicy = standardPolicy,
            budget = standardConserve,
            userMaxNonImpostorAvatars = 40,
        )
        assertEquals(RenderTierPolicy.PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE, standardResolved.minWorldGeometryShare, 1e-6f)
        assertEquals(RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS, standardResolved.maxNonImpostorAvatars)
        assertEquals(RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS, standardResolved.maxMorphedRemoteAvatars)
        assertEquals(RenderTierPolicy.CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY, standardResolved.exemptMaxAvatarComplexity)

        // CONSTRAINED under BALANCED + PROTECT_AVATARS lowers world share to 0.15f while preserving CONSTRAINED ceilings.
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedGov = AdaptiveFrameGovernor(
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val constrainedBalanced = constrainedGov.currentSnapshot
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, constrainedBalanced.tier)
        val constrainedBalancedResolved = SharedCrowdBudgetPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = constrainedBalanced,
            userMaxNonImpostorAvatars = 30,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE,
            constrainedBalancedResolved.minWorldGeometryShare,
            1e-6f,
        )
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS, constrainedBalancedResolved.maxNonImpostorAvatars)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS, constrainedBalancedResolved.maxMorphedRemoteAvatars)
        assertEquals(RenderTierPolicy.CONSTRAINED_EXEMPT_MAX_AVATAR_COMPLEXITY, constrainedBalancedResolved.exemptMaxAvatarComplexity)

        // CONSTRAINED under CONSERVE + PROTECT_AVATARS still strictly enforces CONSERVE + CONSTRAINED ceilings.
        val constrainedConserve = constrainedGov.recordFrameTimeNanos(
            frameDurationNanos = 16_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        val constrainedConserveResolved = SharedCrowdBudgetPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = constrainedConserve,
            userMaxNonImpostorAvatars = 30,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE,
            constrainedConserveResolved.minWorldGeometryShare,
            1e-6f,
        )
        assertTrue(constrainedConserveResolved.maxNonImpostorAvatars <= RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS)
        assertTrue(constrainedConserveResolved.maxNonImpostorAvatars <= RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS)
        assertTrue(constrainedConserveResolved.maxMorphedRemoteAvatars <= RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS)
        assertTrue(constrainedConserveResolved.exemptMaxAvatarComplexity <= RenderTierPolicy.CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY)
    }

    @Test
    fun `STANDARD and HIGH_END under frame-time CONSERVE grant PROTECT_AVATARS higher crowd and morph budgets while CONSTRAINED and safety conserve enforce strict caps`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            val protectAvatarsSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            )
            val balancedSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            )
            val protectWorldSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            )
            val batterySafetySnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
                batterySaverEnabled = true,
            )
            val thermalSafetySnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
                thermalPressure = ThermalPressure.THROTTLING,
            )

            val protectAvatarsResolved = SharedCrowdBudgetPolicy.resolve(policy, protectAvatarsSnap)
            val balancedResolved = SharedCrowdBudgetPolicy.resolve(policy, balancedSnap)
            val protectWorldResolved = SharedCrowdBudgetPolicy.resolve(policy, protectWorldSnap)

            assertEquals(
                RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
                protectAvatarsResolved.maxNonImpostorAvatars,
            )
            assertEquals(
                RenderTierPolicy.PROTECT_AVATARS_CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY,
                protectAvatarsResolved.exemptMaxAvatarComplexity,
            )
            assertEquals(
                RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_MORPHED_REMOTE_AVATARS,
                protectAvatarsResolved.maxMorphedRemoteAvatars,
            )
            assertEquals(
                RenderTierPolicy.PROTECT_AVATARS_CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS,
                protectAvatarsResolved.avatarMorphMaxDistanceMeters,
                1e-4f,
            )

            for (other in listOf(balancedResolved, protectWorldResolved)) {
                assertTrue(protectAvatarsResolved.maxNonImpostorAvatars > other.maxNonImpostorAvatars)
                assertTrue(protectAvatarsResolved.exemptMaxAvatarComplexity > other.exemptMaxAvatarComplexity)
                assertTrue(protectAvatarsResolved.maxMorphedRemoteAvatars > other.maxMorphedRemoteAvatars)
                assertTrue(protectAvatarsResolved.avatarMorphMaxDistanceMeters > other.avatarMorphMaxDistanceMeters)
            }

            // Battery Saver and ThermalPressure.THROTTLING snap back to strict CONSERVE safety ceilings.
            for (safetySnap in listOf(batterySafetySnap, thermalSafetySnap)) {
                val safetyResolved = SharedCrowdBudgetPolicy.resolve(policy, safetySnap)
                assertEquals(RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS, safetyResolved.maxNonImpostorAvatars)
                assertEquals(RenderTierPolicy.CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY, safetyResolved.exemptMaxAvatarComplexity)
                assertEquals(RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS, safetyResolved.maxMorphedRemoteAvatars)
                assertEquals(
                    RenderTierPolicy.CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS,
                    safetyResolved.avatarMorphMaxDistanceMeters,
                    1e-4f,
                )
            }
        }

        // CONSTRAINED frame-time CONSERVE under PROTECT_AVATARS never exceeds CONSTRAINED/CONSERVE safety caps.
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedFrameConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val constrainedResolved = SharedCrowdBudgetPolicy.resolve(constrainedPolicy, constrainedFrameConserve)
        assertTrue(constrainedResolved.maxNonImpostorAvatars <= RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS)
        assertTrue(constrainedResolved.exemptMaxAvatarComplexity <= RenderTierPolicy.CONSTRAINED_EXEMPT_MAX_AVATAR_COMPLEXITY)
        assertTrue(constrainedResolved.maxMorphedRemoteAvatars <= RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS)
        assertTrue(
            constrainedResolved.avatarMorphMaxDistanceMeters <= RenderTierPolicy.CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
        )
    }

    @Test
    fun `CONSTRAINED resolves world Animesh caps in PROTECT_WORLD greater than BALANCED greater than PROTECT_AVATARS order while keeping avatar caps on crowdCapScale`() {
        val policy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)

        // BALANCED tier: PROTECT_WORLD=6, BALANCED=5, PROTECT_AVATARS=4
        val balancedProtectWorld = SharedCrowdBudgetPolicy.resolve(
            policy,
            AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            ),
        )
        val balancedDefault = SharedCrowdBudgetPolicy.resolve(
            policy,
            AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            ),
        )
        val balancedProtectAvatars = SharedCrowdBudgetPolicy.resolve(
            policy,
            AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
        )

        assertEquals(6, balancedProtectWorld.maxActiveWorldAnimesh)
        assertEquals(5, balancedDefault.maxActiveWorldAnimesh)
        assertEquals(4, balancedProtectAvatars.maxActiveWorldAnimesh)
        assertTrue(balancedProtectWorld.maxActiveWorldAnimesh >= balancedDefault.maxActiveWorldAnimesh)
        assertTrue(balancedDefault.maxActiveWorldAnimesh >= balancedProtectAvatars.maxActiveWorldAnimesh)
        // Avatar caps still move in the opposite direction via crowdCapScale.
        assertEquals(8, balancedProtectAvatars.maxNonImpostorAvatars)
        assertEquals(6, balancedDefault.maxNonImpostorAvatars)
        assertEquals(5, balancedProtectWorld.maxNonImpostorAvatars)
        assertEquals(4, balancedProtectAvatars.maxMorphedRemoteAvatars)
        assertEquals(3, balancedDefault.maxMorphedRemoteAvatars)
        assertEquals(2, balancedProtectWorld.maxMorphedRemoteAvatars)

        // CONSERVE tier: PROTECT_WORLD=5, BALANCED=3, PROTECT_AVATARS=2
        val conserveProtectWorld = SharedCrowdBudgetPolicy.resolve(
            policy,
            AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            ),
        )
        val conserveDefault = SharedCrowdBudgetPolicy.resolve(
            policy,
            AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            ),
        )
        val conserveProtectAvatars = SharedCrowdBudgetPolicy.resolve(
            policy,
            AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
        )

        assertEquals(5, conserveProtectWorld.maxActiveWorldAnimesh)
        assertEquals(3, conserveDefault.maxActiveWorldAnimesh)
        assertEquals(2, conserveProtectAvatars.maxActiveWorldAnimesh)
        assertTrue(conserveProtectWorld.maxActiveWorldAnimesh >= conserveDefault.maxActiveWorldAnimesh)
        assertTrue(conserveDefault.maxActiveWorldAnimesh >= conserveProtectAvatars.maxActiveWorldAnimesh)
        // Avatar caps still move in the opposite direction via crowdCapScale.
        assertEquals(6, conserveProtectAvatars.maxNonImpostorAvatars)
        assertEquals(4, conserveDefault.maxNonImpostorAvatars)
        assertEquals(3, conserveProtectWorld.maxNonImpostorAvatars)
        assertEquals(3, conserveProtectAvatars.maxMorphedRemoteAvatars)
        assertEquals(2, conserveDefault.maxMorphedRemoteAvatars)
        assertEquals(2, conserveProtectWorld.maxMorphedRemoteAvatars)
    }

    @Test
    fun `STANDARD and HIGH_END under frame-time CONSERVE grant PROTECT_WORLD higher world animesh and geometry share while safety conserve enforces strict caps`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            val protectWorldSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            )
            val balancedSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            )
            val protectAvatarsSnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            )
            val batterySafetySnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
                batterySaverEnabled = true,
            )
            val thermalSafetySnap = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                deviceTier = tier,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
                thermalPressure = ThermalPressure.THROTTLING,
            )

            val protectWorldResolved = SharedCrowdBudgetPolicy.resolve(policy, protectWorldSnap)
            val balancedResolved = SharedCrowdBudgetPolicy.resolve(policy, balancedSnap)
            val protectAvatarsResolved = SharedCrowdBudgetPolicy.resolve(policy, protectAvatarsSnap)

            assertEquals(
                RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                protectWorldResolved.maxActiveWorldAnimesh,
            )
            assertEquals(
                RenderTierPolicy.PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE,
                protectWorldResolved.minWorldGeometryShare,
                1e-6f,
            )
            assertEquals(
                RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                balancedResolved.maxActiveWorldAnimesh,
            )
            assertEquals(
                RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                protectAvatarsResolved.maxActiveWorldAnimesh,
            )
            assertTrue(protectWorldResolved.maxActiveWorldAnimesh >= balancedResolved.maxActiveWorldAnimesh)
            assertTrue(balancedResolved.maxActiveWorldAnimesh >= protectAvatarsResolved.maxActiveWorldAnimesh)

            for (other in listOf(balancedResolved, protectAvatarsResolved)) {
                assertTrue(protectWorldResolved.maxActiveWorldAnimesh > other.maxActiveWorldAnimesh)
                assertTrue(protectWorldResolved.minWorldGeometryShare > other.minWorldGeometryShare)
            }

            for (safetySnap in listOf(batterySafetySnap, thermalSafetySnap)) {
                val safetyResolved = SharedCrowdBudgetPolicy.resolve(policy, safetySnap)
                assertEquals(RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH, safetyResolved.maxActiveWorldAnimesh)
            }
        }

        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedFrameConserve = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            deviceTier = DeviceTier.CONSTRAINED,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        val constrainedResolved = SharedCrowdBudgetPolicy.resolve(constrainedPolicy, constrainedFrameConserve)
        assertTrue(constrainedResolved.maxActiveWorldAnimesh <= RenderTierPolicy.CONSTRAINED_MAX_ACTIVE_WORLD_ANIMESH)
    }
}
