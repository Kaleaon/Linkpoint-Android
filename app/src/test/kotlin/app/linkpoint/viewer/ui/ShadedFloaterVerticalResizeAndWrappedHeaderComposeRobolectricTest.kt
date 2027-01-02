package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Compose Robolectric tests verifying that shaded floaters gate vertical resize
 * controls and clamp wrapped two-row extra-action headers inside the safe viewport.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShadedFloaterVerticalResizeAndWrappedHeaderComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shadedFloaterWithWrappedExtraActionRowClampsCombinedTwoRowHeaderInsideViewport() {
        val viewport = LpViewport(widthDp = 840, heightDp = 640)
        var rect by mutableStateOf(LpRect(xDp = 40, yDp = 620, widthDp = 220, heightDp = 320))

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.POLISHED,
                ) {
                    Box(modifier = Modifier.size(width = viewport.widthDp.dp, height = viewport.heightDp.dp)) {
                        FloaterWindowFrame(
                            panelId = "wrapped_shaded",
                            title = "Inventory",
                            rect = rect,
                            viewport = viewport,
                            stackIndex = 1,
                            isFocused = true,
                            shaded = true,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = { rect = it },
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                            titleBarExtraAction = {
                                Box(
                                    modifier = Modifier
                                        .size(width = 120.dp, height = 48.dp)
                                        .testTag("wrapped_shaded_extra_action"),
                                )
                            },
                        ) {
                            Text(text = "Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val outerBounds = composeRule.onNodeWithTag("desktop_floater_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val wrappedRowBounds = composeRule.onNodeWithTag("floater_extra_action_row_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Shaded floater with wrapped extra action row must stay inside viewport bottom (${outerBounds.bottom} <= ${viewport.heightDp}.dp)",
            outerBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )
        assertTrue(
            "Wrapped extra action row must stay inside viewport bottom (${wrappedRowBounds.bottom} <= ${viewport.heightDp}.dp)",
            wrappedRowBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )

        // Open geometry popover via compact overflow menu and verify Shorter/Taller are disabled while Move Down respects two-row clamping.
        val _ = composeRule.onNodeWithTag("floater_overflow_wrapped_shaded").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_overflow_geometry_wrapped_shaded").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_resize_shorter_wrapped_shaded").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_taller_wrapped_shaded").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_wider_wrapped_shaded").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("floater_move_down_wrapped_shaded").performClick()
        composeRule.waitForIdle()

        val afterMoveDownBounds = composeRule.onNodeWithTag("floater_extra_action_row_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Move Down must keep wrapped extra action row inside viewport bottom (${afterMoveDownBounds.bottom} <= ${viewport.heightDp}.dp)",
            afterMoveDownBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )

        val _ = composeRule.onNodeWithTag("floater_geometry_reset_wrapped_shaded").performClick()
        composeRule.waitForIdle()

        val afterResetBounds = composeRule.onNodeWithTag("floater_extra_action_row_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Reset must keep wrapped extra action row inside viewport bottom (${afterResetBounds.bottom} <= ${viewport.heightDp}.dp)",
            afterResetBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )
        assertEquals("Stored unshaded heightDp must remain unchanged", 320, rect.heightDp)
    }
}
