package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedAccordionSectionAccessibilityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun headingRoleAndStateDescriptionCoexistAcrossDefaultLcarsMetroAndTerminalPacks() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val packs = listOf(LayoutPacks.DEFAULT, lcarsLayout, LayoutPacks.METRO, LayoutPacks.TERMINAL)
        val sampleTitle = "Atmosphere & Lighting"
        var activePack by mutableStateOf(packs.first())
        var expanded by mutableStateOf(false)
        var isHeading by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
            ) {
                ThemedAccordionSection(
                    title = sampleTitle,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    isHeading = isHeading,
                    modifier = Modifier.testTag("lib_heading_accordion_header"),
                ) {
                    Text("Accordion Body")
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                expanded = false
                isHeading = true
            }
            composeRule.waitForIdle()

            val header = composeRule.onNodeWithTag("lib_heading_accordion_header")
            val _ = header.assertIsDisplayed()
            val _ = header.assertHeightIsAtLeast(48.dp)
            val _ = header.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))

            if (pack == LayoutPacks.TERMINAL) {
                val descriptions = header.fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty()
                assertTrue(
                    "Terminal accordion must preserve natural-case title in merged ContentDescription, got $descriptions",
                    sampleTitle in descriptions,
                )
            }

            if (pack == LayoutPacks.METRO) {
                val barBounds = composeRule.onNodeWithTag("section_title_metro_bar", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                val textBounds = composeRule.onNodeWithText(sampleTitle.lowercase(), useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                assertTrue(
                    "Metro title (${textBounds.left}) must not overlap Metro bar (${barBounds.right})",
                    textBounds.left >= barBounds.right,
                )
            }

            val _ = header.performClick()
            composeRule.waitForIdle()

            val _ = header.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        }

        composeRule.runOnUiThread { isHeading = false }
        composeRule.waitForIdle()

        val optedOutHeader = composeRule.onNodeWithTag("lib_heading_accordion_header")
        val _ = optedOutHeader.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading))
        val _ = optedOutHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val _ = optedOutHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    @Test
    fun longTitleSummaryAccessoryAndBadgesWrapAndReflowWithoutClippingAt320dpAnd200PercentFontScale() {
        val longTitle = "Atmosphere, Volumetric Fog & Aurora Post-Processing"
        val dynamicSummary = "180k ARC · 60 FPS · Custom Golden Hour Environment Preset"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { !it.light },
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
                        ThemedAccordionSection(
                            title = longTitle,
                            summary = dynamicSummary,
                            expanded = false,
                            onToggle = {},
                            activeCount = 2,
                            count = 5,
                            activeBadgeTestTag = "lib_reflow_active_badge",
                            countBadgeTestTag = "lib_reflow_count_badge",
                            headerAccessory = {
                                Text(
                                    text = "Preview",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.testTag("lib_reflow_header_accessory"),
                                )
                            },
                            modifier = Modifier.testTag("lib_reflow_accordion_header"),
                        ) {
                            Text("Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val header = composeRule.onNodeWithTag("lib_reflow_accordion_header")
        val _ = header.assertIsDisplayed()
        val _ = header.assertHeightIsAtLeast(48.dp)
        val headerBounds = header.getBoundsInRoot()

        val titleNode = composeRule.onNodeWithText(longTitle, useUnmergedTree = true)
        val _ = titleNode.assertIsDisplayed()
        val titleLayouts = mutableListOf<TextLayoutResult>()
        val _ = titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(titleLayouts)
        assertEquals("Expected single title TextLayoutResult", 1, titleLayouts.size)
        val titleLayout = titleLayouts.single()
        assertFalse(
            "Accordion title must wrap without visual overflow at 200% font scale and 320.dp width " +
                "(didOverflowWidth=${titleLayout.didOverflowWidth}, didOverflowHeight=${titleLayout.didOverflowHeight}, " +
                "lineCount=${titleLayout.lineCount}, size=${titleLayout.size}, maxWidth=${titleLayout.layoutInput.constraints.maxWidth}, " +
                "fontScale=${titleLayout.layoutInput.density.fontScale})",
            titleLayout.hasVisualOverflow,
        )

        val summaryNode = composeRule.onNodeWithText(dynamicSummary, useUnmergedTree = true)
        val _ = summaryNode.assertIsDisplayed()
        val summaryLayouts = mutableListOf<TextLayoutResult>()
        val _ = summaryNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(summaryLayouts)
        assertEquals("Expected single summary TextLayoutResult", 1, summaryLayouts.size)
        assertFalse(
            "Accordion summary must wrap without visual overflow at 200% font scale and 320.dp width",
            summaryLayouts.single().hasVisualOverflow,
        )

        val summaryBounds = summaryNode.getBoundsInRoot()
        for (tag in listOf("lib_reflow_header_accessory", "lib_reflow_active_badge", "lib_reflow_count_badge")) {
            val badgeNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            val _ = badgeNode.assertIsDisplayed()
            val badgeBounds = badgeNode.getBoundsInRoot()
            assertTrue(
                "$tag (${badgeBounds.top}) must reflow below summary (${summaryBounds.bottom}) at 200% font scale",
                badgeBounds.top >= summaryBounds.bottom - 1.dp,
            )
            assertTrue(
                "$tag right edge (${badgeBounds.right}) must stay within header right edge (${headerBounds.right})",
                badgeBounds.right <= headerBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun badgesMergeDescriptiveLocalizedSemanticsAndHonorCustomOverrides() {
        var customActiveDescription by mutableStateOf<String?>(null)
        var customCountDescription by mutableStateOf<String?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.DEFAULT,
            ) {
                ThemedAccordionSection(
                    title = "Camera & Photo",
                    expanded = false,
                    onToggle = {},
                    activeCount = 2,
                    count = 5,
                    activeBadgeContentDescription = customActiveDescription,
                    countBadgeContentDescription = customCountDescription,
                    activeBadgeTestTag = "lib_semantic_active_badge",
                    countBadgeTestTag = "lib_semantic_count_badge",
                    modifier = Modifier.testTag("lib_semantic_accordion_header"),
                ) {
                    Text("Body")
                }
            }
        }
        composeRule.waitForIdle()

        val defaultDescriptions = composeRule.onNodeWithTag("lib_semantic_accordion_header")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
        assertTrue(
            "Default active badge must merge descriptive localized label '2 active', got $defaultDescriptions",
            "2 active" in defaultDescriptions,
        )
        assertTrue(
            "Default count badge must merge descriptive localized label '5 items', got $defaultDescriptions",
            "5 items" in defaultDescriptions,
        )
        assertFalse(
            "Merged ContentDescription must not contain bare active integer '2', got $defaultDescriptions",
            "2" in defaultDescriptions,
        )
        assertFalse(
            "Merged ContentDescription must not contain bare count integer '5', got $defaultDescriptions",
            "5" in defaultDescriptions,
        )

        composeRule.runOnUiThread {
            customActiveDescription = "2 active tools"
            customCountDescription = "5 tools"
        }
        composeRule.waitForIdle()

        val customDescriptions = composeRule.onNodeWithTag("lib_semantic_accordion_header")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
        assertTrue(
            "Custom active badge override must be merged, got $customDescriptions",
            "2 active tools" in customDescriptions,
        )
        assertTrue(
            "Custom count badge override must be merged, got $customDescriptions",
            "5 tools" in customDescriptions,
        )
        assertFalse(
            "Default active label must not remain when overridden, got $customDescriptions",
            "2 active" in customDescriptions,
        )
        assertFalse(
            "Default count label must not remain when overridden, got $customDescriptions",
            "5 items" in customDescriptions,
        )
    }
}
