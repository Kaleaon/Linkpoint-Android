package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OutfitThumbnailProvenance
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OutfitLookbookSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lookbookSheetRendersHeaderFiltersAndMeetsTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var closed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutfitLookbookSheet(
                    host = app.host,
                    onClose = { closed = true },
                    embeddedInSheet = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("outfit_lookbook_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("outfit_lookbook_save_as").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("outfit_lookbook_refresh").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("outfit_lookbook_search_toggle").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("outfit_lookbook_collapse_toggle").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("outfit_lookbook_filter_all").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("outfit_lookbook_filter_pinned").assertHeightIsAtLeast(48.dp)

        // Toggling search opens the search field
        val _ = composeRule.onNodeWithTag("outfit_lookbook_search_toggle").performClick()
        val _ = composeRule.onNodeWithTag("outfit_lookbook_search_field").assertIsDisplayed()

        // Closing invokes onClose
        val _ = composeRule.onNodeWithTag("outfit_lookbook_close").performClick()
        assertTrue(closed)
    }

    @Test
    fun saveOutfitDialogShowsFallbackAndDisablesToggleWhenNoSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var savedName: String? = null
        var savedThumb: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SaveOutfitDialog(
                    host = app.host,
                    candidateThumbnail = null,
                    onDismiss = {},
                    onSave = { name, saveThumb ->
                        savedName = name
                        savedThumb = saveThumb
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("save_outfit_thumbnail_fallback").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("save_outfit_thumbnail_toggle").assertIsNotEnabled()
        composeRule.onNodeWithTag("save_outfit_name_input").performTextInput("Casual Denim")
        val _ = composeRule.onNodeWithTag("save_outfit_confirm").performClick()

        assertEquals("Casual Denim", savedName)
        assertEquals(false, savedThumb)
    }

    @Test
    fun saveOutfitDialogEnablesToggleAndSavesThumbnailWhenCandidatePresent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val candidate = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.DKGRAY)
        }
        var savedName: String? = null
        var savedThumb: Boolean? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SaveOutfitDialog(
                        host = app.host,
                        candidateThumbnail = candidate,
                        onDismiss = {},
                        onSave = { name, saveThumb ->
                            savedName = name
                            savedThumb = saveThumb
                        },
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("save_outfit_thumbnail_preview").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("save_outfit_thumbnail_toggle").assertIsEnabled()
            composeRule.onNodeWithTag("save_outfit_name_input").performTextInput("Cyber Streetwear")
            val _ = composeRule.onNodeWithTag("save_outfit_confirm").performClick()

            assertEquals("Cyber Streetwear", savedName)
            assertEquals(true, savedThumb)
        } finally {
            candidate.recycle()
        }
    }

    @Test
    fun saveOutfitDialogHostDismissesAndReportsStatusOnConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dismissed = false
        var reportedStatus: OutfitStatusMessage? = null

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SaveOutfitDialogHost(
                    visible = true,
                    host = app.host,
                    candidateThumbnail = null,
                    scope = scope,
                    onDismiss = { dismissed = true },
                    onStatus = { reportedStatus = it },
                )
            }
        }

        composeRule.onNodeWithTag("save_outfit_name_input").performTextInput("Evening Coat")
        val _ = composeRule.onNodeWithTag("save_outfit_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertTrue(reportedStatus?.isError == true)
        assertTrue(reportedStatus?.text?.isNotBlank() == true)
    }

    @Test
    fun saveOutfitDialogDisablesConfirmAndPreservesInputWhenConfirmDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var confirmEnabled by mutableStateOf(false)
        var dismissed = false
        var savedName: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SaveOutfitDialog(
                    host = app.host,
                    candidateThumbnail = null,
                    confirmEnabled = confirmEnabled,
                    onDismiss = { dismissed = true },
                    onSave = { name, _ -> savedName = name },
                )
            }
        }

        composeRule.onNodeWithTag("save_outfit_name_input").performTextInput("Rainy Day Trench")
        val _ = composeRule.onNodeWithTag("save_outfit_confirm").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("save_outfit_confirm").performClick()
        composeRule.waitForIdle()

        assertNull(savedName)
        assertFalse(dismissed)
        val _ = composeRule.onNodeWithTag("save_outfit_name_input").assertTextContains("Rainy Day Trench")

        confirmEnabled = true
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("save_outfit_confirm").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals("Rainy Day Trench", savedName)
    }

    @Test
    fun saveOutfitDialogHostBlocksDismissAndPreservesInputWhenConfirmDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dismissed = false
        var reportedStatus: OutfitStatusMessage? = null

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SaveOutfitDialogHost(
                    visible = true,
                    host = app.host,
                    candidateThumbnail = null,
                    scope = scope,
                    confirmEnabled = false,
                    onDismiss = { dismissed = true },
                    onStatus = { reportedStatus = it },
                )
            }
        }

        composeRule.onNodeWithTag("save_outfit_name_input").performTextInput("Evening Coat")
        val _ = composeRule.onNodeWithTag("save_outfit_confirm").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("save_outfit_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(dismissed)
        assertNull(reportedStatus)
        val _ = composeRule.onNodeWithTag("save_outfit_name_input")
            .assertIsDisplayed()
            .assertTextContains("Evening Coat")
    }

    @Test
    fun extractSavedOutfitFolderIdOnlyReturnsIdForSuccessAndPartialFailure() {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        assertEquals(id1, extractSavedOutfitFolderId(SaveOutfitResult.Success(id1, "Look 1", 5)))
        assertEquals(id2, extractSavedOutfitFolderId(SaveOutfitResult.PartialFailure(id2, "Look 2", 4, 1)))
        assertNull(extractSavedOutfitFolderId(SaveOutfitResult.Failed(app.linkpoint.core.model.SessionNoticeReason.CofLoadFailedBeforeSave)))
        assertNull(extractSavedOutfitFolderId(SaveOutfitResult.NotConnected))
        assertFalse(SaveOutfitResult.Failed(app.linkpoint.core.model.SessionNoticeReason.CofLoadFailedBeforeSave).isSuccess)
    }

    @Test
    fun lookbookOutfitExpandRowExposesLocalizedExpandableStateSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000a01")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000a02")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000a03")
        val inventoryField = app.host.session.javaClass.getDeclaredField("_inventory")
        inventoryField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val inventoryFlow = inventoryField.get(app.host.session) as MutableStateFlow<InventoryState>
        val previous = inventoryFlow.value
        try {
            inventoryFlow.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    outfitId to InventoryFolder(outfitId, myOutfitsId, "Casual Denim", 47, 1),
                ),
                items = mapOf(outfitId to emptyList()),
                loaded = setOf(rootId, myOutfitsId, outfitId),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = app.host,
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }
            composeRule.waitForIdle()

            val expandedState = app.getString(UiComponentsR.string.a11y_state_expanded)
            val collapsedState = app.getString(UiComponentsR.string.a11y_state_collapsed)
            val rowNode = composeRule.onNodeWithTag("lookbook_outfit_expand_$outfitId")

            assertEquals(
                collapsedState,
                rowNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )
            val _ = rowNode.performClick()
            composeRule.waitForIdle()
            assertEquals(
                expandedState,
                rowNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )
            val _ = rowNode.performClick()
            composeRule.waitForIdle()
            assertEquals(
                collapsedState,
                rowNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )
        } finally {
            inventoryFlow.value = previous
        }
    }

    @Test
    fun thumbnailBoxPreservesLocalOverrideAndRefreshesWhenRemoteAssetChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000b01")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000b00")
        val remoteAssetA = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val remoteAssetB = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val localBmp = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
        }
        val fetchCount = AtomicInteger(0)
        val remoteTextureB = solidRgbaTexture(width = 16, height = 12, r = 0, g = 0, b = 255)
        var folderState by mutableStateOf(
            InventoryFolder(
                id = outfitId,
                parentId = myOutfitsId,
                name = "Override Outfit",
                typeDefault = 47,
                version = 1,
                thumbnailId = remoteAssetA,
            ),
        )
        var revision by mutableLongStateOf(0L)

        try {
            assertTrue(
                app.host.saveOutfitThumbnail(
                    folderId = outfitId,
                    bitmap = localBmp,
                    overriddenRemoteAssetId = remoteAssetA,
                ),
            )
            revision = app.host.outfitThumbnailRevision.value

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookThumbnailBox(
                        host = app.host,
                        folder = folderState,
                        isActive = false,
                        isPinned = false,
                        thumbnailRevision = revision,
                        itemCount = 3,
                        onTogglePin = {},
                        pinButtonTestTag = "pin_$outfitId",
                        activeBadgeTestTag = "active_$outfitId",
                        fetchRemoteTexture = { id ->
                            fetchCount.incrementAndGet()
                            if (id == remoteAssetB) remoteTextureB else null
                        },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("outfit_thumb_image_$outfitId")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(0, fetchCount.get())
            assertEquals(
                OutfitThumbnailProvenance.LocalOverride(remoteAssetA),
                app.host.outfitLookbookStore.loadThumbnailProvenance(app.host.activeAccountKey(), outfitId),
            )

            // Updating folder.thumbnailId to a new remote UUID fetches and replaces cache as Synced.
            composeRule.runOnUiThread {
                folderState = folderState.copy(thumbnailId = remoteAssetB)
            }
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                app.host.outfitLookbookStore.loadThumbnailProvenance(
                    app.host.activeAccountKey(),
                    outfitId,
                ) == OutfitThumbnailProvenance.Synced(remoteAssetB)
            }
            assertEquals(1, fetchCount.get())
            val _ = composeRule.onNodeWithTag("outfit_thumb_image_$outfitId").assertIsDisplayed()
        } finally {
            val _ = app.host.deleteOutfitThumbnail(outfitId)
            localBmp.recycle()
        }
    }

    @Test
    fun thumbnailBoxEvictsClearedSyncedCacheButKeepsLocalPreviewWhenRemoteIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val syncedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000b02")
        val localOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000b03")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000b00")
        val remoteAssetA = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val bmp = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
        }
        var syncedFolder by mutableStateOf(
            InventoryFolder(
                id = syncedOutfitId,
                parentId = myOutfitsId,
                name = "Synced Outfit",
                typeDefault = 47,
                version = 1,
                thumbnailId = null,
            ),
        )
        val localFolder = InventoryFolder(
            id = localOutfitId,
            parentId = myOutfitsId,
            name = "Local Preview Outfit",
            typeDefault = 47,
            version = 1,
            thumbnailId = null,
        )

        try {
            assertTrue(app.host.saveSyncedOutfitThumbnail(syncedOutfitId, remoteAssetA, bmp))
            assertTrue(
                app.host.saveOutfitThumbnail(
                    folderId = localOutfitId,
                    bitmap = bmp,
                    overriddenRemoteAssetId = remoteAssetA,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    androidx.compose.foundation.layout.Column {
                        OutfitLookbookThumbnailBox(
                            host = app.host,
                            folder = syncedFolder,
                            isActive = false,
                            isPinned = false,
                            thumbnailRevision = 1L,
                            itemCount = 2,
                            onTogglePin = {},
                            pinButtonTestTag = "pin_$syncedOutfitId",
                            activeBadgeTestTag = "active_$syncedOutfitId",
                            fetchRemoteTexture = { null },
                        )
                        OutfitLookbookThumbnailBox(
                            host = app.host,
                            folder = localFolder,
                            isActive = false,
                            isPinned = false,
                            thumbnailRevision = 1L,
                            itemCount = 2,
                            onTogglePin = {},
                            pinButtonTestTag = "pin_$localOutfitId",
                            activeBadgeTestTag = "active_$localOutfitId",
                            fetchRemoteTexture = { null },
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                !app.host.outfitLookbookStore.hasThumbnail(app.host.activeAccountKey(), syncedOutfitId) &&
                    composeRule.onAllNodesWithTag("outfit_thumb_image_$localOutfitId")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("outfit_thumb_fallback_$syncedOutfitId").assertIsDisplayed()
            assertFalse(app.host.outfitLookbookStore.hasThumbnail(app.host.activeAccountKey(), syncedOutfitId))
            val _ = composeRule.onNodeWithTag("outfit_thumb_image_$localOutfitId").assertIsDisplayed()
            assertTrue(app.host.outfitLookbookStore.hasThumbnail(app.host.activeAccountKey(), localOutfitId))
        } finally {
            val _ = app.host.deleteOutfitThumbnail(syncedOutfitId)
            val _ = app.host.deleteOutfitThumbnail(localOutfitId)
            bmp.recycle()
        }
    }

    @Test
    fun thumbnailBoxResolvesLegacyTextureLinkWhenTargetFolderLoadsLater() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000c01")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000c02")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000c03")
        val texturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000c04")
        val legacyTextureAssetId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val targetTextureItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000c10"),
            parentId = texturesFolderId,
            name = "Legacy Snapshot",
            description = "",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            flags = 0,
            assetId = legacyTextureAssetId,
        )
        val linkInOutfit = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000c11"),
            parentId = outfitId,
            name = "Legacy Snapshot Link",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            flags = 0,
            assetId = targetTextureItem.id,
        )
        val outfitFolder = InventoryFolder(
            id = outfitId,
            parentId = myOutfitsId,
            name = "Legacy Link Outfit",
            typeDefault = 47,
            version = 1,
            thumbnailId = null,
        )
        val inventoryField = app.host.session.javaClass.getDeclaredField("_inventory")
        inventoryField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val inventoryFlow = inventoryField.get(app.host.session) as MutableStateFlow<InventoryState>
        val previous = inventoryFlow.value
        val fetchedIds = mutableListOf<UUID>()
        val legacyTexture = solidRgbaTexture(width = 16, height = 12, r = 255, g = 128, b = 0)

        try {
            // Initially only the outfit folder is loaded; target Textures folder is NOT loaded yet.
            inventoryFlow.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    texturesFolderId to InventoryFolder(texturesFolderId, rootId, "Textures", 0, 1),
                    outfitId to outfitFolder,
                ),
                items = mapOf(outfitId to listOf(linkInOutfit)),
                loaded = setOf(rootId, myOutfitsId, outfitId),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookThumbnailBox(
                        host = app.host,
                        folder = outfitFolder,
                        isActive = false,
                        isPinned = false,
                        thumbnailRevision = 0L,
                        itemCount = 1,
                        onTogglePin = {},
                        pinButtonTestTag = "pin_$outfitId",
                        activeBadgeTestTag = "active_$outfitId",
                        fetchRemoteTexture = { id ->
                            fetchedIds.add(id)
                            if (id == legacyTextureAssetId) legacyTexture else null
                        },
                    )
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_thumb_fallback_$outfitId").assertIsDisplayed()
            assertTrue(fetchedIds.isEmpty())

            // Now the target Textures folder finishes loading asynchronously.
            inventoryFlow.value = inventoryFlow.value.copy(
                items = inventoryFlow.value.items + (texturesFolderId to listOf(targetTextureItem)),
                loaded = inventoryFlow.value.loaded + texturesFolderId,
            )

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("outfit_thumb_image_$outfitId")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(listOf(legacyTextureAssetId), fetchedIds)
            val _ = composeRule.onNodeWithTag("outfit_thumb_image_$outfitId").assertIsDisplayed()
        } finally {
            inventoryFlow.value = previous
            val _ = app.host.deleteOutfitThumbnail(outfitId)
        }
    }

    @Test
    fun lookbookPanelHeaderWrapsActionsBelowTitleAt360dpAndLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(360.dp)) {
                        OutfitLookbookSheet(
                            host = app.host,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithTag("outfit_lookbook_close")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val saveAsBounds = composeRule.onNodeWithTag("outfit_lookbook_save_as")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val searchBounds = composeRule.onNodeWithTag("outfit_lookbook_search_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val collapseBounds = composeRule.onNodeWithTag("outfit_lookbook_collapse_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue("Expected Save As action below header close row", saveAsBounds.top >= closeBounds.bottom - 1.dp)
        assertTrue("Expected non-zero search toggle width", searchBounds.width >= 48.dp)
        assertTrue("Expected non-zero collapse toggle width", collapseBounds.width >= 48.dp)
        assertTrue("Expected non-zero close button width", closeBounds.width >= 48.dp)
        assertTrue("Expected non-zero close button height", closeBounds.height >= 48.dp)
    }

    @Test
    fun lookbookSheetColorSwatchFilterRanksMatchingOutfitsAndMatchColorFallsBackGracefully() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000c01")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000c02")
        val emeraldId = UUID.fromString("00000000-0000-4000-8000-000000000c03")
        val crimsonId = UUID.fromString("00000000-0000-4000-8000-000000000c04")
        val inventoryField = app.host.session.javaClass.getDeclaredField("_inventory")
        inventoryField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val inventoryFlow = inventoryField.get(app.host.session) as MutableStateFlow<InventoryState>
        val previous = inventoryFlow.value
        val accountScope = app.host.activeAccountKey()
        try {
            inventoryFlow.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    emeraldId to InventoryFolder(emeraldId, myOutfitsId, "Emerald Gala", 47, 1),
                    crimsonId to InventoryFolder(crimsonId, myOutfitsId, "Crimson Velvet", 47, 1),
                ),
                items = mapOf(
                    emeraldId to emptyList(),
                    crimsonId to emptyList(),
                ),
                loaded = setOf(rootId, myOutfitsId, emeraldId, crimsonId),
            )
            app.host.outfitLookbookStore.saveOutfitDominantColors(
                accountScope = accountScope,
                folderId = emeraldId,
                colors = listOf(0xFF00A572.toInt()),
                fallbackName = "Emerald Gala",
            )
            app.host.outfitLookbookStore.saveOutfitDominantColors(
                accountScope = accountScope,
                folderId = crimsonId,
                colors = listOf(0xFF93000A.toInt()),
                fallbackName = "Crimson Velvet",
            )
            app.host.refreshOutfitLookbookState()

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = app.host,
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("outfit_lookbook_color_filter_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfit_lookbook_match_color").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("outfit_lookbook_color_swatch_emerald").assertHeightIsAtLeast(48.dp)

            // Selecting Deep Emerald filters to Emerald Gala and hides Crimson Velvet
            val _ = composeRule.onNodeWithTag("outfit_lookbook_color_swatch_emerald").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_card_$emeraldId").assertIsDisplayed()
            assertTrue(
                composeRule.onAllNodesWithTag("lookbook_outfit_card_$crimsonId")
                    .fetchSemanticsNodes().isEmpty(),
            )
            val _ = composeRule.onNodeWithTag("lookbook_outfit_palette_$emeraldId").assertIsDisplayed()

            // Clicking Match Color without camera hardware/permission opens fallback/manual picker
            val _ = composeRule.onNodeWithTag("outfit_lookbook_match_color").performClick()
            composeRule.waitForIdle()
            val manualDialogOpen = composeRule.onAllNodesWithTag("manual_color_swatch_picker_dialog")
                .fetchSemanticsNodes().isNotEmpty()
            val cameraDialogOpen = composeRule.onAllNodesWithTag("camera_color_eyedropper_dialog")
                .fetchSemanticsNodes().isNotEmpty()
            assertTrue("Match Color must open camera eyedropper or manual swatch picker", manualDialogOpen || cameraDialogOpen)
        } finally {
            inventoryFlow.value = previous
            app.host.deleteOutfitLookbookEntry(emeraldId)
            app.host.deleteOutfitLookbookEntry(crimsonId)
        }
    }

    @Test
    fun lookbookSheetHygieneDrawerShowsReportAndRequiresConfirmationBeforeClean() {
        val emptyOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000d03")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000d02")
        val emptyFolder = InventoryFolder(emptyOutfitId, myOutfitsId, "Empty Draft", 47, 1)
        var deleteEmptyCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WardrobeHygieneDrawer(
                    report = app.linkpoint.viewer.data.WardrobeHygieneReport(
                        emptyFolders = listOf(emptyFolder),
                        isCrawlComplete = true,
                    ),
                    isConnected = true,
                    isCleaning = false,
                    onClose = {},
                    onConfirmCleanBrokenLinks = {},
                    onConfirmDeleteEmptyFolders = { deleteEmptyCount += it.size },
                    onConfirmCleanAll = { _, folders -> deleteEmptyCount += folders.size },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_drawer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_broken").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_duplicates").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_unworn").assertIsDisplayed()

        // Review & Clean must open explicit confirmation dialog before any delete runs
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_review_clean_btn").performScrollTo()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_review_clean_btn").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_review_clean_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(0, deleteEmptyCount)
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_confirm_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_confirm_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(0, deleteEmptyCount)
        assertTrue(
            composeRule.onAllNodesWithTag("wardrobe_hygiene_confirm_body")
                .fetchSemanticsNodes().isEmpty(),
        )

        // Confirming executes the cleanup callback
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_review_clean_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()
        assertEquals(1, deleteEmptyCount)
    }

    @Test
    fun wardrobeHygieneDrawerRendersUnderPressWithBadgeRowsAndConfirmationFlow() {
        val emptyOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000e03")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000e02")
        val emptyFolder = InventoryFolder(emptyOutfitId, myOutfitsId, "Press Empty Draft", 47, 1)
        var deleteEmptyCount = 0
        var closed = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
            ) {
                WardrobeHygieneDrawer(
                    report = app.linkpoint.viewer.data.WardrobeHygieneReport(
                        emptyFolders = listOf(emptyFolder),
                        isCrawlComplete = true,
                    ),
                    isConnected = true,
                    isCleaning = false,
                    onClose = { closed = true },
                    onConfirmCleanBrokenLinks = {},
                    onConfirmDeleteEmptyFolders = { deleteEmptyCount += it.size },
                    onConfirmCleanAll = { _, folders -> deleteEmptyCount += folders.size },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_drawer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_issue_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_broken").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_duplicates").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_unworn").assertIsDisplayed()

        // Expanding Empty Folders reveals the per-category cleanup button and confirmation flow
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_empty").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_clean_empty_btn").performScrollTo()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_clean_empty_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_confirm_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_confirm_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(0, deleteEmptyCount)

        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_clean_empty_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()
        assertEquals(1, deleteEmptyCount)

        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_close").performClick()
        assertTrue(closed)
    }

    @Test
    fun wardrobeHygieneDrawerShowsScanActionWhileIncompleteAndClearsNoticeWhenComplete() {
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000f01")
        val brokenLink = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000f02"),
            parentId = outfitId,
            name = "Deleted Hat",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            assetId = UUID.fromString("00000000-0000-4000-8000-000000000f99"),
        )
        val brokenEntry = app.linkpoint.core.inventory.BrokenLinkEntry(
            linkItem = brokenLink,
            missingTargetId = brokenLink.assetId,
            isFolderLink = false,
            parentFolderId = outfitId,
            parentFolderName = "Broken Look",
            folderBreadcrumb = "My Outfits > Broken Look",
            isInCurrentOutfit = false,
            isInLibrary = false,
            isInMyOutfits = true,
            reason = app.linkpoint.core.inventory.BrokenLinkReason.TARGET_MISSING,
            isInTrash = false,
        )
        var report by mutableStateOf(
            app.linkpoint.viewer.data.WardrobeHygieneReport(isCrawlComplete = false),
        )
        var crawling by mutableStateOf(false)
        var scanClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WardrobeHygieneDrawer(
                    report = report,
                    isConnected = true,
                    isCleaning = false,
                    onClose = {},
                    onConfirmCleanBrokenLinks = {},
                    onConfirmDeleteEmptyFolders = {},
                    onConfirmCleanAll = { _, _ -> },
                    isCrawling = crawling,
                    onScanRemainingFolders = { scanClicks += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_crawl_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_scan_remaining_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertEquals(1, scanClicks)

        // While crawling, scan button disables.
        composeRule.runOnIdle { crawling = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_scan_remaining_btn").assertIsNotEnabled()

        // Once full scan completes, notice and scan button clear and broken links surface.
        composeRule.runOnIdle {
            crawling = false
            report = app.linkpoint.viewer.data.WardrobeHygieneReport(
                brokenLinks = listOf(brokenEntry),
                isCrawlComplete = true,
            )
        }
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithTag("wardrobe_hygiene_crawl_notice")
                .fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithTag("wardrobe_hygiene_scan_remaining_btn")
                .fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_broken").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_clean_broken_btn").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun wardrobeHygieneDrawerDisplaysCategoryBreadcrumbsForNestedOutfitsAndKeepsRootUnprefixed() {
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000f50")
        val formalCatId = UUID.fromString("00000000-0000-4000-8000-000000000f51")
        val casualCatId = UUID.fromString("00000000-0000-4000-8000-000000000f52")
        val rootEmptyId = UUID.fromString("00000000-0000-4000-8000-000000000f53")
        val nestedEmptyId = UUID.fromString("00000000-0000-4000-8000-000000000f54")
        val rootDupId = UUID.fromString("00000000-0000-4000-8000-000000000f55")
        val nestedDupId = UUID.fromString("00000000-0000-4000-8000-000000000f56")

        val rootEmpty = InventoryFolder(rootEmptyId, myOutfitsId, "Root Draft", 47, 1)
        val nestedEmpty = InventoryFolder(nestedEmptyId, formalCatId, "Gala Draft", 47, 1)
        val rootDup = InventoryFolder(rootDupId, myOutfitsId, "Black Tie", 47, 1)
        val nestedDup = InventoryFolder(nestedDupId, casualCatId, "Black Tie", 47, 1)

        val report = app.linkpoint.viewer.data.WardrobeHygieneReport(
            emptyFolders = listOf(nestedEmpty, rootEmpty),
            duplicateGroups = listOf(
                app.linkpoint.viewer.data.DuplicateOutfitGroup(
                    folders = listOf(rootDup, nestedDup),
                    targetItemCount = 2,
                ),
            ),
            unwornOutfits = listOf(
                app.linkpoint.viewer.data.UnwornOutfitEntry(
                    folder = nestedEmpty,
                    wearCount = 0,
                    lastWornAtMs = null,
                    daysSinceWorn = null,
                ),
                app.linkpoint.viewer.data.UnwornOutfitEntry(
                    folder = rootEmpty,
                    wearCount = 0,
                    lastWornAtMs = null,
                    daysSinceWorn = null,
                ),
            ),
            isCrawlComplete = true,
            relativePathsByFolderId = mapOf(
                nestedEmptyId to "Formal / Evening",
                nestedDupId to "Casual",
            ),
        )

        val deletedIds = ArrayList<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WardrobeHygieneDrawer(
                    report = report,
                    isConnected = true,
                    isCleaning = false,
                    onClose = {},
                    onConfirmCleanBrokenLinks = {},
                    onConfirmDeleteEmptyFolders = { folders ->
                        val _ = deletedIds.addAll(folders.map { it.id })
                    },
                    onConfirmCleanAll = { _, folders ->
                        val _ = deletedIds.addAll(folders.map { it.id })
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Empty folders section: nested outfit has breadcrumb prefix, root outfit is unprefixed.
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_empty").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Formal / Evening / Gala Draft").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Root Draft").assertIsDisplayed()

        // Confirming empty folder cleanup passes only the real outfit folders.
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_clean_empty_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_confirm_ok").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(nestedEmptyId, rootEmptyId), deletedIds)

        // Duplicates section: root outfit unprefixed, nested outfit prefixed with category path.
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_duplicates").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Black Tie, Casual / Black Tie", substring = true).assertIsDisplayed()

        // Unworn section: nested outfit prefixed, root outfit unprefixed.
        val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_unworn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Formal / Evening / Gala Draft — ", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Root Draft — ", substring = true).assertIsDisplayed()
    }

    @Test
    fun resolveOutfitRemoteTextureIdSkipsBomSentinelsButKeepsBlankAndInvisible() {
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000d01")
        val legacyAssetId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        fun folder(thumbnailId: UUID?) = InventoryFolder(
            id = outfitId,
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000d02"),
            name = "Sentinel Outfit",
            typeDefault = 47,
            version = 1,
            thumbnailId = thumbnailId,
        )
        fun inventoryWithLegacy(assetId: UUID) = InventoryState(
            rootId = UUID.fromString("00000000-0000-4000-8000-000000000d03"),
            folders = mapOf(outfitId to folder(null)),
            items = mapOf(
                outfitId to listOf(
                    InventoryItem(
                        id = UUID.fromString("00000000-0000-4000-8000-000000000d10"),
                        parentId = outfitId,
                        name = "Legacy Snapshot",
                        description = "",
                        assetType = InventoryActionLogic.ASSET_TEXTURE,
                        invType = 0,
                        flags = 0,
                        assetId = assetId,
                    ),
                ),
            ),
            loaded = setOf(outfitId),
        )

        // A BoM synced thumbnail names no texture (parseLlsdThumbnailId
        // semantics): resolution falls through to the legacy texture.
        assertEquals(
            legacyAssetId,
            resolveOutfitRemoteTextureId(
                folder(AvatarTextureSlots.BOM_HEAD),
                inventoryWithLegacy(legacyAssetId),
            ),
        )
        // BoM in both slots resolves to no remote texture, never a fetch
        // or synced-cache save under the sentinel id.
        assertNull(
            resolveOutfitRemoteTextureId(
                folder(AvatarTextureSlots.BOM_UPPER),
                inventoryWithLegacy(AvatarTextureSlots.BOM_AUX3),
            ),
        )
        // Blank/invisible stay real thumbnail textures.
        assertEquals(
            FaceAppearance.BLANK_ID,
            resolveOutfitRemoteTextureId(folder(FaceAppearance.BLANK_ID), inventoryWithLegacy(legacyAssetId)),
        )
        assertEquals(
            AvatarTextureSlots.IMG_INVISIBLE,
            resolveOutfitRemoteTextureId(
                folder(AvatarTextureSlots.IMG_INVISIBLE),
                inventoryWithLegacy(legacyAssetId),
            ),
        )
    }

    @Test
    fun lookbookSheetOfflineEntryDoesNotFetchAndLoadsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000e01")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000e02")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000e03")
        val requestedBodies = CopyOnWriteArrayList<String>()
        val recordingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                requestedBodies.add(text)
                val ids = listOf(cofId, myOutfitsId).filter { text.contains(it.toString(), ignoreCase = true) }
                return folderDescendentsResponse(ids)
            }
        }
        val prevHttp = swapSessionHttp(session, recordingHttp)
        val prevAgentId = setSessionAgentId(session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        val prevInv = setSessionInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                ),
                items = emptyMap(),
                loaded = setOf(rootId),
            ),
        )
        try {
            setSessionConnectionState(session, ConnectionState.DISCONNECTED)
            setSessionCapabilities(session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = app.host,
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }
            composeRule.waitForIdle()

            assertTrue("Offline Lookbook entry must not fetch folders", requestedBodies.isEmpty())
            composeRule.onNodeWithTag("outfit_lookbook_status_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("outfit_lookbook_refresh").assertIsNotEnabled()

            // Reconnecting enables refresh and loads COF + My Outfits automatically.
            composeRule.runOnUiThread {
                setSessionConnectionState(session, ConnectionState.CONNECTED)
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                cofId in session.inventory.value.loaded && myOutfitsId in session.inventory.value.loaded
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("outfit_lookbook_refresh").assertIsEnabled()
            assertTrue(
                "Reconnect must fetch COF and My Outfits",
                requestedBodies.any {
                    it.contains(cofId.toString(), ignoreCase = true) &&
                        it.contains(myOutfitsId.toString(), ignoreCase = true)
                },
            )
        } finally {
            val _ = setSessionInventory(session, prevInv)
            val _ = setSessionAgentId(session, prevAgentId)
            val _ = swapSessionHttp(session, prevHttp)
            setSessionCapabilities(session, emptyMap())
            setSessionConnectionState(session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun lookbookSheetSurfacesInitialFolderFetchErrorAndManualRefreshRecovers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000f01")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000f02")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000f03")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000f04")
        val shouldFail = AtomicBoolean(true)
        val requestedBodies = CopyOnWriteArrayList<String>()
        val toggleHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(503, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                requestedBodies.add(text)
                if (shouldFail.get()) {
                    return HttpResponse(503, ByteArray(0))
                }
                val ids = listOf(cofId, myOutfitsId, outfitId).filter { text.contains(it.toString(), ignoreCase = true) }
                return folderDescendentsResponse(ids)
            }
        }
        val prevHttp = swapSessionHttp(session, toggleHttp)
        val prevAgentId = setSessionAgentId(session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        val prevInv = setSessionInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    outfitId to InventoryFolder(outfitId, myOutfitsId, "Cyber Streetwear", 47, 1),
                ),
                items = mapOf(outfitId to emptyList()),
                loaded = setOf(rootId, outfitId),
            ),
        )
        try {
            setSessionConnectionState(session, ConnectionState.CONNECTED)
            setSessionCapabilities(session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = app.host,
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }

            // Initial folder load failure must surface a visible non-blank error banner.
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("outfit_lookbook_status_banner")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("outfit_lookbook_status_banner").assertIsDisplayed()

            // Expand outfit card so manual refresh must also include expanded outfits.
            val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$outfitId").performClick()
            composeRule.waitForIdle()

            // Allow requests to succeed and tap manual refresh.
            requestedBodies.clear()
            shouldFail.set(false)
            val _ = composeRule.onNodeWithTag("outfit_lookbook_refresh").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                cofId in session.inventory.value.loaded && myOutfitsId in session.inventory.value.loaded
            }
            composeRule.waitForIdle()

            // Error banner is cleared and COF, My Outfits, and expanded outfit were all refreshed.
            composeRule.onNodeWithTag("outfit_lookbook_status_banner").assertDoesNotExist()
            assertTrue(
                "Manual refresh must request COF, My Outfits, and expanded outfit folders",
                requestedBodies.any {
                    it.contains(cofId.toString(), ignoreCase = true) &&
                        it.contains(myOutfitsId.toString(), ignoreCase = true) &&
                        it.contains(outfitId.toString(), ignoreCase = true)
                },
            )
        } finally {
            val _ = setSessionInventory(session, prevInv)
            val _ = setSessionAgentId(session, prevAgentId)
            val _ = swapSessionHttp(session, prevHttp)
            setSessionCapabilities(session, emptyMap())
            setSessionConnectionState(session, ConnectionState.DISCONNECTED)
        }
    }

    private fun setSessionInventory(session: ViewerSession, state: InventoryState): InventoryState {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val prev = flow.value
        flow.value = state
        return prev
    }

    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun setSessionCapabilities(session: ViewerSession, caps: Map<String, String>) {
        val field = ViewerSession::class.java.getDeclaredField("_capabilities")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<Map<String, String>>
        flow.value = caps
    }

    private fun setSessionAgentId(session: ViewerSession, agentId: UUID?): UUID? {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        val prev = field.get(session) as UUID?
        field.set(session, agentId)
        return prev
    }

    private fun swapSessionHttp(session: ViewerSession, newHttp: Http): Http {
        val field = ViewerSession::class.java.getDeclaredField("http")
        field.isAccessible = true
        val prev = field.get(session) as Http
        field.set(session, newHttp)
        return prev
    }

    private fun folderDescendentsResponse(folderIds: Collection<UUID>): HttpResponse {
        val payload = mapOf(
            "folders" to folderIds.map { folderId ->
                mapOf(
                    "folder_id" to folderId,
                    "version" to 1,
                    "descendents" to 0,
                    "categories" to emptyList<Any>(),
                    "items" to emptyList<Any>(),
                )
            },
        )
        return HttpResponse(200, Llsd.toXml(payload).toByteArray())
    }

    private fun solidRgbaTexture(
        width: Int,
        height: Int,
        r: Int,
        g: Int,
        b: Int,
    ): TextureData {
        val rgba = ByteArray(width * height * 4)
        var i = 0
        while (i < rgba.size) {
            rgba[i] = r.toByte()
            rgba[i + 1] = g.toByte()
            rgba[i + 2] = b.toByte()
            rgba[i + 3] = 0xFF.toByte()
            i += 4
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = false,
            levels = listOf(rgba),
        )
    }
}
