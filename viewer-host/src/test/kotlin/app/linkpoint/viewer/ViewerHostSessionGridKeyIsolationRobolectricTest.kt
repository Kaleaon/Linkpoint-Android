package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.GridHealthStatus
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.tools.ResolvedFavoriteLandmark
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.data.updateCustomGrid
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostSessionGridKeyIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val customGrid = Grid(
        key = "custom_isolation_grid",
        label = "Custom Isolation Grid",
        loginUrl = "https://login.isolation.example:8002/",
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

    private fun createHost(
        name: String,
        scopeDispatcher: TestDispatcher? = null,
        ioDispatcher: TestDispatcher? = null,
        customGrids: List<Grid> = listOf(customGrid),
    ): ViewerHost {
        val sp = app.getSharedPreferences(
            "session_grid_isolation_${name}_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.saveCustomGrids(customGrids)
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
        val flow = try {
            val field = ViewerSession::class.java.getDeclaredField(fieldName)
            field.isAccessible = true
            field.get(session) as MutableStateFlow<T>
        } catch (_: NoSuchFieldException) {
            val invField = ViewerSession::class.java.getDeclaredField("inventoryState")
            invField.isAccessible = true
            val invState = invField.get(session)
            val field = invState.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            field.get(invState) as MutableStateFlow<T>
        }
        flow.value = value
    }

    @Test
    fun logoutAndSelectActiveGrid_routesAllScopeResolversAndHandoffToNewGrid() = runBlocking {
        val host = createHost("logout_select_grid")
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Alice Resident"
        val _ = host.beginSessionPersistenceScope(
            gridKey = Grid.AGNI.key,
            residentName = "Alice Resident",
            selfId = UUID.randomUUID(),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        host.logout()
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        assertEquals("", host.activeSessionGridKey)
        assertEquals("", host.activeSessionResidentName)

        host.selectActiveGrid(Grid.ADITI.key)

        val expectedAditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Alice Resident")
        val expectedAditiCacheKey = host.prefs.canonicalGridCacheKey(Grid.ADITI.key)

        assertEquals(expectedAditiScope, host.resolveActiveAccountScopeOrNull())
        assertEquals(expectedAditiScope to expectedAditiCacheKey, host.resolveActiveLookbookScopeOrNull())
        assertEquals(expectedAditiCacheKey, host.activeSpatialPinGridKey())
        assertEquals(expectedAditiScope, host.activeSpatialPinAccountScope())
        assertEquals(expectedAditiScope, host.activeScriptDialogAccountScope())

        val payload = host.buildHandoffPayload(includeLocalRelease = false)
        assertNotNull(payload)
        assertEquals(Grid.ADITI.key, payload!!.gridKey)

        // Importing spatial pins while disconnected pairs Grid B's accountScope and gridKey.
        val pendingImport = PendingSpatialPinImport(
            pins = listOf(
                SharedSpatialPinEntry(
                    regionName = "Morris",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    title = "Aditi Pin",
                ),
            ),
            accountScope = expectedAditiScope,
            gridScope = expectedAditiCacheKey,
        )
        host.pendingSpatialPinImport.value = pendingImport
        val importedCount = host.confirmSpatialPinImport(pendingImport)
        assertEquals(1, importedCount)
        val aditiPins = host.spatialPinStore.loadPins(expectedAditiScope)
        assertEquals(1, aditiPins.size)
        assertEquals(expectedAditiCacheKey, aditiPins.single().gridScope)
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        assertTrue(host.spatialPinStore.loadPins(agniScope).isEmpty())
    }

    @Test
    fun disconnectedStaleSessionGridKey_isIgnoredByResolversAndClearedBySync() {
        val host = createHost("stale_disconnected_resolvers")
        host.prefs.gridKey = Grid.OSGRID.key
        host.prefs.rememberedName = "Bob Traveler"
        // Simulate stale session identity while disconnected.
        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Old Agni Avatar"
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        val expectedOsgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Bob Traveler")
        val expectedOsgridCacheKey = host.prefs.canonicalGridCacheKey(Grid.OSGRID.key)

        assertEquals(expectedOsgridScope, host.resolveActiveAccountScopeOrNull())
        assertEquals(expectedOsgridScope to expectedOsgridCacheKey, host.resolveActiveLookbookScopeOrNull())
        assertEquals(expectedOsgridCacheKey, host.activeSpatialPinGridKey())
        assertEquals(expectedOsgridScope, host.activeSpatialPinAccountScope())
        assertEquals(expectedOsgridScope, host.activeScriptDialogAccountScope())
        assertEquals(Grid.OSGRID.key, host.buildHandoffPayload(includeLocalRelease = false)?.gridKey)

        val _ = host.syncActiveGridStateInMemory()
        assertEquals("", host.activeSessionGridKey)
        assertEquals("", host.activeSessionResidentName)
    }

    @Test
    fun deleteCustomGrid_clearsMatchingSessionIdentityAndRoutesResolversToAgni() = runBlocking {
        val host = createHost("delete_custom_grid")
        host.prefs.gridKey = customGrid.key
        host.prefs.rememberedName = "Custom Resident"
        host.activeSessionGridKey = customGrid.key
        host.activeSessionResidentName = "Custom Resident"
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        host.deleteCustomGrid(customGrid.key)
        withTimeout(5_000L) {
            host.awaitGridCacheIdle()
        }

        assertEquals("", host.activeSessionGridKey)
        assertEquals("", host.activeSessionResidentName)

        val expectedAgniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Custom Resident")
        val expectedAgniCacheKey = GridCacheKey.fromGrid(Grid.AGNI)

        assertEquals(expectedAgniScope, host.resolveActiveAccountScopeOrNull())
        assertEquals(expectedAgniScope to expectedAgniCacheKey, host.resolveActiveLookbookScopeOrNull())
        assertEquals(expectedAgniCacheKey, host.activeSpatialPinGridKey())
        assertEquals(expectedAgniScope, host.activeSpatialPinAccountScope())
        assertEquals(expectedAgniScope, host.activeScriptDialogAccountScope())
        assertEquals(Grid.AGNI.key, host.buildHandoffPayload(includeLocalRelease = false)?.gridKey)
    }

    @Test
    fun enterAndLeaveWorld_clearsPriorLindenSessionIdentity() = runBlocking {
        val host = createHost("enter_leave_world")
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Linden Resident"
        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Linden Resident"
        val _ = host.beginSessionPersistenceScope(
            gridKey = Grid.AGNI.key,
            residentName = "Linden Resident",
            selfId = UUID.randomUUID(),
        )
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        host.enterWorld(Grid.MY_WORLD, "World Explorer")

        assertEquals("", host.activeSessionGridKey)
        assertEquals("", host.activeSessionResidentName)
        assertNull(host.connectedPersistenceScope())
        assertEquals(Grid.MY_WORLD.key, host.buildHandoffPayload(includeLocalRelease = false)?.gridKey)

        // Restore stale values artificially before leaveWorld to confirm leaveWorld also clears them.
        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Linden Resident"
        host.leaveWorld()

        assertEquals("", host.activeSessionGridKey)
        assertEquals("", host.activeSessionResidentName)
    }

    @Test
    fun groupNoticeDigestImmediateWrites_doNotWriteWhenDisconnected() = runBlocking {
        val host = createHost("digest_disconnected_guard")
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Digest Resident")
        val noticeId = UUID.randomUUID()
        val _ = host.groupNoticeDigestCacheStore.clearAllGrids()

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Digest Resident"
        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Digest Resident"
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        host.markDigestNoticeRead(noticeId)
        host.recordDigestAttachmentState(noticeId, NoticeAttachmentState.ACCEPTED)
        val directJob = host.persistGroupNoticeDigestAsync(accountScope = agniScope, delayMs = 0L)
        withTimeout(5_000L) {
            directJob?.join()
        }

        assertNull(
            "Disconnected digest writes must not persist to groupNoticeDigestCacheStore",
            host.groupNoticeDigestCacheStore.loadDigest(agniScope),
        )
    }

    @Test
    fun teleportHistoryAndFavoriteLandmarkCollectors_dropDisconnectedEmissionsAndPersistWhenConnected() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost(
            name = "collectors_connection_gate",
            scopeDispatcher = scopeDispatcher,
            ioDispatcher = ioDispatcher,
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        host.prefs.gridKey = Grid.ADITI.key
        host.prefs.rememberedName = "Collector Resident"
        // Stale session identity while disconnected.
        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Stale Agni Resident"
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        setSessionFlow(
            host.session,
            "_teleportHistory",
            TeleportHistoryState(
                recentLocations = listOf(
                    TeleportHistoryEntry(
                        regionName = "Disconnected Region",
                        regionHandle = 101L,
                        x = 128f,
                        y = 128f,
                        z = 25f,
                        timestampMs = 1_700_000_001_000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_resolvedFavoriteLandmarks",
            ResolvedFavoritesSnapshot(
                loaded = true,
                items = listOf(
                    ResolvedFavoriteLandmark(
                        itemId = UUID.randomUUID(),
                        assetId = UUID.randomUUID(),
                        name = "Disconnected Fav",
                        regionName = "Disconnected Region",
                        x = 128,
                        y = 128,
                        z = 25,
                    ),
                ),
            ),
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        assertTrue(host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).isEmpty())
        assertTrue(host.prefs.loadRecentTeleportLocations(Grid.ADITI.key).isEmpty())
        assertTrue(host.prefs.loadCachedFavoriteLandmarks(Grid.AGNI.key, "Stale Agni Resident").isEmpty())
        assertTrue(host.prefs.loadCachedFavoriteLandmarks(Grid.ADITI.key, "Collector Resident").isEmpty())

        // Now connect on Aditi and verify emissions persist under Aditi only.
        host.activeSessionGridKey = Grid.ADITI.key
        host.activeSessionResidentName = "Collector Resident"
        val _ = host.beginSessionPersistenceScope(
            gridKey = Grid.ADITI.key,
            residentName = "Collector Resident",
            selfId = UUID.randomUUID(),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        setSessionFlow(
            host.session,
            "_teleportHistory",
            TeleportHistoryState(
                recentLocations = listOf(
                    TeleportHistoryEntry(
                        regionName = "Connected Aditi Region",
                        regionHandle = 202L,
                        x = 64f,
                        y = 64f,
                        z = 30f,
                        timestampMs = 1_700_000_002_000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_resolvedFavoriteLandmarks",
            ResolvedFavoritesSnapshot(
                loaded = true,
                items = listOf(
                    ResolvedFavoriteLandmark(
                        itemId = UUID.randomUUID(),
                        assetId = UUID.randomUUID(),
                        name = "Connected Fav",
                        regionName = "Connected Aditi Region",
                        x = 64,
                        y = 64,
                        z = 30,
                    ),
                ),
            ),
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        assertEquals(
            listOf("Connected Aditi Region"),
            host.prefs.loadRecentTeleportLocations(Grid.ADITI.key).map { it.regionName },
        )
        assertTrue(host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).isEmpty())
        assertEquals(
            listOf("Connected Fav"),
            host.prefs.loadCachedFavoriteLandmarks(Grid.ADITI.key, "Collector Resident").map { it.name },
        )
        assertTrue(host.prefs.loadCachedFavoriteLandmarks(Grid.AGNI.key, "Stale Agni Resident").isEmpty())
    }

    @Test
    fun shouldClearSessionStateOnLogin_preservesAutoReconnectContinuityOnSameGridAndResident() {
        assertFalse(
            shouldClearSessionStateOnLogin(
                isAutoReconnect = true,
                previousGridKey = Grid.AGNI.key,
                targetGridKey = Grid.AGNI.key,
                previousResidentName = "Alice Resident",
                targetResidentName = "Alice Resident",
            ),
        )
        assertTrue(
            shouldClearSessionStateOnLogin(
                isAutoReconnect = false,
                previousGridKey = Grid.AGNI.key,
                targetGridKey = Grid.ADITI.key,
                previousResidentName = "Alice Resident",
                targetResidentName = "Alice Resident",
            ),
        )
    }

    private fun fakeProbeResult(grid: Grid, latencyMs: Long = 42L): GridHealthProbeResult = GridHealthProbeResult(
        gridKey = grid.key,
        gridLabel = grid.label,
        status = GridHealthStatus.ONLINE,
        latencyMs = latencyMs,
        info = GridLiveInfo(gridName = grid.label),
        probedAtMs = System.currentTimeMillis(),
    )

    private fun cachedHealthProbe(host: ViewerHost, grid: Grid): GridHealthProbeResult? {
        val domainField = ViewerHost::class.java.getDeclaredField("accountGridDomain")
        domainField.isAccessible = true
        val domain = domainField.get(host) as ViewerHostAccountGridDomainImpl
        return domain.gridHealthProbeCache.getFresh(grid)
    }

    @Test
    fun deleteCustomGrid_prunesGridHealthSnapshotsAndForcesFreshProbeWhenReaddedWithinTtl() = runBlocking {
        val host = createHost("delete_custom_grid_health_invalidation")
        val probedCounts = mutableMapOf<String, Int>()
        host.gridHealthProberOverride = { grids ->
            grids.associate { grid ->
                probedCounts[grid.key] = (probedCounts[grid.key] ?: 0) + 1
                grid.key to fakeProbeResult(grid, latencyMs = 10L * (probedCounts[grid.key] ?: 1))
            }
        }

        val initial = host.probeAllSavedOnlineGrids(forceRefresh = false)
        assertTrue(initial.containsKey(customGrid.key))
        assertTrue(host.gridHealthSnapshots.value.containsKey(customGrid.key))
        assertEquals(1, probedCounts[customGrid.key])

        // Second probe within 60s hits cache without re-probing.
        val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
        assertEquals(1, probedCounts[customGrid.key])

        // Deleting the custom grid immediately prunes snapshots and invalidates the cache.
        host.deleteCustomGrid(customGrid.key)
        assertFalse(host.gridHealthSnapshots.value.containsKey(customGrid.key))
        assertNull(cachedHealthProbe(host, customGrid))
        withTimeout(5_000L) {
            host.awaitGridCacheIdle()
        }

        // Re-adding the same grid within the 60s TTL must force a fresh probe.
        host.customGrids.value = host.prefs.addCustomGrid(customGrid)
        val afterReadd = host.probeAllSavedOnlineGrids(forceRefresh = false)
        assertTrue(afterReadd.containsKey(customGrid.key))
        assertEquals(2, probedCounts[customGrid.key])
        assertEquals(20L, host.gridHealthSnapshots.value[customGrid.key]?.latencyMs)
    }

    @Test
    fun finishCustomGridUpdate_prunesGridHealthSnapshotsAndForcesFreshProbeWithinTtl() = runBlocking {
        val host = createHost("update_custom_grid_health_invalidation")
        val probedCounts = mutableMapOf<String, Int>()
        host.gridHealthProberOverride = { grids ->
            grids.associate { grid ->
                probedCounts[grid.key] = (probedCounts[grid.key] ?: 0) + 1
                grid.key to fakeProbeResult(grid, latencyMs = 15L * (probedCounts[grid.key] ?: 1))
            }
        }

        val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
        assertTrue(host.gridHealthSnapshots.value.containsKey(customGrid.key))
        assertEquals(1, probedCounts[customGrid.key])

        val updatedGrid = customGrid.copy(label = "Custom Isolation Grid Renamed")
        val updatedList = host.prefs.updateCustomGrid(customGrid.key, updatedGrid)
        val _ = host.finishCustomGridUpdate(
            existingGrid = customGrid,
            updatedGrid = updatedGrid,
            updatedList = updatedList,
        )

        assertFalse(host.gridHealthSnapshots.value.containsKey(customGrid.key))
        assertNull(cachedHealthProbe(host, customGrid))
        assertNull(cachedHealthProbe(host, updatedGrid))

        val afterUpdate = host.probeAllSavedOnlineGrids(forceRefresh = false)
        assertTrue(afterUpdate.containsKey(updatedGrid.key))
        assertEquals(2, probedCounts[updatedGrid.key])
        assertEquals(30L, host.gridHealthSnapshots.value[updatedGrid.key]?.latencyMs)
    }

    @Test
    fun deleteCustomGrid_midInFlightHealthProbeDoesNotRepopulateDeletedGrid() = runBlocking {
        val host = createHost("delete_custom_grid_mid_probe")
        val probeStarted = CompletableDeferred<Unit>()
        val releaseProbe = CompletableDeferred<Unit>()
        host.gridHealthProberOverride = { grids ->
            val _ = probeStarted.complete(Unit)
            releaseProbe.await()
            grids.associate { grid ->
                grid.key to fakeProbeResult(grid)
            }
        }

        val probeDeferred = async {
            host.probeAllSavedOnlineGrids(forceRefresh = true)
        }
        withTimeout(5_000L) {
            probeStarted.await()
        }

        host.deleteCustomGrid(customGrid.key)
        val _ = releaseProbe.complete(Unit)

        val published = withTimeout(5_000L) {
            probeDeferred.await()
        }
        withTimeout(5_000L) {
            host.awaitGridCacheIdle()
        }

        assertFalse(published.containsKey(customGrid.key))
        assertFalse(host.gridHealthSnapshots.value.containsKey(customGrid.key))
        assertNull(cachedHealthProbe(host, customGrid))
        assertTrue(host.gridHealthSnapshots.value.containsKey(Grid.AGNI.key))
    }
}
