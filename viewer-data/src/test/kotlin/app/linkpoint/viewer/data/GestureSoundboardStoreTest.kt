package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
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

    @Test
    fun canonicalCustomGridScopesIsolateClearGridClearAccountAndPerGridBytes() {
        val root = tempFolder.newFolder("soundboard_canonical")
        val store = GestureSoundboardStore(root)

        val customGridA = GridCacheKey.fromIdentity("custom_a", "https://grid-a.example.org/login")
        val customGridB = GridCacheKey.fromIdentity("custom_b", "https://grid-b.example.org/login")
        val accountHashA1 = "a".repeat(64)
        val accountHashA2 = "b".repeat(64)
        val accountHashB1 = "c".repeat(64)
        val agniHash = "d".repeat(64)

        val scopeA1 = "${customGridA}_$accountHashA1"
        val scopeA2 = "${customGridA}_$accountHashA2"
        val scopeB1 = "${customGridB}_$accountHashB1"
        val scopeAgni = "agni_$agniHash"

        assertTrue(scopeA1.length > 64)
        assertTrue(GestureSoundboardStore.matchesGrid(scopeA1, customGridA))
        assertFalse(GestureSoundboardStore.matchesGrid(scopeA1, customGridB))
        assertFalse(GestureSoundboardStore.matchesGrid(scopeA1, "agni"))
        assertTrue(GestureSoundboardStore.matchesGrid(scopeAgni, "agni"))

        val g1 = UUID.randomUUID()
        val g2 = UUID.randomUUID()
        val _ = store.setFavorite(scopeA1, g1, true)
        val _ = store.setFavorite(scopeA2, g2, true)
        val _ = store.setFavorite(scopeB1, g1, true)
        val _ = store.setFavorite(scopeAgni, g2, true)

        // Canonical directory names preserve the hyphenated grid key and 64-hex hash.
        assertTrue(File(File(root, scopeA1), GestureSoundboardStore.FILE_NAME).isFile)
        assertTrue(File(File(root, scopeA2), GestureSoundboardStore.FILE_NAME).isFile)

        val expectedA1Bytes = File(File(root, scopeA1), GestureSoundboardStore.FILE_NAME).length()
        val expectedA2Bytes = File(File(root, scopeA2), GestureSoundboardStore.FILE_NAME).length()
        val expectedB1Bytes = File(File(root, scopeB1), GestureSoundboardStore.FILE_NAME).length()
        val expectedAgniBytes = File(File(root, scopeAgni), GestureSoundboardStore.FILE_NAME).length()
        val bytesBefore = store.perGridBytesOnDisk()
        assertEquals(expectedA1Bytes + expectedA2Bytes, bytesBefore[customGridA])
        assertEquals(expectedB1Bytes, bytesBefore[customGridB])
        assertEquals(expectedAgniBytes, bytesBefore["agni"])

        // clearAccount removes only the targeted canonical scope.
        assertTrue(store.clearAccount(scopeA1))
        assertTrue(store.load(scopeA1).favoriteIds.isEmpty())
        assertEquals(listOf(g2), store.load(scopeA2).favoriteIds)
        assertEquals(expectedA2Bytes, store.perGridBytesOnDisk()[customGridA])

        // clearGrid removes remaining customGridA scopes without touching customGridB or agni.
        assertEquals(1, store.clearGrid(customGridA))
        assertTrue(store.load(scopeA2).favoriteIds.isEmpty())
        assertEquals(listOf(g1), store.load(scopeB1).favoriteIds)
        assertEquals(listOf(g2), store.load(scopeAgni).favoriteIds)

        val bytesAfter = store.perGridBytesOnDisk()
        assertEquals(null, bytesAfter[customGridA])
        assertEquals(expectedB1Bytes, bytesAfter[customGridB])
        assertEquals(expectedAgniBytes, bytesAfter["agni"])
    }

    @Test
    fun legacyHashedDirectoryFallsBackOnLoadMigratesOnWriteAndClearsOnClearAccount() {
        val root = tempFolder.newFolder("soundboard_legacy")
        val store = GestureSoundboardStore(root)

        val customGrid = GridCacheKey.fromIdentity("legacy_grid", "https://legacy.example.org/login")
        val canonicalScope = "${customGrid}_${"e".repeat(64)}"
        val legacyDir = File(root, GridCacheKey.sanitize(canonicalScope))
        val canonicalDir = File(root, GestureSoundboardStore.sanitizeScope(canonicalScope))
        assertFalse(legacyDir == canonicalDir)

        val g1 = UUID.randomUUID()
        val g2 = UUID.randomUUID()
        val _ = legacyDir.mkdirs()
        File(legacyDir, GestureSoundboardStore.FILE_NAME).writeText(
            GestureSoundboardCodec.encode(GestureSoundboardState(favoriteIds = listOf(g1), quickStripVisible = true)),
            Charsets.UTF_8,
        )

        // load() falls back to the legacy hashed directory when canonical directory is absent.
        val loaded = store.load(canonicalScope)
        assertEquals(listOf(g1), loaded.favoriteIds)
        assertTrue(loaded.quickStripVisible)

        // Mutating writes to the canonical directory and cleans up the legacy hashed directory.
        val _ = store.setFavorite(canonicalScope, g2, true)
        assertTrue(File(canonicalDir, GestureSoundboardStore.FILE_NAME).isFile)
        assertFalse(legacyDir.exists())
        assertEquals(listOf(g2, g1), store.load(canonicalScope).favoriteIds)

        // Recreate legacy directory alongside canonical directory; clearAccount removes both.
        val _ = legacyDir.mkdirs()
        File(legacyDir, GestureSoundboardStore.FILE_NAME).writeText(
            GestureSoundboardCodec.encode(GestureSoundboardState(favoriteIds = listOf(g1))),
            Charsets.UTF_8,
        )
        assertTrue(store.clearAccount(canonicalScope))
        assertFalse(canonicalDir.exists())
        assertFalse(legacyDir.exists())
        assertTrue(store.load(canonicalScope).favoriteIds.isEmpty())
    }

    @Test
    fun warmReadsHitInMemoryCacheEvictLruAndInvalidateOnClearAndReclaim() {
        val root = tempFolder.newFolder("soundboard_cache")
        val store = GestureSoundboardStore(root)
        val g1 = UUID.randomUUID()
        val g2 = UUID.randomUUID()

        val _ = store.setFavorite("agni_acc0", g1, true)
        val readsAfterWrite = store.diskReadCountForTest
        val warm1 = store.load("agni_acc0")
        val warm2 = store.load("agni_acc0")
        assertEquals(listOf(g1), warm1.favoriteIds)
        assertEquals(warm1, warm2)
        assertEquals("Warm reads should hit in-memory cache", readsAfterWrite, store.diskReadCountForTest)

        // Populate 16 more accounts so acc0 is evicted from the 16-entry LRU cache.
        for (i in 1..15) {
            val _ = store.setFavorite("agni_acc$i", g1, true)
        }
        val _ = store.setFavorite("osgrid_acc16", g2, true)
        val readsBeforeEvictedReload = store.diskReadCountForTest
        val reloadedAcc0 = store.load("agni_acc0")
        assertEquals(listOf(g1), reloadedAcc0.favoriteIds)
        assertEquals(
            "Evicted account should reload from disk",
            readsBeforeEvictedReload + 1,
            store.diskReadCountForTest,
        )

        // clearAccount invalidates the cached snapshot.
        assertTrue(store.clearAccount("agni_acc0"))
        assertTrue(store.load("agni_acc0").favoriteIds.isEmpty())

        // clearGrid invalidates all cached snapshots for that grid while keeping other grids cached.
        assertEquals(15, store.clearGrid("agni"))
        assertTrue(store.load("agni_acc1").favoriteIds.isEmpty())
        assertTrue(store.load("agni_acc15").favoriteIds.isEmpty())
        assertEquals(listOf(g2), store.load("osgrid_acc16").favoriteIds)

        // reclaimBytes invalidates reclaimed accounts from the cache.
        val reclaimed = store.reclaimBytes(Long.MAX_VALUE)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertTrue(store.load("osgrid_acc16").favoriteIds.isEmpty())
    }
}
