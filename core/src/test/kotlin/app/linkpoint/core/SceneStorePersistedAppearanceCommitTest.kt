package app.linkpoint.core

import app.linkpoint.core.scene.SceneStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SceneStorePersistedAppearanceCommitTest {
    @Test
    fun staleBakeCannotOverwriteIncomingAppearanceOrCofVersion() {
        // Test each version independently: either can advance during a suspended wearable fetch.
        for ((appearanceVersion, cofVersion) in listOf(2 to 4, 1 to 5)) {
            val store = SceneStore()
            val avatar = UUID.randomUUID()
            val initial = byteArrayOf(11, 22)
            assertTrue(store.applyAvatarAppearance(avatar, byteArrayOf(), initial, 1, 4))
            val snapshot = requireNotNull(store.avatarAppearance(avatar))

            val server = byteArrayOf(33, 44)
            val dirtyPreview = byteArrayOf(55, 44)
            assertTrue(
                store.applyAvatarAppearance(
                    avatar,
                    byteArrayOf(),
                    dirtyPreview,
                    appearanceVersion,
                    cofVersion,
                    persistedVisualParams = server,
                ),
            )
            val incoming = requireNotNull(store.avatarAppearance(avatar))
            val revision = store.appearanceRevision.value
            val structural = store.structuralVersion
            val version = store.version

            store.commitPersistedVisualParams(
                avatarId = avatar,
                persistedVisualParams = initial,
                previewVisualParams = byteArrayOf(55, 22),
                expectedAppearanceVersion = snapshot.appearanceVersion,
                expectedCofVersion = snapshot.cofVersion,
            )

            val current = requireNotNull(store.avatarAppearance(avatar))
            assertSame(incoming, current)
            assertArrayEquals(server, current.persistedVisualParams)
            assertArrayEquals(dirtyPreview, current.visualParams)
            assertEquals(revision, store.appearanceRevision.value)
            assertEquals(structural, store.structuralVersion)
            assertEquals(version, store.version)
        }
    }

    @Test
    fun matchingVersionAllowsBakeAndUnguardedWearableSaveRemainsCompatible() {
        val store = SceneStore()
        val avatar = UUID.randomUUID()
        assertTrue(store.applyAvatarAppearance(avatar, byteArrayOf(), byteArrayOf(11, 22), 2, 4))
        // Non-authoritative preview preserves both version markers.
        assertTrue(store.applyAvatarAppearance(avatar, byteArrayOf(), byteArrayOf(55, 22), 2, 4, authoritative = false))
        val revision = store.appearanceRevision.value
        val baseline = byteArrayOf(11, 66)
        val preview = byteArrayOf(55, 66)
        store.commitPersistedVisualParams(avatar, baseline, preview, 2, 4)

        val baked = requireNotNull(store.avatarAppearance(avatar))
        assertArrayEquals(baseline, baked.persistedVisualParams)
        assertArrayEquals(preview, baked.visualParams)
        assertEquals(2, baked.appearanceVersion)
        assertEquals(4, baked.cofVersion)
        assertEquals(revision + 1L, store.appearanceRevision.value)

        val saved = byteArrayOf(77, 88)
        store.commitPersistedVisualParams(avatar, saved)
        val current = requireNotNull(store.avatarAppearance(avatar))
        assertArrayEquals(saved, current.persistedVisualParams)
        assertArrayEquals(saved, current.visualParams)
        assertEquals(revision + 2L, store.appearanceRevision.value)
    }

    @Test
    fun absentSnapshotAllowsInitialBakeButRejectsIfAppearanceHasArrived() {
        val store = SceneStore()
        val avatar = UUID.randomUUID()
        val initial = byteArrayOf(11, 22)
        store.commitPersistedVisualParams(avatar, initial, expectedAppearanceVersion = -1, expectedCofVersion = -1)
        val first = requireNotNull(store.avatarAppearance(avatar))
        assertArrayEquals(initial, first.persistedVisualParams)
        assertArrayEquals(initial, first.visualParams)

        val other = UUID.randomUUID()
        val fresh = byteArrayOf(33, 44)
        assertTrue(store.applyAvatarAppearance(other, byteArrayOf(), fresh, 1, 0))
        val current = requireNotNull(store.avatarAppearance(other))
        store.commitPersistedVisualParams(other, initial, expectedAppearanceVersion = -1, expectedCofVersion = -1)
        assertSame(current, store.avatarAppearance(other))
        assertArrayEquals(fresh, requireNotNull(store.avatarAppearance(other)).persistedVisualParams)
    }
}
