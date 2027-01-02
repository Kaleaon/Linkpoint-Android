package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InventoryCopyAssetUuidComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000501")
    private val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000502")
    private val assetUuid = UUID.fromString("55555555-5555-4555-8555-555555555555")

    private fun textureItem(
        id: UUID = UUID.fromString("10000000-0000-4000-8000-000000000510"),
        name: String = "Stone Wall Albedo",
        assetType: Int = InventoryActionLogic.ASSET_TEXTURE,
        assetId: UUID? = assetUuid,
        ownerMask: Long = InventoryPermissions.PERM_CMT,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = texturesId,
        name = name,
        assetType = assetType,
        invType = 0,
        description = "",
        assetId = assetId,
        ownerMask = ownerMask,
    )

    private fun stateWith(items: List<InventoryItem>): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
        ),
        items = linkedMapOf(texturesId to items),
        loaded = linkedSetOf(rootId, texturesId),
    )

    private fun expandOrganizeAccordion() {
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_organize")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun copyAssetUuidRowAppearsDirectlyBelowPropertiesAndInvokesCallbackForFullPermItem() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val item = textureItem()
        val inv = stateWith(listOf(item))
        var copiedItem: InventoryItem? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(item),
                    inv = inv,
                    host = app.host,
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
                    onCopyAssetUuid = { copiedItem = it },
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()
        expandOrganizeAccordion()

        val propsNode = composeRule.onNodeWithTag("inventory_sheet_properties").performScrollTo().assertIsDisplayed()
        val copyUuidNode = composeRule.onNodeWithTag("inventory_sheet_copy_asset_uuid").performScrollTo().assertIsDisplayed()

        val propsBounds = propsNode.getBoundsInRoot()
        val copyUuidBounds = copyUuidNode.getBoundsInRoot()
        assertTrue(
            "Expected Copy Asset UUID row (${copyUuidBounds.top}) directly below Properties (${propsBounds.bottom})",
            copyUuidBounds.top >= propsBounds.bottom,
        )

        val _ = copyUuidNode
            .assertIsEnabled()
            .assertTextContains(app.getString(FeatureInventoryR.string.inventory_action_copy_asset_uuid))
            .assertTextContains(app.getString(FeatureInventoryR.string.inventory_action_copy_asset_uuid_subtitle))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(item, copiedItem)
    }

    @Test
    fun copyAssetUuidRowIsDisabledWithExplanatorySubtitleForPartialPermAndUnresolvedLink() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val noTransferItem = textureItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000511"),
            name = "Oak Bark Normal",
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )
        val inv = stateWith(listOf(noTransferItem))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(noTransferItem),
                    inv = inv,
                    host = app.host,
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
                    onCopyAssetUuid = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()
        expandOrganizeAccordion()

        val _ = composeRule.onNodeWithTag("inventory_sheet_copy_asset_uuid")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertTextContains(app.getString(FeatureInventoryR.string.inventory_action_copy_asset_uuid_disabled_permissions))
    }

    @Test
    fun copyAssetUuidRowIsDisabledWithUnresolvedLinkSubtitleForUnloadedLink() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val unloadedLink = textureItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000512"),
            name = "Broken Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            assetId = UUID.fromString("99999999-9999-4999-8999-999999999999"),
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val inv = stateWith(listOf(unloadedLink))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(unloadedLink),
                    inv = inv,
                    host = app.host,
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
                    onCopyAssetUuid = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()
        expandOrganizeAccordion()

        val _ = composeRule.onNodeWithTag("inventory_sheet_copy_asset_uuid")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertTextContains(app.getString(FeatureInventoryR.string.inventory_action_copy_asset_uuid_disabled_unresolved_link))
    }

    @Test
    fun copyAssetUuidRowIsOmittedForFolderLinksAndWhenCallbackIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folderLink = textureItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000513"),
            name = "Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            assetId = texturesId,
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val inv = stateWith(listOf(folderLink))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(folderLink),
                    inv = inv,
                    host = app.host,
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
                    onCopyAssetUuid = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()
        expandOrganizeAccordion()

        composeRule.onNodeWithTag("inventory_sheet_copy_asset_uuid").assertDoesNotExist()
    }

    @Test
    fun contextualHostCopiesResolvedAssetUuidToClipboardAndPostsNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fullPermItem = textureItem()
        val linkItem = textureItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000514"),
            name = "Link to Stone Wall",
            assetType = InventoryActionLogic.ASSET_LINK,
            assetId = fullPermItem.id,
            ownerMask = 0L,
        )
        val inv = stateWith(listOf(fullPermItem, linkItem))
        val uiState = InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { null },
            setLastFailedRefreshFolderId = {},
            getNotecardEditorMode = { null },
            setNotecardEditorMode = {},
            getLinkManagerRequest = { null },
            setLinkManagerRequest = {},
        ).apply {
            activeSheetTarget = InventoryTarget.Item(linkItem)
        }

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryContextualActionSheetHost(
                    host = app.host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = scope,
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { _, _ -> },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    folders = inv.folders.values.toList(),
                    items = listOf(fullPermItem, linkItem),
                )
            }
        }
        composeRule.waitForIdle()
        expandOrganizeAccordion()

        val _ = composeRule.onNodeWithTag("inventory_sheet_copy_asset_uuid")
            .performScrollTo()
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertNull(uiState.activeSheetTarget)
        val expectedLabel = app.getString(FeatureInventoryR.string.inventory_properties_asset_uuid)
        val expectedNotice = app.getString(FeatureInventoryR.string.inventory_properties_copied_uuid, expectedLabel)
        assertEquals(expectedNotice, uiState.outfitNotice)

        val clipboard = app.getSystemService(ClipboardManager::class.java)
        assertEquals(assetUuid.toString(), clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
    }
}
