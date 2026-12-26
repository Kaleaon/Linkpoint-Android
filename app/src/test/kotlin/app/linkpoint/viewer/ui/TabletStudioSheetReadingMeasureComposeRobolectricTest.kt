package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.placesLayoutMode
import app.linkpoint.viewer.input.GamepadLiveState
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.DEFAULT_DIALOG_MAX_WIDTH
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests verifying that wide studio sheets, inner tool panels,
 * wide tablet workspaces, and wide [ThemedDialog] modals opt out of the Press layout pack's 520dp
 * reading measure on tablet viewports while prose reader sheets, docked panels, and standard
 * dialogs keep their 520dp cap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class TabletStudioSheetReadingMeasureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    fun titledCreativeStudioSheetExceedsPressReadingMeasureWhileContentReaderCapsAt520dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Studio Workspace",
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("studio_sheet_body"),
                    ) {
                        Text("Studio Controls")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val studioWidth = composeRule.onNodeWithTag("studio_sheet_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected titled CREATIVE_STUDIO sheet body ($studioWidth) to exceed Press 520.dp measure",
            studioWidth > 520.dp,
        )
    }

    @Test
    fun titledContentReaderSheetKeepsPressReadingMeasureCap() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Notecard Reader",
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("reader_sheet_body"),
                    ) {
                        Text("Prose Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val readerWidth = composeRule.onNodeWithTag("reader_sheet_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected titled CONTENT_READER sheet body ($readerWidth) to stay within Press 520.dp measure",
            readerWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    fun buildStudioSheetInsideCreativeStudioUsesFullStudioWidthInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 901L,
            fullId = UUID(0L, 901L),
            parentId = 0L,
            position = Vec3(128f, 128f, 24f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            textures = TextureEntry(
                FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            ),
        )
        app.host.session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Build Studio",
                    delegateHeaderFocus = true,
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                ) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = obj,
                        initialTab = BuildStudioTab.OBJECT,
                        embeddedInSheet = true,
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tabRowWidth = composeRule.onNodeWithTag("build_studio_tab_row", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected BuildStudioSheet inner body ($tabRowWidth) to exceed Press 520.dp measure",
            tabRowWidth > 520.dp,
        )
    }

    @Test
    fun shapeXmlImportPreviewSheetCapsAtPress520dpMeasure() {
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val current = VisualParams.defaultParams().also {
            it[headSpec.paramIndex] = 128.toByte()
        }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "studio_shape.xml",
            archetypeName = "Studio Shape",
            currentParams = current,
            importedParams = mapOf(
                headSpec.id to VisualParams.normalizedToWearableFloat(headSpec, 0.45f),
            ),
            wornShapeModifiable = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ShapeXmlImportPreviewSheet(
                    preview = preview,
                    onDismiss = {},
                    onApply = {},
                )
            }
        }
        composeRule.waitForIdle()

        val listWidth = composeRule.onNodeWithTag("shape_import_preview_list", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected ShapeXmlImportPreviewSheet CONTENT_READER body ($listWidth) to stay within Press 520.dp measure",
            listWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    fun snapshotPreviewSheetUsesFullStudioWidthInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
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

            val sheetWidth = composeRule.onNodeWithTag("snapshot_preview_sheet", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected SnapshotPreviewSheet CREATIVE_STUDIO body ($sheetWidth) to exceed Press 520.dp measure",
                sheetWidth > 520.dp,
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    @Test
    fun creativeStudioThemedDialogExceedsPress520dpMeasure() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Creative Studio Dialog",
                    onDismissRequest = {},
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("studio_dialog_body"),
                    ) {
                        Text("Studio Dialog Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogBodyWidth = composeRule.onNodeWithTag("studio_dialog_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected CREATIVE_STUDIO ThemedDialog body ($dialogBodyWidth) to exceed Press 520.dp measure and respect 860.dp cap",
            dialogBodyWidth > 520.dp && dialogBodyWidth <= 860.dp + 1.dp,
        )
    }

    @Test
    fun lslScriptEditorDialogExceedsPressMeasureWhileStandardDialogCapsAt520dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scriptItem = InventoryItem(
            id = UUID.fromString("11111111-2222-4333-8444-555555555555"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            name = "Wide Tablet Script",
            assetType = 10,
            invType = 10,
            description = "",
            assetId = null,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = scriptItem,
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val editorWidth = composeRule.onNodeWithTag("lsl_source_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected LslScriptEditorDialog source editor ($editorWidth) to exceed Press 520.dp measure and respect 920.dp cap",
            editorWidth > 520.dp && editorWidth <= 920.dp + 1.dp,
        )
    }

    @Test
    fun standardThemedDialogStillCapsAtPress520dpMeasure() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Standard Dialog",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("explicit_measure_dialog"),
                    maxWidth = 920.dp,
                    widthFraction = 0.96f,
                    applyReadingMeasure = true,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("standard_dialog_body"),
                    ) {
                        Text("Standard Dialog Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogWidth = composeRule.onNodeWithTag("explicit_measure_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected ThemedDialog with explicit applyReadingMeasure=true ($dialogWidth) to stay within Press 520.dp measure",
            dialogWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    fun defaultThemedDialogCapsAtDefaultMaxWidthWithinPressMeasure() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Default Dialog",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("default_dialog_surface"),
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("default_dialog_body"),
                    ) {
                        Text("Default Dialog Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogWidth = composeRule.onNodeWithTag("default_dialog_surface", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected default ThemedDialog ($dialogWidth) to stay within DEFAULT_DIALOG_MAX_WIDTH ($DEFAULT_DIALOG_MAX_WIDTH) and Press 520.dp measure",
            dialogWidth <= DEFAULT_DIALOG_MAX_WIDTH + 1.dp && dialogWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    fun wideThemedDialogsAutomaticallyOptOutOfPress520dpMeasure() {
        var requestedMaxWidth by mutableStateOf(540.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Wide Dialog",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("wide_dialog_surface"),
                    maxWidth = requestedMaxWidth,
                    widthFraction = 1f,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("wide_dialog_body"),
                    ) {
                        Text("Wide Dialog Body")
                    }
                }
            }
        }

        for (targetWidth in listOf(540.dp, 560.dp, 640.dp, 720.dp)) {
            composeRule.runOnIdle {
                requestedMaxWidth = targetWidth
            }
            composeRule.waitForIdle()

            val dialogWidth = composeRule.onNodeWithTag("wide_dialog_surface", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected ThemedDialog(maxWidth = $targetWidth) width ($dialogWidth) to exceed Press 520.dp measure and respect $targetWidth",
                dialogWidth > 520.dp && dialogWidth <= targetWidth + 1.dp,
            )
        }
    }

    @Test
    fun inventoryScreenExceedsPress520dpMeasureUpTo840dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000102")
        setSessionInventory(
            app.host.session,
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    folderId to InventoryFolder(folderId, rootId, "Objects", 6, 1),
                ),
                items = emptyMap(),
                loaded = setOf(rootId, folderId),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                InventoryScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val contentWidth = composeRule.onNodeWithTag("inventory_screen_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected InventoryScreen content ($contentWidth) to exceed Press 520.dp measure and cap at 840.dp",
            contentWidth > 520.dp && contentWidth <= 840.dp + 1.dp,
        )
    }

    @Test
    fun assetUploadScreenWideLayoutExceedsPress520dpMeasure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                AssetUploadScreen(
                    host = app.host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val twoPaneWidth = composeRule.onNodeWithTag("upload_studio_two_pane_layout", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected AssetUploadScreen two-pane body ($twoPaneWidth) to exceed Press 520.dp measure",
            twoPaneWidth > 520.dp,
        )
    }

    @Test
    fun gridSplashWebDialogExceedsPress520dpMeasure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(Modifier.fillMaxSize()) {
                    GridSplashPanel(
                        host = app.host,
                        grid = Grid.AGNI,
                        selectedDestination = null,
                        onSelectDestination = {},
                        onClearDestination = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_splash_open_button", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val webViewWidth = composeRule.onNodeWithTag("grid_splash_webview", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected GridSplashPanel web dialog body ($webViewWidth) to exceed Press 520.dp measure",
            webViewWidth > 520.dp,
        )
    }

    @Test
    fun placesDrawerExpandedDestinationsExceedsPress520dpMeasureWhileDockedKeepsCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.selectActiveGrid(Grid.AGNI.key)
        app.host.openPlacesDrawer(PlacesTab.DESTINATIONS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = app.host,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dockedWidth = composeRule.onNodeWithTag("places_destinations_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected docked PlacesDrawer Destinations pane ($dockedWidth) to stay within Press 520.dp measure",
            dockedWidth <= 520.dp + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("places_destinations_open_fullscreen", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val expandedWidth = composeRule.onNodeWithTag("places_destinations_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected expanded PlacesDrawer Destinations pane ($expandedWidth) to exceed 760.dp",
            expandedWidth > 760.dp,
        )
    }

    @Test
    fun placesDrawerEmbeddedExpandedDestinationsExceeds760dpUnderPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.selectActiveGrid(Grid.AGNI.key)
        app.host.openPlacesDrawer(PlacesTab.DESTINATIONS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = app.host,
                        onDismiss = {},
                        embeddedInSheet = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dockedWidth = composeRule.onNodeWithTag("places_destinations_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected non-expanded embedded PlacesDrawer Destinations pane ($dockedWidth) to stay within Press 520.dp measure",
            dockedWidth <= 520.dp + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("places_destinations_open_fullscreen", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val expandedWidth = composeRule.onNodeWithTag("places_destinations_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected expanded embedded PlacesDrawer Destinations pane ($expandedWidth) to exceed 760.dp under Press",
            expandedWidth > 760.dp,
        )
    }

    @Test
    fun placesDrawerTileViewFills720dpModalWithoutClampingTo520dpUnderPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previousMode = app.host.prefs.placesLayoutMode
        app.host.prefs.placesLayoutMode = InventoryLayoutMode.GRID.prefValue
        app.host.openPlacesDrawer(PlacesTab.FAVORITES)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    Box(Modifier.fillMaxSize()) {
                        PlacesDrawer(
                            host = app.host,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val drawerWidth = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            val gridWidth = composeRule.onNodeWithTag("places_favorites_grid", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected PlacesDrawer modal tile view ($drawerWidth) to cap at 720.dp and exceed 520.dp",
                drawerWidth > 520.dp && drawerWidth <= 720.dp + 1.dp,
            )
            assertTrue(
                "Expected PlacesDrawer inner tile grid ($gridWidth) to exceed Press 520.dp measure",
                gridWidth > 520.dp,
            )
        } finally {
            app.host.prefs.placesLayoutMode = previousMode
        }
    }

    @Test
    fun areaSearchPanelBodyExceedsPress520dpMeasureOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(Modifier.fillMaxSize()) {
                    AreaSearchPanel(
                        host = app.host,
                        onClose = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val inputWidth = composeRule.onNodeWithTag("area_search_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected AreaSearchPanel body input ($inputWidth) to exceed Press 520.dp measure",
            inputWidth > 520.dp,
        )
    }

    @Test
    fun visualGameControllerPanelDiagramExceedsPress520dpMeasureOnTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(Modifier.fillMaxSize()) {
                    VisualGameControllerPanel(
                        config = InputConfig(),
                        connectedGamepads = emptyList(),
                        liveState = GamepadLiveState(),
                        selectedButtonCode = null,
                        onSelectButton = {},
                        onApplyPreset = {},
                        onChangeLeftStickMode = {},
                        onClearAllGamepad = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val diagramWidth = composeRule.onNodeWithTag("visual_controller_diagram", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected VisualGameControllerPanel diagram ($diagramWidth) to exceed Press 520.dp measure",
            diagramWidth > 520.dp,
        )
    }

    @Test
    fun gridSearchScreenBodyExceedsPress520dpMeasureOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(Modifier.fillMaxSize()) {
                    GridSearchScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val screenWidth = composeRule.onNodeWithTag("grid_search_screen", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        val inputWidth = composeRule.onNodeWithTag("grid_search_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected GridSearchScreen container ($screenWidth) to exceed 760.dp under FULL_WORKSPACE",
            screenWidth > 760.dp,
        )
        assertTrue(
            "Expected GridSearchScreen body input ($inputWidth) to exceed Press 520.dp measure",
            inputWidth > 520.dp,
        )
    }

    @Test
    fun parcelAdminScreenBodyExceedsPress520dpMeasureOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(Modifier.fillMaxSize()) {
                    ParcelAdminScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val screenWidth = composeRule.onNodeWithTag("parcel_admin_screen", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        val bodyWidth = composeRule.onNodeWithTag("parcel_admin_loading_state", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected ParcelAdminScreen container ($screenWidth) to exceed 760.dp under FULL_WORKSPACE",
            screenWidth > 760.dp,
        )
        assertTrue(
            "Expected ParcelAdminScreen body ($bodyWidth) to exceed Press 520.dp measure",
            bodyWidth > 520.dp,
        )
    }

    @Test
    fun defaultProsePanelAndResponsiveContainerKeepReadingCaps() {
        val nonPressPack = LayoutPacks.ALL.first { it.look.measure == null }
        var activePack by mutableStateOf(pressPack)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    contentModifier = Modifier.testTag("prose_screen_container"),
                ) {
                    ThemedToolPanel(
                        title = "Prose Panel",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("prose_panel_body"),
                        ) {
                            Text("Reading content")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pressBodyWidth = composeRule.onNodeWithTag("prose_panel_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected default prose panel under Press ($pressBodyWidth) to clamp within 520.dp",
            pressBodyWidth <= 520.dp + 1.dp,
        )

        composeRule.runOnIdle {
            activePack = nonPressPack
        }
        composeRule.waitForIdle()

        val nonPressContainerWidth = composeRule.onNodeWithTag("prose_screen_container", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected default prose container under non-Press ($nonPressContainerWidth) to exceed 520.dp and cap at 760.dp",
            nonPressContainerWidth > 520.dp && nonPressContainerWidth <= 760.dp + 1.dp,
        )
    }
}
