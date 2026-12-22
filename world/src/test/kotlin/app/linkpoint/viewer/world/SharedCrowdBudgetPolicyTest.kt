package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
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
        assertTrue(conserveResolved.maxNonImpostorAvatars < balancedResolved.maxNonImpostorAvatars)
        assertTrue(conserveResolved.maxActiveWorldAnimesh < balancedResolved.maxActiveWorldAnimesh)
    }

    @Test
    fun `STANDARD stepping down to CONSERVE activates crowd caps, world share, and Animesh size culling`() {
        val governor = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD)
        val policy = RenderTierPolicy.forTier(DeviceTier.STANDARD)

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
    }
}
