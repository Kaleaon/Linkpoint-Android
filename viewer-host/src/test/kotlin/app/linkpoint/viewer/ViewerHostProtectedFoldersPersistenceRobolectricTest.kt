package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadProtectedFolderIds
import app.linkpoint.viewer.data.saveProtectedFolderIds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostProtectedFoldersPersistenceRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val bodyPartsId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val lostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")

    private val accountAFolder1 = UUID.fromString("11111111-1111-4111-8111-111111111101")
    private val accountAFolder2 = UUID.fromString("11111111-1111-4111-8111-111111111102")
    private val accountBFolder1 = UUID.fromString("22222222-2222-4222-8222-222222222201")
    private val accountBFolder2 = UUID.fromString("22222222-2222-4222-8222-222222222202")
    private val topLevelCustomId = UUID.fromString("33333333-3333-4333-8333-333333333301")
    private val nestedUnloadedId = UUID.fromString("33333333-3333-4333-8333-333333333302")

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): Pair<ViewerHost, SharedPreferences> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("protected_folders_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
        return host to sp
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(host: ViewerHost, state: InventoryState) {
        val field = host.session.javaClass.getDeclaredField("_inventory")
        field.isAccessible = true
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = host.session.javaClass.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun setActiveSessionIdentity(host: ViewerHost, gridKey: String, residentName: String) {
        val gridField = ViewerHost::class.java.getDeclaredField("activeSessionGridKey")
        gridField.isAccessible = true
        gridField.set(host, gridKey)
        val nameField = ViewerHost::class.java.getDeclaredField("activeSessionResidentName")
        nameField.isAccessible = true
        nameField.set(host, residentName)
    }

    private fun invokeClearSessionTransientState(
        host: ViewerHost,
        userInitiated: Boolean,
        clearTransientUserStores: Boolean = userInitiated,
    ) {
        val method = ViewerHost::class.java.getDeclaredMethod(
            "clearSessionTransientState",
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        method.isAccessible = true
        val _ = method.invoke(host, userInitiated, clearTransientUserStores)
    }

    private fun baseFolders(extra: List<InventoryFolder> = emptyList()): Map<UUID, InventoryFolder> = buildList {
        add(InventoryFolder(rootId, null, "My Inventory", 8, 1))
        add(InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1))
        add(InventoryFolder(trashId, rootId, "Trash", 14, 1))
        add(InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1))
        add(InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1))
        addAll(extra)
    }.associateBy { it.id }

    @Test
    fun switchingAccountOnSameGrid_resetsPriorInventoryAndPreservesBothAccountsProtectedFolders() = runBlocking {
        val (host, _) = createHost("same_grid_switch")
        val prefs = host.prefs
        val scopeAlice = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val scopeBob = prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")

        prefs.saveProtectedFolderIds(scopeAlice, setOf(accountAFolder1, accountAFolder2))
        prefs.saveProtectedFolderIds(scopeBob, setOf(accountBFolder1, accountBFolder2))

        // Simulate Account A's loaded inventory still sitting in ViewerSession while disconnected.
        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "Alice Resident"
        setActiveSessionIdentity(host, Grid.AGNI.key, "Alice Resident")
        setSessionInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(
                    listOf(
                        InventoryFolder(accountAFolder1, rootId, "Alice Folder 1", -1, 1),
                        InventoryFolder(accountAFolder2, rootId, "Alice Folder 2", -1, 1),
                    ),
                ),
                userProtectedFolderIds = setOf(accountAFolder1, accountAFolder2),
            ),
        )

        // Switch to Account B on the same grid (matches login() flow before session.connect()).
        prefs.rememberedName = "Bob Resident"
        setActiveSessionIdentity(host, Grid.AGNI.key, "Bob Resident")
        host.switchActiveGridCache(grid = Grid.AGNI, clearUntilRelogGroupSnoozes = true)

        assertTrue(
            "Prior account inventory folders should be cleared before preference reload",
            host.session.inventory.value.folders.isEmpty(),
        )
        assertEquals(
            setOf(accountBFolder1, accountBFolder2),
            prefs.loadProtectedFolderIds(scopeBob),
        )
        assertEquals(
            setOf(accountAFolder1, accountAFolder2),
            prefs.loadProtectedFolderIds(scopeAlice),
        )
        assertEquals(
            setOf(accountBFolder1, accountBFolder2),
            host.session.inventory.value.userProtectedFolderIds,
        )
    }

    @Test
    fun switchingAccountAcrossGrids_preservesBothAccountsProtectedFoldersAndAppliesOnConnect() = runBlocking {
        val (host, _) = createHost("cross_grid_switch")
        val prefs = host.prefs
        val scopeAlice = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val scopeBob = prefs.canonicalAccountScope(Grid.OSGRID.key, "Bob Resident")

        prefs.saveProtectedFolderIds(scopeAlice, setOf(accountAFolder1))
        prefs.saveProtectedFolderIds(scopeBob, setOf(accountBFolder1, accountBFolder2))

        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "Alice Resident"
        setActiveSessionIdentity(host, Grid.AGNI.key, "Alice Resident")
        setSessionInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(
                    listOf(InventoryFolder(accountAFolder1, rootId, "Alice Folder 1", -1, 1)),
                ),
                userProtectedFolderIds = setOf(accountAFolder1),
            ),
        )

        // Switch to Account B on OSGrid.
        prefs.gridKey = Grid.OSGRID.key
        prefs.rememberedName = "Bob Resident"
        setActiveSessionIdentity(host, Grid.OSGRID.key, "Bob Resident")
        host.switchActiveGridCache(grid = Grid.OSGRID, clearUntilRelogGroupSnoozes = true)

        assertTrue(host.session.inventory.value.folders.isEmpty())
        assertEquals(setOf(accountAFolder1), prefs.loadProtectedFolderIds(scopeAlice))
        assertEquals(setOf(accountBFolder1, accountBFolder2), prefs.loadProtectedFolderIds(scopeBob))

        // Simulate Account B connecting with a partial skeleton containing only accountBFolder1.
        setSessionInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(
                    listOf(InventoryFolder(accountBFolder1, rootId, "Bob Top Folder", -1, 1)),
                ),
            ),
        )
        setSessionConnectionState(host, ConnectionState.CONNECTED)

        withTimeout(10_000L) {
            val _ = host.session.inventory.first { it.userProtectedFolderIds == setOf(accountBFolder1, accountBFolder2) }
        }
        assertEquals(setOf(accountBFolder1, accountBFolder2), prefs.loadProtectedFolderIds(scopeBob))
        assertEquals(setOf(accountAFolder1), prefs.loadProtectedFolderIds(scopeAlice))
    }

    @Test
    fun connectedWithPartialInventorySkeleton_preservesUnloadedProtectedFolderIds() = runBlocking {
        val (host, _) = createHost("partial_skeleton")
        val prefs = host.prefs
        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "Alice Resident"
        setActiveSessionIdentity(host, Grid.AGNI.key, "Alice Resident")
        val scope = host.activeAccountKey()

        prefs.saveProtectedFolderIds(scope, setOf(topLevelCustomId, nestedUnloadedId))

        // Partial skeleton on login omits nestedUnloadedId.
        setSessionInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(
                    listOf(InventoryFolder(topLevelCustomId, rootId, "Top Custom", -1, 1)),
                ),
            ),
        )
        setSessionConnectionState(host, ConnectionState.CONNECTED)

        withTimeout(10_000L) {
            val _ = host.session.inventory.first { it.userProtectedFolderIds == setOf(topLevelCustomId, nestedUnloadedId) }
        }

        // Persisted prefs still contain both IDs.
        assertEquals(setOf(topLevelCustomId, nestedUnloadedId), prefs.loadProtectedFolderIds(scope))
        assertTrue(host.session.inventory.value.isUserProtectedFolder(topLevelCustomId))

        // Once the deeply nested folder later loads on demand, protection applies immediately.
        val expandedFolders = LinkedHashMap(host.session.inventory.value.folders).apply {
            put(nestedUnloadedId, InventoryFolder(nestedUnloadedId, topLevelCustomId, "Deep Protected", -1, 1))
        }
        setSessionInventory(host, host.session.inventory.value.copy(folders = expandedFolders))
        assertTrue(host.session.inventory.value.isUserProtectedFolder(nestedUnloadedId))
        assertTrue(host.session.inventory.value.hasProtectedDescendant(topLevelCustomId))
    }

    @Test
    fun syncUserProtectedFoldersFromPrefs_neverWritesToPrefs() {
        val (host, sp) = createHost("sync_never_writes")
        val prefs = host.prefs
        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "Alice Resident"
        setActiveSessionIdentity(host, Grid.AGNI.key, "Alice Resident")
        val scope = host.activeAccountKey()

        val savedIds = setOf(topLevelCustomId, nestedUnloadedId, bodyPartsId)
        prefs.saveProtectedFolderIds(scope, savedIds)

        // Populate non-empty folders that omit nestedUnloadedId and include system folder bodyPartsId.
        setSessionInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(
                    listOf(InventoryFolder(topLevelCustomId, rootId, "Top Custom", -1, 1)),
                ),
            ),
        )

        val prefWriteCount = AtomicInteger(0)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            val _ = prefWriteCount.incrementAndGet()
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        try {
            host.syncUserProtectedFoldersFromPrefs()
        } finally {
            sp.unregisterOnSharedPreferenceChangeListener(listener)
        }

        assertEquals("syncUserProtectedFoldersFromPrefs must not write to Prefs", 0, prefWriteCount.get())
        assertEquals(savedIds, prefs.loadProtectedFolderIds(scope))
        assertEquals(savedIds, host.session.inventory.value.userProtectedFolderIds)
        // Read-side check still excludes system-protected folders safely.
        assertFalse(host.session.inventory.value.isUserProtectedFolder(bodyPartsId))
        assertTrue(host.session.inventory.value.isUserProtectedFolder(topLevelCustomId))
    }

    @Test
    fun setFolderProtected_preservesUnloadedIdsStripsKnownSystemIdsAndRejectsIneligibleFolders() {
        val (host, _) = createHost("toggle_partial")
        val prefs = host.prefs
        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "Alice Resident"
        setActiveSessionIdentity(host, Grid.AGNI.key, "Alice Resident")
        val scope = host.activeAccountKey()

        // Pre-seed an unloaded nested folder ID and a system folder ID in Prefs.
        prefs.saveProtectedFolderIds(scope, setOf(nestedUnloadedId, bodyPartsId))
        setSessionInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(
                    listOf(InventoryFolder(topLevelCustomId, rootId, "Top Custom", -1, 1)),
                ),
            ),
        )

        // Attempting to protect ineligible folders must be rejected without modifying Prefs.
        assertFalse(host.setFolderProtected(bodyPartsId, protected = true))
        assertFalse(host.setFolderProtected(trashId, protected = true))
        assertFalse(host.setFolderProtected(lostAndFoundId, protected = true))
        assertFalse(host.setFolderProtected(currentOutfitId, protected = true))
        assertFalse(host.setFolderProtected(nestedUnloadedId, protected = true))
        assertEquals(setOf(nestedUnloadedId, bodyPartsId), prefs.loadProtectedFolderIds(scope))

        // Protecting an eligible folder adds it, preserves unloaded nestedUnloadedId, and strips known system bodyPartsId.
        assertTrue(host.setFolderProtected(topLevelCustomId, protected = true))
        assertEquals(setOf(nestedUnloadedId, topLevelCustomId), prefs.loadProtectedFolderIds(scope))
        assertEquals(setOf(nestedUnloadedId, topLevelCustomId), host.session.inventory.value.userProtectedFolderIds)

        // Unprotecting topLevelCustomId removes only topLevelCustomId and keeps nestedUnloadedId intact.
        assertFalse(host.setFolderProtected(topLevelCustomId, protected = false))
        assertEquals(setOf(nestedUnloadedId), prefs.loadProtectedFolderIds(scope))
        assertEquals(setOf(nestedUnloadedId), host.session.inventory.value.userProtectedFolderIds)
    }

    @Test
    fun clearSessionTransientState_clearsDisconnectedSessionInventory() {
        val (host, _) = createHost("clear_transient_inventory")
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)
        setSessionInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(
                    listOf(InventoryFolder(accountAFolder1, rootId, "Alice Folder 1", -1, 1)),
                ),
                userProtectedFolderIds = setOf(accountAFolder1),
            ),
        )

        assertTrue(host.session.inventory.value.folders.isNotEmpty())
        invokeClearSessionTransientState(host, userInitiated = false)

        assertTrue(host.session.inventory.value.folders.isEmpty())
        assertNull(host.session.inventory.value.rootId)
        assertTrue(host.session.inventory.value.userProtectedFolderIds.isEmpty())
    }
}
