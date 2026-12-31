package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.input.GamepadLiveState
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w840dp-h1200dp-port")
class ControllerMappingDiagramComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun controllerClustersReflowAndRetainFocusAndSelectionAcrossCompactHeightTransitions() {
        var compactHeight by mutableStateOf(false)
        var selectedCode by mutableStateOf<Int?>(null)

        composeRule.setContent {
            val windowClass = WindowLayoutClass(
                widthDp = 640f,
                heightDp = if (compactHeight) 360f else 720f,
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides windowClass) {
                    Box(modifier = Modifier.width(600.dp)) {
                        VisualGameControllerPanel(
                            config = InputConfig(),
                            connectedGamepads = listOf("Xbox Wireless Controller"),
                            liveState = GamepadLiveState(),
                            selectedButtonCode = selectedCode,
                            onSelectButton = { selectedCode = it },
                            onApplyPreset = {},
                            onChangeLeftStickMode = {},
                            onClearAllGamepad = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val faceANode = composeRule.onNodeWithTag("pad_hotspot_${KeyEvent.KEYCODE_BUTTON_A}")
        val dpadUpNode = composeRule.onNodeWithTag("pad_hotspot_${KeyEvent.KEYCODE_DPAD_UP}")

        // In expanded height on 600dp width, clusters render side-by-side in a Row.
        val expandedDpadBounds = dpadUpNode.assertIsDisplayed().getUnclippedBoundsInRoot()
        val expandedFaceBounds = faceANode.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected D-Pad (${expandedDpadBounds.left}) left of Face A (${expandedFaceBounds.left}) in horizontal Row",
            expandedDpadBounds.left < expandedFaceBounds.left,
        )

        // Select and focus Face A before transitioning into compact-height stacked Column.
        val _ = faceANode.performClick()
        val _ = faceANode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        assertEquals(KeyEvent.KEYCODE_BUTTON_A, selectedCode)
        val _ = faceANode.assertIsSelected()
        val _ = faceANode.assertIsFocused()

        // Transition to compact height (stacked Column) and verify reflow + focus/selection survival.
        composeRule.runOnUiThread { compactHeight = true }
        composeRule.waitForIdle()

        val stackedDpadBounds = dpadUpNode.assertIsDisplayed().getUnclippedBoundsInRoot()
        val stackedFaceBounds = faceANode.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected D-Pad (${stackedDpadBounds.bottom}) above Face A (${stackedFaceBounds.top}) in compact stacked Column",
            stackedDpadBounds.bottom <= stackedFaceBounds.top,
        )
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, selectedCode)
        val _ = faceANode.assertIsSelected()
        val _ = faceANode.assertIsFocused()

        // Transition back to expanded height (horizontal Row) and verify focus/selection survive.
        composeRule.runOnUiThread { compactHeight = false }
        composeRule.waitForIdle()

        val restoredDpadBounds = dpadUpNode.assertIsDisplayed().getUnclippedBoundsInRoot()
        val restoredFaceBounds = faceANode.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected D-Pad (${restoredDpadBounds.left}) left of Face A (${restoredFaceBounds.left}) after returning to Row",
            restoredDpadBounds.left < restoredFaceBounds.left,
        )
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, selectedCode)
        val _ = faceANode.assertIsSelected()
        val _ = faceANode.assertIsFocused()
    }
}
