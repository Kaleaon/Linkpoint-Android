package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral Robolectric tests verifying centralized active-grid selection and cache/preference
 * isolation across settings backup/reset/rollback, saved-account switching without auto-login,
 * disconnected SLURL routing, custom grid creation, LoginScreen selection, and active-session
 * cache preservation until disconnect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostGridCacheSyncRobolectricTest {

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

    private fun awaitGridCacheKey(host: ViewerHost, expectedKey: String) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.activeGridCacheKey.first { it == expectedKey }
            }
        }
        awaitGridCacheIdleBlocking(host)
    }

    @Test
    fun disconnectedBackupRestoreResetAndRollbackSynchronizeGridCachesAndAllScopedPrefs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)

        val agniAvatar = UUID.fromString("11111111-0000-0000-0000-000000000001")
        val osgridAvatar = UUID.fromString("22222222-0000-0000-0000-000000000002")
        val agniGroup = UUID.fromString("33333333-0000-0000-0000-000000000003")
        val osgridGroup = UUID.fromString("44444444-0000-0000-0000-000000000004")
        val agniOutfit = UUID.fromString("55555555-0000-0000-0000-000000000005")
        val osgridOutfit = UUID.fromString("66666666-0000-0000-0000-000000000006")

        val agniContact = Contact(id = agniAvatar.toString(), name = "Agni Friend", note = "", savedAt = 1L, updatedAt = 1L)
        val osgridContact = Contact(id = osgridAvatar.toString(), name = "OSgrid Friend", note = "", savedAt = 2L, updatedAt = 2L)
        val agniRoutine = QuickRoutine(
            id = "routine_agni",
            name = "Agni Routine",
            summary = "Agni summary",
            icon = QuickRoutineIcon.SHIELD,
            steps = listOf(QuickRoutineStep(label = "Step", toolName = "stop_movement")),
            isBuiltIn = false,
        )
        val osgridRoutine = QuickRoutine(
            id = "routine_osgrid",
            name = "OSgrid Routine",
            summary = "OSgrid summary",
            icon = QuickRoutineIcon.SHIELD,
            steps = listOf(QuickRoutineStep(label = "Step", toolName = "stop_movement")),
            isBuiltIn = false,
        )
        val agniRule = AutomationRule(
            id = "rule_agni",
            name = "Agni Rule",
            routineId = agniRoutine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Ahern",
            gridScope = agniScope,
        )
        val osgridRule = AutomationRule(
            id = "rule_osgrid",
            name = "OSgrid Rule",
            routineId = osgridRoutine.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Wright Plaza",
            gridScope = osgridScope,
        )

        // Populate OSgrid state and export a settings backup while on OSgrid.
        host.selectActiveGrid(Grid.OSGRID.key)
        awaitGridCacheIdleBlocking(host)
        host.prefs.rememberedName = "OSgrid Resident"
        val osgridAccountScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "OSgrid Resident")
        host.prefs.saveAvatarOverrides(mapOf(osgridAvatar to AvatarRenderOverride.ALWAYS_RENDER), osgridScope)
        host.prefs.saveContacts(listOf(osgridContact), osgridScope)
        host.prefs.saveLastSyncedMaturityRating("A", osgridScope)
        host.prefs.saveChatTranslationAutoThreadIds(setOf("im:$osgridAvatar"), osgridScope)
        host.prefs.saveGroupChatMuteRules(
            mapOf(osgridGroup to PersistedGroupSilence.Indefinite),
            osgridScope,
        )
        host.prefs.saveRlvaTrustedOwners(setOf(osgridAvatar), osgridScope)
        host.prefs.saveLovenseTrustedOwners(setOf(osgridAvatar), osgridScope)
        host.prefs.savePinnedOutfitIds(osgridAccountScope, setOf(osgridOutfit))
        host.prefs.saveCustomRoutines(listOf(osgridRoutine), osgridScope)
        host.prefs.saveAutomationRules(listOf(osgridRule), osgridScope)

        val backupJson = host.exportSettingsBackupJson(
            setOf(SettingsCategory.GRIDS_NAVIGATION, SettingsCategory.GRAPHICS_PHOTOTOOLS, SettingsCategory.SOCIAL_AO),
        )
        val parsed = SettingsBackupCodec.decode(backupJson)
        assertTrue("Expected valid backup parse, got $parsed", parsed is SettingsBackupParseResult.Success)
        val document = (parsed as SettingsBackupParseResult.Success).document

        // Switch to Agni with distinct Agni preferences.
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)
        host.prefs.rememberedName = "Agni Resident"
        val agniAccountScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Agni Resident")
        host.prefs.saveAvatarOverrides(mapOf(agniAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), agniScope)
        host.prefs.saveContacts(listOf(agniContact), agniScope)
        host.prefs.saveLastSyncedMaturityRating("M", agniScope)
        host.prefs.saveChatTranslationAutoThreadIds(setOf("im:$agniAvatar"), agniScope)
        host.prefs.saveGroupChatMuteRules(
            mapOf(agniGroup to PersistedGroupSilence.Indefinite),
            agniScope,
        )
        host.prefs.saveRlvaTrustedOwners(setOf(agniAvatar), agniScope)
        host.prefs.saveLovenseTrustedOwners(setOf(agniAvatar), agniScope)
        host.prefs.savePinnedOutfitIds(agniAccountScope, setOf(agniOutfit))
        host.prefs.saveCustomRoutines(listOf(agniRoutine), agniScope)
        host.prefs.saveAutomationRules(listOf(agniRule), agniScope)
        host.reloadPreferencesFromStore()
        awaitGridCacheIdleBlocking(host)

        assertEquals(agniScope, host.prefs.activeGridCacheKey)
        assertEquals(agniScope, host.activeGridCacheKey.value)
        assertEquals(agniScope, host.caches.activeGridKey())

        // 1. Restore backup switching back to OSgrid while disconnected.
        val importResult = host.importSettingsBackup(
            document = document,
            selectedCategories = setOf(
                SettingsCategory.GRIDS_NAVIGATION,
                SettingsCategory.GRAPHICS_PHOTOTOOLS,
                SettingsCategory.SOCIAL_AO,
            ),
        )
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, host.prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertEquals(mapOf(osgridAvatar to AvatarRenderOverride.ALWAYS_RENDER), host.avatarOverrides.value)
        assertEquals(listOf(osgridContact), host.contacts.value)
        assertEquals("A", host.lastSyncedMaturityRating.value)
        assertEquals(setOf("im:$osgridAvatar"), host.chatTranslationAutoThreadIds.value)
        assertEquals(PersistedGroupSilence.Indefinite, host.groupChatSilence.value.persisted[osgridGroup])
        assertFalse(agniGroup in host.groupChatSilence.value.persisted)
        assertEquals(setOf(osgridAvatar), host.rlvaTrustedOwners.value)
        assertEquals(setOf(osgridAvatar), host.lovenseConfig.value.trustedOwners)
        assertEquals(setOf(osgridOutfit), host.pinnedOutfitIds.value)
        assertEquals(listOf(osgridRoutine), host.customRoutinesState.value)
        assertEquals(listOf(osgridRule), host.automationRulesState.value)

        // 2. Roll back import -> switches caches & scoped prefs back to Agni.
        host.restoreSettingsRollback(importResult.rollbackSnapshot)
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.AGNI, host.activeGrid.value)
        assertEquals(agniScope, host.prefs.activeGridCacheKey)
        assertEquals(agniScope, host.activeGridCacheKey.value)
        assertEquals(agniScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertEquals(mapOf(agniAvatar to AvatarRenderOverride.ALWAYS_JELLYDOLL), host.avatarOverrides.value)
        assertEquals(listOf(agniContact), host.contacts.value)
        assertEquals("M", host.lastSyncedMaturityRating.value)
        assertEquals(setOf("im:$agniAvatar"), host.chatTranslationAutoThreadIds.value)
        assertEquals(PersistedGroupSilence.Indefinite, host.groupChatSilence.value.persisted[agniGroup])
        assertEquals(setOf(agniAvatar), host.rlvaTrustedOwners.value)
        assertEquals(setOf(agniAvatar), host.lovenseConfig.value.trustedOwners)
        assertEquals(setOf(agniOutfit), host.pinnedOutfitIds.value)
        assertEquals(listOf(agniRoutine), host.customRoutinesState.value)
        assertEquals(listOf(agniRule), host.automationRulesState.value)

        // 3. Reset GRIDS_NAVIGATION from OSgrid -> switches back to AGNI defaults.
        val _ = host.importSettingsBackup(document, setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitGridCacheIdleBlocking(host)
        assertEquals(osgridScope, host.caches.activeGridKey())

        val resetRollback = host.resetSettingsCategories(setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.AGNI, host.activeGrid.value)
        assertEquals(agniScope, host.prefs.activeGridCacheKey)
        assertEquals(agniScope, host.activeGridCacheKey.value)
        assertEquals(agniScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())

        // 4. Undo reset -> returns to OSgrid.
        host.restoreSettingsRollback(resetRollback)
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, host.prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
    }

    @Test
    fun connectedSessionPreservesActiveCacheOnGridsRestoreUntilDisconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val kitelyScope = GridCacheKey.fromGrid(Grid.KITELY)

        // Build a backup pointing to Kitely.
        host.selectActiveGrid(Grid.KITELY.key)
        awaitGridCacheIdleBlocking(host)
        val kitelyBackupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRIDS_NAVIGATION))
        val parsed = SettingsBackupCodec.decode(kitelyBackupJson) as SettingsBackupParseResult.Success

        // Simulate an active Linden session on OSgrid.
        host.selectActiveGrid(Grid.OSGRID.key)
        awaitGridCacheIdleBlocking(host)
        setRetainedGrid(host, Grid.OSGRID)
        host.loginUi.value = LoginUi.Working
        val osgridRootBefore = host.caches.rootDirectory()

        // Restoring GRIDS_NAVIGATION while connected must keep caches bound to OSgrid.
        val _ = host.importSettingsBackup(parsed.document, setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.KITELY.key, host.prefs.gridKey)
        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, host.prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
        assertEquals(osgridRootBefore, host.streamingCache.currentRootDir())

        // Once the session disconnects via logout(), caches switch to the restored Kitely grid.
        host.logout()
        awaitGridCacheKey(host, kitelyScope)

        assertEquals(Grid.KITELY, host.activeGrid.value)
        assertEquals(kitelyScope, host.prefs.activeGridCacheKey)
        assertEquals(kitelyScope, host.activeGridCacheKey.value)
        assertEquals(kitelyScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertNotEquals(osgridRootBefore, host.caches.rootDirectory())
    }

    @Test
    fun localWorldSessionPreservesActiveCacheOnGridsRestoreUntilLeaveWorld() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val worldScope = GridCacheKey.fromGrid(Grid.MY_WORLD)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)

        host.selectActiveGrid(Grid.OSGRID.key)
        awaitGridCacheIdleBlocking(host)
        val osgridBackupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRIDS_NAVIGATION))
        val parsed = SettingsBackupCodec.decode(osgridBackupJson) as SettingsBackupParseResult.Success

        host.enterWorld(Grid.MY_WORLD, displayName = "Explorer")
        awaitGridCacheKey(host, worldScope)

        // Restoring GRIDS_NAVIGATION while inside a local world must keep world cache intact.
        val _ = host.importSettingsBackup(parsed.document, setOf(SettingsCategory.GRIDS_NAVIGATION))
        awaitGridCacheIdleBlocking(host)

        assertEquals(Grid.MY_WORLD, host.activeGrid.value)
        assertEquals(worldScope, host.prefs.activeGridCacheKey)
        assertEquals(worldScope, host.caches.activeGridKey())

        // Leaving the world switches caches to the restored OSgrid namespace.
        host.leaveWorld()
        awaitGridCacheKey(host, osgridScope)

        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, host.prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())
    }

    @Test
    fun switchToSavedAccountWithoutAutoLoginSwitchesDiskCachesAndGridScopedPrefs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val kitelyScope = GridCacheKey.fromGrid(Grid.KITELY)
        val kitelyContact = Contact(
            id = "77777777-0000-0000-0000-000000000007",
            name = "Kitely Alt Friend",
            note = "",
            savedAt = 10L,
            updatedAt = 10L,
        )
        host.prefs.saveContacts(listOf(kitelyContact), kitelyScope)
        host.prefs.saveLastSyncedMaturityRating("M", kitelyScope)

        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)
        assertEquals(GridCacheKey.fromGrid(Grid.AGNI), host.caches.activeGridKey())

        val profile = SavedAccountProfile(
            gridKey = Grid.KITELY.key,
            gridLabel = Grid.KITELY.label,
            residentName = "NoPass Alt",
            startLocation = "home",
        )
        // Ensure no saved password exists so auto-login is skipped.
        host.prefs.clearSavedPassword(Grid.KITELY.key, "NoPass Alt")
        host.switchToSavedAccount(profile)
        awaitGridCacheKey(host, kitelyScope)

        assertEquals(Grid.KITELY, host.activeGrid.value)
        assertEquals(Grid.KITELY.key, host.prefs.gridKey)
        assertEquals(kitelyScope, host.prefs.activeGridCacheKey)
        assertEquals(kitelyScope, host.activeGridCacheKey.value)
        assertEquals(kitelyScope, host.caches.activeGridKey())
        assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        assertEquals(listOf(kitelyContact), host.contacts.value)
        assertEquals("M", host.lastSyncedMaturityRating.value)
    }

    @Test
    fun disconnectedTeleportAddCustomGridAndSelectActiveGridSynchronizeCaches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val kitelyScope = GridCacheKey.fromGrid(Grid.KITELY)

        // 1. Disconnected SLURL routing synchronizes caches & prefs.
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)
        val handled = host.uriRouter.route("hop://login.osgrid.org/Plaza/128/128/25")
        assertTrue("SLURL route should be handled", handled)
        awaitGridCacheKey(host, osgridScope)

        assertEquals(Grid.OSGRID, host.activeGrid.value)
        assertEquals(osgridScope, host.prefs.activeGridCacheKey)
        assertEquals(osgridScope, host.activeGridCacheKey.value)
        assertEquals(osgridScope, host.caches.activeGridKey())

        // 2. Direct selectActiveGrid (used by LoginScreen) synchronizes caches & is idempotent.
        host.selectActiveGrid(Grid.KITELY.key)
        awaitGridCacheKey(host, kitelyScope)
        assertEquals(Grid.KITELY, host.activeGrid.value)
        assertEquals(kitelyScope, host.prefs.activeGridCacheKey)
        assertEquals(kitelyScope, host.activeGridCacheKey.value)
        assertEquals(kitelyScope, host.caches.activeGridKey())

        val rootBeforeRepeat = host.caches.rootDirectory()
        host.selectActiveGrid(Grid.KITELY.key)
        awaitGridCacheIdleBlocking(host)
        assertEquals(rootBeforeRepeat, host.caches.rootDirectory())
        assertEquals(kitelyScope, host.caches.activeGridKey())

        // 3. addCustomGrid synchronizes caches to the new custom grid.
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = """
                <gridinfo>
                    <gridname>Custom Sync Grid</gridname>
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
                    host.addCustomGrid("http://127.0.0.1:${server.address.port}/", customLabel = "Custom Sync Grid")
                }
            }
            val addedScope = GridCacheKey.fromGrid(added)
            awaitGridCacheKey(host, addedScope)

            assertEquals(added, host.activeGrid.value)
            assertEquals(addedScope, host.prefs.activeGridCacheKey)
            assertEquals(addedScope, host.activeGridCacheKey.value)
            assertEquals(addedScope, host.caches.activeGridKey())
            assertEquals(host.caches.rootDirectory(), host.streamingCache.currentRootDir())
        } finally {
            server.stop(0)
        }
    }
}
