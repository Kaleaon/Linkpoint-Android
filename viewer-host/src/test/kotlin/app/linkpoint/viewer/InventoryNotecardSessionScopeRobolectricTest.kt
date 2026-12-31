package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.InventoryResetSnapshot
import app.linkpoint.core.NotecardCachedEvent
import app.linkpoint.core.SessionOriginScope
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class InventoryNotecardSessionScopeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val openSimGrid = Grid(
        key = "custom_osgrid_test",
        label = "Test OpenSim Grid",
        loginUrl = "https://login.opensim.example:8002/",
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
        File(app.filesDir, "offline_inventory_snapshots").deleteRecursively()
        File(app.filesDir, "chat_logs").deleteRecursively()
        File(app.filesDir, "offline_outbox").deleteRecursively()
        File(app.filesDir, "outfit_lookbook").deleteRecursively()
    }

    private fun createHost(
        prefsName: String,
        scopeDispatcher: TestDispatcher,
        ioDispatcher: TestDispatcher,
    ): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.saveCustomGrids(listOf(openSimGrid))
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            scopeDispatcher = scopeDispatcher,
            persistenceIoDispatcher = ioDispatcher,
        )
        createdHosts += host
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val flow = findFieldValue(session, fieldName)
            ?: findDelegateFieldValue(session, "socialState", fieldName)
            ?: findDelegateFieldValue(session, "inventoryState", fieldName)
            ?: throw NoSuchFieldException(fieldName)
        (flow as MutableStateFlow<T>).value = value
    }

    private fun findFieldValue(target: Any, fieldName: String): Any? = try {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.get(target)
    } catch (_: NoSuchFieldException) {
        null
    }

    private fun findDelegateFieldValue(session: ViewerSession, delegateName: String, fieldName: String): Any? {
        val delegate = findFieldValue(session, delegateName) ?: return null
        return findFieldValue(delegate, fieldName)
    }

    private fun setDelegateField(session: ViewerSession, delegateName: String, fieldName: String, value: Any?) {
        val delegate = findFieldValue(session, delegateName) ?: throw NoSuchFieldException(delegateName)
        val field = delegate.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(delegate, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun completeLogoutDone(session: ViewerSession) {
        val deferred = (
            findFieldValue(session, "logoutDone")
                ?: findDelegateFieldValue(session, "worldState", "logoutDone")
            ) as? kotlinx.coroutines.CompletableDeferred<Unit>
        assertNotNull("Expected session.logout() to install logoutDone", deferred)
        val _ = deferred!!.complete(Unit)
    }

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    private fun setHostField(host: ViewerHost, fieldName: String, value: Any?) {
        val field = ViewerHost::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(host, value)
    }

    private fun sampleInventory(folderName: String, itemName: String, assetId: UUID = UUID.randomUUID()): InventoryState {
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, folderName, 7, 1),
            ),
            items = mapOf(
                folderId to listOf(
                    InventoryItem(
                        id = itemId,
                        parentId = folderId,
                        name = itemName,
                        assetType = 7,
                        invType = 7,
                        description = "",
                        assetId = assetId,
                    ),
                ),
            ),
            loaded = setOf(rootId, folderId),
        )
    }

    private fun pinInventoryOrigin(
        session: ViewerSession,
        grid: Grid,
        residentName: String,
        agentId: UUID,
        generation: Long = 1L,
    ): SessionOriginScope {
        val origin = SessionOriginScope(
            gridKey = grid.key.lowercase(),
            residentName = residentName,
            agentId = agentId,
            connectionGeneration = generation,
        )
        setDelegateField(session, "inventoryState", "inventoryOriginScope", origin)
        return origin
    }

    @Test
    fun disconnectedGridSwitchPersistsPriorInventoryOnlyUnderOriginGrid() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val host = createHost(
            "inv_scope_disconnected_switch",
            StandardTestDispatcher(scopeScheduler),
            StandardTestDispatcher(ioScheduler),
        )
        val aliceId = UUID.randomUUID()
        val gridAScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val gridBScope = host.prefs.canonicalAccountScope(openSimGrid.key, "Alice Resident")

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        setHostField(host, "activeSessionGridKey", Grid.AGNI.key)
        setHostField(host, "activeSessionResidentName", "Alice Resident")
        setSessionFlow(host.session, "_inventory", sampleInventory("Agni Notes", "Agni Secret"))
        val _ = pinInventoryOrigin(host.session, Grid.AGNI, "Alice Resident", aliceId)

        // Disconnected grid switch mutates prefs.gridKey and clears activeSessionGridKey before
        // switchActiveGridCacheLocked invokes session.setActiveGrid(openSimGrid).
        host.selectActiveGridImpl(openSimGrid.key)
        val deadlineMs = System.currentTimeMillis() + 5_000L
        while (host.offlineInventorySnapshotStore.loadSnapshot(gridAScope) == null && System.currentTimeMillis() < deadlineMs) {
            scopeScheduler.runCurrent()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            ioScheduler.runCurrent()
            Thread.sleep(20L)
        }
        scopeScheduler.runCurrent()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        ioScheduler.runCurrent()

        val savedAgni = host.offlineInventorySnapshotStore.loadSnapshot(gridAScope)
        assertNotNull("Agni inventory should persist under Agni's offline store", savedAgni)
        assertEquals(listOf("Agni Secret"), savedAgni!!.items.map { it.name })
        assertNull(
            "OpenSim grid store must not receive Agni inventory on disconnected grid switch",
            host.offlineInventorySnapshotStore.loadSnapshot(gridBScope),
        )
    }

    @Test
    fun crossGridLoginAndAccountSwitchDoNotWritePriorInventoryUnderIncomingAccount() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val host = createHost(
            "inv_scope_cross_grid_login",
            StandardTestDispatcher(scopeScheduler),
            StandardTestDispatcher(ioScheduler),
        )
        val aliceId = UUID.randomUUID()
        val agniAliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val aditiBobScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Bob Resident")

        // Simulate Grid A inventory retained while disconnected, then loginImpl mutates prefs to Grid B / Bob
        // before calling clearSessionTransientStateImpl -> session.setActiveGrid(Grid.ADITI).
        setSessionFlow(host.session, "_inventory", sampleInventory("Alice Folder", "Alice Item"))
        val _ = pinInventoryOrigin(host.session, Grid.AGNI, "Alice Resident", aliceId)
        host.prefs.gridKey = Grid.ADITI.key
        host.prefs.rememberedName = "Bob Resident"

        host.clearSessionTransientStateImpl(userInitiated = false, clearTransientUserStores = true)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val savedAlice = host.offlineInventorySnapshotStore.loadSnapshot(agniAliceScope)
        assertNotNull("Alice's inventory should save under Agni/Alice", savedAlice)
        assertEquals(listOf("Alice Item"), savedAlice!!.items.map { it.name })
        assertNull(
            "Incoming Bob/Aditi account must not receive Alice's inventory",
            host.offlineInventorySnapshotStore.loadSnapshot(aditiBobScope),
        )

        // Now verify switchToSavedAccountImpl from disconnected state does not bleed into target account.
        val bobId = UUID.randomUUID()
        val osCarolScope = host.prefs.canonicalAccountScope(openSimGrid.key, "Carol Resident")
        setSessionFlow(host.session, "_inventory", sampleInventory("Bob Folder", "Bob Item"))
        val _ = pinInventoryOrigin(host.session, Grid.ADITI, "Bob Resident", bobId)
        val carolProfile = SavedAccountProfile(
            gridKey = openSimGrid.key,
            gridLabel = openSimGrid.label,
            residentName = "Carol Resident",
        )
        host.switchToSavedAccountImpl(carolProfile)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val savedBob = host.offlineInventorySnapshotStore.loadSnapshot(aditiBobScope)
        assertNotNull("Bob's inventory should save under Aditi/Bob", savedBob)
        assertEquals(listOf("Bob Item"), savedBob!!.items.map { it.name })
        assertNull(
            "Target Carol/OpenSim account must not receive Bob's inventory",
            host.offlineInventorySnapshotStore.loadSnapshot(osCarolScope),
        )
    }

    @Test
    fun explicitLogoutPersistsClosingInventoryUnderSignedOutAccountEvenWithClearedHostAndMutatedPrefs() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val host = createHost(
            "inv_scope_explicit_logout",
            StandardTestDispatcher(scopeScheduler),
            StandardTestDispatcher(ioScheduler),
        )
        val aliceId = UUID.randomUUID()
        val agniAliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val aditiOtherScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Other Resident")

        // Active connected session on Agni for Alice, while prefs already point to another grid/name.
        setHostField(host, "activeSessionGridKey", Grid.AGNI.key)
        setHostField(host, "activeSessionResidentName", "Alice Resident")
        val _ = host.beginSessionPersistenceScope(Grid.AGNI.key, "Alice Resident", aliceId)
        setSessionField(host.session, "agentIdBacking", aliceId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", sampleInventory("Closing Folder", "Closing Note"))
        val _ = pinInventoryOrigin(host.session, Grid.AGNI, "Alice Resident", aliceId)

        host.prefs.gridKey = Grid.ADITI.key
        host.prefs.rememberedName = "Other Resident"

        // performLogoutImpl clears activeSessionGridKey/activeSessionResidentName and invalidates
        // SessionPersistenceScope before session.logout() runs teardown -> resetSessionState().
        host.performLogoutImpl(includeCompanions = false)
        scopeScheduler.runCurrent()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        scopeScheduler.runCurrent()
        // Simulate LogoutReply completing session.logout() without waiting 5s for timeout (which
        // would also fire the separately tracked 1500ms debounced inventory collector).
        completeLogoutDone(host.session)
        scopeScheduler.runCurrent()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        ioScheduler.runCurrent()
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val savedAlice = host.offlineInventorySnapshotStore.loadSnapshot(agniAliceScope)
        assertNotNull("Closing inventory must persist under signed-out Agni/Alice scope", savedAlice)
        assertEquals(listOf("Closing Note"), savedAlice!!.items.map { it.name })
        assertNull(
            "Mutated prefs grid/account must not receive signed-out inventory",
            host.offlineInventorySnapshotStore.loadSnapshot(aditiOtherScope),
        )
    }

    @Test
    fun resetWithoutVerifiedOriginDropsSafelyWithoutFallingBackToPrefs() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val host = createHost(
            "inv_scope_null_origin",
            StandardTestDispatcher(scopeScheduler),
            StandardTestDispatcher(ioScheduler),
        )
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Fallback Resident"
        val fallbackScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Fallback Resident")

        val job = host.persistInventorySnapshotFromResetAsync(
            InventoryResetSnapshot(
                inventory = sampleInventory("Unverified", "Orphan"),
                originScope = null,
            ),
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        assertNull("Unverified reset snapshot must be dropped without scheduling IO", job)
        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(fallbackScope))
    }

    @Test
    fun liveNotecardCallbackVerifiesPersistenceScopeAndDropsWhenInvalidatedOrMismatched() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val host = createHost(
            "nc_scope_live_fencing",
            StandardTestDispatcher(scopeScheduler),
            StandardTestDispatcher(ioScheduler),
        )
        val aliceId = UUID.randomUUID()
        val assetValid = UUID.randomUUID()
        val assetInvalidated = UUID.randomUUID()
        val assetMismatched = UUID.randomUUID()
        val agniAliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val aditiAliceScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Alice Resident")

        setHostField(host, "activeSessionGridKey", Grid.AGNI.key)
        setHostField(host, "activeSessionResidentName", "Alice Resident")
        val _ = host.beginSessionPersistenceScope(Grid.AGNI.key, "Alice Resident", aliceId)
        setSessionField(host.session, "agentIdBacking", aliceId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val agniOrigin = SessionOriginScope(Grid.AGNI.key, "Alice Resident", aliceId, 1L)
        val aditiOrigin = SessionOriginScope(Grid.ADITI.key, "Alice Resident", aliceId, 2L)

        // 1. Valid live event matching active SessionPersistenceScope & active cache grid (agni).
        val validJob = host.recordCachedNotecardFromSessionEventAsync(
            NotecardCachedEvent(assetValid, agniOrigin, fromLocalCache = false),
        )
        assertNotNull(validJob)

        // 2. Mismatched origin (Aditi) while active scope is Agni must drop.
        val mismatchedJob = host.recordCachedNotecardFromSessionEventAsync(
            NotecardCachedEvent(assetMismatched, aditiOrigin, fromLocalCache = false),
        )
        assertNull(mismatchedJob)

        // 3. Null origin for live event must drop.
        assertNull(
            host.recordCachedNotecardFromSessionEventAsync(
                NotecardCachedEvent(UUID.randomUUID(), originScope = null, fromLocalCache = false),
            ),
        )

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        // 4. Queue a valid event, then invalidate scope BEFORE ioScheduler runs -> IO must drop.
        val invalidatedJob = host.recordCachedNotecardFromSessionEventAsync(
            NotecardCachedEvent(assetInvalidated, agniOrigin, fromLocalCache = false),
        )
        assertNotNull(invalidatedJob)
        host.invalidateSessionPersistenceScope()
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val recordedAgni = host.offlineInventorySnapshotStore.loadCachedNotecards(agniAliceScope).map { it.assetId }
        assertEquals(listOf(assetValid.toString()), recordedAgni)
        assertTrue(host.offlineInventorySnapshotStore.loadCachedNotecards(aditiAliceScope).isEmpty())
    }

    @Test
    fun offlineLocalCacheHitIndexesOnlyWhenActiveDiskCacheGridMatchesTargetAccountScope() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val host = createHost(
            "nc_scope_offline_cache_hit",
            StandardTestDispatcher(scopeScheduler),
            StandardTestDispatcher(ioScheduler),
        )
        val assetMatching = UUID.randomUUID()
        val assetMismatching = UUID.randomUUID()
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val aditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Alice Resident")

        // Disconnected on Agni (active disk cache defaults to Agni).
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"

        val matchJob = host.recordCachedNotecardFromSessionEventAsync(
            NotecardCachedEvent(assetMatching, originScope = null, fromLocalCache = true),
        )
        assertNotNull("Offline local cache hit on matching active disk cache grid must index", matchJob)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        assertEquals(
            listOf(assetMatching.toString()),
            host.offlineInventorySnapshotStore.loadCachedNotecards(agniScope).map { it.assetId },
        )

        // Mutate prefs.gridKey to Aditi while active disk cache is still on Agni -> must drop!
        host.prefs.gridKey = Grid.ADITI.key
        val mismatchJob = host.recordCachedNotecardFromSessionEventAsync(
            NotecardCachedEvent(assetMismatching, originScope = null, fromLocalCache = true),
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        assertNull("Offline local cache hit with mismatched active disk cache grid must drop", mismatchJob)
        assertTrue(host.offlineInventorySnapshotStore.loadCachedNotecards(aditiScope).isEmpty())
    }

    @Test
    fun persistInventorySnapshotAsyncHonorsSessionPersistenceScopeInvalidation() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val host = createHost(
            "inv_scope_persistence_fence",
            StandardTestDispatcher(scopeScheduler),
            StandardTestDispatcher(ioScheduler),
        )
        val aliceId = UUID.randomUUID()
        setHostField(host, "activeSessionGridKey", Grid.AGNI.key)
        setHostField(host, "activeSessionResidentName", "Alice Resident")
        val persistenceScope = host.beginSessionPersistenceScope(Grid.AGNI.key, "Alice Resident", aliceId)
        setSessionField(host.session, "agentIdBacking", aliceId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        val job = host.persistInventorySnapshotAsync(
            state = sampleInventory("Queued", "Queued Item"),
            accountScope = persistenceScope.accountKey,
            persistenceScope = persistenceScope,
        )
        assertNotNull(job)

        // Invalidate before IO executes -> write must be dropped.
        host.invalidateSessionPersistenceScope()
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(persistenceScope.accountKey))
    }
}
