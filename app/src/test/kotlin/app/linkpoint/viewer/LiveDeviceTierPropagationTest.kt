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
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.StudioJournalEntry
import app.linkpoint.viewer.chat.MlKitChatTranslationEngine
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.LindenLedgerRecord
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.chatAiDigestEnabled
import app.linkpoint.viewer.data.chatAiSmartReplyEnabled
import app.linkpoint.viewer.data.environmentAcousticsEnabled
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.data.saveCachedFavoriteLandmarks
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchSessionBackend
import app.linkpoint.viewer.search.AppSearchStorageKind
import app.linkpoint.viewer.ui.AndroidLocalTexturePngCodec
import app.linkpoint.viewer.ui.awaitSharedRenderBackendProbe
import app.linkpoint.viewer.ui.components.buildStudioTrimEvent
import app.linkpoint.viewer.world.ActiveRenderEngineRegistry
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.PendingDeviceTierSignal
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class LiveDeviceTierPropagationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `applyRenderMemoryBudget forwards texture cache byte caps to TextureFetcher`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_budget_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)

        host.applyRenderMemoryBudget(64)
        val expected = MemoryBudgetProfile.forAndroidContext(context = app, vramBudgetMb = 64)
        assertEquals(expected.textureDecodedCacheBytes, host.textures.maxDecodedCacheBytes)
        assertEquals(expected.textureMipCacheBytes, host.textures.maxMipCacheBytes)
        assertEquals(expected.textureStagedRawBytes, host.textures.maxStagedRawBytesLimit)
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification updates TextureFetcher and active renderer even with persisted max_texture_dimension`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_persisted_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        // Simulate a user who explicitly persisted a 1024px texture cap before weak GPU reclassification.
        prefs.maxTextureDimension = 1024
        assertTrue(prefs.hasPersistedKey("max_texture_dimension"))

        val host = ViewerHost(app, prefs)
        val engine = TierTrackingRenderEngine()
        host.registerActiveRenderEngine(engine)
        try {
            assertEquals(1024, host.textures.maxDimension)
            assertEquals(1024, host.textures.tierMaxDimension)

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            // Stored user preference is preserved, while effective TextureFetcher ceilings are clamped to 256.
            assertEquals(1024, prefs.maxTextureDimension)
            assertEquals(256, host.textures.tierMaxDimension)
            assertEquals(256, host.textures.maxDimension)
            assertEquals(256, host.maxTextureDimension.value)
            assertEquals(DeviceTier.CONSTRAINED, host.deviceTier)
            assertEquals(DeviceTier.CONSTRAINED, host.deviceTierState.value)

            // Active registered renderer receives both GPU texture cache invalidation and live tier update.
            assertEquals(listOf(true to false), engine.flushCalls)
            assertEquals(listOf(DeviceTier.CONSTRAINED), engine.tierUpdates)
        } finally {
            host.unregisterActiveRenderEngine(engine)
        }
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification updates all six fetchers and memoryBudgetProfile even with persisted vram_budget_mb`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_vram_persisted_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        prefs.vramBudgetMb = 512
        assertTrue(prefs.hasPersistedKey("vram_budget_mb"))

        val host = ViewerHost(app, prefs)
        assertEquals(DeviceTier.STANDARD, host.memoryBudgetProfile.deviceTier)
        assertEquals(AssetStreamingTier.STANDARD.meshMaxConcurrent, host.meshes.maxConcurrent)
        assertEquals(DeviceTierDefaults.STANDARD.worldMapTileBitmapCacheEntries, host.mapTileLoader.maxMemoryEntries)
        assertEquals(MapTileLoader.DEFAULT_MAX_TILE_DIMENSION_PX, host.mapTileLoader.maxTileDimensionPx)
        assertFalse(host.mapTileLoader.preferRgb565)

        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

        // Persisted user preference is preserved, while runtime budget and all six non-texture fetchers scale down.
        assertEquals(512, prefs.vramBudgetMb)
        assertEquals(512, host.vramBudgetMb.value)
        assertEquals(DeviceTier.CONSTRAINED, host.memoryBudgetProfile.deviceTier)
        assertEquals(DeviceTier.CONSTRAINED, host.memoryBudgetProfileState.value.deviceTier)
        assertEquals(host.memoryBudgetProfile.effectiveVramBudgetMb, host.effectiveVramBudgetMb.value)
        assertEquals(host.memoryBudgetProfile.maxAllowedVramBudgetMb, host.maxAllowedVramBudgetMb.value)
        assertTrue(
            "Constrained effective VRAM budget (${host.effectiveVramBudgetMb.value}) must be <= 256 MiB",
            host.effectiveVramBudgetMb.value <= 256,
        )
        assertTrue(
            "Constrained max allowed VRAM budget (${host.maxAllowedVramBudgetMb.value}) must be <= 256 MiB",
            host.maxAllowedVramBudgetMb.value <= 256,
        )

        host.setVramBudgetMb(1024)
        assertEquals(1024, prefs.vramBudgetMb)
        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(host.memoryBudgetProfile.effectiveVramBudgetMb, host.effectiveVramBudgetMb.value)
        assertTrue(
            "Constrained effective VRAM budget must stay capped at <= 256 MiB after setVramBudgetMb(1024)",
            host.effectiveVramBudgetMb.value <= 256,
        )

        host.setVramBudgetMb(128)
        assertEquals(128, prefs.vramBudgetMb)
        assertEquals(128, host.vramBudgetMb.value)
        assertEquals(128, host.effectiveVramBudgetMb.value)
        assertTrue(
            "Reclassified budget must shrink GPU geometry cache below 76 MiB",
            host.memoryBudgetProfile.totalGpuGeometryCacheBytes < 76L * 1024L * 1024L,
        )

        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxConcurrent, host.meshes.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxPriorityConcurrent, host.meshes.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxDecodeConcurrent, host.meshes.maxDecodeConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxPriorityDecodeConcurrent, host.meshes.maxPriorityDecodeConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxResponseBytes, host.meshes.maxResponseBytes)
        assertEquals(AssetStreamingTier.CONSTRAINED.meshMaxInflatedBytes, host.meshes.maxInflatedBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxConcurrent, host.sculpts.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxPriorityConcurrent, host.sculpts.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxResponseBytes, host.sculpts.maxResponseBytes)
        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels, host.sculpts.maxSourcePixels)

        assertEquals(AssetStreamingTier.CONSTRAINED.materialMaxConcurrent, host.materials.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.materialMaxPriorityConcurrent, host.materials.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.materialMaxResponseBytes, host.materials.maxResponseBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.legacyMaterialMaxConcurrent, host.legacyMaterials.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.legacyMaterialMaxBatchSize, host.legacyMaterials.maxBatchSize)
        assertEquals(AssetStreamingTier.CONSTRAINED.legacyMaterialMaxResponseBytes, host.legacyMaterials.maxResponseBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.animMaxConcurrent, host.animations.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.animMaxPriorityConcurrent, host.animations.maxPriorityConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.animMaxResponseBytes, host.animations.maxResponseBytes)

        assertEquals(AssetStreamingTier.CONSTRAINED.soundMaxConcurrent, host.sounds.maxConcurrent)
        assertEquals(AssetStreamingTier.CONSTRAINED.soundMaxBytesPerSound, host.sounds.maxBytesPerSound)

        assertEquals(host.memoryBudgetProfile.legacyMaterialCacheEntries, host.legacyMaterials.maxEntries)
        assertEquals(host.memoryBudgetProfile.animCacheBytes, host.animations.maxCachedBytes)
        assertEquals(host.memoryBudgetProfile.soundRawCacheBytes, host.sounds.maxCacheBytes)
        assertEquals(DeviceTierDefaults.CONSTRAINED.worldMapTileBitmapCacheEntries, host.mapTileLoader.maxMemoryEntries)
        assertEquals(host.memoryBudgetProfile.mapTileCacheBytes, host.mapTileLoader.maxMemoryBytes)
        assertEquals(MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX, host.mapTileLoader.maxTileDimensionPx)
        assertTrue(host.mapTileLoader.preferRgb565)
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification propagates caps to all four app-private stores and AssetCacheManager accounts for them`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_stores_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val previousFilamatCap = MobileMaterialCompiler.maxCacheBytes
        val filamatDir = java.io.File(app.noBackupFilesDir, "filamat_cache")
        val testShader = java.io.File(
            filamatDir,
            "tier_test_opengl_v${MobileMaterialCompiler.FILAMENT_VERSION}_abcd.filamat",
        )
        val accountScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Store Tier Resident")
        val outfitId = UUID.randomUUID()
        val host = ViewerHost(app, prefs)
        try {
            assertEquals(DeviceTierDefaults.DEFAULT_CHAT_LOG_MAX_BYTES, host.chatLogStore.maxLogBytes)
            assertEquals(DeviceTierDefaults.DEFAULT_CHAT_LOG_GLOBAL_MAX_BYTES, host.chatLogStore.maxGlobalLogBytes)
            assertEquals(DeviceTierDefaults.DEFAULT_OUTFIT_LOOKBOOK_MAX_BYTES, host.outfitLookbookStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.DEFAULT_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
                host.outfitLookbookStore.maxFilesPerAccount,
            )
            assertEquals(DeviceTierDefaults.DEFAULT_BUG_REPORTS_MAX_BYTES, host.bugReporter.maxReportsDirBytes)
            assertEquals(DeviceTierDefaults.DEFAULT_FILAMAT_CACHE_MAX_BYTES, MobileMaterialCompiler.maxCacheBytes)

            val _ = filamatDir.mkdirs()
            testShader.writeBytes(ByteArray(2_048) { 0x55 })
            assertTrue(host.outfitLookbookStore.saveThumbnailBytes(accountScope, outfitId, ByteArray(1_024) { 0x66 }))
            host.chatLogStore.append(
                accountScope,
                ChatLogRecord(1_700_000_000_000L, "local", "Local", "Alice", "hello store accounting", false),
            )

            val overview = host.caches.overview()
            assertTrue(
                "filamat_cache must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE] ?: 0L) >= 2_048L,
            )
            assertTrue(
                "outfit_lookbook must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK] ?: 0L) >= 1_024L,
            )
            assertTrue(
                "bug_reports contributor must be registered in externalContributorBytes",
                AssetCacheManager.CONTRIBUTOR_BUG_REPORTS in overview.externalContributorBytes,
            )
            assertTrue(
                "chat_logs must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_CHAT_LOGS] ?: 0L) > 0L,
            )

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            assertEquals(DeviceTierDefaults.CONSTRAINED_CHAT_LOG_MAX_BYTES, host.chatLogStore.maxLogBytes)
            assertEquals(DeviceTierDefaults.CONSTRAINED_CHAT_LOG_GLOBAL_MAX_BYTES, host.chatLogStore.maxGlobalLogBytes)
            assertEquals(DeviceTierDefaults.CONSTRAINED_OUTFIT_LOOKBOOK_MAX_BYTES, host.outfitLookbookStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.CONSTRAINED_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
                host.outfitLookbookStore.maxFilesPerAccount,
            )
            assertEquals(DeviceTierDefaults.CONSTRAINED_BUG_REPORTS_MAX_BYTES, host.bugReporter.maxReportsDirBytes)
            assertEquals(DeviceTierDefaults.CONSTRAINED_FILAMAT_CACHE_MAX_BYTES, MobileMaterialCompiler.maxCacheBytes)
        } finally {
            val _ = testShader.delete()
            val _ = host.outfitLookbookStore.clearAccount(accountScope)
            host.chatLogStore.clear(accountScope)
            MobileMaterialCompiler.updateMaxCacheBytes(previousFilamatCap)
        }
    }

    @Test
    fun `ViewerHost wires all four persistent stores with DeviceTierDefaults and AssetCacheManager accounts for and reclaims them`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_four_stores_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val accountScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Four Stores Resident")
        val testKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val host = ViewerHost(app, prefs)
        val outboxDir = File(app.filesDir, "offline_outbox_test_${UUID.randomUUID()}")
        host.offlineOutboxStore = OfflineOutboxStore(
            rootDir = outboxDir,
            keyProvider = { testKey },
            peerFlushScheduler = { _, _ -> },
            maxCachedPeersPerAccount = prefs.deviceTierDefaults.offlineOutboxMaxCachedPeersPerAccount,
            maxTotalBytes = prefs.deviceTierDefaults.offlineOutboxMaxBytes,
        )
        val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
        try {
            // Startup STANDARD defaults applied to all four stores.
            assertEquals(DeviceTierDefaults.DEFAULT_SNAPSHOT_JOURNAL_MAX_BYTES, host.snapshotJournalStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.DEFAULT_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
                host.snapshotJournalStore.maxEntriesPerAccount,
            )
            assertEquals(DeviceTierDefaults.DEFAULT_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT, host.lindenLedgerStore.maxRecords)
            assertEquals(DeviceTierDefaults.DEFAULT_LINDEN_LEDGER_MAX_BYTES, host.lindenLedgerStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.DEFAULT_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
                host.notecardDraftStore.maxDraftsPerAccount,
            )
            assertEquals(DeviceTierDefaults.DEFAULT_NOTECARD_DRAFT_MAX_BYTES, host.notecardDraftStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
                host.offlineOutboxStore.maxCachedPeersPerAccount,
            )
            assertEquals(DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_MAX_BYTES, host.offlineOutboxStore.maxTotalBytes)

            // Seed bytes in all four stores.
            val snap = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                accountScope = accountScope,
                saved = SavedMediaStoreSnapshot("snap.jpg", android.net.Uri.parse("content://media/1")),
                format = SnapshotFormat.JPEG,
                is360Panorama = false,
                metadata = SnapshotMetadata(
                    regionName = "Ahern",
                    includeLocation = true,
                    capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
                ),
                thumbnailWebpBytes = ByteArray(2_048) { 0x11 },
            )
            assertTrue(snap.hasThumbnail)
            val _ = host.lindenLedgerStore.upsert(
                accountScope,
                LindenLedgerRecord(
                    recordKey = "tx_1",
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = UUID.randomUUID(),
                    targetName = "Vendor",
                    isResident = false,
                    amount = 25,
                    description = "d".repeat(512),
                    timestampMs = 1_700_000_000_000L,
                ),
            )
            assertTrue(host.offlineOutboxStore.recordImPeer(accountScope, "im_1", UUID.randomUUID(), "Friend One"))
            assertTrue(host.offlineOutboxStore.flushPendingPeers())
            assertTrue(
                host.notecardDraftStore.save(
                    accountScope,
                    draftKey,
                    NotecardDraft(draftKey, "Cold Draft", "c".repeat(1_024), 1_700_000_000_000L),
                ),
            )

            // AssetCacheManager accounts for bytes from all four stores.
            val overview = host.caches.overview()
            assertTrue(
                "snapshot_journal_thumbnails must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS] ?: 0L) >= 2_048L,
            )
            assertTrue(
                "snapshot_journal_index must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX] ?: 0L) > 0L,
            )
            assertTrue(
                "linden_ledger must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER] ?: 0L) > 0L,
            )
            assertTrue(
                "offline_outbox must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX] ?: 0L) > 0L,
            )
            assertTrue(
                "notecard_drafts must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS] ?: 0L) > 0L,
            )

            // Runtime reclassification to CONSTRAINED propagates tighter limits to all four stores.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            assertEquals(DeviceTierDefaults.CONSTRAINED_SNAPSHOT_JOURNAL_MAX_BYTES, host.snapshotJournalStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.CONSTRAINED_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
                host.snapshotJournalStore.maxEntriesPerAccount,
            )
            assertEquals(DeviceTierDefaults.CONSTRAINED_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT, host.lindenLedgerStore.maxRecords)
            assertEquals(DeviceTierDefaults.CONSTRAINED_LINDEN_LEDGER_MAX_BYTES, host.lindenLedgerStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.CONSTRAINED_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
                host.notecardDraftStore.maxDraftsPerAccount,
            )
            assertEquals(DeviceTierDefaults.CONSTRAINED_NOTECARD_DRAFT_MAX_BYTES, host.notecardDraftStore.maxTotalBytes)
            assertEquals(
                DeviceTierDefaults.CONSTRAINED_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
                host.offlineOutboxStore.maxCachedPeersPerAccount,
            )
            assertEquals(DeviceTierDefaults.CONSTRAINED_OFFLINE_OUTBOX_MAX_BYTES, host.offlineOutboxStore.maxTotalBytes)

            // Low-disk auto-purge invokes all four reclaimers to reclaim thumbnails, ledger rows, peer caches, and drafts.
            host.caches.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = Long.MAX_VALUE / 4L,
                    autoPurgeEnabled = true,
                ),
            )
            val purgeSummary = host.caches.autoPurgeIfNeeded(forceSweep = true)
            assertTrue("Expected low-disk purge to free bytes", purgeSummary.bytesFreed > 0L)
            assertFalse("Snapshot thumbnail should be reclaimed", host.snapshotJournalStore.thumbnailFile(accountScope, snap.id).exists())
            assertTrue("Linden ledger rows should be reclaimed", host.lindenLedgerStore.loadAll(accountScope).isEmpty())
            assertTrue("Offline outbox peers.enc should be reclaimed", host.offlineOutboxStore.loadImPeers(accountScope).isEmpty())
            assertFalse("Notecard draft should be reclaimed", host.notecardDraftStore.exists(accountScope, draftKey))
        } finally {
            val _ = host.snapshotJournalStore.clearAccount(accountScope)
            host.lindenLedgerStore.clear(accountScope)
            val _ = host.notecardDraftStore.clear(accountScope, draftKey)
            val _ = outboxDir.deleteRecursively()
        }
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification propagates AppSearch caps disables unset indexing and preserves explicit overrides`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()

        // Case 1: Unset KEY_SYSTEM_SEARCH_INDEXING_ENABLED turns off on CONSTRAINED, clearing and closing the session.
        val spUnset = app.getSharedPreferences("live_tier_appsearch_unset_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        spUnset.edit().clear().commit()
        val prefsUnset = Prefs(spUnset, DeviceTierDefaults.STANDARD)
        val hostUnset = ViewerHost(app, prefsUnset)
        val backendUnset = CountingAppSearchBackend()
        hostUnset.appSearchIndexManager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backendUnset },
            initialMaxLandmarks = prefsUnset.deviceTierDefaults.appSearchMaxLandmarks,
            initialMaxFriends = prefsUnset.deviceTierDefaults.appSearchMaxFriends,
        )
        assertEquals(AppSearchStorageKind.PLATFORM, hostUnset.appSearchIndexManager.initialize())
        assertTrue(hostUnset.systemSearchIndexingEnabled.value)

        hostUnset.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

        assertFalse(hostUnset.systemSearchIndexingEnabled.value)
        assertFalse(prefsUnset.hasPersistedKey(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED))
        assertEquals(DeviceTierDefaults.CONSTRAINED_APPSEARCH_MAX_LANDMARKS, hostUnset.appSearchIndexManager.maxLandmarks)
        assertEquals(DeviceTierDefaults.CONSTRAINED_APPSEARCH_MAX_FRIENDS, hostUnset.appSearchIndexManager.maxFriends)
        awaitCondition(backendUnset) { backendUnset.removeAllCalls.get() == 1 && backendUnset.closeCalls.get() == 1 }

        // Case 2: Explicitly persisted KEY_SYSTEM_SEARCH_INDEXING_ENABLED = true is preserved on downgrade.
        val spPersisted = app.getSharedPreferences("live_tier_appsearch_persisted_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        spPersisted.edit().clear().commit()
        val prefsPersisted = Prefs(spPersisted, DeviceTierDefaults.STANDARD)
        prefsPersisted.systemSearchIndexingEnabled = true
        assertTrue(prefsPersisted.hasPersistedKey(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED))
        val hostPersisted = ViewerHost(app, prefsPersisted)
        val backendPersisted = CountingAppSearchBackend()
        hostPersisted.appSearchIndexManager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backendPersisted },
            initialMaxLandmarks = prefsPersisted.deviceTierDefaults.appSearchMaxLandmarks,
            initialMaxFriends = prefsPersisted.deviceTierDefaults.appSearchMaxFriends,
        )
        assertEquals(AppSearchStorageKind.PLATFORM, hostPersisted.appSearchIndexManager.initialize())

        hostPersisted.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

        assertTrue(hostPersisted.systemSearchIndexingEnabled.value)
        assertTrue(prefsPersisted.systemSearchIndexingEnabled)
        assertEquals(DeviceTierDefaults.CONSTRAINED_APPSEARCH_MAX_LANDMARKS, hostPersisted.appSearchIndexManager.maxLandmarks)
        assertEquals(DeviceTierDefaults.CONSTRAINED_APPSEARCH_MAX_FRIENDS, hostPersisted.appSearchIndexManager.maxFriends)
        delay(50L)
        assertEquals(0, backendPersisted.removeAllCalls.get())
        assertEquals(0, backendPersisted.closeCalls.get())
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification gates native ML Kit chat AI off and scales tracked-thread cap without persisting prefs`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_chat_ai_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)

        assertTrue(host.chatAiModelGovernance.isNativeMlKitAllowed())
        assertEquals(
            DeviceTierDefaults.STANDARD_CHAT_AI_MAX_TRACKED_THREADS,
            host.chatIntelligenceController.currentMaxTrackedThreads,
        )
        assertTrue(host.chatAiDigestEnabled.value)
        assertTrue(host.chatAiSmartReplyEnabled.value)

        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

        assertFalse(host.chatAiModelGovernance.isNativeMlKitAllowed())
        assertFalse(host.chatAiModelGovernance.canDownloadModel(allowMeteredOverride = true))
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS,
            host.chatIntelligenceController.currentMaxTrackedThreads,
        )
        assertTrue(host.chatAiDigestEnabled.value)
        assertTrue(host.chatAiSmartReplyEnabled.value)
        assertFalse(prefs.hasPersistedKey(Prefs.KEY_CHAT_AI_DIGEST_ENABLED))
        assertFalse(prefs.hasPersistedKey(Prefs.KEY_CHAT_AI_SMART_REPLY_ENABLED))
    }

    @Test
    fun `trimMemory aggressive and setSystemSearchIndexingEnabled false close AppSearch session and AssetCacheManager tracks legacy dir`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_appsearch_trim_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        val backend = CountingAppSearchBackend()
        host.appSearchIndexManager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
        )

        // 1. Aggressive trimMemory closes the open AppSearch session.
        assertEquals(AppSearchStorageKind.PLATFORM, host.appSearchIndexManager.initialize())
        host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        awaitCondition(backend) { backend.closeCalls.get() == 1 }
        assertEquals(AppSearchStorageKind.UNAVAILABLE, host.appSearchIndexManager.activeStorageKind)

        // 2. setSystemSearchIndexingEnabled(false) clears and closes the session.
        assertEquals(AppSearchStorageKind.PLATFORM, host.appSearchIndexManager.initialize())
        host.setSystemSearchIndexingEnabled(false)
        awaitCondition(backend) { backend.removeAllCalls.get() == 1 && backend.closeCalls.get() == 2 }

        // 3. AssetCacheManager accounts for and reclaims legacy filesDir/appsearch bytes.
        val legacyDir = AppSearchIndexManager.legacyLocalStorageDirectory(app)
        val legacyFile = File(legacyDir, "icing_legacy.bin")
        try {
            val _ = legacyDir.mkdirs()
            legacyFile.writeBytes(ByteArray(4_096) { 0x33 })
            val overview = host.caches.overview()
            assertTrue(
                "appsearch_index contributor must be accounted in externalContributorBytes",
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX] ?: 0L) >= 4_096L,
            )
            val purged = AppSearchIndexManager.reclaimLegacyLocalStorageBytes(app, 4_096L)
            assertTrue(purged.bytesFreed >= 4_096L)
            assertEquals(0L, AppSearchIndexManager.legacyLocalStorageBytes(app))
        } finally {
            val _ = legacyDir.deleteRecursively()
        }
    }

    @Test
    fun `scheduleAppSearchFriendsSync debounces rapid presence emissions and skips unchanged capped projections`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_appsearch_friends_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        val backend = CountingAppSearchBackend()
        host.appSearchIndexManager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
            initialMaxLandmarks = 8,
            initialMaxFriends = 2,
        )
        host.appSearchFriendsSyncDebounceMs = 80L

        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val charlie = UUID.randomUUID()

        // Burst of 3 rapid presence updates within the debounce window should trigger at most 1 write.
        host.scheduleAppSearchFriendsSync(
            accountScope = "agni_alice",
            friends = listOf(
                Friend(id = alice, rightsGiven = 0, rightsHas = 0, name = "Alice", online = false),
                Friend(id = bob, rightsGiven = 0, rightsHas = 0, name = "Bob", online = false),
                Friend(id = charlie, rightsGiven = 0, rightsHas = 0, name = "Charlie", online = false),
            ),
        )
        host.scheduleAppSearchFriendsSync(
            accountScope = "agni_alice",
            friends = listOf(
                Friend(id = alice, rightsGiven = 0, rightsHas = 0, name = "Alice", online = true),
                Friend(id = bob, rightsGiven = 0, rightsHas = 0, name = "Bob", online = false),
                Friend(id = charlie, rightsGiven = 0, rightsHas = 0, name = "Charlie", online = false),
            ),
        )
        host.scheduleAppSearchFriendsSync(
            accountScope = "agni_alice",
            friends = listOf(
                Friend(id = alice, rightsGiven = 0, rightsHas = 0, name = "Alice", online = true),
                Friend(id = bob, rightsGiven = 0, rightsHas = 0, name = "Bob", online = true),
                Friend(id = charlie, rightsGiven = 0, rightsHas = 0, name = "Charlie", online = false),
            ),
        )

        awaitCondition(backend) { backend.putCalls.get() == 1 }
        delay(120L)
        assertEquals("Rapid presence burst must coalesce into a single syncFriends write", 1, backend.putCalls.get())

        // Emitting again with identical capped projection (charlie is beyond cap=2) must skip rewrite.
        host.scheduleAppSearchFriendsSync(
            accountScope = "agni_alice",
            friends = listOf(
                Friend(id = alice, rightsGiven = 0, rightsHas = 0, name = "Alice", online = true),
                Friend(id = bob, rightsGiven = 0, rightsHas = 0, name = "Bob", online = true),
                Friend(id = charlie, rightsGiven = 0, rightsHas = 0, name = "Charlie Renamed", online = false),
            ),
        )
        delay(140L)
        assertEquals("Unchanged capped friend projection must not trigger a rewrite", 1, backend.putCalls.get())
    }

    @Test
    fun `scheduleAppSearchLandmarksSync and scheduleAppSearchOutfitsSync debounce bursts and skip unchanged snapshots`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_appsearch_lm_outfit_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        val backend = CountingAppSearchBackend()
        host.appSearchIndexManager = AppSearchIndexManager(
            context = null,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { backend },
        )
        host.appSearchLandmarksSyncDebounceMs = 80L
        host.appSearchOutfitsSyncDebounceMs = 80L

        val gridKey = "agni"
        val residentName = "Alice Resident"
        val accountScope = prefs.canonicalAccountScope(gridKey, residentName)
        prefs.saveCachedFavoriteLandmarks(
            gridKey,
            residentName,
            listOf(
                CachedFavoriteLandmark(
                    name = "Coral Bay",
                    regionName = "Coral",
                    x = 128,
                    y = 64,
                    z = 25,
                ),
            ),
        )
        val outfitId = UUID.randomUUID()
        val _ = host.outfitLookbookStore.syncOutfitMetadataPreservingTags(
            accountScope,
            listOf(
                CachedOutfitMetadata(
                    folderId = outfitId,
                    name = "Evening Wear",
                    itemCount = 4,
                ),
            ),
        )

        // Burst of 3 rapid landmark syncs and 3 rapid outfit syncs should coalesce into 1 write each.
        repeat(3) {
            host.scheduleAppSearchLandmarksSync(accountScope, gridKey, residentName)
            host.scheduleAppSearchOutfitsSync(accountScope)
        }
        awaitCondition(backend) { backend.putCalls.get() == 2 }
        delay(120L)
        assertEquals("Rapid landmark and outfit bursts must coalesce into 1 write each", 2, backend.putCalls.get())

        // Re-scheduling with identical persisted landmarks and outfits must skip rewrites.
        host.scheduleAppSearchLandmarksSync(accountScope, gridKey, residentName)
        host.scheduleAppSearchOutfitsSync(accountScope)
        delay(140L)
        assertEquals("Unchanged landmark and outfit snapshots must not trigger rewrites", 2, backend.putCalls.get())
    }

    // Event-driven wait: suspends on the backend's call-count flow instead of
    // wall-clock polling (NoWallClockPollingGuardrailTest). Same 2s bound.
    private suspend fun awaitCondition(
        backend: CountingAppSearchBackend,
        timeoutMs: Long = 2_000L,
        predicate: () -> Boolean,
    ) {
        try {
            withTimeout(timeoutMs) {
                val _ = backend.callCounts.first { predicate() }
            }
        } catch (_: TimeoutCancellationException) {
            assertTrue("Condition was not satisfied within ${timeoutMs}ms", predicate())
        }
    }

    private class CountingAppSearchBackend : AppSearchSessionBackend {
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.PLATFORM
        val putCalls = AtomicInteger(0)
        val removeAllCalls = AtomicInteger(0)
        val closeCalls = AtomicInteger(0)

        /** Bumped after every counted call so tests can await conditions event-driven. */
        val callCounts = MutableStateFlow(0)

        override suspend fun putDocuments(documents: List<Any>) {
            val _ = putCalls.incrementAndGet()
            callCounts.update { it + 1 }
        }

        override suspend fun removeByIds(namespace: String, ids: Set<String>) = Unit

        override suspend fun removeByNamespaces(namespaces: List<String>) = Unit

        override suspend fun removeAll() {
            val _ = removeAllCalls.incrementAndGet()
            callCounts.update { it + 1 }
        }

        override suspend fun queryDocumentIds(namespace: String): Set<String> = emptySet()

        override suspend fun search(
            query: String,
            namespaces: List<String>,
            limit: Int,
        ): List<androidx.appsearch.app.GenericDocument> = emptyList()

        override fun close() {
            val _ = closeCalls.incrementAndGet()
            callCounts.update { it + 1 }
        }
    }

    @Test
    fun `PendingDeviceTierSignal coalesces updates and ActiveRenderEngineRegistry dispatches updateDeviceTier`() {
        val signal = PendingDeviceTierSignal()
        assertFalse(signal.isPending)
        assertNull(signal.consume())

        signal.request(DeviceTier.STANDARD)
        signal.request(DeviceTier.CONSTRAINED)
        assertTrue(signal.isPending)
        assertEquals(DeviceTier.CONSTRAINED, signal.consume())
        assertFalse(signal.isPending)
        assertNull(signal.consume())

        val registry = ActiveRenderEngineRegistry()
        assertFalse(registry.dispatchUpdateDeviceTier(DeviceTier.CONSTRAINED))

        val engine = TierTrackingRenderEngine()
        registry.register(engine)
        assertTrue(registry.dispatchUpdateDeviceTier(DeviceTier.CONSTRAINED))
        assertEquals(listOf(DeviceTier.CONSTRAINED), engine.tierUpdates)

        registry.unregister(engine)
        assertFalse(registry.dispatchUpdateDeviceTier(DeviceTier.STANDARD))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `awaitSharedRenderBackendProbe awaits completing probe job and falls back cleanly on bounded timeout`() = runTest {
        // 1. Completing job: awaits until finished and reuses the updated RenderBackendStatus.
        val statusFlow = MutableStateFlow(
            RenderBackendStatus(
                detectedGlesMajor = 3,
                detectedGlesMinor = 0,
                vulkanCapability = VulkanCapabilityInfo(gpuRenderer = ""),
            ),
        )
        val probeStarted = CompletableDeferred<Unit>()
        val probeGate = CompletableDeferred<Unit>()
        val probeJob = launch {
            probeStarted.complete(Unit)
            probeGate.await()
            statusFlow.value = RenderBackendStatus(
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                vulkanCapability = VulkanCapabilityInfo(
                    supported = true,
                    major = 1,
                    minor = 3,
                    gpuRenderer = "PowerVR Rogue GE8320",
                ),
            )
        }
        var waiter: Deferred<Triple<Int, Int, VulkanCapabilityInfo>>? = null
        try {
            probeStarted.await()
            val activeWaiter = async {
                awaitSharedRenderBackendProbe(
                    probeJob = probeJob,
                    statusProvider = { statusFlow.value },
                    timeoutMs = 500L,
                )
            }
            waiter = activeWaiter
            runCurrent()
            assertTrue("Waiter should remain active while probe job is gated", activeWaiter.isActive)
            assertFalse("Waiter should not complete before probe job finishes", activeWaiter.isCompleted)
            probeGate.complete(Unit)
            runCurrent()
            val (major, minor, capability) = activeWaiter.await()
            assertEquals(3, major)
            assertEquals(2, minor)
            assertEquals("PowerVR Rogue GE8320", capability.gpuRenderer)
        } finally {
            probeGate.complete(Unit)
            probeJob.cancel()
            waiter?.cancel()
        }

        // 2. Stalled job: returns after bounded timeout with existing non-blocking status.
        val gate = CompletableDeferred<Unit>()
        val stalledJob = launch {
            gate.await()
        }
        val fallbackStatus = RenderBackendStatus(
            detectedGlesMajor = 3,
            detectedGlesMinor = 1,
            vulkanCapability = VulkanCapabilityInfo(supported = false, gpuRenderer = ""),
        )
        try {
            val (fbMajor, fbMinor, fbCap) = awaitSharedRenderBackendProbe(
                probeJob = stalledJob,
                statusProvider = { fallbackStatus },
                timeoutMs = 30L,
            )
            assertEquals(3, fbMajor)
            assertEquals(1, fbMinor)
            assertEquals("", fbCap.gpuRenderer)
            assertTrue("Stalled job should still be active after bounded timeout", stalledJob.isActive)
        } finally {
            gate.complete(Unit)
            stalledJob.cancel()
        }
    }

    @Test
    fun buildStudioProjectsContributorReportsUsageReclaimsBackupsAndEmitsTrimSignal() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val host = ViewerHost(app, Prefs(app))
        try {
            val store = LocalGridRuntime.studioProjectStore(app.filesDir, host.prefs.deviceTierDefaults)
            val p1 = PrimforgeProject(
                manifest = PfsManifest(projectName = "Studio v1"),
                regionName = "Local",
            )
            val p2 = PrimforgeProject(
                manifest = PfsManifest(projectName = "Studio v2"),
                regionName = "Local",
            )
            val _ = store.saveAtomic(p1)
            val _ = store.saveAtomic(p2)
            store.tempFile.writeBytes(ByteArray(1_024) { 0x2A })
            store.appendJournalEntry(
                StudioJournalEntry(
                    sequence = 1L,
                    localId = 9L,
                    editKind = "TRANSFORM",
                    beforeJson = """{"x":1}""",
                    afterJson = """{"x":2}""",
                ),
            )

            val overviewBefore = host.caches.overview()
            val contributorBytesBefore =
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_BUILD_STUDIO_PROJECTS] ?: 0L
            assertTrue(
                "Expected build_studio_projects contributor to report studio-project disk usage",
                contributorBytesBefore >= store.projectFile.length() + store.backupFile(1).length(),
            )

            host.caches.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = Long.MAX_VALUE / 4L,
                    autoPurgeEnabled = true,
                ),
            )
            val _ = host.caches.autoPurgeIfNeeded(forceSweep = true)

            assertTrue("Primary project.pfs must remain intact after low-disk reclamation", store.projectFile.isFile)
            assertFalse("Temp file should be reclaimed under disk pressure", store.tempFile.exists())
            assertFalse("Backup file should be reclaimed under disk pressure", store.backupFile(1).exists())

            val seqBefore = host.buildStudioTrimEvent.value.sequence
            host.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(seqBefore + 1L, host.buildStudioTrimEvent.value.sequence)
        } finally {
            host.close()
        }
    }

    @Test
    fun studioLocalAssetsColdStartIsLazyContributorReportsUsagePreservesOnManualClearAndReclaimsUnderLowDisk() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val studioDir = File(File(app.filesDir, "studio_local_assets"), "default")
        val seedStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = studioDir,
            deviceTier = DeviceTier.CONSTRAINED,
            pngCodec = AndroidLocalTexturePngCodec,
        )
        val rgba = ByteArray(16 * 16 * 4) { idx -> (idx * 7 and 0xFF).toByte() }
        val (seeded, _) = seedStore.register("Persisted Cold Asset", 16, 16, rgba, false)
        val orphanTmp = File(seedStore.assetsDir, "cold-orphan.png.tmp").apply {
            writeBytes(ByteArray(2048) { 0x42 })
        }

        val host = ViewerHost(app, Prefs(app))
        try {
            // Cold start must NOT eagerly read manifest.json from disk.
            assertFalse(
                "ViewerHost cold start must not eagerly load studioLocalAssetStore",
                host.studioLocalAssetStore.isLoaded,
            )

            // AssetCacheManager overview reports studio_local_textures bytes without triggering manifest load.
            val overviewBefore = host.caches.overview()
            val studioBytesBefore =
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES] ?: 0L
            assertTrue(
                "Expected studio_local_textures contributor to report persisted texture bytes",
                studioBytesBefore >= seedStore.pngFileFor(seeded.id).length(),
            )
            assertFalse(
                "AssetCacheManager.overview() must not deserialize manifest.json",
                host.studioLocalAssetStore.isLoaded,
            )

            // Manual cache clear preserves studio_local_textures (PRESERVED_ON_MANUAL_CLEAR).
            host.caches.clearAll()
            assertTrue(seedStore.pngFileFor(seeded.id).isFile)

            // Under low-disk pressure, autoPurgeIfNeeded reclaims orphan .tmp files while preserving persisted PNGs.
            host.caches.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = Long.MAX_VALUE / 4L,
                    autoPurgeEnabled = true,
                ),
            )
            val _ = host.caches.autoPurgeIfNeeded(forceSweep = true)
            assertFalse(orphanTmp.exists())
            assertTrue(seedStore.pngFileFor(seeded.id).isFile)

            // First synthetic UUID lookup lazily loads persisted entries once.
            val resolvedEntry = host.resolveLocalTextureEntry(seeded.id)
            assertNotNull(resolvedEntry)
            assertEquals("Persisted Cold Asset", resolvedEntry!!.displayName)
            assertTrue(host.studioLocalAssetStore.isLoaded)
        } finally {
            host.close()
        }
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification disables unset environmentAcousticsEnabled and caps binaural sources`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_acoustics_unset_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            assertTrue(host.audioSettings.value.environmentAcousticsEnabled)
            assertEquals(DeviceTierDefaults.STANDARD_MAX_BINAURAL_AUDIO_SOURCES, host.soundController.maxBinauralSources)
            assertFalse(sp.contains("environment_acoustics_enabled"))

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            assertFalse(host.audioSettings.value.environmentAcousticsEnabled)
            assertEquals(DeviceTierDefaults.CONSTRAINED_MAX_BINAURAL_AUDIO_SOURCES, host.soundController.maxBinauralSources)
            assertFalse(sp.contains("environment_acoustics_enabled"))
        } finally {
            host.close()
        }
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification preserves persisted environment_acoustics_enabled override while capping binaural sources`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_acoustics_persisted_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            host.setAudio { it.copy(environmentAcousticsEnabled = true) }
            assertTrue(prefs.hasPersistedKey("environment_acoustics_enabled"))
            assertTrue(host.audioSettings.value.environmentAcousticsEnabled)

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            assertTrue(host.audioSettings.value.environmentAcousticsEnabled)
            assertTrue(prefs.environmentAcousticsEnabled)
            assertEquals(DeviceTierDefaults.CONSTRAINED_MAX_BINAURAL_AUDIO_SOURCES, host.soundController.maxBinauralSources)
        } finally {
            host.close()
        }
    }

    @Test
    fun `ViewerHost wires voiceLiveCaptions tier limits and runtime reclassification`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val constrainedSp = app.getSharedPreferences("live_tier_voice_captions_constrained_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = constrainedSp.edit().clear().commit()
        val constrainedHost = ViewerHost(app, Prefs(constrainedSp, DeviceTierDefaults.CONSTRAINED))
        try {
            assertEquals(
                DeviceTierDefaults.CONSTRAINED_VOICE_CAPTION_MAX_STORED_SEGMENTS,
                constrainedHost.voiceLiveCaptions.maxStoredSegments,
            )
            assertEquals(
                DeviceTierDefaults.CONSTRAINED_VOICE_CAPTION_RING_BUFFER_BYTES,
                constrainedHost.voiceLiveCaptions.ringBufferCapacityBytes,
            )
        } finally {
            constrainedHost.close()
        }

        val standardSp = app.getSharedPreferences("live_tier_voice_captions_standard_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = standardSp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(standardSp, DeviceTierDefaults.STANDARD))
        try {
            assertEquals(
                DeviceTierDefaults.STANDARD_VOICE_CAPTION_MAX_STORED_SEGMENTS,
                host.voiceLiveCaptions.maxStoredSegments,
            )
            assertEquals(
                DeviceTierDefaults.STANDARD_VOICE_CAPTION_RING_BUFFER_BYTES,
                host.voiceLiveCaptions.ringBufferCapacityBytes,
            )

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            assertEquals(
                DeviceTierDefaults.CONSTRAINED_VOICE_CAPTION_MAX_STORED_SEGMENTS,
                host.voiceLiveCaptions.maxStoredSegments,
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun `applyRuntimeDeviceTierReclassification updates chat translation limits and enforces companion session cap`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("live_tier_translation_companions_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            val engine = host.chatTranslationController.translationEngine as MlKitChatTranslationEngine
            assertEquals(
                DeviceTierDefaults.STANDARD.maxTranslationMessageStates,
                host.chatTranslationController.currentMaxMessageStates,
            )
            assertEquals(
                DeviceTierDefaults.STANDARD.maxLiveTranslators,
                engine.currentMaxCachedTranslators,
            )
            assertEquals(
                DeviceTierDefaults.STANDARD.translationCacheMaxEntries,
                engine.currentMaxCacheEntries,
            )
            assertEquals(
                DeviceTierDefaults.STANDARD.maxCompanionSessions,
                host.companionSessionManager.maxCompanionSessions(),
            )

            val loopbackGrid = Grid(
                key = "loopback-test",
                label = "Loopback Test",
                loginUrl = "http://127.0.0.1:1/login",
            )
            val ariaProfile = SavedAccountProfile(
                gridKey = loopbackGrid.key,
                gridLabel = loopbackGrid.label,
                residentName = "Aria.TierTest",
                startLocation = "last",
            )
            val kaiProfile = SavedAccountProfile(
                gridKey = loopbackGrid.key,
                gridLabel = loopbackGrid.label,
                residentName = "Kai.TierTest",
                startLocation = "last",
            )
            val _ = host.companionSessionManager.startCompanion(ariaProfile, loopbackGrid, "secret", "", true)
            val _ = host.companionSessionManager.startCompanion(kaiProfile, loopbackGrid, "secret", "", true)
            assertEquals(2, host.companionSessionManager.companionAlts.value.size)

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            assertEquals(
                DeviceTierDefaults.CONSTRAINED.maxTranslationMessageStates,
                host.chatTranslationController.currentMaxMessageStates,
            )
            assertEquals(
                DeviceTierDefaults.CONSTRAINED.maxLiveTranslators,
                engine.currentMaxCachedTranslators,
            )
            assertEquals(
                DeviceTierDefaults.CONSTRAINED.translationCacheMaxEntries,
                engine.currentMaxCacheEntries,
            )
            assertEquals(
                DeviceTierDefaults.CONSTRAINED.maxCompanionSessions,
                host.companionSessionManager.maxCompanionSessions(),
            )
            withTimeout(5_000L) {
                val _ = host.companionSessionManager.companionAlts.first { it.size == 1 }
            }
            assertEquals(1, host.companionSessionManager.companionAlts.value.size)
        } finally {
            host.companionSessionManager.disconnectAll()
            host.close()
        }
    }

    private class TierTrackingRenderEngine(
        backend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    ) : FakeWorldRenderEngine(backend) {
        val flushCalls = CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
        val tierUpdates = CopyOnWriteArrayList<DeviceTier>()

        override fun updateDeviceTier(tier: DeviceTier) {
            tierUpdates.add(tier)
        }

        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) {
            flushCalls.add(flushTextures to flushGeometry)
        }
    }
}
