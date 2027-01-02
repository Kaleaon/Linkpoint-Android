package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral unit and Robolectric Compose UI tests verifying font-scale-aware label wrapping in
 * [AccessibleControlsDefaults.scaledControlLabelMaxLines], [currentScaledControlLabelMaxLines],
 * [ThemedHudChip] (both hairline tab and pill variants), and [ThemedTab].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp")
class FontScaleControlLabelWrappingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectTextLayouts(node: SemanticsNode, out: MutableList<TextLayoutResult> = mutableListOf()): List<TextLayoutResult> {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        if (action != null) {
            val results = mutableListOf<TextLayoutResult>()
            if (action(results)) {
                out.addAll(results)
            }
        }
        for (child in node.children) {
            val _ = collectTextLayouts(child, out)
        }
        return out
    }

    private fun assertNoTextOverflowOrEllipsis(tag: String): List<TextLayoutResult> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = collectTextLayouts(node)
        assertTrue("Expected at least one TextLayoutResult inside $tag", layouts.isNotEmpty())
        for (layout in layouts) {
            val labelText = layout.layoutInput.text.text
            assertFalse(
                "Expected zero didOverflowHeight for '$labelText' in $tag (lineCount=${layout.lineCount}, size=${layout.size})",
                layout.didOverflowHeight,
            )
            for (line in 0 until layout.lineCount) {
                assertFalse(
                    "Expected line $line of '$labelText' in $tag not to be ellipsized",
                    layout.isLineEllipsized(line),
                )
                assertFalse(
                    "Expected line $line of '$labelText' in $tag not to clip horizontally (lineRight=${layout.getLineRight(line)}, width=${layout.size.width})",
                    layout.getLineRight(line) > layout.size.width.toFloat() + 0.5f,
                )
            }
        }
        return layouts
    }

    @Test
    fun scaledControlLabelMaxLinesSwitchesAtCompactFontScaleThreshold() {
        assertEquals(1, AccessibleControlsDefaults.scaledControlLabelMaxLines(1.0f))
        assertEquals(1, AccessibleControlsDefaults.scaledControlLabelMaxLines(1.29f))
        assertEquals(2, AccessibleControlsDefaults.scaledControlLabelMaxLines(AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD))
        assertEquals(2, AccessibleControlsDefaults.scaledControlLabelMaxLines(1.5f))
        assertEquals(2, AccessibleControlsDefaults.scaledControlLabelMaxLines(2.0f))
    }

    @Test
    fun currentScaledControlLabelMaxLinesRespondsToFontScaleAndLargeType() {
        var standardMaxLines = -1
        var largeScaleMaxLines = -1
        var largeTypeOverrideMaxLines = -1

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
                LocalLargeTypeEnabled provides false,
            ) {
                standardMaxLines = currentScaledControlLabelMaxLines()
            }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalLargeTypeEnabled provides false,
            ) {
                largeScaleMaxLines = currentScaledControlLabelMaxLines()
            }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
                LocalLargeTypeEnabled provides true,
            ) {
                largeTypeOverrideMaxLines = currentScaledControlLabelMaxLines()
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, standardMaxLines)
        assertEquals(2, largeScaleMaxLines)
        assertEquals(2, largeTypeOverrideMaxLines)
    }

    @Test
    fun themedHudChipPillVariantWrapsToTwoLinesAndGrowsVerticallyAt200PercentFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Box(modifier = Modifier.width(140.dp)) {
                        ThemedHudChip(
                            label = "Camera Orbit",
                            icon = LinkpointIcons.Media.Video,
                            selected = true,
                            stateDescription = "Active",
                            onClick = {},
                            modifier = Modifier.testTag("hud_pill_chip"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chip = composeRule.onNodeWithTag("hud_pill_chip")
        val _ = chip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Active"))

        val layouts = assertNoTextOverflowOrEllipsis("hud_pill_chip")
        assertTrue(
            "Expected pill chip label to wrap onto 2 lines at 200% font scale, got ${layouts.first().lineCount}",
            layouts.first().lineCount == 2,
        )
        val visualSurfaceHeight = composeRule.onNode(
            hasTestTag(HUD_CHIP_VISUAL_SURFACE_TEST_TAG) and hasAnyAncestor(hasTestTag("hud_pill_chip")),
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot().height
        assertTrue(
            "Expected pill chip visual surface to grow vertically above 48.dp when wrapped, got $visualSurfaceHeight",
            visualSurfaceHeight > 48.dp,
        )
    }

    @Test
    fun themedHudChipHairlineTabVariantWrapsToTwoLinesWithoutEllipsisAt200PercentFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.METRO,
                ) {
                    Box(modifier = Modifier.width(140.dp)) {
                        ThemedHudChip(
                            label = "Nearby People",
                            selected = true,
                            role = Role.Tab,
                            stateDescription = "Selected",
                            onClick = {},
                            modifier = Modifier.testTag("hud_hairline_chip"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chip = composeRule.onNodeWithTag("hud_hairline_chip")
        val _ = chip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected"))

        val layouts = assertNoTextOverflowOrEllipsis("hud_hairline_chip")
        assertTrue(
            "Expected hairline tab chip label to wrap onto 2 lines at 200% font scale, got ${layouts.first().lineCount}",
            layouts.first().lineCount == 2,
        )
    }

    @Test
    fun themedTabStandardAndCompactFallbackLabelsWrapWithoutOverflowAt200PercentFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Row(modifier = Modifier.width(360.dp)) {
                        ThemedTab(
                            selected = true,
                            onClick = {},
                            label = "Day Cycle",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("themed_tab_standard"),
                        )
                        ThemedTab(
                            selected = false,
                            onClick = {},
                            label = "Environment Lighting",
                            compactLabel = "Sky Light",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("themed_tab_compact"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val standardTab = composeRule.onNodeWithTag("themed_tab_standard")
        val _ = standardTab
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
        val standardLayouts = assertNoTextOverflowOrEllipsis("themed_tab_standard")
        assertTrue(
            "Expected standard ThemedTab label to wrap cleanly up to 2 lines, got ${standardLayouts.first().lineCount}",
            standardLayouts.first().lineCount in 1..2,
        )

        val compactTab = composeRule.onNodeWithTag("themed_tab_compact")
        val _ = compactTab
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
        val compactLayouts = assertNoTextOverflowOrEllipsis("themed_tab_compact")
        assertTrue(
            "Expected compact-fallback ThemedTab label to fit in <= 2 lines without ellipsis, got ${compactLayouts.first().lineCount}",
            compactLayouts.first().lineCount in 1..2,
        )
    }
}
