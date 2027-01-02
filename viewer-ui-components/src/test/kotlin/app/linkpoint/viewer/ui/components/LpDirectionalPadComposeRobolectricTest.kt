package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Compose Robolectric tests for [LpDirectionalPad] and its adoption in
 * [DesktopWindowGeometryPopover].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LpDirectionalPadComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun directionalPadArrangesButtonsIn3x3SpatialCrossAndOmitsFocusableCornerSpacers() {
        val clicks = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                LpDirectionalPad(
                    up = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = "Up",
                        onClick = { clicks += "up" },
                        testTag = "pad_up",
                    ),
                    down = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = "Down",
                        onClick = { clicks += "down" },
                        testTag = "pad_down",
                    ),
                    left = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronLeft,
                        contentDescription = "Left",
                        onClick = { clicks += "left" },
                        testTag = "pad_left",
                    ),
                    right = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = "Right",
                        onClick = { clicks += "right" },
                        testTag = "pad_right",
                    ),
                    center = LpDirectionalPadAction(
                        icon = LinkpointIcons.Action.Restart,
                        contentDescription = "Reset",
                        onClick = { clicks += "center" },
                        testTag = "pad_center",
                    ),
                    buttonSize = 48.dp,
                    gridSpacing = 4.dp,
                    testTag = "pad_root",
                )
            }
        }

        val up = composeRule.onNodeWithTag("pad_up").assertIsDisplayed().getUnclippedBoundsInRoot()
        val down = composeRule.onNodeWithTag("pad_down").assertIsDisplayed().getUnclippedBoundsInRoot()
        val left = composeRule.onNodeWithTag("pad_left").assertIsDisplayed().getUnclippedBoundsInRoot()
        val right = composeRule.onNodeWithTag("pad_right").assertIsDisplayed().getUnclippedBoundsInRoot()
        val center = composeRule.onNodeWithTag("pad_center").assertIsDisplayed().getUnclippedBoundsInRoot()

        // Vertical axis: up above center, center above down, aligned horizontally.
        assertTrue("Up must be above center ($up vs $center)", up.bottom <= center.top)
        assertTrue("Down must be below center ($down vs $center)", down.top >= center.bottom)
        assertEquals(center.left.value, up.left.value, 1f)
        assertEquals(center.left.value, down.left.value, 1f)

        // Horizontal axis: left beside center, right beside center, aligned vertically.
        assertTrue("Left must be left of center ($left vs $center)", left.right <= center.left)
        assertTrue("Right must be right of center ($right vs $center)", right.left >= center.right)
        assertEquals(center.top.value, left.top.value, 1f)
        assertEquals(center.top.value, right.top.value, 1f)

        // Only the 5 interactive buttons should be focusable/clickable inside the pad;
        // the 4 corner spacers must not be focusable or expose semantics.
        val padNode = composeRule.onNodeWithTag("pad_root").fetchSemanticsNode()
        val focusableChildren = padNode.children.filter { child ->
            child.config.getOrNull(SemanticsProperties.Focused) != null ||
                child.config.getOrNull(SemanticsProperties.ContentDescription) != null
        }
        assertEquals("Only the 5 directional buttons should expose semantics", 5, focusableChildren.size)

        val _ = composeRule.onNodeWithTag("pad_up").performClick()
        val _ = composeRule.onNodeWithTag("pad_left").performClick()
        val _ = composeRule.onNodeWithTag("pad_center").performClick()
        val _ = composeRule.onNodeWithTag("pad_right").performClick()
        val _ = composeRule.onNodeWithTag("pad_down").performClick()
        assertEquals(listOf("up", "left", "center", "right", "down"), clicks)
    }

    @Test
    fun directionalPadOmitsCenterActionCleanlyWhilePreserving3x3CrossGeometry() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                LpDirectionalPad(
                    up = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = "Up",
                        onClick = {},
                        testTag = "no_center_up",
                    ),
                    down = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = "Down",
                        onClick = {},
                        testTag = "no_center_down",
                    ),
                    left = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronLeft,
                        contentDescription = "Left",
                        onClick = {},
                        testTag = "no_center_left",
                    ),
                    right = LpDirectionalPadAction(
                        icon = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = "Right",
                        onClick = {},
                        testTag = "no_center_right",
                    ),
                    center = null,
                    buttonSize = 48.dp,
                    gridSpacing = 4.dp,
                    testTag = "no_center_pad",
                )
            }
        }

        val up = composeRule.onNodeWithTag("no_center_up").assertIsDisplayed().getUnclippedBoundsInRoot()
        val down = composeRule.onNodeWithTag("no_center_down").assertIsDisplayed().getUnclippedBoundsInRoot()
        val left = composeRule.onNodeWithTag("no_center_left").assertIsDisplayed().getUnclippedBoundsInRoot()
        val right = composeRule.onNodeWithTag("no_center_right").assertIsDisplayed().getUnclippedBoundsInRoot()

        // Up sits in the center column between left and right, and above the middle row.
        assertTrue("Up must be right of left ($up vs $left)", up.left >= left.right)
        assertTrue("Up must be left of right ($up vs $right)", up.right <= right.left)
        assertTrue("Up must be above middle row ($up vs $left)", up.bottom <= left.top)
        assertTrue("Down must be below middle row ($down vs $left)", down.top >= left.bottom)
        assertEquals(up.left.value, down.left.value, 1f)
        assertEquals(left.top.value, right.top.value, 1f)

        // Only the 4 directional buttons should expose semantics (4 corners + center spacer omitted).
        val padNode = composeRule.onNodeWithTag("no_center_pad").fetchSemanticsNode()
        val interactiveChildren = padNode.children.filter { child ->
            child.config.getOrNull(SemanticsProperties.Focused) != null ||
                child.config.getOrNull(SemanticsProperties.ContentDescription) != null
        }
        assertEquals("Only the 4 directional buttons should expose semantics", 4, interactiveChildren.size)
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun desktopWindowGeometryPopoverRendersMoveAndResize3x3CrossesWith48dpTargetsAndStaysOpen() {
        var rect by mutableStateOf(LpRect(xDp = 120, yDp = 120, widthDp = 360, heightDp = 280))
        var dismissed = false
        var resetCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(Modifier.size(840.dp, 640.dp)) {
                    DesktopWindowGeometryPopover(
                        panelId = "chat",
                        windowTitle = "Chat",
                        rect = rect,
                        viewport = LpViewport(widthDp = 840, heightDp = 640),
                        onFocus = {},
                        onRectChange = { rect = it },
                        onReset = { resetCount++ },
                        onDismiss = { dismissed = true },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val moveUp = composeRule.onNodeWithTag("floater_move_up_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val moveDown = composeRule.onNodeWithTag("floater_move_down_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val moveLeft = composeRule.onNodeWithTag("floater_move_left_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val moveRight = composeRule.onNodeWithTag("floater_move_right_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue("Move Up must be above Move Left/Right", moveUp.bottom <= moveLeft.top)
        assertTrue("Move Down must be below Move Left/Right", moveDown.top >= moveLeft.bottom)
        assertTrue("Move Left must be left of Move Up", moveLeft.right <= moveUp.left)
        assertTrue("Move Right must be right of Move Up", moveRight.left >= moveUp.right)
        assertEquals(moveUp.left.value, moveDown.left.value, 1f)
        assertEquals(moveLeft.top.value, moveRight.top.value, 1f)

        val resizeShorter = composeRule.onNodeWithTag("floater_resize_shorter_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val resizeTaller = composeRule.onNodeWithTag("floater_resize_taller_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val resizeNarrower = composeRule.onNodeWithTag("floater_resize_narrower_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val resizeWider = composeRule.onNodeWithTag("floater_resize_wider_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue("Resize Shorter must be above Narrower/Wider", resizeShorter.bottom <= resizeNarrower.top)
        assertTrue("Resize Taller must be below Narrower/Wider", resizeTaller.top >= resizeNarrower.bottom)
        assertTrue("Resize Narrower must be left of Shorter", resizeNarrower.right <= resizeShorter.left)
        assertTrue("Resize Wider must be right of Shorter", resizeWider.left >= resizeShorter.right)
        assertEquals(resizeShorter.left.value, resizeTaller.left.value, 1f)
        assertEquals(resizeNarrower.top.value, resizeWider.top.value, 1f)

        // Repeated taps adjust geometry and keep the popover open.
        val _ = composeRule.onNodeWithTag("floater_move_right_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_move_down_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_resize_wider_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_resize_taller_chat").performClick()
        composeRule.waitForIdle()

        assertEquals(120 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.xDp)
        assertEquals(120 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.yDp)
        assertEquals(360 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.widthDp)
        assertEquals(280 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.heightDp)
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_chat").assertIsDisplayed()
        assertEquals(0, resetCount)

        val _ = composeRule.onNodeWithTag("floater_geometry_reset_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, resetCount)
        assertEquals(false, dismissed)
    }

    @Test
    fun desktopWindowGeometryPopoverDisablesVerticalResizeWhenShadedAndReEnablesWhenUnshaded() {
        var rect by mutableStateOf(LpRect(xDp = 120, yDp = 120, widthDp = 360, heightDp = 280))
        var shaded by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(Modifier.size(840.dp, 640.dp)) {
                    DesktopWindowGeometryPopover(
                        panelId = "chat",
                        windowTitle = "Chat",
                        rect = rect,
                        viewport = LpViewport(widthDp = 840, heightDp = 640),
                        shaded = shaded,
                        headerHeightDp = 48,
                        onFocus = {},
                        onRectChange = { rect = it },
                        onReset = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Vertical resize buttons stay in the 3x3 pad but are disabled while shaded.
        val _ = composeRule.onNodeWithTag("floater_resize_shorter_chat")
            .assertIsDisplayed()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_taller_chat")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        // Horizontal resize and all four movement controls remain enabled while shaded.
        val _ = composeRule.onNodeWithTag("floater_resize_narrower_chat").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_wider_chat").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floater_move_up_chat").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floater_move_down_chat").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floater_move_left_chat").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floater_move_right_chat").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("floater_move_right_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_move_down_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_resize_wider_chat").performClick()
        composeRule.waitForIdle()

        assertEquals(120 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.xDp)
        assertEquals(120 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.yDp)
        assertEquals(360 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.widthDp)
        assertEquals(280, rect.heightDp)

        // Unshading re-enables vertical resize buttons and allows height changes.
        composeRule.runOnIdle { shaded = false }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_resize_shorter_chat").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_taller_chat").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_taller_chat").performClick()
        composeRule.waitForIdle()

        assertEquals(280 + DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, rect.heightDp)
    }
}
