package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.CachedNotecardIndexEntry
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostSnapshotLookbookGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val customGridA = Grid(
        key = "custom_guard_grid_a",
        label = "Custom Guard Grid A",
        loginUrl = "https://login.guard-a.example:8002/",
    )

    private val customGridB = Grid(
        key = "custom_guard_grid_b",
        label = "Custom Guard Grid B",
        loginUrl = "https://login.guard-a.example:8002/",
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        clearStoreDirs()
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
        clearStoreDirs()
    }

    private fun clearStoreDirs() {
        val _ = File(app.filesDir, "offline_inventory_snapshots").deleteRecursively()
        val _ = File(app.filesDir, "outfit_lookbook").deleteRecursively()
    }

    private fun createHost(
        name: String,
        scopeDispatcher: TestDispatcher? = null,
        ioDispatcher: TestDispatcher? = null,
        customGrids: List<Grid> = emptyList(),
    ): ViewerHost {
        val sp = app.getSharedPreferences(
            "snapshot_lookbook_guard_${name}_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        if (customGrids.isNotEmpty()) {
            prefs.saveCustomGrids(customGrids)
        }
        val host = if (scopeDispatcher != null && ioDispatcher != null) {
            ViewerHost(
                app = app,
                prefs = prefs,
                scopeDispatcher = scopeDispatcher,
                persistenceIoDispatcher = ioDispatcher,
            )
        } else {
            ViewerHost(app = app, prefs = prefs)
        }
        createdHosts += host
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val flow = findFlowField(session, fieldName)
            ?: findDelegateFlowField(session, "inventoryState", fieldName)
            ?: findDelegateFlowField(session, "socialState", fieldName)
            ?: throw NoSuchFieldException(fieldName)
        (flow as MutableStateFlow<T>).value = value
    }

    private fun findFlowField(target: Any, fieldName: String): Any? = runCatching {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.get(target)
    }.getOrNull()

    private fun findDelegateFlowField(
        session: ViewerSession,
        delegateFieldName: String,
        fieldName: String,
    ): Any? {
        val delegate = findFlowField(session, delegateFieldName) ?: return null
        return findFlowField(delegate, fieldName)
    }

    private fun sampleInventory(folderName: String): InventoryState {
        val rootId = UUID.randomUUID()
        val childId = UUID.randomUUID()
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                childId to InventoryFolder(childId, rootId, folderName, -1, 1),
            ),
            loaded = setOf(rootId, childId),
        )
    }

    @Test
    fun resolveLiveSessionAccountScopeOrNull_requiresLiveSessionFieldsWithoutPrefsFallback() {
        val host = createHost("strict_live_scope")
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Prefs Fallback"

        assertNull(host.resolveLiveSessionAccountScopeOrNull())

        host.activeSessionGridKey = Grid.ADITI.key
        host.activeSessionResidentName = ""
        assertNull(host.resolveLiveSessionAccountScopeOrNull())

        host.activeSessionGridKey = ""
        host.activeSessionResidentName = "Live Resident"
        assertNull(host.resolveLiveSessionAccountScopeOrNull())

        host.activeSessionGridKey = Grid.ADITI.key
        host.activeSessionResidentName = "Live Resident"
        assertEquals(
            host.prefs.canonicalAccountScope(Grid.ADITI.key, "Live Resident"),
            host.resolveLiveSessionAccountScopeOrNull(),
        )
    }

    @Test
    fun inventoryDebounceCollector_abortsWithoutCrossGridWriteWhenGridSwitchesDuringDebounce() = runBlocking {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("debounce_grid_switch", scopeDispatcher = dispatcher, ioDispatcher = dispatcher)
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Agni")
        val osgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Bob Osgrid")

        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Alice Agni"
        val _ = host.beginSessionPersistenceScope(Grid.AGNI.key, "Alice Agni", UUID.randomUUID())
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()

        setSessionFlow(host.session, "_inventory", sampleInventory("Agni Exclusive Folder"))
        scheduler.advanceTimeBy(750L)
        scheduler.runCurrent()

        // Switch grids mid-debounce, mirroring ViewerHostLoginLifecycleExtensions.
        host.invalidateSessionPersistenceScope()
        host.activeSessionGridKey = Grid.OSGRID.key
        host.activeSessionResidentName = "Bob Osgrid"

        scheduler.advanceTimeBy(2_000L)
        scheduler.runCurrent()
        host.awaitGridCacheIdle()

        assertNull(
            "Old grid snapshot must not be written after switching grids during debounce",
            host.offlineInventorySnapshotStore.loadSnapshot(agniScope),
        )
        assertNull(
            "New grid directory must never receive prior grid's debounced inventory",
            host.offlineInventorySnapshotStore.loadSnapshot(osgridScope),
        )
    }

    @Test
    fun inventoryDebounceCollector_abortsWhenResidentSwitchesOnSameGridDuringDebounce() = runBlocking {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("debounce_account_switch", scopeDispatcher = dispatcher, ioDispatcher = dispatcher)
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Agni")
        val charlieScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Charlie Agni")

        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Alice Agni"
        val _ = host.beginSessionPersistenceScope(Grid.AGNI.key, "Alice Agni", UUID.randomUUID())
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()

        setSessionFlow(host.session, "_inventory", sampleInventory("Alice Private Folder"))
        scheduler.advanceTimeBy(750L)
        scheduler.runCurrent()

        host.activeSessionResidentName = "Charlie Agni"

        scheduler.advanceTimeBy(2_000L)
        scheduler.runCurrent()
        host.awaitGridCacheIdle()

        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(aliceScope))
        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(charlieScope))
    }

    @Test
    fun inventoryDebounceCollector_writesSnapshotWhenSessionAndEpochStayUnchanged() = runBlocking {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("debounce_happy_path", scopeDispatcher = dispatcher, ioDispatcher = dispatcher)
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Agni")

        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Alice Agni"
        val _ = host.beginSessionPersistenceScope(Grid.AGNI.key, "Alice Agni", UUID.randomUUID())
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()

        setSessionFlow(host.session, "_inventory", sampleInventory("Persisted Folder"))
        scheduler.advanceTimeBy(2_000L)
        scheduler.runCurrent()
        host.awaitGridCacheIdle()

        val saved = host.offlineInventorySnapshotStore.loadSnapshot(agniScope)
        assertNotNull(saved)
        assertTrue(saved!!.folders.any { it.name == "Persisted Folder" })
    }

    @Test
    fun queuedWriters_abortAfterActiveGridClearAndSkipLookbookUiUpdates() = runBlocking {
        val host = createHost("post_clear_active_grid")
        val scope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Clear Race Alice")
        val outfitFolderId = UUID.randomUUID()

        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Clear Race Alice"
        val persistenceScope = host.beginSessionPersistenceScope(Grid.AGNI.key, "Clear Race Alice", UUID.randomUUID())
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        val lockAcquired = CompletableDeferred<Unit>()
        val releaseLock = CompletableDeferred<Unit>()
        var revisionAfterClear = -1L
        val holderJob = launch(Dispatchers.IO) {
            host.withGridCacheLock {
                val _ = lockAcquired.complete(Unit)
                releaseLock.await()
                host.clearActiveGridCachesLocked()
                revisionAfterClear = host.outfitThumbnailRevision.value
            }
        }
        withTimeout(5_000L) { lockAcquired.await() }

        val snapJob = host.persistInventorySnapshotAsync(sampleInventory("Stale Folder"), accountScope = scope)
        val ncJob = host.recordCachedNotecardAsync(UUID.randomUUID(), accountScope = scope)
        val lookbookJob = host.syncOutfitMetadataAsync(
            entries = listOf(
                CachedOutfitMetadata(
                    folderId = outfitFolderId,
                    name = "Stale Outfit",
                    itemCount = 3,
                    tags = listOf(OutfitTag(OutfitTagFacet.STYLE, "Casual")),
                ),
            ),
            accountScope = scope,
            persistenceScope = persistenceScope,
        )

        val _ = releaseLock.complete(Unit)
        withTimeout(5_000L) {
            holderJob.join()
            snapJob?.join()
            ncJob?.join()
            lookbookJob?.join()
            host.awaitGridCacheIdle()
        }

        assertFalse(host.offlineInventorySnapshotStore.hasOfflineData(scope))
        assertTrue(host.outfitLookbookStore.loadOutfitMetadata(scope).isEmpty())
        assertEquals(revisionAfterClear, host.outfitThumbnailRevision.value)
        assertFalse(host.outfitTagsByFolder.value.containsKey(outfitFolderId))
    }

    @Test
    fun queuedWriters_abortAfterSingleGridClearAndAllGridClear() = runBlocking {
        val host = createHost("post_clear_single_and_all")
        val osgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Inactive Grid User")
        val osgridCacheKey = GridCacheKey.fromGrid(Grid.OSGRID)

        // Single-grid clear on inactive grid while writes are queued behind gridCacheMutex.
        val singleLockAcquired = CompletableDeferred<Unit>()
        val singleRelease = CompletableDeferred<Unit>()
        val singleHolder = launch(Dispatchers.IO) {
            host.withGridCacheLock {
                val _ = singleLockAcquired.complete(Unit)
                singleRelease.await()
                host.clearGridCacheLocked(osgridCacheKey)
            }
        }
        withTimeout(5_000L) { singleLockAcquired.await() }

        val snap1 = host.persistInventorySnapshotAsync(sampleInventory("OSGrid Stale"), accountScope = osgridScope)
        val nc1 = host.recordCachedNotecardAsync(UUID.randomUUID(), accountScope = osgridScope)
        val lookbook1 = host.syncOutfitMetadataAsync(
            entries = listOf(CachedOutfitMetadata(folderId = UUID.randomUUID(), name = "OSGrid Outfit", itemCount = 1)),
            accountScope = osgridScope,
        )

        val _ = singleRelease.complete(Unit)
        withTimeout(5_000L) {
            singleHolder.join()
            snap1?.join()
            nc1?.join()
            lookbook1?.join()
            host.awaitGridCacheIdle()
        }
        assertFalse(host.offlineInventorySnapshotStore.hasOfflineData(osgridScope))
        assertTrue(host.outfitLookbookStore.loadOutfitMetadata(osgridScope).isEmpty())

        // All-grid clear while writes are queued behind gridCacheMutex.
        val allLockAcquired = CompletableDeferred<Unit>()
        val allRelease = CompletableDeferred<Unit>()
        val allHolder = launch(Dispatchers.IO) {
            host.withGridCacheLock {
                val _ = allLockAcquired.complete(Unit)
                allRelease.await()
                host.clearAllGridCachesLocked()
            }
        }
        withTimeout(5_000L) { allLockAcquired.await() }

        val snap2 = host.persistInventorySnapshotAsync(sampleInventory("AllClear Stale"), accountScope = osgridScope)
        val nc2 = host.recordCachedNotecardAsync(UUID.randomUUID(), accountScope = osgridScope)
        val lookbook2 = host.syncOutfitMetadataAsync(
            entries = listOf(CachedOutfitMetadata(folderId = UUID.randomUUID(), name = "AllClear Outfit", itemCount = 2)),
            accountScope = osgridScope,
        )

        val _ = allRelease.complete(Unit)
        withTimeout(5_000L) {
            allHolder.join()
            snap2?.join()
            nc2?.join()
            lookbook2?.join()
            host.awaitGridCacheIdle()
        }
        assertFalse(host.offlineInventorySnapshotStore.hasOfflineData(osgridScope))
        assertTrue(host.outfitLookbookStore.loadOutfitMetadata(osgridScope).isEmpty())
    }

    @Test
    fun deleteCustomGrid_advancesTopologyEpochForSharedAndFullPurgeAndRejectsQueuedWrites() = runBlocking {
        val host = createHost(
            "delete_custom_grid",
            customGrids = listOf(customGridA, customGridB),
        )
        val accountA = SavedAccountProfile(customGridA.key, customGridA.label, "Resident A")
        val accountB = SavedAccountProfile(customGridB.key, customGridB.label, "Resident B")
        val _ = host.prefs.upsertSavedAccount(accountA)
        val _ = host.prefs.upsertSavedAccount(accountB)
        val scopeA = host.prefs.canonicalAccountScope(customGridA.key, "Resident A")
        val scopeB = host.prefs.canonicalAccountScope(customGridB.key, "Resident B")

        // Seed both accounts (gridA and gridB share the same canonical cache key).
        assertTrue(host.offlineInventorySnapshotStore.saveSnapshot(scopeA, sampleInventory("Grid A Folder")))
        assertTrue(host.offlineInventorySnapshotStore.saveSnapshot(scopeB, sampleInventory("Grid B Folder")))
        val _ = host.outfitLookbookStore.syncOutfitMetadataPreservingTags(
            scopeA,
            listOf(CachedOutfitMetadata(UUID.randomUUID(), "Grid A Outfit", 1)),
        )
        val _ = host.outfitLookbookStore.syncOutfitMetadataPreservingTags(
            scopeB,
            listOf(CachedOutfitMetadata(UUID.randomUUID(), "Grid B Outfit", 1)),
        )

        // 1) Shared-key purge when deleting customGridA while customGridB remains.
        val epochBeforeShared = host.currentCacheTopologyEpoch()
        host.deleteCustomGrid(customGridA.key)
        withTimeout(5_000L) { host.awaitGridCacheIdle() }

        assertTrue(
            "Shared-key deleteCustomGrid must advance cacheTopologyEpoch",
            host.currentCacheTopologyEpoch() > epochBeforeShared,
        )
        assertFalse(host.offlineInventorySnapshotStore.hasOfflineData(scopeA))
        assertTrue(host.outfitLookbookStore.loadOutfitMetadata(scopeA).isEmpty())
        assertTrue(host.offlineInventorySnapshotStore.hasOfflineData(scopeB))

        // 2) Full grid purge when deleting the remaining customGridB.
        val epochBeforeFull = host.currentCacheTopologyEpoch()
        host.deleteCustomGrid(customGridB.key)
        withTimeout(5_000L) { host.awaitGridCacheIdle() }

        assertTrue(
            "Full-grid deleteCustomGrid must advance cacheTopologyEpoch",
            host.currentCacheTopologyEpoch() > epochBeforeFull,
        )
        assertFalse(host.offlineInventorySnapshotStore.hasOfflineData(scopeB))
        assertTrue(host.outfitLookbookStore.loadOutfitMetadata(scopeB).isEmpty())
    }

    @Test
    fun removeSavedAccount_serializesClearUnderGridCacheMutexTrackedByAwaitGridCacheIdle() = runBlocking {
        val host = createHost("remove_saved_account_mutex")
        val profile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Removed Resident")
        val _ = host.prefs.upsertSavedAccount(profile)
        val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)

        assertTrue(host.offlineInventorySnapshotStore.saveSnapshot(scope, sampleInventory("Initial Folder")))
        assertTrue(
            host.offlineInventorySnapshotStore.recordCachedNotecard(
                scope,
                CachedNotecardIndexEntry(
                    itemId = UUID.randomUUID().toString(),
                    assetId = UUID.randomUUID().toString(),
                    title = "Initial Note",
                    folderPath = "Notecards",
                    lastReadAtMs = 1_000L,
                ),
            ),
        )
        val _ = host.outfitLookbookStore.syncOutfitMetadataPreservingTags(
            scope,
            listOf(CachedOutfitMetadata(UUID.randomUUID(), "Initial Outfit", 2)),
        )

        val epochBefore = host.currentCacheTopologyEpoch()
        val lockAcquired = CompletableDeferred<Unit>()
        val releaseLock = CompletableDeferred<Unit>()
        val holderJob = launch(Dispatchers.IO) {
            host.withGridCacheLock {
                val _ = lockAcquired.complete(Unit)
                releaseLock.await()
            }
        }
        withTimeout(5_000L) { lockAcquired.await() }

        // Queue writes and call removeSavedAccount while gridCacheMutex is held:
        // removeSavedAccount must NOT block the caller thread.
        val snapJob = host.persistInventorySnapshotAsync(sampleInventory("Queued Folder"), accountScope = scope)
        val ncJob = host.recordCachedNotecardAsync(UUID.randomUUID(), accountScope = scope)
        val lookbookJob = host.syncOutfitMetadataAsync(
            entries = listOf(CachedOutfitMetadata(UUID.randomUUID(), "Queued Outfit", 4)),
            accountScope = scope,
        )
        host.removeSavedAccount(profile)

        val idleWaiter = async(Dispatchers.IO) { host.awaitGridCacheIdle() }
        assertFalse(
            "awaitGridCacheIdle must wait while removeSavedAccount and write jobs are pending",
            idleWaiter.isCompleted,
        )

        val _ = releaseLock.complete(Unit)
        withTimeout(5_000L) {
            holderJob.join()
            snapJob?.join()
            ncJob?.join()
            lookbookJob?.join()
            idleWaiter.await()
        }

        assertTrue(
            "removeSavedAccount must advance cacheTopologyEpoch under gridCacheMutex",
            host.currentCacheTopologyEpoch() > epochBefore,
        )
        assertFalse(host.offlineInventorySnapshotStore.hasOfflineData(scope))
        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(scope))
        assertTrue(host.offlineInventorySnapshotStore.loadCachedNotecards(scope).isEmpty())
        assertTrue(host.outfitLookbookStore.loadOutfitMetadata(scope).isEmpty())
    }
}
