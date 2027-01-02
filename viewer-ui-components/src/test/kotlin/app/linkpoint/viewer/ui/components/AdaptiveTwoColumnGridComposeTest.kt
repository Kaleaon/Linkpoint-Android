package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w600dp-h800dp-port")
class AdaptiveTwoColumnGridComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resizingAndFontScaleReflowKeepFocusedTileAndItsComposition() {
        val width = mutableStateOf(420.dp)
        val fontScale = mutableFloatStateOf(1f)
        val identities = mutableMapOf<Int, Any>()
        val disposed = mutableListOf<Int>()
        val selected = mutableListOf<Int>()
        var inputModeManager: InputModeManager? = null

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.width(width.value)) {
                        AdaptiveTwoColumnGrid(items = listOf(1, 2, 3)) { item, itemModifier ->
                            val identity = remember { Any() }
                            SideEffect { identities[item] = identity }
                            DisposableEffect(identity) { onDispose { disposed += item } }
                            ThemedButton(
                                onClick = { selected += item },
                                modifier = itemModifier.testTag("adaptive_grid_item_$item"),
                            ) {
                                Text("Tile $item")
                            }
                        }
                    }
                }
            }
        }

        val first = composeRule.onNodeWithTag("adaptive_grid_item_1")
        val focused = composeRule.onNodeWithTag("adaptive_grid_item_2")
        val last = composeRule.onNodeWithTag("adaptive_grid_item_3")
        assertEquals(first.getUnclippedBoundsInRoot().top, focused.getUnclippedBoundsInRoot().top)
        assertEquals(first.getUnclippedBoundsInRoot().width, last.getUnclippedBoundsInRoot().width)
        val original = composeRule.runOnIdle { identities.toMap() }
        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        val _ = focused.requestFocus().assertIsFocused()

        // Fold/split-pane resize places the same focused item on the next row.
        composeRule.runOnIdle { width.value = 320.dp }
        assertTrue(focused.getUnclippedBoundsInRoot().top > first.getUnclippedBoundsInRoot().top)
        val _ = focused.assertIsFocused()
        composeRule.runOnIdle {
            for ((item, identity) in original) assertSame(identity, identities[item])
            assertTrue(disposed.isEmpty())
        }

        // Return to a wide container, then collapse using live large-text settings.
        composeRule.runOnIdle { width.value = 420.dp }
        assertEquals(first.getUnclippedBoundsInRoot().top, focused.getUnclippedBoundsInRoot().top)
        composeRule.runOnIdle { fontScale.floatValue = 2f }
        assertTrue(focused.getUnclippedBoundsInRoot().top > first.getUnclippedBoundsInRoot().top)
        val _ = focused.assertIsFocused()
        val _ = focused.performKeyInput { pressKey(Key.Enter) }
        composeRule.runOnIdle {
            for ((item, identity) in original) assertSame(identity, identities[item])
            assertTrue(disposed.isEmpty())
            assertEquals(listOf(2), selected)
        }
    }
}
