package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class NotecardReaderComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleAttachments(): List<NotecardEmbeddedItem> = listOf(
        NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = UUID.fromString("11111111-1111-4111-8111-111111111111"),
            name = "Autumn Plaza Landmark",
            assetType = 3,
            invType = 3,
        ),
        NotecardEmbeddedItem(
            extCharIndex = 1,
            itemId = UUID.fromString("22222222-2222-4222-8222-222222222222"),
            name = "Velvet Jacket Demo",
            assetType = 6,
            invType = 6,
        ),
        NotecardEmbeddedItem(
            extCharIndex = 2,
            itemId = UUID.fromString("33333333-3333-4333-8333-333333333333"),
            name = "Event Poster Texture",
            assetType = 0,
            invType = 0,
        ),
    )

    @Test
    fun rendersCleanedBodyTextAttachmentsAndMinimumTouchTargets() {
        val attachments = sampleAttachments()
        val copiedIds = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "card-1",
                    title = "Autumn Market Event Guide",
                    loading = false,
                    error = null,
                    body = "Grab \uDBC0\uDC00 and try \uDBC0\uDC01!",
                    embeddedItems = attachments,
                    canEdit = true,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = { item -> copiedIds += item.itemId },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_reader_body_text")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Grab [Autumn Plaza Landmark] and try [Velvet Jacket Demo]!")
        val _ = composeRule.onNodeWithTag("notecard_embedded_items_header")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Embedded Items (3)")
        val _ = composeRule.onNodeWithTag("notecard_copy_all_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        for (index in attachments.indices) {
            val _ = composeRule.onNodeWithTag("notecard_attachment_row_$index")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_$index")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
                .assertTextContains("Copy")
        }

        // Tap Copy on the first attachment and verify transition to Copied.
        val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_0")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000L) { copiedIds.size == 1 }
        composeRule.waitForIdle()
        assertEquals(listOf(attachments[0].itemId), copiedIds)
        val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_0")
            .performScrollTo()
            .assertTextContains("Copied")
        val _ = composeRule.onNodeWithTag("notecard_copy_status_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Autumn Plaza Landmark", substring = true)
    }

    @Test
    fun copyAllCopiesSequentiallyAndReportsPartialFailuresWithRetryState() {
        val attachments = sampleAttachments()
        val attemptedIds = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "card-2",
                    title = "Gift Pack",
                    loading = false,
                    error = null,
                    body = "Enjoy your gifts!",
                    embeddedItems = attachments,
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = { item ->
                        attemptedIds += item.itemId
                        if (item.itemId == attachments[1].itemId) {
                            throw IOException("Region busy")
                        }
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_copy_all_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000L) { attemptedIds.size == attachments.size }
        composeRule.waitForIdle()

        assertEquals(attachments.map { it.itemId }, attemptedIds)
        val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_0")
            .performScrollTo()
            .assertTextContains("Copied")
        val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_1")
            .performScrollTo()
            .assertTextContains("Retry")
        val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_2")
            .performScrollTo()
            .assertTextContains("Copied")
        val _ = composeRule.onNodeWithTag("notecard_copy_status_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Copied 2 of 3 items (1 failed).")
    }

    @Test
    fun notecardEditorListsPreservedAttachmentNamesAndSupportsRemoveEnablingSave() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val attachments = sampleAttachments().take(2)
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Autumn Market Event Guide",
            description = "",
            assetType = 7,
            invType = 7,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Edit(
                        item = item,
                        initialText = "Welcome! \uDBC0\uDC00 \uDBC0\uDC01",
                        embeddedItemsBlock = byteArrayOf(1, 2, 3),
                        embeddedItemCount = 2,
                        embeddedItems = attachments,
                    ),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_editor_attachments_header")
            .assertIsDisplayed()
            .assertTextContains("Embedded Items (2)")
        val _ = composeRule.onNodeWithTag("notecard_editor_attach_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notecard_editor_attachment_row_0")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Autumn Plaza Landmark", substring = true)))
        val _ = composeRule.onNodeWithTag("notecard_editor_attachment_row_1")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Velvet Jacket Demo", substring = true)))
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button")
            .assertIsNotEnabled()

        // Removing the first attachment marks the editor dirty and enables Save.
        val _ = composeRule.onNodeWithTag("notecard_editor_remove_attachment_0")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notecard_editor_attachments_header")
            .assertTextContains("Embedded Items (1)")
        val _ = composeRule.onNodeWithTag("notecard_editor_attachment_row_0")
            .assert(hasAnyDescendant(hasText("Velvet Jacket Demo", substring = true)))
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button")
            .assertIsEnabled()
    }

    @Test
    fun readerShowsDirectTeleportPreviewAndOpenActionsOnlyForValidAssetIds() {
        val landmarkAssetId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val textureAssetId = UUID.fromString("bbbbbbbb-1111-4111-8111-111111111111")
        val soundAssetId = UUID.fromString("cccccccc-1111-4111-8111-111111111111")
        val notecardAssetId = UUID.fromString("dddddddd-1111-4111-8111-111111111111")
        val items = listOf(
            NotecardEmbeddedItem(
                extCharIndex = 0,
                itemId = UUID.fromString("11111111-1111-4111-8111-111111111111"),
                name = "Main Plaza Landmark",
                assetType = 3,
                invType = 3,
                assetId = landmarkAssetId,
            ),
            NotecardEmbeddedItem(
                extCharIndex = 1,
                itemId = UUID.fromString("22222222-2222-4222-8222-222222222222"),
                name = "Promo Poster",
                assetType = 0,
                invType = 0,
                assetId = textureAssetId,
            ),
            NotecardEmbeddedItem(
                extCharIndex = 2,
                itemId = UUID.fromString("33333333-3333-4333-8333-333333333333"),
                name = "Chime Sound",
                assetType = 1,
                invType = 1,
                assetId = soundAssetId,
            ),
            NotecardEmbeddedItem(
                extCharIndex = 3,
                itemId = UUID.fromString("44444444-4444-4444-8444-444444444444"),
                name = "Schedule Note",
                assetType = 7,
                invType = 7,
                assetId = notecardAssetId,
            ),
            NotecardEmbeddedItem(
                extCharIndex = 4,
                itemId = UUID.fromString("55555555-5555-4555-8555-555555555555"),
                name = "Masked Landmark",
                assetType = 3,
                invType = 3,
                assetId = Messages.NULL_UUID,
            ),
        )

        val teleported = mutableListOf<UUID>()
        val previewedTextures = mutableListOf<UUID>()
        val previewedSounds = mutableListOf<UUID>()
        val openedNotecards = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "card-direct-actions",
                    title = "Event Handout",
                    loading = false,
                    error = null,
                    body = "Direct actions test",
                    embeddedItems = items,
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                    onTeleportLandmark = { teleported += it.assetId!! },
                    onPreviewTexture = { previewedTextures += it.assetId!! },
                    onPreviewSound = { previewedSounds += it.assetId!! },
                    onOpenNotecard = { openedNotecards += it.assetId!! },
                )
            }
        }

        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notecard_attachment_direct_action_button_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertTextContains("Teleport")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("notecard_attachment_direct_action_button_1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertTextContains("Preview")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("notecard_attachment_direct_action_button_2")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertTextContains("Preview")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("notecard_attachment_direct_action_button_3")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertTextContains("Open")
            .performSemanticsAction(SemanticsActions.OnClick)

        // Masked item (NULL_UUID) hides direct action button while keeping Copy visible.
        composeRule.onNodeWithTag("notecard_attachment_direct_action_button_4").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_4")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.waitForIdle()
        assertEquals(listOf(landmarkAssetId), teleported)
        assertEquals(listOf(textureAssetId), previewedTextures)
        assertEquals(listOf(soundAssetId), previewedSounds)
        assertEquals(listOf(notecardAssetId), openedNotecards)
    }

    @Test
    fun attachmentPickerBlocksRestrictedItemsAndAllowsEligibleSelection() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val eligible = InventoryItem(
            id = UUID.fromString("11111111-1111-4111-8111-111111111111"),
            parentId = rootId,
            name = "Full Perm Landmark",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.fromString("11111111-2222-4222-8222-222222222222"),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val noCopy = eligible.copy(
            id = UUID.fromString("22222222-2222-4222-8222-222222222222"),
            name = "No Copy Outfit",
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)),
            items = mapOf(rootId to listOf(eligible, noCopy)),
            loaded = setOf(rootId),
        )
        val selected = mutableListOf<InventoryItem>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardAttachmentPickerSheetContent(
                    inv = inv,
                    onFetchFolder = {},
                    onSelectItem = { selected += it },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${noCopy.id}")
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_reason_${noCopy.id}")
            .assertTextContains("No-copy", substring = true)

        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${eligible.id}")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertTrue(selected.size == 1 && selected.single().id == eligible.id)
    }

    @Test
    fun notecardAttachmentPickerSearchFiltersOffMainThreadAndClearsStaleResults() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000791")
        val subFolderId = UUID.fromString("00000000-0000-4000-8000-000000000792")
        val rootItem = InventoryItem(
            id = UUID.fromString("33333333-3333-4333-8333-333333333331"),
            parentId = rootId,
            name = "Root Welcome Note",
            assetType = 7,
            invType = 7,
            description = "Top level item",
            assetId = UUID.fromString("33333333-3333-4333-8333-333333333332"),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val nestedMatch = InventoryItem(
            id = UUID.fromString("44444444-4444-4444-8444-444444444441"),
            parentId = subFolderId,
            name = "Harbor Lantern Landmark",
            assetType = 3,
            invType = 3,
            description = "Dockside beacon",
            assetId = UUID.fromString("44444444-4444-4444-8444-444444444442"),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                subFolderId to InventoryFolder(subFolderId, rootId, "Landmarks", 3, 1),
            ),
            items = mapOf(
                rootId to listOf(rootItem),
                subFolderId to listOf(nestedMatch),
            ),
            loaded = setOf(rootId, subFolderId),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardAttachmentPickerSheetContent(
                    inv = inv,
                    onFetchFolder = {},
                    onSelectItem = {},
                )
            }
        }

        // Initial blank-query browsing shows only direct root children.
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_folder_$subFolderId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${rootItem.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_attach_picker_item_${nestedMatch.id}").assertDoesNotExist()

        // First search query and refined query (exercising coalescing) surface nested match off main thread.
        composeRule.onNodeWithTag("notecard_attach_picker_search").performTextInput("Harb")
        composeRule.onNodeWithTag("notecard_attach_picker_search").performTextInput("or")
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithTag("notecard_attach_picker_item_${nestedMatch.id}")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${nestedMatch.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_attach_picker_item_${rootItem.id}").assertDoesNotExist()

        // Clearing search immediately restores direct folder browsing with no stale search results.
        composeRule.onNodeWithTag("notecard_attach_picker_search").performTextClearance()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${rootItem.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_attach_picker_item_${nestedMatch.id}").assertDoesNotExist()
    }
}
