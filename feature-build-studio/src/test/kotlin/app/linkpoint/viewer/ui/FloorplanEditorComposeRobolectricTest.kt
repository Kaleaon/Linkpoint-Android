package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.view.View
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.app.ActivityOptionsCompat
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FloorplanDocument
import app.linkpoint.core.scene.FloorplanEditorHistory
import app.linkpoint.core.scene.FloorplanEditorTool
import app.linkpoint.core.scene.FloorplanGeometryUtils
import app.linkpoint.core.scene.FloorplanPoint
import app.linkpoint.core.scene.FloorplanSlabOptions
import app.linkpoint.core.scene.FloorplanWallSegment
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.min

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

    @Test
    fun floorplanCanvasRegistersCapSafeSystemGestureExclusionAndClearsOnDismiss() {
        var hostView: View? = null
        var showCanvas by mutableStateOf(true)

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowLayoutClass provides WindowLayoutClass(
                    widthDp = 412f,
                    heightDp = 915f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                    if (showCanvas) {
                        FloorplanCanvas(
                            document = FloorplanDocument(name = "Gesture Exclusion Plan"),
                            activeTool = FloorplanEditorTool.PAN,
                            gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                            chainAnchor = null,
                            onCanvasTapMeters = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val canvasNode = composeRule.onNodeWithTag("floorplan_canvas")
        val _ = canvasNode.assertIsDisplayed()
        val canvasBounds = canvasNode.getUnclippedBoundsInRoot()

        val activeRects = view.systemGestureExclusionRects
        assertEquals(
            "Expected one systemGestureExclusion rect for floorplan_canvas",
            1,
            activeRects.size,
        )
        val activeRect = activeRects.single()
        val canvasHeightPx = (canvasBounds.bottom.value - canvasBounds.top.value) * density
        val expectedHeightPx = min(canvasHeightPx, 200f * density)
        val expectedCenterYPx = ((canvasBounds.top.value + canvasBounds.bottom.value) * 0.5f) * density
        val actualCenterYPx = (activeRect.top + activeRect.bottom) * 0.5f
        assertTrue(
            "Floorplan canvas exclusion height (${activeRect.height() / density}dp) must stay within 200dp cap",
            activeRect.height() / density <= 200.5f,
        )
        assertTrue(
            "Floorplan canvas exclusion height (${activeRect.height()}) should match capped height ($expectedHeightPx)",
            abs(activeRect.height() - expectedHeightPx) <= 2f,
        )
        assertTrue(
            "Floorplan canvas exclusion rect must stay vertically centered (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
            abs(actualCenterYPx - expectedCenterYPx) <= 2f,
        )

        composeRule.runOnUiThread { showCanvas = false }
        composeRule.waitForIdle()
        assertTrue(
            "Dismissed floorplan canvas must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )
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

    private class FakeFloorplanSafProvider : ContentProvider() {
        val deleteDocumentCalls = AtomicInteger(0)
        val openedModes = mutableListOf<String>()
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            val _ = openedModes.add(mode)
            return openFileBehavior(uri, mode)
        }

        override fun call(
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle? {
            if (method == "android:deleteDocument") {
                val _ = deleteDocumentCalls.incrementAndGet()
                return Bundle()
            }
            return super.call(method, arg, extras)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Test
    fun floorplanEditorSafPfsExportSurvivesRecreationAndTruncatesExistingFile() {
        val authority = "app.linkpoint.test.floorplan.saf.export"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeFloorplanSafProvider::class.java)
            .create(info)
            .get()
        val backingFile = File.createTempFile("floorplan_pfs_export_", ".pfs")
        // Seed with trailing junk larger than a small .pfs archive to verify "wt" truncation.
        backingFile.writeBytes(ByteArray(128 * 1024) { 0x5A })
        provider.openFileBehavior = { _, mode ->
            val flags = if (mode == SafDocumentWriter.WRITE_TRUNCATE_MODE) {
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.parseMode(mode)
            }
            ParcelFileDescriptor.open(backingFile, flags)
        }

        var lastRequestCode: Int? = null
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                lastRequestCode = requestCode
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        val statuses = mutableListOf<Pair<String, Boolean>>()
        val documentUri = DocumentsContract.buildDocumentUri(authority, "floorplan.pfs")

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                        FloorplanEditorDialog(
                            mode = FloorplanEditorMode.OFFLINE,
                            gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                            onDismiss = {},
                            onStatus = { msg, isError -> val _ = statuses.add(msg to isError) },
                        )
                    }
                }
            }

            // Add starter room preset so compiled project has 5 prims (4 walls + floor slab).
            val _ = composeRule.onNodeWithTag("floorplan_preset_room").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("floorplan_export_pfs")
                .performScrollTo()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { lastRequestCode != null }

            // Emulate Activity recreation while the SAF CreateDocument picker is open.
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                val _ = registry.dispatchResult(requireNotNull(lastRequestCode), documentUri)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                statuses.any { !it.second }
            }
            assertEquals(listOf(SafDocumentWriter.WRITE_TRUNCATE_MODE), provider.openedModes)
            assertEquals(0, provider.deleteDocumentCalls.get())
            assertTrue(
                "Expected truncated file smaller than 128 KiB seed, got ${backingFile.length()}",
                backingFile.length() < 128 * 1024L,
            )
            val parsed = backingFile.inputStream().use { PrimforgeProjectCodec.read(it) }
            assertEquals(5, parsed.project.prims.size)
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun floorplanEditorSafPfsExportReportsErrorWhenNoPickerAppIsAvailable() {
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ): Unit = throw ActivityNotFoundException("No SAF picker")
            }
        }
        val statuses = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                    FloorplanEditorDialog(
                        mode = FloorplanEditorMode.OFFLINE,
                        gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                        onDismiss = {},
                        onStatus = { msg, isError -> val _ = statuses.add(msg to isError) },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("floorplan_preset_room").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floorplan_export_pfs")
            .performScrollTo()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) { statuses.any { it.second } }
        val _ = composeRule.onNodeWithTag("floorplan_export_status")
            .performScrollTo()
            .assertIsDisplayed()
        assertTrue(statuses.last().second)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floorplanCanvasExposesSemanticsAndDpadCaptureStateDescription() {
        var doc by mutableStateOf(FloorplanDocument(name = "Empty Plan"))
        var tool by mutableStateOf(FloorplanEditorTool.DRAW_WALL)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanCanvas(
                    document = doc,
                    activeTool = tool,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    chainAnchor = null,
                    onCanvasTapMeters = {},
                )
            }
        }
        composeRule.waitForIdle()

        val captureNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(DpadCaptureActiveKey))
        val _ = captureNode.assertContentDescriptionEquals("2D floorplan drawing canvas")
        val initialState = captureNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Wall tool, 0 walls, grid 0.5m", initialState)

        // Focus and enter D-pad capture: stateDescription keeps base state and appends captured status.
        val _ = captureNode.requestFocus()
        composeRule.waitForIdle()
        val _ = captureNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        val capturedState = captureNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertNotNull(capturedState)
        assertTrue(
            "Expected captured stateDescription to include base state, got: $capturedState",
            capturedState!!.startsWith("Wall tool, 0 walls, grid 0.5m."),
        )
        assertTrue(
            "Expected captured stateDescription to append capture status beyond base state, got: $capturedState",
            capturedState.length > "Wall tool, 0 walls, grid 0.5m.".length,
        )

        // Exit capture and update to 1 wall with Doorway tool to verify singular pluralization & live updates.
        val _ = captureNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.runOnUiThread {
            tool = FloorplanEditorTool.ADD_DOORWAY
            doc = doc.copy(
                walls = listOf(
                    FloorplanWallSegment(
                        id = "wall_1",
                        start = FloorplanPoint(0f, 0f),
                        end = FloorplanPoint(4f, 0f),
                    ),
                ),
            )
        }
        composeRule.waitForIdle()

        val singleWallState = captureNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Doorway tool, 1 wall, grid 0.5m", singleWallState)
    }

    @Test
    fun floorplanStepperChipsExposeDescriptiveContentDescriptions() {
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

        val expectedDescriptions = linkedMapOf(
            "floorplan_zoom_out" to "Zoom out floorplan",
            "floorplan_zoom_in" to "Zoom in floorplan",
            "floorplan_height_dec" to "Decrease wall height",
            "floorplan_height_inc" to "Increase wall height",
            "floorplan_thickness_dec" to "Decrease wall thickness",
            "floorplan_thickness_inc" to "Increase wall thickness",
        )
        for ((tag, expectedCd) in expectedDescriptions) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
                .assertIsDisplayed()
                .assertContentDescriptionEquals(expectedCd)
            val textEntries = node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
                ?.map { it.text }
                .orEmpty()
            assertFalse(
                "Stepper $tag should not expose bare punctuation text semantics, found: $textEntries",
                textEntries.any { it == "-" || it == "+" },
            )
        }
    }

    @Test
    fun floorplanToolPickerExposesRadioGroupSemantics() {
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

        val _ = composeRule.onNodeWithTag("floorplan_tool_group")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val toolTags = listOf(
            "floorplan_tool_draw_wall",
            "floorplan_tool_add_doorway",
            "floorplan_tool_add_window",
            "floorplan_tool_erase",
            "floorplan_tool_pan",
        )
        for (tag in toolTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        }

        val _ = composeRule.onNodeWithTag("floorplan_tool_draw_wall").assertIsSelected()
        val _ = composeRule.onNodeWithTag("floorplan_tool_add_doorway")
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floorplan_tool_draw_wall").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("floorplan_tool_add_doorway").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun floorplanPreflightSummariesWrapWithoutEllipsisAtLargeFontScale() {
        val roomDoc = FloorplanDocument(
            name = "Large Text Room",
            walls = FloorplanGeometryUtils.createRectangularRoomWalls(8f, 6f),
            slabs = FloorplanSlabOptions(includeFloor = true, includeCeiling = false),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                    FloorplanEditorDialog(
                        mode = FloorplanEditorMode.OFFLINE,
                        gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                        initialDocument = roomDoc,
                        onDismiss = {},
                        onInsertOfflineProject = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf("floorplan_budget_summary", "floorplan_dimensions_summary")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            val semanticsNode = node.fetchSemanticsNode()
            val layoutResults = mutableListOf<TextLayoutResult>()
            val getTextLayoutResult = semanticsNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)
            assertNotNull("Expected GetTextLayoutResult semantics action on $tag", getTextLayoutResult)
            val populated = getTextLayoutResult!!.action?.invoke(layoutResults) == true
            assertTrue("Expected TextLayoutResult to be populated for $tag", populated && layoutResults.isNotEmpty())
            val layoutResult = layoutResults.first()
            assertEquals(
                "Expected $tag to allow unlimited line wrapping at fontScale=2f",
                Int.MAX_VALUE,
                layoutResult.layoutInput.maxLines,
            )
            assertTrue(
                "Expected $tag to enable softWrap at fontScale=2f",
                layoutResult.layoutInput.softWrap,
            )
            assertNotEquals(
                "Expected $tag not to clamp with TextOverflow.Ellipsis at fontScale=2f",
                TextOverflow.Ellipsis,
                layoutResult.layoutInput.overflow,
            )
            assertFalse(
                "Expected $tag not to ellipsize any rendered line at fontScale=2f",
                (0 until layoutResult.lineCount).any { line -> layoutResult.isLineEllipsized(line) },
            )
            assertFalse(
                "Expected $tag not to overflow vertically at fontScale=2f",
                layoutResult.didOverflowHeight,
            )
        }
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline")
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp", fontScale = 2.0f)
    fun floorplanStepperControlsStackAndStayInteractiveAt2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                    FloorplanEditorDialog(
                        mode = FloorplanEditorMode.OFFLINE,
                        gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                        onDismiss = {},
                        onInsertOfflineProject = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val heightIncNode = composeRule.onNodeWithTag("floorplan_height_inc")
        val _ = heightIncNode
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Height 3.4m")
            .performScrollTo()
            .assertIsDisplayed()

        val thicknessIncNode = composeRule.onNodeWithTag("floorplan_thickness_inc")
        val _ = thicknessIncNode
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Thick 0.3m")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun floorplanEditorDialogPreservesDocumentHistoryToolAndAnchorAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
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

        // Commit room preset, then increase wall height, then undo once so both undo & redo stacks are populated.
        val _ = composeRule.onNodeWithTag("floorplan_preset_room").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_height_inc")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Height 3.4m")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floorplan_undo")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_tool_add_doorway")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Simulate Android configuration change / process recreation.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // Walls, undo/redo stacks, and active tool must all survive recreation.
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_undo").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_redo").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_tool_add_doorway").assertIsSelected()

        // Redo restores the 3.4m wall height edit from the restored redo stack.
        val _ = composeRule.onNodeWithTag("floorplan_redo")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Height 3.4m")
            .performScrollTo()
            .assertIsDisplayed()

        // Undoing twice returns to the initial empty document.
        val _ = composeRule.onNodeWithTag("floorplan_undo")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_undo")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floorplan_undo").assertIsNotEnabled()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floorplanEditorDialogPreservesChainAnchorAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 1f),
                    onDismiss = {},
                    onInsertOfflineProject = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floorplan_new_chain").assertIsNotEnabled()
        val captureNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(DpadCaptureActiveKey))
        val _ = captureNode.requestFocus()
        composeRule.waitForIdle()
        val _ = captureNode.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.Five)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_new_chain").assertIsEnabled()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floorplan_new_chain").assertIsEnabled()
    }

    @Test
    fun floorplanEditorDialogDismissesCleanImmediatelyAndPromptsWhenDirty() {
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = { dismissCount++ },
                    onInsertOfflineProject = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Clean close dismisses immediately without showing confirmation dialog.
        val _ = composeRule.onNodeWithTag("floorplan_close").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Dirty close prompts with ConfirmDiscardChangesDialog.
        val _ = composeRule.onNodeWithTag("floorplan_preset_room").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_close").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").assertIsDisplayed()

        // Keep Editing closes confirmation and preserves editor state.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floorplan_insert_offline").assertIsEnabled()

        // Discard invokes onDismiss.
        val _ = composeRule.onNodeWithTag("floorplan_close").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(2, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floorplanEditorDialogPromptsOnCloseWhenOnlyChainAnchorIsActive() {
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 1f),
                    onDismiss = { dismissCount++ },
                    onInsertOfflineProject = {},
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
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        // Active chainAnchor with no committed walls still triggers discard confirmation.
        val _ = composeRule.onNodeWithTag("floorplan_close").performClick()
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()

        // Keep editing, clear chainAnchor, then closing dismisses immediately.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_new_chain").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_close").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floorplanCanvasPreservesZoomAndPanAcrossRecreation() {
        val tappedPoints = mutableListOf<FloorplanPoint>()
        val restorationTester = StateRestorationTester(composeRule)

        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                FloorplanCanvas(
                    document = FloorplanDocument(name = "Viewport Restore"),
                    activeTool = FloorplanEditorTool.DRAW_WALL,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 1f),
                    chainAnchor = null,
                    onCanvasTapMeters = { tappedPoints += it },
                )
            }
        }
        composeRule.waitForIdle()

        // Zoom in twice and pan right by 1m via D-pad capture.
        val _ = composeRule.onNodeWithTag("floorplan_zoom_in").performClick()
        val _ = composeRule.onNodeWithTag("floorplan_zoom_in").performClick()
        composeRule.waitForIdle()

        val captureNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(DpadCaptureActiveKey))
        val _ = captureNode.requestFocus()
        composeRule.waitForIdle()
        val _ = captureNode.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()

        // Recreate and verify the saved pan offset and zoom scale are restored.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val restoredCaptureNode = composeRule.onNode(SemanticsMatcher.keyIsDefined(DpadCaptureActiveKey))
        val _ = restoredCaptureNode.requestFocus()
        composeRule.waitForIdle()
        val _ = restoredCaptureNode.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.Five)
            pressKey(Key.DirectionRight)
            pressKey(Key.Five)
        }
        composeRule.waitForIdle()

        assertEquals(2, tappedPoints.size)
        assertEquals(1f, tappedPoints[0].x, 0.02f)
        assertEquals(0f, tappedPoints[0].y, 0.02f)
        assertEquals(2f, tappedPoints[1].x, 0.02f)
        assertEquals(0f, tappedPoints[1].y, 0.02f)
    }

    @Test
    fun floorplanCanvasTransformGestureAnchorsZoomToCentroidAndGuardsBounds() {
        val canvasSize = IntSize(width = 400, height = 300)
        val center = Offset(200f, 150f)
        val initialScale = 20f
        val initialPan = Offset(10f, -20f)
        val centroid = Offset(300f, 100f)

        // World point under centroid before zoom.
        val worldXBefore = (centroid.x - (center.x + initialPan.x)) / initialScale
        val worldYBefore = ((center.y + initialPan.y) - centroid.y) / initialScale

        val zoomed = applyFloorplanTransformGesture(
            currentPixelsPerMeter = initialScale,
            currentPanOffsetPx = initialPan,
            canvasSize = canvasSize,
            centroid = centroid,
            pan = Offset.Zero,
            zoom = 2f,
        )
        assertEquals(40f, zoomed.pixelsPerMeter, 0.001f)
        val screenXAfter = center.x + zoomed.panOffsetPx.x + worldXBefore * zoomed.pixelsPerMeter
        val screenYAfter = center.y + zoomed.panOffsetPx.y - worldYBefore * zoomed.pixelsPerMeter
        assertEquals(centroid.x, screenXAfter, 0.01f)
        assertEquals(centroid.y, screenYAfter, 0.01f)

        // Combined zoom + pan keeps world point under centroid + pan.
        val panDelta = Offset(15f, -10f)
        val zoomedAndPanned = applyFloorplanTransformGesture(
            currentPixelsPerMeter = initialScale,
            currentPanOffsetPx = initialPan,
            canvasSize = canvasSize,
            centroid = centroid,
            pan = panDelta,
            zoom = 1.5f,
        )
        val pannedScreenX = center.x + zoomedAndPanned.panOffsetPx.x + worldXBefore * zoomedAndPanned.pixelsPerMeter
        val pannedScreenY = center.y + zoomedAndPanned.panOffsetPx.y - worldYBefore * zoomedAndPanned.pixelsPerMeter
        assertEquals(centroid.x + panDelta.x, pannedScreenX, 0.01f)
        assertEquals(centroid.y + panDelta.y, pannedScreenY, 0.01f)

        // Zooming beyond max bound (effectiveZoom == 1) must not shift panOffsetPx.
        val clampedMax = applyFloorplanTransformGesture(
            currentPixelsPerMeter = 96f,
            currentPanOffsetPx = initialPan,
            canvasSize = canvasSize,
            centroid = centroid,
            pan = Offset.Zero,
            zoom = 2f,
        )
        assertEquals(96f, clampedMax.pixelsPerMeter, 0.001f)
        assertEquals(initialPan, clampedMax.panOffsetPx)

        // Zooming before layout (canvasSize == IntSize.Zero) must not shift panOffsetPx by centroid.
        val zeroSize = applyFloorplanTransformGesture(
            currentPixelsPerMeter = initialScale,
            currentPanOffsetPx = initialPan,
            canvasSize = IntSize.Zero,
            centroid = centroid,
            pan = Offset.Zero,
            zoom = 2f,
        )
        assertEquals(40f, zeroSize.pixelsPerMeter, 0.001f)
        assertEquals(initialPan, zeroSize.panOffsetPx)
    }

    @Test
    fun floorplanEditorHistorySaverCapsLargeHistoryWhilePreservingCurrent() {
        val history = FloorplanEditorHistory(FloorplanDocument(name = "Base"))
        repeat(25) { idx ->
            val walls = (0 until 40).map { w ->
                FloorplanWallSegment(
                    id = "wall_${idx}_$w",
                    start = FloorplanPoint(w.toFloat(), idx.toFloat()),
                    end = FloorplanPoint(w + 1f, idx.toFloat()),
                )
            }
            val _ = history.commit(FloorplanDocument(name = "Rev $idx", walls = walls))
        }

        val encoded = encodeFloorplanHistorySnapshot(
            snapshot = history.snapshot(maxEntriesPerStack = MAX_SAVED_FLOORPLAN_HISTORY_ENTRIES),
            maxBytes = 4096,
        )
        assertTrue("Expected encoded history (${encoded.size} bytes) to stay bounded", encoded.size <= 4096)

        val decoded = decodeFloorplanHistorySnapshot(encoded)
        assertNotNull(decoded)
        assertEquals(history.current, decoded!!.current)
        assertTrue(decoded.undoStack.isNotEmpty())
        assertTrue(decoded.undoStack.size < 25)
        assertEquals("Rev 23", decoded.undoStack.last().name)
    }
}
