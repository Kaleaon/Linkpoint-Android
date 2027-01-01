package app.linkpoint.viewer.data

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class OutfitLookbookStoreBatchDeleteTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun deleteOutfitsRemovesAllFilesAndRewritesPrefsAtMostOnceRegardlessOfBatchSize() {
        val baseApp = ApplicationProvider.getApplicationContext<Application>()
        val metadataLoads = AtomicInteger(0)
        val metadataSaves = AtomicInteger(0)
        val pinnedSaves = AtomicInteger(0)
        val countingContext = CountingSharedPrefsContext(
            base = baseApp,
            onGetString = { key ->
                if (key.startsWith(Prefs.KEY_OUTFIT_METADATA_PREFIX)) {
                    val _ = metadataLoads.incrementAndGet()
                }
            },
            onWriteKey = { key ->
                when {
                    key.startsWith(Prefs.KEY_OUTFIT_METADATA_PREFIX) -> {
                        val _ = metadataSaves.incrementAndGet()
                    }

                    key.startsWith(Prefs.KEY_OUTFIT_PINNED_PREFIX) -> {
                        val _ = pinnedSaves.incrementAndGet()
                    }
                }
            },
        )
        val prefs = Prefs(countingContext)
        val rootDir = tempFolder.newFolder("lookbook_batch_delete")
        val store = OutfitLookbookStore(rootDir, prefs)
        val scope = prefs.canonicalAccountScope(Grid.AGNI.key, "Batch Resident")

        val deleteIds = (1..10).map { UUID.randomUUID() }
        val keepId = UUID.randomUUID()
        val allIds = deleteIds + keepId

        // Seed thumbnails, sidecars, appearance snapshots, metadata, and pins for all 11 outfits.
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        try {
            for ((idx, id) in allIds.withIndex()) {
                assertTrue(store.saveSyncedThumbnail(scope, id, UUID.randomUUID(), bmp))
                assertTrue(
                    store.saveAppearanceSnapshot(
                        accountScope = scope,
                        snapshot = OutfitAppearanceSnapshot(
                            folderId = id,
                            gridKey = Grid.AGNI.key,
                            capturedAtMs = 1_000L + idx,
                            avatarId = UUID.randomUUID(),
                            visualParams = byteArrayOf(1, 2, 3),
                        ),
                    ),
                )
                val _ = store.setPinned(scope, id, pinned = true)
            }
        } finally {
            bmp.recycle()
        }
        store.saveOutfitMetadata(
            scope,
            allIds.mapIndexed { idx, id ->
                CachedOutfitMetadata(folderId = id, name = "Outfit $idx", itemCount = 0)
            },
        )

        // Reset counters before invoking batched deleteOutfits.
        metadataLoads.set(0)
        metadataSaves.set(0)
        pinnedSaves.set(0)

        val remainingPinned = store.deleteOutfits(scope, deleteIds)

        assertEquals(setOf(keepId), remainingPinned)
        assertEquals("Expected exactly 1 loadCachedOutfitMetadata call", 1, metadataLoads.get())
        assertEquals("Expected at most 1 saveCachedOutfitMetadata call", 1, metadataSaves.get())
        assertEquals("Expected at most 1 savePinnedOutfitIds call", 1, pinnedSaves.get())

        val remainingMeta = store.loadOutfitMetadata(scope)
        assertEquals(listOf(keepId), remainingMeta.map { it.folderId })

        for (deletedId in deleteIds) {
            assertFalse("Thumbnail must be deleted for $deletedId", store.hasThumbnail(scope, deletedId))
            assertFalse("Appearance snapshot must be deleted for $deletedId", store.hasAppearanceSnapshot(scope, deletedId))
            val sidecar = File(File(rootDir, OutfitLookbookStore.sanitizeScope(scope)), "$deletedId.asset_id")
            assertFalse("Sidecar must be deleted for $deletedId", sidecar.exists())
        }
        assertTrue("Kept outfit thumbnail must remain", store.hasThumbnail(scope, keepId))
        assertTrue("Kept outfit snapshot must remain", store.hasAppearanceSnapshot(scope, keepId))
        val keptSidecar = File(File(rootDir, OutfitLookbookStore.sanitizeScope(scope)), "$keepId.asset_id")
        assertTrue("Kept outfit sidecar must remain", keptSidecar.exists())
    }

    @Test
    fun deleteOutfitsSkipsPrefsWritesWhenMetadataAndPinsUnchanged() {
        val baseApp = ApplicationProvider.getApplicationContext<Application>()
        val metadataLoads = AtomicInteger(0)
        val metadataSaves = AtomicInteger(0)
        val pinnedSaves = AtomicInteger(0)
        val countingContext = CountingSharedPrefsContext(
            base = baseApp,
            onGetString = { key ->
                if (key.startsWith(Prefs.KEY_OUTFIT_METADATA_PREFIX)) {
                    val _ = metadataLoads.incrementAndGet()
                }
            },
            onWriteKey = { key ->
                when {
                    key.startsWith(Prefs.KEY_OUTFIT_METADATA_PREFIX) -> {
                        val _ = metadataSaves.incrementAndGet()
                    }

                    key.startsWith(Prefs.KEY_OUTFIT_PINNED_PREFIX) -> {
                        val _ = pinnedSaves.incrementAndGet()
                    }
                }
            },
        )
        val prefs = Prefs(countingContext)
        val store = OutfitLookbookStore(tempFolder.newFolder("lookbook_noop_writes"), prefs)
        val scope = prefs.canonicalAccountScope(Grid.AGNI.key, "Unpinned Resident")

        val unknownIds = listOf(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        val remaining = store.deleteOutfits(scope, unknownIds)

        assertTrue(remaining.isEmpty())
        assertEquals(1, metadataLoads.get())
        assertEquals(0, metadataSaves.get())
        assertEquals(0, pinnedSaves.get())
    }

    private class CountingSharedPrefsContext(
        base: Context,
        private val onGetString: (String) -> Unit,
        private val onWriteKey: (String) -> Unit,
    ) : ContextWrapper(base) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
            val delegate = super.getSharedPreferences(name, mode)
            return CountingSharedPreferences(delegate, onGetString, onWriteKey)
        }
    }

    private class CountingSharedPreferences(
        private val delegate: SharedPreferences,
        private val onGetString: (String) -> Unit,
        private val onWriteKey: (String) -> Unit,
    ) : SharedPreferences by delegate {
        override fun getString(key: String?, defValue: String?): String? {
            if (key != null) onGetString(key)
            return delegate.getString(key, defValue)
        }

        override fun edit(): SharedPreferences.Editor = CountingEditor(delegate.edit(), onWriteKey)
    }

    private class CountingEditor(
        private val delegate: SharedPreferences.Editor,
        private val onWriteKey: (String) -> Unit,
    ) : SharedPreferences.Editor by delegate {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) onWriteKey(key)
            val _ = delegate.putString(key, value)
            return this
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            if (key != null) onWriteKey(key)
            val _ = delegate.putStringSet(key, values)
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) onWriteKey(key)
            val _ = delegate.remove(key)
            return this
        }
    }
}
