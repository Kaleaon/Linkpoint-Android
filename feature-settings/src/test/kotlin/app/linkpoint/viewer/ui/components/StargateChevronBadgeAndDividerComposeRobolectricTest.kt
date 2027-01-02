package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.PresetGroupHeaderStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral unit and Robolectric Compose UI tests for [StargateChevronBadge] and
 * [StargateTacticalRuleDivider] across tool panels, section titles, accordions, Settings
 * preset group headers, RTL layouts, TalkBack semantics hygiene, and WCAG 2.2 AA contrast.
 */
@RunWith(RobolectricTestRunner::class)
class StargateChevronBadgeAndDividerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stargateToolPanelRendersChevronBadgeAndTacticalRuleDividerWithClearedSemantics() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                ThemedToolPanel(title = "Telemetry") {
                    Text("Body content")
                }
            }
        }

        val badge = composeRule.onNodeWithTag("panel_leading_stargate_chevron", useUnmergedTree = true)
        badge.assertIsDisplayed()
        assertDecorativeClearedSemantics(badge.fetchSemanticsNode().config)

        val divider = composeRule.onNodeWithTag("panel_stargate_tactical_rule_divider", useUnmergedTree = true)
        divider.assertIsDisplayed()
        assertDecorativeClearedSemantics(divider.fetchSemanticsNode().config)
        val dividerBounds = divider.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected panel Stargate tactical divider height <= 4.dp, got ${dividerBounds.height}",
            dividerBounds.height <= 4.5.dp,
        )
    }

    @Test
    fun stargateSectionTitleRendersChevronBadgeAndCompactTacticalRuleDividerWithClearedSemantics() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = LayoutPacks.STARGATE,
            ) {
                ThemedSectionTitle(title = "Gate Diagnostics", fillMaxWidth = true)
            }
        }

        val badge = composeRule.onNodeWithTag("section_title_stargate_chevron", useUnmergedTree = true)
        badge.assertIsDisplayed()
        assertDecorativeClearedSemantics(badge.fetchSemanticsNode().config)

        val divider = composeRule.onNodeWithTag("section_title_stargate_tactical_rule_divider", useUnmergedTree = true)
        divider.assertIsDisplayed()
        assertDecorativeClearedSemantics(divider.fetchSemanticsNode().config)
        val dividerBounds = divider.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected section title Stargate tactical divider height <= 4.dp, got ${dividerBounds.height}",
            dividerBounds.height <= 4.5.dp,
        )

        // Merged heading announces only the section title text, not decorative badge/divider nodes.
        composeRule.onNodeWithText("GATE DIAGNOSTICS").assertIsDisplayed()
    }

    @Test
    fun stargateAccordionSectionRendersDefaultAndCustomTaggedChevronBadgeWithClearedSemantics() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_destiny"),
                layout = LayoutPacks.STARGATE,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedAccordionSection(
                        title = "Default Accordion",
                        expanded = true,
                        onToggle = {},
                    ) {
                        Text("Expanded body")
                    }
                    SectionTitleLeadingIndicatorChrome(
                        indicator = SectionTitleLeadingIndicator.STARGATE_CHEVRON,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                        testTag = "custom_accordion_stargate_chevron",
                    )
                }
            }
        }

        val defaultBadge = composeRule.onNodeWithTag("section_title_stargate_chevron", useUnmergedTree = true)
        defaultBadge.assertIsDisplayed()
        assertDecorativeClearedSemantics(defaultBadge.fetchSemanticsNode().config)

        val customBadge = composeRule.onNodeWithTag("custom_accordion_stargate_chevron", useUnmergedTree = true)
        customBadge.assertIsDisplayed()
        assertDecorativeClearedSemantics(customBadge.fetchSemanticsNode().config)
    }

    @Test
    fun settingsPresetGroupHeaderRendersStargateChevronBadgeWithClearedSemantics() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                PresetGroupHeaderStrip(
                    family = PaletteFamily.CONSOLE_AMBER,
                    count = 4,
                )
            }
        }

        val badge = composeRule.onNodeWithTag("preset_group_indicator_stargate_chevron", useUnmergedTree = true)
        badge.assertIsDisplayed()
        assertDecorativeClearedSemantics(badge.fetchSemanticsNode().config)
    }

    @Test
    fun stargateChevronBadgeAndTacticalDividerRenderCleanlyInRtlWithoutOverlapOrClipping() {
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_atlantis"),
                    layout = LayoutPacks.STARGATE,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedToolPanel(title = "RTL Panel") {
                            ThemedSectionTitle(title = "RTL Section", fillMaxWidth = true)
                        }
                    }
                }
            }
        }

        val panelBadge = composeRule.onNodeWithTag("panel_leading_stargate_chevron", useUnmergedTree = true)
        val sectionBadge = composeRule.onNodeWithTag("section_title_stargate_chevron", useUnmergedTree = true)
        val panelDivider = composeRule.onNodeWithTag("panel_stargate_tactical_rule_divider", useUnmergedTree = true)
        val sectionDivider = composeRule.onNodeWithTag("section_title_stargate_tactical_rule_divider", useUnmergedTree = true)

        panelBadge.assertIsDisplayed()
        sectionBadge.assertIsDisplayed()
        panelDivider.assertIsDisplayed()
        sectionDivider.assertIsDisplayed()

        val sectionBadgeBounds = sectionBadge.getUnclippedBoundsInRoot()
        val sectionTitleBounds = composeRule.onNodeWithText("RTL SECTION", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Expected non-zero badge width in RTL", sectionBadgeBounds.width > 0.dp)
        assertTrue(
            "Expected RTL badge (${sectionBadgeBounds.left}..${sectionBadgeBounds.right}) not to overlap title (${sectionTitleBounds.left}..${sectionTitleBounds.right})",
            sectionBadgeBounds.left >= sectionTitleBounds.right,
        )
    }

    @Test
    fun resolveStargateChevronBadgeGeometryMirrorsCleanlyBetweenLtrAndRtl() {
        val width = 42f
        val height = 24f
        val ltr = resolveStargateChevronBadgeGeometry(
            widthPx = width,
            heightPx = height,
            maxTipPx = 7.5f,
            pipGapPx = 4.5f,
            pipWidthPx = 6f,
            isRtl = false,
        )
        val rtl = resolveStargateChevronBadgeGeometry(
            widthPx = width,
            heightPx = height,
            maxTipPx = 7.5f,
            pipGapPx = 4.5f,
            pipWidthPx = 6f,
            isRtl = true,
        )

        assertEquals(0f, ltr.chevronLeft, 0.01f)
        assertEquals(width, rtl.chevronRight, 0.01f)
        assertEquals(ltr.chevronRight - ltr.chevronLeft, rtl.chevronRight - rtl.chevronLeft, 0.01f)
        assertEquals(ltr.tipInset, rtl.tipInset, 0.01f)
        assertTrue("Expected positive angled tip inset", ltr.tipInset > 0f)
        assertNotNull(ltr.pipLeft)
        assertNotNull(ltr.pipRight)
        assertNotNull(rtl.pipLeft)
        assertNotNull(rtl.pipRight)
        assertEquals(width - ltr.pipRight!!, rtl.pipLeft!!, 0.01f)
        assertEquals(width - ltr.pipLeft!!, rtl.pipRight!!, 0.01f)
    }

    @Test
    fun stargateBadgeAndDividerColorsMeetWcagAaAcrossAll64PalettesInStandardAndHighContrastModes() {
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(layout, cs, extra)
            val surfaces = listOf(
                "surface" to cs.surface,
                "surfaceContainerLow" to cs.surfaceContainerLow,
                "panelSurface" to look.panelSurface,
                "cardSurface" to look.cardSurface,
            )

            for (highContrast in listOf(false, true)) {
                val minRatio = ColorContrast.chromeFloor(highContrast)
                for ((surfaceName, surface) in surfaces) {
                    val colors = stargateTacticalColors(
                        colorScheme = cs,
                        accentColor = cs.primary,
                        surfaceBackground = surface,
                        highContrast = highContrast,
                    )
                    val opaqueBg = if (surface.alpha < 1f) {
                        ColorContrast.compositeOver(surface, cs.surface)
                    } else {
                        surface.copy(alpha = 1f)
                    }
                    for ((tokenName, color) in listOf(
                        "chevronActive" to colors.chevronActive,
                        "chevronIdle" to colors.chevronIdle,
                        "divider" to colors.divider,
                    )) {
                        val ratio = ColorContrast.contrastRatio(color, opaqueBg)
                        if (ratio < minRatio - 0.01) {
                            failures += "${palette.key} (hc=$highContrast) $surfaceName.$tokenName ratio=$ratio < $minRatio"
                        }
                    }
                }
            }
        }

        assertTrue("Stargate badge/divider contrast failures:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    fun onlyStargateCommandResolvesStargateTacticalRuleDividers() {
        val palette = Palettes.byKey("stargate_atlantis")
        val typo = Typography()
        for (layout in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val panelStyle = panelChromeStyle(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typo,
                extra = extra,
            )
            val sectionChrome = LookResolver.sectionTitleChromeFor(layout.navChrome)

            if (layout.navChrome == NavChrome.STARGATE_COMMAND) {
                assertEquals(PanelDividerStyle.STARGATE_TACTICAL_RULE, panelStyle.divider)
                assertEquals(SectionTitleDividerKind.STARGATE_TACTICAL_RULE, sectionChrome.dividerKind)
                assertNull(sectionTitleDividerStyle(layout.navChrome))
            } else {
                assertFalse(
                    "${layout.key} should not resolve PanelDividerStyle.STARGATE_TACTICAL_RULE",
                    panelStyle.divider == PanelDividerStyle.STARGATE_TACTICAL_RULE,
                )
                assertFalse(
                    "${layout.key} should not resolve SectionTitleDividerKind.STARGATE_TACTICAL_RULE",
                    sectionChrome.dividerKind == SectionTitleDividerKind.STARGATE_TACTICAL_RULE,
                )
            }
        }
    }

    private fun assertDecorativeClearedSemantics(config: androidx.compose.ui.semantics.SemanticsConfiguration) {
        assertTrue("Expected decorative node to clear semantics", config.isClearingSemantics)
        assertFalse(
            "Decorative Stargate node must not expose ContentDescription",
            config.contains(SemanticsProperties.ContentDescription),
        )
        assertFalse(
            "Decorative Stargate node must not expose Text",
            config.contains(SemanticsProperties.Text),
        )
    }
}
