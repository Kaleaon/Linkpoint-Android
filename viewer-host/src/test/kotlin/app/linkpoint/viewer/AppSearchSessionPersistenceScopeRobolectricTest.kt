package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.appsearch.app.GenericDocument
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.saveCachedFavoriteLandmarks
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchNamespaces
import app.linkpoint.viewer.search.AppSearchSessionBackend
import app.linkpoint.viewer.search.AppSearchStorageKind
import app.linkpoint.viewer.search.FriendAppSearchDocument
import app.linkpoint.viewer.search.LandmarkAppSearchDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppSearchSessionPersistenceScopeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val openSimGrid = Grid(
        key = "custom_osgrid_appsearch_test",
        label = "Test OpenSim Grid",
        loginUrl = "https://login.opensim.example:8002/",
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        Dispatchers.resetMain()
    }

    private fun createHost(
        prefsName: String,
        backend: RecordingAppSearchBackend,
    ): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.saveCustomGrids(listOf(openSimGrid))
        val host = ViewerHost(app = app, prefs = prefs)
        host.appSearchIndexManager = AppSearchIndexManager(
            context = null,
            ioDispatcher = UnconfinedTestDispatcher(),
            backendFactory = { backend },
        )
        host.appSearchLandmarksSyncDebounceMs = 20L
        host.appSearchFriendsSyncDebounceMs = 20L
        host.appSearchOutfitsSyncDebounceMs = 20L
        createdHosts += host
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val flow = findField(session, fieldName)
            ?: findDelegateField(session, "socialState", fieldName)
            ?: findDelegateField(session, "inventoryState", fieldName)
            ?: throw NoSuchFieldException(fieldName)
        (flow as MutableStateFlow<T>).value = value
    }

    private fun findField(target: Any, fieldName: String): Any? = try {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.get(target)
    } catch (_: NoSuchFieldException) {
        null
    }

    private fun findDelegateField(session: ViewerSession, delegateFieldName: String, fieldName: String): Any? {
        val delegate = findField(session, delegateFieldName) ?: return null
        return findField(delegate, fieldName)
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
        setHostField(host, "activeSessionGridKey", grid.key)
        setHostField(host, "activeSessionResidentName", residentName)
        val scope = host.beginSessionPersistenceScope(
            gridKey = grid.key,
            residentName = residentName,
            selfId = selfId,
        )
        setSessionField(host.session, "agentIdBacking", selfId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        return scope
    }

    @Test
    fun crossGridSavedAccountsUpdateWithRetainedFavoriteLandmarksWritesZeroPriorGridLandmarks() = runBlocking {
        val backend = RecordingAppSearchBackend()
        val host = createHost("appsearch_cross_grid_saved_accounts_${UUID.randomUUID()}", backend)

        // Seed retained disconnected favorite landmarks from Grid A (Agni).
        val agniAssetId = UUID.randomUUID()
        setSessionFlow(
            host.session,
            "_favoriteLandmarks",
            listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Agni Secret Sanctuary",
                    description = "",
                    assetId = agniAssetId,
                    assetType = 3,
                    invType = 3,
                ),
            ),
        )
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.invalidateSessionPersistenceScope()

        // Seed cached favorite landmark + recent teleport for Grid B (OpenSim).
        val gridBResident = "Bob OpenSim"
        val gridBAccountScope = host.prefs.canonicalAccountScope(openSimGrid.key, gridBResident)
        val gridBNamespace = AppSearchNamespaces.landmarkNamespace(gridBAccountScope)
        host.prefs.saveCachedFavoriteLandmarks(
            openSimGrid.key,
            gridBResident,
            listOf(
                CachedFavoriteLandmark(
                    name = "OpenSim Plaza",
                    regionName = "OSRegion",
                    x = 128,
                    y = 128,
                    z = 25,
                ),
            ),
        )
        host.prefs.saveRecentTeleportLocations(
            openSimGrid.key,
            listOf(
                TeleportHistoryEntry(
                    regionName = "OSHub",
                    regionHandle = 0L,
                    x = 64f,
                    y = 64f,
                    z = 22f,
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )

        // Simulate loginImpl() updating prefs.gridKey, prefs.rememberedName, and savedAccounts
        // before clearSessionTransientStateImpl() clears retained session.favoriteLandmarks.
        host.prefs.gridKey = openSimGrid.key
        host.prefs.rememberedName = gridBResident
        host.savedAccounts.value = host.prefs.upsertSavedAccount(
            SavedAccountProfile(
                gridKey = openSimGrid.key,
                gridLabel = openSimGrid.label,
                residentName = gridBResident,
                startLocation = "last",
                lastLoginMs = 1_700_000_001_000L,
            ),
        )

        withTimeout(2_000L) {
            val _ = backend.putEvents.first {
                backend.landmarksIn(gridBNamespace).any { it.name == "OpenSim Plaza" }
            }
        }
        delay(80L)

        val indexedGridBLandmarks = backend.landmarksIn(gridBNamespace)
        assertTrue(
            "Expected Grid B cached favorite landmark to be indexed",
            indexedGridBLandmarks.any { it.name == "OpenSim Plaza" },
        )
        assertTrue(
            "Expected Grid B recent teleport to be indexed",
            indexedGridBLandmarks.any { it.regionName == "OSHub" },
        )
        assertFalse(
            "Prior-grid retained live favorite landmark must never bleed into Grid B namespace",
            indexedGridBLandmarks.any { it.name == "Agni Secret Sanctuary" || it.assetId == agniAssetId.toString() },
        )
    }

    @Test
    fun invalidatingSessionPersistenceScopeDuringDebounceAbortsLandmarksAndFriendsWrites() = runBlocking {
        val backend = RecordingAppSearchBackend()
        val host = createHost("appsearch_debounce_invalidate_${UUID.randomUUID()}", backend)
        host.appSearchLandmarksSyncDebounceMs = 200L
        host.appSearchFriendsSyncDebounceMs = 200L

        val agniLandmarkAsset = UUID.randomUUID()
        setSessionFlow(
            host.session,
            "_favoriteLandmarks",
            listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Agni Debounced Landmark",
                    description = "",
                    assetId = agniLandmarkAsset,
                    assetType = 3,
                    invType = 3,
                ),
            ),
        )
        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        val agniFriend = Friend(
            id = UUID.randomUUID(),
            rightsGiven = 0,
            rightsHas = 0,
            name = "Agni Debounced Friend",
            online = true,
        )

        host.scheduleAppSearchLandmarksSync(
            accountScope = agniScope.accountKey,
            gridKey = agniScope.gridKey,
            residentName = agniScope.residentName,
            persistenceScope = agniScope,
        )
        host.scheduleAppSearchFriendsSync(
            accountScope = agniScope.accountKey,
            friends = listOf(agniFriend),
            persistenceScope = agniScope,
        )

        // Invalidate the session persistence scope before the 200ms debounce window elapses.
        host.invalidateSessionPersistenceScope()
        delay(300L)

        val landmarkNs = AppSearchNamespaces.landmarkNamespace(agniScope.accountKey)
        val friendNs = AppSearchNamespaces.friendNamespace(agniScope.accountKey)
        assertTrue(
            "Invalidated scope must abort pending landmark AppSearch write",
            backend.landmarksIn(landmarkNs).isEmpty(),
        )
        assertTrue(
            "Invalidated scope must abort pending friend AppSearch write",
            backend.friendsIn(friendNs).isEmpty(),
        )
    }

    @Test
    fun switchActiveGridCacheLockedCancelsAndJoinsPendingOutgoingAppSearchJobs() = runBlocking {
        val putStarted = CompletableDeferred<Unit>()
        val releasePut = CompletableDeferred<Unit>()
        val putCancelled = MutableStateFlow(false)
        val backend = RecordingAppSearchBackend(
            onPutStarted = {
                val _ = putStarted.complete(Unit)
                try {
                    releasePut.await()
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    putCancelled.value = true
                    throw ce
                }
            },
        )
        val host = createHost("appsearch_grid_switch_cancel_${UUID.randomUUID()}", backend)
        host.appSearchLandmarksSyncDebounceMs = 0L
        host.appSearchFriendsSyncDebounceMs = 200L

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        host.prefs.saveCachedFavoriteLandmarks(
            Grid.AGNI.key,
            "Alice Agni",
            listOf(
                CachedFavoriteLandmark(
                    name = "Outgoing Agni Landmark",
                    regionName = "AgniSim",
                    x = 128,
                    y = 128,
                    z = 25,
                ),
            ),
        )

        host.scheduleAppSearchLandmarksSync(
            accountScope = agniScope.accountKey,
            gridKey = agniScope.gridKey,
            residentName = agniScope.residentName,
            persistenceScope = agniScope,
        )
        host.scheduleAppSearchFriendsSync(
            accountScope = agniScope.accountKey,
            friends = listOf(
                Friend(
                    id = UUID.randomUUID(),
                    rightsGiven = 0,
                    rightsHas = 0,
                    name = "Outgoing Agni Friend",
                    online = true,
                ),
            ),
            persistenceScope = agniScope,
        )

        // Wait until the outgoing grid's landmark sync is actively in-flight in AppSearch.
        withTimeout(2_000L) {
            putStarted.await()
        }

        // Switch active grid cache from Agni to OpenSim while both AppSearch syncs are active/pending.
        host.withGridCacheLock {
            host.switchActiveGridCacheLocked(grid = openSimGrid)
        }
        assertEquals(GridCacheKey.fromGrid(openSimGrid), host.activeGridCacheKey.value)
        assertTrue(
            "switchActiveGridCacheLocked must cancel and join the in-flight outgoing AppSearch sync before returning",
            putCancelled.value,
        )
        val _ = releasePut.complete(Unit)
        delay(240L)

        val agniLandmarkNs = AppSearchNamespaces.landmarkNamespace(agniScope.accountKey)
        val agniFriendNs = AppSearchNamespaces.friendNamespace(agniScope.accountKey)
        assertTrue(
            "switchActiveGridCacheLocked must cancel outgoing grid landmark AppSearch sync",
            backend.landmarksIn(agniLandmarkNs).isEmpty(),
        )
        assertTrue(
            "switchActiveGridCacheLocked must cancel outgoing grid friend AppSearch sync",
            backend.friendsIn(agniFriendNs).isEmpty(),
        )
    }

    @Test
    fun friendEmissionsDuringLogoutAfterScopeInvalidationDoNotWriteToFallbackPrefsGrid() = runBlocking {
        val backend = RecordingAppSearchBackend()
        val host = createHost("appsearch_logout_friends_${UUID.randomUUID()}", backend)

        // Configure fallback prefs to Grid B while connected to Grid A.
        val fallbackResident = "Bob Fallback"
        host.prefs.gridKey = openSimGrid.key
        host.prefs.rememberedName = fallbackResident
        val fallbackScope = host.prefs.canonicalAccountScope(openSimGrid.key, fallbackResident)
        val fallbackFriendNs = AppSearchNamespaces.friendNamespace(fallbackScope)

        val aliceId = UUID.randomUUID()
        val _ = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)

        // Simulate performLogoutImpl(): activeSessionGridKey cleared and scope invalidated
        // while session.state is still CONNECTED before async session.logout() completes.
        setHostField(host, "activeSessionGridKey", "")
        setHostField(host, "activeSessionResidentName", "")
        host.invalidateSessionPersistenceScope()

        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = UUID.randomUUID(),
                    rightsGiven = 0,
                    rightsHas = 0,
                    name = "Agni Logout Ghost Friend",
                    online = true,
                ),
            ),
        )
        delay(100L)

        assertTrue(
            "Friend emission after scope invalidation must not write to fallback prefs.gridKey namespace",
            backend.friendsIn(fallbackFriendNs).isEmpty(),
        )
    }

    @Test
    fun offlineFullAccountSyncIndexesOnlyCachedLandmarksAndSkipsLiveSessionState() = runBlocking {
        val backend = RecordingAppSearchBackend()
        val host = createHost("appsearch_offline_full_sync_${UUID.randomUUID()}", backend)

        val gridBResident = "Offline Bob"
        host.prefs.gridKey = openSimGrid.key
        host.prefs.rememberedName = gridBResident
        val gridBScope = host.prefs.canonicalAccountScope(openSimGrid.key, gridBResident)
        val gridBLandmarkNs = AppSearchNamespaces.landmarkNamespace(gridBScope)
        val gridBFriendNs = AppSearchNamespaces.friendNamespace(gridBScope)

        // Retain stale Grid A live landmarks and friends while disconnected.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.invalidateSessionPersistenceScope()
        setSessionFlow(
            host.session,
            "_favoriteLandmarks",
            listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Stale Agni Live Landmark",
                    description = "",
                    assetId = UUID.randomUUID(),
                    assetType = 3,
                    invType = 3,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = UUID.randomUUID(),
                    rightsGiven = 0,
                    rightsHas = 0,
                    name = "Stale Agni Live Friend",
                    online = true,
                ),
            ),
        )
        host.prefs.saveCachedFavoriteLandmarks(
            openSimGrid.key,
            gridBResident,
            listOf(
                CachedFavoriteLandmark(
                    name = "Cached Grid B Home",
                    regionName = "HomeSim",
                    x = 100,
                    y = 100,
                    z = 30,
                ),
            ),
        )

        host.scheduleAppSearchFullAccountSync()

        withTimeout(2_000L) {
            val _ = backend.putEvents.first {
                backend.landmarksIn(gridBLandmarkNs).any { it.name == "Cached Grid B Home" }
            }
        }
        delay(80L)

        val indexedLandmarks = backend.landmarksIn(gridBLandmarkNs)
        assertEquals(listOf("Cached Grid B Home"), indexedLandmarks.map { it.name })
        assertTrue(
            "Offline full account sync must not index live session friends",
            backend.friendsIn(gridBFriendNs).isEmpty(),
        )
    }

    private class RecordingAppSearchBackend(
        private val onPutStarted: (suspend () -> Unit)? = null,
    ) : AppSearchSessionBackend {
        override val storageKind: AppSearchStorageKind = AppSearchStorageKind.PLATFORM
        val putEvents = MutableStateFlow(0)
        private val recordedDocuments = CopyOnWriteArrayList<Any>()

        fun landmarksIn(namespace: String): List<LandmarkAppSearchDocument> = recordedDocuments.filterIsInstance<LandmarkAppSearchDocument>().filter { it.namespace == namespace }

        fun friendsIn(namespace: String): List<FriendAppSearchDocument> = recordedDocuments.filterIsInstance<FriendAppSearchDocument>().filter { it.namespace == namespace }

        override suspend fun putDocuments(documents: List<Any>) {
            onPutStarted?.invoke()
            val _ = recordedDocuments.addAll(documents)
            putEvents.update { it + 1 }
        }

        override suspend fun removeByIds(namespace: String, ids: Set<String>) = Unit

        override suspend fun removeByNamespaces(namespaces: List<String>) = Unit

        override suspend fun removeAll() = Unit

        override suspend fun queryDocumentIds(namespace: String): Set<String> = emptySet()

        override suspend fun search(
            query: String,
            namespaces: List<String>,
            limit: Int,
        ): List<GenericDocument> = emptyList()

        override fun close() = Unit
    }
}
