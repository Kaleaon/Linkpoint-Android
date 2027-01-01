package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying that all seven shared `viewer-ui-components`
 * wrappers forward their effective `enabled` state to [ThemedSurface] / `roundedTactileBevel` under
 * [LayoutPacks.SKEUOMORPH] in both standard and High-Contrast modes:
 * 1. [ThemedHoldActionButton]
 * 2. [LinkpointInlineTextField]
 * 3. Non-clickable [SafeListItem]
 * 4. [ThemedLabeledSlider] value pill
 * 5. [SteppedSkinSlider] decrease/increase stepper tiles
 * 6. [SliderNumericValueChip] (`hasDefaultValue = true` branch)
 * 7. [DesktopInlineChatInput] (outer input surface + Say submit button bevel)
 */
@RunWith(RobolectricTestRunner::class)
class ThemedSurfaceEnabledForwardingComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> {
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                modifiers.add(info.modifier)
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return modifiers
    }

    private fun collectSubtreeBevels(tag: String): List<RoundedTactileBevelElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<RoundedTactileBevelElement>()
    }

    private fun collectSubtreeBackgroundColors(tag: String): List<Color> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo).mapNotNull { mod ->
            if (mod.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
            val colorField = mod.javaClass.declaredFields.firstOrNull { it.name == "color" } ?: return@mapNotNull null
            colorField.isAccessible = true
            when (val value = colorField.get(mod)) {
                is Color -> value
                is Long -> Color(value.toULong())
                else -> null
            }
        }
    }

    private fun assertColorClose(
        message: String,
        expected: Color,
        actual: Color,
    ) {
        assertEquals("$message (red)", expected.red, actual.red, 0.01f)
        assertEquals("$message (green)", expected.green, actual.green, 0.01f)
        assertEquals("$message (blue)", expected.blue, actual.blue, 0.01f)
        assertEquals("$message (alpha)", expected.alpha, actual.alpha, 0.01f)
    }

    @Test
    fun allSixWrappersForwardEnabledToSkeuomorphBevelsWithoutDoubleDimming() {
        var highContrast by mutableStateOf(false)
        var controlsEnabled by mutableStateOf(false)
        var sliderValue by mutableFloatStateOf(0.5f)
        var capturedCs by mutableStateOf<ColorScheme?>(null)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedHoldContentColor by mutableStateOf(Color.Unspecified)
        var capturedListHeadlineColor by mutableStateOf(Color.Unspecified)
        var capturedDisabledRowTitleColor by mutableStateOf(Color.Unspecified)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val tokens = rememberThemedControlStateTokens()
                SideEffect {
                    capturedCs = cs
                    capturedLook = look
                    capturedDisabledRowTitleColor = tokens.listRowDisabledTitleColor
                }
                Column(modifier = Modifier.width(360.dp)) {
                    Box(modifier = Modifier.testTag("wrap_hold_button")) {
                        ThemedHoldActionButton(
                            active = false,
                            onHoldStart = {},
                            onHoldEnd = {},
                            onAccessibleActivate = {},
                            contentDescription = "Hold action",
                            stateDescription = "Idle",
                            enabled = controlsEnabled,
                            playInteractionSound = false,
                        ) {
                            val color = LocalContentColor.current
                            SideEffect { capturedHoldContentColor = color }
                            Text("Hold")
                        }
                    }

                    Box(modifier = Modifier.testTag("wrap_inline_field")) {
                        LinkpointInlineTextField(
                            value = "Hello",
                            onValueChange = {},
                            fieldLabel = "Inline field",
                            enabled = controlsEnabled,
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_safe_list_item")) {
                        SafeListItem(
                            enabled = controlsEnabled,
                            containerColor = cs.surfaceContainer,
                            headlineContent = {
                                val color = LocalContentColor.current
                                SideEffect { capturedListHeadlineColor = color }
                                Text("Row title")
                            },
                            supportingContent = { Text("Row subtitle") },
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_labeled_slider")) {
                        ThemedLabeledSlider(
                            label = "Volume",
                            value = sliderValue,
                            onValueChange = { sliderValue = it },
                            enabled = controlsEnabled,
                            allowDirectInput = true,
                            defaultValue = 0.5f,
                            precisionStep = 0.1f,
                            testTagPrefix = "pill_slider",
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_numeric_chip_slider")) {
                        ThemedLabeledSlider(
                            label = "Height",
                            value = sliderValue,
                            onValueChange = { sliderValue = it },
                            enabled = controlsEnabled,
                            defaultValue = 0.5f,
                            numericInputConfig = SliderNumericInputConfig(
                                mode = SliderNumericInputMode.INTEGER_0_TO_100,
                                onNumericCommit = {},
                            ),
                            valueChipTestTag = "numeric_value_chip",
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_desktop_inline_chat")) {
                        DesktopInlineChatInput(
                            value = "",
                            onValueChange = {},
                            onSubmit = {},
                            minWidth = 220.dp,
                            maxWidth = 340.dp,
                            height = 48.dp,
                            enabled = controlsEnabled,
                        )
                    }
                }
            }
        }

        for (hc in listOf(false, true)) {
            composeRule.runOnUiThread {
                highContrast = hc
                controlsEnabled = false
                sliderValue = 0.5f
            }
            composeRule.waitForIdle()

            val cs = requireNotNull(capturedCs)
            val look = requireNotNull(capturedLook)
            val modeLabel = "SKEUOMORPH highContrast=$hc"

            // 1. ThemedHoldActionButton: bevel disabled, no ThemedEnabledStateElement, single-pass disabled colors.
            val holdNode = composeRule.onNodeWithTag("wrap_hold_button", useUnmergedTree = true)
            val holdMods = collectSubtreeModifiers(holdNode.fetchSemanticsNode().layoutInfo)
            val holdBevels = holdMods.filterIsInstance<RoundedTactileBevelElement>()
            assertTrue("$modeLabel ThemedHoldActionButton must attach a RoundedTactileBevelElement", holdBevels.isNotEmpty())
            assertTrue("$modeLabel disabled ThemedHoldActionButton bevels must have enabled=false", holdBevels.all { !it.enabled })
            assertTrue(
                "$modeLabel ThemedHoldActionButton must not attach ThemedEnabledStateElement",
                holdMods.none { it is ThemedEnabledStateElement },
            )
            val expectedHoldColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = look.tonalButtonContainer,
                contentColor = look.tonalButtonContent,
                border = null,
                highContrast = hc,
                surfaceColor = cs.surface,
            )
            val doubleDimmedHoldColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = expectedHoldColors.containerColor,
                contentColor = expectedHoldColors.contentColor,
                border = null,
                highContrast = hc,
                surfaceColor = cs.surface,
            )
            val holdBackgrounds = collectSubtreeBackgroundColors("wrap_hold_button")
            assertTrue(
                "$modeLabel disabled ThemedHoldActionButton container color must match single-pass dimming (expected=${expectedHoldColors.containerColor}, observed=$holdBackgrounds)",
                holdBackgrounds.any { it == expectedHoldColors.containerColor },
            )
            assertColorClose(
                "$modeLabel disabled ThemedHoldActionButton content color must match single-pass dimming",
                expectedHoldColors.contentColor,
                capturedHoldContentColor,
            )
            if (expectedHoldColors.containerColor != doubleDimmedHoldColors.containerColor) {
                assertFalse(
                    "$modeLabel disabled ThemedHoldActionButton container must not be double-dimmed",
                    holdBackgrounds.any { it == doubleDimmedHoldColors.containerColor },
                )
            }

            // 2. LinkpointInlineTextField: bevel disabled.
            val fieldBevels = collectSubtreeBevels("wrap_inline_field")
            assertTrue("$modeLabel LinkpointInlineTextField must attach a RoundedTactileBevelElement", fieldBevels.isNotEmpty())
            assertTrue("$modeLabel disabled LinkpointInlineTextField bevels must have enabled=false", fieldBevels.all { !it.enabled })

            // 3. Non-clickable SafeListItem: bevel disabled, single-pass container color, disabledTokens headline color.
            val listBevels = collectSubtreeBevels("wrap_safe_list_item")
            assertTrue("$modeLabel non-clickable SafeListItem must attach a RoundedTactileBevelElement", listBevels.isNotEmpty())
            assertTrue("$modeLabel disabled non-clickable SafeListItem bevels must have enabled=false", listBevels.all { !it.enabled })
            val expectedListColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = cs.surfaceContainer,
                contentColor = cs.onSurface,
                border = null,
                highContrast = hc,
                surfaceColor = cs.surface,
            )
            val listBackgrounds = collectSubtreeBackgroundColors("wrap_safe_list_item")
            assertTrue(
                "$modeLabel disabled SafeListItem container color must match single-pass dimming",
                listBackgrounds.any { it == expectedListColors.containerColor },
            )
            assertEquals(
                "$modeLabel disabled SafeListItem headline must preserve disabledTokens title color",
                capturedDisabledRowTitleColor,
                capturedListHeadlineColor,
            )

            // 4 & 5. ThemedLabeledSlider value pill and SteppedSkinSlider tiles: all bevels disabled, pill not double-dimmed.
            val sliderBevels = collectSubtreeBevels("wrap_labeled_slider")
            assertTrue(
                "$modeLabel ThemedLabeledSlider with precisionStep must attach value pill + stepper bevels (got ${sliderBevels.size})",
                sliderBevels.size >= 3,
            )
            assertTrue("$modeLabel disabled ThemedLabeledSlider and SteppedSkinSlider bevels must all have enabled=false", sliderBevels.all { !it.enabled })
            val expectedPillColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = cs.surfaceContainerLowest,
                contentColor = cs.onSurface,
                border = look.borderStroke(cs.outlineVariant),
                highContrast = hc,
                surfaceColor = cs.surface,
            )
            val doubleDimmedPillColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = expectedPillColors.containerColor,
                contentColor = expectedPillColors.contentColor,
                border = expectedPillColors.border,
                highContrast = hc,
                surfaceColor = cs.surface,
            )
            val pillBackgrounds = collectSubtreeBackgroundColors("pill_slider_value_pill")
            assertTrue(
                "$modeLabel disabled ThemedLabeledSlider value pill must match single-pass dimming (expected=${expectedPillColors.containerColor}, observed=$pillBackgrounds)",
                pillBackgrounds.any { it == expectedPillColors.containerColor },
            )
            if (expectedPillColors.containerColor != doubleDimmedPillColors.containerColor) {
                assertFalse(
                    "$modeLabel disabled ThemedLabeledSlider value pill must not be double-dimmed",
                    pillBackgrounds.any { it == doubleDimmedPillColors.containerColor },
                )
            }

            // 6. SliderNumericValueChip (hasDefaultValue = true): bevel disabled, not double-dimmed.
            val chipBevels = collectSubtreeBevels("wrap_numeric_chip_slider")
            assertTrue("$modeLabel SliderNumericValueChip must attach a RoundedTactileBevelElement", chipBevels.isNotEmpty())
            assertTrue("$modeLabel disabled SliderNumericValueChip bevels must have enabled=false", chipBevels.all { !it.enabled })
            val baseChipContainer = resolveSliderControlContainerColor(look = look, colorScheme = cs)
            val expectedChipColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = baseChipContainer,
                contentColor = cs.onSurface,
                border = resolveSliderNumericValueChipBorder(look = look, outlineColor = cs.outlineVariant),
                highContrast = hc,
                surfaceColor = cs.surface,
            )
            val doubleDimmedChipColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = expectedChipColors.containerColor,
                contentColor = expectedChipColors.contentColor,
                border = expectedChipColors.border,
                highContrast = hc,
                surfaceColor = cs.surface,
            )
            val chipSliderBackgrounds = collectSubtreeBackgroundColors("wrap_numeric_chip_slider")
            assertTrue(
                "$modeLabel disabled SliderNumericValueChip must match single-pass dimming (expected=${expectedChipColors.containerColor}, observed=$chipSliderBackgrounds)",
                chipSliderBackgrounds.any { it == expectedChipColors.containerColor },
            )
            if (expectedChipColors.containerColor != doubleDimmedChipColors.containerColor) {
                assertFalse(
                    "$modeLabel disabled SliderNumericValueChip must not be double-dimmed",
                    chipSliderBackgrounds.any { it == doubleDimmedChipColors.containerColor },
                )
            }

            // 7. DesktopInlineChatInput: outer form surface bevel + Say button bevel both disabled.
            val chatBevels = collectSubtreeBevels("wrap_desktop_inline_chat")
            assertTrue(
                "$modeLabel DesktopInlineChatInput must attach outer + Say RoundedTactileBevelElements (got ${chatBevels.size})",
                chatBevels.size >= 2,
            )
            assertTrue(
                "$modeLabel disabled DesktopInlineChatInput bevels must all have enabled=false",
                chatBevels.all { !it.enabled },
            )
            val sayBevels = collectSubtreeBevels("desktop_taskbar_chat_say")
            assertTrue(
                "$modeLabel DesktopInlineChatInput Say button must attach a RoundedTactileBevelElement",
                sayBevels.isNotEmpty(),
            )
            assertTrue(
                "$modeLabel disabled DesktopInlineChatInput Say button bevels must have enabled=false",
                sayBevels.all { !it.enabled },
            )

            // Re-enable and verify bevels return to enabled = true, and stepper tiles respect boundary clamping.
            composeRule.runOnUiThread {
                controlsEnabled = true
                sliderValue = 0f
            }
            composeRule.waitForIdle()

            assertTrue("$modeLabel enabled ThemedHoldActionButton bevels must have enabled=true", collectSubtreeBevels("wrap_hold_button").all { it.enabled })
            assertTrue("$modeLabel enabled LinkpointInlineTextField bevels must have enabled=true", collectSubtreeBevels("wrap_inline_field").all { it.enabled })
            assertTrue("$modeLabel enabled SafeListItem bevels must have enabled=true", collectSubtreeBevels("wrap_safe_list_item").all { it.enabled })
            assertTrue("$modeLabel enabled SliderNumericValueChip bevels must have enabled=true", collectSubtreeBevels("wrap_numeric_chip_slider").all { it.enabled })
            assertTrue("$modeLabel enabled DesktopInlineChatInput bevels must have enabled=true", collectSubtreeBevels("wrap_desktop_inline_chat").all { it.enabled })
            assertTrue("$modeLabel enabled DesktopInlineChatInput Say button bevels must have enabled=true", collectSubtreeBevels("desktop_taskbar_chat_say").all { it.enabled })

            // At value = 0f (min), canDecrease = false and canIncrease = true, so SteppedSkinSlider has
            // one disabled bevel (decrease) and enabled bevels (value pill + increase).
            val minSliderBevels = collectSubtreeBevels("wrap_labeled_slider")
            assertEquals(
                "$modeLabel at min slider value, exactly one stepper bevel (decrease) must be disabled",
                1,
                minSliderBevels.count { !it.enabled },
            )
            assertNotEquals(
                "$modeLabel at min slider value, active bevels must still be present",
                0,
                minSliderBevels.count { it.enabled },
            )
        }
    }
}
