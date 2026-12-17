package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.data.PersistedGroupSilence
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostGridActivationAndBackupRobolectricTest {

    private fun setRetainedGrid(host: ViewerHost, grid: Grid?) {
        val field = ViewerHost::class.java.getDeclaredField("retainedGrid")
        field.isAccessible = true
        field.set(host, grid)
    }

    private fun awaitGridCacheIdleBlocking(host: ViewerHost) {
        val done = CompletableDeferred<Unit>()
        val _ = CoroutineScope(Dispatchers.IO).launch {
            host.awaitGridCacheIdle()
            done.complete(Unit)
        }
        runBlocking { withTimeout(10_000L) { done.await() } }
    }

    private fun awaitActiveGridCacheKey(host: ViewerHost, expectedScope: String) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.activeGridCacheKey.first { it == expectedScope }
            }
        }
        awaitGridCacheIdleBlocking(host)
    }

    @Test
    fun restoreResetAndRollbackGridsNavigationWhileDisconnectedSwitchesCachesAndPreferences() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val agniAvatar = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val osgridAvatar = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val agniGroup = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val osgridGroup = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val agniOutfit = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val osgridOutfit = UUID.fromString("66666666-6666-4666-8666-666666666666")

        prefs.rememberedName = "Backup Tester"
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)

        // Seed distinct AGNI and OSGRID scoped preferences.
        prefs.saveAvatarOverrides(mapOf(agniAvatar to AvatarRenderOverride.ALWAYS_RENDER), agniScope)
        prefs.saveAvatarOverrides(mapOf(osgridAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), osgridScope)
        val agniContact = Contact(id = agniAvatar.toString(), name = "Agni Friend", savedAt = 1L, updatedAt = 1L)
        val osgridContact = Contact(id = osgridAvatar.toString(), name = "Osgrid Friend", savedAt = 2L, updatedAt = 2L)
        prefs.saveContacts(listOf(agniContact), agniScope)
        prefs.saveContacts(listOf(osgridContact), osgridScope)
        prefs.saveLastSyncedMaturityRating("M", agniScope)
        prefs.saveLastSyncedMaturityRating("A", osgridScope)
        prefs.saveChatTranslationAutoThreadIds(setOf("im:$agniAvatar"), agniScope)
        prefs.saveChatTranslationAutoThreadIds(setOf("im:$osgridAvatar"), osgridScope)
        prefs.saveGroupChatMuteRules(mapOf(agniGroup to PersistedGroupSilence.Indefinite), agniScope)
        prefs.saveGroupChatMuteRules(mapOf(osgridGroup to PersistedGroupSilence.Indefinite), osgridScope)
        prefs.saveRlvaTrustedOwners(setOf(agniAvatar), agniScope)
        prefs.saveRlvaTrustedOwners(setOf(osgridAvatar), osgridScope)
        prefs.saveLovenseTrustedOwners(setOf(agniAvatar), agniScope)
        prefs.saveLovenseTrustedOwners(setOf(osgridAvatar), osgridScope)

        val validSteps = BuiltInRoutines.ALL.first().steps
        val agniRoutine = QuickRoutine(
            id = "custom:agni",
            name = "Agni Routine",
            summary = "Agni summary",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = validSteps,
            isBuiltIn = false,
        )
        val osgridRoutine = QuickRoutine(
            id = "custom:osgrid",
            name = "Osgrid Routine",
            summary = "Osgrid summary",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = validSteps,
            isBuiltIn = false,
        )
        prefs.saveCustomRoutines(listOf(agniRoutine), agniScope)
        prefs.saveCustomRoutines(listOf(osgridRoutine), osgridScope)

        val agniRule = AutomationRule(
            id = "rule:agni",
            name = "Agni Rule",
            routineId = agniRoutine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Ahern",
            enabled = true,
            gridScope = agniScope,
        )
        val osgridRule = AutomationRule(
            id = "rule:osgrid",
            name = "Osgrid Rule",
            routineId = osgridRoutine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Plaza",
            enabled = true,
            gridScope = osgridScope,
        )
        prefs.saveAutomationRules(listOf(agniRule), agniScope)
        prefs.saveAutomationRules(listOf(osgridRule), osgridScope)

        val agniDefaultAccountKey = prefs.canonicalAccountScope(Grid.AGNI.key, "resident")
        val osgridAccountKey = prefs.canonicalAccountScope(Grid.OSGRID.key, "Backup Tester")
        val _ = host.outfitLookbookStore.togglePinned(agniDefaultAccountKey, agniOutfit)
        val _ = host.outfitLookbookStore.togglePinned(osgridAccountKey, osgridOutfit)

        // Export a backup targeting OSGRID.
        prefs.gridKey = Grid.OSGRID.key
        val backupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRIDS_NAVIGATION))
        val parsed = SettingsBackupCodec.decode(backupJson)
        assertTrue("Expected valid backup JSON", parsed is SettingsBackupParseResult.Success)
        val backupDoc = (parsed as SettingsBackupParseResult.Success).document

        // Return to AGNI cleanly before importing.
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)
        val agniRootDir = host.caches.rootDirectory()
        assertEquals(agniScope, host.caches.activeGridKey())

        // 1. Restore GRIDS_NAVIGATION -> OSGRID while disconnected.
        val _ = host.importSettingsBackup(backupDoc, setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitActiveGridCacheKey(host, osgridScope)

        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertNotEquals(agniRootDir, host.caches.rootDirectory())
        assertEquals(mapOf(osgridAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), host.avatarOverrides.value)
        assertEquals(listOf(osgridContact), host.contacts.value)
        assertEquals("A", host.lastSyncedMaturityRating.value)
        assertEquals(setOf("im:$osgridAvatar"), host.chatTranslationAutoThreadIds.value)
        assertTrue("OSGRID group silence must be loaded", osgridGroup in host.groupChatSilence.value.persisted)
        assertEquals(setOf(osgridAvatar), host.rlvaTrustedOwners.value)
        assertEquals(setOf(osgridAvatar), host.lovenseConfig.value.trustedOwners)
        assertEquals(setOf(osgridOutfit), host.pinnedOutfitIds.value)
        assertEquals(listOf(osgridRoutine), host.customRoutinesState.value)
        assertEquals(listOf(osgridRule), host.automationRulesState.value)

        // 2. Reset GRIDS_NAVIGATION -> AGNI while disconnected.
        val resetRollback = host.resetSettingsCategories(setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitActiveGridCacheKey(host, agniScope)

        assertEquals(Grid.AGNI, host.activeGrid.value)
        assertEquals(agniScope, prefs.activeGridCacheKey)
        assertEquals(agniScope, host.activeGridCacheKey.value)
        assertEquals(agniScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertEquals(mapOf(agniAvatar to AvatarRenderOverride.ALWAYS_RENDER), host.avatarOverrides.value)
        assertEquals(listOf(agniContact), host.contacts.value)
        assertEquals(setOf(agniOutfit), host.pinnedOutfitIds.value)
        assertEquals(listOf(agniRoutine), host.customRoutinesState.value)
        assertEquals(listOf(agniRule), host.automationRulesState.value)

        // 3. Roll back the reset -> OSGRID while disconnected.
        host.restoreSettingsRollback(resetRollback)
        awaitActiveGridCacheKey(host, osgridScope)

        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertEquals(mapOf(osgridAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), host.avatarOverrides.value)
        assertEquals(setOf(osgridOutfit), host.pinnedOutfitIds.value)
        assertEquals(listOf(osgridRoutine), host.customRoutinesState.value)
        assertEquals(listOf(osgridRule), host.automationRulesState.value)
    }

    @Test
    fun restoreGridsNavigationWhileConnectedPreservesSessionCacheUntilDisconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        // Export a backup targeting OSGRID.
        prefs.gridKey = Grid.OSGRID.key
        val backupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRIDS_NAVIGATION))
        val backupDoc = (SettingsBackupCodec.decode(backupJson) as SettingsBackupParseResult.Success).document

        // Start cleanly on AGNI and simulate an active connected/working Linden session.
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val agniRootDir = host.caches.rootDirectory()

        setRetainedGrid(host, Grid.AGNI)
        host.loginUi.value = LoginUi.Working

        // Import OSGRID while connected: active session cache namespace must stay on AGNI.
        val _ = host.importSettingsBackup(backupDoc, setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.OSGRID.key, prefs.gridKey)
        assertEquals(Grid.AGNI, host.activeGrid.value)
        assertEquals(agniScope, prefs.activeGridCacheKey)
        assertEquals(agniScope, host.activeGridCacheKey.value)
        assertEquals(agniScope, host.caches.activeGridKey())
        assertEquals(agniRootDir, host.streamingCache.currentRootDir())

        // Once disconnected, caches and activeGrid must switch to the restored OSGRID namespace.
        host.logout()
        awaitActiveGridCacheKey(host, osgridScope)

        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
    }

    @Test
    fun restoreGridsNavigationWhileInLocalWorldPreservesWorldCacheUntilLeaveWorld() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        prefs.gridKey = Grid.KITELY.key
        val backupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRIDS_NAVIGATION))
        val backupDoc = (SettingsBackupCodec.decode(backupJson) as SettingsBackupParseResult.Success).document

        val worldScope = GridCacheKey.fromGrid(Grid.MY_WORLD)
        val kitelyScope = GridCacheKey.fromGrid(Grid.KITELY)
        host.enterWorld(Grid.MY_WORLD, displayName = "World Traveller")
        awaitActiveGridCacheKey(host, worldScope)
        assertEquals(worldScope, host.caches.activeGridKey())

        // Restoring GRIDS_NAVIGATION while in a local world must keep the world cache active.
        val _ = host.importSettingsBackup(backupDoc, setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.MY_WORLD, host.activeGrid.value)
        assertEquals(worldScope, prefs.activeGridCacheKey)
        assertEquals(worldScope, host.caches.activeGridKey())

        // Leaving the local world switches caches to the restored grid.
        host.leaveWorld()
        awaitActiveGridCacheKey(host, kitelyScope)

        assertEquals(Grid.KITELY, host.activeGrid.value)
        assertEquals(kitelyScope, prefs.activeGridCacheKey)
        assertEquals(kitelyScope, host.activeGridCacheKey.value)
        assertEquals(kitelyScope, host.caches.activeGridKey())
    }

    @Test
    fun switchToSavedAccountWithoutAutoLoginSwitchesGridCacheAndPreferences() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        val kitelyScope = GridCacheKey.fromGrid(Grid.KITELY)
        val kitelyFriendId = UUID.fromString("77777777-7777-4777-8777-777777777777")
        val kitelyContact = Contact(id = kitelyFriendId.toString(), name = "Kitely Alt Friend", savedAt = 1L, updatedAt = 1L)
        prefs.saveContacts(listOf(kitelyContact), kitelyScope)
        prefs.saveAvatarOverrides(mapOf(kitelyFriendId to AvatarRenderOverride.ALWAYS_RENDER), kitelyScope)

        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)
        assertEquals(GridCacheKey.fromGrid(Grid.AGNI), host.caches.activeGridKey())

        // Saved alt on KITELY with no saved password and unaccepted ToS (auto-login skipped).
        val altProfile = SavedAccountProfile(
            gridKey = Grid.KITELY.key,
            gridLabel = Grid.KITELY.label,
            residentName = "NoPass Alt",
            startLocation = "home",
        )
        host.switchToSavedAccount(altProfile)
        awaitActiveGridCacheKey(host, kitelyScope)

        assertEquals(Grid.KITELY, host.activeGrid.value)
        assertEquals(kitelyScope, prefs.activeGridCacheKey)
        assertEquals(kitelyScope, host.activeGridCacheKey.value)
        assertEquals(kitelyScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertEquals(listOf(kitelyContact), host.contacts.value)
        assertEquals(mapOf(kitelyFriendId to AvatarRenderOverride.ALWAYS_RENDER), host.avatarOverrides.value)
    }

    @Test
    fun onDisconnectedTeleportAddCustomGridAndSelectActiveGridSynchronizeCaches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prefs = host.prefs

        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)

        // 1. Disconnected SLURL routing -> OSGRID.
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val handled = host.uriRouter.route("hop://login.osgrid.org/Plaza/128/128/25")
        awaitActiveGridCacheKey(host, osgridScope)
        assertTrue("SLURL route must be handled", handled)
        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())

        // 2. addCustomGrid -> custom grid cache namespace.
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = """
                <gridinfo>
                    <gridname>Isolated Custom Grid</gridname>
                    <login>http://127.0.0.1:${server.address.port}/</login>
                </gridinfo>
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val added = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        "http://127.0.0.1:${server.address.port}/",
                        customLabel = "Isolated Custom Grid",
                    )
                }
            }
            val customScope = GridCacheKey.fromGrid(added)
            awaitActiveGridCacheKey(host, customScope)
            assertEquals(added, host.activeGrid.value)
            assertEquals(customScope, prefs.activeGridCacheKey)
            assertEquals(customScope, host.activeGridCacheKey.value)
            assertEquals(customScope, host.caches.activeGridKey())
            assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        } finally {
            server.stop(0)
        }

        // 3. LoginScreen grid selector path (selectActiveGrid) -> KITELY.
        val kitelyScope = GridCacheKey.fromGrid(Grid.KITELY)
        host.selectActiveGrid(Grid.KITELY.key)
        awaitActiveGridCacheKey(host, kitelyScope)
        assertEquals(Grid.KITELY, host.activeGrid.value)
        assertEquals(kitelyScope, prefs.activeGridCacheKey)
        assertEquals(kitelyScope, host.activeGridCacheKey.value)
        assertEquals(kitelyScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
    }
}
