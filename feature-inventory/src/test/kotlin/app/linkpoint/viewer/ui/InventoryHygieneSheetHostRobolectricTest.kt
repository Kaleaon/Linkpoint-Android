package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.feature.inventory.TestFeatureInventoryApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class InventoryHygieneSheetHostRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000110")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000111")
    private val receivedId = UUID.fromString("00000000-0000-4000-8000-000000000112")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000113")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000114")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000115")

    private fun baseFolders(): LinkedHashMap<UUID, InventoryFolder> = linkedMapOf(
        rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
        libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
        clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
        objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
        receivedId to InventoryFolder(receivedId, rootId, "Received Items", typeDefault = 52, version = 1),
        myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", typeDefault = 48, version = 1),
        cofId to InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
        trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
    )

    private fun item(
        id: UUID = UUID.randomUUID(),
        parentId: UUID,
        name: String,
        assetType: Int = 6,
        assetId: UUID? = UUID.randomUUID(),
        canCopy: Boolean = true,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = assetType,
        description = "",
        assetId = assetId,
        ownerMask = if (canCopy) InventoryItem.PERM_ALL else (InventoryItem.PERM_ALL and InventoryItem.PERM_COPY.inv()),
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("cccc0000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    private fun attachTestCircuit(session: ViewerSession): Pair<CoroutineScope, Circuit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionSelfId(session, UUID.randomUUID())
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.randomUUID())
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, null)
        circuit.close()
        scope.cancel()
    }

    @Test
    fun lookbookFullHygieneFolderBloatJumpClosesLookbookAndHighlightsFolderInInventory() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        host.reduceMotionEnabled.value = true
        host.pendingInventoryReveal.value = null
        host.pendingTabNavigation.value = null

        val folders = baseFolders()
        val megaFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301")
        folders[megaFolderId] = InventoryFolder(megaFolderId, objectsId, "Mega Props", typeDefault = -1, version = 1)
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                megaFolderId to listOf(
                    item(parentId = megaFolderId, name = "Prop 1"),
                    item(parentId = megaFolderId, name = "Prop 2"),
                ),
            ),
            loaded = folders.keys.toSet(),
        )
        setSessionFlow(host.session, "_inventory", state)
        setSessionFlow(
            host.session,
            "_inventoryCrawlProgress",
            InventoryCrawlProgress(isCrawling = false, loadedFolders = folders.size, totalFolders = folders.size),
        )

        var lookbookClosed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutfitLookbookSheet(
                    host = host,
                    onClose = { lookbookClosed = true },
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Open Wardrobe Hygiene Drawer -> Full Inventory Hygiene.
        val _ = composeRule.onNodeWithTag("outfit_lookbook_hygiene_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_full_inventory_btn").performClick()
        composeRule.waitForIdle()

        // Switch to Folder Bloat tab and tap the bloated folder row.
        val _ = composeRule.onNodeWithTag("inventory_hygiene_tab_bloat").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("inventory_hygiene_bloat_row_$megaFolderId").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("inventory_hygiene_bloat_row_$megaFolderId").performClick()
        composeRule.waitForIdle()

        assertTrue(lookbookClosed)
        assertEquals("INVENTORY", host.pendingTabNavigation.value?.second)
        val pending = host.pendingInventoryReveal.value
        assertNotNull(pending)
        assertEquals(megaFolderId, pending?.itemId)
        assertTrue(pending?.isFolder == true)
        assertFalse(pending?.followLinks == true)

        // Verify InventoryScreen consumes the pending folder reveal and highlights Mega Props.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    InventoryScreen(host = host)
                    SnackbarHost(hostState = snack)
                }
            }
        }
        composeRule.waitForIdle()

        assertNull(host.pendingInventoryReveal.value)
        val _ = composeRule.onNode(hasTestTag("inventory_highlighted_row") and hasText("Mega Props")).assertIsDisplayed()
    }

    @Test
    fun lookbookFullHygieneBrokenLinkJumpHighlightsBrokenLinkItemInParentFolder() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        host.reduceMotionEnabled.value = true
        host.pendingInventoryReveal.value = null
        host.pendingTabNavigation.value = null

        val folders = baseFolders()
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000401")
        folders[outfitId] = InventoryFolder(outfitId, myOutfitsId, "Broken Look", typeDefault = 47, version = 1)
        val brokenLink = item(
            id = UUID.fromString("00000000-0000-4000-8000-000000000402"),
            parentId = outfitId,
            name = "Missing Boots Link",
            assetType = InventoryLinkScanner.ASSET_LINK,
            assetId = UUID.fromString("00000000-0000-4000-8000-000000000499"),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(outfitId to listOf(brokenLink)),
            loaded = folders.keys.toSet(),
        )
        setSessionFlow(host.session, "_inventory", state)
        setSessionFlow(
            host.session,
            "_inventoryCrawlProgress",
            InventoryCrawlProgress(isCrawling = false, loadedFolders = folders.size, totalFolders = folders.size),
        )

        var lookbookClosed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutfitLookbookSheet(
                    host = host,
                    onClose = { lookbookClosed = true },
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("outfit_lookbook_hygiene_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_full_inventory_btn").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_hygiene_tab_broken").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("inventory_hygiene_broken_jump_${brokenLink.id}").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("inventory_hygiene_broken_jump_${brokenLink.id}").performClick()
        composeRule.waitForIdle()

        assertTrue(lookbookClosed)
        assertEquals("INVENTORY", host.pendingTabNavigation.value?.second)
        val pending = host.pendingInventoryReveal.value
        assertNotNull(pending)
        assertEquals(brokenLink.id, pending?.itemId)
        assertFalse(pending?.isFolder == true)
        assertFalse(pending?.followLinks == true)

        // Verify InventoryScreen opens the parent folder and highlights the broken link item without a broken-target error.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    InventoryScreen(host = host)
                    SnackbarHost(hostState = snack)
                }
            }
        }
        composeRule.waitForIdle()

        assertNull(host.pendingInventoryReveal.value)
        val _ = composeRule.onNode(hasTestTag("inventory_highlighted_row") and hasText("Missing Boots Link")).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.inventory_find_original_broken)).assertDoesNotExist()
    }

    @Test
    fun lookbookFullHygieneBulkTrashRecordsUndoPrunesClipboardAndRestoresOnUndo() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        host.inventoryUndoCoordinator.clear()
        val (circuitScope, circuit) = attachTestCircuit(host.session)

        val folders = baseFolders()
        val jacketsId = UUID.fromString("00000000-0000-4000-8000-000000000501")
        folders[jacketsId] = InventoryFolder(jacketsId, clothingId, "Jackets", typeDefault = -1, version = 1)
        val sharedAsset = UUID.fromString("00000000-0000-4000-8000-000000000599")
        val keepJacket = item(
            id = UUID.fromString("00000000-0000-4000-8000-000000000502"),
            parentId = jacketsId,
            name = "Cyber Jacket",
            assetId = sharedAsset,
        )
        val surplusJacket = item(
            id = UUID.fromString("00000000-0000-4000-8000-000000000503"),
            parentId = receivedId,
            name = "Cyber Jacket",
            assetId = sharedAsset,
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                jacketsId to listOf(keepJacket),
                receivedId to listOf(surplusJacket),
            ),
            loaded = folders.keys.toSet(),
        )
        setSessionFlow(host.session, "_inventory", state)
        setSessionFlow(
            host.session,
            "_inventoryCrawlProgress",
            InventoryCrawlProgress(isCrawling = false, loadedFolders = folders.size, totalFolders = folders.size),
        )
        host.inventoryClipboard.value = listOf(
            InventoryClipboardItem.from(keepJacket),
            InventoryClipboardItem.from(surplusJacket),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = host,
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }
            composeRule.waitForIdle()

            // Open Wardrobe Hygiene -> Full Inventory Hygiene -> Trash duplicates.
            val _ = composeRule.onNodeWithTag("outfit_lookbook_hygiene_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("wardrobe_hygiene_full_inventory_btn").performClick()
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
            composeRule.waitForIdle()

            // Wait for bulk trash to finish, record undo, and prune clipboard.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.inventory.value.findItem(surplusJacket.id)?.parentId == trashId &&
                    host.inventoryUndoCoordinator.state.value.peekUndo is InventoryUndoCommand.Trash
            }

            val recorded = host.inventoryUndoCoordinator.state.value.peekUndo as InventoryUndoCommand.Trash
            assertEquals(listOf(surplusJacket.id), recorded.entries.map { it.id })
            assertEquals(listOf(keepJacket.id), host.inventoryClipboard.value.map { it.itemId })

            // Dismiss hygiene sheet and verify Lookbook status banner + Undo button.
            val _ = composeRule.onNodeWithTag("inventory_hygiene_close").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_lookbook_status_banner")
                .assertIsDisplayed()
                .assertTextContains(app.getString(FeatureInventoryR.string.inventory_bulk_past_trashed), substring = true)
            val _ = composeRule.onNodeWithTag("outfit_lookbook_hygiene_undo")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.inventory.value.findItem(surplusJacket.id)?.parentId == receivedId
            }
            assertEquals(receivedId, host.session.inventory.value.findItem(surplusJacket.id)?.parentId)
            assertFalse(host.inventoryUndoCoordinator.state.value.canUndo)
        } finally {
            host.inventoryClipboard.value = emptyList()
            host.inventoryUndoCoordinator.clear()
            detachTestCircuit(host.session, circuitScope, circuit)
        }
    }

    @Test
    fun hygieneSheetHostBlocksJumpNavigationWhenRlvaLockedOrZeroUuid() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "showinv=n")

        val folders = baseFolders()
        val megaFolderId = UUID.fromString("00000000-0000-4000-8000-000000000601")
        folders[megaFolderId] = InventoryFolder(megaFolderId, objectsId, "Locked Props", typeDefault = -1, version = 1)
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                megaFolderId to listOf(
                    item(parentId = megaFolderId, name = "Locked Item 1"),
                    item(parentId = megaFolderId, name = "Locked Item 2"),
                ),
            ),
            loaded = folders.keys.toSet(),
        )

        var jumpedFolder: UUID? = null
        var dismissed = false
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryHygieneSheetHost(
                        visible = true,
                        host = host,
                        inv = state,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false, loadedFolders = folders.size, totalFolders = folders.size),
                        isConnected = true,
                        isMutationBusy = false,
                        onJumpToFolder = { jumpedFolder = it.id },
                        onJumpToItem = {},
                        onDismiss = { dismissed = true },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_hygiene_tab_bloat").performClick()
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("inventory_hygiene_bloat_row_$megaFolderId").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("inventory_hygiene_bloat_row_$megaFolderId").performClick()
            composeRule.waitForIdle()

            assertTrue(dismissed)
            assertNull("RLVA inventory lock must prevent jump navigation", jumpedFolder)

            // Unlock RLVA and verify ZERO_UUID folder target is also ignored.
            host.setRlvaEnabled(false)
            val zeroFolder = InventoryFolder(Messages.NULL_UUID, objectsId, "Zero Folder", typeDefault = -1, version = 1)
            val zeroFolders = baseFolders().apply { this[Messages.NULL_UUID] = zeroFolder }
            val zeroState = InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = zeroFolders,
                items = mapOf(
                    Messages.NULL_UUID to listOf(
                        item(parentId = Messages.NULL_UUID, name = "Zero Item 1"),
                        item(parentId = Messages.NULL_UUID, name = "Zero Item 2"),
                    ),
                ),
                loaded = zeroFolders.keys.toSet(),
            )
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryHygieneSheetHost(
                        visible = true,
                        host = host,
                        inv = zeroState,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false, loadedFolders = zeroFolders.size, totalFolders = zeroFolders.size),
                        isConnected = true,
                        isMutationBusy = false,
                        onJumpToFolder = { jumpedFolder = it.id },
                        onJumpToItem = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_hygiene_tab_bloat").performClick()
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("inventory_hygiene_bloat_row_${Messages.NULL_UUID}").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("inventory_hygiene_bloat_row_${Messages.NULL_UUID}").performClick()
            composeRule.waitForIdle()

            assertNull("ZERO_UUID target must not trigger jump navigation", jumpedFolder)
        } finally {
            host.setRlvaEnabled(false)
            host.session.clearRlvaRestrictions()
        }
    }
}
