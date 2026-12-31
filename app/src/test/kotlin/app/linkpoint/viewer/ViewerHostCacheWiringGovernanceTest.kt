package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageReclaimPolicy
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.viewer.data.FileBackedPrefsBlobStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.RegionTrackerSnapshot
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.host.AppViewerHostBridge
import app.linkpoint.viewer.ui.TrackedRegionEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.UUID

/**
 * Automated wiring guardrail verifying that every external storage contributor registered in
 * `ViewerHostCacheWiring` (with full `AppViewerHostBridge` installation) either provides an
 * [ExternalStorageReclaimPolicy.Reclaimable] Tier 4 reclaimer or is explicitly allowlisted as
 * [ExternalStorageReclaimPolicy.Exempt], and that `GroupNoticeComposerStore` (shared with
 * `ScheduledGroupNoticeCoordinator`) and `StreamLibraryStore` participate end-to-end in cache
 * overview accounting and `LOW_DISK_SPACE` emergency reclamation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostCacheWiringGovernanceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        AppViewerHostBridge.installIfNeeded()
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        ViewerService.isRunning = false
        ViewerService.stopPending = false
    }

    @Test
    fun allViewerHostCacheContributorsHaveReclaimersOrAllowlistedExemptions() {
        val sp = app.getSharedPreferences("cache_wiring_guard_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val contributors = host.caches.registeredExternalStorageContributors()
        assertTrue("Expected external storage contributors to be registered", contributors.isNotEmpty())

        // No duplicate contributor IDs.
        val ids = contributors.map { it.id }
        assertEquals(
            "Duplicate external storage contributor IDs detected: ${ids.groupingBy { it }.eachCount().filterValues { it > 1 }}",
            ids.size,
            ids.toSet().size,
        )

        // Only explicitly allowlisted contributors may be Exempt; all others must be Reclaimable.
        val exemptAllowlist = setOf(
            AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX,
        )
        for (contributor in contributors) {
            when (val policy = contributor.reclaimPolicy) {
                is ExternalStorageReclaimPolicy.Reclaimable -> Unit

                is ExternalStorageReclaimPolicy.Exempt -> {
                    assertTrue(
                        "Contributor '${contributor.id}' is Exempt ('${policy.reason}') but not in allowlist $exemptAllowlist",
                        contributor.id in exemptAllowlist,
                    )
                }
            }
        }

        // All 14 bounded user-authored stores must be registered as PRESERVED_ON_MANUAL_CLEAR + Reclaimable.
        val expectedBoundedPreservedIds = setOf(
            AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES,
            AssetCacheManager.CONTRIBUTOR_RENT_LEASES,
            AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS,
            AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK,
            AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD,
            AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS,
            AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS,
            AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS,
            AssetCacheManager.CONTRIBUTOR_INVENTORY_SMART_COLLECTIONS,
            AssetCacheManager.CONTRIBUTOR_INVENTORY_ITEM_TAGS,
            AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT,
            AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER,
            AssetCacheManager.CONTRIBUTOR_STREAM_LIBRARY,
            AssetCacheManager.CONTRIBUTOR_REGION_TRACKER,
        )
        val byId = contributors.associateBy { it.id }
        for (id in expectedBoundedPreservedIds) {
            val contributor = byId[id]
            assertNotNull("Expected contributor '$id' to be registered in ViewerHostCacheWiring", contributor)
            assertEquals(
                "Contributor '$id' must preserve user data on manual clear",
                ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                contributor!!.clearLifecycle,
            )
            assertTrue(
                "Contributor '$id' must provide a Tier 4 Reclaimable policy",
                contributor.reclaimPolicy is ExternalStorageReclaimPolicy.Reclaimable,
            )
        }
    }

    @Test
    fun groupNoticeComposerAndStreamLibraryAccountAndReclaimUnderLowDiskSpace() {
        val sp = app.getSharedPreferences("cache_wiring_e2e_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val composerStore = ScheduledGroupNoticeCoordinator.store(app)

        val streamFile = StreamLibraryStore.defaultFile(app)
        if (streamFile.exists()) {
            val _ = streamFile.delete()
        }
        val streamSeed = StreamLibraryStore(streamFile)
        assertTrue(
            streamSeed.save(
                StreamLibrarySnapshot(
                    bookmarks = listOf(
                        StreamBookmark(
                            id = "bm-1",
                            label = "Radio One ${"r".repeat(160)}",
                            url = "https://radio1.example.com/stream",
                            createdAtMs = 100L,
                            lastPlayedAtMs = 100L,
                        ),
                    ),
                ),
            ),
        )
        val _ = composerStore.scheduleNotice(
            ScheduledGroupNotice(
                id = "sent-notice-${UUID.randomUUID()}",
                accountScope = "agni_other",
                groupId = UUID.randomUUID().toString(),
                groupName = "Test Group",
                subject = "Old Announcement",
                body = "Archived ${"x".repeat(256)}",
                scheduledAtMs = 1_000L,
                status = ScheduledNoticeStatus.SENT,
                sentAtMs = 1_001L,
            ),
        )

        val expectedComposerBytes = composerStore.totalBytesOnDisk()
        val expectedStreamBytes = streamSeed.totalBytesOnDisk()
        assertTrue(expectedComposerBytes > 0L)
        assertTrue(expectedStreamBytes > 0L)

        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_e2e")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val overview = host.caches.overview()
        assertEquals(
            expectedComposerBytes,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER],
        )
        assertEquals(
            expectedStreamBytes,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_STREAM_LIBRARY],
        )
        assertTrue(host.caches.allGridsTotalBytesUsed() >= expectedComposerBytes + expectedStreamBytes)

        // Tier 2a cache limit reclamation preserves both stores.
        val tier2a = host.caches.reclaimBytes(
            bytesToFree = expectedComposerBytes + expectedStreamBytes,
        )
        assertEquals(expectedComposerBytes, composerStore.totalBytesOnDisk())
        assertEquals(expectedStreamBytes, streamSeed.totalBytesOnDisk())
        assertTrue(tier2a.bytesFreed >= 0L)

        // Tier 4 LOW_DISK_SPACE reclaims both stores.
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val tier4 = host.caches.autoPurgeIfNeeded(nowMs = 1_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, tier4.reason)
        assertTrue(tier4.bytesFreed >= expectedComposerBytes + expectedStreamBytes)
        assertEquals(0L, composerStore.totalBytesOnDisk())
        assertEquals(0L, streamSeed.totalBytesOnDisk())
        assertTrue(host.parcelAudio.bookmarks.value.isEmpty())
    }

    @Test
    fun regionTrackerStoreAccountsAndReclaimsUnderLowDiskSpace() {
        val sp = app.getSharedPreferences("cache_wiring_tracker_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_tracker")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val activeGridKey = host.caches.activeGridKey()
        val canonicalScope = "${activeGridKey}_${"a".repeat(64)}"
        val fallbackScope = "legacy-region-tracker-${UUID.randomUUID()}"
        val snapshot = RegionTrackerSnapshot(
            entries = listOf(
                TrackedRegionEntry(
                    regionName = "Caledon Oxbridge",
                    customLabel = "Friday Jazz Club ${"r".repeat(40)}",
                    lastGridX = 1005,
                    lastGridY = 1006,
                    addedAtMs = 1_000L,
                ),
            ),
        )
        host.regionTrackerStore.save(canonicalScope, snapshot)
        host.regionTrackerStore.save(fallbackScope, snapshot)

        val expectedPerGridBytes = host.regionTrackerStore.perGridBytesOnDisk()[activeGridKey] ?: 0L
        val expectedSharedBytes = host.regionTrackerStore.sharedLegacyBytesOnDisk()
        val expectedTotalBytes = host.regionTrackerStore.totalBytesOnDisk()
        assertTrue(expectedPerGridBytes > 0L)
        assertTrue(expectedSharedBytes > 0L)
        assertEquals(expectedPerGridBytes + expectedSharedBytes, expectedTotalBytes)

        val overview = host.caches.overview()
        assertEquals(
            expectedTotalBytes,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_REGION_TRACKER],
        )
        assertEquals(
            expectedSharedBytes,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_REGION_TRACKER],
        )
        assertTrue(overview.activeGridBytesUsed >= expectedPerGridBytes)
        assertTrue(host.caches.allGridsTotalBytesUsed() >= expectedTotalBytes)

        // Tier 2a cache limit reclamation preserves RegionTrackerStore.
        val tier2a = host.caches.reclaimBytes(bytesToFree = expectedTotalBytes)
        assertEquals(expectedTotalBytes, host.regionTrackerStore.totalBytesOnDisk())
        assertTrue(tier2a.bytesFreed >= 0L)

        // Tier 4 LOW_DISK_SPACE reclaims RegionTrackerStore.
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val tier4 = host.caches.autoPurgeIfNeeded(nowMs = 2_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, tier4.reason)
        assertTrue(tier4.bytesFreed >= expectedTotalBytes)
        assertEquals(0L, host.regionTrackerStore.totalBytesOnDisk())
    }
}
