package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.placesLayoutMode
import app.linkpoint.viewer.input.GamepadLiveState
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.DEFAULT_DIALOG_MAX_WIDTH
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.math.abs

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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private val pressPack by lazy { LayoutPacks.byKey("press") }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionParcel(session: ViewerSession, parcel: ParcelInfo?) {
        val field = ViewerSession::class.java.getDeclaredField("_parcel")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun selectGridAndAwaitCacheIdle(host: ViewerHost, gridKey: String) {
        host.selectActiveGrid(gridKey)
        runBlocking {
            val scheduler = TestCoroutineScheduler()
            val idle = async(StandardTestDispatcher(scheduler)) {
                host.awaitGridCacheIdle()
            }
            try {
                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    scheduler.runCurrent()
                    shadowOf(Looper.getMainLooper()).idle()
                    scheduler.runCurrent()
                    idle.isCompleted
                }
                idle.await()
            } finally {
                idle.cancel()
                scheduler.runCurrent()
            }
        }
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
                    scrollableBody = false,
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
    fun offlineLslScriptEditorModalExceedsPressMeasureWithCreativeStudioArchetype() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                OfflineLslScriptEditorModal(
                    scriptName = "WideOfflineScript.lsl",
                    initialSource = "default {\n    state_entry() {\n        llSay(0, \"Ready\");\n    }\n}\n",
                    readOnly = false,
                    onDismiss = {},
                    onSave = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val editorWidth = composeRule.onNodeWithTag("offline_script_editor_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected OfflineLslScriptEditorModal input ($editorWidth) to exceed Press 520.dp measure and respect 860.dp cap",
            editorWidth > 520.dp && editorWidth <= 860.dp + 1.dp,
        )
    }

    @Test
    fun localMeshManagerSheetUsesContentReaderWidthInsteadOfWorldHudDrawer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalMeshManagerSheet(
                    host = app.host,
                    onDismiss = {},
                    selectedPrimOption = LocalMeshTargetOption(
                        localId = 1001L,
                        displayName = "Wooden Crate",
                    ),
                )
            }
        }
        composeRule.waitForIdle()

        val sheetWidth = composeRule.onNodeWithTag("local_mesh_manager_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected LocalMeshManagerSheet ($sheetWidth) to exceed WORLD_HUD_DRAWER 360.dp cap and stay within 560.dp desktop CONTENT_READER ceiling",
            sheetWidth > 360.dp && sheetWidth <= 560.dp + 1.dp,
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
    fun wideStandardThemedDialogClampsToPress520dpMeasureByDefault() {
        var requestedMaxWidth by mutableStateOf(540.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Wide Prose Dialog",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("wide_prose_dialog_surface"),
                    maxWidth = requestedMaxWidth,
                    widthFraction = 1f,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("wide_prose_dialog_body"),
                    ) {
                        Text("Wide Prose Dialog Body")
                    }
                }
            }
        }

        for (targetWidth in listOf(540.dp, 560.dp)) {
            composeRule.runOnIdle {
                requestedMaxWidth = targetWidth
            }
            composeRule.waitForIdle()

            val dialogWidth = composeRule.onNodeWithTag("wide_prose_dialog_surface", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected default ThemedDialog(maxWidth = $targetWidth) width ($dialogWidth) to clamp to Press 520.dp measure",
                dialogWidth > DEFAULT_DIALOG_MAX_WIDTH && dialogWidth <= 520.dp + 1.dp,
            )
        }
    }

    @Test
    fun wideThemedDialogsWithExplicitOptOutExceedPress520dpMeasure() {
        var requestedMaxWidth by mutableStateOf(640.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Wide Dialog",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("wide_dialog_surface"),
                    maxWidth = requestedMaxWidth,
                    widthFraction = 1f,
                    applyReadingMeasure = false,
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

        for (targetWidth in listOf(640.dp, 720.dp)) {
            composeRule.runOnIdle {
                requestedMaxWidth = targetWidth
            }
            composeRule.waitForIdle()

            val dialogWidth = composeRule.onNodeWithTag("wide_dialog_surface", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected ThemedDialog(maxWidth = $targetWidth, applyReadingMeasure = false) width ($dialogWidth) to exceed Press 520.dp measure and respect $targetWidth",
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
    fun areaSearchPanelBodyRespectsPress520dpMeasureOnTablet() {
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
            "Expected AreaSearchPanel body input ($inputWidth) to stay within Press 520.dp measure",
            inputWidth > 0.dp && inputWidth <= 520.dp + 1.dp,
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
    fun gridSearchScreenScopesPressReadingMeasureByActiveSubViewOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialGridKey = host.activeGrid.value.key
        selectGridAndAwaitCacheIdle(host, Grid.AGNI.key)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    Box(Modifier.fillMaxSize()) {
                        GridSearchScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val searchTabs = listOf("places", "land_sales", "events", "groups", "people", "classifieds")
            for (tabKey in searchTabs) {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, tabKey)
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
                    "Expected GridSearchScreen container ($screenWidth) on '$tabKey' tab to clamp to Press 520.dp measure",
                    screenWidth <= 520.dp,
                )
                assertTrue(
                    "Expected GridSearchScreen input ($inputWidth) on '$tabKey' tab to clamp to Press 520.dp measure",
                    inputWidth <= 520.dp,
                )
            }

            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "destinations")
            composeRule.waitForIdle()

            val wideScreenWidth = composeRule.onNodeWithTag("grid_search_screen", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            val destinationsPaneWidth = composeRule.onNodeWithTag("grid_search_destinations_pane", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected GridSearchScreen Destinations container ($wideScreenWidth) to exceed 760.dp under FULL_WORKSPACE",
                wideScreenWidth > 760.dp,
            )
            assertTrue(
                "Expected GridSearchScreen Destinations pane ($destinationsPaneWidth) to exceed Press 520.dp measure",
                destinationsPaneWidth > 520.dp,
            )

            selectGridAndAwaitCacheIdle(host, Grid.LOCAL.key)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "destinations")
            composeRule.waitForIdle()

            val emptyScreenWidth = composeRule.onNodeWithTag("grid_search_screen", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            val emptyStateWidth = composeRule.onNodeWithTag("grid_search_destinations_empty_state", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected blank-URL Destinations container ($emptyScreenWidth) to clamp to Press 520.dp measure",
                emptyScreenWidth <= 520.dp,
            )
            assertTrue(
                "Expected blank-URL Destinations empty state ($emptyStateWidth) to clamp to Press 520.dp measure",
                emptyStateWidth <= 520.dp,
            )
        } finally {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
            selectGridAndAwaitCacheIdle(host, initialGridKey)
        }
    }

    @Test
    fun parcelAdminScreenScopesPressReadingMeasureByActiveTabAndToolModeOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        setSessionParcel(host.session, null)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    Box(Modifier.fillMaxSize()) {
                        ParcelAdminScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val loadingScreenWidth = composeRule.onNodeWithTag("parcel_admin_screen", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            val loadingBodyWidth = composeRule.onNodeWithTag("parcel_admin_loading_state", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected ParcelAdminScreen loading container ($loadingScreenWidth) to clamp to Press 520.dp measure",
                loadingScreenWidth <= 520.dp,
            )
            assertTrue(
                "Expected ParcelAdminScreen loading body ($loadingBodyWidth) to clamp to Press 520.dp measure",
                loadingBodyWidth <= 520.dp,
            )

            setSessionParcel(
                host.session,
                ParcelInfo(
                    localId = 14,
                    name = "Harbor Lot",
                    description = "Editorial waterfront parcel description for reading-measure verification.",
                    areaSqm = 1024,
                    ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
                    maxPrims = 351,
                    totalPrims = 12,
                    musicUrl = "",
                    mediaUrl = "",
                    parcelFlags = ParcelFlags.ALLOW_FLY,
                    otherCleanTime = 15,
                ),
            )
            composeRule.waitForIdle()

            val readingTabs = listOf("general", "media", "permissions", "objects", "access", "estate", "experiences")
            for (tabKey in readingTabs) {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, tabKey)
                composeRule.waitForIdle()

                val screenWidth = composeRule.onNodeWithTag("parcel_admin_screen", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                    .width
                val descriptionWidth = composeRule.onNodeWithTag("parcel_hero_description", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                    .width
                assertTrue(
                    "Expected ParcelAdminScreen container ($screenWidth) on '$tabKey' tab to clamp to Press 520.dp measure",
                    screenWidth <= 520.dp,
                )
                assertTrue(
                    "Expected ParcelAdminScreen description ($descriptionWidth) on '$tabKey' tab to clamp to Press 520.dp measure",
                    descriptionWidth <= 520.dp,
                )
            }

            host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "terraform")
            composeRule.waitForIdle()

            val boundsScreenWidth = composeRule.onNodeWithTag("parcel_admin_screen", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            val canvasWidth = composeRule.onNodeWithTag("parcel_grid_canvas", useUnmergedTree = true)
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected ParcelAdminScreen container ($boundsScreenWidth) on TERRAFORM + PARCEL_BOUNDS to exceed 760.dp",
                boundsScreenWidth > 760.dp,
            )
            assertTrue(
                "Expected parcel_grid_canvas ($canvasWidth) on TERRAFORM + PARCEL_BOUNDS to exceed Press 520.dp measure",
                canvasWidth > 520.dp,
            )

            val _ = composeRule.onNodeWithTag("parcel_land_mode_terraform", useUnmergedTree = true)
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val brushScreenWidth = composeRule.onNodeWithTag("parcel_admin_screen", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            val brushDescriptionWidth = composeRule.onNodeWithTag("parcel_hero_description", useUnmergedTree = true)
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected ParcelAdminScreen container ($brushScreenWidth) on TERRAFORM_BRUSH to clamp to Press 520.dp measure",
                brushScreenWidth <= 520.dp,
            )
            assertTrue(
                "Expected ParcelAdminScreen description ($brushDescriptionWidth) on TERRAFORM_BRUSH to clamp to Press 520.dp measure",
                brushDescriptionWidth <= 520.dp,
            )

            val _ = composeRule.onNodeWithTag("parcel_land_mode_bounds", useUnmergedTree = true)
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val rewidenedScreenWidth = composeRule.onNodeWithTag("parcel_admin_screen", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected ParcelAdminScreen container ($rewidenedScreenWidth) to widen again when returning to PARCEL_BOUNDS",
                rewidenedScreenWidth > 760.dp,
            )
        } finally {
            setSessionParcel(host.session, null)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        }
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

    @Test
    fun responsiveScreenContainerWideGridDefaultsToUnspecifiedOnTablet() {
        val nonPressPack = LayoutPacks.ALL.first { it.look.measure == null }
        var activePack by mutableStateOf(pressPack)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
                    contentModifier = Modifier.testTag("wide_grid_default_container"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("wide_grid_default_child"),
                    ) {
                        Text("Wide Grid")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pressWidth = composeRule.onNodeWithTag("wide_grid_default_container", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected WIDE_GRID ResponsiveScreenContainer under Press ($pressWidth) to expand past 760.dp without explicit maxWidth",
            pressWidth > 760.dp,
        )

        composeRule.runOnIdle { activePack = nonPressPack }
        composeRule.waitForIdle()

        val defaultWidth = composeRule.onNodeWithTag("wide_grid_default_container", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected WIDE_GRID ResponsiveScreenContainer under default pack ($defaultWidth) to expand past 760.dp without explicit maxWidth",
            defaultWidth > 760.dp,
        )
    }

    @Test
    fun areaSearchMoreRouteRespectsReadingMeasureUnderDefaultAndPressPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nonPressPack = LayoutPacks.ALL.first { it.look.measure == null }
        var activePack by mutableStateOf(pressPack)
        app.host.pendingMoreNavigation.value = 9101L to MoreScreen.AREA_SEARCH.name

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    MoreScreen(host = app.host)
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("area_search_panel", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.waitForIdle()

            val pressWidth = composeRule.onNodeWithTag("area_search_panel", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected AreaSearchPanel on MoreScreen.AREA_SEARCH under Press ($pressWidth) to stay within 520.dp",
                pressWidth > 0.dp && pressWidth <= 520.dp + 1.dp,
            )

            composeRule.runOnIdle { activePack = nonPressPack }
            composeRule.waitForIdle()

            val defaultWidth = composeRule.onNodeWithTag("area_search_panel", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected AreaSearchPanel on MoreScreen.AREA_SEARCH under default pack ($defaultWidth) to stay within 760.dp",
                defaultWidth > 520.dp && defaultWidth <= 760.dp + 1.dp,
            )
        } finally {
            app.host.pendingMoreNavigation.value = null
        }
    }

    @Test
    fun groupDetailViewClampsToActiveReadingMeasureOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nonPressPack = LayoutPacks.ALL.first { it.look.measure == null }
        var activePack by mutableStateOf(nonPressPack)
        val group = GroupInfo(
            id = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"),
            name = "Linkpoint Builders Guild",
            acceptNotices = true,
            powers = 0L,
            listInProfile = true,
        )

        composeRule.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val modals = androidx.compose.runtime.remember { GroupsModalState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                GroupDetailView(
                    host = app.host,
                    current = group,
                    activeGroupId = null,
                    profiles = emptyMap(),
                    titlesMap = emptyMap(),
                    rolesMap = emptyMap(),
                    roleMembersMap = emptyMap(),
                    membersMap = emptyMap(),
                    banListsMap = emptyMap(),
                    parcelsMap = emptyMap(),
                    accountingMap = emptyMap(),
                    knownNames = emptyMap(),
                    friendIds = emptySet(),
                    noticesMap = emptyMap(),
                    liveNotices = emptyList(),
                    isConnected = false,
                    disconnectedMsg = "Disconnected",
                    titleUpdateFailedMsg = "Failed",
                    prefUpdateFailedMsg = "Failed",
                    roleTitleLoadFailedMsg = "Failed",
                    roleTitleLoadTimeoutMsg = "Timeout",
                    rolesLoadFailedMsg = "Failed",
                    rolesLoadTimeoutMsg = "Timeout",
                    runGroupInlineSessionAction = { _, _ -> },
                    showMemberSnackbar = {},
                    uiScope = scope,
                    ctx = ctx,
                    modals = modals,
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        val defaultWidth = composeRule.onNodeWithTag("group_detail_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected GroupDetailView under default pack ($defaultWidth) to clamp to 760.dp reading measure",
            defaultWidth > 520.dp && defaultWidth <= 760.dp + 1.dp,
        )

        composeRule.runOnIdle { activePack = pressPack }
        composeRule.waitForIdle()

        val pressWidth = composeRule.onNodeWithTag("group_detail_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected GroupDetailView under Press ($pressWidth) to clamp to 520.dp reading measure",
            pressWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    fun peopleHubGroupsAndChatTopChromeAlignToReadingMeasureOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nonPressPack = LayoutPacks.ALL.first { it.look.measure == null }
        var activePack by mutableStateOf(nonPressPack)
        var screenMode by mutableStateOf("people")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                when (screenMode) {
                    "people" -> PeopleHubScreen(host = app.host)
                    "groups" -> GroupsScreen(host = app.host, showSubViewFilterBar = true)
                    else -> ChatScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // PeopleHubScreen filter strip aligns to 760dp under default pack and 520dp under Press.
        val friendsStripDefault = composeRule.onNodeWithTag("people_subscreen_filter_strip_people", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected Friends filter strip under default pack ($friendsStripDefault) to stay within 760.dp",
            friendsStripDefault <= 760.dp + 1.dp,
        )

        composeRule.runOnIdle { activePack = pressPack }
        composeRule.waitForIdle()

        val friendsStripPress = composeRule.onNodeWithTag("people_subscreen_filter_strip_people", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected Friends filter strip under Press ($friendsStripPress) to stay within 520.dp",
            friendsStripPress <= 520.dp + 1.dp,
        )

        // GroupsScreen filter strip aligns to 520dp under Press and 760dp under default pack.
        composeRule.runOnIdle { screenMode = "groups" }
        composeRule.waitForIdle()

        val groupsStripPress = composeRule.onNodeWithTag("people_subscreen_filter_strip_groups", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected Groups filter strip under Press ($groupsStripPress) to stay within 520.dp",
            groupsStripPress <= 520.dp + 1.dp,
        )

        composeRule.runOnIdle { activePack = nonPressPack }
        composeRule.waitForIdle()

        val groupsStripDefault = composeRule.onNodeWithTag("people_subscreen_filter_strip_groups", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected Groups filter strip under default pack ($groupsStripDefault) to stay within 760.dp",
            groupsStripDefault <= 760.dp + 1.dp,
        )

        // ChatScreen reconnecting banner aligns to 760dp under default pack and 520dp under Press.
        composeRule.runOnIdle { screenMode = "chat" }
        composeRule.waitForIdle()

        val chatBannerDefault = composeRule.onNodeWithTag("chat_reconnecting_banner", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected ChatScreen reconnecting banner under default pack ($chatBannerDefault) to stay within 760.dp",
            chatBannerDefault <= 760.dp + 1.dp,
        )

        composeRule.runOnIdle { activePack = pressPack }
        composeRule.waitForIdle()

        val chatBannerPress = composeRule.onNodeWithTag("chat_reconnecting_banner", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected ChatScreen reconnecting banner under Press ($chatBannerPress) to stay within 520.dp",
            chatBannerPress <= 520.dp + 1.dp,
        )
    }

    @Test
    fun placesDrawerEmbeddedTileViewExpandsPast760dpUnderDefaultAndPressPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nonPressPack = LayoutPacks.ALL.first { it.look.measure == null }
        val previousMode = app.host.prefs.placesLayoutMode
        var activePack by mutableStateOf(nonPressPack)
        var renderGeneration by mutableIntStateOf(0)
        app.host.prefs.placesLayoutMode = InventoryLayoutMode.LIST.prefValue
        app.host.openPlacesDrawer(PlacesTab.FAVORITES)

        try {
            composeRule.setContent {
                androidx.compose.runtime.key(renderGeneration) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                        Box(Modifier.fillMaxSize()) {
                            PlacesDrawer(
                                host = app.host,
                                onDismiss = {},
                                embeddedInSheet = true,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val defaultListWidth = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected embedded Places list view under default pack ($defaultListWidth) to stay within 760.dp",
                defaultListWidth <= 760.dp + 1.dp,
            )

            composeRule.runOnIdle {
                app.host.prefs.placesLayoutMode = InventoryLayoutMode.GRID.prefValue
                renderGeneration += 1
            }
            composeRule.waitForIdle()

            val defaultTileWidth = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected embedded Places tile view under default pack ($defaultTileWidth) to exceed 760.dp and list width ($defaultListWidth)",
                defaultTileWidth > 760.dp && defaultTileWidth > defaultListWidth,
            )

            composeRule.runOnIdle {
                activePack = pressPack
                renderGeneration += 1
            }
            composeRule.waitForIdle()

            val pressTileWidth = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected embedded Places tile view under Press ($pressTileWidth) to exceed 760.dp",
                pressTileWidth > 760.dp,
            )
        } finally {
            app.host.prefs.placesLayoutMode = previousMode
        }
    }

    @Test
    fun notificationCenterDrawerModalUsesFull420dpCapOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotificationCenterDrawer(
                        host = app.host,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val drawerWidth = composeRule.onNodeWithTag("notification_center_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected NotificationCenterDrawer modal width on 1024dp tablet to match 420.dp cap without double shrinking, got $drawerWidth",
            abs(drawerWidth.value - 420f) <= 1f,
        )
    }

    @Test
    fun placesDrawerModalOverlayUses420dpListAnd720dpTileWidthOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previousMode = app.host.prefs.placesLayoutMode
        var renderGeneration by mutableIntStateOf(0)
        app.host.prefs.placesLayoutMode = InventoryLayoutMode.LIST.prefValue
        app.host.openPlacesDrawer(PlacesTab.FAVORITES)

        try {
            composeRule.setContent {
                androidx.compose.runtime.key(renderGeneration) {
                    CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                        LinkpointTheme(palette = Palettes.ALL.first()) {
                            PlacesDrawer(
                                host = app.host,
                                onDismiss = {},
                                embeddedInSheet = false,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val modalListWidth = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected modal PlacesDrawer list view on 1024dp tablet to match 420.dp cap, got $modalListWidth",
                abs(modalListWidth.value - 420f) <= 1f,
            )

            composeRule.runOnIdle {
                app.host.prefs.placesLayoutMode = InventoryLayoutMode.GRID.prefValue
                renderGeneration += 1
            }
            composeRule.waitForIdle()

            val modalTileWidth = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected modal PlacesDrawer tile view on 1024dp tablet to match 720.dp cap, got $modalTileWidth",
                abs(modalTileWidth.value - 720f) <= 1f,
            )
        } finally {
            app.host.prefs.placesLayoutMode = previousMode
        }
    }

    @Test
    fun pipBoyMarketplaceListingsClampToReadingMeasureOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID(0L, 1L)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(
                    id = rootId,
                    parentId = null,
                    name = "My Inventory",
                    typeDefault = 8,
                    version = 1,
                ),
            ),
        )
        val filterState = InventoryFilterState(tab = InventoryTab.MARKETPLACE)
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
        )
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = emptyList(),
            items = emptyList(),
            isRecentView = false,
            unloadedFolderCount = 0,
        )
        var activePack by mutableStateOf(LayoutPacks.PIP_BOY)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                PipBoyInventoryTerminalBody(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    enableCrossPaneDrag = false,
                    inv = inv,
                    crawlProgress = InventoryCrawlProgress(),
                    activeOutfitOperationFolderId = null,
                    isOutfitSwapBusy = false,
                    isOutfitMutationBusy = false,
                    isConnected = false,
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    listState = rememberLazyListState(),
                    gridState = rememberLazyGridState(),
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    path = listOf(rootId),
                    libraryPath = emptyList(),
                    onPathChange = {},
                    onLibraryPathChange = {},
                    filterQuery = "",
                    onFilterQueryChange = {},
                    nowEpochSec = 0L,
                    isLibraryTab = false,
                    filterState = filterState,
                    hasActiveSearch = false,
                    libraryRoot = null,
                    activePath = listOf(rootId),
                    libraryMissing = false,
                    current = rootId,
                    currentFolder = inv.folders[rootId],
                    visible = visible,
                    tabContext = InventoryActionLogic.resolveTabFolderContext(
                        state = inv,
                        tab = InventoryTab.MARKETPLACE,
                        allTabFolderId = rootId,
                        visible = visible,
                    ),
                    folders = emptyList(),
                    items = emptyList(),
                    totalCount = 0,
                    indexedCount = 0,
                    isLoaded = true,
                    inventoryClipboard = emptyList(),
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    activeSubView = "marketplace",
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    onClearClipboard = {},
                    triggerManualRefresh = {},
                    onRetryInventoryLoad = {},
                    triggerUnloadedFoldersRefresh = {},
                    runBulkOperation = { _, _, _ -> },
                    handlePrimaryItemTap = {},
                    showOutfitNotice = {},
                    showOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pipBoyWidth = composeRule.onNodeWithTag("marketplace_listings_view", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected Pip-Boy MarketplaceListingsView ($pipBoyWidth) to clamp to 760.dp reading measure on 1024dp tablet",
            pipBoyWidth > 520.dp && pipBoyWidth <= 760.dp + 1.dp,
        )

        composeRule.runOnIdle { activePack = pressPack }
        composeRule.waitForIdle()

        val pressWidth = composeRule.onNodeWithTag("marketplace_listings_view", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected Pip-Boy MarketplaceListingsView under Press ($pressWidth) to clamp to 520.dp reading measure",
            pressWidth <= 520.dp + 1.dp,
        )
    }
}
