package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class InventoryActionSheetDeclutterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000060")
    private val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000061")
    private val meshItemId = UUID.fromString("10000000-0000-4000-8000-000000000101")
    private val shirtItemId = UUID.fromString("10000000-0000-4000-8000-000000000102")

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fallbackStringId = FeatureInventoryR.string.inventory_action_properties
        ViewerResourceBridge.install(
            stringProvider = { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(), "string", app.packageName)
                if (id != 0) id else fallbackStringId
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else fallbackStringId
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val current = field.get(owner)
        if (current is MutableStateFlow<*>) {
            (current as MutableStateFlow<Any?>).value = value
        } else {
            field.set(owner, value)
        }
    }

    @Test
    fun declutterLogicDefaultsAndCountsMatchContract() {
        assertTrue(InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(InventoryActionSheetDeclutterLogic.SECTION_PRIMARY))
        assertTrue(InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(InventoryActionSheetDeclutterLogic.SECTION_QUICK_ACTIONS))
        assertTrue(InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(InventoryActionSheetDeclutterLogic.SECTION_DESTRUCTIVE))
        assertFalse(InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(InventoryActionSheetDeclutterLogic.SECTION_CREATE))
        assertFalse(InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(InventoryActionSheetDeclutterLogic.SECTION_ORGANIZE))
        assertFalse(InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(InventoryActionSheetDeclutterLogic.SECTION_SHARE_AND_LINKS))
        assertFalse(InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(InventoryActionSheetDeclutterLogic.SECTION_GRID_AND_DUAL_PANE))

        val folderCounts = InventoryActionSheetDeclutterLogic.computeSectionCounts(
            isFolderTarget = true,
            isItemTarget = false,
            canCreateSubfolder = true,
            canCreateMaterial = true,
            canViewProperties = false,
            canManageTags = false,
            canEditThumbnail = false,
            canCopyItem = false,
            canCopyToClipboard = false,
            canPasteIntoFolder = false,
            canPasteLinkIntoFolder = false,
            canToggleProtection = true,
            canRename = true,
            canMove = true,
            canUngroupFolder = false,
            showShareRow = true,
            canFindOriginal = false,
            canFindAllLinks = false,
            canReplaceLinks = false,
            canCleanupBrokenLinks = false,
            canCreateLink = false,
            showCopyToSuitcase = false,
            showMoveToSuitcase = false,
            showCopyToMarketplace = false,
            showMoveToMarketplace = false,
            showMoveToOtherPane = false,
            showCopyToOtherPane = false,
            showLinkToOtherPane = false,
        )
        assertEquals(7, folderCounts.create)
        assertEquals(4, folderCounts.organize)
        assertEquals(1, folderCounts.shareAndLinks)
        assertEquals(0, folderCounts.gridAndDualPane)
        assertEquals(3, folderCounts.nonEmptyAccordionCount)
    }

    @Test
    fun meshObjectSheetShowsQuickActionsAndCollapsedAccordionsAndOmitsEmptyGroups() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val meshItem = InventoryItem(
                id = meshItemId,
                parentId = objectsFolderId,
                name = "Cyber Jacket",
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 6,
                description = "",
                assetId = null,
                ownerMask = InventoryPermissions.PERM_CMT,
            )
            val inv = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                    objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                ),
                items = linkedMapOf(objectsFolderId to listOf(meshItem)),
                loaded = setOf(rootId, objectsFolderId),
            )
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            setSessionField(
                host.session,
                "_gridCapabilityProfile",
                GridCapabilityProfile(platform = GridPlatform.SECOND_LIFE),
            )

            var propertiesClicks = 0
            var renameClicks = 0
            var moveClicks = 0
            var shareClicks = 0

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(meshItem),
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
                        onAddAnimationToAo = {},
                        onCreateSubfolder = {},
                        onRename = { renameClicks++ },
                        onMove = { moveClicks++ },
                        onCopy = {},
                        onShare = { shareClicks++ },
                        onProperties = { propertiesClicks++ },
                        onCreateLink = {},
                        onRestoreFromTrash = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Quick-action strip is visible and dispatches callbacks.
            val _ = composeRule.onNodeWithTag("inventory_sheet_quick_actions").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_sheet_quick_properties").assertIsEnabled().performClick()
            val _ = composeRule.onNodeWithTag("inventory_sheet_quick_rename").assertIsEnabled().performClick()
            val _ = composeRule.onNodeWithTag("inventory_sheet_quick_move").assertIsEnabled().performClick()
            val _ = composeRule.onNodeWithTag("inventory_sheet_quick_share").assertIsEnabled().performClick()
            assertEquals(1, propertiesClicks)
            assertEquals(1, renameClicks)
            assertEquals(1, moveClicks)
            assertEquals(1, shareClicks)

            // Primary object action stays immediately visible.
            val _ = composeRule.onNodeWithTag("inventory_sheet_rez_item").performScrollTo().assertIsDisplayed()

            // Empty secondary groups (Create, Grid and Dual-Pane) are omitted.
            composeRule.onNodeWithTag("inventory_sheet_accordion_create").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane").assertDoesNotExist()

            // Organize and Share and Links start collapsed with heading + state semantics.
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_organize")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_share_and_links")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))

            // Secondary rows are collapsed by default until expanded.
            composeRule.onNodeWithTag("inventory_sheet_properties").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_sheet_share").assertDoesNotExist()

            // Expanding Organize reveals secondary management rows.
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_organize").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_properties").performScrollTo().assertIsDisplayed()

            // Expanding Share and Links reveals Share row and Create Link.
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_share_and_links").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_share").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_sheet_create_link").performScrollTo().assertIsDisplayed()

            // Destructive divider separates bottom Trash action.
            val _ = composeRule.onNodeWithTag("inventory_sheet_destructive_divider").performScrollTo().assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Test
    fun wearableFolderShowsOutfitActionsFirstAndCollapsesCreateRowsInCreateAccordion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val outfitFolder = InventoryFolder(outfitFolderId, rootId, "Evening Look", -1, 1)
            val shirtItem = InventoryItem(
                id = shirtItemId,
                parentId = outfitFolderId,
                name = "Silk Shirt",
                assetType = InventoryActionLogic.ASSET_CLOTHING,
                invType = 18,
                description = "",
                assetId = null,
                ownerMask = InventoryPermissions.PERM_CMT,
            )
            val inv = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                    outfitFolderId to outfitFolder,
                ),
                items = linkedMapOf(outfitFolderId to listOf(shirtItem)),
                loaded = setOf(rootId, outfitFolderId),
            )
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            setSessionField(
                host.session,
                "_capabilities",
                mapOf("UpdateMaterialAgentInventory" to "https://example.invalid/material"),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Folder(outfitFolder),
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

            // Primary outfit actions remain expanded at the top.
            val _ = composeRule.onNodeWithTag("inventory_sheet_wear_folder").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_sheet_add_folder").assertIsDisplayed()

            // Seven creation rows are collapsed inside Create accordion with badge count 7.
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_create").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_create_count", useUnmergedTree = true)
                .assertContentDescriptionContains("7", substring = true)
            composeRule.onNodeWithTag("inventory_sheet_new_notecard").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_sheet_new_script").assertDoesNotExist()

            // Expanding Create reveals the creation rows.
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_create").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_new_notecard").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_sheet_new_material").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_sheet_new_settings").performScrollTo().assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Test
    fun quickShareChipPreservesDisabledStateForNoTransferItem() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val noTransferItem = InventoryItem(
                id = meshItemId,
                parentId = objectsFolderId,
                name = "No Transfer Boots",
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 6,
                description = "",
                assetId = null,
                ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
            )
            val inv = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                    objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                ),
                items = linkedMapOf(objectsFolderId to listOf(noTransferItem)),
                loaded = setOf(rootId, objectsFolderId),
            )
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(noTransferItem),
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

            val _ = composeRule.onNodeWithTag("inventory_sheet_quick_share")
                .assertIsDisplayed()
                .assertIsNotEnabled()
        } finally {
            host.close()
        }
    }
}
