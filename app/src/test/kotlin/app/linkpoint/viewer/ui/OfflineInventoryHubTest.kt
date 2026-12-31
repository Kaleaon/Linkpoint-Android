package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CachedNotecardIndexEntry
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class OfflineInventoryHubTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
    }

    private fun buildNotecardBytes(body: String): ByteArray = (
        "Linden text version 2\n{\nLLEmbeddedItems version 1\n{\ncount 0\n}\n" +
            "Text length ${body.toByteArray(Charsets.UTF_8).size}\n$body}\n"
        ).toByteArray(Charsets.UTF_8)

    @Test
    fun inventoryTabSearchesCachedItemsOpensCachedNotecardAndHandlesUncachedNotice() {
        val aliceProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Aria Vance")
        val bobProfile = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Aria Alt")
        val _ = host.prefs.upsertSavedAccount(aliceProfile)
        val _ = host.prefs.upsertSavedAccount(bobProfile)
        host.savedAccounts.value = listOf(aliceProfile, bobProfile)

        val aliceScope = host.prefs.canonicalAccountScope(aliceProfile.gridKey, aliceProfile.residentName)
        val bobScope = host.prefs.canonicalAccountScope(bobProfile.gridKey, bobProfile.residentName)

        val rootId = UUID.randomUUID()
        val eventsFolderId = UUID.randomUUID()
        val cachedNotecardItemId = UUID.randomUUID()
        val cachedNotecardAssetId = UUID.randomUUID()
        val uncachedNotecardItemId = UUID.randomUUID()
        val uncachedNotecardAssetId = UUID.randomUUID()

        val aliceInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                eventsFolderId to InventoryFolder(eventsFolderId, rootId, "Events", -1, 1),
            ),
            items = mapOf(
                eventsFolderId to listOf(
                    InventoryItem(
                        id = cachedNotecardItemId,
                        parentId = eventsFolderId,
                        name = "Welcome Pack Rules",
                        assetType = 7,
                        invType = 7,
                        description = "Caledon gallery opening",
                        assetId = cachedNotecardAssetId,
                    ),
                    InventoryItem(
                        id = uncachedNotecardItemId,
                        parentId = eventsFolderId,
                        name = "Shop Landmark List",
                        assetType = 7,
                        invType = 7,
                        description = "Uncached shopping guide",
                        assetId = uncachedNotecardAssetId,
                    ),
                ),
            ),
            loaded = setOf(rootId, eventsFolderId),
        )
        assertTrue(host.offlineInventorySnapshotStore.saveSnapshot(aliceScope, aliceInventory, savedAtMs = 1_700_000_000_000L))

        val notecardText = "Welcome to Caledon! Teleport here: secondlife://Caledon/128/128/24"
        host.caches.meshesAssets.put("notecard_$cachedNotecardAssetId", buildNotecardBytes(notecardText))
        assertTrue(
            host.offlineInventorySnapshotStore.recordCachedNotecard(
                aliceScope,
                CachedNotecardIndexEntry(
                    itemId = cachedNotecardItemId.toString(),
                    assetId = cachedNotecardAssetId.toString(),
                    title = "Welcome Pack Rules",
                    folderPath = "Events",
                    lastReadAtMs = 1_700_000_000_000L,
                ),
            ),
        )

        // Seed distinct inventory for Bob to verify account isolation.
        val bobRootId = UUID.randomUUID()
        val bobItemId = UUID.randomUUID()
        val bobInventory = InventoryState(
            rootId = bobRootId,
            folders = mapOf(bobRootId to InventoryFolder(bobRootId, null, "My Inventory", 8, 1)),
            items = mapOf(
                bobRootId to listOf(
                    InventoryItem(
                        id = bobItemId,
                        parentId = bobRootId,
                        name = "Bob Private Blueprint",
                        assetType = 6,
                        invType = 6,
                        description = "Secret build",
                        assetId = UUID.randomUUID(),
                    ),
                ),
            ),
            loaded = setOf(bobRootId),
        )
        assertTrue(host.offlineInventorySnapshotStore.saveSnapshot(bobScope, bobInventory, savedAtMs = 1_700_000_001_000L))

        var teleportedDest: OfflineLandmarkItem? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("dark")) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = aliceProfile.gridKey,
                    currentResidentName = aliceProfile.residentName,
                    onConnectAndTeleport = { _, item -> teleportedDest = item },
                    initialTab = OfflineHubTab.INVENTORY,
                )
            }
        }

        // Wait for snapshot freshness and folder row to appear.
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_hub_inventory_freshness").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("offline_hub_inventory_folder_$eventsFolderId").assertIsDisplayed()

        // Filter by Notecards and verify both cached & uncached items appear, and Bob's item does NOT.
        composeRule.onNodeWithTag("offline_hub_inventory_filter_notecards").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_hub_inventory_item_$cachedNotecardItemId").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("offline_hub_inventory_notecard_cached_$cachedNotecardItemId", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("offline_hub_inventory_notecard_metadata_only_$uncachedNotecardItemId", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("Bob Private Blueprint", substring = true).fetchSemanticsNodes().isEmpty(),
        )

        // Tapping uncached notecard displays clear metadata-only notice without crashing.
        composeRule.onNodeWithTag("offline_hub_inventory_item_$uncachedNotecardItemId").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_hub_inventory_status").fetchSemanticsNodes().isNotEmpty()
        }

        // Tapping cached notecard opens read-only reader sheet with body text and SLURL.
        composeRule.onNodeWithTag("offline_hub_inventory_item_$cachedNotecardItemId").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_notecard_reader_body").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Welcome to Caledon!", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("offline_notecard_slurl_card_0").assertIsDisplayed()

        // Queue teleport from extracted SLURL.
        composeRule.onNodeWithTag("offline_notecard_slurl_teleport_0").performClick()
        composeRule.waitForIdle()
        assertNotNull(teleportedDest)
        assertEquals("Caledon", teleportedDest!!.regionName)

        // Re-open cached notecard and save as outbox draft.
        composeRule.onNodeWithTag("offline_hub_inventory_item_$cachedNotecardItemId").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_notecard_reader_save_draft").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("offline_notecard_reader_save_draft").performClick()
        composeRule.waitUntil(5_000L) {
            host.offlineOutboxStore.loadItems(aliceScope).any { it.payload is OfflineOutboxPayload.OfflineNotecardDraft }
        }
        val queuedDraft = host.offlineOutboxStore.loadItems(aliceScope)
            .mapNotNull { it.payload as? OfflineOutboxPayload.OfflineNotecardDraft }
            .firstOrNull()
        assertNotNull(queuedDraft)
        assertEquals("Welcome Pack Rules", queuedDraft!!.title)
        assertEquals(notecardText, queuedDraft.bodyText)

        // Search by partial name.
        composeRule.onNodeWithTag("offline_hub_inventory_search_input").performTextInput("Welcome")
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_hub_inventory_item_$uncachedNotecardItemId").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("offline_hub_inventory_item_$cachedNotecardItemId").assertIsDisplayed()

        // Switch to Bob's account and verify isolation.
        composeRule.onNodeWithTag("offline_hub_account_${bobProfile.gridKey}_${bobProfile.residentName}").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_hub_inventory_item_$bobItemId").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            composeRule.onAllNodesWithText("Welcome Pack Rules", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun removeSavedAccountPurgesInventorySnapshotAndNotecardIndex() {
        val profile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Purge Test Resident")
        val _ = host.prefs.upsertSavedAccount(profile)
        val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)

        val rootId = UUID.randomUUID()
        assertTrue(
            host.offlineInventorySnapshotStore.saveSnapshot(
                scope,
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                ),
            ),
        )
        assertTrue(
            host.offlineInventorySnapshotStore.recordCachedNotecard(
                scope,
                CachedNotecardIndexEntry(
                    itemId = UUID.randomUUID().toString(),
                    assetId = UUID.randomUUID().toString(),
                    title = "Old Note",
                    folderPath = "Notecards",
                    lastReadAtMs = 1_000L,
                ),
            ),
        )
        assertNotNull(host.offlineInventorySnapshotStore.loadSnapshot(scope))
        assertEquals(1, host.offlineInventorySnapshotStore.loadCachedNotecards(scope).size)

        host.removeSavedAccount(profile)
        runBlocking { host.awaitGridCacheIdle() }

        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(scope))
        assertTrue(host.offlineInventorySnapshotStore.loadCachedNotecards(scope).isEmpty())
    }

    @Test
    fun editedNotecardRendersWithoutDuplicateKeyCrashAndPreservesHypergridHopLink() {
        val profile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Hypergrid Reader")
        val _ = host.prefs.upsertSavedAccount(profile)
        host.savedAccounts.value = listOf(profile)
        val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)

        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val sharedItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val newAssetId = UUID.randomUUID()

        val inventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, "Notecards", 7, 1),
            ),
            items = mapOf(
                folderId to listOf(
                    InventoryItem(
                        id = sharedItemId,
                        parentId = folderId,
                        name = "Hypergrid Directory",
                        assetType = 7,
                        invType = 7,
                        description = "Cross-grid destinations",
                        assetId = newAssetId,
                    ),
                ),
            ),
            loaded = setOf(rootId, folderId),
        )
        assertTrue(host.offlineInventorySnapshotStore.saveSnapshot(scope, inventory, savedAtMs = 1_700_000_000_000L))

        val bodyText = "Visit OSGrid Plaza: hop://hg.osgrid.org:80/Wright%20Plaza/128/128/25"
        host.caches.meshesAssets.put("notecard_$oldAssetId", buildNotecardBytes("Old version"))
        host.caches.meshesAssets.put("notecard_$newAssetId", buildNotecardBytes(bodyText))

        // Record stale older assetId first (simulating an edited notecard where cache index still had old asset).
        assertTrue(
            host.offlineInventorySnapshotStore.recordCachedNotecard(
                scope,
                CachedNotecardIndexEntry(
                    itemId = sharedItemId.toString(),
                    assetId = oldAssetId.toString(),
                    title = "Hypergrid Directory",
                    folderPath = "Notecards",
                    lastReadAtMs = 1_700_000_000_000L,
                ),
            ),
        )

        var teleportedDest: OfflineLandmarkItem? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("dark")) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = profile.gridKey,
                    currentResidentName = profile.residentName,
                    onConnectAndTeleport = { _, item -> teleportedDest = item },
                    initialTab = OfflineHubTab.INVENTORY,
                )
            }
        }

        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_hub_inventory_freshness").fetchSemanticsNodes().isNotEmpty()
        }

        // Switching to Notecards filter must not crash with duplicate LazyColumn keys and must show 1 row.
        composeRule.onNodeWithTag("offline_hub_inventory_filter_notecards").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_hub_inventory_item_$sharedItemId").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            1,
            composeRule.onAllNodesWithTag("offline_hub_inventory_item_$sharedItemId").fetchSemanticsNodes().size,
        )

        // Opening the notecard shows the hop:// link and passes gridHost on Connect & Teleport.
        composeRule.onNodeWithTag("offline_hub_inventory_item_$sharedItemId").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("offline_notecard_slurl_card_0").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            composeRule.onAllNodesWithText("hop://hg.osgrid.org:80/Wright%20Plaza/128/128/25", substring = true)
                .fetchSemanticsNodes()
                .size >= 2,
        )

        composeRule.onNodeWithTag("offline_notecard_slurl_teleport_0").performClick()
        composeRule.waitForIdle()
        val resolvedTeleport = teleportedDest
        assertNotNull(resolvedTeleport)
        assertEquals("Wright Plaza", resolvedTeleport!!.regionName)
        assertEquals("hg.osgrid.org:80", resolvedTeleport.destination.gridHost)
        assertEquals("hop://hg.osgrid.org:80/Wright%20Plaza/128/128/25", resolvedTeleport.slurl)
    }

    @Test
    fun pendingAsyncWritesDoNotRecreateRemovedAccountData() {
        val profile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Async Race Resident")
        val _ = host.prefs.upsertSavedAccount(profile)
        val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)

        val rootId = UUID.randomUUID()
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
            loaded = setOf(rootId),
        )
        val snapJob = host.persistInventorySnapshotAsync(state, accountScope = scope)
        val ncJob = host.recordCachedNotecardAsync(UUID.randomUUID(), accountScope = scope)

        host.removeSavedAccount(profile)

        runBlocking {
            snapJob?.join()
            ncJob?.join()
            host.awaitGridCacheIdle()
        }

        assertFalse(host.offlineInventorySnapshotStore.hasOfflineData(scope))
        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(scope))
        assertTrue(host.offlineInventorySnapshotStore.loadCachedNotecards(scope).isEmpty())
    }
}
