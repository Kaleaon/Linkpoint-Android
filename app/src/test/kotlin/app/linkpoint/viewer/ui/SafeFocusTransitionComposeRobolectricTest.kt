package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Compose Robolectric regression tests verifying that [FloaterWindowFrame] and [WorldChatBar]
 * degrade safely without throwing [IllegalStateException] when layout branches switch or focus
 * targets detach mid-transition.
 */
@RunWith(RobolectricTestRunner::class)
class SafeFocusTransitionComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun floaterWindowFrameTriggerFocusRestorationSurvivesCompactOverflowBranchSwitch() {
        var rect by mutableStateOf(LpRect(xDp = 20, yDp = 20, widthDp = 420, heightDp = 320))
        val viewport = LpViewport(widthDp = 1280, heightDp = 800)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "inv",
                        title = "Inventory",
                        rect = rect,
                        viewport = viewport,
                        stackIndex = 0,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { rect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Floater body")
                    }
                }
            }
        }

        // Open geometry popover in wide mode (non-compact overflow).
        val _ = composeRule.onNodeWithTag("floater_geometry_inv").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_inv").assertIsDisplayed()

        // Shrink floater to trigger compact overflow branch while closing the popover so trigger
        // focus restoration runs across the branch switch without throwing.
        composeRule.runOnIdle {
            rect = rect.copy(widthDp = 220)
        }
        composeRule.waitForIdle()
        if (composeRule.onAllNodesWithTag("floater_geometry_done_inv", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            val _ = composeRule.onNodeWithTag("floater_geometry_done_inv", useUnmergedTree = true).performClick()
        }
        composeRule.waitForIdle()

        // Open compact overflow menu and immediately expand back to wide mode so overflow trigger
        // detaches during dismissal without throwing.
        if (composeRule.onAllNodesWithTag("floater_overflow_inv").fetchSemanticsNodes().isNotEmpty()) {
            val _ = composeRule.onNodeWithTag("floater_overflow_inv").performClick()
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                rect = rect.copy(widthDp = 420)
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun worldChatBarLayoutModeSwitchesAndDetachmentDoNotThrowOnFocusRestore() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var barWidthDp by mutableStateOf(320.dp)
        var showChatBar by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.width(barWidthDp)) {
                    if (showChatBar) {
                        WorldChatBar(
                            host = app.host,
                            focusRequester = remember { FocusRequester() },
                            onOpenFullChat = {},
                        )
                    }
                }
            }
        }

        // Focus the chat input in compact width, then switch to wide layout mode and back,
        // and finally detach mid-transition.
        val _ = composeRule.onNodeWithTag("world_chat_input").performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            barWidthDp = 760.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()

        composeRule.runOnIdle {
            barWidthDp = 300.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()

        composeRule.runOnIdle {
            barWidthDp = 760.dp
            showChatBar = false
        }
        composeRule.waitForIdle()
    }
}
