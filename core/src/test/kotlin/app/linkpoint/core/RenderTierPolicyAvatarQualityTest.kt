package app.linkpoint.core

import app.linkpoint.core.scene.RenderTierPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderTierPolicyAvatarQualityTest {
    @Test
    fun constrainedTierSetsAvatarAttachmentAndLodCeilings() {
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_ATTACHMENTS_PER_AVATAR, constrained.maxAttachmentsPerAvatar)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_AVATAR_LOD_FACTOR, constrained.maxAvatarLodFactor, 1e-4f)

        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR, standard.maxAttachmentsPerAvatar)
        assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_AVATAR_LOD_FACTOR, standard.maxAvatarLodFactor, 1e-4f)
    }

    @Test
    fun resolveEffectiveMaxAttachmentsPerAvatarClampsByScaleAndBudgetCeiling() {
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(16, constrained.resolveEffectiveMaxAttachmentsPerAvatar(scale = 1.0f))
        assertEquals(12, constrained.resolveEffectiveMaxAttachmentsPerAvatar(scale = 0.75f))
        assertEquals(8, constrained.resolveEffectiveMaxAttachmentsPerAvatar(scale = 0.50f))
        assertEquals(
            RenderTierPolicy.MIN_SCALED_ATTACHMENTS_PER_AVATAR,
            constrained.resolveEffectiveMaxAttachmentsPerAvatar(scale = 0.10f),
        )
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR,
            constrained.resolveEffectiveMaxAttachmentsPerAvatar(
                scale = 1.0f,
                ceiling = RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR,
            ),
        )

        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        assertEquals(
            RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
            standard.resolveEffectiveMaxAttachmentsPerAvatar(scale = 0.50f),
        )
        assertEquals(
            RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR,
            standard.resolveEffectiveMaxAttachmentsPerAvatar(
                scale = 1.0f,
                ceiling = RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR,
            ),
        )
    }

    @Test
    fun resolveEffectiveMaxAvatarLodFactorRespectsTierAndBudgetCeiling() {
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertEquals(1.5f, constrained.resolveEffectiveMaxAvatarLodFactor(), 1e-4f)
        assertEquals(
            1.0f,
            constrained.resolveEffectiveMaxAvatarLodFactor(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR),
            1e-4f,
        )

        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        assertTrue(standard.resolveEffectiveMaxAvatarLodFactor().isInfinite())
        assertEquals(
            1.0f,
            standard.resolveEffectiveMaxAvatarLodFactor(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR),
            1e-4f,
        )
    }
}
