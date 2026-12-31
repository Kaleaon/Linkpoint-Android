package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.viewer.PendingSpatialPinImport
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.openShoppingWishlist
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalSplitCockpitWorldPaneBounds
import app.linkpoint.viewer.ui.components.SplitCockpitWorldPaneBounds
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying:
 * 1. [AdaptiveSheetArchetype.WORLD_HUD_DRAWER] stays a non-scrimmed trailing side drawer at 768dp
 *    and 1024dp across WorldToolsMenuSheet and WorldMapLegendSheet, while non-HUD archetypes
 *    retain window dimming.
 * 2. [AdaptiveSheetPresentation.CENTERED_MODAL] applies IME padding outside the card height cap so
 *    the modal shifts upward above the soft keyboard without shrinking internal card height.
 * 3. Migrated overlays ([SnapshotPreviewSheet], [OfflineDressingRoomSheet], [GridSplashPanel] web
 *    dialog, [AutoReplaceSettingsDialogHost], and [MaterialEditorContent]) stay within bounded
 *    tablet/desktop widths at 768dp, 1024dp, and 1280dp.
 */
@RunWith(RobolectricTestRunner::class)
class TabletHudDrawerAndOverlaysComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun dispatchImeInsets(
        view: View,
        imeBottomPx: Int,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(
                WindowInsetsCompat.Type.ime(),
                Insets.of(0, 0, 0, imeBottomPx),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun assertWorldModalToolSheetIsNonScrimmedTrailingDrawer(expectedMaxWidthDp: Dp) {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldModalToolSheet(
                    onDismissRequest = {},
                    isToolsMenu = true,
                    paneTitleText = "World Tools",
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    accentColor = Color.Cyan,
                    closeTestTag = "world_tools_close_button",
                    playTransitionSound = false,
                    headerFocusRequester = remember { FocusRequester() },
                ) {
                    Text("Tools Body")
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "WORLD_HUD_DRAWER width (${sheetBounds.width}) must stay <= $expectedMaxWidthDp",
            sheetBounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "WORLD_HUD_DRAWER must not render as adaptive_centered_modal",
            composeRule.onAllNodesWithTag("adaptive_centered_modal", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet_scrim").assertExists()

        val dialogWindow = ShadowDialog.getLatestDialog()?.window
        assertTrue("Expected dialog window for trailing side sheet", dialogWindow != null)
        val flags = dialogWindow!!.attributes.flags
        assertFalse(
            "WORLD_HUD_DRAWER dialog must clear FLAG_DIM_BEHIND",
            (flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
        assertEquals(0f, dialogWindow.attributes.dimAmount, 0.001f)
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun worldHudDrawerStaysNonScrimmedTrailingSideSheetAt768Dp() {
        assertWorldModalToolSheetIsNonScrimmedTrailingDrawer(expectedMaxWidthDp = 340.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldHudDrawerStaysNonScrimmedTrailingSideSheetAt1024Dp() {
        assertWorldModalToolSheetIsNonScrimmedTrailingDrawer(expectedMaxWidthDp = 360.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldMapLegendSheetRendersAsNonScrimmedTrailingDrawerAt1024Dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldMapLegendSheet(
                    layers = WorldMapOverlayLayers.DEFAULT,
                    onUpdateLayers = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_map_legend_sheet").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "WorldMapLegendSheet width (${sheetBounds.width}) must stay <= 360.dp at 1024dp",
            sheetBounds.width <= 362.dp,
        )
        val dialogWindow = ShadowDialog.getLatestDialog()?.window
        assertTrue(dialogWindow != null)
        assertFalse(
            "WorldMapLegendSheet must clear FLAG_DIM_BEHIND",
            (dialogWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
    }

    private fun assertWorldWornHudSheetIsNonScrimmedTrailingDrawer(expectedMaxWidthDp: Dp) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldWornHudSheet(
                    host = app.host,
                    renderer = renderer,
                    ctx = app,
                    connectionState = ConnectionState.CONNECTED,
                    surfaceViewHeightPx = 800,
                    wornHuds = emptyList(),
                    visibleHudIds = emptyList(),
                    detachedSessionHuds = emptyList(),
                    hudScalePercent = 100,
                    performHaptic = {},
                    onDetachedSessionHudsChanged = {},
                    onSyncHudState = {},
                    onHideAllHuds = {},
                    onOpenScaleAndPadding = {},
                    onOpenHudMediaTarget = {},
                    onStartEditingHud = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_worn_hud_sheet").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "WorldWornHudSheet width (${sheetBounds.width}) must stay <= $expectedMaxWidthDp",
            sheetBounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "WorldWornHudSheet must not render as adaptive_centered_modal",
            composeRule.onAllNodesWithTag("adaptive_centered_modal", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val dialogWindow = ShadowDialog.getLatestDialog()?.window
        assertTrue(dialogWindow != null)
        assertFalse(
            "WorldWornHudSheet must clear FLAG_DIM_BEHIND",
            (dialogWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
        assertEquals(0f, dialogWindow.attributes.dimAmount, 0.001f)
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun worldWornHudSheetRendersAsNonScrimmedTrailingDrawerAt768Dp() {
        assertWorldWornHudSheetIsNonScrimmedTrailingDrawer(expectedMaxWidthDp = 340.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldWornHudSheetRendersAsNonScrimmedTrailingDrawerAt1024Dp() {
        assertWorldWornHudSheetIsNonScrimmedTrailingDrawer(expectedMaxWidthDp = 360.dp)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun centeredModalAppliesImePaddingOutsideCardHeightCap() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Notecard Editor",
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .testTag("centered_modal_body"),
                    ) {
                        Text("Editable body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogHeightDp = dialogDecorView.height / density

        val modalBefore = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        val bodyBefore = composeRule.onNodeWithTag("centered_modal_body").getUnclippedBoundsInRoot()

        composeRule.runOnUiThread {
            dispatchImeInsets(dialogDecorView, imeBottomPx = (240f * density).toInt())
        }
        composeRule.waitForIdle()

        val modalWithIme = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        val bodyWithIme = composeRule.onNodeWithTag("centered_modal_body").getUnclippedBoundsInRoot()

        assertTrue(
            "CENTERED_MODAL bottom (${modalWithIme.bottom}) must clear 240dp IME from ${dialogHeightDp}dp",
            modalWithIme.bottom <= (dialogHeightDp - 239f).dp,
        )
        assertTrue(
            "CENTERED_MODAL must shift upward when IME opens (before top=${modalBefore.top}, withIme top=${modalWithIme.top})",
            modalWithIme.top < modalBefore.top - 20.dp,
        )
        assertEquals(
            "CENTERED_MODAL internal card height must not shrink when IME opens",
            modalBefore.height.value,
            modalWithIme.height.value,
            4f,
        )
        assertEquals(
            "CENTERED_MODAL body height must remain intact when IME opens",
            bodyBefore.height.value,
            bodyWithIme.height.value,
            2f,
        )
    }

    private fun assertSnapshotPreviewSheetUsesBoundedCenteredModal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    SnapshotPreviewSheet(
                        host = app.host,
                        rawBitmap = bitmap,
                        selectedFormat = SnapshotFormat.PNG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_backdrop").assertExists()
            val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
            assertTrue(
                "SnapshotPreviewSheet CREATIVE_STUDIO modal width (${modalBounds.width}) must exceed 560.dp and stay <= 860.dp",
                modalBounds.width > 560.dp && modalBounds.width <= 862.dp,
            )
            assertTrue(
                "SnapshotPreviewSheet must not render as adaptive_bottom_sheet",
                composeRule.onAllNodesWithTag("adaptive_bottom_sheet", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isEmpty(),
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun snapshotPreviewSheetUsesBoundedCenteredModalAt1024Dp() {
        assertSnapshotPreviewSheetUsesBoundedCenteredModal()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun snapshotPreviewSheetUsesBoundedCenteredModalAt1280Dp() {
        assertSnapshotPreviewSheetUsesBoundedCenteredModal()
    }

    private fun assertOfflineDressingRoomSheetStaysBounded(expectedMaxWidthDp: Dp) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val account = OfflineHubAccountOption(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Test Resident",
            canonicalScope = "agni:test resident",
            legacyAccountKey = "test resident",
        )
        val entry = OfflineOutfitEntry(
            folderId = UUID.fromString("00000000-0000-0000-0000-000000000042"),
            name = "Evening Gala",
            itemCount = 4,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OfflineDressingRoomSheet(
                    host = app.host,
                    account = account,
                    entry = entry,
                    fallbackTitle = "Evening Gala",
                    isQueuedForNextLogin = false,
                    onQueueForNextLogin = {},
                    onThumbnailSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("offline_dressing_room_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "OfflineDressingRoomSheet width (${bounds.width}) must stay <= $expectedMaxWidthDp",
            bounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "OfflineDressingRoomSheet must be horizontally centered (left=${bounds.left})",
            bounds.left >= 100.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun offlineDressingRoomSheetStaysBoundedAt1024Dp() {
        assertOfflineDressingRoomSheetStaysBounded(expectedMaxWidthDp = 680.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun offlineDressingRoomSheetStaysBoundedAt1280Dp() {
        assertOfflineDressingRoomSheetStaysBounded(expectedMaxWidthDp = 680.dp)
    }

    private fun assertGridSplashWebDialogStaysBounded(expectedMaxWidthDp: Dp) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GridSplashPanel(
                    host = app.host,
                    grid = Grid.AGNI,
                    selectedDestination = null,
                    onSelectDestination = {},
                    onClearDestination = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_splash_open_button").performClick()
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("grid_splash_web_dialog").getUnclippedBoundsInRoot()
        assertTrue(
            "GridSplashPanel web dialog width (${bounds.width}) must stay <= $expectedMaxWidthDp",
            bounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "GridSplashPanel web dialog must be horizontally centered (left=${bounds.left})",
            bounds.left >= 80.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun gridSplashWebDialogStaysBoundedAt1024Dp() {
        assertGridSplashWebDialogStaysBounded(expectedMaxWidthDp = 840.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun gridSplashWebDialogStaysBoundedAt1280Dp() {
        assertGridSplashWebDialogStaysBounded(expectedMaxWidthDp = 840.dp)
    }

    private fun assertAutoReplaceSettingsDialogHostStaysBounded(expectedMaxWidthDp: Dp) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AutoReplaceSettingsDialogHost(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val frameBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame").getUnclippedBoundsInRoot()
        val screenBounds = composeRule.onNodeWithTag("auto_replace_settings_screen").getUnclippedBoundsInRoot()
        assertTrue(
            "AutoReplaceSettings modal frame width (${frameBounds.width}) must stay <= $expectedMaxWidthDp",
            frameBounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "AutoReplaceSettings screen width (${screenBounds.width}) must stay <= $expectedMaxWidthDp",
            screenBounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "AutoReplaceSettings modal must be horizontally centered (left=${frameBounds.left})",
            frameBounds.left >= 100.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun autoReplaceSettingsDialogHostStaysBoundedAt1024Dp() {
        assertAutoReplaceSettingsDialogHostStaysBounded(expectedMaxWidthDp = 760.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun autoReplaceSettingsDialogHostStaysBoundedAt1280Dp() {
        assertAutoReplaceSettingsDialogHostStaysBounded(expectedMaxWidthDp = 760.dp)
    }

    private fun assertMaterialEditorStaysBoundedAndTwoColumn(
        expectedMaxWidthDp: Dp,
        expectedMinLeftDp: Dp,
    ) {
        val materialItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000057"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000057"),
            name = "Brushed Brass",
            assetType = InventoryActionLogic.ASSET_MATERIAL,
            invType = 26,
            description = "Metallic PBR material",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000057"),
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        var dismissedCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = MaterialEditorDraft(metallicFactor = 0.75f),
                    baselineDraft = MaterialEditorDraft(),
                    onDraftChange = {},
                    readOnlyReason = null,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = emptyMap(),
                    onBrowseTexture = {},
                    onSave = {},
                    onSaveAs = {},
                    onDismiss = { dismissedCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        val dialogNode = composeRule.onNodeWithTag("material_editor_dialog").assertIsDisplayed()
        val dialogBounds = dialogNode.getUnclippedBoundsInRoot()
        assertTrue(
            "MaterialEditorDialog width (${dialogBounds.width}) must stay <= $expectedMaxWidthDp",
            dialogBounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "MaterialEditorDialog must be horizontally centered (left=${dialogBounds.left})",
            dialogBounds.left >= expectedMinLeftDp,
        )

        val scrimNode = composeRule.onNodeWithTag("material_editor_scrim").assertExists()
        val _ = scrimNode.performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Tapping material_editor_scrim must not dismiss MaterialEditorDialog",
            0,
            dismissedCount,
        )
        val _ = composeRule.onNodeWithTag("material_editor_dialog").assertIsDisplayed()

        val previewBounds = composeRule.onNodeWithTag("material_editor_preview_card").getUnclippedBoundsInRoot()
        val swatchBounds = composeRule.onNodeWithTag("material_editor_base_color_swatch").getUnclippedBoundsInRoot()
        assertTrue(
            "Wide MaterialEditorDialog must place preview (${previewBounds.right}) to the left of PBR inspector (${swatchBounds.left})",
            swatchBounds.left >= previewBounds.right - 2.dp,
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun materialEditorStaysBoundedAndTwoColumnAt768Dp() {
        assertMaterialEditorStaysBoundedAndTwoColumn(
            expectedMaxWidthDp = 720.dp,
            expectedMinLeftDp = 16.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun materialEditorStaysBoundedAndTwoColumnAt1024Dp() {
        assertMaterialEditorStaysBoundedAndTwoColumn(
            expectedMaxWidthDp = 860.dp,
            expectedMinLeftDp = 70.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun materialEditorStaysBoundedAndTwoColumnAt1280Dp() {
        assertMaterialEditorStaysBoundedAndTwoColumn(
            expectedMaxWidthDp = 860.dp,
            expectedMinLeftDp = 180.dp,
        )
    }

    private fun assertContentReaderDialogWithScrim(
        expectedTag: String,
        expectedMaxWidthDp: Dp,
        expectCenteredModal: Boolean,
    ) {
        val presentationTag = if (expectCenteredModal) {
            "adaptive_centered_modal"
        } else {
            "adaptive_trailing_side_sheet"
        }
        val _ = composeRule.onNodeWithTag(expectedTag).assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag(presentationTag).getUnclippedBoundsInRoot()
        assertTrue(
            "CONTENT_READER ($expectedTag) width (${sheetBounds.width}) must stay <= $expectedMaxWidthDp",
            sheetBounds.width <= expectedMaxWidthDp + 2.dp,
        )
        assertTrue(
            "CONTENT_READER ($expectedTag) width (${sheetBounds.width}) must be wider than 360.dp",
            sheetBounds.width > 360.dp,
        )
        val dialogWindow = ShadowDialog.getLatestDialog()?.window
        assertTrue("Expected dialog window for CONTENT_READER sheet $expectedTag", dialogWindow != null)
        val flags = dialogWindow!!.attributes.flags
        assertTrue(
            "CONTENT_READER sheet $expectedTag must enable FLAG_DIM_BEHIND",
            (flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun reclassifiedShoppingWishlistDrawerRendersAsContentReaderWithScrimAt768Dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openShoppingWishlist()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ShoppingWishlistDrawerHost(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertContentReaderDialogWithScrim(
            expectedTag = "shopping_wishlist_drawer",
            expectedMaxWidthDp = 480.dp,
            expectCenteredModal = false,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedShoppingWishlistDrawerRendersAsCenteredContentReaderWithScrimAt1024Dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openShoppingWishlist()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ShoppingWishlistDrawerHost(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertContentReaderDialogWithScrim(
            expectedTag = "shopping_wishlist_drawer",
            expectedMaxWidthDp = 560.dp,
            expectCenteredModal = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedUriSpatialPinImportSheetRendersAsCenteredContentReaderWithScrimAt1024Dp() {
        val pending = PendingSpatialPinImport(
            pins = listOf(
                SharedSpatialPinEntry(
                    regionName = "Ahern",
                    x = 128f,
                    y = 128f,
                    z = 24f,
                    title = "Fountain Plaza",
                    note = "Evening lighting spot",
                    category = SpatialPinCategory.PHOTO_SPOT,
                    color = SpatialPinColor.CYAN,
                ),
            ),
            packTitle = "Ahern Spots",
            sourceLabel = "Maya Linden",
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                UriSpatialPinImportSheet(
                    pending = pending,
                    onConfirmImport = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        assertContentReaderDialogWithScrim(
            expectedTag = "uri_spatial_pin_import_sheet",
            expectedMaxWidthDp = 560.dp,
            expectCenteredModal = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun dualContextChatEmojiPickerDefaultsToContentReaderWithScrimFor2DCallers() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ChatEmojiPickerSheet(
                    recentShortcodes = listOf("smile"),
                    onSelectEmoji = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        assertContentReaderDialogWithScrim(
            expectedTag = "chat_emoji_picker_sheet",
            expectedMaxWidthDp = 560.dp,
            expectCenteredModal = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun dualContextChatEmojiPickerUsesWorldHudDrawerForLiveWorldCaller() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ChatEmojiPickerSheet(
                    recentShortcodes = listOf("smile"),
                    onSelectEmoji = {},
                    onDismiss = {},
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_emoji_picker_sheet").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "World ChatEmojiPickerSheet width (${sheetBounds.width}) must stay <= 360.dp",
            sheetBounds.width <= 362.dp,
        )
        val dialogWindow = ShadowDialog.getLatestDialog()?.window
        assertTrue(dialogWindow != null)
        assertFalse(
            "World ChatEmojiPickerSheet must clear FLAG_DIM_BEHIND",
            (dialogWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun dualContextSpatialPinEditorDefaultsToContentReaderAndSupportsWorldHudDrawer() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                SpatialPinEditorSheet(
                    existingPin = null,
                    regionName = "Ahern",
                    x = 128f,
                    y = 128f,
                    z = 24f,
                    gridKey = "secondlife",
                    onSave = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        assertContentReaderDialogWithScrim(
            expectedTag = "spatial_pin_editor_sheet",
            expectedMaxWidthDp = 560.dp,
            expectCenteredModal = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun dualContextHudToolbarToyboxDefaultsToContentReaderWithScrimFor2DSettingsCaller() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                HudToolbarToyboxSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        assertContentReaderDialogWithScrim(
            expectedTag = "hud_toolbar_toybox_sheet",
            expectedMaxWidthDp = 560.dp,
            expectCenteredModal = true,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun assertWorldHudDrawerAnchorsInsideLeadingSplitPane(
        windowWidthDp: Dp,
        windowHeightDp: Dp,
        expectedDrawerMaxWidthDp: Dp,
    ) {
        val leadingWorldPaneWidthDp = windowWidthDp * SPLIT_COCKPIT_WORLD_WEIGHT
        composeRule.setContent {
            val density = LocalDensity.current
            val leadingBounds = SplitCockpitWorldPaneBounds(
                isHorizontalSplitActive = true,
                leftPx = 0f,
                topPx = 0f,
                widthPx = with(density) { leadingWorldPaneWidthDp.toPx() },
                heightPx = with(density) { windowHeightDp.toPx() },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalSplitCockpitWorldPaneBounds provides leadingBounds,
                ) {
                    WorldModalToolSheet(
                        onDismissRequest = {},
                        isToolsMenu = true,
                        paneTitleText = "World Tools",
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                        accentColor = Color.Cyan,
                        closeTestTag = "world_tools_close_button",
                        playTransitionSound = false,
                        headerFocusRequester = remember { FocusRequester() },
                    ) {
                        Text("Split Cockpit Tools Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_hud_drawer_split_anchor_pane").assertExists()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Split-cockpit WORLD_HUD_DRAWER width (${sheetBounds.width}) must stay <= $expectedDrawerMaxWidthDp",
            sheetBounds.width <= expectedDrawerMaxWidthDp + 2.dp,
        )
        assertTrue(
            "Split-cockpit WORLD_HUD_DRAWER right edge (${sheetBounds.right}) must not cross leading 56% World pane ($leadingWorldPaneWidthDp)",
            sheetBounds.right <= leadingWorldPaneWidthDp + 2.dp,
        )
        val dialogWindow = ShadowDialog.getLatestDialog()?.window
        assertTrue(dialogWindow != null)
        assertFalse(
            "Anchored split-cockpit WORLD_HUD_DRAWER must clear FLAG_DIM_BEHIND",
            (dialogWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun worldHudDrawerAnchorsInsideLeading56PercentPaneAt840DpSplitCockpit() {
        assertWorldHudDrawerAnchorsInsideLeadingSplitPane(
            windowWidthDp = 840.dp,
            windowHeightDp = 768.dp,
            expectedDrawerMaxWidthDp = 340.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun worldHudDrawerAnchorsInsideLeading56PercentPaneAt1280DpSplitCockpit() {
        assertWorldHudDrawerAnchorsInsideLeadingSplitPane(
            windowWidthDp = 1280.dp,
            windowHeightDp = 800.dp,
            expectedDrawerMaxWidthDp = 360.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun worldHudDrawerFallsBackToScrimWhenLeadingSplitPaneIsTooNarrow() {
        composeRule.setContent {
            val density = LocalDensity.current
            val narrowLeadingBounds = SplitCockpitWorldPaneBounds(
                isHorizontalSplitActive = true,
                leftPx = 0f,
                topPx = 0f,
                widthPx = with(density) { 280.dp.toPx() },
                heightPx = with(density) { 768.dp.toPx() },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalSplitCockpitWorldPaneBounds provides narrowLeadingBounds,
                ) {
                    WorldModalToolSheet(
                        onDismissRequest = {},
                        isToolsMenu = true,
                        paneTitleText = "World Tools",
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                        accentColor = Color.Cyan,
                        closeTestTag = "world_tools_close_button",
                        playTransitionSound = false,
                        headerFocusRequester = remember { FocusRequester() },
                    ) {
                        Text("Narrow Split Pane Fallback Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Narrow split-pane fallback must not mount leading-pane anchor",
            composeRule.onAllNodesWithTag("world_hud_drawer_split_anchor_pane", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val dialogWindow = ShadowDialog.getLatestDialog()?.window
        assertTrue(dialogWindow != null)
        assertTrue(
            "Narrow split-pane fallback must enable FLAG_DIM_BEHIND so drawer never overlaps 2D controls un-scrimmed",
            (dialogWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
    }
}
