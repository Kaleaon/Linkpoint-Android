package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedAccordionSectionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lcarsLayoutRendersPillCapAndPreservesTouchTargetAndExpandableSemantics() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = lcarsLayout,
            ) {
                ThemedAccordionSection(
                    title = "Beacons & Overlays",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    activeCount = 2,
                    count = 5,
                    activeBadgeTestTag = "accordion_active_badge",
                    countBadgeTestTag = "accordion_count_badge",
                    modifier = Modifier.testTag("accordion_header"),
                ) {
                    Text(
                        text = "Body Content",
                        modifier = Modifier.testTag("accordion_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pillCapBounds = composeRule.onNodeWithTag(
            "themed_accordion_lcars_pill_cap",
            useUnmergedTree = true,
        ).assertIsDisplayed().getBoundsInRoot()
        assertTrue("Expected LCARS pill cap width > 0", pillCapBounds.width > 0.dp)
        assertTrue("Expected LCARS pill cap height > 0", pillCapBounds.height > 0.dp)

        val header = composeRule.onNodeWithTag("accordion_header")
        header.assertIsDisplayed()
        header.assertHeightIsAtLeast(48.dp)
        header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("accordion_active_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("accordion_count_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("accordion_body").assertDoesNotExist()

        header.performClick()
        composeRule.waitForIdle()

        header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        composeRule.onNodeWithTag("accordion_body").assertIsDisplayed()
    }

    @Test
    fun nonLcarsLayoutOmitsLcarsPillCapAndSupportsDangerStyling() {
        val defaultLayout = LayoutPacks.DEFAULT
        var expanded by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = defaultLayout,
            ) {
                ThemedAccordionSection(
                    title = "Danger Zone",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    isDanger = true,
                    hasActiveOverride = true,
                    activeBadgeTestTag = "danger_active_badge",
                    modifier = Modifier.testTag("danger_accordion_header"),
                ) {
                    Text(
                        text = "Danger Body",
                        modifier = Modifier.testTag("danger_accordion_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(
            "themed_accordion_lcars_pill_cap",
            useUnmergedTree = true,
        ).assertDoesNotExist()
        composeRule.onNodeWithTag("danger_accordion_header")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        composeRule.onNodeWithTag("danger_active_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("danger_accordion_body").assertIsDisplayed()
    }

    @Test
    fun metroLayoutRendersLowercaseLightTitleMetroBarAndExpandableSemantics() {
        val sampleTitle = "Look-At Privacy"
        var expanded by mutableStateOf(false)
        var capturedTitleMediumSize = TextUnit.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.METRO,
            ) {
                capturedTitleMediumSize = MaterialTheme.typography.titleMedium.fontSize
                ThemedAccordionSection(
                    title = sampleTitle,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    count = 3,
                    countBadgeTestTag = "metro_accordion_count_badge",
                    modifier = Modifier.testTag("metro_accordion_header"),
                ) {
                    Text(
                        text = "Metro Body Content",
                        modifier = Modifier.testTag("metro_accordion_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val barNode = composeRule.onNodeWithTag("section_title_metro_bar", useUnmergedTree = true)
        barNode.assertIsDisplayed()
        val barSemantics = barNode.fetchSemanticsNode().config
        assertTrue("Metro bar must clear semantics for TalkBack", barSemantics.isClearingSemantics)
        assertNull("Metro bar must not expose text semantics", barSemantics.getOrNull(SemanticsProperties.Text))
        assertNull(
            "Metro bar must not expose contentDescription semantics",
            barSemantics.getOrNull(SemanticsProperties.ContentDescription),
        )
        val barBounds = barNode.getBoundsInRoot()
        assertEquals("Expected Metro bar width 3.dp", 3f, barBounds.width.value, 0.5f)
        assertEquals("Expected Metro bar height 20.dp", 20f, barBounds.height.value, 0.5f)

        val textNode = composeRule.onNodeWithText(sampleTitle.lowercase(), useUnmergedTree = true)
        textNode.assertIsDisplayed()
        val textBounds = textNode.getBoundsInRoot()
        assertTrue(
            "Title text (${textBounds.left}) must not overlap Metro bar (${barBounds.right})",
            textBounds.left >= barBounds.right,
        )
        val layoutResults = mutableListOf<TextLayoutResult>()
        val _ = textNode
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layoutResults)
        assertEquals("Expected single TextLayoutResult", 1, layoutResults.size)
        val resolvedStyle = layoutResults.single().layoutInput.style
        assertEquals("Metro accordion title must use FontWeight.Light", FontWeight.Light, resolvedStyle.fontWeight)
        assertEquals("Metro accordion title must use -0.25.sp tracking", (-0.25).sp, resolvedStyle.letterSpacing)
        assertEquals("Metro accordion title must match titleMedium size", capturedTitleMediumSize, resolvedStyle.fontSize)

        val header = composeRule.onNodeWithTag("metro_accordion_header")
        header.assertIsDisplayed()
        header.assertHeightIsAtLeast(48.dp)
        header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("metro_accordion_count_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("metro_accordion_body").assertDoesNotExist()

        header.performClick()
        composeRule.waitForIdle()

        header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        composeRule.onNodeWithTag("metro_accordion_body").assertIsDisplayed()
    }

    @Test
    fun metroDangerAccordionPreservesErrorChromeAndMeetsContrastAcrossAll64Palettes() {
        var expanded by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.METRO,
            ) {
                ThemedAccordionSection(
                    title = "Danger Controls",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    isDanger = true,
                    hasActiveOverride = true,
                    count = 2,
                    activeBadgeTestTag = "metro_danger_active_badge",
                    countBadgeTestTag = "metro_danger_count_badge",
                    modifier = Modifier.testTag("metro_danger_header"),
                ) {
                    Text("Danger Body")
                }
            }
        }
        composeRule.waitForIdle()

        val barBounds = composeRule.onNodeWithTag("section_title_metro_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertEquals(3f, barBounds.width.value, 0.5f)
        assertEquals(20f, barBounds.height.value, 0.5f)
        composeRule.onNodeWithText("danger controls", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("metro_danger_header")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("metro_danger_active_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("metro_danger_count_badge", useUnmergedTree = true).assertIsDisplayed()

        // Verify WCAG AA and High-Contrast floors across all 64 palettes under Metro for normal & danger headers
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val epsilon = 0.01
        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.METRO, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.METRO, cs)
                val look = LookResolver.resolve(LayoutPacks.METRO, cs, extra, highContrast = highContrast)
                val expectedTextFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else ColorContrast.WCAG_AA_TEXT
                val expectedChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}×metro(hc=$highContrast,danger=$isDanger)"
                    val headerBg = resolveThemedAccordionHeaderContainerColor(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = highContrast,
                    )
                    val opaqueBg = if (headerBg.alpha < 1f) {
                        ColorContrast.compositeOver(headerBg, cs.surfaceContainerHigh)
                    } else {
                        headerBg.copy(alpha = 1f)
                    }
                    val colors = resolveThemedAccordionHeaderColors(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = highContrast,
                        specularHighlight = extra.specularHighlight,
                    )
                    if (isDanger) {
                        assertEquals("$tag danger border must use error color", cs.error, resolveThemedAccordionHeaderBorderColor(true, cs))
                        val badgeColors = resolveThemedAccordionCountBadgeColors(look, cs, isDanger = true)
                        assertEquals("$tag danger badge container must use errorContainer", cs.errorContainer, badgeColors.containerColor)
                        assertEquals("$tag danger badge content must use onErrorContainer", cs.onErrorContainer, badgeColors.contentColor)
                    }
                    val titleRatio = ColorContrast.contrastRatio(colors.titleColor, opaqueBg)
                    if (titleRatio < expectedTextFloor - epsilon) {
                        failures += "$tag titleColor ${"%.2f".format(titleRatio)}:1 < $expectedTextFloor:1"
                    }
                    val accentRatio = ColorContrast.contrastRatio(colors.accentTint, opaqueBg)
                    if (accentRatio < expectedChromeFloor - epsilon) {
                        failures += "$tag accentTint ${"%.2f".format(accentRatio)}:1 < $expectedChromeFloor:1"
                    }
                }
            }
        }
        assertTrue(
            "Metro accordion contrast contract failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun multiPackParityBetweenThemedSectionTitleAndThemedAccordionSection() {
        val sampleTitle = "World Lighting"
        val packs = listOf(
            LayoutPacks.METRO,
            LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME },
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.PRESS,
            LayoutPacks.POLISHED,
        )
        var activePack by mutableStateOf(packs.first())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
            ) {
                Column {
                    ThemedSectionTitle(
                        title = sampleTitle,
                        modifier = Modifier.testTag("parity_static_title"),
                    )
                    ThemedAccordionSection(
                        title = sampleTitle,
                        expanded = false,
                        onToggle = {},
                        modifier = Modifier.testTag("parity_accordion_header"),
                    ) {
                        Text("Body")
                    }
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            val expectedText = when {
                pack == LayoutPacks.METRO -> sampleTitle.lowercase()
                pack.uppercaseHeaders -> sampleTitle.uppercase()
                else -> sampleTitle
            }
            val matchingTitleNodes = composeRule.onAllNodesWithText(expectedText, useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertEquals(
                "${pack.key}: expected both ThemedSectionTitle and ThemedAccordionSection to render '$expectedText'",
                2,
                matchingTitleNodes.size,
            )

            when (pack.navChrome) {
                NavChrome.TOP_PIVOT -> {
                    assertEquals(
                        "Metro must render section_title_metro_bar for both static title and accordion",
                        2,
                        composeRule.onAllNodesWithTag("section_title_metro_bar", useUnmergedTree = true)
                            .fetchSemanticsNodes()
                            .size,
                    )
                }

                NavChrome.M3_EXPRESSIVE -> {
                    assertEquals(
                        "M3 Expressive must render section_title_m3_expressive_pill for both static title and accordion",
                        2,
                        composeRule.onAllNodesWithTag("section_title_m3_expressive_pill", useUnmergedTree = true)
                            .fetchSemanticsNodes()
                            .size,
                    )
                }

                NavChrome.LCARS_SPLIT_FRAME -> {
                    composeRule.onNodeWithTag("themed_accordion_lcars_pill_cap", useUnmergedTree = true)
                        .assertIsDisplayed()
                }

                else -> {
                    assertEquals(
                        "${pack.key} must not render Metro bar",
                        0,
                        composeRule.onAllNodesWithTag("section_title_metro_bar", useUnmergedTree = true)
                            .fetchSemanticsNodes()
                            .size,
                    )
                }
            }
        }
    }
}
