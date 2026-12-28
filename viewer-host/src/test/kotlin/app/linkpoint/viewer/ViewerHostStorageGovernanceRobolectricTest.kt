package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.PerformanceDeckConfig
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ShoppingWishlistSnapshot
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Governance test verifying that all eight user-data stores in `:viewer-data` are registered with
 * [AssetCacheManager] in [createViewerHostAssetCacheManager], report non-zero bytes in
 * `CacheOverview`, are preserved across manual clears, and reclaim non-zero bytes during a Tier 4
 * `LOW_DISK_SPACE` emergency sweep.
 */
@RunWith(RobolectricTestRunner::class)
class ViewerHostStorageGovernanceRobolectricTest {

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("storage_gov_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.CONSTRAINED)).also { createdHosts += it }
    }

    @Test
    fun allEightGovernedStoresAreRegisteredPreservedOnManualClearAndReclaimUnderLowDisk() {
        val host = createHost()
        val inactiveScope = "osgrid_${"d".repeat(64)}"
        val objId = UUID.randomUUID()
        val gestureId = UUID.randomUUID()

        // Seed all 8 governed stores on disk.
        host.runtime.hopItineraryStoreRef!!.save(
            inactiveScope,
            HopItinerarySnapshot(
                itineraries = listOf(
                    HopItinerary(
                        id = "hop-1",
                        name = "Governance Tour",
                        stops = listOf(HopItineraryStop(id = "stop-1", title = "Start", regionName = "Agni")),
                        createdAtMs = 1_000L,
                        updatedAtMs = 1_000L,
                    ),
                ),
            ),
        )
        val _ = host.runtime.rentLeaseStoreRef!!.upsert(
            inactiveScope,
            RentLeaseRecord(
                id = "lease-1",
                rentBoxName = "Governance Box",
                regionName = "Agni",
                expiryTimeUtcMs = 2_000_000L,
            ),
        )
        val _ = host.runtime.spatialPinStoreRef!!.upsertPin(
            inactiveScope,
            SpatialPin(
                id = UUID.randomUUID(),
                gridScope = "osgrid",
                regionName = "Agni",
                x = 128f,
                y = 128f,
                z = 30f,
                title = "Governance Pin",
                note = "Test note",
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )
        val _ = host.runtime.performanceDeckStoreRef!!.save(
            inactiveScope,
            PerformanceDeckConfig(announceChannel = 5, autoAnnounceEnabled = true),
        )
        val _ = host.runtime.gestureSoundboardStoreRef!!.setFavorite(inactiveScope, gestureId, true)
        val _ = host.runtime.scriptDialogShortcutsStoreRef!!.togglePinnedButton(
            inactiveScope,
            objId,
            "GovernanceHUD",
            null,
            "Go",
            nowMs = 1_000L,
        )
        host.runtime.shoppingWishlistStore.save(
            inactiveScope,
            ShoppingWishlistSnapshot(
                items = listOf(
                    ShoppingWishlistItem(
                        id = "wish-1",
                        title = "Governance Boots",
                        priceLinden = 250,
                        regionName = "Shop",
                        createdAtMs = 1_000L,
                        updatedAtMs = 1_000L,
                    ),
                ),
            ),
        )
        val _ = host.runtime.streamLibraryStoreRef!!.save(
            StreamLibrarySnapshot(
                bookmarks = listOf(
                    StreamBookmark(
                        id = "bm-1",
                        label = "Governance Radio",
                        url = "https://radio.example.com/stream",
                        createdAtMs = 1_000L,
                    ),
                ),
            ),
        )

        val expectedContributorIds = listOf(
            AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES,
            AssetCacheManager.CONTRIBUTOR_RENT_LEASES,
            AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS,
            AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK,
            AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD,
            AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS,
            AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLIST,
            AssetCacheManager.CONTRIBUTOR_STREAM_LIBRARY,
        )

        val overviewBefore = host.assetCache.overview()
        for (id in expectedContributorIds) {
            val bytes = overviewBefore.externalContributorBytes[id] ?: 0L
            assertTrue("Expected contributor '$id' to report > 0 bytes in CacheOverview, got $bytes", bytes > 0L)
        }

        // Manual clear must leave all 8 PRESERVED_ON_MANUAL_CLEAR stores intact.
        host.assetCache.clearAll()
        val afterManualClear = host.assetCache.overview()
        for (id in expectedContributorIds) {
            val bytes = afterManualClear.externalContributorBytes[id] ?: 0L
            assertTrue("Expected contributor '$id' to be preserved on manual clear, got $bytes", bytes > 0L)
        }

        // Trigger a Tier 4 LOW_DISK_SPACE emergency sweep by setting an unreachable minFreeDiskBytes floor.
        host.assetCache.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 4L,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
        )
        val purgeSummary = host.assetCache.autoPurgeIfNeeded(forceSweep = true)
        assertEquals(PurgeReason.LOW_DISK_SPACE, purgeSummary.reason)
        assertTrue("Expected Tier 4 LOW_DISK_SPACE sweep to reclaim bytes", purgeSummary.bytesFreed > 0L)

        val overviewAfter = host.assetCache.overview()
        for (id in expectedContributorIds) {
            val beforeBytes = overviewBefore.externalContributorBytes[id] ?: 0L
            val afterBytes = overviewAfter.externalContributorBytes[id] ?: 0L
            assertTrue(
                "Expected contributor '$id' to reclaim bytes under LOW_DISK_SPACE (before=$beforeBytes, after=$afterBytes)",
                afterBytes < beforeBytes,
            )
        }
    }
}
