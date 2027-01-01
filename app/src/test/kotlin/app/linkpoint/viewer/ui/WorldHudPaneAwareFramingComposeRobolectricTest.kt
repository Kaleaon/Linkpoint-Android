package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.addHudToolbarButton
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.resetHudToolbarLayoutSettings
import app.linkpoint.viewer.setHudToolbarDisplayMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying pane-aware framing and bounds for:
 * - [WorldSideToolbarDockRails] in `BOOK` (`600.dp`, `760.dp`, `840.dp`) and `TABLETOP` postures
 * - [DesktopCameraHudTaskbarToggle] and `CHAT_BAR` non-overlap and docked-tool safety in `BOOK`
 *   (`840.dp`) and `TABLETOP` postures
 * - Slot 2 Top-End controls (`McpHudKillSwitchChip`, `WorldHudRestoreControls`,
 *   `WorldZenToggleButton`) wrapping cleanly inside the trailing `BOOK` pane (`600.dp`, `760.dp`,
 *   `840.dp`) and upper `TABLETOP` pane with >= 48.dp touch targets.
 */
@RunWith(RobolectricTestRunner::class)
class WorldHudPaneAwareFramingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertInsideBounds(
        label: String,
        child: DpRect,
        container: DpRect,
        toleranceDp: Dp = 1.dp,
    ) {
        assertTrue(
            "$label must have positive size (got ${child.right - child.left} x ${child.bottom - child.top})",
            child.right > child.left && child.bottom > child.top,
        )
        assertTrue(
            "$label left (${child.left}) must stay >= container left (${container.left})",
            child.left >= container.left - toleranceDp,
        )
        assertTrue(
            "$label right (${child.right}) must stay <= container right (${container.right})",
            child.right <= container.right + toleranceDp,
        )
        assertTrue(
            "$label top (${child.top}) must stay >= container top (${container.top})",
            child.top >= container.top - toleranceDp,
        )
        assertTrue(
            "$label bottom (${child.bottom}) must stay <= container bottom (${container.bottom})",
            child.bottom <= container.bottom + toleranceDp,
        )
    }

    private fun assertDisjointFromBookHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hingePx: HingeBoundsPx,
        expectTrailingPane: Boolean,
    ) {
        val leftPx = with(density) { boundsDp.left.toPx() }
        val rightPx = with(density) { boundsDp.right.toPx() }
        assertTrue("$label must have positive width", rightPx > leftPx)
        if (expectTrailingPane) {
            assertTrue(
                "$label left (${leftPx}px) must stay to the right of vertical hinge right (${hingePx.right}px)",
                leftPx >= hingePx.right - 1f,
            )
        } else {
            assertTrue(
                "$label right (${rightPx}px) must stay to the left of vertical hinge left (${hingePx.left}px)",
                rightPx <= hingePx.left + 1f,
            )
        }
    }

    private fun assertDisjointFromTabletopHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hingePx: HingeBoundsPx,
        expectUpperPane: Boolean,
    ) {
        val topPx = with(density) { boundsDp.top.toPx() }
        val bottomPx = with(density) { boundsDp.bottom.toPx() }
        assertTrue("$label must have positive height", bottomPx > topPx)
        if (expectUpperPane) {
            assertTrue(
                "$label bottom (${bottomPx}px) must stay above horizontal hinge top (${hingePx.top}px)",
                bottomPx <= hingePx.top + 1f,
            )
        } else {
            assertTrue(
                "$label top (${topPx}px) must stay below horizontal hinge bottom (${hingePx.bottom}px)",
                topPx >= hingePx.bottom - 1f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun sideToolbarRailsStayWithinActiveBookPaneBoundsAcross600To840dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        lateinit var density: Density
        var viewportWidthDp by mutableStateOf(600.dp)
        var bookHinge by mutableStateOf(HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 768))

        try {
            host.resetHudToolbarLayoutSettings()
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_AND_LABELS)
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_AND_LABELS)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_WORLD_MAP)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_FRIENDS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_MINI_MAP)

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                val posture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    hingeBoundsPx = bookHinge,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                )
                CompositionLocalProvider(LocalWindowPosture provides posture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.size(width = viewportWidthDp, height = 768.dp)) {
                            WorldScreenHudTestHost(host = host, selection = selection)
                        }
                    }
                }
            }

            val bookWidths = listOf(
                600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 768),
                760.dp to HingeBoundsPx(left = 368, top = 0, right = 392, bottom = 768),
                840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 768),
            )
            for ((widthDp, hinge) in bookWidths) {
                composeRule.runOnUiThread {
                    viewportWidthDp = widthDp
                    bookHinge = hinge
                }
                composeRule.waitForIdle()

                val leftPane = composeRule.onNodeWithTag("world_toolbar_left_hinge_pane").getUnclippedBoundsInRoot()
                val rightPane = composeRule.onNodeWithTag("world_toolbar_right_hinge_pane").getUnclippedBoundsInRoot()
                val leftRail = composeRule.onNodeWithTag("world_toolbar_rail_left").getUnclippedBoundsInRoot()
                val rightRail = composeRule.onNodeWithTag("world_toolbar_rail_right").getUnclippedBoundsInRoot()

                assertInsideBounds("LEFT rail ($widthDp)", leftRail, leftPane)
                assertInsideBounds("RIGHT rail ($widthDp)", rightRail, rightPane)
                assertDisjointFromBookHinge("LEFT rail ($widthDp)", leftRail, density, hinge, expectTrailingPane = false)
                assertDisjointFromBookHinge("RIGHT rail ($widthDp)", rightRail, density, hinge, expectTrailingPane = true)

                val leftPaneWidth = leftPane.right - leftPane.left
                val rightPaneWidth = rightPane.right - rightPane.left
                assertTrue(
                    "LEFT rail width (${leftRail.right - leftRail.left}) must stay <= 34% of book pane ($leftPaneWidth) at $widthDp",
                    leftRail.right - leftRail.left <= leftPaneWidth * 0.34f + 1.dp,
                )
                assertTrue(
                    "RIGHT rail width (${rightRail.right - rightRail.left}) must stay <= 34% of book pane ($rightPaneWidth) at $widthDp",
                    rightRail.right - rightRail.left <= rightPaneWidth * 0.34f + 1.dp,
                )
            }
        } finally {
            host.resetHudToolbarLayoutSettings()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun sideToolbarRailsRetainUsableHeightAboveHingeInTabletopPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        lateinit var density: Density
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        try {
            host.resetHudToolbarLayoutSettings()
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_WORLD_MAP)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_FRIENDS)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_MINI_MAP)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.CORE_CAM)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_OUTFITS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PLACES)

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(host = host, selection = selection)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val leftPane = composeRule.onNodeWithTag("world_toolbar_left_hinge_pane").getUnclippedBoundsInRoot()
            val rightPane = composeRule.onNodeWithTag("world_toolbar_right_hinge_pane").getUnclippedBoundsInRoot()
            val leftRail = composeRule.onNodeWithTag("world_toolbar_rail_left").getUnclippedBoundsInRoot()
            val rightRail = composeRule.onNodeWithTag("world_toolbar_rail_right").getUnclippedBoundsInRoot()

            assertInsideBounds("Tabletop LEFT rail", leftRail, leftPane)
            assertInsideBounds("Tabletop RIGHT rail", rightRail, rightPane)
            assertDisjointFromTabletopHinge("Tabletop LEFT rail", leftRail, density, tabletopHinge, expectUpperPane = true)
            assertDisjointFromTabletopHinge("Tabletop RIGHT rail", rightRail, density, tabletopHinge, expectUpperPane = true)
            assertTrue(
                "Tabletop LEFT rail with 5 buttons must retain usable height >= 200.dp (got ${leftRail.bottom - leftRail.top})",
                leftRail.bottom - leftRail.top >= 200.dp,
            )
        } finally {
            host.resetHudToolbarLayoutSettings()
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun desktopCameraTaskbarToggleStaysInsideTrailingBookPaneWithoutChatOverlapOrDockedToolOverflow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        lateinit var density: Density
        val bookHinge = HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 768)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        try {
            host.closePlacesDrawer()
            host.showAllHudClusters()

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(host = host, selection = selection)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val togglePane = composeRule
                .onNodeWithTag("world_desktop_camera_taskbar_toggle_hinge_pane")
                .getUnclippedBoundsInRoot()
            val toggleBounds = composeRule
                .onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val chatBounds = composeRule
                .onNodeWithTag("world_chat_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertInsideBounds("Taskbar toggle (docked tool closed)", toggleBounds, togglePane)
            assertDisjointFromBookHinge("Taskbar toggle (docked tool closed)", toggleBounds, density, bookHinge, expectTrailingPane = true)
            assertDisjointFromBookHinge("Chat bar (docked tool closed)", chatBounds, density, bookHinge, expectTrailingPane = true)
            assertTrue(
                "CHAT_BAR right (${chatBounds.right}) must not overlap DesktopCameraHudTaskbarToggle left (${toggleBounds.left})",
                chatBounds.right <= toggleBounds.left + 0.5.dp,
            )

            // Open a docked trailing tool: trailingDrawerClearance must NOT push the toggle across the vertical hinge.
            composeRule.runOnUiThread {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
            }
            composeRule.waitForIdle()

            val toggleBoundsWithDockedTool = composeRule
                .onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertInsideBounds("Taskbar toggle (docked tool open)", toggleBoundsWithDockedTool, togglePane)
            assertDisjointFromBookHinge("Taskbar toggle (docked tool open)", toggleBoundsWithDockedTool, density, bookHinge, expectTrailingPane = true)
        } finally {
            host.closePlacesDrawer()
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun topEndControlsWrapInsideTrailingBookPaneAcross600To840dpWithMcpAndRestoreControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        lateinit var density: Density
        var viewportWidthDp by mutableStateOf(600.dp)
        var bookHinge by mutableStateOf(HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 768))

        try {
            host.setHudTopEssentialsBarVisible(false)
            host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD)

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                val posture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    hingeBoundsPx = bookHinge,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                )
                CompositionLocalProvider(LocalWindowPosture provides posture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.size(width = viewportWidthDp, height = 768.dp)) {
                            WorldScreenHudTestHost(host = host, selection = selection)
                        }
                    }
                }
            }

            val bookWidths = listOf(
                600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 768),
                760.dp to HingeBoundsPx(left = 368, top = 0, right = 392, bottom = 768),
                840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 768),
            )
            for ((widthDp, hinge) in bookWidths) {
                composeRule.runOnUiThread {
                    viewportWidthDp = widthDp
                    bookHinge = hinge
                }
                composeRule.waitForIdle()

                val topEndPane = composeRule
                    .onNodeWithTag("world_top_end_controls_hinge_pane")
                    .getUnclippedBoundsInRoot()
                val topEndRow = composeRule
                    .onNodeWithTag("world_top_end_controls_row")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val restoreChip = composeRule
                    .onNodeWithTag("world_hud_restore_chip")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val quickPrefsBtn = composeRule
                    .onNodeWithTag("world_hud_quick_prefs_restore_button")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val zenBtn = composeRule
                    .onNodeWithTag("world_zen_toggle")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()

                assertInsideBounds("Top-end row ($widthDp)", topEndRow, topEndPane)
                assertDisjointFromBookHinge("Top-end row ($widthDp)", topEndRow, density, hinge, expectTrailingPane = true)
                assertInsideBounds("Restore chip ($widthDp)", restoreChip, topEndPane)
                assertInsideBounds("Quick prefs restore button ($widthDp)", quickPrefsBtn, topEndPane)
                assertInsideBounds("Zen toggle ($widthDp)", zenBtn, topEndPane)

                assertTrue(
                    "Restore chip height (${restoreChip.bottom - restoreChip.top}) must be >= $HUD_MIN_TOUCH_TARGET",
                    restoreChip.bottom - restoreChip.top >= HUD_MIN_TOUCH_TARGET - 0.5.dp,
                )
                assertTrue(
                    "Quick prefs button height (${quickPrefsBtn.bottom - quickPrefsBtn.top}) must be >= $HUD_MIN_TOUCH_TARGET",
                    quickPrefsBtn.bottom - quickPrefsBtn.top >= HUD_MIN_TOUCH_TARGET - 0.5.dp,
                )
                assertTrue(
                    "Zen toggle height (${zenBtn.bottom - zenBtn.top}) must be >= $HUD_MIN_TOUCH_TARGET",
                    zenBtn.bottom - zenBtn.top >= HUD_MIN_TOUCH_TARGET - 0.5.dp,
                )
            }
        } finally {
            host.resetMcpKillSwitch()
            host.showAllHudClusters()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun topEndControlsStayAboveTabletopHingeWithMcpAndRestoreControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        lateinit var density: Density
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        try {
            host.setHudTopEssentialsBarVisible(false)
            host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD)

            composeRule.setContent {
                density = LocalDensity.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            WorldScreenHudTestHost(host = host, selection = selection)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val topEndPane = composeRule
                .onNodeWithTag("world_top_end_controls_hinge_pane")
                .getUnclippedBoundsInRoot()
            val topEndRow = composeRule
                .onNodeWithTag("world_top_end_controls_row")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertInsideBounds("Tabletop top-end row", topEndRow, topEndPane)
            assertDisjointFromTabletopHinge("Tabletop top-end row", topEndRow, density, tabletopHinge, expectUpperPane = true)
        } finally {
            host.resetMcpKillSwitch()
            host.showAllHudClusters()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun sideToolbarRailsStayInBoundsOn640x360LandscapeAndShiftAboveIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        lateinit var hostView: View

        try {
            host.resetHudToolbarLayoutSettings()
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_WORLD_MAP)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_FRIENDS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_OUTFITS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PLACES)

            composeRule.setContent {
                hostView = LocalView.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldScreenHudTestHost(host = host, selection = selection)
                    }
                }
            }
            composeRule.waitForIdle()

            val viewport = DpRect(left = 0.dp, top = 0.dp, right = 640.dp, bottom = 360.dp)
            val leftBaseline = composeRule.onNodeWithTag("world_toolbar_rail_left").assertIsDisplayed().getUnclippedBoundsInRoot()
            val rightBaseline = composeRule.onNodeWithTag("world_toolbar_rail_right").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertInsideBounds("640x360 LEFT rail", leftBaseline, viewport)
            assertInsideBounds("640x360 RIGHT rail", rightBaseline, viewport)
            assertTrue(
                "LEFT rail height (${leftBaseline.bottom - leftBaseline.top}) must be >= $HUD_MIN_TOUCH_TARGET",
                leftBaseline.bottom - leftBaseline.top >= HUD_MIN_TOUCH_TARGET - 0.5.dp,
            )
            assertTrue(
                "RIGHT rail height (${rightBaseline.bottom - rightBaseline.top}) must be >= $HUD_MIN_TOUCH_TARGET",
                rightBaseline.bottom - rightBaseline.top >= HUD_MIN_TOUCH_TARGET - 0.5.dp,
            )

            // Dispatch a 160dp soft keyboard inset and verify both rails shift above the IME.
            val imeBottomDp = 160f
            composeRule.runOnUiThread {
                val densityPx = hostView.resources.displayMetrics.density
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (imeBottomDp * densityPx).toInt()))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
            }
            composeRule.waitForIdle()

            val imeSafeViewport = DpRect(left = 0.dp, top = 0.dp, right = 640.dp, bottom = (360f - imeBottomDp).dp)
            val leftWithIme = composeRule.onNodeWithTag("world_toolbar_rail_left").assertIsDisplayed().getUnclippedBoundsInRoot()
            val rightWithIme = composeRule.onNodeWithTag("world_toolbar_rail_right").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertInsideBounds("640x360 LEFT rail with IME", leftWithIme, imeSafeViewport)
            assertInsideBounds("640x360 RIGHT rail with IME", rightWithIme, imeSafeViewport)
            assertTrue(
                "LEFT rail bottom (${leftWithIme.bottom}) must shift above baseline bottom (${leftBaseline.bottom}) when IME opens",
                leftWithIme.bottom < leftBaseline.bottom,
            )
            assertTrue(
                "RIGHT rail bottom (${rightWithIme.bottom}) must shift above baseline bottom (${rightBaseline.bottom}) when IME opens",
                rightWithIme.bottom < rightBaseline.bottom,
            )
        } finally {
            host.resetHudToolbarLayoutSettings()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun sideToolbarRailsUnmountWhenDockedSheetModalOverlayOrArPassthroughOpens() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        Shadows.shadowOf(app).declareActionUnbindable("com.google.android.play.core.install.BIND_INSTALL_SERVICE")

        try {
            host.closePlacesDrawer()
            host.auroraWeather.resetCinematicLook()
            host.resetHudToolbarLayoutSettings()
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_OUTFITS)

            composeRule.setContent {
                val selection = remember {
                    val passthroughEngine = object : FakeWorldRenderEngine() {
                        override val supportsCameraPassthrough: Boolean = true
                        override val supportsArCorePassthrough: Boolean = false
                    }
                    passthroughEngine to RenderBackendStatus()
                }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldScreenHudTestHost(host = host, selection = selection)
                    }
                }
            }
            composeRule.waitForIdle()

            // Baseline: both rails mounted.
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertIsDisplayed()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertIsDisplayed()

            // 1. Docked sheet open -> rails unmount.
            composeRule.runOnUiThread {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertDoesNotExist()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertDoesNotExist()

            // Close docked sheet -> rails remount.
            composeRule.runOnUiThread {
                host.closePlacesDrawer()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertIsDisplayed()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertIsDisplayed()

            // 2. AR passthrough active -> rails unmount.
            composeRule.runOnUiThread {
                host.auroraWeather.updateCinematicLook(
                    host.cinematicLook.value.copy(studioBackdrop = StudioBackdropMode.CAMERA_PASSTHROUGH),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertDoesNotExist()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertDoesNotExist()

            // Exit AR passthrough -> rails remount.
            composeRule.runOnUiThread {
                host.auroraWeather.resetCinematicLook()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertIsDisplayed()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertIsDisplayed()

            // 3. Modal overlay sheet open (via TOOL_OUTFITS chip) -> rails unmount.
            composeRule.onNodeWithTag("world_toolbar_right_${HudToolbarActionIds.TOOL_OUTFITS}").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertDoesNotExist()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertDoesNotExist()
        } finally {
            host.closePlacesDrawer()
            host.auroraWeather.resetCinematicLook()
            host.resetHudToolbarLayoutSettings()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun renderedActiveSideToolbarRailsAreDisjointFromCoreHudClusters() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        try {
            host.resetHudToolbarLayoutSettings()
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_AND_LABELS)
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_ONLY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_WORLD_MAP)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_FRIENDS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_MINI_MAP)

            composeRule.setContent {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldScreenHudTestHost(host = host, selection = selection)
                    }
                }
            }
            composeRule.waitForIdle()

            val leftRail = composeRule.onNodeWithTag("world_toolbar_rail_left").getUnclippedBoundsInRoot()
            val rightRail = composeRule.onNodeWithTag("world_toolbar_rail_right").getUnclippedBoundsInRoot()

            fun DpRect.overlapsRect(other: DpRect): Boolean = left < other.right - 1.dp &&
                right > other.left + 1.dp &&
                top < other.bottom - 1.dp &&
                bottom > other.top + 1.dp

            assertTrue("LEFT rail must not overlap RIGHT rail", !leftRail.overlapsRect(rightRail))

            val clusterTags = listOf(
                "world_bottom_chat_bar",
                "world_movement_pad_cluster",
                "world_action_cluster",
            )
            for (tag in clusterTags) {
                val nodes = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes()
                if (nodes.isNotEmpty()) {
                    val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                    assertTrue("$tag ($bounds) must not overlap LEFT rail ($leftRail)", !bounds.overlapsRect(leftRail))
                    assertTrue("$tag ($bounds) must not overlap RIGHT rail ($rightRail)", !bounds.overlapsRect(rightRail))
                }
            }
        } finally {
            host.resetHudToolbarLayoutSettings()
        }
    }

    @Test
    fun customPlacedTopEssentialsDoesNotOverlapActiveSideToolbarRailsOrClipViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val viewportWidthDp = 412.dp
        val viewportHeightDp = 915.dp

        try {
            host.resetHudToolbarLayoutSettings()
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.PORTRAIT)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_AND_LABELS)
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_ONLY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_WORLD_MAP)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_FRIENDS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_MINI_MAP)
            host.setHud2dClusterPosition(
                Hud2dClusterId.TOP_ESSENTIALS,
                Hud2dClusterPosition(0f, 0f),
                Hud2dLayoutOrientation.PORTRAIT,
            )

            composeRule.setContent {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                        WorldScreenHudTestHost(host = host, selection = selection)
                    }
                }
            }
            composeRule.waitForIdle()

            val leftRail = composeRule.onNodeWithTag("world_toolbar_rail_left").getUnclippedBoundsInRoot()
            val rightRail = composeRule.onNodeWithTag("world_toolbar_rail_right").getUnclippedBoundsInRoot()
            val topEssentials = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            fun DpRect.overlapsRect(other: DpRect): Boolean = left < other.right - 1.dp &&
                right > other.left + 1.dp &&
                top < other.bottom - 1.dp &&
                bottom > other.top + 1.dp

            assertTrue("LEFT rail must not overlap RIGHT rail", !leftRail.overlapsRect(rightRail))
            assertTrue(
                "Custom-placed TOP_ESSENTIALS ($topEssentials) must not overlap LEFT rail ($leftRail)",
                !topEssentials.overlapsRect(leftRail),
            )
            assertTrue(
                "Custom-placed TOP_ESSENTIALS ($topEssentials) must not overlap RIGHT rail ($rightRail)",
                !topEssentials.overlapsRect(rightRail),
            )
            assertInsideBounds(
                label = "Custom-placed TOP_ESSENTIALS",
                child = topEssentials,
                container = DpRect(left = 0.dp, top = 0.dp, right = viewportWidthDp, bottom = viewportHeightDp),
            )
        } finally {
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.PORTRAIT)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.resetHudToolbarLayoutSettings()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun secondaryHudOverlaysUnmountDuringArPassthroughAndRemountOnExit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        Shadows.shadowOf(app).declareActionUnbindable("com.google.android.play.core.install.BIND_INSTALL_SERVICE")

        val isSeatedField = host.session.javaClass.getDeclaredField("_isSeated").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val isSeatedFlow = isSeatedField.get(host.session) as MutableStateFlow<Boolean>
        val originalSeated = isSeatedFlow.value
        val originalDesktopCameraHudVisible = host.desktopCameraHudVisible.value
        val passthroughEngine = object : FakeWorldRenderEngine() {
            override val supportsCameraPassthrough: Boolean = true
            override val supportsArCorePassthrough: Boolean = false
        }

        try {
            host.closePlacesDrawer()
            host.auroraWeather.resetCinematicLook()
            host.setDesktopCameraHudVisible(true)
            isSeatedFlow.value = true
            host.hopItineraryController.bindAccount("ar-passthrough-test-account")
            val tour = host.hopItineraryController.createItinerary("AR Passthrough Tour")
            val _ = host.hopItineraryController.addStop(
                itineraryId = tour.id,
                stop = HopItineraryStop(
                    id = "ar-stop-1",
                    title = "Sandbox Plaza",
                    regionName = "Sandbox",
                    status = HopStopStatus.PENDING,
                ),
            )
            host.hopItineraryController.startItinerary(tour.id)

            composeRule.setContent {
                val selection = remember { passthroughEngine to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 1024.dp, height = 768.dp)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                            hasDesktopTaskbar = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Trigger a quick-touch pick so WorldQuickTouchBanner is active alongside the other overlays.
            val pickId = UUID.randomUUID()
            val pickHit = PickHit(
                obj = SimObject(
                    localId = 4242L,
                    fullId = pickId,
                    clickAction = ClickAction.TOUCH,
                ),
                distance = 2f,
                worldPoint = Vec3(128f, 128f, 25f),
                localPoint = Vec3.ZERO,
                faceIndex = 0,
                uv = Vec3(0.5f, 0.5f, 0f),
                isAvatar = false,
                fullId = pickId,
            )
            composeRule.runOnUiThread {
                passthroughEngine.onWorldPick?.invoke(pickHit)
            }
            composeRule.waitForIdle()

            // Baseline: all five secondary overlays are displayed.
            composeRule.onNodeWithTag("hop_itinerary_hud_pill").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
            composeRule.onNodeWithTag("world_stand_up_button").assertIsDisplayed()
            composeRule.onNodeWithTag("world_quick_touch_banner").assertIsDisplayed()

            // Enter AR passthrough: AR overlay appears and all five secondary overlays unmount.
            composeRule.runOnUiThread {
                host.auroraWeather.updateCinematicLook(
                    host.cinematicLook.value.copy(studioBackdrop = StudioBackdropMode.CAMERA_PASSTHROUGH),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
            composeRule.onNodeWithTag("hop_itinerary_hud_pill").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertDoesNotExist()
            composeRule.onNodeWithTag("world_stand_up_button").assertDoesNotExist()
            composeRule.onNodeWithTag("world_quick_touch_banner").assertDoesNotExist()

            // Exit AR passthrough: AR overlay unmounts and all five secondary overlays remount.
            composeRule.runOnUiThread {
                host.auroraWeather.resetCinematicLook()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertDoesNotExist()
            composeRule.onNodeWithTag("hop_itinerary_hud_pill").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
            composeRule.onNodeWithTag("world_stand_up_button").assertIsDisplayed()
            composeRule.onNodeWithTag("world_quick_touch_banner").assertIsDisplayed()
        } finally {
            isSeatedFlow.value = originalSeated
            host.setDesktopCameraHudVisible(originalDesktopCameraHudVisible)
            host.hopItineraryController.exitActiveItinerary()
            host.hopItineraryController.reset()
            host.closePlacesDrawer()
            host.auroraWeather.resetCinematicLook()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun hoistedDesktopCameraHudClearsDuringArPassthroughAndRestoresOnExit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        Shadows.shadowOf(app).declareActionUnbindable("com.google.android.play.core.install.BIND_INSTALL_SERVICE")

        val originalDesktopCameraHudVisible = host.desktopCameraHudVisible.value
        val passthroughEngine = object : FakeWorldRenderEngine() {
            override val supportsCameraPassthrough: Boolean = true
            override val supportsArCorePassthrough: Boolean = false
        }

        try {
            host.closePlacesDrawer()
            host.auroraWeather.resetCinematicLook()
            host.setDesktopCameraHudVisible(true)

            composeRule.setContent {
                val selection = remember { passthroughEngine to RenderBackendStatus() }
                val bridge = remember { DesktopCameraHudOverlayBridge() }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 1024.dp, height = 768.dp)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                            isDesktopFloatersActive = true,
                            hasDesktopTaskbar = true,
                            desktopCameraHudOverlayBridge = bridge,
                        )
                        HoistedDesktopCameraHudOverlay(bridge)
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()

            composeRule.runOnUiThread {
                host.auroraWeather.updateCinematicLook(
                    host.cinematicLook.value.copy(studioBackdrop = StudioBackdropMode.CAMERA_PASSTHROUGH),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()

            composeRule.runOnUiThread {
                host.auroraWeather.resetCinematicLook()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        } finally {
            host.setDesktopCameraHudVisible(originalDesktopCameraHudVisible)
            host.closePlacesDrawer()
            host.auroraWeather.resetCinematicLook()
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun sideToolbarReservesPersistDuring2dEditModeWithZeroHorizontalDriftOnExit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLayout = host.hudOverlayLayoutSettings.value

        try {
            host.resetHudToolbarLayoutSettings()
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_AND_LABELS)
            host.setHudToolbarDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_AND_LABELS)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_WORLD_MAP)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_FRIENDS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_MINI_MAP)
            host.updateHudOverlayLayoutSettings { current ->
                current.copy(sideToolbarScale = 1.40f)
                    .withClusterPosition(
                        Hud2dClusterId.TOP_ESSENTIALS,
                        Hud2dClusterPosition(0f, 0f),
                        Hud2dLayoutOrientation.LANDSCAPE,
                    )
                    .withClusterPosition(
                        Hud2dClusterId.MOVEMENT_PAD,
                        Hud2dClusterPosition(0f, 1f),
                        Hud2dLayoutOrientation.LANDSCAPE,
                    )
            }

            composeRule.setContent {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 840.dp, height = 768.dp)) {
                        WorldScreenHudTestHost(host = host, selection = selection)
                    }
                }
            }
            composeRule.waitForIdle()

            // Before entering edit mode: both interactive side rails are visible.
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertIsDisplayed()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertIsDisplayed()
            val liveTopBefore = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
                .getUnclippedBoundsInRoot()
            val liveMoveBefore = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MOVEMENT_PAD.key}")
                .getUnclippedBoundsInRoot()

            // Enter 2D HUD layout edit mode: interactive rails hide, snap grid overlay appears,
            // and clusters stay at the exact same horizontal positions.
            composeRule.runOnUiThread {
                host.requestHud2dEditLayoutMode()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertIsDisplayed()
            assertTrue(
                "Interactive left side rail must stay hidden during 2D edit mode",
                composeRule.onAllNodesWithTag("world_toolbar_rail_left").fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "Interactive right side rail must stay hidden during 2D edit mode",
                composeRule.onAllNodesWithTag("world_toolbar_rail_right").fetchSemanticsNodes().isEmpty(),
            )

            val editTop = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
                .getUnclippedBoundsInRoot()
            val editMove = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MOVEMENT_PAD.key}")
                .getUnclippedBoundsInRoot()
            assertTrue(
                "TOP_ESSENTIALS left must not jump when entering edit mode (live=${liveTopBefore.left}, edit=${editTop.left})",
                kotlin.math.abs((editTop.left - liveTopBefore.left).value) <= 1f,
            )
            assertTrue(
                "MOVEMENT_PAD left must not jump when entering edit mode (live=${liveMoveBefore.left}, edit=${editMove.left})",
                kotlin.math.abs((editMove.left - liveMoveBefore.left).value) <= 1f,
            )

            // Exit 2D HUD layout edit mode: interactive rails reappear and clusters stay put (0.0dp drift).
            composeRule.onNodeWithTag("world_hud_2d_edit_done")
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertDoesNotExist()
            composeRule.onNodeWithTag("world_toolbar_rail_left").assertIsDisplayed()
            composeRule.onNodeWithTag("world_toolbar_rail_right").assertIsDisplayed()
            val liveTopAfter = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
                .getUnclippedBoundsInRoot()
            val liveMoveAfter = composeRule
                .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MOVEMENT_PAD.key}")
                .getUnclippedBoundsInRoot()
            assertTrue(
                "TOP_ESSENTIALS left must not drift on edit exit (edit=${editTop.left}, liveAfter=${liveTopAfter.left})",
                kotlin.math.abs((liveTopAfter.left - editTop.left).value) <= 1f,
            )
            assertTrue(
                "MOVEMENT_PAD left must not drift on edit exit (edit=${editMove.left}, liveAfter=${liveMoveAfter.left})",
                kotlin.math.abs((liveMoveAfter.left - editMove.left).value) <= 1f,
            )
        } finally {
            host.resetHudToolbarLayoutSettings()
            host.updateHudOverlayLayoutSettings { originalLayout }
        }
    }
}
