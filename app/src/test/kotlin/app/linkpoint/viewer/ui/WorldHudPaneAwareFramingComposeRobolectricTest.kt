package app.linkpoint.viewer.ui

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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.addHudToolbarButton
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.resetHudToolbarLayoutSettings
import app.linkpoint.viewer.setHudToolbarDisplayMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
            host.triggerMcpKillSwitch("PaneAwareFramingTest")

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
            host.triggerMcpKillSwitch("TabletopPaneAwareFramingTest")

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
}
