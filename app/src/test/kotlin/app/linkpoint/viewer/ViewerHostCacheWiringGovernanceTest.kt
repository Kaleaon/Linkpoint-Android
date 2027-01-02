package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageReclaimPolicy
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.FileBackedPrefsBlobStore
import app.linkpoint.viewer.data.GroupTitleAssignment
import app.linkpoint.viewer.data.GroupTitleRegionRuleReducer
import app.linkpoint.viewer.data.GroupTitleRegionRulesSnapshot
import app.linkpoint.viewer.data.MerchantReplyTemplate
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.RegionTrackerSnapshot
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.data.ScriptRevisionKey
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.host.AppViewerHostBridge
import app.linkpoint.viewer.ui.SoundStudioChunkStager
import app.linkpoint.viewer.ui.TrackedRegionEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.StandardWatchEventKinds
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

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
    private val stagedSafTokens = mutableListOf<String>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        AppViewerHostBridge.installIfNeeded()
        SafPendingActionStore.updateMaxTotalBytes(SafPendingActionStore.DEFAULT_MAX_TOTAL_BYTES)
        val _ = SafPendingActionStore.stageDir(app.cacheDir).deleteRecursively()
        val _ = SoundStudioChunkStager.stagingDir(app.cacheDir).deleteRecursively()
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        for (token in stagedSafTokens) {
            val _ = SafPendingActionStore.discardStagedFile(app.cacheDir, token)
        }
        stagedSafTokens.clear()
        SafPendingActionStore.updateMaxTotalBytes(SafPendingActionStore.DEFAULT_MAX_TOTAL_BYTES)
        val _ = SafPendingActionStore.stageDir(app.cacheDir).deleteRecursively()
        val _ = SoundStudioChunkStager.stagingDir(app.cacheDir).deleteRecursively()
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

        // All 20 bounded user-authored stores must be registered as PRESERVED_ON_MANUAL_CLEAR + Reclaimable.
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
            AssetCacheManager.CONTRIBUTOR_SCRIPT_REVISIONS,
            AssetCacheManager.CONTRIBUTOR_MERCHANT_REPLY_TEMPLATES,
            AssetCacheManager.CONTRIBUTOR_INCIDENT_EVIDENCE_LOCKER,
            AssetCacheManager.CONTRIBUTOR_EXPLORATION_PASSPORT,
            AssetCacheManager.CONTRIBUTOR_GROUP_TITLE_REGION_RULES,
            AssetCacheManager.CONTRIBUTOR_IM_INBOX_TRIAGE,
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

        // SAF staging must be registered as CLEARED_ON_ALL_GRIDS_CLEAR + Reclaimable with negative purgePriority.
        val safContributor = byId[AssetCacheManager.CONTRIBUTOR_SAF_PENDING_ACTIONS]
        assertNotNull("Expected SAF staging contributor to be registered in ViewerHostCacheWiring", safContributor)
        assertEquals(
            ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            safContributor!!.clearLifecycle,
        )
        assertTrue(
            "SAF staging contributor must have negative purgePriority so it reclaims before persistent stores",
            safContributor.purgePriority < 0,
        )
        assertTrue(
            "SAF staging contributor must provide a Reclaimable policy",
            safContributor.reclaimPolicy is ExternalStorageReclaimPolicy.Reclaimable,
        )

        // Vault and Auto Backup staging must be registered as CLEARED_ON_ALL_GRIDS_CLEAR + Reclaimable with negative purgePriority.
        val vaultStagingContributor = byId[AssetCacheManager.CONTRIBUTOR_VAULT_STAGING]
        assertNotNull("Expected vault staging contributor to be registered in ViewerHostCacheWiring", vaultStagingContributor)
        assertEquals(
            ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            vaultStagingContributor!!.clearLifecycle,
        )
        assertTrue(
            "Vault staging contributor must have negative purgePriority so it reclaims before persistent stores",
            vaultStagingContributor.purgePriority < 0,
        )
        assertTrue(
            "Vault staging contributor must provide a Reclaimable policy",
            vaultStagingContributor.reclaimPolicy is ExternalStorageReclaimPolicy.Reclaimable,
        )

        // Sound Studio chunk staging must be registered as CLEARED_ON_ALL_GRIDS_CLEAR + Reclaimable with negative purgePriority.
        val soundStudioContributor = byId[AssetCacheManager.CONTRIBUTOR_SOUND_STUDIO_CHUNKS]
        assertNotNull("Expected sound studio chunks contributor to be registered in ViewerHostCacheWiring", soundStudioContributor)
        assertEquals(
            ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            soundStudioContributor!!.clearLifecycle,
        )
        assertTrue(
            "Sound Studio chunks contributor must have negative purgePriority so it reclaims before persistent stores",
            soundStudioContributor.purgePriority < 0,
        )
        assertTrue(
            "Sound Studio chunks contributor must provide a Reclaimable policy",
            soundStudioContributor.reclaimPolicy is ExternalStorageReclaimPolicy.Reclaimable,
        )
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

    @Test
    fun explorationPassportStoreAccountsAndReclaimsUnderLowDiskSpace() {
        val sp = app.getSharedPreferences("cache_wiring_passport_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_passport")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host
        val _ = host.explorationPassportStore.clearAllGrids()

        val activeGridKey = host.caches.activeGridKey()
        val canonicalScope = "${activeGridKey}_${"c".repeat(64)}"
        val fallbackScope = "legacy-exploration-passport-${UUID.randomUUID()}"
        val _ = host.explorationPassportStore.recordVisit(
            accountScope = canonicalScope,
            gridX = 1030,
            gridY = 975,
            regionName = "SSPE1205 ${"p".repeat(64)}",
            visitedAtEpochMs = 1_000L,
        )
        val _ = host.explorationPassportStore.recordVisit(
            accountScope = fallbackScope,
            gridX = 998,
            gridY = 1002,
            regionName = "Ahern Legacy ${"q".repeat(64)}",
            visitedAtEpochMs = 2_000L,
        )

        val expectedPerGridBytes = host.explorationPassportStore.perGridBytesOnDisk()[activeGridKey] ?: 0L
        val expectedSharedBytes = host.explorationPassportStore.sharedLegacyBytesOnDisk()
        val expectedTotalBytes = host.explorationPassportStore.totalBytesOnDisk()
        assertTrue(expectedPerGridBytes > 0L)
        assertTrue(expectedSharedBytes > 0L)
        assertEquals(expectedPerGridBytes + expectedSharedBytes, expectedTotalBytes)

        val overview = host.caches.overview()
        assertEquals(
            expectedTotalBytes,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_EXPLORATION_PASSPORT],
        )
        assertEquals(
            expectedSharedBytes,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_EXPLORATION_PASSPORT],
        )
        assertTrue(overview.activeGridBytesUsed >= expectedPerGridBytes)
        assertTrue(host.caches.allGridsTotalBytesUsed() >= expectedTotalBytes)

        // Tier 2a cache limit reclamation preserves ExplorationPassportStore.
        val tier2a = host.caches.reclaimBytes(bytesToFree = expectedTotalBytes)
        assertEquals(expectedTotalBytes, host.explorationPassportStore.totalBytesOnDisk())
        assertTrue(tier2a.bytesFreed >= 0L)

        // Tier 4 LOW_DISK_SPACE reclaims ExplorationPassportStore.
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val tier4 = host.caches.autoPurgeIfNeeded(nowMs = 2_500_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, tier4.reason)
        assertTrue(tier4.bytesFreed >= expectedTotalBytes)
        assertEquals(0L, host.explorationPassportStore.totalBytesOnDisk())
    }

    @Test
    fun scriptRevisionsMerchantTemplatesAndSafStagingAccountAndReclaimUnderLowDiskSpace() {
        val sp = app.getSharedPreferences("cache_wiring_three_stores_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_three_stores")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val activeGridKey = host.caches.activeGridKey()
        val canonicalScope = "${activeGridKey}_${"b".repeat(64)}"
        val fallbackScope = "legacy-script-rev-${UUID.randomUUID()}"

        val scriptKey = ScriptRevisionKey.Inventory(UUID.randomUUID())
        assertNotNull(
            host.scriptRevisionStore.record(
                accountKey = canonicalScope,
                key = scriptKey,
                source = "default { state_entry() { llSay(0, \"${"a".repeat(256)}\"); } }",
                kind = ScriptRevisionKind.PRE_SAVE,
                target = "MONO",
                timestampMs = 1_000L,
            ),
        )
        assertNotNull(
            host.scriptRevisionStore.record(
                accountKey = fallbackScope,
                key = scriptKey,
                source = "default { state_entry() { llSay(0, \"${"b".repeat(256)}\"); } }",
                kind = ScriptRevisionKind.PRE_SAVE,
                target = "MONO",
                timestampMs = 2_000L,
            ),
        )

        assertTrue(
            host.merchantReplyTemplateStore.save(
                accountScope = canonicalScope,
                templates = listOf(
                    MerchantReplyTemplate(
                        id = "tpl-1",
                        label = "Redelivery",
                        body = "Redelivered ${"m".repeat(256)}",
                    ),
                ),
            ),
        )

        val activeSafToken = SafPendingActionStore.stageBytes(app.cacheDir, ByteArray(1024) { 1 })
        stagedSafTokens += activeSafToken
        val activeSafFile = requireNotNull(SafPendingActionStore.resolveStagedFile(app.cacheDir, activeSafToken))
        val staleSafToken = SafPendingActionStore.stageBytes(app.cacheDir, ByteArray(2048) { 2 })
        stagedSafTokens += staleSafToken
        SafPendingActionStore.unregisterActiveToken(staleSafToken)
        val staleSafFile = requireNotNull(SafPendingActionStore.resolveStagedFile(app.cacheDir, staleSafToken))

        val expectedScriptTotal = host.scriptRevisionStore.totalBytesOnDisk()
        val expectedScriptShared = host.scriptRevisionStore.sharedLegacyBytesOnDisk()
        val expectedTemplateTotal = host.merchantReplyTemplateStore.totalBytesOnDisk()
        val expectedSafTotal = SafPendingActionStore.stagedBytesUsed(app.cacheDir)
        assertTrue(expectedScriptTotal > 0L)
        assertTrue(expectedScriptShared > 0L)
        assertTrue(expectedTemplateTotal > 0L)
        assertEquals(3072L, expectedSafTotal)

        val overview = host.caches.overview()
        assertEquals(
            expectedScriptTotal,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SCRIPT_REVISIONS],
        )
        assertEquals(
            expectedScriptShared,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SCRIPT_REVISIONS],
        )
        assertEquals(
            expectedTemplateTotal,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_MERCHANT_REPLY_TEMPLATES],
        )
        assertEquals(
            expectedSafTotal,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SAF_PENDING_ACTIONS],
        )

        // Tier 4 LOW_DISK_SPACE reclaims stale SAF bytes, script revisions, and reply templates while preserving active SAF token.
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val tier4 = host.caches.autoPurgeIfNeeded(nowMs = 3_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, tier4.reason)
        assertTrue(tier4.bytesFreed >= 2048L + expectedScriptTotal + expectedTemplateTotal)
        assertFalse("Stale SAF payload must be reclaimed under LOW_DISK_SPACE", staleSafFile.exists())
        assertTrue("Active SAF payload must be preserved under LOW_DISK_SPACE", activeSafFile.exists())
        assertEquals(0L, host.scriptRevisionStore.totalBytesOnDisk())
        assertEquals(0L, host.merchantReplyTemplateStore.totalBytesOnDisk())
        assertEquals(1024L, SafPendingActionStore.stagedBytesUsed(app.cacheDir))

        val afterOverview = host.caches.overview()
        assertEquals(
            1024L,
            afterOverview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SAF_PENDING_ACTIONS],
        )
        assertEquals(
            0L,
            afterOverview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SCRIPT_REVISIONS] ?: 0L,
        )
        assertEquals(
            0L,
            afterOverview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_MERCHANT_REPLY_TEMPLATES] ?: 0L,
        )
    }

    @Test
    fun imInboxTriageStoreAccountsPerGridPreservesOnManualClearAndReclaimsInactiveUnderLowDiskSpace() {
        val sp = app.getSharedPreferences("cache_wiring_im_triage_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_im_triage")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val activeScope = host.activeAccountKey()
        val inactiveScope = "agni_${"0".repeat(64)}"
        val peerActive = UUID.randomUUID()
        val peerInactive = UUID.randomUUID()

        val _ = host.imInboxTriageStore.setPinned(activeScope, peerActive, pinned = true, nowMs = 2_000L)
        val _ = host.imInboxTriageStore.setPinned(inactiveScope, peerInactive, pinned = true, nowMs = 1_000L)
        val activeFile = host.imInboxTriageStore.indexFile(activeScope)
        val inactiveFile = host.imInboxTriageStore.indexFile(inactiveScope)
        assertTrue(inactiveFile.setLastModified(10_000L))
        assertTrue(activeFile.setLastModified(20_000L))

        val expectedTotal = host.imInboxTriageStore.totalBytesOnDisk()
        assertTrue(expectedTotal > 0L)

        val overview = host.caches.overview()
        assertEquals(
            expectedTotal,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_IM_INBOX_TRIAGE],
        )

        // Manual clear must preserve IM triage pins/snoozes/bookmarks.
        host.caches.clearAllGrids()
        assertTrue("Active IM triage file must be preserved on manual clear", activeFile.exists())
        assertTrue("Inactive IM triage file must be preserved on manual clear", inactiveFile.exists())

        // Tier 4 LOW_DISK_SPACE reclaims IM triage files under disk pressure.
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val tier4 = host.caches.autoPurgeIfNeeded(nowMs = 3_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, tier4.reason)
        assertFalse("Inactive IM triage file must be reclaimed under LOW_DISK_SPACE", inactiveFile.exists())
        assertEquals(0L, host.imInboxTriageStore.totalBytesOnDisk())
        assertEquals(
            0L,
            host.caches.overview().externalContributorBytes[AssetCacheManager.CONTRIBUTOR_IM_INBOX_TRIAGE] ?: 0L,
        )
    }

    @Test
    fun constrainedStartupCapsRuntimeReclassificationAndTrimMemorySweepSafStaleFiles() {
        val sp = app.getSharedPreferences("cache_wiring_tier_trim_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(
            sp = sp,
            deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
            blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_tier_trim")),
        )
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        // On DeviceTier.CONSTRAINED, all three stores start with constrained caps.
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT,
            host.scriptRevisionStore.maxRevisionsPerScript,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SCRIPT_REVISION_MAX_BYTES,
            host.scriptRevisionStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_MERCHANT_REPLY_TEMPLATE_MAX_BYTES,
            host.merchantReplyTemplateStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SAF_PENDING_ACTION_MAX_BYTES,
            SafPendingActionStore.maxTotalBytes,
        )

        // Runtime reclassification to STANDARD updates all three stores immediately.
        host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
        assertEquals(
            DeviceTierDefaults.DEFAULT_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT,
            host.scriptRevisionStore.maxRevisionsPerScript,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_SCRIPT_REVISION_MAX_BYTES,
            host.scriptRevisionStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_MERCHANT_REPLY_TEMPLATE_MAX_BYTES,
            host.merchantReplyTemplateStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_SAF_PENDING_ACTION_MAX_BYTES,
            SafPendingActionStore.maxTotalBytes,
        )

        // Runtime reclassification back to CONSTRAINED clamps caps immediately.
        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SCRIPT_REVISION_MAX_BYTES,
            host.scriptRevisionStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_MERCHANT_REPLY_TEMPLATE_MAX_BYTES,
            host.merchantReplyTemplateStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SAF_PENDING_ACTION_MAX_BYTES,
            SafPendingActionStore.maxTotalBytes,
        )

        // trimMemoryImpl removes expired inactive SAF files while preserving active SAF tokens.
        val activeToken = SafPendingActionStore.stageBytes(app.cacheDir, ByteArray(256) { 1 })
        stagedSafTokens += activeToken
        val activeFile = requireNotNull(SafPendingActionStore.resolveStagedFile(app.cacheDir, activeToken))
        assertTrue(activeFile.setLastModified(System.currentTimeMillis() - SafPendingActionStore.DEFAULT_TTL_MS - 60_000L))

        val expiredToken = SafPendingActionStore.stageBytes(app.cacheDir, ByteArray(256) { 2 })
        stagedSafTokens += expiredToken
        SafPendingActionStore.unregisterActiveToken(expiredToken)
        val expiredFile = requireNotNull(SafPendingActionStore.resolveStagedFile(app.cacheDir, expiredToken))
        assertTrue(expiredFile.setLastModified(System.currentTimeMillis() - SafPendingActionStore.DEFAULT_TTL_MS - 60_000L))

        val stageDir = SafPendingActionStore.stageDir(app.cacheDir)
        FileSystems.getDefault().newWatchService().use { watchService ->
            val _ = stageDir.toPath().register(watchService, StandardWatchEventKinds.ENTRY_DELETE)
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            if (expiredFile.exists()) {
                val key = watchService.poll(5L, TimeUnit.SECONDS)
                val _ = key?.pollEvents()
                val _ = key?.reset()
            }
        }
        assertFalse("trimMemory must remove expired inactive SAF staging file", expiredFile.exists())
        assertTrue("trimMemory must preserve active SAF staging file", activeFile.exists())
    }

    @Test
    fun everyViewerHostStorePropertyIsRegisteredInCacheWiringOrExplicitlyAllowlisted() {
        val sp = app.getSharedPreferences("cache_wiring_store_guard_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_store_guard")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val registeredIds = host.caches.registeredExternalStorageContributors().map { it.id }.toSet()

        val diskStoreContributorMap = mapOf(
            "chatLogStore" to AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
            "explorationPassportStore" to AssetCacheManager.CONTRIBUTOR_EXPLORATION_PASSPORT,
            "gestureSoundboardStore" to AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD,
            "groupNoticeComposerStore" to AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER,
            "groupNoticeDigestCacheStore" to AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST,
            "groupTitleRegionRuleStore" to AssetCacheManager.CONTRIBUTOR_GROUP_TITLE_REGION_RULES,
            "hopItineraryStore" to AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES,
            "hypergridPassportStore" to AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT,
            "imInboxTriageStore" to AssetCacheManager.CONTRIBUTOR_IM_INBOX_TRIAGE,
            "incidentEvidenceLockerStore" to AssetCacheManager.CONTRIBUTOR_INCIDENT_EVIDENCE_LOCKER,
            "inventoryItemTagStore" to AssetCacheManager.CONTRIBUTOR_INVENTORY_ITEM_TAGS,
            "inventorySmartCollectionStore" to AssetCacheManager.CONTRIBUTOR_INVENTORY_SMART_COLLECTIONS,
            "lindenLedgerStore" to AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER,
            "merchantReplyTemplateStore" to AssetCacheManager.CONTRIBUTOR_MERCHANT_REPLY_TEMPLATES,
            "notecardDraftStore" to AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS,
            "offlineInventorySnapshotStore" to AssetCacheManager.CONTRIBUTOR_INVENTORY_SNAPSHOTS,
            "offlineOutboxStore" to AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX,
            "outfitLookbookStore" to AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK,
            "performanceDeckStore" to AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK,
            "regionTrackerStore" to AssetCacheManager.CONTRIBUTOR_REGION_TRACKER,
            "rentLeaseStore" to AssetCacheManager.CONTRIBUTOR_RENT_LEASES,
            "scriptDialogShortcutsStore" to AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS,
            "scriptRevisionStore" to AssetCacheManager.CONTRIBUTOR_SCRIPT_REVISIONS,
            "shoppingWishlistStore" to AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS,
            "snapshotJournalStore" to AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS,
            "spatialPinStore" to AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS,
            "studioBuildSyncManifestStore" to AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC,
            "studioLocalAssetStore" to AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES,
            "trackJournalStore" to AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL,
        )

        // Strictly in-memory or SharedPreferences-backed stores (no dedicated disk directory).
        val nonDiskStoreAllowlist = setOf(
            "assetBlacklistStore",
            "chatDrafts",
            "chatNavigationState",
            "chatSentHistory",
            "dismissedImThreads",
            "mediaDomainFilterStore",
            "parcelVenueProfileStore",
            "parcelVideo",
            "scriptEditorDrafts",
        )

        val discoveredStores = LinkedHashMap<String, String>()
        for (method in ViewerHost::class.java.methods) {
            if (method.parameterCount != 0) continue
            if (!method.name.startsWith("get") || method.name.length <= 3) continue
            val returnSimpleName = method.returnType.simpleName
            if (!returnSimpleName.endsWith("Store")) continue
            val rawProp = method.name.removePrefix("get").substringBefore('$')
            val propName = rawProp.replaceFirstChar { it.lowercase(Locale.ROOT) }
            if (propName.endsWith("Ref")) continue
            discoveredStores[propName] = returnSimpleName
        }
        val runtimeClass = Class.forName("app.linkpoint.viewer.ViewerHostRuntime")
        for (field in runtimeClass.declaredFields) {
            val typeSimpleName = field.type.simpleName
            if (!typeSimpleName.endsWith("Store")) continue
            if (field.name.endsWith("Ref")) continue
            discoveredStores[field.name] = typeSimpleName
        }

        val unregistered = discoveredStores.filterKeys { name ->
            name !in diskStoreContributorMap && name !in nonDiskStoreAllowlist
        }
        assertTrue(
            "Unregistered *Store property(ies) on ViewerHost/ViewerHostRuntime: $unregistered. " +
                "Register each disk-backed store in ViewerHostCacheWiring.externalStorageContributors and add it to " +
                "diskStoreContributorMap in ViewerHostCacheWiringGovernanceTest, or add strictly in-memory/prefs stores " +
                "to nonDiskStoreAllowlist.",
            unregistered.isEmpty(),
        )

        for ((storeProp, contributorId) in diskStoreContributorMap) {
            assertTrue(
                "Mapped disk store '$storeProp' expects contributor '$contributorId' to be registered in ViewerHostCacheWiring",
                contributorId in registeredIds,
            )
        }
    }

    @Test
    fun fourLocalStoresAccountReclaimUnderLowDiskSpaceAndScaleOnConstrainedTier() {
        val sp = app.getSharedPreferences("cache_wiring_four_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_four")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val inactiveScope = "aditi_${"e".repeat(64)}"
        val _ = host.incidentEvidenceLockerStore.clearAccount(inactiveScope)
        val _ = host.explorationPassportStore.clearAccount(inactiveScope)
        host.groupTitleRegionRuleStore.clearAccount(inactiveScope)
        val _ = host.imInboxTriage.clearAccount(inactiveScope)

        val _ = requireNotNull(
            host.incidentEvidenceLockerStore.createDossier(
                accountScope = inactiveScope,
                source = IncidentEvidenceSource.MANUAL,
                summary = "Evidence governance test",
                j2kBytes = ByteArray(1_024) { 0x11 },
            ),
        )
        kotlinx.coroutines.runBlocking {
            host.incidentEvidenceLockerStore.flushPendingWrites()
        }
        val _ = host.explorationPassportStore.recordVisit(
            accountScope = inactiveScope,
            gridX = 1000,
            gridY = 1000,
            regionName = "GovernanceRegion",
            visitedAtEpochMs = 1_000L,
        )
        host.groupTitleRegionRuleStore.save(
            inactiveScope,
            GroupTitleRegionRuleReducer.assignRegion(
                GroupTitleRegionRulesSnapshot(),
                regionName = "GovernanceRegion",
                groupId = UUID.randomUUID(),
                roleId = UUID.randomUUID(),
            ),
        )
        host.imInboxTriage.bindAccount(inactiveScope)
        assertTrue(host.imInboxTriage.setPinned(UUID.randomUUID(), pinned = true))
        host.imInboxTriage.clearSessionState()

        val lockerBytes = host.incidentEvidenceLockerStore.totalBytesOnDisk()
        val passportBytes = host.explorationPassportStore.totalBytesOnDisk()
        val groupRuleBytes = host.groupTitleRegionRuleStore.totalBytesOnDisk()
        val triageBytes = host.imInboxTriage.totalBytesOnDisk()
        assertTrue(lockerBytes > 0L)
        assertTrue(passportBytes > 0L)
        assertTrue(groupRuleBytes > 0L)
        assertTrue(triageBytes > 0L)

        val totalSeeded = lockerBytes + passportBytes + groupRuleBytes + triageBytes
        assertTrue(host.caches.allGridsTotalBytesUsed() >= totalSeeded)

        // Constrained device-tier reclassification scales all four stores.
        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_INCIDENT_EVIDENCE_LOCKER_MAX_DOSSIERS_PER_ACCOUNT,
            host.incidentEvidenceLockerStore.maxDossiersPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_INCIDENT_EVIDENCE_LOCKER_MAX_BYTES,
            host.incidentEvidenceLockerStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_EXPLORATION_PASSPORT_MAX_ENTRIES_PER_ACCOUNT,
            host.explorationPassportStore.maxEntriesPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_EXPLORATION_PASSPORT_MAX_BYTES,
            host.explorationPassportStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_GROUP_TITLE_REGION_RULES_MAX_BYTES,
            host.groupTitleRegionRuleStore.maxTotalBytes,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_IM_INBOX_TRIAGE_MAX_BOOKMARKS_PER_ACCOUNT,
            host.imInboxTriage.maxBookmarksPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_IM_INBOX_TRIAGE_MAX_BYTES,
            host.imInboxTriage.maxTotalBytes,
        )

        // Tier 2a cache limit reclamation preserves all four user-authored stores.
        val _ = host.caches.reclaimBytes(bytesToFree = totalSeeded)
        assertEquals(lockerBytes, host.incidentEvidenceLockerStore.totalBytesOnDisk())
        assertEquals(passportBytes, host.explorationPassportStore.totalBytesOnDisk())
        assertEquals(groupRuleBytes, host.groupTitleRegionRuleStore.totalBytesOnDisk())
        assertEquals(triageBytes, host.imInboxTriage.totalBytesOnDisk())

        // Tier 4 LOW_DISK_SPACE emergency reclamation reclaims all four stores.
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val lowDisk = host.caches.autoPurgeIfNeeded(nowMs = 1_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, lowDisk.reason)
        assertTrue(lowDisk.bytesFreed >= totalSeeded)
        assertEquals(0L, host.incidentEvidenceLockerStore.totalBytesOnDisk())
        assertEquals(0L, host.explorationPassportStore.totalBytesOnDisk())
        assertEquals(0L, host.groupTitleRegionRuleStore.totalBytesOnDisk())
        assertEquals(0L, host.imInboxTriage.totalBytesOnDisk())
    }

    @Test
    fun incidentEvidenceLockerAndGroupTitleRegionRulesAccountAndReclaimUnderLowDiskSpace() {
        val sp = app.getSharedPreferences("cache_wiring_locker_group_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_locker_group")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val activeGridKey = host.caches.activeGridKey()
        val canonicalScope = "${activeGridKey}_${"d".repeat(64)}"
        val fallbackScope = "legacy-locker-group-${UUID.randomUUID()}"

        assertNotNull(
            host.incidentEvidenceLockerStore.createDossier(
                accountScope = canonicalScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                summary = "Canonical locker evidence",
                j2kBytes = ByteArray(1024) { 1 },
                thumbnailJpegBytes = ByteArray(256) { 2 },
            ),
        )
        assertNotNull(
            host.incidentEvidenceLockerStore.createDossier(
                accountScope = fallbackScope,
                source = IncidentEvidenceSource.MANUAL,
                summary = "Legacy locker evidence",
                j2kBytes = ByteArray(512) { 3 },
            ),
        )
        kotlinx.coroutines.runBlocking {
            host.incidentEvidenceLockerStore.flushPendingWrites()
        }

        val groupRulesSnapshot = GroupTitleRegionRuleReducer.assignRegion(
            GroupTitleRegionRuleReducer.setDefault(
                GroupTitleRegionRulesSnapshot(autoSwitchEnabled = true),
                GroupTitleAssignment(groupId = UUID.randomUUID(), roleId = UUID.randomUUID()),
            ),
            regionName = "Ahern",
            groupId = UUID.randomUUID(),
            roleId = UUID.randomUUID(),
        )
        host.groupTitleRegionRuleStore.save(canonicalScope, groupRulesSnapshot)
        host.groupTitleRegionRuleStore.save(fallbackScope, groupRulesSnapshot)

        val expectedLockerPerGrid = host.incidentEvidenceLockerStore.perGridBytesOnDisk()[activeGridKey] ?: 0L
        val expectedLockerShared = host.incidentEvidenceLockerStore.sharedLegacyBytesOnDisk()
        val expectedLockerTotal = host.incidentEvidenceLockerStore.totalBytesOnDisk()
        assertTrue(expectedLockerPerGrid > 0L)
        assertTrue(expectedLockerShared > 0L)
        assertEquals(expectedLockerPerGrid + expectedLockerShared, expectedLockerTotal)

        val expectedGroupRulesPerGrid = host.groupTitleRegionRuleStore.perGridBytesOnDisk()[activeGridKey] ?: 0L
        val expectedGroupRulesShared = host.groupTitleRegionRuleStore.sharedLegacyBytesOnDisk()
        val expectedGroupRulesTotal = host.groupTitleRegionRuleStore.totalBytesOnDisk()
        assertTrue(expectedGroupRulesPerGrid > 0L)
        assertTrue(expectedGroupRulesShared > 0L)
        assertEquals(expectedGroupRulesPerGrid + expectedGroupRulesShared, expectedGroupRulesTotal)

        val overview = host.caches.overview()
        assertEquals(
            expectedLockerTotal,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_INCIDENT_EVIDENCE_LOCKER],
        )
        assertEquals(
            expectedLockerShared,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_INCIDENT_EVIDENCE_LOCKER],
        )
        assertEquals(
            expectedGroupRulesTotal,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_TITLE_REGION_RULES],
        )
        assertEquals(
            expectedGroupRulesShared,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_TITLE_REGION_RULES],
        )
        assertTrue(overview.activeGridBytesUsed >= expectedLockerPerGrid + expectedGroupRulesPerGrid)
        assertTrue(host.caches.allGridsTotalBytesUsed() >= expectedLockerTotal + expectedGroupRulesTotal)

        // Tier 2a cache limit reclamation preserves both user-authored stores.
        val tier2a = host.caches.reclaimBytes(bytesToFree = expectedLockerTotal + expectedGroupRulesTotal)
        assertEquals(expectedLockerTotal, host.incidentEvidenceLockerStore.totalBytesOnDisk())
        assertEquals(expectedGroupRulesTotal, host.groupTitleRegionRuleStore.totalBytesOnDisk())
        assertTrue(tier2a.bytesFreed >= 0L)

        // Tier 4 LOW_DISK_SPACE reclaims both stores.
        host.caches.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val tier4 = host.caches.autoPurgeIfNeeded(nowMs = 4_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, tier4.reason)
        assertTrue(tier4.bytesFreed >= expectedLockerTotal + expectedGroupRulesTotal)
        assertEquals(0L, host.incidentEvidenceLockerStore.totalBytesOnDisk())
        assertEquals(0L, host.groupTitleRegionRuleStore.totalBytesOnDisk())

        val afterOverview = host.caches.overview()
        assertEquals(
            0L,
            afterOverview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_INCIDENT_EVIDENCE_LOCKER] ?: 0L,
        )
        assertEquals(
            0L,
            afterOverview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_TITLE_REGION_RULES] ?: 0L,
        )
    }

    @Test
    fun soundStudioChunksAccountReclaimAndSweepAcrossCacheLifecycle() {
        val sp = app.getSharedPreferences("cache_wiring_sound_chunks_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(tempFolder.newFolder("blobs_sound")))
        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()

        val activeChunk = SoundStudioChunkStager.stageChunk(
            cacheDir = app.cacheDir,
            suggestedName = "active_part_01.wav",
            wavBytes = ByteArray(2048) { 0x11 },
        )
        val _ = activeChunk.setLastModified(500L)
        val stagingRoot = SoundStudioChunkStager.stagingDir(app.cacheDir)
        val staleOld = File(stagingRoot, "orphan_old.wav").apply {
            writeBytes(ByteArray(3072) { 0x22 })
            val _ = setLastModified(1_000L)
        }
        val staleNewer = File(stagingRoot, "orphan_newer.wav").apply {
            writeBytes(ByteArray(4096) { 0x33 })
            val _ = setLastModified(2_000L)
        }

        try {
            val overview = host.caches.overview()
            assertEquals(
                2048L + 3072L + 4096L,
                overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SOUND_STUDIO_CHUNKS],
            )
            assertEquals(
                0L,
                overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL] ?: 0L,
            )

            // Low-disk reclamation reclaims stale WAVs oldest-first while preserving active staged chunks.
            val reclaimed = host.caches.reclaimBytes(bytesToFree = 3072L)
            assertTrue("Expected at least 3072 bytes reclaimed, got ${reclaimed.bytesFreed}", reclaimed.bytesFreed >= 3072L)
            assertFalse("Oldest stale sound chunk must be reclaimed first", staleOld.exists())
            assertTrue("Newer stale sound chunk remains after partial reclaim", staleNewer.isFile)
            assertTrue("Active staged sound chunk must be preserved during reclamation", activeChunk.isFile)

            // Startup sweep deletes remaining stale files while preserving active staged chunks.
            val swept = SoundStudioChunkStager.cleanupStaleFiles(cacheDir = app.cacheDir)
            assertEquals(1, swept)
            assertFalse("Startup sweep must delete remaining stale WAV", staleNewer.exists())
            assertTrue("Startup sweep must preserve active staged chunk", activeChunk.isFile)

            // Active grid cache clear sweeps orphaned sound studio chunks.
            val activeClearOrphan = File(stagingRoot, "orphan_active_clear.wav").apply {
                writeBytes(ByteArray(1024) { 0x44 })
            }
            host.clearAllCaches()
            val activeClearState = runBlocking {
                withTimeout(10_000L) {
                    host.cacheOperationState.first { it !is CacheOperationState.Running }
                }
            }
            assertTrue("Active grid cache clear should succeed: $activeClearState", activeClearState is CacheOperationState.Succeeded)
            assertFalse("Active grid cache clear must sweep orphaned sound chunk", activeClearOrphan.exists())
            assertTrue("Active staged chunk stays protected while registered", activeChunk.isFile)

            // Once unregistered, all-grids cache clear sweeps remaining WAV files and empty directory.
            SoundStudioChunkStager.unregisterActivePath(activeChunk.absolutePath)
            val allClearOrphan = File(stagingRoot, "orphan_all_clear.wav").apply {
                writeBytes(ByteArray(1024) { 0x55 })
            }
            host.clearAllGridCaches()
            val allClearState = runBlocking {
                withTimeout(10_000L) {
                    host.cacheOperationState.first { it !is CacheOperationState.Running }
                }
            }
            assertTrue("All-grids cache clear should succeed: $allClearState", allClearState is CacheOperationState.Succeeded)
            assertFalse("All-grids cache clear must delete unregistered sound chunk", activeChunk.exists())
            assertFalse("All-grids cache clear must delete orphaned sound chunk", allClearOrphan.exists())
            assertFalse("All-grids cache clear must prune empty sound_studio_chunks dir", stagingRoot.exists())
            assertEquals(
                0L,
                host.caches.overview().sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SOUND_STUDIO_CHUNKS] ?: 0L,
            )
        } finally {
            val _ = SoundStudioChunkStager.deleteStagedFile(activeChunk.absolutePath)
            host.webViewStorage.backend = originalBackend
        }
    }
}
