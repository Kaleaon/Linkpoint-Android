package app.linkpoint.core

import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LegacyBakedTexturePublication
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SceneStoreAuthoritativeBakeGenerationTest {
    @Test
    fun exactDuplicatePreviewAndOtherAvatarDoNotSupersedePublication() {
        val store = SceneStore()
        val self = UUID.randomUUID()
        val initial = byteArrayOf(11, 22)
        val texture = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(0 to UUID.randomUUID()), hasSkirt = false).serialize()
        assertTrue(store.applyAvatarAppearance(self, texture, initial, 2, 3))
        val generation = requireNotNull(store.avatarAppearance(self)).authoritativeBakeGeneration

        assertTrue(store.applyAvatarAppearance(self, texture, initial, 2, 3))
        assertTrue(store.applyAvatarAppearance(self, byteArrayOf(), byteArrayOf(55, 66), 2, 3, authoritative = false))
        assertTrue(store.applyAvatarAppearance(UUID.randomUUID(), texture, byteArrayOf(77, 88), 4, 5))
        assertEquals(generation, requireNotNull(store.avatarAppearance(self)).authoritativeBakeGeneration)

        var published = 0
        assertTrue(store.withAuthoritativeBakeGeneration(self, generation) { published++ })
        assertEquals(1, published)
        assertTrue(store.commitPersistedVisualParams(self, initial, expectedAuthoritativeBakeGeneration = generation))
        assertEquals(generation, requireNotNull(store.avatarAppearance(self)).authoritativeBakeGeneration)
    }

    @Test
    fun equalVersionAuthoritativeByteOrTextureChangeFencesOldGeneration() {
        val store = SceneStore()
        val avatar = UUID.randomUUID()
        val old = byteArrayOf(11, 22)
        val newer = byteArrayOf(33, 44)
        val texture = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(0 to UUID.randomUUID()), hasSkirt = false).serialize()
        val nextTexture = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(0 to UUID.randomUUID()), hasSkirt = false).serialize()
        assertTrue(store.applyAvatarAppearance(avatar, texture, old, 2, 3))
        val first = requireNotNull(store.avatarAppearance(avatar)).authoritativeBakeGeneration

        assertTrue(store.applyAvatarAppearance(avatar, texture, newer, 2, 3))
        val second = requireNotNull(store.avatarAppearance(avatar)).authoritativeBakeGeneration
        assertTrue(second > first)
        var published = 0
        assertFalse(store.withAuthoritativeBakeGeneration(avatar, first) { published++ })
        assertFalse(store.commitPersistedVisualParams(avatar, old, expectedAuthoritativeBakeGeneration = first))
        assertArrayEquals(newer, requireNotNull(store.avatarAppearance(avatar)).persistedVisualParams)

        assertTrue(store.applyAvatarAppearance(avatar, nextTexture, newer, 2, 3))
        val third = requireNotNull(store.avatarAppearance(avatar)).authoritativeBakeGeneration
        assertTrue(third > second)
        assertFalse(store.withAuthoritativeBakeGeneration(avatar, second) { published++ })
        assertEquals(0, published)
        assertTrue(store.withAuthoritativeBakeGeneration(avatar, third) { published++ })
        assertEquals(1, published)
    }

    @Test
    fun removedAndRecreatedAvatarCannotReusePriorGeneration() {
        val store = SceneStore()
        val avatar = UUID.randomUUID()
        val params = byteArrayOf(11, 22)
        assertTrue(store.applyAvatarAppearance(avatar, byteArrayOf(), params, 2, 3))
        val previous = requireNotNull(store.avatarAppearance(avatar)).authoritativeBakeGeneration
        store.clear()
        assertTrue(store.applyAvatarAppearance(avatar, byteArrayOf(), params, 2, 3))
        val recreated = requireNotNull(store.avatarAppearance(avatar)).authoritativeBakeGeneration
        assertTrue(recreated > previous)
        assertFalse(store.withAuthoritativeBakeGeneration(avatar, previous) { error("obsolete generation") })
        assertTrue(store.withAuthoritativeBakeGeneration(avatar, recreated) {})
    }

    @Test
    fun publishLegacyBakedTexturesUpdatesTexturesAndPreservesMetadataAndDirtyPreview() {
        val store = SceneStore()
        val self = UUID.randomUUID()
        val persisted = byteArrayOf(11, 22)
        val dirtyPreview = byteArrayOf(55, 66)
        val attachments = listOf(UUID.randomUUID() to 2)
        val hover = Vec3(0f, 0f, 0.25f)
        val initialUpper = UUID.randomUUID()
        val bakedUpper = UUID.randomUUID()
        val initialTe = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(1 to initialUpper), hasSkirt = false).serialize()
        val bakedTe = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(1 to bakedUpper), hasSkirt = false).serialize()

        assertTrue(
            store.applyAvatarAppearance(
                avatarId = self,
                textureEntryBytes = initialTe,
                visualParams = persisted,
                appearanceVersion = 2,
                cofVersion = 3,
                hoverHeight = hover,
                authoritative = true,
                attachments = attachments,
            ),
        )
        assertTrue(
            store.applyAvatarAppearance(
                avatarId = self,
                textureEntryBytes = ByteArray(0),
                visualParams = dirtyPreview,
                appearanceVersion = 2,
                cofVersion = 3,
                hoverHeight = hover,
                authoritative = false,
            ),
        )

        val before = requireNotNull(store.avatarAppearance(self))
        val beforeAppearanceRev = store.appearanceRevision.value
        val beforeStructural = store.structuralVersion
        val beforeVersion = store.version

        assertTrue(store.publishLegacyBakedTextures(self, before.authoritativeBakeGeneration) { bakedTe })

        val after = requireNotNull(store.avatarAppearance(self))
        val resolvedUpper = AvatarAppearanceResolver.resolveTexture(
            AvatarTextureSlots.BOM_UPPER,
            after,
            null,
        )
        assertTrue(resolvedUpper.isBom)
        assertEquals(bakedUpper, resolvedUpper.textureId)
        assertArrayEquals(bakedTe, after.textureEntryBytes)
        assertArrayEquals(dirtyPreview, after.visualParams)
        assertArrayEquals(persisted, after.persistedVisualParams)
        assertEquals(2, after.appearanceVersion)
        assertEquals(3, after.cofVersion)
        assertEquals(hover, after.hoverHeight)
        assertEquals(attachments, after.attachments)
        assertEquals(before.authoritativeBakeGeneration, after.authoritativeBakeGeneration)
        assertEquals(before.revision + 1L, after.revision)
        assertEquals(beforeAppearanceRev + 1L, store.appearanceRevision.value)
        assertEquals(beforeStructural + 1L, store.structuralVersion)
        assertEquals(beforeVersion + 1L, store.version)
    }

    @Test
    fun publishLegacyBakedTexturesDropsStaleGenerationAndPreservesPriorOnInvalidBytes() {
        val store = SceneStore()
        val self = UUID.randomUUID()
        val serverUpper = UUID.randomUUID()
        val staleUpper = UUID.randomUUID()
        val serverTe = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(1 to serverUpper), hasSkirt = false).serialize()
        val staleTe = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(1 to staleUpper), hasSkirt = false).serialize()

        assertTrue(store.applyAvatarAppearance(self, serverTe, byteArrayOf(10), 1, 1))
        val oldGen = requireNotNull(store.avatarAppearance(self)).authoritativeBakeGeneration
        assertTrue(store.applyAvatarAppearance(self, serverTe, byteArrayOf(20), 2, 2))
        val currentGen = requireNotNull(store.avatarAppearance(self)).authoritativeBakeGeneration
        assertTrue(currentGen > oldGen)

        var staleInvoked = false
        assertFalse(
            store.publishLegacyBakedTextures(self, oldGen) {
                staleInvoked = true
                staleTe
            },
        )
        assertFalse(staleInvoked)
        assertEquals(
            serverUpper,
            AvatarAppearanceResolver.resolveTexture(
                AvatarTextureSlots.BOM_UPPER,
                store.avatarAppearance(self),
                null,
            ).textureId,
        )

        val beforeInvalidRev = requireNotNull(store.avatarAppearance(self)).revision
        assertTrue(store.publishLegacyBakedTextures(self, currentGen) { ByteArray(0) })
        val afterInvalid = requireNotNull(store.avatarAppearance(self))
        assertEquals(beforeInvalidRev, afterInvalid.revision)
        assertEquals(
            serverUpper,
            AvatarAppearanceResolver.resolveTexture(
                AvatarTextureSlots.BOM_UPPER,
                afterInvalid,
                null,
            ).textureId,
        )
    }

    @Test
    fun publishLegacyBakedTextureEntryAppliesPrebuiltEntryAndEnforcesGenerationFence() {
        val store = SceneStore()
        val self = UUID.randomUUID()
        val initialHead = UUID.randomUUID()
        val bakedHead = UUID.randomUUID()
        val staleHead = UUID.randomUUID()
        val initialTe = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(0 to initialHead), hasSkirt = false)
        val bakedTe = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(0 to bakedHead), hasSkirt = false)
        val bakedTeBytes = bakedTe.serialize()
        val staleTe = AvatarLayerCompositor.buildBakedTextureEntry(mapOf(0 to staleHead), hasSkirt = false)

        assertTrue(store.applyAvatarAppearance(self, initialTe.serialize(), byteArrayOf(12, 34), 1, 1))
        val gen1 = requireNotNull(store.avatarAppearance(self)).authoritativeBakeGeneration

        assertTrue(
            store.publishLegacyBakedTextureEntry(self, gen1) {
                LegacyBakedTexturePublication(bakedTe, bakedTeBytes)
            },
        )
        val after = requireNotNull(store.avatarAppearance(self))
        val resolved = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_HEAD, after, null)
        assertTrue(resolved.isBom)
        assertEquals(bakedHead, resolved.textureId)
        assertArrayEquals(bakedTeBytes, after.textureEntryBytes)

        assertTrue(store.applyAvatarAppearance(self, initialTe.serialize(), byteArrayOf(56, 78), 2, 2))
        val gen2 = requireNotNull(store.avatarAppearance(self)).authoritativeBakeGeneration
        assertTrue(gen2 > gen1)

        var staleCalled = false
        assertFalse(
            store.publishLegacyBakedTextureEntry(self, gen1) {
                staleCalled = true
                LegacyBakedTexturePublication(staleTe, staleTe.serialize())
            },
        )
        assertFalse(staleCalled)
        assertEquals(
            initialHead,
            AvatarAppearanceResolver.resolveTexture(
                AvatarTextureSlots.BOM_HEAD,
                store.avatarAppearance(self),
                null,
            ).textureId,
        )
    }
}
