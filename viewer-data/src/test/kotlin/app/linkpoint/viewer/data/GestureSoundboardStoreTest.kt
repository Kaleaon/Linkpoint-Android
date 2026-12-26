package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class GestureSoundboardStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripsFavoritesPacksTileStylesRecentsAndQuickStrip() {
        val root = tempFolder.newFolder("soundboard")
        val store = GestureSoundboardStore(root)
        val account = "agni_alice_resident"
        val g1 = UUID.randomUUID()
        val g2 = UUID.randomUUID()

        val _ = store.toggleFavorite(account, g1)
        val _ = store.setFavorite(account, g2, true)
        val _ = store.upsertPack(account, name = "Club", packId = "pack_club", gestureIds = listOf(g1))
        val _ = store.setGestureInPack(account, "pack_club", g2, included = true)
        val _ = store.setTileStyle(account, g1, GestureTileStyle(GestureTileColor.PRIMARY, GestureTileIcon.MUSIC))
        val _ = store.recordUsage(account, g1, 1000L)
        val _ = store.recordUsage(account, g2, 2000L)
        val _ = store.setQuickStripVisible(account, true)

        val reloaded = GestureSoundboardStore(root).load(account)
        assertEquals(listOf(g2, g1), reloaded.favoriteIds)
        assertEquals(1, reloaded.packs.size)
        assertEquals("Club", reloaded.packs.single().name)
        assertEquals(listOf(g1, g2), reloaded.packs.single().gestureIds)
        assertEquals(GestureTileStyle(GestureTileColor.PRIMARY, GestureTileIcon.MUSIC), reloaded.tileStyleFor(g1))
        assertEquals(1000L, reloaded.recentUsedAtMs[g1])
        assertEquals(2000L, reloaded.recentUsedAtMs[g2])
        assertTrue(reloaded.quickStripVisible)
    }

    @Test
    fun pruneUnknownGesturesRemovesDeletedOrDeactivatedUuidsGracefully() {
        val root = tempFolder.newFolder("soundboard_prune")
        val store = GestureSoundboardStore(root)
        val account = "agni_bob"
        val kept = UUID.randomUUID()
        val stale = UUID.randomUUID()

        val _ = store.setFavorite(account, kept, true)
        val _ = store.setFavorite(account, stale, true)
        val _ = store.upsertPack(account, name = "Greeting", packId = "pack_greet", gestureIds = listOf(kept, stale))
        val _ = store.setTileStyle(account, kept, GestureTileStyle(GestureTileColor.SECONDARY, GestureTileIcon.GESTURE_HAND))
        val _ = store.setTileStyle(account, stale, GestureTileStyle(GestureTileColor.ERROR, GestureTileIcon.BOLT))
        val _ = store.recordUsage(account, kept, 3000L)
        val _ = store.recordUsage(account, stale, 4000L)

        val revBefore = store.revision.value
        val pruned = store.pruneUnknownGestures(account, validGestureIds = setOf(kept))
        assertTrue(store.revision.value > revBefore)
        assertEquals(listOf(kept), pruned.favoriteIds)
        assertEquals(listOf(kept), pruned.packs.single().gestureIds)
        assertEquals(setOf(kept), pruned.tileStyles.keys)
        assertEquals(setOf(kept), pruned.recentUsedAtMs.keys)

        // Second prune with same valid set is a no-op and does not bump revision.
        val revAfterFirstPrune = store.revision.value
        val _ = store.pruneUnknownGestures(account, validGestureIds = setOf(kept))
        assertEquals(revAfterFirstPrune, store.revision.value)
    }

    @Test
    fun enforcesBoundsHandlesCorruptJsonAndClearsAccountAndGrid() {
        val root = tempFolder.newFolder("soundboard_bounds")
        val store = GestureSoundboardStore(
            rootDir = root,
            maxFavorites = 2,
            maxPacks = 2,
            maxGesturesPerPack = 2,
            maxRecentEntries = 2,
            maxTileStyles = 2,
        )
        val g1 = UUID.randomUUID()
        val g2 = UUID.randomUUID()
        val g3 = UUID.randomUUID()

        val _ = store.setFavorite("agni_user", g1, true)
        val _ = store.setFavorite("agni_user", g2, true)
        val _ = store.setFavorite("agni_user", g3, true)
        val _ = store.recordUsage("agni_user", g1, 10L)
        val _ = store.recordUsage("agni_user", g2, 20L)
        val _ = store.recordUsage("agni_user", g3, 30L)

        val bounded = store.load("agni_user")
        assertEquals(2, bounded.favoriteIds.size)
        assertEquals(setOf(g3, g2), bounded.recentUsedAtMs.keys)

        // Corrupt JSON recovers safely to empty default state.
        val corruptFile = File(File(root, "agni_corrupt"), GestureSoundboardStore.FILE_NAME)
        val _ = corruptFile.parentFile?.mkdirs()
        corruptFile.writeText("{not valid json", Charsets.UTF_8)
        val recovered = store.load("agni_corrupt")
        assertTrue(recovered.favoriteIds.isEmpty())
        assertFalse(recovered.quickStripVisible)

        // Account and grid clearing remove persisted directories cleanly.
        val _ = store.setFavorite("osgrid_other", g1, true)
        assertTrue(store.clearAccount("agni_corrupt"))
        assertEquals(1, store.clearGrid("agni"))
        assertTrue(store.load("agni_user").favoriteIds.isEmpty())
        assertEquals(listOf(g1), store.load("osgrid_other").favoriteIds)
    }
}
