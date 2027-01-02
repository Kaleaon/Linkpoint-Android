package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafeListItemInteractiveStateRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun interactiveSafeListItemTracksHoverPressClickAndDisabledState() {
        val enabled = mutableStateOf(true)
        val interactionSource = MutableInteractionSource()
        var clicks = 0
        var hoveredState = false
        var pressedState = false
        var expectedTitle = Color.Unspecified
        var headlineColor = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("aero")) {
                val tokens = rememberThemedControlStateTokens()
                val isHovered = interactionSource.collectIsHoveredAsState().value
                val isPressed = interactionSource.collectIsPressedAsState().value
                SideEffect {
                    hoveredState = isHovered
                    pressedState = isPressed
                    expectedTitle = tokens.listRowDisabledTitleColor
                }
                SafeListItem(
                    headlineContent = {
                        val color = LocalContentColor.current
                        SideEffect { headlineColor = color }
                        Text("Inspect object")
                    },
                    enabled = enabled.value,
                    role = Role.Button,
                    onClickLabel = "Inspect selected object",
                    interactionSource = interactionSource,
                    playInteractionSound = false,
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("interactive_safe_list_item"),
                )
            }
        }

        composeRule.waitForIdle()
        val node = composeRule.onNodeWithTag("interactive_safe_list_item")
        node.assertIsDisplayed()
        val semantics = node.fetchSemanticsNode().config
        assertEquals(Role.Button, semantics[SemanticsProperties.Role])
        assertEquals("Inspect selected object", semantics[SemanticsActions.OnClick].label)

        node.performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)

        val hoverEnter = HoverInteraction.Enter()
        composeRule.runOnIdle { interactionSource.tryEmit(hoverEnter) }
        composeRule.waitForIdle()
        assertTrue("Expected SafeListItem interactionSource to observe hover", hoveredState)

        val press = PressInteraction.Press(Offset.Zero)
        composeRule.runOnIdle { interactionSource.tryEmit(press) }
        composeRule.waitForIdle()
        assertTrue("Expected SafeListItem interactionSource to observe press", pressedState)

        composeRule.runOnIdle {
            interactionSource.tryEmit(PressInteraction.Release(press))
            interactionSource.tryEmit(HoverInteraction.Exit(hoverEnter))
            enabled.value = false
        }
        composeRule.waitForIdle()
        assertFalse(hoveredState)
        assertFalse(pressedState)
        assertEquals(expectedTitle, headlineColor)
        assertEquals(1f, headlineColor.alpha, 0.0001f)

        node.performClick()
        composeRule.waitForIdle()
        assertEquals("Disabled SafeListItem must not invoke onClick", 1, clicks)
    }

    @Test
    fun brutalistInteractiveSafeListItemPreservesTouchTargetClicksAndDisabledDimming() {
        val enabled = mutableStateOf(true)
        var clicks = 0
        var expectedDisabledTitle = Color.Unspecified
        var headlineColor = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.BRUTALIST,
            ) {
                val tokens = rememberThemedControlStateTokens()
                SideEffect { expectedDisabledTitle = tokens.listRowDisabledTitleColor }
                SafeListItem(
                    headlineContent = {
                        val color = LocalContentColor.current
                        SideEffect { headlineColor = color }
                        Text("Open inventory action")
                    },
                    enabled = enabled.value,
                    playInteractionSound = false,
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("brutalist_safe_list_item"),
                )
            }
        }

        composeRule.waitForIdle()
        val node = composeRule.onNodeWithTag("brutalist_safe_list_item")
        node.assertIsDisplayed()
        assertTrue(
            "Interactive SafeListItem in Brutalist mode must preserve >= 48dp touch target",
            node.getUnclippedBoundsInRoot().height >= 48.dp,
        )

        node.performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)

        composeRule.runOnIdle { enabled.value = false }
        composeRule.waitForIdle()
        assertEquals(expectedDisabledTitle, headlineColor)

        node.performClick()
        composeRule.waitForIdle()
        assertEquals("Disabled Brutalist SafeListItem must not invoke onClick", 1, clicks)
    }

    @Test
    fun hairlineTabStyleUsesFillOnlyOverlaysForBorderlessAndBevelThemes() {
        assertFalse(
            shouldDrawInteractiveBorderForTabStyle(
                segStyle = SegStyle.TEXT,
                isRetroBevel = false,
                isSkeuomorphBevel = false,
            ),
        )
        assertFalse(
            shouldDrawInteractiveBorderForTabStyle(
                segStyle = SegStyle.PIVOT,
                isRetroBevel = false,
                isSkeuomorphBevel = false,
            ),
        )
        assertFalse(
            shouldDrawInteractiveBorderForTabStyle(
                segStyle = SegStyle.FILL,
                isRetroBevel = true,
                isSkeuomorphBevel = false,
            ),
        )
        assertTrue(
            shouldDrawInteractiveBorderForTabStyle(
                segStyle = SegStyle.FILL,
                isRetroBevel = false,
                isSkeuomorphBevel = false,
            ),
        )
    }

    @Test
    fun masterAudioMuteButtonTogglesAndPreservesSwitchSemantics() {
        val muted = mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("aero")) {
                MasterAudioMuteButton(
                    muted = muted.value,
                    onToggle = { muted.value = !muted.value },
                    modifier = Modifier.testTag("master_mute_test"),
                )
            }
        }
        composeRule.waitForIdle()
        val node = composeRule.onNodeWithTag("master_mute_test")
        node.assertIsDisplayed()
        assertEquals(Role.Switch, node.fetchSemanticsNode().config[SemanticsProperties.Role])
        node.performClick()
        composeRule.waitForIdle()
        assertTrue(muted.value)
    }
}
