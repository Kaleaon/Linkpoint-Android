package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp", application = TestLinkpointApp::class)
class ChangeThumbnailSheetRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000001001")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000001002")
    private val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000001003")
    private val texturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000001004")
    private val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000001005")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000001006")
    private val syncedThumbId = UUID.fromString("11111111-2222-4333-8444-555555555555")
    private val legacyThumbId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaaa")
    private val uploadedAssetId = UUID.fromString("bbbbbbbb-cccc-4ddd-8eee-ffffffffffff")

    @Test
    fun resolveOutfitRemoteTextureIdPrioritizesSyncedThumbnailOverLegacyLink() {
        val legacyTexItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000001010"),
            parentId = texturesFolderId,
            name = "Legacy Outfit Snapshot",
            description = "",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            flags = 0,
            assetId = legacyThumbId,
        )
        val legacyLink = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000001011"),
            parentId = outfitFolderId,
            name = "Legacy Outfit Snapshot",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            flags = 0,
            assetId = legacyTexItem.id,
        )
        val outfitWithSynced = InventoryFolder(
            id = outfitFolderId,
            parentId = myOutfitsId,
            name = "Cyber Streetwear",
            typeDefault = 47,
            version = 1,
            thumbnailId = syncedThumbId,
        )
        val outfitLegacyOnly = outfitWithSynced.copy(thumbnailId = null)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                texturesFolderId to InventoryFolder(texturesFolderId, rootId, "Textures", 0, 1),
                outfitFolderId to outfitWithSynced,
            ),
            items = mapOf(
                texturesFolderId to listOf(legacyTexItem),
                outfitFolderId to listOf(legacyLink),
            ),
        )

        assertEquals(syncedThumbId, resolveOutfitRemoteTextureId(outfitWithSynced, inv))
        assertEquals(legacyThumbId, resolveOutfitRemoteTextureId(outfitLegacyOnly, inv))
        assertNull(
            resolveOutfitRemoteTextureId(
                outfitLegacyOnly,
                inv.copy(items = emptyMap()),
            ),
        )
    }

    @Test
    fun changeThumbnailSheetDisplaysApprovedActionsAndTouchTargetsWhenAisSupported() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val outfit = InventoryFolder(
            id = outfitFolderId,
            parentId = myOutfitsId,
            name = "Cyber Streetwear",
            typeDefault = 47,
            version = 1,
            thumbnailId = syncedThumbId,
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChangeThumbnailSheet(
                    host = app.host,
                    target = ChangeThumbnailTarget.OutfitFolder(outfit),
                    onDismiss = {},
                    onStatusMessage = { _, _ -> },
                    aisSupportedOverride = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("change_thumbnail_title").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("change_thumbnail_preview").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("change_thumbnail_sync_caption").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Synced across Second Life viewers").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("change_thumbnail_pick_inventory")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("change_thumbnail_capture_upload")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("change_thumbnail_save_local")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("change_thumbnail_clear")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun changeThumbnailSheetShowsUnavailableCaptionAndAllowsLocalSaveWhenAisUnsupported() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val outfit = InventoryFolder(
            id = outfitFolderId,
            parentId = myOutfitsId,
            name = "OpenSim Look",
            typeDefault = 47,
            version = 1,
            thumbnailId = null,
        )
        var capturedStatus: String? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChangeThumbnailSheet(
                    host = app.host,
                    target = ChangeThumbnailTarget.OutfitFolder(outfit),
                    onDismiss = {},
                    onStatusMessage = { msg, _ -> capturedStatus = msg },
                    aisSupportedOverride = false,
                    onCaptureViewportBitmap = {
                        Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(Color.BLUE)
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("AISv3 thumbnail sync unavailable on this grid · Local preview only")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("change_thumbnail_pick_inventory").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("change_thumbnail_capture_upload").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("change_thumbnail_save_local")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000) { capturedStatus != null }
        assertTrue(capturedStatus?.contains("thumbnail", ignoreCase = true) == true)
    }

    @Test
    fun captureAndUploadShowsFeeQuoteDialogAndNeverChargesWhenCancelled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val outfit = InventoryFolder(
            id = outfitFolderId,
            parentId = myOutfitsId,
            name = "Neon Armor",
            typeDefault = 47,
            version = 1,
            thumbnailId = null,
        )
        val quoteRequests = AtomicInteger(0)
        val confirmCalls = AtomicInteger(0)
        val updateCalls = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChangeThumbnailSheet(
                    host = app.host,
                    target = ChangeThumbnailTarget.OutfitFolder(outfit),
                    onDismiss = {},
                    onStatusMessage = { _, _ -> },
                    aisSupportedOverride = true,
                    onCaptureViewportBitmap = {
                        Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(Color.GREEN)
                        }
                    },
                    onRequestUploadQuote = { name ->
                        val _ = quoteRequests.incrementAndGet()
                        AssetUploadQuote(
                            assetType = "texture",
                            inventoryType = "texture",
                            assetTypeCode = 0,
                            invTypeCode = 0,
                            folderId = texturesFolderId,
                            name = name,
                            description = "Thumbnail",
                            nextOwnerMask = 0x7FFFFFFF,
                            uploaderUrl = "https://sim.example.test/upload/1",
                            uploadPrice = 10,
                        )
                    },
                    onConfirmUpload = { quote, _ ->
                        val _ = confirmCalls.incrementAndGet()
                        AssetUploadResult(
                            assetId = uploadedAssetId,
                            inventoryItemId = UUID.randomUUID(),
                            folderId = quote.folderId,
                            uploadPrice = quote.uploadPrice,
                        )
                    },
                    onUpdateThumbnail = {
                        val _ = updateCalls.incrementAndGet()
                        true
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Step 1: tap Capture & Upload Snapshot -> pick Capture Viewport
        val _ = composeRule.onNodeWithTag("change_thumbnail_capture_upload")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("change_thumbnail_source_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("change_thumbnail_source_viewport").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("change_thumbnail_fee_confirm_dialog")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Guardrail: Fee confirmation dialog MUST appear and confirmUpload MUST NOT be called yet
        val _ = composeRule.onNodeWithTag("change_thumbnail_fee_confirm_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Confirm Thumbnail Upload").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Upload for L$10").assertIsDisplayed()
        assertEquals(1, quoteRequests.get())
        assertEquals(0, confirmCalls.get())
        assertEquals(0, updateCalls.get())

        // Canceling must never charge
        val _ = composeRule.onNodeWithTag("change_thumbnail_fee_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(0, confirmCalls.get())
        assertEquals(0, updateCalls.get())
    }

    @Test
    fun captureAndUploadChargesAndSyncsOnlyAfterExplicitConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val outfit = InventoryFolder(
            id = outfitFolderId,
            parentId = myOutfitsId,
            name = "Neon Armor",
            typeDefault = 47,
            version = 1,
            thumbnailId = null,
        )
        val confirmCalls = AtomicInteger(0)
        var syncedId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChangeThumbnailSheet(
                    host = app.host,
                    target = ChangeThumbnailTarget.OutfitFolder(outfit),
                    onDismiss = {},
                    onStatusMessage = { _, _ -> },
                    aisSupportedOverride = true,
                    onCaptureViewportBitmap = {
                        Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(Color.RED)
                        }
                    },
                    onRequestUploadQuote = { name ->
                        AssetUploadQuote(
                            assetType = "texture",
                            inventoryType = "texture",
                            assetTypeCode = 0,
                            invTypeCode = 0,
                            folderId = texturesFolderId,
                            name = name,
                            description = "Thumbnail",
                            nextOwnerMask = 0x7FFFFFFF,
                            uploaderUrl = "https://sim.example.test/upload/2",
                            uploadPrice = 10,
                        )
                    },
                    onConfirmUpload = { quote, j2cBytes ->
                        val _ = confirmCalls.incrementAndGet()
                        assertTrue(j2cBytes.isNotEmpty())
                        AssetUploadResult(
                            assetId = uploadedAssetId,
                            inventoryItemId = UUID.randomUUID(),
                            folderId = quote.folderId,
                            uploadPrice = quote.uploadPrice,
                        )
                    },
                    onUpdateThumbnail = { newId ->
                        syncedId = newId
                        true
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("change_thumbnail_capture_upload")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("change_thumbnail_source_viewport").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("change_thumbnail_fee_confirm")
                .fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("change_thumbnail_fee_confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { syncedId != null }

        assertEquals(1, confirmCalls.get())
        assertEquals(uploadedAssetId, syncedId)
    }

    @Test
    fun inventoryActionBottomSheetShowsChangeThumbnailForMutableTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val mutableItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000001020"),
            parentId = texturesFolderId,
            name = "Custom Crate",
            description = "",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
            thumbnailId = syncedThumbId,
        )
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                texturesFolderId to InventoryFolder(texturesFolderId, rootId, "Objects", 6, 1),
                trashFolderId to InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
                libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
            ),
            items = mapOf(
                texturesFolderId to listOf(mutableItem),
            ),
        )
        var clickedTarget: InventoryTarget? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(mutableItem),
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
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                    onChangeThumbnail = { clickedTarget = it },
                    aisThumbnailSupportedOverride = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_sheet_header_thumbnail").assertIsDisplayed()
        val changeThumbRow = composeRule.onNodeWithTag("inventory_sheet_change_thumbnail")
        val _ = changeThumbRow.performScrollTo()
        val _ = changeThumbRow.assertIsDisplayed()
        val _ = changeThumbRow.assertHeightIsAtLeast(48.dp)
        val _ = changeThumbRow.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(InventoryTarget.Item(mutableItem), clickedTarget)
    }

    @Test
    fun inventoryActionBottomSheetHidesChangeThumbnailForTrashTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val trashItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000001021"),
            parentId = trashFolderId,
            name = "Discarded Crate",
            description = "",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                trashFolderId to InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
                libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
            ),
            items = mapOf(
                trashFolderId to listOf(trashItem),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(trashItem),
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
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                    onChangeThumbnail = {},
                    aisThumbnailSupportedOverride = true,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_sheet_change_thumbnail").assertDoesNotExist()
    }

    @Test
    fun encodeThumbnailBitmapToJ2cDownscalesOversizedBitmapWithin256PxTarget() {
        val oversized = Bitmap.createBitmap(1024, 768, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(32, 160, 224))
        }
        try {
            val j2cBytes = encodeThumbnailBitmapToJ2c(oversized)
            assertTrue("Encoded J2C payload must be non-empty", j2cBytes.isNotEmpty())
            assertFalse("Caller bitmap must not be recycled by encoder", oversized.isRecycled)

            val decoded = J2kDecoder.decode(j2cBytes)
            assertTrue("Decoded J2C width ${decoded.width} must be <= 256", decoded.width <= 256)
            assertTrue("Decoded J2C height ${decoded.height} must be <= 256", decoded.height <= 256)
        } finally {
            if (!oversized.isRecycled) {
                oversized.recycle()
            }
        }
    }
}
