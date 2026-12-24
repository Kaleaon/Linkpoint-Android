package app.linkpoint.core

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.RenderTierPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderTierPolicyAvatarMorphTest {
    @Test
    fun `HIGH_END and STANDARD keep unrestricted remote morph limits under FULL and BALANCED and cap under CONSERVE`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS, policy.maxMorphedRemoteAvatars)
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
                policy.avatarMorphMaxDistanceMeters,
                0f,
            )

            // Under FULL / BALANCED (no governor ceiling), remote morphs stay unrestricted.
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
                policy.resolveEffectiveMaxMorphedRemoteAvatars(scale = 1.0f),
            )
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
                policy.resolveEffectiveAvatarMorphMaxDistanceMeters(),
                0f,
            )
            assertTrue(
                policy.allowsAvatarVertexMorphAtDistance(
                    distanceMeters = 120f,
                    isSelf = false,
                    currentlyMorphed = false,
                    maxDistanceMeters = policy.resolveEffectiveAvatarMorphMaxDistanceMeters(),
                ),
            )

            // Under CONSERVE ceilings, governor bounds apply deterministically.
            assertEquals(
                RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS,
                policy.resolveEffectiveMaxMorphedRemoteAvatars(
                    scale = 0.50f,
                    ceiling = RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS,
                ),
            )
            assertEquals(
                RenderTierPolicy.CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS,
                policy.resolveEffectiveAvatarMorphMaxDistanceMeters(
                    ceilingMeters = RenderTierPolicy.CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS,
                ),
                1e-6f,
            )
        }
    }

    @Test
    fun `CONSTRAINED caps remote morphed avatars, scales with crowd scale, and applies distance hysteresis`() {
        val policy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS, policy.maxMorphedRemoteAvatars)
        assertEquals(
            RenderTierPolicy.CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
            policy.avatarMorphMaxDistanceMeters,
            1e-6f,
        )

        // Scale smoothly across FULL / BALANCED / CONSERVE / extreme floor.
        assertEquals(4, policy.resolveEffectiveMaxMorphedRemoteAvatars(scale = 1.0f))
        assertEquals(3, policy.resolveEffectiveMaxMorphedRemoteAvatars(scale = 0.75f))
        assertEquals(
            2,
            policy.resolveEffectiveMaxMorphedRemoteAvatars(
                scale = 0.50f,
                ceiling = RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS,
            ),
        )
        assertEquals(
            RenderTierPolicy.MIN_SCALED_MORPHED_REMOTE_AVATARS,
            policy.resolveEffectiveMaxMorphedRemoteAvatars(scale = 0.10f),
        )

        // Distance gate with hysteresis (enter <= 20m, stay <= 24m, exit > 24m).
        val maxDist = policy.resolveEffectiveAvatarMorphMaxDistanceMeters()
        assertTrue(policy.allowsAvatarVertexMorphAtDistance(19.5f, isSelf = false, currentlyMorphed = false, maxDistanceMeters = maxDist))
        assertFalse(policy.allowsAvatarVertexMorphAtDistance(20.5f, isSelf = false, currentlyMorphed = false, maxDistanceMeters = maxDist))
        assertTrue(
            "Already-morphed avatar within hysteresis band must remain morphed",
            policy.allowsAvatarVertexMorphAtDistance(22.0f, isSelf = false, currentlyMorphed = true, maxDistanceMeters = maxDist),
        )
        assertFalse(
            "Already-morphed avatar past hysteresis band must demote to neutral",
            policy.allowsAvatarVertexMorphAtDistance(24.5f, isSelf = false, currentlyMorphed = true, maxDistanceMeters = maxDist),
        )

        // Self avatar is always exempt regardless of distance or tier.
        assertTrue(
            policy.allowsAvatarVertexMorphAtDistance(
                distanceMeters = 500f,
                isSelf = true,
                currentlyMorphed = false,
                maxDistanceMeters = maxDist,
            ),
        )
    }

    @Test
    fun `split body morphable face classification shares upper and lower torso and saves over 55 percent of geometry bytes`() {
        assertTrue(AvatarBodyMesh.isMorphableFaceIndex(AvatarBodyMesh.FACE_HEAD_LOWER))
        assertTrue(AvatarBodyMesh.isMorphableFaceIndex(AvatarBodyMesh.FACE_HEAD_UPPER))
        assertTrue(AvatarBodyMesh.isMorphableFaceIndex(AvatarBodyMesh.FACE_EYES))
        assertFalse(AvatarBodyMesh.isMorphableFaceIndex(AvatarBodyMesh.FACE_UPPER))
        assertFalse(AvatarBodyMesh.isMorphableFaceIndex(AvatarBodyMesh.FACE_LOWER))

        val totalVerts = AvatarBodyMesh.FACES.sumOf { it.vertexCount }
        val morphableVerts = AvatarBodyMesh.FACES
            .filter { AvatarBodyMesh.isMorphableFaceIndex(it.faceIndex) }
            .sumOf { it.vertexCount }
        val sharedVerts = AvatarBodyMesh.FACES
            .filter { !AvatarBodyMesh.isMorphableFaceIndex(it.faceIndex) }
            .sumOf { it.vertexCount }

        assertEquals(totalVerts, morphableVerts + sharedVerts)
        val savedFraction = sharedVerts.toFloat() / totalVerts.toFloat()
        assertTrue(
            "Sharing FACE_UPPER and FACE_LOWER must save > 55% of avatar body vertices (got ${(savedFraction * 100f)}%)",
            savedFraction > 0.55f,
        )
    }
}
