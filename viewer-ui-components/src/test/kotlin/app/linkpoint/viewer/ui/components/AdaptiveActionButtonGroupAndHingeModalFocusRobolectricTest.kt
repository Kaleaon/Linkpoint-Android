package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.WindowPostureState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w600dp-h800dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdaptiveActionButtonGroupAndHingeModalFocusRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun adaptiveActionButtonGroupPreservesFocusTextAndCompositionAcrossWidthAndFontScaleTransitions() {
        val width = mutableStateOf(480.dp)
        val fontScale = mutableFloatStateOf(1f)
        val identities = mutableMapOf<String, Any>()
        val disposed = mutableListOf<String>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var startValue by remember { mutableStateOf("") }
                    var endValue by remember { mutableStateOf("") }
                    Box(modifier = Modifier.width(width.value)) {
                        AdaptiveActionButtonGroup { itemModifier ->
                            val firstIdentity = remember { Any() }
                            SideEffect { identities["first"] = firstIdentity }
                            DisposableEffect(firstIdentity) { onDispose { disposed += "first" } }
                            ThemedTextField(
                                value = startValue,
                                onValueChange = { startValue = it },
                                label = { Text("Start") },
                                singleLine = true,
                                modifier = itemModifier.testTag("adaptive_group_first_input"),
                            )
                            val secondIdentity = remember { Any() }
                            SideEffect { identities["second"] = secondIdentity }
                            DisposableEffect(secondIdentity) { onDispose { disposed += "second" } }
                            ThemedTextField(
                                value = endValue,
                                onValueChange = { endValue = it },
                                label = { Text("End") },
                                singleLine = true,
                                modifier = itemModifier.testTag("adaptive_group_second_input"),
                            )
                        }
                    }
                }
            }
        }

        val first = composeRule.onNodeWithTag("adaptive_group_first_input")
        val second = composeRule.onNodeWithTag("adaptive_group_second_input")
        composeRule.waitForIdle()
        assertEquals(first.getUnclippedBoundsInRoot().top, second.getUnclippedBoundsInRoot().top)
        val original = composeRule.runOnIdle { identities.toMap() }

        // Focus the second field, enter text, then narrow the container into stacked column mode.
        val _ = second.requestFocus().assertIsFocused()
        second.performTextInput("12:30")
        composeRule.runOnIdle { width.value = 300.dp }
        composeRule.waitForIdle()

        assertTrue(second.getUnclippedBoundsInRoot().top > first.getUnclippedBoundsInRoot().top)
        val _ = second.assertIsFocused()
        second.performTextInput("9")
        val _ = second.assertTextContains("12:309")
        composeRule.runOnIdle {
            assertSame(original["first"], identities["first"])
            assertSame(original["second"], identities["second"])
            assertTrue("Expected zero disposals on width shrink, got $disposed", disposed.isEmpty())
        }

        // Expand back to row mode, focus the first field, then stack via large font scale.
        composeRule.runOnIdle { width.value = 480.dp }
        composeRule.waitForIdle()
        assertTrue(second.getUnclippedBoundsInRoot().left >= first.getUnclippedBoundsInRoot().right)

        val _ = first.requestFocus().assertIsFocused()
        first.performTextInput("08:00")
        composeRule.runOnIdle { fontScale.floatValue = 2f }
        composeRule.waitForIdle()

        assertTrue(second.getUnclippedBoundsInRoot().top > first.getUnclippedBoundsInRoot().top)
        val _ = first.assertIsFocused()
        first.performTextInput("5")
        val _ = first.assertTextContains("08:005")
        composeRule.runOnIdle {
            assertSame(original["first"], identities["first"])
            assertSame(original["second"], identities["second"])
            assertTrue("Expected zero disposals on font scale change, got $disposed", disposed.isEmpty())
        }
    }

    @Test
    fun nestedHingeSafeModalFramePreservesFocusTextAndCompositionAcrossPostureTransitions() {
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var capturedIdentity: Any? = null
        var disposeCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    HingeSafeModalFrame(
                        modifier = Modifier.fillMaxSize(),
                        fillWindowWhenUnconstrained = true,
                    ) {
                        HingeSafeModalFrame(
                            modifier = Modifier.fillMaxWidth(),
                            paneTestTag = "nested_hinge_pane",
                        ) {
                            var text by remember { mutableStateOf("") }
                            val identity = remember { Any() }
                            SideEffect { capturedIdentity = identity }
                            DisposableEffect(identity) {
                                onDispose { disposeCount++ }
                            }
                            ThemedTextField(
                                value = text,
                                onValueChange = { text = it },
                                label = { Text("Nested Modal Input") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("nested_hinge_input"),
                            )
                        }
                    }
                }
            }
        }

        val input = composeRule.onNodeWithTag("nested_hinge_input")
        composeRule.waitForIdle()
        val initialIdentity = composeRule.runOnIdle { capturedIdentity }
        val _ = input.requestFocus().assertIsFocused()
        input.performTextInput("hello")

        // Transition FLAT (unconstrained) -> BOOK (constrained).
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 290, top = 0, right = 310, bottom = 800),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput(" world")
        val _ = input.assertTextContains("hello world")
        composeRule.runOnIdle {
            assertSame(initialIdentity, capturedIdentity)
            assertEquals(0, disposeCount)
        }

        // Transition BOOK (constrained) -> TABLETOP (constrained) -> FLAT (unconstrained).
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        composeRule.runOnUiThread {
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput("!")
        val _ = input.assertTextContains("hello world!")
        composeRule.runOnIdle {
            assertSame(initialIdentity, capturedIdentity)
            assertEquals(0, disposeCount)
        }
    }
}
