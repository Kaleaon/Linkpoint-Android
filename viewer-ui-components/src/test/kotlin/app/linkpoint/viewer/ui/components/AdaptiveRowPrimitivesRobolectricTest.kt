package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class AdaptiveRowPrimitivesRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stackPredicatesMatchNarrowWidthAndLargeFontThresholds() {
        assertTrue(shouldStackAdaptiveInputActionRow(maxWidth = 320.dp, fontScale = 1.0f))
        assertTrue(shouldStackAdaptiveInputActionRow(maxWidth = 339.dp, fontScale = 1.0f))
        assertFalse(shouldStackAdaptiveInputActionRow(maxWidth = 340.dp, fontScale = 1.0f))
        assertFalse(shouldStackAdaptiveInputActionRow(maxWidth = 480.dp, fontScale = 1.49f))
        assertTrue(shouldStackAdaptiveInputActionRow(maxWidth = 480.dp, fontScale = 1.5f))
        assertTrue(shouldStackAdaptiveInputActionRow(maxWidth = 480.dp, fontScale = 2.0f))

        assertTrue(shouldStackTwoColumnFormRow(maxWidth = 280.dp, fontScale = 1.0f))
        assertTrue(shouldStackTwoColumnFormRow(maxWidth = 299.dp, fontScale = 1.0f))
        assertFalse(shouldStackTwoColumnFormRow(maxWidth = 300.dp, fontScale = 1.0f))
        assertFalse(shouldStackTwoColumnFormRow(maxWidth = 480.dp, fontScale = 1.0f))
        assertTrue(shouldStackTwoColumnFormRow(maxWidth = 480.dp, fontScale = 2.0f))
    }

    @Test
    fun adaptiveTwoColumnFormRowSupportsAsymmetricWeightsAndPreservesFocusAcrossReflow() {
        val width = mutableStateOf(480.dp)
        val fontScale = mutableFloatStateOf(1.0f)
        val identities = mutableMapOf<String, Any>()
        val disposed = mutableListOf<String>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var host by remember { mutableStateOf("") }
                    var port by remember { mutableStateOf("") }
                    Box(modifier = Modifier.width(width.value)) {
                        AdaptiveTwoColumnFormRow(
                            firstWeight = 0.7f,
                            secondWeight = 0.3f,
                            first = { fieldModifier ->
                                val identity = remember { Any() }
                                SideEffect { identities["host"] = identity }
                                DisposableEffect(identity) { onDispose { disposed += "host" } }
                                ThemedTextField(
                                    value = host,
                                    onValueChange = { host = it },
                                    label = { Text("Host") },
                                    singleLine = true,
                                    modifier = fieldModifier.testTag("adaptive_form_host"),
                                )
                            },
                            second = { fieldModifier ->
                                val identity = remember { Any() }
                                SideEffect { identities["port"] = identity }
                                DisposableEffect(identity) { onDispose { disposed += "port" } }
                                ThemedTextField(
                                    value = port,
                                    onValueChange = { port = it },
                                    label = { Text("Port") },
                                    singleLine = true,
                                    modifier = fieldModifier.testTag("adaptive_form_port"),
                                )
                            },
                        )
                    }
                }
            }
        }

        val hostNode = composeRule.onNodeWithTag("adaptive_form_host")
        val portNode = composeRule.onNodeWithTag("adaptive_form_port")
        composeRule.waitForIdle()

        val wideHostBounds = hostNode.getUnclippedBoundsInRoot()
        val widePortBounds = portNode.getUnclippedBoundsInRoot()
        assertEquals(wideHostBounds.top, widePortBounds.top)
        assertTrue(
            "Expected 0.7f host field (${wideHostBounds.width}) to be significantly wider than 0.3f port field (${widePortBounds.width})",
            wideHostBounds.width > widePortBounds.width * 1.8f,
        )

        val original = composeRule.runOnIdle { identities.toMap() }
        val _ = hostNode.requestFocus().assertIsFocused()
        hostNode.performTextInput("proxy.example")

        // Narrow viewport (280.dp < 300.dp) stacks vertically and preserves focus + text + composition.
        composeRule.runOnIdle { width.value = 280.dp }
        composeRule.waitForIdle()
        val narrowHostBounds = hostNode.getUnclippedBoundsInRoot()
        val narrowPortBounds = portNode.getUnclippedBoundsInRoot()
        assertTrue(narrowPortBounds.top > narrowHostBounds.top)
        assertEquals(narrowHostBounds.width, narrowPortBounds.width)
        val _ = hostNode.assertIsFocused()
        hostNode.performTextInput(".com")
        val _ = hostNode.assertTextContains("proxy.example.com")

        // Wide viewport at 2.0x font scale also stacks vertically without losing focus or state.
        composeRule.runOnIdle {
            width.value = 480.dp
            fontScale.floatValue = 2.0f
        }
        composeRule.waitForIdle()
        assertTrue(portNode.getUnclippedBoundsInRoot().top > hostNode.getUnclippedBoundsInRoot().top)
        val _ = hostNode.assertIsFocused()
        composeRule.runOnIdle {
            assertSame(original["host"], identities["host"])
            assertSame(original["port"], identities["port"])
            assertTrue("Expected zero disposals across reflow, got $disposed", disposed.isEmpty())
        }
    }

    @Test
    fun adaptiveInputActionRowStacksAt320dpAnd2xFontScaleWhilePreservingImeFocus() {
        val width = mutableStateOf(480.dp)
        val fontScale = mutableFloatStateOf(1.0f)
        val identities = mutableMapOf<String, Any>()
        val disposed = mutableListOf<String>()
        var submittedCount = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var draft by remember { mutableStateOf("") }
                    Box(modifier = Modifier.width(width.value)) {
                        AdaptiveInputActionRow(
                            input = { fieldModifier ->
                                val identity = remember { Any() }
                                SideEffect { identities["input"] = identity }
                                DisposableEffect(identity) { onDispose { disposed += "input" } }
                                ThemedTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    label = { Text("Keyword") },
                                    singleLine = true,
                                    modifier = fieldModifier.testTag("adaptive_input_action_field"),
                                )
                            },
                            action = { buttonModifier ->
                                val identity = remember { Any() }
                                SideEffect { identities["action"] = identity }
                                DisposableEffect(identity) { onDispose { disposed += "action" } }
                                ThemedButton(
                                    onClick = { submittedCount++ },
                                    modifier = buttonModifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("adaptive_input_action_button"),
                                ) {
                                    Text("Add")
                                }
                            },
                        )
                    }
                }
            }
        }

        val inputNode = composeRule.onNodeWithTag("adaptive_input_action_field")
        val actionNode = composeRule.onNodeWithTag("adaptive_input_action_button")
        composeRule.waitForIdle()

        val wideInputBounds = inputNode.getUnclippedBoundsInRoot()
        val wideActionBounds = actionNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected action to render beside input at 480.dp: input=$wideInputBounds, action=$wideActionBounds",
            wideActionBounds.left >= wideInputBounds.right,
        )

        val original = composeRule.runOnIdle { identities.toMap() }
        val _ = inputNode.requestFocus().assertIsFocused()
        inputNode.performTextInput("alert")

        // Shrink to 320.dp -> stacked vertically, action full width and >= 48.dp tall.
        composeRule.runOnIdle { width.value = 320.dp }
        composeRule.waitForIdle()
        val narrowInputBounds = inputNode.getUnclippedBoundsInRoot()
        val narrowActionBounds = actionNode.getUnclippedBoundsInRoot()
        assertTrue(narrowActionBounds.top >= narrowInputBounds.bottom)
        assertEquals(narrowInputBounds.width, narrowActionBounds.width)
        assertTrue(narrowActionBounds.height >= 48.dp)
        val _ = inputNode.assertIsFocused()
        inputNode.performTextInput("!")
        val _ = inputNode.assertTextContains("alert!")

        // Wide width at 2.0x font scale -> stacked vertically and preserves focus.
        composeRule.runOnIdle {
            width.value = 480.dp
            fontScale.floatValue = 2.0f
        }
        composeRule.waitForIdle()
        assertTrue(actionNode.getUnclippedBoundsInRoot().top >= inputNode.getUnclippedBoundsInRoot().bottom)
        val _ = inputNode.assertIsFocused()
        actionNode.performClick()
        composeRule.runOnIdle {
            assertEquals(1, submittedCount)
            assertSame(original["input"], identities["input"])
            assertSame(original["action"], identities["action"])
            assertTrue("Expected zero disposals across reflow, got $disposed", disposed.isEmpty())
        }
    }

    @Test
    fun adaptiveActionButtonGroupStacksWeightedChipsAt320dpAnd2xFontScale() {
        val width = mutableStateOf(480.dp)
        val fontScale = mutableFloatStateOf(1.0f)
        var selectedChip = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(width.value)) {
                        AdaptiveActionButtonGroup { itemModifier ->
                            ThemedChip(
                                label = "Mute All",
                                selected = selectedChip == 1,
                                onClick = { selectedChip = 1 },
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("adaptive_chip_first"),
                            )
                            ThemedChip(
                                label = "Unmute All",
                                selected = selectedChip == 2,
                                onClick = { selectedChip = 2 },
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("adaptive_chip_second"),
                            )
                        }
                    }
                }
            }
        }

        val firstChip = composeRule.onNodeWithTag("adaptive_chip_first")
        val secondChip = composeRule.onNodeWithTag("adaptive_chip_second")
        composeRule.waitForIdle()

        val wideFirst = firstChip.getUnclippedBoundsInRoot()
        val wideSecond = secondChip.getUnclippedBoundsInRoot()
        assertEquals(wideFirst.top, wideSecond.top)
        assertEquals(wideFirst.width, wideSecond.width)

        // 320.dp stacks vertically full-width.
        composeRule.runOnIdle { width.value = 320.dp }
        composeRule.waitForIdle()
        val narrowFirst = firstChip.getUnclippedBoundsInRoot()
        val narrowSecond = secondChip.getUnclippedBoundsInRoot()
        assertTrue(narrowSecond.top >= narrowFirst.bottom)
        assertEquals(narrowFirst.width, narrowSecond.width)
        assertTrue(narrowFirst.height >= 48.dp)
        assertTrue(narrowSecond.height >= 48.dp)

        // 480.dp at 2.0x font scale also stacks vertically and stays clickable.
        composeRule.runOnIdle {
            width.value = 480.dp
            fontScale.floatValue = 2.0f
        }
        composeRule.waitForIdle()
        assertTrue(secondChip.getUnclippedBoundsInRoot().top >= firstChip.getUnclippedBoundsInRoot().bottom)
        secondChip.performClick()
        composeRule.runOnIdle { assertEquals(2, selectedChip) }
    }
}
