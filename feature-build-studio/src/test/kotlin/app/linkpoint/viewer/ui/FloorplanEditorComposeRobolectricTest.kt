package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FloorplanDocument
import app.linkpoint.core.scene.FloorplanEditorTool
import app.linkpoint.core.scene.FloorplanGeometryUtils
import app.linkpoint.core.scene.FloorplanPoint
import app.linkpoint.core.scene.FloorplanSlabOptions
import app.linkpoint.core.scene.FloorplanWallSegment
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class FloorplanEditorComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun floorplanEditorDialogControlsPresetUndoRedoAndInsertOffline() {
        var insertedProject: PrimforgeProject? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = {},
                    onInsertOfflineProject = { insertedProject = it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("floorplan_canvas").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floorplan_grid_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Grid 0.5m").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floorplan_tool_draw_wall")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("floorplan_tool_add_doorway")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("floorplan_tool_add_window")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("floorplan_undo").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsNotEnabled()

        // Add starter room preset -> enables Undo and Insert into Scene.
        val _ = composeRule.onNodeWithTag("floorplan_preset_room").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floorplan_undo").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_preflight_ok")
            .performScrollTo()
            .assertIsDisplayed()

        // Undo removes room -> Insert disabled, Redo enabled.
        val _ = composeRule.onNodeWithTag("floorplan_undo")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_redo").assertIsEnabled()

        // Redo restores room -> Insert emits compiled PrimforgeProject.
        val _ = composeRule.onNodeWithTag("floorplan_redo").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").performClick()
        composeRule.waitForIdle()

        assertNotNull(insertedProject)
        assertEquals(5, insertedProject!!.prims.size) // 4 walls + 1 floor slab
    }

    @Test
    fun floorplanEditorLiveModeBlocksOversizedSpanUntilAutoSplitEnabled() {
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000077")
        val parcel = ParcelInfo(
            localId = 1,
            name = "Gallery Parcel",
            description = "",
            areaSqm = 2048,
            ownerId = selfId,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val wideDoc = FloorplanDocument(
            name = "Wide Gallery",
            walls = FloorplanGeometryUtils.createRectangularRoomWalls(60f, 10f),
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
        )
        var rezzedProject: PrimforgeProject? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.LIVE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    initialDocument = wideDoc,
                    connectionState = ConnectionState.CONNECTED,
                    parcel = parcel,
                    selfId = selfId,
                    rlvaAllowsRez = true,
                    rlvaAllowsEdit = true,
                    anchorAvailable = true,
                    onDismiss = {},
                    onRezProject = { rezzedProject = it },
                )
            }
        }

        // > 54m single linkset blocks Rez Plan and surfaces warning + auto-split toggle.
        val _ = composeRule.onNodeWithTag("floorplan_rez_plan").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_preflight_warning_0")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floorplan_toggle_auto_partition")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        // After enabling auto-split linksets, Rez Plan is enabled and hands off the compiled project.
        val _ = composeRule.onNodeWithTag("floorplan_rez_plan")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertNotNull(rezzedProject)
        assertTrue(rezzedProject!!.prims.size >= 4)
    }

    @Test
    fun floorplanEditorLiveModeBlocksRlvaRezRestrictedAndInsufficientCapacity() {
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000088")
        val tinyParcel = ParcelInfo(
            localId = 1,
            name = "Tiny Parcel",
            description = "",
            areaSqm = 512,
            ownerId = selfId,
            maxPrims = 10,
            totalPrims = 8,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val roomDoc = FloorplanDocument(
            name = "Studio",
            walls = FloorplanGeometryUtils.createRectangularRoomWalls(8f, 6f),
            slabs = FloorplanSlabOptions(includeFloor = true, includeCeiling = false),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.LIVE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    initialDocument = roomDoc,
                    connectionState = ConnectionState.CONNECTED,
                    parcel = tinyParcel,
                    selfId = selfId,
                    rlvaAllowsRez = false,
                    rlvaAllowsEdit = true,
                    anchorAvailable = true,
                    onDismiss = {},
                    onRezProject = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("floorplan_rlva_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floorplan_rez_plan").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_preflight_warning_0")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun floorplanEditorOfflineModeBlocksOversizedSpanUntilAutoSplitEnabled() {
        val wideDoc = FloorplanDocument(
            name = "Wide Offline Hall",
            walls = FloorplanGeometryUtils.createRectangularRoomWalls(60f, 10f),
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
        )
        var queuedProject: PrimforgeProject? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    initialDocument = wideDoc,
                    onDismiss = {},
                    onInsertOfflineProject = {},
                    onQueueOfflineProject = { queuedProject = it },
                )
            }
        }

        // > 54m single linkset blocks both Insert into Scene and Queue for Sync in offline mode.
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_queue_outbox")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_preflight_warning_0")
            .performScrollTo()
            .assertIsDisplayed()

        // Enabling Auto-Split Linksets clears the structural blocker and enables both actions.
        val _ = composeRule.onNodeWithTag("floorplan_toggle_auto_partition")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_queue_outbox")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        val queued = requireNotNull(queuedProject)
        assertEquals("Wide Offline Hall", queued.manifest.projectName)
        assertTrue(queued.prims.size >= 4)
    }

    @Test
    fun floorplanEditorOfflineModeBlocksPrimLimitExceededUntilAutoSplitEnabled() {
        val denseWalls = (0 until 260).map { idx ->
            val y = (idx % 20) * 0.5f
            val xStart = (idx / 20) * 1.0f
            FloorplanWallSegment(
                id = "w_$idx",
                start = FloorplanPoint(xStart, y),
                end = FloorplanPoint(xStart + 0.5f, y),
            )
        }
        val denseDoc = FloorplanDocument(
            name = "Dense Offline Plan",
            walls = denseWalls,
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    initialDocument = denseDoc,
                    onDismiss = {},
                    onInsertOfflineProject = {},
                    onQueueOfflineProject = {},
                )
            }
        }

        // > 255 prims in a single linkset blocks both Insert into Scene and Queue for Sync offline.
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_queue_outbox")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_preflight_warning_0")
            .performScrollTo()
            .assertIsDisplayed()

        // Enabling Auto-Split Linksets clears the linkset limit blocker.
        val _ = composeRule.onNodeWithTag("floorplan_toggle_auto_partition")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_queue_outbox")
            .performScrollTo()
            .assertIsEnabled()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floorplanCanvasDpadCapturePlacesVerticesWithT9AndPrimaryKeys() {
        val tappedPoints = mutableListOf<FloorplanPoint>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanCanvas(
                    document = FloorplanDocument(name = "T9 Room"),
                    activeTool = FloorplanEditorTool.DRAW_WALL,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 1f),
                    chainAnchor = null,
                    onCanvasTapMeters = { tappedPoints += it },
                )
            }
        }
        composeRule.waitForIdle()

        val captureNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(DpadCaptureActiveKey))
        val _ = captureNode.requestFocus()
        composeRule.waitForIdle()

        // Enter D-pad capture via DirectionCenter (should not place yet).
        val _ = captureNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(0, tappedPoints.size)

        // All primary activation keys place a vertex while captured.
        val activationKeys = listOf(
            Key.Five,
            Key.DirectionCenter,
            Key.Enter,
            Key.NumPadEnter,
            Key.Spacebar,
            Key.ButtonA,
        )
        for (key in activationKeys) {
            val _ = captureNode.performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
        assertEquals(activationKeys.size, tappedPoints.size)

        // Pan right by one grid step (1m) and place with Key.Five.
        val _ = captureNode.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.Five)
        }
        composeRule.waitForIdle()
        assertEquals(activationKeys.size + 1, tappedPoints.size)
        assertEquals(1f, tappedPoints.last().x, 0.01f)
        assertEquals(0f, tappedPoints.last().y, 0.01f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floorplanCanvasDpadCaptureIgnoresPrimaryActivationInPanTool() {
        val tappedPoints = mutableListOf<FloorplanPoint>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanCanvas(
                    document = FloorplanDocument(name = "Pan Only"),
                    activeTool = FloorplanEditorTool.PAN,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 1f),
                    chainAnchor = null,
                    onCanvasTapMeters = { tappedPoints += it },
                )
            }
        }
        composeRule.waitForIdle()

        val captureNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(DpadCaptureActiveKey))
        val _ = captureNode.requestFocus()
        composeRule.waitForIdle()
        val _ = captureNode.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.Five)
            pressKey(Key.Enter)
            pressKey(Key.Spacebar)
        }
        composeRule.waitForIdle()
        assertEquals(0, tappedPoints.size)
    }

    @Test
    fun floorplanCanvasBoundsHeightOnCompactViewport() {
        val compactWindowHeightDp = 360f
        val expectedMaxHeight = resolveViewportBoundedCanvasMaxHeight(
            windowHeightDp = compactWindowHeightDp.dp,
            compactHeightFraction = 0.45f,
            minHeight = 140.dp,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides WindowLayoutClass(
                    widthDp = 320f,
                    heightDp = compactWindowHeightDp,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                    FloorplanCanvas(
                        document = FloorplanDocument(name = "Compact Plan"),
                        activeTool = FloorplanEditorTool.DRAW_WALL,
                        gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                        chainAnchor = null,
                        onCanvasTapMeters = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val canvasBounds = composeRule.onNodeWithTag("floorplan_canvas").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compact FloorplanCanvas height (${canvasBounds.height}) <= $expectedMaxHeight + 2dp",
            canvasBounds.height <= expectedMaxHeight + 2.dp,
        )
    }

    @Test
    fun floorplanEditorRendersGridBadgeUnderBrutalistLayout() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.BRUTALIST,
            ) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = {},
                    onInsertOfflineProject = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("floorplan_canvas").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floorplan_grid_badge")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(1.dp)
            .assertHeightIsAtLeast(1.dp)
        val _ = composeRule.onNodeWithText("Grid 0.5m").assertIsDisplayed()
    }

    private fun assertSideBySidePanes(leading: DpRect, trailing: DpRect, label: String) {
        assertTrue(
            "Expected $label panes side-by-side (leading=$leading, trailing=$trailing)",
            leading.right <= trailing.left + 1.dp &&
                leading.top < trailing.bottom &&
                trailing.top < leading.bottom,
        )
    }

    private fun assertStackedPanes(leading: DpRect, trailing: DpRect, label: String) {
        assertTrue(
            "Expected $label panes stacked vertically (leading=$leading, trailing=$trailing)",
            leading.bottom <= trailing.top + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun floorplanEditorDialogUsesWideTwoPaneLayoutOn840dpTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }, layout = LayoutPacks.PRESS) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = {},
                    onInsertOfflineProject = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("floorplan_dialog_root", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected CREATIVE_STUDIO dialog body width (${rootBounds.width}) to exceed 520.dp on 840x1200 tablet",
            rootBounds.width > 520.dp,
        )
        val canvasPane = composeRule.onNodeWithTag("floorplan_canvas_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inspectorPane = composeRule.onNodeWithTag("floorplan_inspector_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(canvasPane, inspectorPane, "FloorplanEditorDialog (840x1200)")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun floorplanEditorDialogUsesWideTwoPaneLayoutOn1280dpTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }, layout = LayoutPacks.PRESS) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = {},
                    onInsertOfflineProject = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("floorplan_dialog_root", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected CREATIVE_STUDIO dialog body width (${rootBounds.width}) to exceed 560.dp on 1280x800 tablet",
            rootBounds.width > 560.dp,
        )
        val canvasPane = composeRule.onNodeWithTag("floorplan_canvas_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inspectorPane = composeRule.onNodeWithTag("floorplan_inspector_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(canvasPane, inspectorPane, "FloorplanEditorDialog (1280x800)")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun floorplanEditorDialogStacksSingleColumnOnPhone() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = {},
                    onInsertOfflineProject = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvasPane = composeRule.onNodeWithTag("floorplan_canvas_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inspectorPane = composeRule.onNodeWithTag("floorplan_inspector_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(canvasPane, inspectorPane, "FloorplanEditorDialog (412x915)")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun floorplanEditorDialogFallsBackToSingleColumnOnCompactHeight() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = {},
                    onInsertOfflineProject = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvasPane = composeRule.onNodeWithTag("floorplan_canvas_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val inspectorPane = composeRule.onNodeWithTag("floorplan_inspector_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(canvasPane, inspectorPane, "FloorplanEditorDialog (640x360 compact height)")
    }
}
