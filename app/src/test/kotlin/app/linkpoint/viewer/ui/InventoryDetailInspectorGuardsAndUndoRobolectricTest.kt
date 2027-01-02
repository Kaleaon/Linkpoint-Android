package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class InventoryDetailInspectorGuardsAndUndoRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornAttachmentIds(session: ViewerSession, ids: Set<UUID>) {
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler")
        reconcilerField.isAccessible = true
        val reconciler = reconcilerField.get(session)
        val idsField = reconciler.javaClass.getDeclaredField("_wornAttachmentIds")
        idsField.isAccessible = true
        (idsField.get(reconciler) as MutableStateFlow<Set<UUID>>).value = ids
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(
        host: ViewerHost,
        command: String,
        controllerId: UUID = UUID.fromString("cccc0000-0000-4000-8000-000000000001"),
    ) {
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
    fun rlvaShowInvLockHidesDetailsClearsInlineRenameDraftAndBlocksActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val selectionState = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val crate = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsId,
            name = "Secret Crate",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Locked test item",
        )
        setSessionFlow(
            app.host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                    trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                ),
                items = mapOf(objectsId to listOf(crate)),
                loaded = setOf(rootId, objectsId, trashId),
            ),
        )
        app.host.setRlvaEnabled(true)
        app.host.session.clearRlvaRestrictions()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Inventory Primary")
                    }
                }
            }

            composeRule.runOnUiThread { selectionState.selectInventoryItem(crate) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_item_name").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rename").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_inventory_rename_input").performTextReplacement("Draft While Unlocked")
            composeRule.waitForIdle()

            // Activate @showinv=n lock -> hides item details & actions, shows locked placeholder.
            applyRlvaCommand(app.host, "@showinv=n")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_inventory_item_name").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_inventory_rename_input").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_inventory_action_wear").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_inventory_action_rez").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_inventory_action_rename").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_inventory_action_trash").assertDoesNotExist()

            // Clearing lock restores item metadata, and the prior inline rename draft was cleared.
            app.host.session.clearRlvaRestrictions()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_item_name").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_inventory_rename_input").assertDoesNotExist()
        } finally {
            app.host.session.clearRlvaRestrictions()
            app.host.setRlvaEnabled(false)
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun detailInspectorEnforcesCapabilitiesAndRecordsSharedUndoWithClipboardPruneAndRestoreFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()
        val rootId = UUID.randomUUID()
        val customFolderId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()

        val crate = InventoryItem(
            id = UUID.randomUUID(),
            parentId = customFolderId,
            name = "Oak Table",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Rezzable and attachable",
        )
        val wornAttachment = InventoryItem(
            id = UUID.randomUUID(),
            parentId = customFolderId,
            name = "Worn Watch",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Actively worn",
        )
        val trashLinkToCrate = InventoryItem(
            id = UUID.randomUUID(),
            parentId = trashId,
            name = "Trashed Table Link",
            assetId = crate.id,
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
        )
        val cofLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "COF Link",
            assetId = wornAttachment.id,
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
        )
        val libraryTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libraryRootId,
            name = "Library Stone",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
        )

        val initialInventory = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                customFolderId to InventoryFolder(customFolderId, rootId, "Furniture", -1, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            ),
            items = mapOf(
                customFolderId to listOf(crate, wornAttachment),
                trashId to listOf(trashLinkToCrate),
                cofId to listOf(cofLink),
                libraryRootId to listOf(libraryTexture),
            ),
            loaded = setOf(rootId, customFolderId, trashId, cofId, libraryRootId),
        )
        setSessionFlow(app.host.session, "_inventory", initialInventory)
        setWornAttachmentIds(app.host.session, setOf(wornAttachment.id))
        app.host.inventoryUndoCoordinator.clear()
        app.host.inventoryClipboard.value = listOf(InventoryClipboardItem.from(crate))
        app.host.setRlvaEnabled(false)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = NavDestination.INVENTORY,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                sidePaneVisible = true,
                                selectionState = selectionState,
                            ) {
                                Text("Inventory Primary")
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            // Library texture disables Wear, Rez, Rename, and Trash
            composeRule.runOnUiThread { selectionState.selectInventoryItem(libraryTexture) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rez").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rename").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").assertIsNotEnabled()

            // Link in Trash pointing to non-trashed crate disables Wear, Rez, and Trash
            composeRule.runOnUiThread { selectionState.selectInventoryItem(trashLinkToCrate) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rez").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").assertIsNotEnabled()

            // COF link disables Rename and Trash
            composeRule.runOnUiThread { selectionState.selectInventoryItem(cofLink) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rename").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").assertIsNotEnabled()

            // Actively worn attachment disables Trash while allowing Wear/Rez/Rename
            composeRule.runOnUiThread { selectionState.selectInventoryItem(wornAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rez").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rename").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").assertIsNotEnabled()

            // Eligible crate: Rename records InventoryUndoCommand.Rename and Undo restores previous name
            composeRule.runOnUiThread { selectionState.selectInventoryItem(crate) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rename").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_inventory_rename_input").performTextReplacement("Dining Table")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_rename_save").performClick()
            composeRule.waitForIdle()
            assertEquals("Dining Table", app.host.session.inventory.value.findItem(crate.id)?.name)
            assertTrue(app.host.inventoryUndoCoordinator.state.value.peekUndo is InventoryUndoCommand.Rename)

            val undoLabel = app.getString(UiComponentsR.string.shell_undo_action)
            val _ = composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals("Oak Table", app.host.session.inventory.value.findItem(crate.id)?.name)

            // Trash records InventoryUndoCommand.Trash, prunes clipboard, and Undo falls back when prior folder is gone
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").performClick()
            composeRule.waitForIdle()
            assertNull(selectionState.selectedInventoryItemId)
            assertEquals(trashId, app.host.session.inventory.value.findItem(crate.id)?.parentId)
            assertTrue(app.host.inventoryClipboard.value.isEmpty())
            assertTrue(app.host.inventoryUndoCoordinator.state.value.peekUndo is InventoryUndoCommand.Trash)

            // Delete original folder before clicking Undo -> restoreFromTrash fallback restores to root/system folder
            val invAfterTrash = app.host.session.inventory.value
            setSessionFlow(
                app.host.session,
                "_inventory",
                invAfterTrash.copy(
                    folders = invAfterTrash.folders - customFolderId,
                    items = invAfterTrash.items - customFolderId,
                ),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val restoredItem = app.host.session.inventory.value.findItem(crate.id)
            assertEquals(crate.id, restoredItem?.id)
            assertTrue(restoredItem != null && restoredItem.parentId != trashId)
            assertEquals(crate.id, selectionState.selectedInventoryItemId)
        } finally {
            app.host.inventoryUndoCoordinator.clear()
            app.host.inventoryClipboard.value = emptyList()
            setWornAttachmentIds(app.host.session, emptySet())
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun staleRenameAndTrashUndoBannersAreNoOpsAfterNewerMutation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()

        val rootId = UUID.randomUUID()
        val customFolderId = UUID.randomUUID()
        val trashId = UUID.randomUUID()

        val crate = InventoryItem(
            id = UUID.randomUUID(),
            parentId = customFolderId,
            name = "Oak Table",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
        )
        val lamp = InventoryItem(
            id = UUID.randomUUID(),
            parentId = customFolderId,
            name = "Brass Lamp",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
        )

        val initialInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                customFolderId to InventoryFolder(customFolderId, rootId, "Furniture", -1, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            ),
            items = mapOf(
                customFolderId to listOf(crate, lamp),
                trashId to emptyList(),
            ),
            loaded = setOf(rootId, customFolderId, trashId),
        )
        setSessionFlow(app.host.session, "_inventory", initialInventory)
        setWornAttachmentIds(app.host.session, emptySet())
        app.host.inventoryUndoCoordinator.clear()
        app.host.inventoryClipboard.value = emptyList()
        app.host.setRlvaEnabled(false)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = NavDestination.INVENTORY,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                sidePaneVisible = true,
                                selectionState = selectionState,
                            ) {
                                Text("Inventory Primary")
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            val undoLabel = app.getString(UiComponentsR.string.shell_undo_action)

            // 1. Rename crate -> Undo banner opens, then a newer mutation is recorded on lamp
            composeRule.runOnUiThread { selectionState.selectInventoryItem(crate) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rename").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_inventory_rename_input").performTextReplacement("Dining Table")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_rename_save").performClick()
            composeRule.waitForIdle()
            assertEquals("Dining Table", app.host.session.inventory.value.findItem(crate.id)?.name)

            val newerRenameCmd = InventoryUndoCommand.Rename(
                targetId = lamp.id,
                isFolder = false,
                previousName = "Brass Lamp",
                newName = "Copper Lamp",
            )
            val invAfterCrateRename = app.host.session.inventory.value
            val updatedFolderItems = invAfterCrateRename.items[customFolderId].orEmpty().map { item ->
                if (item.id == lamp.id) item.copy(name = "Copper Lamp") else item
            }
            setSessionFlow(
                app.host.session,
                "_inventory",
                invAfterCrateRename.copy(items = invAfterCrateRename.items + (customFolderId to updatedFolderItems)),
            )
            app.host.inventoryUndoCoordinator.record(newerRenameCmd)
            composeRule.waitForIdle()

            // Tapping the stale rename Undo banner must be a no-op
            val _ = composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals("Copper Lamp", app.host.session.inventory.value.findItem(lamp.id)?.name)
            assertEquals("Dining Table", app.host.session.inventory.value.findItem(crate.id)?.name)
            assertEquals(newerRenameCmd, app.host.inventoryUndoCoordinator.state.value.peekUndo)
            assertEquals(crate.id, selectionState.selectedInventoryItemId)
            val renameUndoneText = app.getString(
                R.string.inventory_undo_applied,
                app.getString(FeatureInventoryR.string.inventory_undo_action_rename),
            )
            composeRule.onNodeWithText(renameUndoneText).assertDoesNotExist()

            // 2. Trash crate -> Undo banner opens, then another newer mutation is recorded on lamp
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").performClick()
            composeRule.waitForIdle()
            assertNull(selectionState.selectedInventoryItemId)
            assertEquals(trashId, app.host.session.inventory.value.findItem(crate.id)?.parentId)

            val newerRenameCmdAfterTrash = InventoryUndoCommand.Rename(
                targetId = lamp.id,
                isFolder = false,
                previousName = "Copper Lamp",
                newName = "Floor Lamp",
            )
            val invAfterCrateTrash = app.host.session.inventory.value
            val updatedFolderItemsAfterTrash = invAfterCrateTrash.items[customFolderId].orEmpty().map { item ->
                if (item.id == lamp.id) item.copy(name = "Floor Lamp") else item
            }
            setSessionFlow(
                app.host.session,
                "_inventory",
                invAfterCrateTrash.copy(
                    items = invAfterCrateTrash.items + (customFolderId to updatedFolderItemsAfterTrash),
                ),
            )
            app.host.inventoryUndoCoordinator.record(newerRenameCmdAfterTrash)
            composeRule.waitForIdle()

            // Tapping the stale trash Undo banner must not revert lamp, restore crate, reselect crate, or show restored notice
            val _ = composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals("Floor Lamp", app.host.session.inventory.value.findItem(lamp.id)?.name)
            assertEquals(trashId, app.host.session.inventory.value.findItem(crate.id)?.parentId)
            assertEquals(newerRenameCmdAfterTrash, app.host.inventoryUndoCoordinator.state.value.peekUndo)
            assertNull(selectionState.selectedInventoryItemId)
            val restoredNotice = app.getString(
                R.string.split_detail_inventory_restored_notice,
                LocaleFormatters.isolateBidi("Dining Table"),
            )
            composeRule.onNodeWithText(restoredNotice).assertDoesNotExist()
            composeRule.onNodeWithText(renameUndoneText).assertDoesNotExist()
        } finally {
            app.host.inventoryUndoCoordinator.clear()
            app.host.inventoryClipboard.value = emptyList()
            setWornAttachmentIds(app.host.session, emptySet())
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun rlvaDetachRezAndShowInvGuardsGateDetachDropAndDismissHudConfirmDialog() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selfId = session.selfId!!
        val selfLocalId = 801L
        val hudLocalId = 802L
        val hudFullId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val hudItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsId,
            name = "RLVa Guarded HUD",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Attached HUD for RLVa guard checks",
        )

        session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId))
        session.scene.putForTest(
            SimObject(
                localId = hudLocalId,
                fullId = hudFullId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = hudItem.id,
            ),
        )
        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                ),
                items = mapOf(objectsId to listOf(hudItem)),
                loaded = setOf(rootId, objectsId),
            ),
        )
        setWornAttachmentIds(session, setOf(hudItem.id))
        app.host.setRlvaEnabled(true)
        session.clearRlvaRestrictions()

        val selectionState = NonWorldSplitSelectionState()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Inventory Primary")
                    }
                }
            }

            composeRule.runOnUiThread { selectionState.selectInventoryItem(hudItem) }
            composeRule.waitForIdle()

            // @detach=n from the attachment itself disables Detach and Drop and renders the localized lock reason.
            applyRlvaCommand(app.host, "@detach=n", controllerId = hudFullId)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_detach").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_drop").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_rlva_lock_reason").assertIsDisplayed()

            // @rez=n keeps Detach enabled, disables Drop, and shows the rez restriction notice.
            session.clearRlvaRestrictions()
            applyRlvaCommand(app.host, "@rez=n")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_detach").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_drop").assertIsNotEnabled()
            composeRule.onNodeWithTag("detail_inventory_rlva_lock_reason").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("detail_inventory_drop_disabled_reason").assertIsDisplayed()

            // Clearing restrictions enables Drop; opening DropHudConfirmDialog and triggering @showinv=n dismisses it.
            session.clearRlvaRestrictions()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_drop").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_drop_hud_confirm").assertIsDisplayed().assertIsEnabled()

            applyRlvaCommand(app.host, "@showinv=n")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_inventory_drop_hud_confirm").assertDoesNotExist()

            // Unlocking inventory does not resurrect the dismissed DropHudConfirmDialog.
            session.clearRlvaRestrictions()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_inventory_drop_hud_confirm").assertDoesNotExist()
        } finally {
            session.clearRlvaRestrictions()
            app.host.setRlvaEnabled(false)
            session.scene.clear()
            setWornAttachmentIds(session, emptySet())
            setSessionFlow(session, "_inventory", InventoryState())
            detachTestCircuit(session, circuitScope, circuit)
        }
    }
}
