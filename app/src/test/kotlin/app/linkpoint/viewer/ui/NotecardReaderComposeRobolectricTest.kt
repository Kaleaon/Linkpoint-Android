package app.linkpoint.viewer.ui

import android.os.Bundle
import android.os.Parcel
import android.os.StrictMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class NotecardReaderComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    private fun sessionAssetDiskCache(session: ViewerSession): DiskByteCache {
        val field = ViewerSession::class.java.getDeclaredField("assetDiskCache")
        field.isAccessible = true
        return field.get(session) as DiskByteCache
    }

    private fun setSessionCircuit(session: ViewerSession, circuit: Circuit?) {
        val field = ViewerSession::class.java.getDeclaredField("circuit")
        field.isAccessible = true
        field.set(session, circuit)
        if (circuit != null) {
            ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }.set(session, UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"))
            ViewerSession::class.java.getDeclaredField("sessionIdBacking").apply { isAccessible = true }.set(session, UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"))
        }
    }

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
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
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
        val noTransfer = eligible.copy(
            id = UUID.fromString("33333333-3333-4333-8333-333333333333"),
            name = "No Transfer Hud",
            ownerMask = InventoryItem.PERM_COPY,
        )
        val linkItem = eligible.copy(
            id = UUID.fromString("44444444-4444-4444-8444-444444444444"),
            name = "Outfit Link",
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)),
            items = mapOf(rootId to listOf(eligible, noCopy, noTransfer, linkItem)),
            loaded = setOf(rootId),
        )
        val selected = mutableListOf<InventoryItem>()
        var dismissed = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardAttachmentPickerSheetContent(
                    inv = inv,
                    onFetchFolder = {},
                    onSelectItem = { selected += it },
                    onDismiss = { dismissed++ },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_close")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_refresh")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        // Ineligible items display NotecardParser.embedEligibilityError reason and block selection.
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_list")
            .performScrollToNode(hasTestTag("notecard_attach_picker_item_${noCopy.id}"))
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${noCopy.id}")
            .assertTextContains("No-copy", substring = true)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(selected.isEmpty())
        assertEquals(0, dismissed)
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_feedback_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("No-copy", substring = true)))

        val _ = composeRule.onNodeWithTag("notecard_attach_picker_list")
            .performScrollToNode(hasTestTag("notecard_attach_picker_item_${noTransfer.id}"))
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${noTransfer.id}")
            .assertTextContains("No-transfer", substring = true)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(selected.isEmpty())
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_feedback_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("No-transfer", substring = true)))

        val _ = composeRule.onNodeWithTag("notecard_attach_picker_list")
            .performScrollToNode(hasTestTag("notecard_attach_picker_item_${linkItem.id}"))
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${linkItem.id}")
            .assertTextContains("links cannot be embedded", substring = true)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(selected.isEmpty())

        // Eligible Copy + Transfer item attaches and dismisses.
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_list")
            .performScrollToNode(hasTestTag("notecard_attach_picker_item_${eligible.id}"))
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${eligible.id}")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertTrue(selected.size == 1 && selected.single().id == eligible.id)
        assertEquals(1, dismissed)
    }

    @Test
    fun attachmentPickerSearchExcludesLibraryTrashAndCurrentOutfitAndPreservesNavigation() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000102")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000103")
        val libSubId = UUID.fromString("00000000-0000-4000-8000-000000000104")
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000105")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000106")

        val personalLandmark = InventoryItem(
            id = UUID.fromString("11111111-1111-4111-8111-000000000101"),
            parentId = landmarksId,
            name = "Sunset Harbor",
            assetType = 3,
            invType = 3,
            description = "Personal landmark",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val libraryItem = personalLandmark.copy(
            id = UUID.fromString("11111111-1111-4111-8111-000000000102"),
            parentId = libSubId,
            name = "Sunset Library Landmark",
        )
        val trashItem = personalLandmark.copy(
            id = UUID.fromString("11111111-1111-4111-8111-000000000103"),
            parentId = trashId,
            name = "Sunset Trashed Landmark",
        )
        val cofItem = personalLandmark.copy(
            id = UUID.fromString("11111111-1111-4111-8111-000000000104"),
            parentId = cofId,
            name = "Sunset Worn Outfit",
        )

        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                landmarksId to InventoryFolder(landmarksId, rootId, "Sunset Landmarks", 3, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libSubId to InventoryFolder(libSubId, libRootId, "Sunset Library Folder", -1, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = mapOf(
                landmarksId to listOf(personalLandmark),
                libSubId to listOf(libraryItem),
                trashId to listOf(trashItem),
                cofId to listOf(cofItem),
            ),
            loaded = setOf(rootId, landmarksId, libRootId, libSubId, trashId, cofId),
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

        composeRule.onNodeWithTag("notecard_attach_picker_search").performTextInput("Sunset")
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("Sunset Harbor")).fetchSemanticsNodes().isNotEmpty()
        }

        // Clear search button meets 48dp touch target.
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_search_clear")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        // Only personal folder and item appear; Library, Trash, and Current Outfit are excluded.
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_folder_$landmarksId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${personalLandmark.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_attach_picker_folder_$libSubId").assertDoesNotExist()
        composeRule.onNodeWithTag("notecard_attach_picker_item_${libraryItem.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("notecard_attach_picker_item_${trashItem.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("notecard_attach_picker_item_${cofItem.id}").assertDoesNotExist()

        // Tapping the personal folder navigates into it with breadcrumbs and an up button back to root.
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_folder_$landmarksId")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notecard_attach_picker_breadcrumbs")
            .assertTextContains("Sunset Landmarks", substring = true)
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_up")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notecard_attach_picker_breadcrumbs")
            .assertTextContains("My Inventory", substring = true)
        composeRule.onNodeWithTag("notecard_attach_picker_up").assertDoesNotExist()
    }

    @Test
    fun attachmentPickerShowsLoadingAndRetryableErrorForUnloadedFolder() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val eventsId = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val recoveredItem = InventoryItem(
            id = UUID.fromString("11111111-1111-4111-8111-000000000201"),
            parentId = eventsId,
            name = "Event Gift Landmark",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )

        var state by mutableStateOf(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    eventsId to InventoryFolder(eventsId, rootId, "Events", -1, 1),
                ),
                items = emptyMap(),
                loaded = setOf(rootId),
            ),
        )
        val fetchGate = CompletableDeferred<Unit>()
        var attempts = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardAttachmentPickerSheetContent(
                    inv = state,
                    isConnected = true,
                    onFetchFolder = { folderId ->
                        if (folderId == eventsId) {
                            attempts++
                            if (attempts == 1) {
                                fetchGate.await()
                                throw IOException("Grid inventory timeout")
                            } else {
                                state = state.copy(
                                    items = state.items + (eventsId to listOf(recoveredItem)),
                                    loaded = state.loaded + eventsId,
                                )
                            }
                        }
                    },
                    onSelectItem = {},
                )
            }
        }

        // Open unloaded folder -> loading indicator is shown and empty state is suppressed.
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_folder_$eventsId").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("Loading", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_loading").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_attach_picker_empty_state").assertDoesNotExist()

        // Fail fetch -> retryable error banner is shown and empty state remains suppressed.
        val _ = fetchGate.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("Grid inventory timeout", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_folder_error_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Grid inventory timeout", substring = true)))
        composeRule.onNodeWithTag("notecard_attach_picker_empty_state").assertDoesNotExist()

        // Retry -> succeeds and renders the fetched item.
        val _ = composeRule.onNodeWithText("Retry")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(2, attempts)
        composeRule.onNodeWithTag("notecard_attach_picker_folder_error_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${recoveredItem.id}").assertIsDisplayed()
    }

    @Test
    fun attachmentPickerShowsDistinctEmptyFolderAndNoMatchesMessages() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000301")
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
            items = emptyMap(),
            loaded = setOf(rootId),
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

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_empty_state")
            .assertIsDisplayed()
            .assertTextContains("No items in this folder.")

        composeRule.onNodeWithTag("notecard_attach_picker_search").performTextInput("missing-item")
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("No matching items found.")).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_empty_state")
            .assertIsDisplayed()
            .assertTextContains("No matching items found.")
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

    @Test
    fun notecardEditorPreservesDraftBodyAndAttachmentsAcrossRecreation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val item = InventoryItem(
            id = UUID.fromString("11111111-1111-4111-8111-000000000901"),
            parentId = folderId,
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000901"),
            name = "Market Schedule",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val attachments = sampleAttachments().take(2)
        var currentInvItem: InventoryItem? = item

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val saver = notecardEditModeSaver { id -> currentInvItem?.takeIf { it.id == id } }
                val mode by rememberSaveable(stateSaver = saver) {
                    mutableStateOf<NotecardEditMode?>(
                        NotecardEditMode.Edit(
                            item = item,
                            initialText = "Opening soon \uDBC0\uDC00 \uDBC0\uDC01",
                            embeddedItemsBlock = byteArrayOf(9, 8, 7),
                            embeddedItemCount = 2,
                            embeddedItems = attachments,
                        ),
                    )
                }
                mode?.let { activeMode ->
                    NotecardEditorDialog(
                        host = app.host,
                        mode = activeMode,
                        onSaved = {},
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("notecard_editor_body_input").performTextInput(" — updated")
        val _ = composeRule.onNodeWithTag("notecard_editor_remove_attachment_0")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Emulate configuration change / activity recreation.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // Dialog stays open with edited body text and remaining attachment intact.
        val _ = composeRule.onNodeWithTag("notecard_editor_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notecard_editor_body_input")
            .assertTextContains("— updated", substring = true)
        val _ = composeRule.onNodeWithTag("notecard_editor_attachments_header")
            .assertTextContains("Embedded Items (1)")
        val _ = composeRule.onNodeWithTag("notecard_editor_attachment_row_0")
            .assert(hasAnyDescendant(hasText("Velvet Jacket Demo", substring = true)))
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button")
            .assertIsEnabled()

        // If the item is deleted before restore, the saver returns null cleanly instead of crashing.
        currentInvItem = null
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("notecard_editor_dialog").assertDoesNotExist()
        assertNull(notecardEditModeSaver { null }.restore(listOf("edit", item.id.toString(), "body", 0)))
    }

    @Test
    fun notecardEditorShowsReconnectingBannerAndDisablesSaveWhenOffline() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.RECONNECTING)
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000902")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Create(folderId),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_editor_reconnecting_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button").assertIsNotEnabled()

        // Reconnecting to simulator hides the banner and re-enables Create.
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("notecard_editor_reconnecting_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button").assertIsEnabled()
    }

    @Test
    fun notecardEditorDisablesSaveOver65536BytesAndUsesPlainLocalizedLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        val item = InventoryItem(
            id = UUID.fromString("11111111-1111-4111-8111-000000000903"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000903"),
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000903"),
            name = "Large Note",
            description = "",
            assetType = 7,
            invType = 7,
        )
        // 21,846 3-byte UTF-8 chars = 65,538 bytes (> 65,536) despite length < 65,536.
        val overLimitUtf8 = "€".repeat(21_846)
        assertEquals(65_538, NotecardParser.utf8ByteCount(overLimitUtf8))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Edit(
                        item = item,
                        initialText = overLimitUtf8,
                    ),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_editor_size_counter")
            .assertIsDisplayed()
            .assertTextContains("65538 / 65536 bytes")
        val _ = composeRule.onNodeWithTag("notecard_editor_size_error")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("65536", substring = true)
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button")
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithText("Notecard body").assertIsDisplayed()
        assertTrue(
            "Plain localized labels must not expose raw UTF-8 jargon",
            composeRule.onAllNodes(hasText("UTF-8", substring = true)).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "+es")
    fun compact360DpComfortableDensityAnd2xFontScaleWrapAttachmentActionsAcrossCopyStates() {
        val landmarkId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111111")
        val failedLandmarkId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        val items = listOf(
            NotecardEmbeddedItem(
                extCharIndex = 0,
                itemId = UUID.fromString("11111111-2222-4222-8222-111111111111"),
                name = "Plaza Central",
                assetType = 3,
                invType = 3,
                assetId = landmarkId,
            ),
            NotecardEmbeddedItem(
                extCharIndex = 1,
                itemId = UUID.fromString("22222222-2222-4222-8222-222222222222"),
                name = "Mercado Norte",
                assetType = 3,
                invType = 3,
                assetId = failedLandmarkId,
            ),
        )
        val copyGate = CompletableDeferred<Unit>()
        val comfortableLayout = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.COMFORTABLE }

        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                        Box(modifier = Modifier.width(360.dp)) {
                            NotecardReaderBottomSheet(
                                notecardKey = "card-flowrow-360",
                                title = "Guía del evento",
                                loading = false,
                                error = null,
                                body = "Contenido de prueba",
                                embeddedItems = items,
                                canEdit = false,
                                onDismiss = {},
                                onRetryLoad = {},
                                onEdit = {},
                                onTeleportSlurl = {},
                                onCopyItem = { item ->
                                    if (item.itemId == items[0].itemId) {
                                        copyGate.await()
                                    } else {
                                        throw IOException("Region busy")
                                    }
                                },
                                onTeleportLandmark = {},
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()

            // 1. Idle state (Teletransportar + Copiar)
            assertAttachmentActionRowBounds(index = 0, stateLabel = "Idle")

            // 2. Copying state (Teletransportar + Copiando… with inline spinner)
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_0")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(100L)
            val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_0")
                .assertTextContains("Copiando", substring = true)
            assertAttachmentActionRowBounds(index = 0, stateLabel = "Copying", scrollIntoView = false)

            // 3. Copied state (Teletransportar + Copiado with check icon)
            val _ = copyGate.complete(Unit)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("notecard_attachment_copy_button_0")
                    .fetchSemanticsNodes()
                    .isNotEmpty() &&
                    runCatching {
                        val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_0")
                            .assertTextContains("Copiado", substring = true)
                    }.isSuccess
            }
            composeRule.waitForIdle()
            assertAttachmentActionRowBounds(index = 0, stateLabel = "Copied")

            // 4. Failed state (Teletransportar + Reintentar)
            val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_1")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_1")
                        .assertTextContains("Reintentar", substring = true)
                }.isSuccess
            }
            composeRule.waitForIdle()
            assertAttachmentActionRowBounds(index = 1, stateLabel = "Failed")
        } finally {
            composeRule.mainClock.autoAdvance = true
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    private fun assertAttachmentActionRowBounds(
        index: Int,
        stateLabel: String,
        scrollIntoView: Boolean = true,
    ) {
        val cardNode = composeRule.onNodeWithTag("notecard_attachment_row_$index")
        if (scrollIntoView) {
            val _ = cardNode.performScrollTo()
        }
        val cardBounds = cardNode.getUnclippedBoundsInRoot()

        val directNode = composeRule.onNodeWithTag("notecard_attachment_direct_action_button_$index")
        if (scrollIntoView) {
            val _ = directNode.performScrollTo()
        }
        val _ = directNode.assertIsDisplayed()
        assertNotecardButtonTextNotClipped("direct[$index]/$stateLabel", directNode)
        val directBounds = directNode.getUnclippedBoundsInRoot()

        val copyNode = composeRule.onNodeWithTag("notecard_attachment_copy_button_$index")
        if (scrollIntoView) {
            val _ = copyNode.performScrollTo()
        }
        val _ = copyNode.assertIsDisplayed()
        assertNotecardButtonTextNotClipped("copy[$index]/$stateLabel", copyNode)
        val copyBounds = copyNode.getUnclippedBoundsInRoot()

        for ((name, bounds) in listOf("direct" to directBounds, "copy" to copyBounds)) {
            assertTrue(
                "Expected $name[$index] ($stateLabel) left (${bounds.left}) >= card left (${cardBounds.left})",
                bounds.left >= cardBounds.left - 0.5.dp,
            )
            assertTrue(
                "Expected $name[$index] ($stateLabel) right (${bounds.right}) <= card right (${cardBounds.right})",
                bounds.right <= cardBounds.right + 0.5.dp,
            )
            assertTrue(
                "Expected $name[$index] ($stateLabel) width >= 48.dp, was ${bounds.width}",
                bounds.width >= 48.dp,
            )
            assertTrue(
                "Expected $name[$index] ($stateLabel) height >= 48.dp, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }

        val horizontalOverlap = directBounds.left < copyBounds.right - 0.5.dp && copyBounds.left < directBounds.right - 0.5.dp
        val verticalOverlap = directBounds.top < copyBounds.bottom - 0.5.dp && copyBounds.top < directBounds.bottom - 0.5.dp
        assertFalse(
            "Expected no overlap in $stateLabel: direct=$directBounds, copy=$copyBounds",
            horizontalOverlap && verticalOverlap,
        )
        assertTrue(
            "Expected attachment buttons to wrap onto a second line at 360dp COMFORTABLE 2.0x in $stateLabel " +
                "(card=$cardBounds, direct=$directBounds, copy=$copyBounds)",
            copyBounds.top >= directBounds.bottom - 0.5.dp,
        )
    }

    private fun assertNotecardButtonTextNotClipped(
        label: String,
        node: SemanticsNodeInteraction,
    ) {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        val layout = results.first()
        val lastLine = layout.lineCount - 1
        assertFalse(
            "Expected $label not to ellipsize or clip horizontally " +
                "(lines=${layout.lineCount}, size=${layout.size}, " +
                "lineRight=${layout.getLineRight(lastLine)}, " +
                "didOverflowHeight=${layout.didOverflowHeight}, " +
                "ellipsized=${layout.isLineEllipsized(lastLine)})",
            layout.isLineEllipsized(lastLine) ||
                layout.didOverflowHeight ||
                layout.getLineRight(lastLine) > layout.size.width.toFloat() + 0.5f,
        )
    }

    @Test
    fun actionSheetPreservesOriginalLinkItemForReadAndEditNotecardActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val notesId = UUID.fromString("10000000-0000-4000-8000-000000000007")
        val trashId = UUID.fromString("10000000-0000-4000-8000-000000000014")
        val libraryRootId = UUID.fromString("20000000-0000-4000-8000-000000000001")

        val personalNotecard = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = notesId,
            name = "Personal Editable Note",
            assetType = 7,
            invType = 7,
            description = "",
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val trashLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = trashId,
            name = "Trash Link To Note",
            assetType = 24,
            invType = 7,
            description = "",
            assetId = personalNotecard.id,
        )
        val libraryLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = libraryRootId,
            name = "Library Link To Note",
            assetType = 24,
            invType = 7,
            description = "",
            assetId = personalNotecard.id,
        )
        val writableLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000004"),
            parentId = notesId,
            name = "Writable Link To Note",
            assetType = 24,
            invType = 7,
            description = "",
            assetId = personalNotecard.id,
        )
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                notesId to InventoryFolder(notesId, rootId, "Notecards", 7, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            ),
            items = linkedMapOf(
                notesId to listOf(personalNotecard, writableLink),
                trashId to listOf(trashLink),
                libraryRootId to listOf(libraryLink),
            ),
            loaded = setOf(rootId, notesId, trashId, libraryRootId),
        )

        var activeTarget by mutableStateOf<InventoryTarget>(InventoryTarget.Item(trashLink))
        val readItems = mutableListOf<InventoryItem>()
        val editItems = mutableListOf<InventoryItem>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = activeTarget,
                    inv = inv,
                    host = app.host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = { readItems += it },
                    onPreviewTexture = {},
                    onEditNotecard = { editItems += it },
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

        // Trash link: Edit row must be hidden, Read row must pass the original Trash link item.
        assertEquals(0, composeRule.onAllNodesWithTag("inventory_sheet_edit_notecard").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Read Notecard").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(trashLink), readItems)

        // Library link: Edit row must be hidden, Read row must pass the original Library link item.
        activeTarget = InventoryTarget.Item(libraryLink)
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("inventory_sheet_edit_notecard").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Read Notecard").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(trashLink, libraryLink), readItems)

        // Writable personal link: both Read and Edit rows must pass the original link item.
        activeTarget = InventoryTarget.Item(writableLink)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_edit_notecard")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithText("Read Notecard").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(writableLink), editItems)
        assertEquals(listOf(trashLink, libraryLink, writableLink), readItems)
    }

    @Test
    fun trashAndLibraryNotecardLinksOpenReadOnlyWhileWritablePersonalLinkAllowsEditAndCopy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("11000000-0000-4000-8000-000000000001")
        val notesId = UUID.fromString("11000000-0000-4000-8000-000000000007")
        val landmarksId = UUID.fromString("11000000-0000-4000-8000-000000000003")
        val trashId = UUID.fromString("11000000-0000-4000-8000-000000000014")
        val libraryRootId = UUID.fromString("21000000-0000-4000-8000-000000000001")
        val targetAssetId = UUID.fromString("41000000-0000-4000-8000-000000000001")
        val embeddedLandmark = sampleAttachments().first()

        val personalNotecard = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000001"),
            parentId = notesId,
            name = "Personal Editable Note",
            assetType = 7,
            invType = 7,
            description = "",
            assetId = targetAssetId,
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val trashLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000002"),
            parentId = trashId,
            name = "Trash Link Note",
            assetType = 24,
            invType = 7,
            description = "",
            assetId = personalNotecard.id,
        )
        val libraryLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000003"),
            parentId = libraryRootId,
            name = "Library Link Note",
            assetType = 24,
            invType = 7,
            description = "",
            assetId = personalNotecard.id,
        )
        val writableLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000004"),
            parentId = notesId,
            name = "Writable Link Note",
            assetType = 24,
            invType = 7,
            description = "",
            assetId = personalNotecard.id,
        )

        val rawNotecard = NotecardParser.encodeLindenNotecard(
            bodyText = "Linked notecard body \uDBC0\uDC00",
            embeddedItemsBlock = NotecardParser.serializeEmbeddedItems(listOf(embeddedLandmark)),
        )
        sessionAssetDiskCache(host.session).put("notecard_$targetAssetId", rawNotecard)

        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                landmarksId to InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
                notesId to InventoryFolder(notesId, rootId, "Notecards", 7, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            ),
            items = linkedMapOf(
                landmarksId to emptyList(),
                notesId to listOf(personalNotecard, writableLink),
                trashId to listOf(trashLink),
                libraryRootId to listOf(libraryLink),
            ),
            loaded = setOf(rootId, landmarksId, notesId, trashId, libraryRootId),
        )
        setSessionInventory(host.session, inv)
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val captureSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val capturedNotecardId = AtomicReference<UUID?>(null)
        val receiverThread = Thread {
            val buf = ByteArray(4096)
            val dp = DatagramPacket(buf, buf.size)
            while (!Thread.currentThread().isInterrupted && !captureSocket.isClosed) {
                try {
                    captureSocket.receive(dp)
                    val pkt = PacketCodec.decode(buf, dp.length)
                    if (pkt.messageId == Msg.CopyInventoryFromNotecard) {
                        val reader = WireReader(pkt.body)
                        val _ = reader.uuid() // agentId
                        val _ = reader.uuid() // sessionId
                        capturedNotecardId.set(reader.uuid()) // notecardItemId
                        break
                    }
                } catch (_: Exception) {
                    break
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val circuitScope = liveIoTestScope()
        val testCircuit = Circuit(
            scope = circuitScope,
            remote = InetSocketAddress("127.0.0.1", captureSocket.localPort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        ).apply { start() }
        setSessionCircuit(host.session, testCircuit)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            // 1. Tapping a Trash link opens the action sheet; choosing Read Notecard opens reader in read-only mode (no Edit button).
            val _ = composeRule.onNodeWithText("Trash").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Trash Link Note").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Trash link action sheet must not show Edit Notecard",
                0,
                composeRule.onAllNodesWithTag("inventory_sheet_edit_notecard").fetchSemanticsNodes().size,
            )
            val _ = composeRule.onNodeWithText("Read Notecard").performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("notecard_reader_body_text").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("notecard_reader_body_text")
                .assertTextContains("Linked notecard body", substring = true)
            assertEquals(
                "Trash link to personal notecard must open read-only",
                0,
                composeRule.onAllNodesWithTag("inventory_notecard_edit_button").fetchSemanticsNodes().size,
            )
            val _ = composeRule.onNodeWithTag("inventory_notecard_close_button").performClick()
            composeRule.waitForIdle()

            // 2. Primary tap on Library link opens reader in read-only mode (no Edit button).
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "library")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Library Link Note").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("notecard_reader_body_text").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            assertEquals(
                "Library link to personal notecard must open read-only",
                0,
                composeRule.onAllNodesWithTag("inventory_notecard_edit_button").fetchSemanticsNodes().size,
            )
            val _ = composeRule.onNodeWithTag("inventory_notecard_close_button").performClick()
            composeRule.waitForIdle()

            // 3. Primary tap on writable personal link shows Edit button and copies embedded item using resolved target ID.
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("My Inventory").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Notecards").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Writable Link Note").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("notecard_reader_body_text").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_notecard_edit_button").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("notecard_attachment_copy_button_0")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(timeoutMillis = 5_000L) { capturedNotecardId.get() != null }
            assertEquals(
                "CopyInventoryFromNotecard must send the resolved target notecard item ID, not the link wrapper ID",
                personalNotecard.id,
                capturedNotecardId.get(),
            )
        } finally {
            setSessionCircuit(host.session, null)
            testCircuit.close()
            circuitScope.cancel()
            captureSocket.close()
            receiverThread.interrupt()
        }
    }

    @Test
    fun notecardEditorDisposeAndDiscardPerformNoMainThreadDiskIo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        val itemId = UUID.fromString("11111111-1111-4111-8111-000000000991")
        val item = InventoryItem(
            id = itemId,
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000991"),
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000991"),
            name = "Async Draft Note",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val accountKey = app.host.activeAccountKey()
        val draftKey = NotecardDraftKey.Edit(itemId)
        val _ = app.host.notecardDraftStore.clear(accountKey, draftKey)

        val draftIoScheduler = TestCoroutineScheduler()
        val draftIoDispatcher = StandardTestDispatcher(draftIoScheduler)
        var showDialog by mutableStateOf(true)

        NotecardDraftIo.withDispatcherOverrideForTest(draftIoDispatcher) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        NotecardEditorDialog(
                            host = app.host,
                            mode = NotecardEditMode.Edit(
                                item = item,
                                initialText = "Initial text",
                            ),
                            onSaved = {},
                            onDismiss = { showDialog = false },
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            draftIoScheduler.advanceUntilIdle()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("notecard_editor_body_input").performTextClearance()
            composeRule.onNodeWithTag("notecard_editor_body_input").performTextInput("Initial text edited")
            composeRule.waitForIdle()

            // Dismissing the dialog must not write to disk synchronously on the main thread.
            val previousPolicy = StrictMode.getThreadPolicy()
            try {
                StrictMode.setThreadPolicy(
                    StrictMode.ThreadPolicy.Builder()
                        .detectDiskReads()
                        .detectDiskWrites()
                        .penaltyDeath()
                        .build(),
                )
                showDialog = false
                composeRule.waitForIdle()
            } finally {
                StrictMode.setThreadPolicy(previousPolicy)
            }

            assertNull(
                "Dispose flush must be deferred to background I/O lane, not executed synchronously on main thread",
                app.host.notecardDraftStore.load(accountKey, draftKey),
            )

            draftIoScheduler.advanceUntilIdle()
            val flushed = app.host.notecardDraftStore.load(accountKey, draftKey)
            assertNotNull("Expected background dispose flush to persist draft", flushed)
            assertEquals("Initial text edited", flushed!!.bodyText)

            // Reopen, confirm discard, and verify clear is also deferred off the main thread and not resurrected.
            showDialog = true
            composeRule.waitForIdle()
            draftIoScheduler.advanceUntilIdle()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_body_input")
                .assertTextContains("Initial text edited", substring = true)

            val _ = composeRule.onNodeWithText("Cancel").performClick()
            composeRule.waitForIdle()

            try {
                StrictMode.setThreadPolicy(
                    StrictMode.ThreadPolicy.Builder()
                        .detectDiskReads()
                        .detectDiskWrites()
                        .penaltyDeath()
                        .build(),
                )
                val _ = composeRule.onNodeWithTag("notecard_discard_confirm").performClick()
                composeRule.waitForIdle()
            } finally {
                StrictMode.setThreadPolicy(previousPolicy)
            }

            assertNotNull(
                "Discard clear must be deferred to background I/O lane, not executed synchronously on main thread",
                app.host.notecardDraftStore.load(accountKey, draftKey),
            )

            draftIoScheduler.advanceUntilIdle()
            assertNull(
                "Expected background discard clear to delete persisted draft without onDispose resurrecting it",
                app.host.notecardDraftStore.load(accountKey, draftKey),
            )
        }
    }

    @Test
    fun notecardEditorSerializesDebouncedSaveDisposeFlushAndImmediateReopen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        val itemId = UUID.fromString("11111111-1111-4111-8111-000000000992")
        val item = InventoryItem(
            id = itemId,
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000992"),
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000992"),
            name = "Serialized Draft Note",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val accountKey = app.host.activeAccountKey()
        val draftKey = NotecardDraftKey.Edit(itemId)
        val _ = app.host.notecardDraftStore.clear(accountKey, draftKey)

        val draftIoScheduler = TestCoroutineScheduler()
        val draftIoDispatcher = StandardTestDispatcher(draftIoScheduler)
        var showDialog by mutableStateOf(true)

        NotecardDraftIo.withDispatcherOverrideForTest(draftIoDispatcher) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        NotecardEditorDialog(
                            host = app.host,
                            mode = NotecardEditMode.Edit(
                                item = item,
                                initialText = "Base",
                            ),
                            onSaved = {},
                            onDismiss = { showDialog = false },
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            draftIoScheduler.advanceUntilIdle()
            composeRule.waitForIdle()

            // Trigger a debounced autosave and let it enqueue on the serialized I/O lane without running yet.
            composeRule.onNodeWithTag("notecard_editor_body_input").performTextClearance()
            composeRule.onNodeWithTag("notecard_editor_body_input").performTextInput("Base v1")
            composeRule.mainClock.advanceTimeBy(1_000L)
            composeRule.waitForIdle()

            // Make a newer edit, dismiss (queuing dispose flush), and immediately reopen (queuing load).
            composeRule.onNodeWithTag("notecard_editor_body_input").performTextClearance()
            composeRule.onNodeWithTag("notecard_editor_body_input").performTextInput("Base v1 v2")
            composeRule.waitForIdle()
            showDialog = false
            composeRule.waitForIdle()
            showDialog = true
            composeRule.waitForIdle()

            // Drain the single-lane I/O scheduler: debounced v1 -> dispose flush v1 v2 -> reopen load.
            draftIoScheduler.advanceUntilIdle()
            composeRule.waitForIdle()

            val persisted = app.host.notecardDraftStore.load(accountKey, draftKey)
            assertNotNull("Expected serialized flush to persist latest draft", persisted)
            assertEquals("Base v1 v2", persisted!!.bodyText)
            val _ = composeRule.onNodeWithTag("notecard_editor_body_input")
                .assertTextContains("Base v1 v2", substring = true)

            val _ = app.host.notecardDraftStore.clear(accountKey, draftKey)
        }
    }

    @Test
    fun notecardEditorSavedStateStaysUnder4KiBFor64KiBNotecard30AttachmentsAnd512KiBPaste() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000995")
        val itemId = UUID.fromString("11111111-1111-4111-8111-000000000995")
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000995"),
            name = "Large Catalog Note",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val nearCapAttachments = List(30) { index ->
            NotecardEmbeddedItem(
                extCharIndex = index,
                itemId = UUID(0L, 1000L + index),
                name = "Near Cap Attachment $index",
                description = "Detailed attachment metadata $index",
                assetType = 0,
                invType = 0,
                assetId = UUID(1L, 2000L + index),
                rawInvItemBlock = "x".repeat(4_096),
            )
        }
        val initialText64KiB = "A".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES)
        val pasted512KiB = "P".repeat(524_288)
        val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        val saver = notecardEditModeSaver(
                            findItem = { id -> item.takeIf { it.id == id } },
                            sessionCache = app.host.notecardEditorSessions,
                        )
                        val mode by rememberSaveable(stateSaver = saver) {
                            mutableStateOf<NotecardEditMode?>(
                                NotecardEditMode.Edit(
                                    item = item,
                                    initialText = initialText64KiB,
                                    embeddedItemsBlock = ByteArray(120_000) { 7 },
                                    embeddedItemCount = nearCapAttachments.size,
                                    embeddedItems = nearCapAttachments,
                                ),
                            )
                        }
                        mode?.let { activeMode ->
                            NotecardEditorDialog(
                                host = app.host,
                                mode = activeMode,
                                onSaved = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("notecard_editor_body_input").performTextReplacement(pasted512KiB)
            composeRule.waitForIdle()

            val savedStateMap = registry.performSave()
            val parcelBytes = measureSavedStateParcelBytes(savedStateMap)
            assertTrue(
                "Expected combined saved-instance state under 4096 bytes, got $parcelBytes bytes",
                parcelBytes < 4_096,
            )

            val cached = app.host.notecardEditorSessions.get(notecardEditSessionCacheKey(itemId))
            assertNotNull("Expected active session snapshot in ViewerHost cache", cached)
            assertEquals(pasted512KiB, cached?.body)
            assertEquals(30, cached?.attachments?.size)
        } finally {
            app.host.notecardEditorSessions.clear()
            val _ = app.host.notecardDraftStore.clear(app.host.activeAccountKey(), NotecardDraftKey.Edit(itemId))
        }
    }

    @Test
    fun notecardEditorProcessDeathCacheMissRecoversDraftFromDisk() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.DISCONNECTED)
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000996")
        val itemId = UUID.fromString("11111111-1111-4111-8111-000000000996")
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000996"),
            name = "Process Death Note",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val accountKey = app.host.activeAccountKey()
        val draftKey = NotecardDraftKey.Edit(itemId)
        val _ = app.host.notecardDraftStore.clear(accountKey, draftKey)
        app.host.notecardEditorSessions.clear()

        val draftIoScheduler = TestCoroutineScheduler()
        val draftIoDispatcher = StandardTestDispatcher(draftIoScheduler)

        try {
            NotecardDraftIo.withDispatcherOverrideForTest(draftIoDispatcher) {
                var dismissed = false
                val restorationTester = StateRestorationTester(composeRule)
                restorationTester.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        val saver = notecardEditModeSaver(
                            findItem = { id -> item.takeIf { it.id == id } },
                            sessionCache = app.host.notecardEditorSessions,
                        )
                        var mode by rememberSaveable(stateSaver = saver) {
                            mutableStateOf<NotecardEditMode?>(
                                NotecardEditMode.Edit(
                                    item = item,
                                    initialText = "Original server text",
                                    embeddedItemsBlock = byteArrayOf(1, 2, 3),
                                    embeddedItemCount = 1,
                                    embeddedItems = sampleAttachments().take(1),
                                ),
                            )
                        }
                        mode?.let { activeMode ->
                            NotecardEditorDialog(
                                host = app.host,
                                mode = activeMode,
                                onSaved = {},
                                onDismiss = {
                                    dismissed = true
                                    mode = null
                                },
                            )
                        }
                    }
                }

                composeRule.waitForIdle()
                draftIoScheduler.advanceUntilIdle()
                composeRule.waitForIdle()

                // Edit body and flush draft to disk via debounce.
                composeRule.onNodeWithTag("notecard_editor_body_input")
                    .performTextReplacement("Recovered after process death")
                composeRule.mainClock.advanceTimeBy(1_000L)
                composeRule.waitForIdle()
                draftIoScheduler.advanceUntilIdle()
                composeRule.waitForIdle()

                // Simulate full process death: clear in-memory host cache before restore.
                app.host.notecardEditorSessions.clear()
                restorationTester.emulateSavedInstanceStateRestore()
                composeRule.waitForIdle()
                draftIoScheduler.advanceUntilIdle()
                composeRule.waitForIdle()

                // Unsaved body recovers from NotecardDraftStore cleanly.
                assertFalse("Dialog should remain open when disk draft recovered", dismissed)
                val _ = composeRule.onNodeWithTag("notecard_editor_dialog").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("notecard_editor_body_input")
                    .assertTextContains("Recovered after process death", substring = true)
            }
        } finally {
            app.host.notecardEditorSessions.clear()
            val _ = app.host.notecardDraftStore.clear(accountKey, draftKey)
        }
    }

    @Test
    fun notecardEditorProcessDeathCacheMissWithoutDraftClosesCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.DISCONNECTED)
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000998")
        val itemId = UUID.fromString("11111111-1111-4111-8111-000000000998")
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000998"),
            name = "Process Death Empty Draft Note",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val accountKey = app.host.activeAccountKey()
        val draftKey = NotecardDraftKey.Edit(itemId)
        val _ = app.host.notecardDraftStore.clear(accountKey, draftKey)
        app.host.notecardEditorSessions.clear()

        val draftIoScheduler = TestCoroutineScheduler()
        val draftIoDispatcher = StandardTestDispatcher(draftIoScheduler)

        try {
            NotecardDraftIo.withDispatcherOverrideForTest(draftIoDispatcher) {
                var dismissed = false
                val restorationTester = StateRestorationTester(composeRule)
                restorationTester.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        val saver = notecardEditModeSaver(
                            findItem = { id -> item.takeIf { it.id == id } },
                            sessionCache = app.host.notecardEditorSessions,
                        )
                        var mode by rememberSaveable(stateSaver = saver) {
                            mutableStateOf<NotecardEditMode?>(
                                NotecardEditMode.Edit(
                                    item = item,
                                    initialText = "Unchanged server text",
                                ),
                            )
                        }
                        mode?.let { activeMode ->
                            NotecardEditorDialog(
                                host = app.host,
                                mode = activeMode,
                                onSaved = {},
                                onDismiss = {
                                    dismissed = true
                                    mode = null
                                },
                            )
                        }
                    }
                }

                composeRule.waitForIdle()
                draftIoScheduler.advanceUntilIdle()
                composeRule.waitForIdle()

                // Simulate process death with no unsaved edits (no disk draft) and empty session cache
                // while offline: dialog closes cleanly instead of displaying a blank/stale editor.
                app.host.notecardEditorSessions.clear()
                restorationTester.emulateSavedInstanceStateRestore()
                composeRule.waitForIdle()
                draftIoScheduler.advanceUntilIdle()
                composeRule.waitForIdle()

                assertTrue("Dialog should close cleanly when cache and disk draft are both missing", dismissed)
                composeRule.onNodeWithTag("notecard_editor_dialog").assertDoesNotExist()
            }
        } finally {
            app.host.notecardEditorSessions.clear()
            val _ = app.host.notecardDraftStore.clear(accountKey, draftKey)
        }
    }

    @Test
    fun notecardEditorCleanDismissClearsSessionCacheEntry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000997")
        val itemId = UUID.fromString("11111111-1111-4111-8111-000000000997")
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            assetId = UUID.fromString("22222222-2222-4222-8222-000000000997"),
            name = "Clean Dismiss Note",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val cacheKey = notecardEditSessionCacheKey(itemId)
        app.host.notecardEditorSessions.clear()
        var dismissed = false

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotecardEditorDialog(
                        host = app.host,
                        mode = NotecardEditMode.Edit(
                            item = item,
                            initialText = "Unchanged body",
                        ),
                        onSaved = {},
                        onDismiss = { dismissed = true },
                    )
                }
            }

            composeRule.waitForIdle()
            assertNotNull("Expected session cache to be seeded on open", app.host.notecardEditorSessions.get(cacheKey))

            val _ = composeRule.onNodeWithText("Cancel").performClick()
            composeRule.waitForIdle()

            assertTrue("Expected clean dismiss without unsaved edits", dismissed)
            assertNull("Expected session cache entry cleared on clean dismiss", app.host.notecardEditorSessions.get(cacheKey))
        } finally {
            app.host.notecardEditorSessions.clear()
        }
    }

    private fun measureSavedStateParcelBytes(saved: Map<String, List<Any?>>): Int {
        val bundle = Bundle()
        for ((key, value) in saved) {
            val arrayList = if (value is ArrayList<*>) value else ArrayList(value)
            @Suppress("UNCHECKED_CAST")
            bundle.putSerializable(key, arrayList as ArrayList<Any?>)
        }
        val parcel = Parcel.obtain()
        return try {
            bundle.writeToParcel(parcel, 0)
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }
}
