package app.linkpoint.viewer

import android.content.SharedPreferences
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.core.model.HypergridPassportSnapshot
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.StudioBuildSyncManifest
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.data.LindenLedgerRecord
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.PerformanceDeckConfig
import app.linkpoint.viewer.data.PersistedGroupSilence
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ShoppingWishlistSnapshot
import app.linkpoint.viewer.data.TrackJournalEntry
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.chatTranslationAutoThreadIds
import app.linkpoint.viewer.data.clearCachedFavoriteLandmarks
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.loadAssetBlacklist
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.data.loadContacts
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.removeCustomGrid
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.data.saveAssetBlacklist
import app.linkpoint.viewer.data.saveAvatarOverrides
import app.linkpoint.viewer.data.saveCachedFavoriteLandmarks
import app.linkpoint.viewer.data.saveChatTranslationAutoThreadIds
import app.linkpoint.viewer.data.saveContacts
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.data.saveGroupChatMuteRules
import app.linkpoint.viewer.data.saveRlvaTrustedOwners
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.net.InetSocketAddress
import java.time.Instant
import java.util.UUID
import javax.crypto.KeyGenerator

/**
 * Behavioral Robolectric tests verifying centralized active grid selection, preference reload,
 * and disk/streaming/WebView cache isolation across:
 * - Settings backup restore, category reset, and rollback while disconnected
 * - Active Linden session and local world session cache preservation until disconnect
 * - [ViewerHost.switchToSavedAccount] across grids when auto-login is skipped
 * - [ViewerHost.selectActiveGrid], [ViewerHost.addCustomGrid], and disconnected SLURL routing
 */
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class GridSelectionAndCacheIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private fun awaitCacheOperationIdleBlocking(host: ViewerHost) {
        val _ = runBlocking {
            withTimeout(10_000L) {
                host.cacheOperationState.first { it !is CacheOperationState.Running }
            }
        }
    }

    private fun awaitActiveGridCacheKey(host: ViewerHost, expectedKey: String) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.activeGridCacheKey.first { it == expectedKey }
            }
        }
        awaitGridCacheIdleBlocking(host)
    }

    private fun setRetainedGrid(host: ViewerHost, grid: Grid?) {
        val field = ViewerHost::class.java.getDeclaredField("retainedGrid")
        field.isAccessible = true
        field.set(host, grid)
    }

    private fun setActiveSessionGridKey(host: ViewerHost, gridKey: String) {
        val field = ViewerHost::class.java.getDeclaredField("activeSessionGridKey")
        field.isAccessible = true
        field.set(host, gridKey)
    }

    private fun setActiveSessionResidentName(host: ViewerHost, residentName: String) {
        val field = ViewerHost::class.java.getDeclaredField("activeSessionResidentName")
        field.isAccessible = true
        field.set(host, residentName)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(host: ViewerHost, fieldName: String, value: T) {
        val field = host.session.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(host.session) as MutableStateFlow<T>
        flow.value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun awaitConnectedPersistenceScope(host: ViewerHost) {
        val trackerField = ViewerHost::class.java.getDeclaredField("sessionPersistenceScopeTracker")
        trackerField.isAccessible = true
        val tracker = trackerField.get(host)
        val getScopeFlow = tracker.javaClass.getDeclaredMethod("getScopeFlow")
        getScopeFlow.isAccessible = true
        val scopeFlow = getScopeFlow.invoke(tracker) as StateFlow<*>
        runBlocking {
            val _ = withTimeout(10_000L) {
                scopeFlow.first { it != null }
            }
        }
    }

    private fun awaitPersistedTeleportRegion(
        host: ViewerHost,
        gridKey: String,
        regionName: String,
        action: () -> Unit,
    ) {
        val persisted = CompletableDeferred<Unit>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            if (host.prefs.loadRecentTeleportLocations(gridKey).any { it.regionName == regionName }) {
                val _ = persisted.complete(Unit)
            }
        }
        host.prefs.sp.registerOnSharedPreferenceChangeListener(listener)
        try {
            action()
            if (host.prefs.loadRecentTeleportLocations(gridKey).any { it.regionName == regionName }) {
                val _ = persisted.complete(Unit)
            }
            runBlocking { withTimeout(10_000L) { persisted.await() } }
        } finally {
            host.prefs.sp.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    private fun seedPerGridPreferences(
        host: ViewerHost,
        grid: Grid,
        residentName: String,
        avatarId: UUID,
        contactId: UUID,
        groupId: UUID,
        ownerId: UUID,
        pinnedOutfitId: UUID,
        maturityRating: String,
        routineId: String,
        ruleId: String,
    ) {
        val scope = GridCacheKey.fromGrid(grid)
        val prefs = host.prefs
        prefs.saveAvatarOverrides(mapOf(avatarId to AvatarRenderOverride.ALWAYS_JELLYDOLL), scope)
        prefs.saveContacts(
            listOf(Contact(id = contactId.toString(), name = "Contact ${grid.key}", savedAt = 1000L, updatedAt = 1000L)),
            scope,
        )
        prefs.saveLastSyncedMaturityRating(maturityRating, scope)
        prefs.saveChatTranslationAutoThreadIds(setOf("im:$contactId"), scope)
        prefs.saveGroupChatMuteRules(
            mapOf(groupId to PersistedGroupSilence.Indefinite),
            scope,
        )
        prefs.saveRlvaTrustedOwners(setOf(ownerId), scope)
        prefs.saveLovenseTrustedOwners(setOf(ownerId), scope)
        val validToolName = BuiltInRoutines.ALL.first().steps.first().toolName
        prefs.saveCustomRoutines(
            listOf(
                QuickRoutine(
                    id = routineId,
                    name = "Routine ${grid.key}",
                    summary = "Summary ${grid.key}",
                    icon = QuickRoutineIcon.AUTO_AWESOME,
                    steps = listOf(QuickRoutineStep(label = "Check", toolName = validToolName)),
                    isBuiltIn = false,
                ),
            ),
            scope,
        )
        prefs.saveAutomationRules(
            listOf(
                AutomationRule(
                    id = ruleId,
                    name = "Rule ${grid.key}",
                    routineId = routineId,
                    triggerType = AutomationTriggerType.REGION_ENTER,
                    gridScope = scope,
                ),
            ),
            scope,
        )
        val accountScope = prefs.canonicalAccountScope(grid.key, residentName)
        val _ = host.outfitLookbookStore.togglePinned(accountScope, pinnedOutfitId)
    }

    @Test
    fun restoreResetAndRollbackGridsNavigationWhileDisconnectedSwitchesCachesAndAllScopedPrefs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = backend

        try {
            val residentName = "Backup Resident"
            host.prefs.rememberedName = residentName

            val agniAvatar = UUID.randomUUID()
            val agniContact = UUID.randomUUID()
            val agniGroup = UUID.randomUUID()
            val agniOwner = UUID.randomUUID()
            val agniOutfit = UUID.randomUUID()

            val osgridAvatar = UUID.randomUUID()
            val osgridContact = UUID.randomUUID()
            val osgridGroup = UUID.randomUUID()
            val osgridOwner = UUID.randomUUID()
            val osgridOutfit = UUID.randomUUID()

            seedPerGridPreferences(
                host = host,
                grid = Grid.AGNI,
                residentName = residentName,
                avatarId = agniAvatar,
                contactId = agniContact,
                groupId = agniGroup,
                ownerId = agniOwner,
                pinnedOutfitId = agniOutfit,
                maturityRating = "M",
                routineId = "routine_agni",
                ruleId = "rule_agni",
            )
            seedPerGridPreferences(
                host = host,
                grid = Grid.OSGRID,
                residentName = residentName,
                avatarId = osgridAvatar,
                contactId = osgridContact,
                groupId = osgridGroup,
                ownerId = osgridOwner,
                pinnedOutfitId = osgridOutfit,
                maturityRating = "A",
                routineId = "routine_osgrid",
                ruleId = "rule_osgrid",
            )

            // Export a backup whose GRIDS_NAVIGATION points to OSGrid.
            host.selectActiveGrid(Grid.OSGRID.key)
            awaitGridCacheIdleBlocking(host)
            val osgridBackupJson = host.exportSettingsBackupJson(
                categories = setOf(SettingsCategory.GRIDS_NAVIGATION),
            )
            val parsed = SettingsBackupCodec.decode(osgridBackupJson)
            assertTrue("Expected valid backup parse, got $parsed", parsed is SettingsBackupParseResult.Success)
            val osgridBackup = (parsed as SettingsBackupParseResult.Success).document

            // Switch back to Agni before testing restore -> OSGrid.
            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)
            val agniCacheKey = GridCacheKey.fromGrid(Grid.AGNI)
            val osgridCacheKey = GridCacheKey.fromGrid(Grid.OSGRID)
            assertEquals(agniCacheKey, host.caches.activeGridKey())

            // 1) Restore GRIDS_NAVIGATION -> OSGrid
            val _ = host.importSettingsBackup(osgridBackup, setOf(SettingsCategory.GRIDS_NAVIGATION))
            awaitGridCacheIdleBlocking(host)

            assertEquals(Grid.OSGRID, host.activeGrid.value)
            assertEquals(osgridCacheKey, host.prefs.activeGridCacheKey)
            assertEquals(osgridCacheKey, host.activeGridCacheKey.value)
            assertEquals(osgridCacheKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )
            assertEquals(mapOf(osgridAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), host.avatarOverrides.value)
            assertEquals(
                listOf(Contact(id = osgridContact.toString(), name = "Contact osgrid", savedAt = 1000L, updatedAt = 1000L)),
                host.contacts.value,
            )
            assertEquals("A", host.lastSyncedMaturityRating.value)
            assertEquals(setOf("im:$osgridContact"), host.chatTranslationAutoThreadIds.value)
            assertEquals(PersistedGroupSilence.Indefinite, host.groupChatSilence.value.persisted[osgridGroup])
            assertEquals(setOf(osgridOwner), host.rlvaTrustedOwners.value)
            assertEquals(setOf(osgridOwner), host.lovenseConfig.value.trustedOwners)
            assertEquals(setOf(osgridOutfit), host.pinnedOutfitIds.value)
            assertEquals(listOf("routine_osgrid"), host.customRoutinesState.value.map { it.id })
            assertEquals(listOf("rule_osgrid"), host.automationRulesState.value.map { it.id })

            // 2) Reset GRIDS_NAVIGATION -> defaults back to Agni
            val resetRollback = host.resetSettingsCategories(setOf(SettingsCategory.GRIDS_NAVIGATION))
            awaitGridCacheIdleBlocking(host)

            assertEquals(Grid.AGNI, host.activeGrid.value)
            assertEquals(agniCacheKey, host.prefs.activeGridCacheKey)
            assertEquals(agniCacheKey, host.activeGridCacheKey.value)
            assertEquals(agniCacheKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )
            assertEquals(mapOf(agniAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), host.avatarOverrides.value)
            assertEquals(
                listOf(Contact(id = agniContact.toString(), name = "Contact agni", savedAt = 1000L, updatedAt = 1000L)),
                host.contacts.value,
            )
            assertEquals("", host.lastSyncedMaturityRating.value)
            assertEquals(setOf("im:$agniContact"), host.chatTranslationAutoThreadIds.value)
            assertEquals(PersistedGroupSilence.Indefinite, host.groupChatSilence.value.persisted[agniGroup])
            assertEquals(setOf(agniOwner), host.rlvaTrustedOwners.value)
            assertEquals(setOf(agniOwner), host.lovenseConfig.value.trustedOwners)
            assertEquals(emptySet<UUID>(), host.pinnedOutfitIds.value)
            assertEquals(listOf("routine_agni"), host.customRoutinesState.value.map { it.id })
            assertEquals(listOf("rule_agni"), host.automationRulesState.value.map { it.id })

            // 3) Rollback reset -> back to OSGrid
            host.restoreSettingsRollback(resetRollback)
            awaitGridCacheIdleBlocking(host)

            assertEquals(Grid.OSGRID, host.activeGrid.value)
            assertEquals(osgridCacheKey, host.prefs.activeGridCacheKey)
            assertEquals(osgridCacheKey, host.activeGridCacheKey.value)
            assertEquals(osgridCacheKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )
            assertEquals(mapOf(osgridAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), host.avatarOverrides.value)
            assertEquals("A", host.lastSyncedMaturityRating.value)
            assertEquals(setOf(osgridOutfit), host.pinnedOutfitIds.value)
            assertEquals(listOf("routine_osgrid"), host.customRoutinesState.value.map { it.id })
            assertEquals(listOf("rule_osgrid"), host.automationRulesState.value.map { it.id })
        } finally {
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun restoringGridsNavigationWhileConnectedPreservesSessionCacheUntilDisconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = backend

        try {
            val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
            val kitelyKey = GridCacheKey.fromGrid(Grid.KITELY)

            // Prepare backup targeting Kitely.
            host.selectActiveGrid(Grid.KITELY.key)
            awaitGridCacheIdleBlocking(host)
            val kitelyBackupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRIDS_NAVIGATION))
            val kitelyBackup = (SettingsBackupCodec.decode(kitelyBackupJson) as SettingsBackupParseResult.Success).document

            // Establish an active Linden session pinned to OSGrid.
            host.selectActiveGrid(Grid.OSGRID.key)
            awaitGridCacheIdleBlocking(host)
            assertEquals(osgridKey, host.caches.activeGridKey())
            val osgridCacheRoot = host.caches.rootDirectory().absolutePath
            setRetainedGrid(host, Grid.OSGRID)
            host.loginUi.value = LoginUi.Working

            // Restore Kitely settings while connected: stored gridKey changes, but active session cache stays on OSGrid.
            val _ = host.importSettingsBackup(kitelyBackup, setOf(SettingsCategory.GRIDS_NAVIGATION))
            awaitGridCacheIdleBlocking(host)

            assertEquals(Grid.KITELY.key, host.prefs.gridKey)
            assertEquals(Grid.OSGRID, host.activeGrid.value)
            assertEquals(osgridKey, host.prefs.activeGridCacheKey)
            assertEquals(osgridKey, host.activeGridCacheKey.value)
            assertEquals(osgridKey, host.caches.activeGridKey())
            assertEquals(osgridCacheRoot, host.streamingCache.currentRootDir().absolutePath)

            // Once the session disconnects via logout(), cache and activeGrid switch to the restored Kitely grid.
            host.logout()
            awaitActiveGridCacheKey(host, kitelyKey)

            assertEquals(Grid.KITELY, host.activeGrid.value)
            assertEquals(kitelyKey, host.prefs.activeGridCacheKey)
            assertEquals(kitelyKey, host.activeGridCacheKey.value)
            assertEquals(kitelyKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )
            assertNotEquals(osgridCacheRoot, host.streamingCache.currentRootDir().absolutePath)
        } finally {
            setRetainedGrid(host, null)
            host.loginUi.value = LoginUi.Idle
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun restoringGridsNavigationWhileInLocalWorldPreservesWorldCacheUntilLeaveWorld() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = backend

        try {
            val worldKey = GridCacheKey.fromGrid(Grid.MY_WORLD)
            val kitelyKey = GridCacheKey.fromGrid(Grid.KITELY)

            host.selectActiveGrid(Grid.KITELY.key)
            awaitGridCacheIdleBlocking(host)
            val kitelyBackupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRIDS_NAVIGATION))
            val kitelyBackup = (SettingsBackupCodec.decode(kitelyBackupJson) as SettingsBackupParseResult.Success).document

            host.enterWorld(Grid.MY_WORLD, displayName = "Explorer")
            awaitGridCacheIdleBlocking(host)
            assertEquals(worldKey, host.activeGridCacheKey.value)
            assertEquals(worldKey, host.prefs.activeGridCacheKey)
            assertEquals(worldKey, host.caches.activeGridKey())

            val _ = host.importSettingsBackup(kitelyBackup, setOf(SettingsCategory.GRIDS_NAVIGATION))
            awaitGridCacheIdleBlocking(host)

            assertEquals(Grid.KITELY.key, host.prefs.gridKey)
            assertEquals(Grid.MY_WORLD, host.activeGrid.value)
            assertEquals(worldKey, host.prefs.activeGridCacheKey)
            assertEquals(worldKey, host.caches.activeGridKey())

            host.leaveWorld()
            awaitGridCacheIdleBlocking(host)

            assertEquals(Grid.KITELY, host.activeGrid.value)
            assertEquals(kitelyKey, host.prefs.activeGridCacheKey)
            assertEquals(kitelyKey, host.activeGridCacheKey.value)
            assertEquals(kitelyKey, host.caches.activeGridKey())
        } finally {
            host.leaveWorld()
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun switchToSavedAccountWithoutAutoLoginSwitchesCachesAndGridScopedPreferences() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = backend

        try {
            val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
            val kitelyKey = GridCacheKey.fromGrid(Grid.KITELY)
            val kitelyContactId = UUID.randomUUID()
            val kitelyAvatarId = UUID.randomUUID()

            host.prefs.saveContacts(
                listOf(Contact(id = kitelyContactId.toString(), name = "Kitely Friend", savedAt = 1000L, updatedAt = 1000L)),
                kitelyKey,
            )
            host.prefs.saveAvatarOverrides(mapOf(kitelyAvatarId to AvatarRenderOverride.ALWAYS_RENDER), kitelyKey)
            host.prefs.saveLastSyncedMaturityRating("A", kitelyKey)

            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)
            assertEquals(agniKey, host.caches.activeGridKey())

            // No saved password for this alt -> auto-login is skipped, must still switch caches & scoped prefs.
            val profile = SavedAccountProfile(
                gridKey = Grid.KITELY.key,
                gridLabel = Grid.KITELY.label,
                residentName = "NoPass Resident",
                startLocation = "home",
            )
            host.switchToSavedAccount(profile)
            awaitActiveGridCacheKey(host, kitelyKey)

            assertEquals(Grid.KITELY, host.activeGrid.value)
            assertEquals(Grid.KITELY.key, host.prefs.gridKey)
            assertEquals(kitelyKey, host.prefs.activeGridCacheKey)
            assertEquals(kitelyKey, host.activeGridCacheKey.value)
            assertEquals(kitelyKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )
            assertEquals(
                listOf(Contact(id = kitelyContactId.toString(), name = "Kitely Friend", savedAt = 1000L, updatedAt = 1000L)),
                host.contacts.value,
            )
            assertEquals(mapOf(kitelyAvatarId to AvatarRenderOverride.ALWAYS_RENDER), host.avatarOverrides.value)
            assertEquals("A", host.lastSyncedMaturityRating.value)
        } finally {
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun disconnectedSlurlAddCustomGridAndSelectActiveGridSynchronizeCachesAndPrefs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = backend

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = """
                <gridinfo>
                    <gridname>Isolated Test Grid</gridname>
                    <login>http://127.0.0.1:${server.address.port}/</login>
                </gridinfo>
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            // 1) LoginScreen grid selector path -> selectActiveGrid(ADITI)
            val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
            host.selectActiveGrid(Grid.ADITI.key)
            awaitGridCacheIdleBlocking(host)
            assertEquals(Grid.ADITI, host.activeGrid.value)
            assertEquals(aditiKey, host.prefs.activeGridCacheKey)
            assertEquals(aditiKey, host.activeGridCacheKey.value)
            assertEquals(aditiKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )

            // 2) Disconnected SLURL routing -> OSGrid
            val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
            val handled = host.uriRouter.route("hop://login.osgrid.org/Plaza/128/128/25")
            assertTrue("SLURL route should be handled", handled)
            awaitGridCacheIdleBlocking(host)
            assertEquals(Grid.OSGRID, host.activeGrid.value)
            assertEquals(osgridKey, host.prefs.activeGridCacheKey)
            assertEquals(osgridKey, host.activeGridCacheKey.value)
            assertEquals(osgridKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )

            // 3) Adding a custom grid -> switches caches to the custom grid
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Isolated Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val customKey = GridCacheKey.fromGrid(added)
            assertEquals(added, host.activeGrid.value)
            assertEquals(customKey, host.prefs.activeGridCacheKey)
            assertEquals(customKey, host.activeGridCacheKey.value)
            assertEquals(customKey, host.caches.activeGridKey())
            assertEquals(
                host.caches.rootDirectory().absolutePath,
                host.streamingCache.currentRootDir().absolutePath,
            )

            // Clean up custom grid
            host.deleteCustomGrid(added.key)
            awaitGridCacheIdleBlocking(host)
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun deleteCustomGridPurgesNotecardDraftsAndOverviewAccountsForDraftBytes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Draft Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Draft Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val customGridKey = GridCacheKey.fromGrid(added)
            val customScope = host.prefs.canonicalAccountScope(added.key, "Alice Resident")
            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
            val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
            val customDraft = NotecardDraft(draftKey, "Custom Note", "custom grid draft body", 100L)
            val agniDraft = NotecardDraft(draftKey, "Agni Note", "agni draft body", 200L)

            assertTrue(host.notecardDraftStore.save(customScope, draftKey, customDraft))
            assertTrue(host.notecardDraftStore.save(agniScope, draftKey, agniDraft))

            val overviewBefore = host.caches.overview()
            val expectedPerGrid = host.notecardDraftStore.perGridBytesOnDisk()
            val customBytes = expectedPerGrid[customGridKey] ?: 0L
            val agniBytes = expectedPerGrid[GridCacheKey.fromGrid(Grid.AGNI)] ?: 0L
            assertTrue("Custom grid draft bytes should be positive", customBytes > 0L)
            assertTrue("Agni draft bytes should be positive", agniBytes > 0L)
            assertEquals(
                customBytes + agniBytes,
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS],
            )
            assertTrue(
                "Active custom grid total must include notecard draft bytes",
                overviewBefore.activeGridBytesUsed >= customBytes,
            )

            // Deleting the custom grid purges all notecard drafts under that grid and preserves Agni drafts.
            host.deleteCustomGrid(added.key)
            awaitGridCacheIdleBlocking(host)

            assertFalse(host.notecardDraftStore.exists(customScope, draftKey))
            assertEquals(agniDraft, host.notecardDraftStore.load(agniScope, draftKey))
            assertFalse(
                "Deleted grid must no longer appear in perGridBytesOnDisk",
                host.notecardDraftStore.perGridBytesOnDisk().containsKey(customGridKey),
            )
            val overviewAfter = host.caches.overview()
            assertEquals(
                agniBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS],
            )
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun trackJournalContributorAndCleanupFlowsPurgeDiskAndInMemoryState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Track Journal Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Track Journal Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val customGridKey = GridCacheKey.fromGrid(added)
            val agniGridKey = GridCacheKey.fromGrid(Grid.AGNI)
            val customScope = host.prefs.canonicalAccountScope(added.key, "Alice Resident")
            val agniAliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
            val agniBobScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")

            val customEntry = TrackJournalEntry(
                id = "custom-1",
                title = "Custom Grid Track",
                station = "Custom FM",
                streamUrl = "https://radio.example/custom.mp3",
                recordedAtMs = 1_700_000_100_000L,
                parcelName = "Custom Club",
                regionName = "Custom Region",
            )
            val agniAliceEntry = customEntry.copy(id = "agni-a", title = "Agni Alice Track")
            val agniBobEntry = customEntry.copy(id = "agni-b", title = "Agni Bob Track")

            assertTrue(host.trackJournalStore.save(customScope, listOf(customEntry)))
            assertTrue(host.trackJournalStore.save(agniAliceScope, listOf(agniAliceEntry)))
            assertTrue(host.trackJournalStore.save(agniBobScope, listOf(agniBobEntry)))

            // Cache overview accounts for per-grid track journal bytes.
            val overviewBefore = host.caches.overview()
            val perGrid = host.trackJournalStore.perGridBytesOnDisk()
            val customBytes = perGrid[customGridKey] ?: 0L
            val agniBytes = perGrid[agniGridKey] ?: 0L
            assertTrue("Custom grid track journal bytes should be positive", customBytes > 0L)
            assertTrue("Agni track journal bytes should be positive", agniBytes > 0L)
            assertEquals(
                customBytes + agniBytes,
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL],
            )

            // 1. deleteCustomGrid purges the custom grid's track journal on disk and in memory.
            host.parcelAudio.bindAccountScope(customScope)
            assertEquals(1, host.parcelAudio.trackJournal.value.size)
            host.deleteCustomGrid(added.key)
            awaitGridCacheIdleBlocking(host)
            assertTrue(host.trackJournalStore.load(customScope).isEmpty())
            assertTrue(host.parcelAudio.trackJournal.value.isEmpty())
            assertEquals(listOf(agniAliceEntry), host.trackJournalStore.load(agniAliceScope))
            assertEquals(listOf(agniBobEntry), host.trackJournalStore.load(agniBobScope))

            // 2. removeSavedAccount purges only that account's track journal on disk and in memory.
            host.parcelAudio.bindAccountScope(agniAliceScope)
            assertEquals(1, host.parcelAudio.trackJournal.value.size)
            host.removeSavedAccount(
                SavedAccountProfile(
                    gridKey = Grid.AGNI.key,
                    gridLabel = Grid.AGNI.label,
                    residentName = "Alice Resident",
                ),
            )
            assertTrue(host.trackJournalStore.load(agniAliceScope).isEmpty())
            assertTrue(host.parcelAudio.trackJournal.value.isEmpty())
            assertEquals(listOf(agniBobEntry), host.trackJournalStore.load(agniBobScope))

            // 3. clearAllGridCaches purges remaining track journals across all grids.
            host.parcelAudio.bindAccountScope(agniBobScope)
            assertEquals(1, host.parcelAudio.trackJournal.value.size)
            host.clearAllGridCaches()
            // The guarded clear-all job is not tracked by awaitGridCacheIdle. Wait for
            // its terminal operation state before inspecting disk and in-memory data.
            awaitCacheOperationIdleBlocking(host)
            assertTrue(
                "Clear-all cache operation did not succeed: ${host.cacheOperationState.value}",
                host.cacheOperationState.value is CacheOperationState.Succeeded,
            )
            awaitGridCacheIdleBlocking(host)
            runBlocking { host.withGridCacheLock {} }
            assertTrue(host.trackJournalStore.load(agniBobScope).isEmpty())
            assertTrue(host.parcelAudio.trackJournal.value.isEmpty())
            assertEquals(0L, host.trackJournalStore.totalBytesOnDisk())
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun registeredPerGridStoresAppearInOverviewAndInactiveGridsAndManualClearsPreserveJournalIndex() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        val originalOutbox = host.offlineOutboxStore
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val testOutboxRoot = File(app.filesDir, "test_outbox_${UUID.randomUUID()}")
        val testOutbox = OfflineOutboxStore(
            rootDir = testOutboxRoot,
            keyProvider = { aesKey },
            peerFlushScheduler = { _, _ -> },
        )
        try {
            host.offlineOutboxStore = testOutbox
            host.selectActiveGrid(Grid.AGNI.key)
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.AGNI))

            val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
            val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
            val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
            val localKey = GridCacheKey.fromGrid(Grid.LOCAL)

            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
            val aditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Alice Resident")
            val osgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Alice Resident")
            val localScope = host.prefs.canonicalAccountScope(Grid.LOCAL.key, "Alice Resident")

            val meta = SnapshotMetadata(
                regionName = "Ahern",
                parcelName = "Photo Spot",
                x = 128,
                y = 64,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            )
            // Active grid (agni): snapshot journal (index + thumb), ledger, and outbox.
            val agniEntry = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                agniScope,
                SavedMediaStoreSnapshot("agni.jpg", Uri.parse("content://media/1")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(1024) { 1 },
            )
            // Inactive grid 1 (aditi): ONLY snapshot journal data.
            val aditiEntry = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                aditiScope,
                SavedMediaStoreSnapshot("aditi.jpg", Uri.parse("content://media/2")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(2048) { 2 },
            )
            // Inactive grid 2 (osgrid): ONLY LindenLedgerStore data.
            val ledgerRecord = LindenLedgerRecord(
                recordKey = "tx_osgrid_1",
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "OpenSim Vendor",
                isResident = false,
                amount = 50,
                timestampMs = 1_700_000_000_000L,
            )
            val _ = host.lindenLedgerStore.upsert(osgridScope, ledgerRecord)
            // Inactive grid 3 (local): ONLY OfflineOutboxStore data.
            assertTrue(
                host.offlineOutboxStore.enqueueNotecardDraft(localScope, "Local Draft", "", "Hello Local")
                    is OfflineOutboxResult.Ok,
            )

            val overview = host.caches.overview()
            val expectedThumbs = host.snapshotJournalStore.perGridThumbnailBytesOnDisk()
            val expectedIndices = host.snapshotJournalStore.perGridIndexBytesOnDisk()
            val expectedLedger = host.lindenLedgerStore.perGridBytesOnDisk()
            val expectedOutbox = host.offlineOutboxStore.perGridBytesOnDisk()

            assertEquals(
                expectedThumbs.values.sum(),
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS],
            )
            assertEquals(
                expectedIndices.values.sum(),
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX],
            )
            assertEquals(
                expectedLedger.values.sum(),
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER],
            )
            assertEquals(
                expectedOutbox.values.sum(),
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX],
            )

            val byGrid = overview.gridEntries.associateBy { it.gridKey }
            val agniSummary = byGrid[agniKey]
            val aditiSummary = byGrid[aditiKey]
            val osgridSummary = byGrid[osgridKey]
            val localSummary = byGrid[localKey]

            assertNotNull("Active grid should appear in gridEntries", agniSummary)
            assertNotNull("Inactive grid with only journal data must appear in gridEntries", aditiSummary)
            assertNotNull("Inactive grid with only ledger data must appear in gridEntries", osgridSummary)
            assertNotNull("Inactive grid with only outbox data must appear in gridEntries", localSummary)

            assertTrue(agniSummary!!.reclaimableBytes >= (expectedThumbs[agniKey] ?: 0L))
            assertTrue(agniSummary.preservedBytes >= (expectedIndices[agniKey] ?: 0L))
            assertEquals(expectedThumbs[aditiKey] ?: 0L, aditiSummary!!.reclaimableBytes)
            assertEquals(expectedIndices[aditiKey] ?: 0L, aditiSummary.preservedBytes)
            assertEquals(0L, osgridSummary!!.reclaimableBytes)
            assertEquals(expectedLedger[osgridKey] ?: 0L, osgridSummary.preservedBytes)
            assertEquals(0L, localSummary!!.reclaimableBytes)
            assertEquals(expectedOutbox[localKey] ?: 0L, localSummary.preservedBytes)

            // 1. Manual active-grid cache clear deletes only agni thumbnails; preserves agni journal.tsv and aditi thumbs.
            host.clearAllCaches()
            awaitCacheOperationIdleBlocking(host)
            assertFalse(host.snapshotJournalStore.thumbnailFile(agniScope, agniEntry.id).exists())
            assertEquals(1, host.snapshotJournalStore.loadEntries(agniScope).size)
            assertEquals(1, host.snapshotJournalStore.loadGeoTaggedEntries(agniScope).size)
            assertTrue(host.snapshotJournalStore.thumbnailFile(aditiScope, aditiEntry.id).isFile)

            // 2. Manual inactive-grid cache clear deletes only aditi thumbnails; preserves aditi journal.tsv.
            host.clearGridCache(aditiKey)
            awaitCacheOperationIdleBlocking(host)
            assertFalse(host.snapshotJournalStore.thumbnailFile(aditiScope, aditiEntry.id).exists())
            assertEquals(1, host.snapshotJournalStore.loadEntries(aditiScope).size)
            assertEquals(1, host.snapshotJournalStore.loadGeoTaggedEntries(aditiScope).size)

            // 3. Re-add thumbnails on both grids, then clearAllGridCaches() deletes all thumbnails but preserves journal, ledger, outbox.
            val agniEntry2 = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                agniScope,
                SavedMediaStoreSnapshot("agni2.jpg", Uri.parse("content://media/3")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(1024) { 3 },
            )
            val aditiEntry2 = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                aditiScope,
                SavedMediaStoreSnapshot("aditi2.jpg", Uri.parse("content://media/4")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(1024) { 4 },
            )
            host.clearAllGridCaches()
            awaitCacheOperationIdleBlocking(host)
            assertFalse(host.snapshotJournalStore.thumbnailFile(agniScope, agniEntry2.id).exists())
            assertFalse(host.snapshotJournalStore.thumbnailFile(aditiScope, aditiEntry2.id).exists())
            assertEquals(2, host.snapshotJournalStore.loadEntries(agniScope).size)
            assertEquals(2, host.snapshotJournalStore.loadEntries(aditiScope).size)
            assertEquals(1, host.lindenLedgerStore.loadAll(osgridScope).size)
            assertEquals(1, host.offlineOutboxStore.loadItems(localScope).size)

            // 4. Account removal still deletes journal.tsv, thumbnails, ledger, and outbox for that account.
            host.removeSavedAccount(
                SavedAccountProfile(
                    gridKey = Grid.AGNI.key,
                    residentName = "Alice Resident",
                    gridLabel = "Second Life",
                ),
            )
            assertTrue(host.snapshotJournalStore.loadEntries(agniScope).isEmpty())
        } finally {
            val _ = host.snapshotJournalStore.clearAllGrids()
            host.lindenLedgerStore.clearGrid(GridCacheKey.fromGrid(Grid.OSGRID))
            val _ = testOutboxRoot.deleteRecursively()
            host.offlineOutboxStore = originalOutbox
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun tier2aPurgeAndGlobalBudgetReclaimJournalThumbnailsWithoutTouchingIndex() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLimit = host.caches.totalLimitBytes()
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Budget Resident")
        val meta = SnapshotMetadata(
            regionName = "Ahern",
            x = 128,
            y = 128,
            z = 25,
            gridX = 1000,
            gridY = 1000,
            includeLocation = true,
            capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
        )
        try {
            val _ = host.snapshotJournalStore.clearAllGrids()
            val entry1 = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                agniScope,
                SavedMediaStoreSnapshot("purge1.jpg", Uri.parse("content://media/101")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(32 * 1024) { 1 },
            )
            val entry2 = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                agniScope,
                SavedMediaStoreSnapshot("purge2.jpg", Uri.parse("content://media/102")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(32 * 1024) { 2 },
            )
            assertTrue(host.snapshotJournalStore.thumbnailFile(agniScope, entry1.id).isFile)
            assertTrue(host.snapshotJournalStore.thumbnailFile(agniScope, entry2.id).isFile)

            // Lower global budget below thumbnail usage so enforceGlobalBudget triggers Tier-2a reclamation.
            host.caches.setTotalLimitBytes(1024L)
            host.caches.enforceGlobalBudget()

            assertTrue(
                "Tier-2a global budget enforcement must reclaim snapshot journal thumbnails",
                host.snapshotJournalStore.perGridThumbnailBytesOnDisk().isEmpty(),
            )
            assertEquals(2, host.snapshotJournalStore.loadEntries(agniScope).size)
            assertEquals(2, host.snapshotJournalStore.loadGeoTaggedEntries(agniScope).size)

            // Re-seed thumbnail and verify autoPurgeIfNeeded(forceSweep = true) also reclaims thumbnails only.
            val entry3 = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                agniScope,
                SavedMediaStoreSnapshot("purge3.jpg", Uri.parse("content://media/103")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(32 * 1024) { 3 },
            )
            assertTrue(host.snapshotJournalStore.thumbnailFile(agniScope, entry3.id).isFile)
            val summary = host.caches.autoPurgeIfNeeded(forceSweep = true)
            assertTrue("autoPurgeIfNeeded should reclaim thumbnail bytes", summary.bytesFreed >= 32L * 1024L)
            assertFalse(host.snapshotJournalStore.thumbnailFile(agniScope, entry3.id).exists())
            assertEquals(3, host.snapshotJournalStore.loadEntries(agniScope).size)
        } finally {
            val _ = host.snapshotJournalStore.clearAllGrids()
            host.caches.setTotalLimitBytes(originalLimit)
        }
    }

    @Test
    fun cacheSettingsDialogCopyAndContributorLabelsCoverRegisteredStores() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val currentGridBody = app.getString(R.string.settings_cache_settings_clear_current_grid_body, "Second Life", "4 MB")
        val inactiveGridBody = app.getString(R.string.settings_cache_cached_grids_clear_inactive_body, "OSGrid", "2 MB")
        val allGridsBody = app.getString(R.string.settings_cache_settings_clear_all_grids_body, "6 MB")

        for (body in listOf(currentGridBody, inactiveGridBody, allGridsBody)) {
            assertTrue("Clear dialog copy must mention snapshot thumbnails: $body", body.contains("snapshot thumbnails", ignoreCase = true))
            assertTrue("Clear dialog copy must mention Travel Journal: $body", body.contains("Travel Journal", ignoreCase = true))
            assertTrue("Clear dialog copy must mention World Map photo pins: $body", body.contains("World Map photo pins", ignoreCase = true))
        }

        val labels = listOf(
            app.getString(R.string.settings_cache_shared_snapshot_journal_thumbnails_label),
            app.getString(R.string.settings_cache_shared_snapshot_journal_index_label),
            app.getString(R.string.settings_cache_shared_linden_ledger_label),
            app.getString(R.string.settings_cache_shared_offline_outbox_label),
            app.getString(R.string.settings_cache_shared_hop_itineraries_label),
            app.getString(R.string.settings_cache_shared_rent_leases_label),
            app.getString(R.string.settings_cache_shared_studio_local_textures_label),
        )
        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(7, labels.toSet().size)
    }

    @Test
    fun deleteCustomGridPurgesHopItinerariesAndOverviewAccountsForItineraryBytes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Hop Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Hop Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val customGridKey = GridCacheKey.fromGrid(added)
            val customScope = host.prefs.canonicalAccountScope(added.key, "Alice Resident")
            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")

            val customTour = HopItinerary(
                id = "custom-tour",
                name = "Custom Grid Tour",
                stops = listOf(HopItineraryStop(id = "c1", title = "Custom Hub", regionName = "Custom Plaza")),
                createdAtMs = 100L,
                updatedAtMs = 100L,
            )
            val agniTour = HopItinerary(
                id = "agni-tour",
                name = "Agni Tour",
                stops = listOf(HopItineraryStop(id = "a1", title = "Agni Hub", regionName = "Welcome Island")),
                createdAtMs = 200L,
                updatedAtMs = 200L,
            )
            host.hopItineraryStore.save(customScope, HopItinerarySnapshot(itineraries = listOf(customTour)))
            host.hopItineraryStore.save(agniScope, HopItinerarySnapshot(itineraries = listOf(agniTour)))
            // Also seed an unmigrated legacy flat file to verify sharedExternalBytes reporting.
            val legacyScope = "legacy-unmigrated-scope"
            val legacyFile = host.hopItineraryStore.legacyFileForScope(legacyScope)
            val _ = legacyFile.parentFile?.mkdirs()
            legacyFile.writeText(
                HopItineraryStore.encode(HopItinerarySnapshot(itineraries = listOf(agniTour))),
                Charsets.UTF_8,
            )
            val legacyBytes = legacyFile.length()
            assertTrue("Legacy flat file bytes should be positive", legacyBytes > 0L)
            host.hopItineraryController.bindAccount(customScope)
            host.hopItineraryController.ensureHydrated()
            runBlocking {
                withTimeout(10_000L) {
                    val _ = host.hopItineraryController.state.first { it.itineraries.size == 1 }
                }
            }
            assertEquals(1, host.hopItineraryController.state.value.itineraries.size)

            val overviewBefore = host.caches.overview()
            val expectedPerGrid = host.hopItineraryStore.perGridBytesOnDisk()
            val customBytes = expectedPerGrid[customGridKey] ?: 0L
            val agniBytes = expectedPerGrid[GridCacheKey.fromGrid(Grid.AGNI)] ?: 0L
            assertTrue("Custom grid hop itinerary bytes should be positive", customBytes > 0L)
            assertTrue("Agni hop itinerary bytes should be positive", agniBytes > 0L)
            assertEquals(
                customBytes + agniBytes + legacyBytes,
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES],
            )
            assertEquals(
                legacyBytes,
                overviewBefore.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES],
            )
            assertTrue(
                "Shared external bytes must include unmigrated legacy hop itinerary bytes",
                overviewBefore.sharedExternalBytesUsed >= legacyBytes,
            )
            assertTrue(
                "Active custom grid total must include hop itinerary bytes",
                overviewBefore.activeGridBytesUsed >= customBytes,
            )

            // Manual grid cache clear must preserve user-authored hop itineraries.
            host.clearGridCache(customGridKey)
            awaitCacheOperationIdleBlocking(host)
            assertEquals(1, host.hopItineraryStore.load(customScope).itineraries.size)
            assertEquals(1, host.hopItineraryStore.load(agniScope).itineraries.size)

            // Deleting the custom grid purges custom grid hop itineraries and resets active controller state.
            host.deleteCustomGrid(added.key)
            awaitGridCacheIdleBlocking(host)

            assertTrue(host.hopItineraryStore.load(customScope).itineraries.isEmpty())
            assertFalse(host.hopItineraryController.isAccountBound)
            assertTrue(host.hopItineraryController.state.value.itineraries.isEmpty())
            assertEquals(1, host.hopItineraryStore.load(agniScope).itineraries.size)
            assertFalse(host.hopItineraryStore.perGridBytesOnDisk().containsKey(customGridKey))
            val overviewAfter = host.caches.overview()
            assertEquals(
                agniBytes + legacyBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES],
            )
        } finally {
            host.hopItineraryStore.clearAllGrids()
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun deleteCustomGridSharedCacheKeyBranchPurgesOnlyRemovedGridHopItineraries() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val aliasGrid = Grid(
            key = "custom_agni_alias",
            label = "Agni Alias",
            loginUrl = Grid.AGNI.loginUrl,
        )
        try {
            host.prefs.saveCustomGrids(host.prefs.loadCustomGrids().filterNot { it.key == aliasGrid.key } + aliasGrid)
            host.customGrids.value = host.prefs.loadCustomGrids()
            assertNotEquals(Grid.AGNI.key, aliasGrid.key)
            assertEquals(GridCacheKey.fromGrid(Grid.AGNI), GridCacheKey.fromGrid(aliasGrid))

            val _ = host.prefs.upsertSavedAccount(SavedAccountProfile(aliasGrid.key, aliasGrid.label, "Alice Resident"))
            val _ = host.prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident"))
            val aliasScope = host.prefs.canonicalAccountScope(aliasGrid.key, "Alice Resident")
            val agniBobScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")

            val tourA = HopItinerary(
                id = "shared-a",
                name = "Shared Alias Tour",
                stops = listOf(HopItineraryStop(id = "sa", title = "Hub A", regionName = "Region A")),
                createdAtMs = 100L,
                updatedAtMs = 100L,
            )
            val tourB = HopItinerary(
                id = "shared-b",
                name = "Shared Agni Tour",
                stops = listOf(HopItineraryStop(id = "sb", title = "Hub B", regionName = "Region B")),
                createdAtMs = 200L,
                updatedAtMs = 200L,
            )
            host.hopItineraryStore.save(aliasScope, HopItinerarySnapshot(itineraries = listOf(tourA)))
            host.hopItineraryStore.save(agniBobScope, HopItinerarySnapshot(itineraries = listOf(tourB)))
            host.hopItineraryController.bindAccount(aliasScope)

            // Deleting aliasGrid while Grid.AGNI shares the cache key exercises the shared-key branch.
            host.deleteCustomGrid(aliasGrid.key)
            awaitGridCacheIdleBlocking(host)

            assertTrue(host.hopItineraryStore.load(aliasScope).itineraries.isEmpty())
            assertFalse(host.hopItineraryController.isAccountBound)
            assertEquals(listOf("Shared Agni Tour"), host.hopItineraryStore.load(agniBobScope).itineraries.map { it.name })
        } finally {
            host.hopItineraryStore.clearAllGrids()
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun rentLeaseAndStudioLocalTextureStoresAccountedPreservedAndClearedOnGridDelete() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLimit = host.caches.overview().totalLimitBytes
        val originalPolicy = host.caches.diskSpacePolicy()
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Rent Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val agniScope = "${agniKey}_${AccountKey.of(agniKey, "alice.resident")}"
        var customKey: String? = null
        var registeredTextureId: UUID? = null
        try {
            val customGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Rent Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val resolvedCustomKey = GridCacheKey.fromGrid(customGrid)
            customKey = resolvedCustomKey
            val customScope = "${resolvedCustomKey}_${AccountKey.of(resolvedCustomKey, "bob.resident")}"

            val customLease = RentLeaseRecord(
                id = "lease-custom-1",
                rentBoxName = "Custom Grid Loft",
                gridScope = resolvedCustomKey,
                expiryTimeUtcMs = 1_800_000_000_000L,
            )
            val agniLease = customLease.copy(
                id = "lease-agni-1",
                rentBoxName = "Agni Studio",
                gridScope = agniKey,
            )
            val _ = host.rentLeaseStore.upsert(customScope, customLease)
            val _ = host.rentLeaseStore.upsert(agniScope, agniLease)

            val rgba = ByteArray(16 * 16 * 4) { 0x7F }
            val (texEntry, _) = host.studioLocalAssetStore.register(
                displayName = "Wood Planks",
                width = 16,
                height = 16,
                rgbaBottomUp = rgba,
                hasAlpha = false,
            )
            registeredTextureId = texEntry.id
            val orphanTmp = File(host.studioLocalAssetStore.assetsDir, "interrupted.png.tmp").apply {
                writeBytes(ByteArray(4096) { 0x33 })
            }

            val expectedPerGridLeases = host.rentLeaseStore.perGridBytesOnDisk()
            val expectedStudioBytes = host.studioLocalAssetStore.totalBytesOnDisk()
            assertTrue((expectedPerGridLeases[resolvedCustomKey] ?: 0L) > 0L)
            assertTrue((expectedPerGridLeases[agniKey] ?: 0L) > 0L)
            assertTrue(expectedStudioBytes > 4096L)

            val overview = host.caches.overview()
            assertEquals(
                expectedPerGridLeases.values.sum(),
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_RENT_LEASES],
            )
            assertEquals(
                expectedStudioBytes,
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES],
            )
            assertEquals(
                expectedStudioBytes,
                overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES],
            )
            assertTrue(overview.sharedExternalBytesUsed >= expectedStudioBytes)

            val byGrid = overview.gridEntries.associateBy { it.gridKey }
            val customSummary = requireNotNull(byGrid[resolvedCustomKey])
            val agniSummary = requireNotNull(byGrid[agniKey])
            assertTrue(customSummary.preservedBytes >= (expectedPerGridLeases[resolvedCustomKey] ?: 0L))
            assertTrue(agniSummary.preservedBytes >= (expectedPerGridLeases[agniKey] ?: 0L))

            // Manual clear of active grid and clear-all preserve both RentLeaseStore and StudioLocalAssetStore.
            host.clearAllCaches()
            awaitCacheOperationIdleBlocking(host)
            host.clearAllGridCaches()
            awaitCacheOperationIdleBlocking(host)
            assertEquals(listOf(agniLease), host.rentLeaseStore.loadAll(agniScope))
            assertEquals(listOf(customLease), host.rentLeaseStore.loadAll(customScope))
            assertTrue(host.studioLocalAssetStore.pngFileFor(texEntry.id).isFile)
            assertTrue(host.studioLocalAssetStore.manifestFile.isFile)

            // Budget-cap Tier 2a reclaim preserves both RentLeaseStore and StudioLocalAssetStore.
            val _ = host.caches.reclaimBytes(1024L * 1024L)
            assertEquals(listOf(agniLease), host.rentLeaseStore.loadAll(agniScope))
            assertEquals(listOf(customLease), host.rentLeaseStore.loadAll(customScope))
            assertTrue(host.studioLocalAssetStore.pngFileFor(texEntry.id).isFile)
            assertTrue(host.studioLocalAssetStore.manifestFile.isFile)

            // Deleting the custom grid removes its RentLeaseStore files synchronously before publishing CacheOverview.
            host.deleteCustomGrid(customGrid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)
            assertTrue(host.rentLeaseStore.loadAll(customScope).isEmpty())
            assertEquals(null, host.rentLeaseStore.perGridBytesOnDisk()[resolvedCustomKey])
            val published = host.cacheOverview.value
            val deletedSummary = published.gridEntries.firstOrNull { it.gridKey == resolvedCustomKey }
            assertEquals(0L, deletedSummary?.preservedBytes ?: 0L)
            assertEquals(
                expectedPerGridLeases[agniKey] ?: 0L,
                published.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_RENT_LEASES],
            )

            // Tier 4 LOW_DISK_SPACE reclaims orphan .tmp files in StudioLocalAssetStore (while preserving
            // manifest-tracked PNG and manifest.json) and reclaims bounded RentLeaseStore entries.
            host.caches.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = Long.MAX_VALUE / 4L,
                    autoPurgeEnabled = true,
                ),
            )
            val _ = host.caches.autoPurgeIfNeeded(forceSweep = true)
            assertFalse("Orphan .tmp file must be reclaimed under disk pressure", orphanTmp.exists())
            assertTrue("Persisted PNG must remain intact", host.studioLocalAssetStore.pngFileFor(texEntry.id).isFile)
            assertTrue("Manifest must remain intact", host.studioLocalAssetStore.manifestFile.isFile)
            assertTrue(
                "RentLeaseStore must be reclaimed under Tier 4 LOW_DISK_SPACE",
                host.rentLeaseStore.loadAll(agniScope).isEmpty(),
            )
        } finally {
            server.stop(0)
            host.caches.setDiskSpacePolicy(originalPolicy)
            host.webViewStorage.backend = originalBackend
            customKey?.let { host.rentLeaseStore.clearGrid(it) }
            host.rentLeaseStore.clearGrid(agniKey)
            registeredTextureId?.let { val _ = host.studioLocalAssetStore.removeTexture(it) }
            host.caches.setTotalLimitBytes(originalLimit)
        }
    }

    @Test
    fun deletedInactiveGridRejectsLateSweepOverviewWithPreservedLeaseBytes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Late Sweep Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        var customKey: String? = null
        try {
            val grid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Late Sweep Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val cacheKey = GridCacheKey.fromGrid(grid)
            customKey = cacheKey
            val accountScope = host.prefs.canonicalAccountScope(grid.key, "Bob Resident")
            val _ = host.rentLeaseStore.upsert(
                accountScope,
                RentLeaseRecord(
                    id = "lease-late-sweep",
                    rentBoxName = "Late Sweep Loft",
                    gridScope = cacheKey,
                    expiryTimeUtcMs = 1_800_000_000_000L,
                ),
            )
            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)
            // Simulate a completed scan whose delivery is delayed until after inactive-grid deletion.
            val sweepEpoch = host.cacheTopologyEpoch.get()
            val stale = host.caches.overview()
            assertTrue(stale.gridEntries.any { it.gridKey == cacheKey && it.preservedBytes > 0L })
            assertEquals(GridCacheKey.fromGrid(Grid.AGNI), stale.activeGridKey)

            host.deleteCustomGrid(grid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)
            assertTrue(host.rentLeaseStore.loadAll(accountScope).isEmpty())
            host.publishSweepCacheOverview(stale, sweepEpoch)
            val published = host.cacheOverview.value
            assertEquals(stale.activeGridKey, published.activeGridKey)
            assertEquals(0L, published.gridEntries.firstOrNull { it.gridKey == cacheKey }?.preservedBytes ?: 0L)
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
            customKey?.let { host.rentLeaseStore.clearGrid(it) }
        }
    }

    @Test
    fun routineSweepsAndGlobalBudgetPreserveUserStoresWhileLowDiskReachesTierFourLast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLimit = host.caches.totalLimitBytes()
        val originalPolicy = host.caches.diskSpacePolicy()
        val originalOutbox = host.offlineOutboxStore
        val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val testOutboxRoot = File(app.filesDir, "test_outbox_eviction_${UUID.randomUUID()}")
        val testOutbox = OfflineOutboxStore(
            rootDir = testOutboxRoot,
            keyProvider = { aesKey },
            peerFlushScheduler = { _, _ -> },
        )
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Preservation Resident")
        val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
        val draft = NotecardDraft(
            draftKey,
            "Important Draft",
            "Do not evict on routine sweep " + "x".repeat(120 * 1024),
            1_000L,
        )
        val ledgerRecord = LindenLedgerRecord(
            recordKey = "tx_preserve_1",
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = null,
            targetName = "Preservation Vendor",
            isResident = false,
            amount = 250,
            timestampMs = 1_700_000_000_000L,
        )
        val meta = SnapshotMetadata(
            regionName = "Ahern",
            x = 128,
            y = 128,
            z = 25,
            gridX = 1000,
            gridY = 1000,
            includeLocation = true,
            capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
        )
        try {
            host.offlineOutboxStore = testOutbox
            host.selectActiveGrid(Grid.AGNI.key)
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.AGNI))

            assertTrue(host.notecardDraftStore.save(agniScope, draftKey, draft))
            val _ = host.lindenLedgerStore.upsert(agniScope, ledgerRecord)
            assertTrue(
                host.offlineOutboxStore.enqueueNotecardDraft(agniScope, "Queued Note", "", "Keep me safe")
                    is OfflineOutboxResult.Ok,
            )
            val snapEntry = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                agniScope,
                SavedMediaStoreSnapshot("evict_thumb.jpg", Uri.parse("content://media/501")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(32 * 1024) { 4 },
            )
            assertTrue(
                "Initial active-grid texture write should succeed",
                host.caches.textures.putImmediate("evict-active-tex", ByteArray(32 * 1024) { 9 }),
            )
            assertTrue(host.snapshotJournalStore.thumbnailFile(agniScope, snapEntry.id).isFile)
            assertTrue(host.caches.textures.bytesUsed() >= 32L * 1024L)

            // 1. Lower budget below preserved user store size while keeping the TEXTURES bucket
            //    share (0.30f * 128 KiB = 39,322 B) above 32 KiB so textures remain cached until
            //    enforceGlobalBudget() runs: expendable thumbnails and active-grid textures reclaim,
            //    while preserved user stores stay intact.
            host.caches.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = 0L,
                    highWaterRatio = 0.90f,
                    lowWaterRatio = 0.75f,
                    autoPurgeEnabled = true,
                    maxAssetAgeMs = 0L,
                ),
            )
            host.caches.setTotalLimitBytes(128L * 1024L)
            assertTrue(
                "Active-grid texture should remain cached before enforceGlobalBudget",
                host.caches.textures.bytesUsed() >= 32L * 1024L,
            )
            host.caches.enforceGlobalBudget()

            assertFalse(
                "Expendable snapshot thumbnail should be reclaimed by enforceGlobalBudget",
                host.snapshotJournalStore.thumbnailFile(agniScope, snapEntry.id).exists(),
            )
            assertEquals("Active-grid texture bucket should be reclaimed by enforceGlobalBudget", 0L, host.caches.textures.bytesUsed())
            assertEquals("Notecard draft must survive enforceGlobalBudget", draft, host.notecardDraftStore.load(agniScope, draftKey))
            assertEquals("Linden ledger must survive enforceGlobalBudget", 1, host.lindenLedgerStore.loadAll(agniScope).size)
            assertEquals("Offline outbox must survive enforceGlobalBudget", 1, host.offlineOutboxStore.loadItems(agniScope).size)
            assertEquals("Snapshot journal index must survive enforceGlobalBudget", 1, host.snapshotJournalStore.loadEntries(agniScope).size)

            // 2. Re-seed expendable thumbnail and active texture, then run CACHE_HIGH_WATER and MANUAL_MAINTENANCE sweeps:
            //    both reclaim expendable caches only and preserve all user stores.
            val snapEntry2 = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
                agniScope,
                SavedMediaStoreSnapshot("evict_thumb2.jpg", Uri.parse("content://media/502")),
                SnapshotFormat.JPEG,
                false,
                meta,
                ByteArray(32 * 1024) { 5 },
            )
            assertTrue(
                "Active-grid texture write should succeed before CACHE_HIGH_WATER sweep",
                host.caches.textures.putImmediate("evict-active-tex-2", ByteArray(32 * 1024) { 8 }),
            )
            assertTrue(
                "Active-grid texture should be cached before CACHE_HIGH_WATER sweep",
                host.caches.textures.bytesUsed() >= 32L * 1024L,
            )
            val highWaterSummary = host.caches.autoPurgeIfNeeded(forceSweep = false)
            assertEquals(PurgeReason.CACHE_HIGH_WATER, highWaterSummary.reason)
            assertFalse(host.snapshotJournalStore.thumbnailFile(agniScope, snapEntry2.id).exists())
            assertEquals(0L, host.caches.textures.bytesUsed())
            assertEquals(draft, host.notecardDraftStore.load(agniScope, draftKey))
            assertEquals(1, host.lindenLedgerStore.loadAll(agniScope).size)
            assertEquals(1, host.offlineOutboxStore.loadItems(agniScope).size)

            val manualSummary = host.caches.autoPurgeIfNeeded(forceSweep = true)
            assertEquals(PurgeReason.NONE, manualSummary.reason)
            assertEquals(0L, manualSummary.bytesFreed)
            assertEquals(draft, host.notecardDraftStore.load(agniScope, draftKey))
            assertEquals(1, host.lindenLedgerStore.loadAll(agniScope).size)
            assertEquals(1, host.offlineOutboxStore.loadItems(agniScope).size)

            // 3. Under critical LOW_DISK_SPACE emergency, active-grid caches drain first and Tier 4 preserved stores can reclaim.
            assertTrue(
                "Active-grid texture write should succeed before LOW_DISK_SPACE sweep",
                host.caches.textures.putImmediate("evict-active-tex-3", ByteArray(32 * 1024) { 7 }),
            )
            assertTrue(
                "Active-grid texture should be cached before LOW_DISK_SPACE sweep",
                host.caches.textures.bytesUsed() >= 32L * 1024L,
            )
            host.caches.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = Long.MAX_VALUE / 4L,
                    autoPurgeEnabled = true,
                    maxAssetAgeMs = 0L,
                ),
            )
            val lowDiskSummary = host.caches.autoPurgeIfNeeded(forceSweep = false)
            assertEquals(PurgeReason.LOW_DISK_SPACE, lowDiskSummary.reason)
            assertEquals(0L, host.caches.textures.bytesUsed())
            assertFalse("Notecard draft should reclaim in Tier 4 under LOW_DISK_SPACE", host.notecardDraftStore.exists(agniScope, draftKey))
            assertTrue("Linden ledger should reclaim in Tier 4 under LOW_DISK_SPACE", host.lindenLedgerStore.loadAll(agniScope).isEmpty())
        } finally {
            val _ = host.snapshotJournalStore.clearAllGrids()
            val _ = host.notecardDraftStore.clear(agniScope, draftKey)
            host.lindenLedgerStore.clear(agniScope)
            val _ = testOutboxRoot.deleteRecursively()
            host.offlineOutboxStore = originalOutbox
            host.caches.setDiskSpacePolicy(originalPolicy)
            host.caches.setTotalLimitBytes(originalLimit)
        }
    }

    @Test
    fun clearingInactiveGridCacheIncrementsCachedFavoritesRevisionAndPreservesActiveGridFavorites() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val residentName = "Favorites Revision Resident"
        val activeFavorite = CachedFavoriteLandmark(
            name = "Agni Home",
            regionName = "Ahern",
            x = 128,
            y = 128,
            z = 25,
        )
        val inactiveFavorite = CachedFavoriteLandmark(
            name = "Aditi Sandbox",
            regionName = "Morris",
            x = 64,
            y = 96,
            z = 30,
        )
        try {
            host.selectActiveGrid(Grid.AGNI.key)
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.AGNI))

            host.prefs.saveCachedFavoriteLandmarks(Grid.AGNI.key, residentName, listOf(activeFavorite))
            host.prefs.saveCachedFavoriteLandmarks(Grid.ADITI.key, residentName, listOf(inactiveFavorite))

            assertEquals(listOf(activeFavorite), host.prefs.loadCachedFavoriteLandmarks(Grid.AGNI.key, residentName))
            assertEquals(listOf(inactiveFavorite), host.prefs.loadCachedFavoriteLandmarks(Grid.ADITI.key, residentName))

            val revisionBefore = host.cachedFavoritesRevision.value
            val inactiveKey = GridCacheKey.fromGrid(Grid.ADITI)
            host.clearGridCache(inactiveKey)
            awaitCacheOperationIdleBlocking(host)

            assertEquals(
                "Clearing an inactive grid cache must increment cachedFavoritesRevision",
                revisionBefore + 1L,
                host.cachedFavoritesRevision.value,
            )
            assertTrue(
                "Inactive grid cached favorites must be cleared",
                host.prefs.loadCachedFavoriteLandmarks(Grid.ADITI.key, residentName).isEmpty(),
            )
            assertEquals(
                "Active grid cached favorites must remain intact",
                listOf(activeFavorite),
                host.prefs.loadCachedFavoriteLandmarks(Grid.AGNI.key, residentName),
            )
        } finally {
            host.prefs.clearCachedFavoriteLandmarks(Grid.AGNI.key, residentName)
            host.prefs.clearCachedFavoriteLandmarks(Grid.ADITI.key, residentName)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun studioBuildSyncManifestContributorReportingAndLifecycleCleanupWorkEndToEnd() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Sync Manifest Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/login", "Sync Manifest Grid", allowCleartextCaps = true)
                }
            }
            val customGridKey = GridCacheKey.fromGrid(added)
            host.selectActiveGrid(added.key)
            awaitActiveGridCacheKey(host, customGridKey)

            val customAliceProfile = SavedAccountProfile(gridKey = added.key, gridLabel = added.label, residentName = "Alice Builder")
            val customBobProfile = SavedAccountProfile(gridKey = added.key, gridLabel = added.label, residentName = "Bob Builder")
            val _ = host.prefs.upsertSavedAccount(customAliceProfile)
            val _ = host.prefs.upsertSavedAccount(customBobProfile)

            val customAliceScope = host.prefs.canonicalAccountScope(added.key, "Alice Builder")
            val customBobScope = host.prefs.canonicalAccountScope(added.key, "Bob Builder")
            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Agni Builder")

            val aliceManifest = StudioBuildSyncManifest(
                accountScope = customAliceScope,
                projectId = "proj-alice",
                projectName = "Alice Tower",
                regionId = "region-custom",
            )
            val bobManifest = StudioBuildSyncManifest(
                accountScope = customBobScope,
                projectId = "proj-bob",
                projectName = "Bob Bridge",
                regionId = "region-custom",
            )
            val agniManifest = StudioBuildSyncManifest(
                accountScope = agniScope,
                projectId = "proj-agni",
                projectName = "Agni Villa",
                regionId = "region-agni",
            )

            host.studioBuildSyncManifestStore.save(aliceManifest)
            host.studioBuildSyncManifestStore.save(bobManifest)
            host.studioBuildSyncManifestStore.save(agniManifest)

            val overviewBefore = host.caches.overview()
            val expectedPerGrid = host.studioBuildSyncManifestStore.perGridBytesOnDisk()
            val customBytes = expectedPerGrid[customGridKey] ?: 0L
            val agniBytes = expectedPerGrid[GridCacheKey.fromGrid(Grid.AGNI)] ?: 0L
            assertTrue("Custom grid sync manifest bytes should be positive", customBytes > 0L)
            assertTrue("Agni sync manifest bytes should be positive", agniBytes > 0L)
            assertEquals(
                customBytes + agniBytes,
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC],
            )
            assertTrue(
                "Active custom grid total must include sync manifest bytes",
                overviewBefore.activeGridBytesUsed >= customBytes,
            )

            // Manual cache clear must preserve sync manifests (PRESERVED_ON_MANUAL_CLEAR).
            host.clearGridCache(customGridKey)
            awaitCacheOperationIdleBlocking(host)
            assertEquals(aliceManifest, host.studioBuildSyncManifestStore.load(customAliceScope, "proj-alice", "region-custom"))
            assertEquals(bobManifest, host.studioBuildSyncManifestStore.load(customBobScope, "proj-bob", "region-custom"))
            assertEquals(agniManifest, host.studioBuildSyncManifestStore.load(agniScope, "proj-agni", "region-agni"))

            // Removing one saved account clears only that account's sync manifests.
            host.removeSavedAccount(customAliceProfile, alsoClearPassword = false)
            runBlocking { host.lastAccountCleanupJob?.join() }
            assertEquals(null, host.studioBuildSyncManifestStore.load(customAliceScope, "proj-alice", "region-custom"))
            assertEquals(bobManifest, host.studioBuildSyncManifestStore.load(customBobScope, "proj-bob", "region-custom"))
            assertEquals(agniManifest, host.studioBuildSyncManifestStore.load(agniScope, "proj-agni", "region-agni"))

            // Deleting the custom grid clears remaining manifests for that grid while preserving Agni.
            host.deleteCustomGrid(added.key)
            awaitGridCacheIdleBlocking(host)
            assertEquals(null, host.studioBuildSyncManifestStore.load(customBobScope, "proj-bob", "region-custom"))
            assertEquals(agniManifest, host.studioBuildSyncManifestStore.load(agniScope, "proj-agni", "region-agni"))
            assertFalse(host.studioBuildSyncManifestStore.perGridBytesOnDisk().containsKey(customGridKey))
            val overviewAfter = host.caches.overview()
            assertEquals(
                agniBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC],
            )
        } finally {
            host.studioBuildSyncManifestStore.clearAllGrids()
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun teleportHistoryEmissionDuringSelectActiveGridPersistsUnderActiveSessionGridOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = backend

        val agniExisting = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = 101L,
            x = 128f,
            y = 128f,
            z = 25f,
            timestampMs = 1_700_000_001_000L,
        )
        val agniIncoming = TeleportHistoryEntry(
            regionName = "Morris",
            regionHandle = 102L,
            x = 64f,
            y = 96f,
            z = 30f,
            timestampMs = 1_700_000_002_000L,
        )
        val osgridExisting = TeleportHistoryEntry(
            regionName = "Wright Plaza",
            regionHandle = 201L,
            x = 128f,
            y = 128f,
            z = 25f,
            timestampMs = 1_700_000_000_500L,
        )

        try {
            host.prefs.saveRecentTeleportLocations(Grid.AGNI.key, listOf(agniExisting))
            host.prefs.saveRecentTeleportLocations(Grid.OSGRID.key, listOf(osgridExisting))

            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)

            // Simulate an active connected Linden session pinned to Agni.
            setRetainedGrid(host, Grid.AGNI)
            setActiveSessionGridKey(host, Grid.AGNI.key)
            setActiveSessionResidentName(host, "Agni Traveler")
            setSessionFlow(host, "_state", ConnectionState.CONNECTED)
            awaitConnectedPersistenceScope(host)
            host.loginUi.value = LoginUi.Working

            // User changes prefs.gridKey to OSGrid via selectActiveGrid while Agni session is active.
            host.selectActiveGrid(Grid.OSGRID.key)
            assertEquals(Grid.OSGRID.key, host.prefs.gridKey)
            assertEquals(Grid.AGNI, host.activeGrid.value)

            // Emit a new teleport on the outgoing/active Agni session.
            awaitPersistedTeleportRegion(host, Grid.AGNI.key, "Morris") {
                setSessionFlow(
                    host,
                    "_teleportHistory",
                    TeleportHistoryState(recentLocations = listOf(agniIncoming)),
                )
            }
            runBlocking {
                withTimeout(10_000L) {
                    val _ = host.recentTeleportLocations.first { list ->
                        list.any { it.regionName == "Morris" }
                    }
                }
            }

            assertEquals(
                listOf("Morris", "Ahern"),
                host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).map { it.regionName },
            )
            assertEquals(
                listOf("Wright Plaza"),
                host.prefs.loadRecentTeleportLocations(Grid.OSGRID.key).map { it.regionName },
            )
            assertEquals(
                listOf("Morris", "Ahern"),
                host.recentTeleportLocations.value.map { it.regionName },
            )
        } finally {
            setSessionFlow(host, "_teleportHistory", TeleportHistoryState())
            setSessionFlow(host, "_state", ConnectionState.DISCONNECTED)
            setRetainedGrid(host, null)
            setActiveSessionGridKey(host, Grid.AGNI.key)
            setActiveSessionResidentName(host, "")
            host.loginUi.value = LoginUi.Idle
            host.prefs.clearRecentTeleportLocations(Grid.AGNI.key)
            host.prefs.clearRecentTeleportLocations(Grid.OSGRID.key)
            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun teleportHistoryEmissionDuringSwitchToSavedAccountDoesNotLeakIntoTargetGridOrUiState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = backend

        val agniExisting = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = 301L,
            x = 128f,
            y = 128f,
            z = 25f,
            timestampMs = 1_700_000_010_000L,
        )
        val agniDuringDisconnect = TeleportHistoryEntry(
            regionName = "Bonifacio",
            regionHandle = 302L,
            x = 40f,
            y = 80f,
            z = 22f,
            timestampMs = 1_700_000_020_000L,
        )
        val agniAfterDisconnect = TeleportHistoryEntry(
            regionName = "Dore",
            regionHandle = 303L,
            x = 90f,
            y = 110f,
            z = 28f,
            timestampMs = 1_700_000_030_000L,
        )
        val osgridExisting = TeleportHistoryEntry(
            regionName = "OSGrid Plaza",
            regionHandle = 401L,
            x = 128f,
            y = 128f,
            z = 25f,
            timestampMs = 1_700_000_005_000L,
        )

        try {
            host.prefs.saveRecentTeleportLocations(Grid.AGNI.key, listOf(agniExisting))
            host.prefs.saveRecentTeleportLocations(Grid.OSGRID.key, listOf(osgridExisting))

            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)

            // Establish an active Agni session.
            setRetainedGrid(host, Grid.AGNI)
            setActiveSessionGridKey(host, Grid.AGNI.key)
            setActiveSessionResidentName(host, "Outgoing Resident")
            setSessionFlow(host, "_state", ConnectionState.CONNECTED)
            awaitConnectedPersistenceScope(host)

            // Initiate switchToSavedAccount targeting OSGrid (no saved password -> lands disconnected on OSGrid).
            // switchToSavedAccount immediately mutates prefs.gridKey = OSGRID and clears retainedGrid,
            // moving resolveActiveGrid() to OSGrid while activeSessionGridKey is still Agni.
            host.switchToSavedAccount(
                SavedAccountProfile(
                    gridKey = Grid.OSGRID.key,
                    gridLabel = Grid.OSGRID.label,
                    residentName = "Target Resident",
                    startLocation = "home",
                ),
            )
            assertEquals(Grid.OSGRID.key, host.prefs.gridKey)
            assertEquals(Grid.OSGRID, host.activeGrid.value)

            // 1) Emit a teleport history update while the outgoing Agni session is disconnecting.
            //    Because switchToSavedAccount invalidates the session and disconnects, outgoing
            //    emissions must not leak into OSGrid or overwrite recentTeleportLocations.
            setSessionFlow(
                host,
                "_teleportHistory",
                TeleportHistoryState(recentLocations = listOf(agniDuringDisconnect)),
            )

            // 2) Once disconnect completes and disconnected UI reloads OSGrid teleports, a buffered
            //    emission while disconnected is dropped instead of persisting to a stale grid key
            //    or polluting OSGrid prefs / disconnected UI state.
            awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.OSGRID))
            assertEquals(
                listOf("OSGrid Plaza"),
                host.recentTeleportLocations.value.map { it.regionName },
            )

            setSessionFlow(
                host,
                "_teleportHistory",
                TeleportHistoryState(recentLocations = listOf(agniAfterDisconnect)),
            )
            awaitGridCacheIdleBlocking(host)

            assertFalse(
                "Disconnected teleport emission must not persist to stale Agni grid key",
                host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).any { it.regionName == "Dore" },
            )
            assertEquals(
                listOf("OSGrid Plaza"),
                host.prefs.loadRecentTeleportLocations(Grid.OSGRID.key).map { it.regionName },
            )
            assertEquals(
                listOf("OSGrid Plaza"),
                host.recentTeleportLocations.value.map { it.regionName },
            )
        } finally {
            setSessionFlow(host, "_teleportHistory", TeleportHistoryState())
            setSessionFlow(host, "_state", ConnectionState.DISCONNECTED)
            setRetainedGrid(host, null)
            setActiveSessionGridKey(host, Grid.AGNI.key)
            setActiveSessionResidentName(host, "")
            host.loginUi.value = LoginUi.Idle
            host.prefs.clearRecentTeleportLocations(Grid.AGNI.key)
            host.prefs.clearRecentTeleportLocations(Grid.OSGRID.key)
            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun spatialPinAndPerformanceDeckStoresAccountedPreservedAndClearedOnGridDelete() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Pin Deck Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val agniScope = "${agniKey}_${AccountKey.of(agniKey, "alice.resident")}"
        var customKey: String? = null
        try {
            val pinsLabel = app.getString(R.string.settings_cache_shared_spatial_pins_label)
            val deckLabel = app.getString(R.string.settings_cache_shared_performance_deck_label)
            assertTrue(pinsLabel.isNotBlank())
            assertTrue(deckLabel.isNotBlank())
            assertNotEquals(pinsLabel, deckLabel)

            val customGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Pin Deck Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val resolvedCustomKey = GridCacheKey.fromGrid(customGrid)
            customKey = resolvedCustomKey
            val customScope = "${resolvedCustomKey}_${AccountKey.of(resolvedCustomKey, "bob.resident")}"

            val _ = host.spatialPinStore.upsertPin(
                accountScope = customScope,
                pin = SpatialPin(
                    gridScope = resolvedCustomKey,
                    regionName = "Custom Plaza",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    title = "Custom Pin",
                ),
            )
            val _ = host.spatialPinStore.upsertPin(
                accountScope = agniScope,
                pin = SpatialPin(
                    gridScope = agniKey,
                    regionName = "Ahern",
                    x = 64f,
                    y = 64f,
                    z = 25f,
                    title = "Agni Pin",
                ),
            )
            assertTrue(
                host.performanceDeckStore.save(
                    customScope,
                    PerformanceDeckConfig(announceChannel = 3, autoAnnounceEnabled = true, cooldownSeconds = 30),
                ),
            )
            assertTrue(
                host.performanceDeckStore.save(
                    agniScope,
                    PerformanceDeckConfig(announceChannel = 4, autoAnnounceEnabled = false, cooldownSeconds = 45),
                ),
            )

            val expectedPinBytes = host.spatialPinStore.perGridBytesOnDisk()
            val expectedDeckBytes = host.performanceDeckStore.perGridBytesOnDisk()
            val customPinBytes = expectedPinBytes[resolvedCustomKey] ?: 0L
            val agniPinBytes = expectedPinBytes[agniKey] ?: 0L
            val customDeckBytes = expectedDeckBytes[resolvedCustomKey] ?: 0L
            val agniDeckBytes = expectedDeckBytes[agniKey] ?: 0L
            assertTrue(customPinBytes > 0L)
            assertTrue(agniPinBytes > 0L)
            assertTrue(customDeckBytes > 0L)
            assertTrue(agniDeckBytes > 0L)

            val overview = host.caches.overview()
            assertEquals(
                customPinBytes + agniPinBytes,
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS],
            )
            assertEquals(
                customDeckBytes + agniDeckBytes,
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK],
            )
            assertEquals(null, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS])
            assertEquals(null, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK])

            val byGrid = overview.gridEntries.associateBy { it.gridKey }
            val customSummary = requireNotNull(byGrid[resolvedCustomKey])
            val agniSummary = requireNotNull(byGrid[agniKey])
            assertTrue(customSummary.preservedBytes >= customPinBytes + customDeckBytes)
            assertTrue(agniSummary.preservedBytes >= agniPinBytes + agniDeckBytes)

            // Manual cache clears must preserve both SpatialPinStore and PerformanceDeckStore.
            host.clearAllCaches()
            awaitCacheOperationIdleBlocking(host)
            host.clearAllGridCaches()
            awaitCacheOperationIdleBlocking(host)
            assertEquals(1, host.spatialPinStore.loadPins(customScope).size)
            assertEquals(1, host.spatialPinStore.loadPins(agniScope).size)
            assertEquals(3, host.performanceDeckStore.load(customScope).announceChannel)
            assertEquals(4, host.performanceDeckStore.load(agniScope).announceChannel)

            // Deleting the custom grid clears its spatial pins and performance deck config while preserving Agni.
            host.deleteCustomGrid(customGrid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)
            assertTrue(host.spatialPinStore.loadPins(customScope).isEmpty())
            assertEquals(PerformanceDeckConfig(), host.performanceDeckStore.load(customScope))
            assertEquals(null, host.spatialPinStore.perGridBytesOnDisk()[resolvedCustomKey])
            assertEquals(null, host.performanceDeckStore.perGridBytesOnDisk()[resolvedCustomKey])

            val overviewAfter = host.caches.overview()
            assertEquals(
                agniPinBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS],
            )
            assertEquals(
                agniDeckBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK],
            )
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
            customKey?.let {
                val _ = host.spatialPinStore.clearGrid(it)
                val _ = host.performanceDeckStore.clearGrid(it)
            }
            val _ = host.spatialPinStore.clearGrid(agniKey)
            val _ = host.performanceDeckStore.clearGrid(agniKey)
        }
    }

    @Test
    fun gestureSoundboardStoreAccountedPreservedAndClearedOnGridDelete() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Soundboard Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val agniScope = "${agniKey}_${AccountKey.of(agniKey, "alice.resident")}"
        var customKey: String? = null
        try {
            val label = app.getString(R.string.settings_cache_shared_gesture_soundboard_label)
            assertTrue(label.isNotBlank())

            val customGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Soundboard Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val resolvedCustomKey = GridCacheKey.fromGrid(customGrid)
            customKey = resolvedCustomKey
            val customScope = "${resolvedCustomKey}_${AccountKey.of(resolvedCustomKey, "bob.resident")}"

            val customGesture = UUID.randomUUID()
            val agniGesture = UUID.randomUUID()
            val _ = host.gestureSoundboardStore.setFavorite(customScope, customGesture, true)
            val _ = host.gestureSoundboardStore.setFavorite(agniScope, agniGesture, true)

            val expectedBytes = host.gestureSoundboardStore.perGridBytesOnDisk()
            val customBytes = expectedBytes[resolvedCustomKey] ?: 0L
            val agniBytes = expectedBytes[agniKey] ?: 0L
            assertTrue(customBytes > 0L)
            assertTrue(agniBytes > 0L)

            val overview = host.caches.overview()
            assertEquals(
                customBytes + agniBytes,
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD],
            )
            assertEquals(null, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD])

            val byGrid = overview.gridEntries.associateBy { it.gridKey }
            val customSummary = requireNotNull(byGrid[resolvedCustomKey])
            val agniSummary = requireNotNull(byGrid[agniKey])
            assertTrue(customSummary.preservedBytes >= customBytes)
            assertTrue(agniSummary.preservedBytes >= agniBytes)

            // Manual cache clears must preserve GestureSoundboardStore.
            host.clearAllCaches()
            awaitCacheOperationIdleBlocking(host)
            host.clearAllGridCaches()
            awaitCacheOperationIdleBlocking(host)
            assertEquals(listOf(customGesture), host.gestureSoundboardStore.load(customScope).favoriteIds)
            assertEquals(listOf(agniGesture), host.gestureSoundboardStore.load(agniScope).favoriteIds)

            // Deleting the custom grid clears its soundboard data while preserving Agni.
            host.deleteCustomGrid(customGrid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)
            assertTrue(host.gestureSoundboardStore.load(customScope).favoriteIds.isEmpty())
            assertEquals(null, host.gestureSoundboardStore.perGridBytesOnDisk()[resolvedCustomKey])
            assertEquals(listOf(agniGesture), host.gestureSoundboardStore.load(agniScope).favoriteIds)

            val overviewAfter = host.caches.overview()
            assertEquals(
                agniBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD],
            )
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
            customKey?.let {
                val _ = host.gestureSoundboardStore.clearGrid(it)
            }
            val _ = host.gestureSoundboardStore.clearGrid(agniKey)
        }
    }

    @Test
    fun deleteCustomGridSharedCacheKeyBranchPurgesOnlyRemovedGridGestureSoundboard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val aliasGrid = Grid(
            key = "custom_agni_soundboard_alias",
            label = "Agni Soundboard Alias",
            loginUrl = Grid.AGNI.loginUrl,
        )
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        try {
            host.prefs.saveCustomGrids(host.prefs.loadCustomGrids().filterNot { it.key == aliasGrid.key } + aliasGrid)
            host.customGrids.value = host.prefs.loadCustomGrids()
            assertNotEquals(Grid.AGNI.key, aliasGrid.key)
            assertEquals(agniKey, GridCacheKey.fromGrid(aliasGrid))

            val _ = host.prefs.upsertSavedAccount(SavedAccountProfile(aliasGrid.key, aliasGrid.label, "Alice Soundboard"))
            val _ = host.prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Soundboard"))
            val aliasScope = host.prefs.canonicalAccountScope(aliasGrid.key, "Alice Soundboard")
            val agniBobScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Soundboard")

            val aliasGesture = UUID.randomUUID()
            val bobGesture = UUID.randomUUID()
            val _ = host.gestureSoundboardStore.setFavorite(aliasScope, aliasGesture, true)
            val _ = host.gestureSoundboardStore.setFavorite(agniBobScope, bobGesture, true)

            host.deleteCustomGrid(aliasGrid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)

            assertTrue(host.gestureSoundboardStore.load(aliasScope).favoriteIds.isEmpty())
            assertEquals(listOf(bobGesture), host.gestureSoundboardStore.load(agniBobScope).favoriteIds)
        } finally {
            val _ = host.gestureSoundboardStore.clearGrid(agniKey)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun scriptDialogShortcutsStoreAccountedPreservedAndClearedOnGridDelete() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Shortcuts Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val agniScope = "${agniKey}_${AccountKey.of(agniKey, "alice.resident")}"
        var customKey: String? = null
        try {
            val label = app.getString(R.string.settings_cache_shared_script_dialog_shortcuts_label)
            assertTrue(label.isNotBlank())

            val customGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Shortcuts Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val resolvedCustomKey = GridCacheKey.fromGrid(customGrid)
            customKey = resolvedCustomKey
            val customScope = "${resolvedCustomKey}_${AccountKey.of(resolvedCustomKey, "bob.resident")}"

            val customObjectId = UUID.randomUUID()
            val agniObjectId = UUID.randomUUID()
            val ownerId = UUID.randomUUID()
            val _ = host.scriptDialogShortcutsStore.togglePinnedButton(
                accountScope = customScope,
                objectId = customObjectId,
                objectName = "Vendor",
                ownerId = ownerId,
                label = "Buy",
            )
            val _ = host.scriptDialogShortcutsStore.togglePinnedButton(
                accountScope = agniScope,
                objectId = agniObjectId,
                objectName = "Teleporter",
                ownerId = ownerId,
                label = "Home",
            )

            val expectedBytes = host.scriptDialogShortcutsStore.perGridBytesOnDisk()
            val customBytes = expectedBytes[resolvedCustomKey] ?: 0L
            val agniBytes = expectedBytes[agniKey] ?: 0L
            assertTrue(customBytes > 0L)
            assertTrue(agniBytes > 0L)

            val overview = host.caches.overview()
            assertEquals(
                customBytes + agniBytes,
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS],
            )
            assertEquals(null, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS])

            val byGrid = overview.gridEntries.associateBy { it.gridKey }
            val customSummary = requireNotNull(byGrid[resolvedCustomKey])
            val agniSummary = requireNotNull(byGrid[agniKey])
            assertTrue(customSummary.preservedBytes >= customBytes)
            assertTrue(agniSummary.preservedBytes >= agniBytes)

            // Manual cache clears must preserve ScriptDialogShortcutsStore.
            host.clearAllCaches()
            awaitCacheOperationIdleBlocking(host)
            host.clearAllGridCaches()
            awaitCacheOperationIdleBlocking(host)
            assertEquals(
                listOf("Buy"),
                host.scriptDialogShortcutsStore.loadForDialog(customScope, customObjectId, "Vendor", ownerId).pinnedButtons.map { it.label },
            )
            assertEquals(
                listOf("Home"),
                host.scriptDialogShortcutsStore.loadForDialog(agniScope, agniObjectId, "Teleporter", ownerId).pinnedButtons.map { it.label },
            )

            // Deleting the custom grid clears its shortcuts while preserving Agni.
            host.deleteCustomGrid(customGrid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)
            assertTrue(
                host.scriptDialogShortcutsStore.loadForDialog(customScope, customObjectId, "Vendor", ownerId).pinnedButtons.isEmpty(),
            )
            assertEquals(null, host.scriptDialogShortcutsStore.perGridBytesOnDisk()[resolvedCustomKey])
            assertEquals(
                listOf("Home"),
                host.scriptDialogShortcutsStore.loadForDialog(agniScope, agniObjectId, "Teleporter", ownerId).pinnedButtons.map { it.label },
            )

            val overviewAfter = host.caches.overview()
            assertEquals(
                agniBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS],
            )
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
            customKey?.let {
                val _ = host.scriptDialogShortcutsStore.clearGrid(it)
            }
            val _ = host.scriptDialogShortcutsStore.clearGrid(agniKey)
        }
    }

    @Test
    fun deleteCustomGridSharedCacheKeyBranchPurgesOnlyRemovedGridScriptDialogShortcuts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val aliasGrid = Grid(
            key = "custom_agni_shortcuts_alias",
            label = "Agni Shortcuts Alias",
            loginUrl = Grid.AGNI.loginUrl,
        )
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        try {
            host.prefs.saveCustomGrids(host.prefs.loadCustomGrids().filterNot { it.key == aliasGrid.key } + aliasGrid)
            host.customGrids.value = host.prefs.loadCustomGrids()
            assertNotEquals(Grid.AGNI.key, aliasGrid.key)
            assertEquals(agniKey, GridCacheKey.fromGrid(aliasGrid))

            val _ = host.prefs.upsertSavedAccount(SavedAccountProfile(aliasGrid.key, aliasGrid.label, "Alice Shortcuts"))
            val _ = host.prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Shortcuts"))
            val aliasScope = host.prefs.canonicalAccountScope(aliasGrid.key, "Alice Shortcuts")
            val agniBobScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Shortcuts")

            val aliasObjectId = UUID.randomUUID()
            val bobObjectId = UUID.randomUUID()
            val ownerId = UUID.randomUUID()
            val _ = host.scriptDialogShortcutsStore.togglePinnedButton(
                accountScope = aliasScope,
                objectId = aliasObjectId,
                objectName = "Alias HUD",
                ownerId = ownerId,
                label = "Dance",
            )
            val _ = host.scriptDialogShortcutsStore.togglePinnedButton(
                accountScope = agniBobScope,
                objectId = bobObjectId,
                objectName = "Bob HUD",
                ownerId = ownerId,
                label = "Sit",
            )

            host.deleteCustomGrid(aliasGrid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)

            assertTrue(
                host.scriptDialogShortcutsStore.loadForDialog(aliasScope, aliasObjectId, "Alias HUD", ownerId).pinnedButtons.isEmpty(),
            )
            assertEquals(
                listOf("Sit"),
                host.scriptDialogShortcutsStore.loadForDialog(agniBobScope, bobObjectId, "Bob HUD", ownerId).pinnedButtons.map { it.label },
            )
        } finally {
            val _ = host.scriptDialogShortcutsStore.clearGrid(agniKey)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun shoppingWishlistStorageContributorReportsColdStartPreservesOnManualClearAndPurgesOnCustomGridDelete() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Wishlist Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Wishlist Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            val customGridKey = GridCacheKey.fromGrid(added)
            val agniGridKey = GridCacheKey.fromGrid(Grid.AGNI)
            val customScope = host.prefs.canonicalAccountScope(added.key, "Alice Wishlist")
            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Wishlist")
            val fallbackScope = "legacy-wishlist-fallback-scope"

            // Seed persisted wishlists directly via shoppingWishlistStore without ever accessing
            // host.shoppingWishlistController, verifying cold-start AssetCacheManager accounting.
            val customItem = ShoppingWishlistItem(
                id = "custom-item-1",
                title = "Velvet Wave Hair",
                creatorName = "Aurelia Hair",
                priceLinden = 350,
                storeSlurl = "secondlife://Fameshed/128/144/25",
                regionName = "Fameshed",
                gridScope = customGridKey,
                createdAtMs = 100L,
                updatedAtMs = 100L,
            )
            val agniItem = ShoppingWishlistItem(
                id = "agni-item-1",
                title = "Combat Lace Boots",
                creatorName = "Nyx Studio",
                priceLinden = 300,
                storeSlurl = "secondlife://Uber/84/210/25",
                regionName = "Uber",
                gridScope = agniGridKey,
                createdAtMs = 200L,
                updatedAtMs = 200L,
            )
            host.shoppingWishlistStore.save(customScope, ShoppingWishlistSnapshot(items = listOf(customItem)))
            host.shoppingWishlistStore.save(agniScope, ShoppingWishlistSnapshot(items = listOf(agniItem)))
            host.shoppingWishlistStore.save(fallbackScope, ShoppingWishlistSnapshot(items = listOf(agniItem)))

            val expectedPerGrid = host.shoppingWishlistStore.perGridBytesOnDisk()
            val customBytes = expectedPerGrid[customGridKey] ?: 0L
            val agniBytes = expectedPerGrid[agniGridKey] ?: 0L
            val fallbackBytes = host.shoppingWishlistStore.sharedLegacyBytesOnDisk()
            assertTrue("Custom grid wishlist bytes should be positive", customBytes > 0L)
            assertTrue("Agni wishlist bytes should be positive", agniBytes > 0L)
            assertTrue("Fallback wishlist bytes should be positive", fallbackBytes > 0L)

            val overviewBefore = host.caches.overview()
            assertEquals(
                customBytes + agniBytes + fallbackBytes,
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS],
            )
            assertEquals(
                fallbackBytes,
                overviewBefore.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS],
            )
            assertTrue(
                "Shared external bytes must include non-canonical fallback wishlist bytes",
                overviewBefore.sharedExternalBytesUsed >= fallbackBytes,
            )
            val byGrid = overviewBefore.gridEntries.associateBy { it.gridKey }
            val customSummary = requireNotNull(byGrid[customGridKey])
            val agniSummary = requireNotNull(byGrid[agniGridKey])
            assertTrue("Active custom grid must be marked active in gridEntries", customSummary.isActive)
            assertFalse("Inactive Agni grid must appear as inactive in gridEntries", agniSummary.isActive)
            assertTrue("Active custom grid preserved bytes must include wishlist bytes", customSummary.preservedBytes >= customBytes)
            assertTrue("Inactive Agni grid preserved bytes must include wishlist bytes", agniSummary.preservedBytes >= agniBytes)

            // Manual grid cache clear must preserve user-authored wishlists.
            host.clearGridCache(customGridKey)
            awaitCacheOperationIdleBlocking(host)
            assertEquals(1, host.shoppingWishlistStore.load(customScope).items.size)
            assertEquals(1, host.shoppingWishlistStore.load(agniScope).items.size)
            assertEquals(1, host.shoppingWishlistStore.load(fallbackScope).items.size)

            // Deleting the custom grid purges only custom-grid wishlists and removes its bytes from overview.
            host.deleteCustomGrid(added.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)

            assertTrue(host.shoppingWishlistStore.load(customScope).items.isEmpty())
            assertEquals(1, host.shoppingWishlistStore.load(agniScope).items.size)
            assertEquals(1, host.shoppingWishlistStore.load(fallbackScope).items.size)
            assertFalse(host.shoppingWishlistStore.perGridBytesOnDisk().containsKey(customGridKey))

            val overviewAfter = host.caches.overview()
            assertEquals(
                agniBytes + fallbackBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS],
            )
            assertEquals(
                fallbackBytes,
                overviewAfter.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS],
            )
        } finally {
            host.shoppingWishlistStore.clearAllGrids()
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun hypergridPassportStorageContributorReportsColdStartPreservesOnManualClearAndPurgesOnCustomGridDelete() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Passport Test Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        var customGridKey = ""
        val agniGridKey = GridCacheKey.fromGrid(Grid.AGNI)
        val fallbackScope = "legacy-passport-fallback-scope"
        try {
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Passport Test Grid")
                }
            }
            awaitGridCacheIdleBlocking(host)
            customGridKey = GridCacheKey.fromGrid(added)
            val customScope = host.prefs.canonicalAccountScope(added.key, "Alice Passport")
            val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Passport")

            val customStamp = HypergridPassportEntry(
                id = HypergridPassportReducer.canonicalEntryId("hg.osgrid.org:80", "Wright Plaza"),
                gridHost = "hg.osgrid.org:80",
                regionName = "Wright Plaza",
                x = 128,
                y = 128,
                z = 25,
                visitCount = 3,
                firstVisitedAtMs = 1_000L,
                lastVisitedAtMs = 3_000L,
                pinned = true,
            )
            val agniStamp = HypergridPassportEntry(
                id = HypergridPassportReducer.canonicalEntryId("grid.kitely.com:8002", "Kitely Welcome Center"),
                gridHost = "grid.kitely.com:8002",
                regionName = "Kitely Welcome Center",
                x = 128,
                y = 128,
                z = 25,
                visitCount = 1,
                firstVisitedAtMs = 2_000L,
                lastVisitedAtMs = 2_000L,
                pinned = false,
            )
            host.hypergridPassportStore.save(customScope, HypergridPassportSnapshot(entries = listOf(customStamp)))
            host.hypergridPassportStore.save(agniScope, HypergridPassportSnapshot(entries = listOf(agniStamp)))
            host.hypergridPassportStore.save(fallbackScope, HypergridPassportSnapshot(entries = listOf(agniStamp)))

            val expectedPerGrid = host.hypergridPassportStore.perGridBytesOnDisk()
            val customBytes = expectedPerGrid[customGridKey] ?: 0L
            val agniBytes = expectedPerGrid[agniGridKey] ?: 0L
            val fallbackBytes = host.hypergridPassportStore.sharedLegacyBytesOnDisk()
            assertTrue("Custom grid passport bytes should be positive", customBytes > 0L)
            assertTrue("Agni passport bytes should be positive", agniBytes > 0L)
            assertTrue("Fallback passport bytes should be positive", fallbackBytes > 0L)

            val overviewBefore = host.caches.overview()
            assertEquals(
                customBytes + agniBytes + fallbackBytes,
                overviewBefore.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT],
            )
            assertEquals(
                fallbackBytes,
                overviewBefore.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT],
            )
            assertTrue(
                "Shared external bytes must include non-canonical fallback passport bytes",
                overviewBefore.sharedExternalBytesUsed >= fallbackBytes,
            )
            val byGrid = overviewBefore.gridEntries.associateBy { it.gridKey }
            val customSummary = requireNotNull(byGrid[customGridKey])
            val agniSummary = requireNotNull(byGrid[agniGridKey])
            assertTrue("Active custom grid preserved bytes must include passport bytes", customSummary.preservedBytes >= customBytes)
            assertTrue("Inactive Agni grid preserved bytes must include passport bytes", agniSummary.preservedBytes >= agniBytes)

            // Manual grid cache clear must preserve Hypergrid Passport stamps.
            host.clearGridCache(customGridKey)
            awaitCacheOperationIdleBlocking(host)
            assertEquals(1, host.hypergridPassportStore.load(customScope).entries.size)
            assertEquals(1, host.hypergridPassportStore.load(agniScope).entries.size)
            assertEquals(1, host.hypergridPassportStore.load(fallbackScope).entries.size)

            // Deleting the custom grid purges only custom-grid passports and removes its bytes from overview.
            host.deleteCustomGrid(added.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)

            assertTrue(host.hypergridPassportStore.load(customScope).entries.isEmpty())
            assertEquals(1, host.hypergridPassportStore.load(agniScope).entries.size)
            assertEquals(1, host.hypergridPassportStore.load(fallbackScope).entries.size)
            assertFalse(host.hypergridPassportStore.perGridBytesOnDisk().containsKey(customGridKey))

            val overviewAfter = host.caches.overview()
            assertEquals(
                agniBytes + fallbackBytes,
                overviewAfter.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT],
            )
            assertEquals(
                fallbackBytes,
                overviewAfter.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT],
            )
        } finally {
            if (customGridKey.isNotBlank()) {
                host.hypergridPassportStore.clearGrid(customGridKey)
            }
            host.hypergridPassportStore.clearGrid(agniGridKey)
            host.hypergridPassportStore.clearAccount(fallbackScope)
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun prefsBlobContributorsSurfaceBlobOnlyInactiveGridAndSplitReclaimableFromPreserved() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/login") { ex ->
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.close()
        }
        server.start()
        val customGrid = Grid(
            key = "prefs_blobs_inactive_${System.nanoTime()}",
            label = "Prefs Blobs Inactive Grid",
            loginUrl = "http://127.0.0.1:${server.address.port}/login",
        )
        val customScope = GridCacheKey.fromGrid(customGrid)
        val agentId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        try {
            val _ = host.prefs.addCustomGrid(customGrid)
            host.customGrids.value = host.prefs.loadCustomGrids()
            val customAccount = host.prefs.canonicalAccountScope(customGrid.key, "Blob Resident")

            val muteRaw = "1 $peerId InactiveSpammer|0\n"
            host.prefs.saveCachedMuteList(agentId, muteRaw, MuteListCodec.crc32(muteRaw), customScope)
            host.prefs.saveContacts(
                listOf(
                    Contact(
                        id = peerId.toString(),
                        name = "Blob Friend",
                        note = "Preserved",
                        savedAt = 1L,
                        updatedAt = 2L,
                    ),
                ),
                customScope,
            )
            host.prefs.saveAssetBlacklist(
                customAccount,
                listOf(
                    AssetBlacklistEntry(
                        id = peerId,
                        name = "Blocked Prim",
                        type = AssetBlacklistType.OBJECT,
                        regionName = "Sandbox",
                        timestampMs = 10_000L,
                    ),
                ),
            )

            val expectedMuteBytes = host.prefs.blobStore.perGridMuteListBytesOnDisk()[customScope] ?: 0L
            val expectedUserBytes = host.prefs.blobStore.perGridUserBlobBytesOnDisk()[customScope] ?: 0L
            assertTrue(expectedMuteBytes > 0L)
            assertTrue(expectedUserBytes > 0L)

            val overview = host.caches.overview()
            assertTrue(
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE] ?: 0L) >= expectedMuteBytes,
            )
            assertTrue(
                (overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS] ?: 0L) >= expectedUserBytes,
            )
            val customSummary = requireNotNull(overview.gridEntries.firstOrNull { it.gridKey == customScope })
            assertEquals(expectedMuteBytes, customSummary.reclaimableBytes)
            assertEquals(expectedUserBytes, customSummary.preservedBytes)

            // Clearing the inactive grid removes MUTE_LIST while keeping user-authored blobs intact.
            host.clearGridCache(customScope)
            awaitCacheOperationIdleBlocking(host)
            assertEquals(null, host.prefs.blobStore.perGridMuteListBytesOnDisk()[customScope])
            assertEquals(expectedUserBytes, host.prefs.blobStore.perGridUserBlobBytesOnDisk()[customScope])
            assertEquals(1, host.prefs.loadContacts(customScope).size)
            assertEquals(1, host.prefs.loadAssetBlacklist(customAccount).size)

            // Deleting the custom grid removes its user-authored blobs too.
            host.deleteCustomGrid(customGrid.key)
            awaitCacheOperationIdleBlocking(host)
            awaitGridCacheIdleBlocking(host)
            assertEquals(null, host.prefs.blobStore.perGridUserBlobBytesOnDisk()[customScope])
        } finally {
            server.stop(0)
            host.webViewStorage.backend = originalBackend
            val _ = host.prefs.removeCustomGrid(customGrid.key)
            host.customGrids.value = host.prefs.loadCustomGrids()
        }
    }
}
