package app.linkpoint.viewer

import android.content.Context
import android.net.Uri
import androidx.appsearch.app.GenericDocument
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.LindenLedgerRecord
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchSessionBackend
import app.linkpoint.viewer.search.AppSearchStorageKind
import app.linkpoint.viewer.search.FriendIndexEntry
import app.linkpoint.viewer.search.LandmarkIndexEntry
import app.linkpoint.viewer.search.OutfitIndexEntry
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostAppSearchGridPurgeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class InMemorySearchBackend(
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.PLATFORM,
    ) : AppSearchSessionBackend {
        val store: LinkedHashMap<Pair<String, String>, GenericDocument> = LinkedHashMap()
        private val pauseOnRemoveNamespaces = AtomicReference<CountDownLatch?>(null)
        private val removeEntered = AtomicReference<CountDownLatch?>(null)

        fun armPauseOnNextRemoveByNamespaces(): Pair<CountDownLatch, CountDownLatch> {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            removeEntered.set(entered)
            pauseOnRemoveNamespaces.set(release)
            return entered to release
        }

        override suspend fun putDocuments(documents: List<Any>) {
            for (doc in documents) {
                val generic = GenericDocument.fromDocumentClass(doc)
                store[generic.namespace to generic.id] = generic
            }
        }

        override suspend fun removeByIds(namespace: String, ids: Set<String>) {
            for (id in ids) {
                val _ = store.remove(namespace to id)
            }
        }

        override suspend fun removeByNamespaces(namespaces: List<String>) {
            val release = pauseOnRemoveNamespaces.getAndSet(null)
            if (release != null) {
                removeEntered.getAndSet(null)?.countDown()
                val _ = release.await(10, TimeUnit.SECONDS)
            }
            val target = namespaces.toSet()
            val _ = store.entries.removeIf { it.key.first in target }
        }

        override suspend fun removeAll() {
            store.clear()
        }

        override suspend fun queryDocumentIds(namespace: String): Set<String> = store.keys
            .asSequence()
            .filter { it.first == namespace }
            .map { it.second }
            .toSet()

        override suspend fun search(
            query: String,
            namespaces: List<String>,
            limit: Int,
        ): List<GenericDocument> {
            val q = query.trim().lowercase(Locale.ROOT)
            val nsFilter = namespaces.toSet()
            return store.values
                .asSequence()
                .filter { nsFilter.isEmpty() || it.namespace in nsFilter }
                .filter { doc ->
                    if (q.isEmpty()) {
                        true
                    } else {
                        doc.propertyNames.any { prop ->
                            doc.getPropertyString(prop)?.lowercase(Locale.ROOT)?.contains(q) == true
                        }
                    }
                }
                .take(limit)
                .toList()
        }

        override fun close() {
            store.clear()
        }
    }

    private fun awaitGridCacheIdleBlocking(host: ViewerHost) {
        val done = CompletableDeferred<Unit>()
        val scope = liveIoTestScope()
        try {
            val _ = scope.launch {
                host.awaitGridCacheIdle()
                val _ = done.complete(Unit)
            }
            runBlocking { withTimeout(10_000L) { done.await() } }
        } finally {
            scope.cancel()
        }
    }

    private fun awaitCacheOperationNotRunning(host: ViewerHost) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.cacheOperationState.first { it !is CacheOperationState.Running }
            }
        }
    }

    private fun switchOnIoBlocking(host: ViewerHost, grid: Grid) {
        val done = CompletableDeferred<Unit>()
        val scope = liveIoTestScope()
        try {
            val _ = scope.launch {
                host.switchActiveGridCache(grid)
                val _ = done.complete(Unit)
            }
            runBlocking { withTimeout(10_000L) { done.await() } }
        } finally {
            scope.cancel()
        }
    }

    private suspend fun seedAccountDocuments(
        manager: AppSearchIndexManager,
        accountScope: String,
        label: String,
    ) {
        assertTrue(
            manager.syncLandmarks(
                accountScope,
                listOf(LandmarkIndexEntry(id = "lm_$label", name = "Landmark $label", regionName = "Region $label", x = 128, y = 128, z = 25)),
            ),
        )
        assertTrue(
            manager.syncFriends(
                accountScope,
                listOf(FriendIndexEntry(agentId = UUID.randomUUID(), displayName = "Friend $label", online = true)),
            ),
        )
        assertTrue(
            manager.syncOutfits(
                accountScope,
                listOf(OutfitIndexEntry(folderId = UUID.randomUUID(), name = "Outfit $label", itemCount = 5, pinned = true)),
            ),
        )
    }

    @Test
    fun clearActiveGridClearInactiveGridAndClearAllGridCachesPurgeAppSearch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = InMemorySearchBackend()
        val testManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { searchBackend },
        )
        host.appSearchIndexManager = testManager
        host.webViewStorage.backend = FakeWebViewProfileBackend(multiProfileSupported = true)

        try {
            val customGrid = Grid(
                key = "alpha_custom",
                label = "Alpha Grid",
                loginUrl = "https://alpha.example.com:8002/",
            )
            val updatedGrids = host.prefs.addCustomGrid(customGrid)
            host.customGrids.value = updatedGrids

            switchOnIoBlocking(host, Grid.AGNI)

            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Agni", updatedGrids)
            val osgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Bob Osgrid", updatedGrids)
            val customScope = host.prefs.canonicalAccountScope(customGrid.key, "Carol Custom", updatedGrids)

            runBlocking {
                seedAccountDocuments(testManager, agniScope, "agni")
                seedAccountDocuments(testManager, osgridScope, "osgrid")
                seedAccountDocuments(testManager, customScope, "custom")
            }

            // 1. clearAllCaches() -> clearActiveGridCachesLocked() clears AGNI only.
            host.clearAllCaches()
            awaitCacheOperationNotRunning(host)
            awaitGridCacheIdleBlocking(host)

            runBlocking {
                assertTrue("Active grid AppSearch docs must be purged", testManager.search("", accountScope = agniScope).isEmpty())
                assertEquals("OSGrid AppSearch docs must remain intact", 3, testManager.search("", accountScope = osgridScope).size)
                assertEquals("Custom grid AppSearch docs must remain intact", 3, testManager.search("", accountScope = customScope).size)
            }

            // 2. clearGridCache(OSGRID) -> clearGridCacheLocked() clears inactive OSGRID only.
            host.clearGridCache(GridCacheKey.fromGrid(Grid.OSGRID))
            awaitCacheOperationNotRunning(host)
            awaitGridCacheIdleBlocking(host)

            runBlocking {
                assertTrue("Inactive OSGrid AppSearch docs must be purged", testManager.search("", accountScope = osgridScope).isEmpty())
                assertEquals("Custom grid AppSearch docs must still remain intact", 3, testManager.search("", accountScope = customScope).size)
            }

            // 3. Re-seed AGNI and call clearAllGridCaches() -> purges everything via clearAll().
            runBlocking {
                seedAccountDocuments(testManager, agniScope, "agni_reseeded")
            }
            host.clearAllGridCaches()
            awaitCacheOperationNotRunning(host)
            awaitGridCacheIdleBlocking(host)

            runBlocking {
                assertTrue("clearAllGridCaches must purge all AppSearch documents", testManager.search("").isEmpty())
            }
        } finally {
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    @Test
    fun deleteCustomGridPurgesAppSearchTracksJobForAwaitGridCacheIdleAndSerializesWithCoordinator() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = InMemorySearchBackend()
        val testManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { searchBackend },
        )
        host.appSearchIndexManager = testManager
        host.webViewStorage.backend = FakeWebViewProfileBackend(multiProfileSupported = true)

        try {
            val customGrid = Grid(
                key = "beta_custom",
                label = "Beta Grid",
                loginUrl = "https://beta.example.com:8002/",
            )
            val customCacheKey = GridCacheKey.fromGrid(customGrid)
            assertTrue("Expected underscore in custom GridCacheKey, got $customCacheKey", customCacheKey.contains('_'))
            val updatedGrids = host.prefs.addCustomGrid(customGrid)
            assertTrue("Custom grid must be persisted before deletion", updatedGrids.any { it.key == customGrid.key })
            host.customGrids.value = updatedGrids
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Agni User"),
            )
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = customGrid.key, gridLabel = customGrid.label, residentName = "Beta User"),
            )
            host.savedAccounts.value = host.prefs.loadSavedAccounts()

            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Agni User", updatedGrids)
            val betaScope = host.prefs.canonicalAccountScope(customGrid.key, "Beta User", updatedGrids)
            val _ = host.explorationPassportStore.recordVisit(agniScope, 1000, 1000, "Ahern", visitedAtEpochMs = 1_000L)
            val _ = host.explorationPassportStore.recordVisit(betaScope, 1010, 1020, "Beta Plaza", visitedAtEpochMs = 2_000L)
            assertTrue(host.explorationPassportStore.indexFile(betaScope).isFile)
            runBlocking {
                seedAccountDocuments(testManager, agniScope, "agni")
                seedAccountDocuments(testManager, betaScope, "beta")
            }

            val (purgeEntered, releasePurge) = searchBackend.armPauseOnNextRemoveByNamespaces()
            host.deleteCustomGrid(customGrid.key)

            assertTrue(
                "deleteCustomGrid teardown must enter AppSearch removeByNamespaces for $customCacheKey",
                purgeEntered.await(10, TimeUnit.SECONDS),
            )
            assertTrue(
                "cacheOperationCoordinator must report Running during deleteCustomGrid teardown",
                host.cacheOperationState.value is CacheOperationState.Running,
            )
            assertFalse(
                "Concurrent cache operations must be rejected by cacheOperationCoordinator during deleteCustomGrid",
                host.cacheOperationCoordinator.tryBegin("Concurrent clear"),
            )

            val idleWait = CompletableDeferred<Unit>()
            val idleScope = liveIoTestScope()
            try {
                val _ = idleScope.launch {
                    host.awaitGridCacheIdle()
                    val _ = idleWait.complete(Unit)
                }
                assertFalse(
                    "awaitGridCacheIdle must wait for tracked deleteCustomGrid teardown job",
                    idleWait.isCompleted,
                )

                releasePurge.countDown()
                runBlocking { withTimeout(10_000L) { idleWait.await() } }
            } finally {
                idleScope.cancel()
            }
            awaitCacheOperationNotRunning(host)

            assertTrue(
                "cacheOperationState must finish cleanly after deleteCustomGrid",
                host.cacheOperationState.value is CacheOperationState.Succeeded,
            )
            runBlocking {
                assertTrue("Deleted custom grid AppSearch docs must be purged", testManager.search("", accountScope = betaScope).isEmpty())
                assertEquals("Agni AppSearch docs must remain intact", 3, testManager.search("", accountScope = agniScope).size)
            }
            assertFalse(
                "Deleted custom grid ExplorationPassportStore directory must be purged",
                host.explorationPassportStore.accountDirectory(betaScope).exists(),
            )
            assertEquals(1, host.explorationPassportStore.loadVisitedRegions(agniScope).size)
        } finally {
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    @Test
    fun deleteCustomGridWhenCacheKeyInUsePreservesOtherActiveGridAppSearchEntries() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val searchBackend = InMemorySearchBackend()
        val testManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { searchBackend },
        )
        host.appSearchIndexManager = testManager
        host.webViewStorage.backend = FakeWebViewProfileBackend(multiProfileSupported = true)

        try {
            // Custom grid pointing at AGNI's canonical login URI shares AGNI's GridCacheKey ("agni").
            val duplicateAgniGrid = Grid(
                key = "custom_agni_alias",
                label = "Custom Agni Alias",
                loginUrl = Grid.AGNI.loginUrl,
            )
            assertEquals(GridCacheKey.fromGrid(Grid.AGNI), GridCacheKey.fromGrid(duplicateAgniGrid))

            val updatedGrids = host.prefs.addCustomGrid(duplicateAgniGrid)
            host.customGrids.value = updatedGrids
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Shared Resident"),
            )
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = duplicateAgniGrid.key, gridLabel = duplicateAgniGrid.label, residentName = "Shared Resident"),
            )
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = duplicateAgniGrid.key, gridLabel = duplicateAgniGrid.label, residentName = "Alias Only Resident"),
            )
            host.savedAccounts.value = host.prefs.loadSavedAccounts()

            val sharedScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Shared Resident", updatedGrids)
            val aliasOnlyScope = host.prefs.canonicalAccountScope(duplicateAgniGrid.key, "Alias Only Resident", updatedGrids)

            runBlocking {
                seedAccountDocuments(testManager, sharedScope, "shared")
                seedAccountDocuments(testManager, aliasOnlyScope, "alias_only")
            }

            host.deleteCustomGrid(duplicateAgniGrid.key)
            awaitGridCacheIdleBlocking(host)
            awaitCacheOperationNotRunning(host)

            runBlocking {
                assertTrue(
                    "Exclusive account scope on deleted duplicate custom grid must be purged",
                    testManager.search("", accountScope = aliasOnlyScope).isEmpty(),
                )
                assertEquals(
                    "Shared account scope belonging to surviving AGNI grid must be preserved",
                    3,
                    testManager.search("", accountScope = sharedScope).size,
                )
            }
        } finally {
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
        }
    }

    @Test
    fun deleteCustomGridWhenCacheKeyInUsePurgesExclusiveDiskStoresAndRefreshesCacheOverview() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        app.getSharedPreferences(AppSearchIndexManager.SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }

        val originalAppSearch = host.appSearchIndexManager
        val originalWebView = host.webViewStorage.backend
        val originalOutbox = host.offlineOutboxStore
        val searchBackend = InMemorySearchBackend()
        val testManager = AppSearchIndexManager(
            context = app,
            ioDispatcher = liveIoTestDispatcher(),
            backendFactory = { searchBackend },
        )
        val outboxKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val testOutbox = OfflineOutboxStore(
            rootDir = File(app.filesDir, "offline_outbox"),
            keyProvider = { outboxKey },
        )
        host.appSearchIndexManager = testManager
        host.webViewStorage.backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        host.offlineOutboxStore = testOutbox

        try {
            val duplicateAgniGrid = Grid(
                key = "custom_agni_alias",
                label = "Custom Agni Alias",
                loginUrl = Grid.AGNI.loginUrl,
            )
            val agniCacheKey = GridCacheKey.fromGrid(Grid.AGNI)
            assertEquals(agniCacheKey, GridCacheKey.fromGrid(duplicateAgniGrid))

            val updatedGrids = host.prefs.addCustomGrid(duplicateAgniGrid)
            host.customGrids.value = updatedGrids
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Shared Resident"),
            )
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = duplicateAgniGrid.key, gridLabel = duplicateAgniGrid.label, residentName = "Shared Resident"),
            )
            val _ = host.prefs.upsertSavedAccount(
                SavedAccountProfile(gridKey = duplicateAgniGrid.key, gridLabel = duplicateAgniGrid.label, residentName = "Alias Only Resident"),
            )
            host.savedAccounts.value = host.prefs.loadSavedAccounts()

            val sharedScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Shared Resident", updatedGrids)
            val aliasOnlyScope = host.prefs.canonicalAccountScope(duplicateAgniGrid.key, "Alias Only Resident", updatedGrids)

            // 1. Seed outfitLookbookStore thumbnails for both scopes.
            val sharedOutfitId = UUID.randomUUID()
            val aliasOutfitId = UUID.randomUUID()
            val thumbBytes = ByteArray(2048) { 0x4A }
            assertTrue(host.outfitLookbookStore.saveThumbnailBytes(sharedScope, sharedOutfitId, thumbBytes))
            assertTrue(host.outfitLookbookStore.saveThumbnailBytes(aliasOnlyScope, aliasOutfitId, thumbBytes))

            // 2. Seed snapshotJournalStore entries for both scopes.
            val sharedSnapshot = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                accountScope = sharedScope,
                saved = SavedMediaStoreSnapshot("shared.jpg", Uri.parse("content://media/external/images/media/101")),
                format = SnapshotFormat.JPEG,
                is360Panorama = false,
                metadata = null,
                thumbnailWebpBytes = ByteArray(256) { 0x11 },
            )
            val aliasSnapshot = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                accountScope = aliasOnlyScope,
                saved = SavedMediaStoreSnapshot("alias.jpg", Uri.parse("content://media/external/images/media/102")),
                format = SnapshotFormat.JPEG,
                is360Panorama = false,
                metadata = null,
                thumbnailWebpBytes = ByteArray(256) { 0x22 },
            )
            assertEquals(1, host.snapshotJournalStore.loadEntries(sharedScope).size)
            assertEquals(1, host.snapshotJournalStore.loadEntries(aliasOnlyScope).size)

            // 3. Seed offlineOutboxStore items for both scopes.
            assertTrue(
                testOutbox.enqueueOutfitEquip(sharedScope, sharedOutfitId, "Shared Outfit") is OfflineOutboxResult.Ok,
            )
            assertTrue(
                testOutbox.enqueueOutfitEquip(aliasOnlyScope, aliasOutfitId, "Alias Outfit") is OfflineOutboxResult.Ok,
            )

            // 4. Seed canonical and legacy chatLogStore transcripts for both scopes.
            val sharedChatRecord = ChatLogRecord(
                timestampMs = 1_700_000_000_000L,
                channelKey = "local",
                channelLabel = "Nearby",
                senderName = "Shared",
                message = "Shared resident transcript payload ".repeat(16).trim(),
                outgoing = true,
            )
            val aliasChatRecord = ChatLogRecord(
                timestampMs = 1_700_000_001_000L,
                channelKey = "local",
                channelLabel = "Nearby",
                senderName = "Alias",
                message = "Alias-only resident transcript payload ".repeat(16).trim(),
                outgoing = true,
            )
            host.chatLogStore.append(sharedScope, sharedChatRecord)
            host.chatLogStore.append(aliasOnlyScope, aliasChatRecord)
            val chatLogsRoot = File(app.filesDir, "chat_logs")
            val sharedLegacyChatDir = File(chatLogsRoot, ChatLogStore.sanitizeKey("${Grid.AGNI.key}_Shared Resident"))
            val aliasLegacyChatDir = File(chatLogsRoot, ChatLogStore.sanitizeKey("${duplicateAgniGrid.key}_Alias Only Resident"))
            val _ = sharedLegacyChatDir.mkdirs()
            File(sharedLegacyChatDir, ChatLogStore.LEGACY_FILENAME).writeText("${ChatLogStore.encodeRecord(sharedChatRecord)}\n")
            val _ = aliasLegacyChatDir.mkdirs()
            File(aliasLegacyChatDir, ChatLogStore.LEGACY_FILENAME).writeText("${ChatLogStore.encodeRecord(aliasChatRecord)}\n")

            // 5. Seed lindenLedger records for both scopes.
            val sharedLedgerRecord = LindenLedgerRecord(
                recordKey = "shared-pay-1",
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = UUID.randomUUID(),
                targetName = "Shared Vendor",
                isResident = true,
                amount = 100,
                timestampMs = 1_700_000_000_000L,
            )
            val aliasLedgerRecord = LindenLedgerRecord(
                recordKey = "alias-pay-1",
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = UUID.randomUUID(),
                targetName = "Alias Vendor",
                isResident = true,
                amount = 250,
                timestampMs = 1_700_000_001_000L,
            )
            val _ = host.lindenLedgerStore.upsert(sharedScope, sharedLedgerRecord)
            val _ = host.lindenLedgerStore.upsert(aliasOnlyScope, aliasLedgerRecord)

            // 6. Seed notecardDraftStore drafts for both scopes.
            val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
            val sharedDraft = NotecardDraft(draftKey, "Shared Draft", "Shared body ".repeat(32), 1L)
            val aliasDraft = NotecardDraft(draftKey, "Alias Draft", "Alias body ".repeat(32), 2L)
            assertTrue(host.notecardDraftStore.save(sharedScope, draftKey, sharedDraft))
            assertTrue(host.notecardDraftStore.save(aliasOnlyScope, draftKey, aliasDraft))

            // 7. Seed explorationPassportStore visited regions for both scopes.
            val _ = host.explorationPassportStore.recordVisit(sharedScope, 1000, 1000, "Shared Ahern", visitedAtEpochMs = 1_000L)
            val _ = host.explorationPassportStore.recordVisit(aliasOnlyScope, 1005, 1005, "Alias Plaza", visitedAtEpochMs = 2_000L)
            assertEquals(1, host.explorationPassportStore.loadVisitedRegions(sharedScope).size)
            assertEquals(1, host.explorationPassportStore.loadVisitedRegions(aliasOnlyScope).size)

            // Capture baseline cacheOverview before deleting the aliased custom grid.
            val beforeOverview = host.caches.overview()
            host.cacheOverview.value = beforeOverview
            val agniBytesBefore = beforeOverview.gridEntries.first { it.gridKey == agniCacheKey }.bytesUsed
            assertTrue("Expected seeded AGNI bytes before deletion", agniBytesBefore > 0L)

            host.deleteCustomGrid(duplicateAgniGrid.key)
            awaitGridCacheIdleBlocking(host)
            awaitCacheOperationNotRunning(host)

            // Exclusive alias-only scope must be purged across all six disk stores + legacy chat dir.
            assertFalse(host.outfitLookbookStore.hasThumbnail(aliasOnlyScope, aliasOutfitId))
            assertTrue(host.snapshotJournalStore.loadEntries(aliasOnlyScope).isEmpty())
            assertTrue(testOutbox.loadItems(aliasOnlyScope).isEmpty())
            assertTrue(host.chatLogStore.loadAll(aliasOnlyScope).isEmpty())
            assertFalse("Legacy alias chat log directory must be deleted", aliasLegacyChatDir.exists())
            assertTrue(host.lindenLedgerStore.loadAll(aliasOnlyScope).isEmpty())
            assertFalse(host.notecardDraftStore.exists(aliasOnlyScope, draftKey))
            assertTrue(host.explorationPassportStore.loadVisitedRegions(aliasOnlyScope).isEmpty())
            assertFalse(
                "Exclusive alias ExplorationPassportStore directory must be deleted",
                host.explorationPassportStore.accountDirectory(aliasOnlyScope).exists(),
            )

            // Surviving shared scope on AGNI must remain completely intact across all seven disk stores.
            assertTrue(host.outfitLookbookStore.hasThumbnail(sharedScope, sharedOutfitId))
            assertEquals(listOf(sharedSnapshot), host.snapshotJournalStore.loadEntries(sharedScope))
            assertEquals(1, testOutbox.loadItems(sharedScope).size)
            assertEquals(listOf(sharedChatRecord), host.chatLogStore.loadAll(sharedScope))
            assertTrue("Surviving shared legacy chat log dir must remain", sharedLegacyChatDir.exists())
            assertEquals(listOf(sharedLedgerRecord), host.lindenLedgerStore.loadAll(sharedScope))
            assertEquals(sharedDraft, host.notecardDraftStore.load(sharedScope, draftKey))
            assertEquals(1, host.explorationPassportStore.loadVisitedRegions(sharedScope).size)

            // cacheOverview must be refreshed and reflect reduced per-grid byte count on AGNI.
            val afterOverview = host.cacheOverview.value
            val agniBytesAfter = afterOverview.gridEntries.first { it.gridKey == agniCacheKey }.bytesUsed
            assertTrue(
                "cacheOverview AGNI bytes must decrease after aliased grid deletion ($agniBytesBefore -> $agniBytesAfter)",
                agniBytesAfter < agniBytesBefore,
            )
            assertEquals(
                "Shared AGNI disk cache must remain preserved while surviving grid uses it",
                host.caches.overview().gridEntries.first { it.gridKey == agniCacheKey }.bytesUsed,
                agniBytesAfter,
            )
            assertEquals(1, host.snapshotJournalStore.loadEntries(sharedScope).count { it.id == sharedSnapshot.id })
            assertTrue(host.snapshotJournalStore.loadEntries(aliasOnlyScope).none { it.id == aliasSnapshot.id })
        } finally {
            host.appSearchIndexManager = originalAppSearch
            host.webViewStorage.backend = originalWebView
            host.offlineOutboxStore = originalOutbox
        }
    }
}
