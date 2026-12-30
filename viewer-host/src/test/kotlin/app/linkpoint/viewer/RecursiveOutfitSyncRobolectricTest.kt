package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.appsearch.app.GenericDocument
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchNamespaces
import app.linkpoint.viewer.search.AppSearchSessionBackend
import app.linkpoint.viewer.search.AppSearchStorageKind
import app.linkpoint.viewer.ui.InventoryActionLogic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RecursiveOutfitSyncRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class InMemorySearchBackend(
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.PLATFORM,
    ) : AppSearchSessionBackend {
        val store: LinkedHashMap<Pair<String, String>, GenericDocument> = LinkedHashMap()
        val signal = TestSignal()

        override suspend fun putDocuments(documents: List<Any>) {
            synchronized(store) {
                for (doc in documents) {
                    val generic = GenericDocument.fromDocumentClass(doc)
                    store[generic.namespace to generic.id] = generic
                }
            }
            signal.signal()
        }

        override suspend fun removeByIds(namespace: String, ids: Set<String>) {
            synchronized(store) {
                for (id in ids) {
                    val _ = store.remove(namespace to id)
                }
            }
            signal.signal()
        }

        override suspend fun removeByNamespaces(namespaces: List<String>) {
            val target = namespaces.toSet()
            synchronized(store) {
                val _ = store.entries.removeIf { it.key.first in target }
            }
            signal.signal()
        }

        override suspend fun removeAll() {
            synchronized(store) {
                store.clear()
            }
            signal.signal()
        }

        override suspend fun queryDocumentIds(namespace: String): Set<String> = synchronized(store) {
            store.keys
                .asSequence()
                .filter { it.first == namespace }
                .map { it.second }
                .toSet()
        }

        override suspend fun search(
            query: String,
            namespaces: List<String>,
            limit: Int,
        ): List<GenericDocument> {
            val q = query.trim().lowercase(Locale.ROOT)
            val nsFilter = namespaces.toSet()
            return synchronized(store) {
                store.values
                    .asSequence()
                    .filter { nsFilter.isEmpty() || it.namespace in nsFilter }
                    .filter { doc ->
                        if (q.isEmpty()) {
                            true
                        } else {
                            doc.propertyNames.any { prop ->
                                doc.getPropertyStringArray(prop)
                                    ?.any { it.lowercase(Locale.ROOT).contains(q) } == true
                            }
                        }
                    }
                    .take(limit)
                    .toList()
            }
        }

        override fun close() = Unit

        fun outfitDocsFor(accountScope: String): List<GenericDocument> {
            val ns = AppSearchNamespaces.outfitNamespace(accountScope)
            return synchronized(store) {
                store.values.filter { it.namespace == ns }
            }
        }
    }

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        clearAppStorage()
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
        clearAppStorage()
    }

    private fun clearAppStorage() {
        val _ = File(app.filesDir, "outfit_lookbook").deleteRecursively()
    }

    private fun createHost(
        prefsName: String,
        scopeDispatcher: TestDispatcher,
        ioDispatcher: TestDispatcher,
        searchBackend: InMemorySearchBackend? = null,
    ): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            scopeDispatcher = scopeDispatcher,
            persistenceIoDispatcher = ioDispatcher,
        )
        if (searchBackend != null) {
            host.appSearchIndexManager = AppSearchIndexManager(
                context = app,
                backendFactory = { searchBackend },
            )
            host.appSearchOutfitsSyncDebounceMs = 0L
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
            ?: findDelegateFlowField(session, "socialState", fieldName)
            ?: findDelegateFlowField(session, "inventoryState", fieldName)
            ?: throw NoSuchFieldException(fieldName)
        (flow as MutableStateFlow<T>).value = value
    }

    private fun findFlowField(target: Any, fieldName: String): Any? = try {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.get(target)
    } catch (_: NoSuchFieldException) {
        null
    }

    private fun findDelegateFlowField(session: ViewerSession, delegateFieldName: String, fieldName: String): Any? {
        val delegate = findFlowField(session, delegateFieldName) ?: return null
        return findFlowField(delegate, fieldName)
    }

    private fun setSessionField(
        session: ViewerSession,
        fieldName: String,
        value: Any?,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    private fun setHostField(
        host: ViewerHost,
        fieldName: String,
        value: Any?,
    ) {
        val field = ViewerHost::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(host, value)
    }

    private fun simulateConnectedSession(
        host: ViewerHost,
        grid: Grid,
        residentName: String,
        selfId: UUID,
    ): SessionPersistenceScope {
        host.prefs.gridKey = grid.key
        host.prefs.rememberedName = residentName
        setHostField(host, "activeSessionGridKey", grid.key)
        setHostField(host, "activeSessionResidentName", residentName)
        val scope = host.beginSessionPersistenceScope(
            gridKey = grid.key,
            residentName = residentName,
            selfId = selfId,
        )
        setSessionField(host.session, "agentIdBacking", selfId)
        host.session.scene.putObject(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.45f, 0.6f, 1.8f),
            ),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        return scope
    }

    @Suppress("UNCHECKED_CAST")
    private fun drainPendingLookbookJobs(host: ViewerHost) {
        val domain = ViewerHost::class.java.getDeclaredField("inventoryAppearanceDomain").apply { isAccessible = true }.get(host)
        val lockField = domain.javaClass.getDeclaredField("lookbookWriteJobsLock").apply { isAccessible = true }
        val jobsField = domain.javaClass.getDeclaredField("pendingLookbookWriteJobsByAccount").apply { isAccessible = true }
        val lock = lockField.get(domain)!!
        val map = jobsField.get(domain) as Map<String, Set<Job>>
        val snapshot = synchronized(lock) { map.values.flatten() }
        runBlocking {
            for (job in snapshot) {
                job.join()
            }
        }
    }

    private fun makeItem(folderId: UUID, name: String, assetType: Int = 5, assetId: UUID? = UUID.randomUUID()): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = folderId,
        name = name,
        description = "",
        assetType = assetType,
        invType = assetType,
        assetId = assetId,
    )

    @Test
    fun nestedWornOutfitUpToFourLevelsDeepTriggersAutomaticLookbookSnapshot() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("nested_snapshot_capture", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val selfId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Snapshot Alice", selfId)
        scopeScheduler.runCurrent()

        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val cat1Id = UUID.randomUUID()
        val cat2Id = UUID.randomUUID()
        val cat3Id = UUID.randomUUID()
        val cat4Id = UUID.randomUUID()
        val nestedOutfitId = UUID.randomUUID()

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                cofId to InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
                myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                cat1Id to InventoryFolder(id = cat1Id, parentId = myOutfitsId, name = "Formal", typeDefault = -1, version = 1),
                cat2Id to InventoryFolder(id = cat2Id, parentId = cat1Id, name = "Evening", typeDefault = -1, version = 1),
                cat3Id to InventoryFolder(id = cat3Id, parentId = cat2Id, name = "Gala", typeDefault = -1, version = 1),
                cat4Id to InventoryFolder(id = cat4Id, parentId = cat3Id, name = "Winter", typeDefault = -1, version = 1),
                nestedOutfitId to InventoryFolder(id = nestedOutfitId, parentId = cat4Id, name = "Evening Gown", typeDefault = 47, version = 1),
            ),
            items = mapOf(
                cofId to listOf(
                    makeItem(
                        folderId = cofId,
                        name = "Evening Gown",
                        assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
                        assetId = nestedOutfitId,
                    ),
                ),
            ),
            loaded = setOf(cofId, myOutfitsId, cat1Id, cat2Id, cat3Id, cat4Id, nestedOutfitId),
        )

        setSessionFlow(host.session, "_inventory", inv)
        scopeScheduler.runCurrent()

        runBlocking {
            val _ = host.outfitThumbnailRevision.awaitState(timeoutMs = 5_000L, what = "nested outfit appearance snapshot") {
                host.outfitLookbookStore.hasAppearanceSnapshot(agniScope.accountKey, nestedOutfitId)
            }
        }

        assertTrue(
            "Wearing a 4-level nested outfit must capture an automatic Lookbook appearance snapshot",
            host.outfitLookbookStore.hasAppearanceSnapshot(agniScope.accountKey, nestedOutfitId),
        )
    }

    @Test
    fun trashedAndLibraryOutfitsNeverTriggerAutomaticLookbookSnapshot() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("trash_library_snapshot_guard", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val selfId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Guard Alice", selfId)
        scopeScheduler.runCurrent()

        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val trashedOutfitId = UUID.randomUUID()
        val libraryOutfitId = UUID.randomUUID()

        val baseFolders = mapOf(
            rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
            libRootId to InventoryFolder(id = libRootId, parentId = null, name = "Library", typeDefault = 8, version = 1),
            cofId to InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
            myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
            trashId to InventoryFolder(id = trashId, parentId = rootId, name = "Trash", typeDefault = 14, version = 1),
            trashedOutfitId to InventoryFolder(id = trashedOutfitId, parentId = trashId, name = "Trashed Gown", typeDefault = 47, version = 1),
            libraryOutfitId to InventoryFolder(id = libraryOutfitId, parentId = libRootId, name = "Starter Look", typeDefault = 47, version = 1),
        )

        // 1. Wearing a trashed outfit folder must not capture a snapshot.
        setSessionFlow(
            host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                libraryRootId = libRootId,
                folders = baseFolders,
                items = mapOf(
                    cofId to listOf(
                        makeItem(
                            folderId = cofId,
                            name = "Trashed Gown",
                            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
                            assetId = trashedOutfitId,
                        ),
                    ),
                ),
                loaded = setOf(cofId, myOutfitsId, trashId, trashedOutfitId),
            ),
        )
        scopeScheduler.runCurrent()
        drainPendingLookbookJobs(host)
        scopeScheduler.runCurrent()

        assertFalse(
            "Trashed outfit folder must never trigger an automatic Lookbook snapshot",
            host.outfitLookbookStore.hasAppearanceSnapshot(agniScope.accountKey, trashedOutfitId),
        )

        // 2. Wearing a Library outfit folder must not capture a snapshot.
        setSessionFlow(
            host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                libraryRootId = libRootId,
                folders = baseFolders,
                items = mapOf(
                    cofId to listOf(
                        makeItem(
                            folderId = cofId,
                            name = "Starter Look",
                            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
                            assetId = libraryOutfitId,
                        ),
                    ),
                ),
                loaded = setOf(cofId, myOutfitsId, libRootId, libraryOutfitId),
            ),
        )
        scopeScheduler.runCurrent()
        drainPendingLookbookJobs(host)
        scopeScheduler.runCurrent()

        assertFalse(
            "Library outfit folder must never trigger an automatic Lookbook snapshot",
            host.outfitLookbookStore.hasAppearanceSnapshot(agniScope.accountKey, libraryOutfitId),
        )
    }

    @Test
    fun recursiveMetadataSyncRetainsPartialLoadsStripsCategoriesPrunesOnFullLoadAndIndexesAppSearch() = runBlocking {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val searchBackend = InMemorySearchBackend()
        val host = createHost(
            prefsName = "recursive_metadata_appsearch",
            scopeDispatcher = scopeDispatcher,
            ioDispatcher = ioDispatcher,
            searchBackend = searchBackend,
        )

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val selfId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Wardrobe Alice", selfId)
        scopeScheduler.runCurrent()

        val rootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val topOutfitId = UUID.randomUUID()
        val formalCategoryId = UUID.randomUUID()
        val eveningSubCategoryId = UUID.randomUUID()
        val nestedOutfitId = UUID.randomUUID()
        val deletedOutfitId = UUID.randomUUID()

        val nestedTags = listOf(OutfitTag(OutfitTagFacet.STYLE, "Formal"))
        val nestedColors = listOf(0xFF102030.toInt(), 0xFFE5C100.toInt())

        // Pre-populate cached metadata as if returning from a previous session (including a stale
        // category folder entry from an older build and a previously cached nested outfit).
        host.outfitLookbookStore.saveOutfitMetadata(
            agniScope.accountKey,
            listOf(
                CachedOutfitMetadata(folderId = topOutfitId, name = "Daily Casual", itemCount = 4),
                CachedOutfitMetadata(
                    folderId = nestedOutfitId,
                    name = "Evening Gown",
                    itemCount = 7,
                    tags = nestedTags,
                    dominantColors = nestedColors,
                    wearCount = 5,
                    lastWornAtMs = 1_765_000_000_000L,
                ),
                CachedOutfitMetadata(folderId = deletedOutfitId, name = "Removed Look", itemCount = 2),
                CachedOutfitMetadata(folderId = formalCategoryId, name = "Formal", itemCount = 0),
            ),
        )

        // Phase 1: Partial load — My Outfits is loaded, but Formal category folder is NOT yet loaded.
        val partialInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                topOutfitId to InventoryFolder(id = topOutfitId, parentId = myOutfitsId, name = "Daily Casual", typeDefault = 47, version = 1),
                formalCategoryId to InventoryFolder(id = formalCategoryId, parentId = myOutfitsId, name = "Formal", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                topOutfitId to listOf(
                    makeItem(topOutfitId, "Jacket"),
                    makeItem(topOutfitId, "Jeans"),
                ),
            ),
            loaded = setOf(myOutfitsId, topOutfitId),
        )

        val revBeforePartial = host.outfitThumbnailRevision.value
        setSessionFlow(host.session, "_inventory", partialInventory)
        scopeScheduler.runCurrent()

        val _ = host.outfitThumbnailRevision.awaitState(timeoutMs = 5_000L, what = "partial outfit metadata sync") {
            it > revBeforePartial &&
                host.outfitLookbookStore.loadOutfitMetadata(agniScope.accountKey)
                    .firstOrNull { meta -> meta.folderId == topOutfitId }?.itemCount == 2
        }

        val partialCached = host.outfitLookbookStore.loadOutfitMetadata(agniScope.accountKey).associateBy { it.folderId }
        assertFalse("Stale category folder must be removed on partial load", formalCategoryId in partialCached)
        assertTrue("Nested outfit from unloaded category must be retained", nestedOutfitId in partialCached)
        assertEquals(nestedTags, host.outfitTagsByFolder.value[nestedOutfitId])
        assertEquals(nestedColors, host.outfitColorsByFolder.value[nestedOutfitId])
        assertEquals(5, host.outfitWearHistoryByFolder.value[nestedOutfitId]?.wearCount)
        assertEquals(1_765_000_000_000L, host.outfitWearHistoryByFolder.value[nestedOutfitId]?.lastWornAtMs)

        // Phase 2: Full load — Formal and Evening subcategories finish loading; Removed Look is gone.
        val fullInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                topOutfitId to InventoryFolder(id = topOutfitId, parentId = myOutfitsId, name = "Daily Casual", typeDefault = 47, version = 1),
                formalCategoryId to InventoryFolder(id = formalCategoryId, parentId = myOutfitsId, name = "Formal", typeDefault = -1, version = 1),
                eveningSubCategoryId to InventoryFolder(id = eveningSubCategoryId, parentId = formalCategoryId, name = "Evening", typeDefault = -1, version = 1),
                nestedOutfitId to InventoryFolder(id = nestedOutfitId, parentId = eveningSubCategoryId, name = "Evening Gown", typeDefault = 47, version = 1),
            ),
            items = mapOf(
                topOutfitId to listOf(
                    makeItem(topOutfitId, "Jacket"),
                    makeItem(topOutfitId, "Jeans"),
                ),
                nestedOutfitId to listOf(
                    makeItem(nestedOutfitId, "Silk Dress"),
                    makeItem(nestedOutfitId, "Heels"),
                    makeItem(nestedOutfitId, "Clutch"),
                ),
            ),
            loaded = setOf(myOutfitsId, topOutfitId, formalCategoryId, eveningSubCategoryId, nestedOutfitId),
        )

        setSessionFlow(host.session, "_inventory", fullInventory)
        scopeScheduler.runCurrent()

        val _ = host.outfitThumbnailRevision.awaitState(timeoutMs = 5_000L, what = "full outfit metadata sync") {
            val cached = host.outfitLookbookStore.loadOutfitMetadata(agniScope.accountKey)
            val byId = cached.associateBy { meta -> meta.folderId }
            byId.keys == setOf(topOutfitId, nestedOutfitId) &&
                byId[nestedOutfitId]?.itemCount == 3
        }

        val fullCached = host.outfitLookbookStore.loadOutfitMetadata(agniScope.accountKey).associateBy { it.folderId }
        assertEquals(setOf(topOutfitId, nestedOutfitId), fullCached.keys)
        assertEquals(3, fullCached[nestedOutfitId]?.itemCount)
        assertEquals(nestedTags, fullCached[nestedOutfitId]?.tags)
        assertEquals(nestedColors, fullCached[nestedOutfitId]?.dominantColors)
        assertEquals(5, fullCached[nestedOutfitId]?.wearCount)
        assertEquals(1_765_000_000_000L, fullCached[nestedOutfitId]?.lastWornAtMs)
        assertFalse("Deleted outfit must be pruned once all category folders load", deletedOutfitId in fullCached)
        assertFalse("Category folders must never be persisted as outfits", formalCategoryId in fullCached)
        assertFalse("Subcategory folders must never be persisted as outfits", eveningSubCategoryId in fullCached)

        // Verify AppSearch indexes nested wearable outfits with item counts and tags,
        // excludes organizing category folders, and drops pruned outfits.
        searchBackend.signal.awaitCondition(timeoutMs = 5_000L, what = "AppSearch outfit index sync") {
            val docs = searchBackend.outfitDocsFor(agniScope.accountKey)
            val names = docs.mapNotNull { it.getPropertyString("name") }.toSet()
            // Partial and full loads have the same names but different item counts.
            names == setOf("Daily Casual", "Evening Gown") &&
                docs.singleOrNull { it.getPropertyString("name") == "Evening Gown" }?.getPropertyLong("itemCount") == 3L
        }

        val indexedOutfits = searchBackend.outfitDocsFor(agniScope.accountKey)
        val gownDoc = indexedOutfits.first { it.getPropertyString("name") == "Evening Gown" }
        assertEquals(3L, gownDoc.getPropertyLong("itemCount"))
        assertEquals(listOf("Formal"), gownDoc.getPropertyStringArray("tags")?.toList())
        assertTrue(
            "Organizing category folders must not be indexed in AppSearch",
            indexedOutfits.none { it.getPropertyString("name") in setOf("Formal", "Evening", "Removed Look") },
        )
    }
}
