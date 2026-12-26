package app.linkpoint.core

import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.scene.SceneStore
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
}
