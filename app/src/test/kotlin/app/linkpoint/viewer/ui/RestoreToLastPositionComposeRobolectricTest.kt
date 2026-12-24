package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RestoreToLastPositionComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val lostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000016")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")

    private val gazeboItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000001"),
        parentId = lostAndFoundId,
        name = "Skybridge Courtyard Gazebo",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("60000000-0000-4000-8000-000000000001"),
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
    )
    private val patioItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000002"),
        parentId = lostAndFoundId,
        name = "Coalesced Patio Set",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("60000000-0000-4000-8000-000000000002"),
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
    )
    private val noCopyFountainItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000003"),
        parentId = lostAndFoundId,
        name = "Artisan Sculpted Fountain",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("60000000-0000-4000-8000-000000000003"),
        ownerMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
    )

    private fun lostAndFoundState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            lostAndFoundId to InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ),
        items = linkedMapOf(
            lostAndFoundId to listOf(gazeboItem, patioItem, noCopyFountainItem),
        ),
        loaded = setOf(rootId, lostAndFoundId, trashId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    fun actionBottomSheetShowsRestoreToLastPositionRowWith48dpTouchTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.session.setActiveGrid(Grid.AGNI)
        val inv = lostAndFoundState()
        setSessionInventory(host.session, inv)

        var restoredItem: InventoryItem? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(gazeboItem),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onRestoreToLastPosition = { restoredItem = it },
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_sheet_rez_item").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_sheet_restore_to_last_position")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue("Expected onRestoreToLastPosition callback to fire", restoredItem == gazeboItem)
    }

    @Test
    fun bulkActionBarShowsRestoreToWorldAndSecondLifeNoCopyDialogOpensForMixedSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.session.setActiveGrid(Grid.AGNI)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        setSessionInventory(host.session, lostAndFoundState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Navigate into Lost And Found
        composeRule.onNodeWithText("Lost And Found").performClick()
        composeRule.waitForIdle()

        // Enter multi-select via overflow menu and select all 3 objects (2 copyable + 1 no-copy)
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_multi_select_toggle").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Skybridge Courtyard Gazebo").performClick()
        composeRule.onNodeWithText("Coalesced Patio Set").performClick()
        composeRule.onNodeWithText("Artisan Sculpted Fountain").performClick()
        composeRule.waitForIdle()

        // Bulk bar shows Restore to World with >= 48dp height
        composeRule.onNodeWithTag("inventory_bulk_action_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_bulk_restore_to_world")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Second Life no-copy safety guard dialog opens with affected item and both recovery actions
        composeRule.onNodeWithTag("inventory_no_copy_restore_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("No-copy item protected on Second Life").assertIsDisplayed()
        composeRule.onAllNodesWithText("Artisan Sculpted Fountain", substring = true)
            .onFirst()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_no_copy_restore_rez_instead")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_no_copy_restore_copyable_only")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Restore 2 Copyable Items").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_no_copy_restore_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_no_copy_restore_dialog").assertDoesNotExist()
    }
}
