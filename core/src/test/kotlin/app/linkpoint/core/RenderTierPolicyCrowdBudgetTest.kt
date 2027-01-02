package app.linkpoint.core

import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderTierPolicyCrowdBudgetTest {
    @Test
    fun `HIGH_END and STANDARD keep unrestricted crowd ceilings and zero forced world share by default`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS, policy.maxNonImpostorAvatars)
            assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH, policy.maxActiveWorldAnimesh)
            assertEquals(0f, policy.minWorldGeometryShare, 0f)

            // Under FULL / BALANCED (no governor ceiling or floor), values remain unrestricted.
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
                policy.resolveEffectiveMaxNonImpostorAvatars(scale = 1.0f),
            )
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
                policy.resolveEffectiveMaxActiveWorldAnimesh(scale = 0.75f),
            )
            assertEquals(0f, policy.resolveEffectiveMinWorldGeometryShare(floorShare = 0f), 0f)

            // Under CONSERVE ceiling/floor, governor bounds apply cleanly.
            assertEquals(
                RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
                policy.resolveEffectiveMaxNonImpostorAvatars(
                    scale = 0.50f,
                    ceiling = RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
                ),
            )
            assertEquals(
                RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                policy.resolveEffectiveMaxActiveWorldAnimesh(
                    scale = 0.50f,
                    ceiling = RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                ),
            )
            assertEquals(
                RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
                policy.resolveEffectiveMinWorldGeometryShare(
                    floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
                ),
                1e-6f,
            )
        }
    }

    @Test
    fun `CONSTRAINED sets bounded crowd ceilings, scales smoothly, and enforces minimum floor`() {
        val policy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS, policy.maxNonImpostorAvatars)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_ACTIVE_WORLD_ANIMESH, policy.maxActiveWorldAnimesh)
        assertEquals(RenderTierPolicy.CONSTRAINED_MIN_WORLD_GEOMETRY_SHARE, policy.minWorldGeometryShare, 1e-6f)

        // FULL scale (1.0x)
        assertEquals(8, policy.resolveEffectiveMaxNonImpostorAvatars(scale = 1.0f))
        assertEquals(6, policy.resolveEffectiveMaxActiveWorldAnimesh(scale = 1.0f))

        // BALANCED scale (0.75x)
        assertEquals(6, policy.resolveEffectiveMaxNonImpostorAvatars(scale = 0.75f))
        assertEquals(5, policy.resolveEffectiveMaxActiveWorldAnimesh(scale = 0.75f))

        // CONSERVE scale (0.50x)
        assertEquals(
            4,
            policy.resolveEffectiveMaxNonImpostorAvatars(
                scale = 0.50f,
                ceiling = RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS,
            ),
        )
        assertEquals(
            3,
            policy.resolveEffectiveMaxActiveWorldAnimesh(
                scale = 0.50f,
                ceiling = RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            ),
        )

        // Extreme low scale still respects minimum floors.
        assertEquals(
            RenderTierPolicy.MIN_SCALED_NON_IMPOSTOR_AVATARS,
            policy.resolveEffectiveMaxNonImpostorAvatars(scale = 0.10f),
        )
        assertEquals(
            RenderTierPolicy.MIN_SCALED_ACTIVE_WORLD_ANIMESH,
            policy.resolveEffectiveMaxActiveWorldAnimesh(scale = 0.10f),
        )

        // Reserved world geometry share preserves the higher constrained share over CONSERVE floor.
        assertEquals(
            RenderTierPolicy.CONSTRAINED_MIN_WORLD_GEOMETRY_SHARE,
            policy.resolveEffectiveMinWorldGeometryShare(
                floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
            ),
            1e-6f,
        )
        assertTrue(policy.minWorldGeometryShare > 0f && policy.minWorldGeometryShare < 1f)
    }

    @Test
    fun `non-finite inputs sanitize safely without throwing`() {
        val policy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(policy.maxNonImpostorAvatars, policy.resolveEffectiveMaxNonImpostorAvatars(scale = Float.NaN))
        assertEquals(policy.maxActiveWorldAnimesh, policy.resolveEffectiveMaxActiveWorldAnimesh(scale = Float.POSITIVE_INFINITY))
        assertEquals(policy.minWorldGeometryShare, policy.resolveEffectiveMinWorldGeometryShare(floorShare = Float.NaN), 1e-6f)
    }

    @Test
    fun `explicit ceiling clamps below tier limit without raising CONSTRAINED safety ceiling`() {
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(3, constrained.resolveEffectiveMaxNonImpostorAvatars(scale = 1.0f, ceiling = 3))
        assertEquals(
            RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS,
            constrained.resolveEffectiveMaxNonImpostorAvatars(scale = 1.0f, ceiling = 65),
        )

        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        assertEquals(15, standard.resolveEffectiveMaxNonImpostorAvatars(scale = 1.0f, ceiling = 15))
    }

    @Test
    fun `PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH exceeds CONSERVE ceiling on STANDARD without relaxing CONSTRAINED`() {
        assertTrue(
            RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH >
                RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
        )
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            assertEquals(
                RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                policy.resolveEffectiveMaxActiveWorldAnimesh(
                    scale = 0.75f,
                    ceiling = RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
                ),
            )
        }
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(
            5,
            constrained.resolveEffectiveMaxActiveWorldAnimesh(
                scale = 0.75f,
                ceiling = RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            ),
        )
        assertEquals(
            RenderTierPolicy.CONSTRAINED_MAX_ACTIVE_WORLD_ANIMESH,
            constrained.resolveEffectiveMaxActiveWorldAnimesh(
                scale = 1.0f,
                ceiling = RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH,
            ),
        )
    }

    @Test
    fun `GovernorDegradationPriority byKey resolves known keys and defaults to BALANCED`() {
        assertEquals(GovernorDegradationPriority.BALANCED, GovernorDegradationPriority.DEFAULT)
        assertEquals(GovernorDegradationPriority.BALANCED, GovernorDegradationPriority.byKey("balanced"))
        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, GovernorDegradationPriority.byKey("protect_avatars"))
        assertEquals(GovernorDegradationPriority.PROTECT_WORLD, GovernorDegradationPriority.byKey("protect_world"))
        assertEquals(GovernorDegradationPriority.BALANCED, GovernorDegradationPriority.byKey("unknown"))
        assertEquals(GovernorDegradationPriority.BALANCED, GovernorDegradationPriority.byKey(null))
    }

    @Test
    fun `PROTECT_AVATARS lowers and PROTECT_WORLD raises active world geometry share floor while keeping zero floor at zero`() {
        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        assertEquals(
            0f,
            standard.resolveEffectiveMinWorldGeometryShare(
                floorShare = 0f,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
            1e-6f,
        )
        assertEquals(
            0f,
            standard.resolveEffectiveMinWorldGeometryShare(
                floorShare = 0f,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            ),
            1e-6f,
        )
        val protectAvatarsShare = standard.resolveEffectiveMinWorldGeometryShare(
            floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val balancedShare = standard.resolveEffectiveMinWorldGeometryShare(
            floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectWorldShare = standard.resolveEffectiveMinWorldGeometryShare(
            floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        assertEquals(RenderTierPolicy.PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE, protectAvatarsShare, 1e-6f)
        assertEquals(RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE, balancedShare, 1e-6f)
        assertEquals(RenderTierPolicy.PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE, protectWorldShare, 1e-6f)
        assertTrue(protectWorldShare > balancedShare)
        assertTrue(balancedShare > protectAvatarsShare)

        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(
            RenderTierPolicy.PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE,
            constrained.resolveEffectiveMinWorldGeometryShare(
                floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
            1e-6f,
        )
        assertEquals(
            RenderTierPolicy.CONSTRAINED_MIN_WORLD_GEOMETRY_SHARE,
            constrained.resolveEffectiveMinWorldGeometryShare(
                floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            ),
            1e-6f,
        )
        assertEquals(
            RenderTierPolicy.PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE,
            constrained.resolveEffectiveMinWorldGeometryShare(
                floorShare = RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            ),
            1e-6f,
        )
    }
}
