package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import app.linkpoint.viewer.theme.resolveSegmentedTextActiveUnderlineWidth
import app.linkpoint.viewer.theme.resolveSegmentedTextHairlineWidth
import app.linkpoint.viewer.ui.components.resolveSwissControlBorderWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies WCAG 2.1 AA contrast across all 64 canonical palettes and modular grid spacing
 * derivation for [SwissGridShell].
 */
class SwissGridShellContrastAndLayoutTest {

    @Test
    fun activeTabForegroundAndBackgroundMeetWcagAaAcrossAll64CanonicalPalettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val active = resolveSwissGridTabColors(cs, active = true)
            assertEquals("${palette.key}: active container must use primaryContainer", cs.primaryContainer, active.container)
            assertEquals("${palette.key}: active content must use onPrimaryContainer", cs.onPrimaryContainer, active.content)

            val contentRatio = ColorContrast.contrastRatio(active.content, active.container)
            if (contentRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: active tab contrast ${"%.2f".format(contentRatio)}:1 < 4.5:1"
            }

            val indicatorRatio = ColorContrast.contrastRatio(active.indicator, active.container)
            if (indicatorRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: active indicator contrast ${"%.2f".format(indicatorRatio)}:1 < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell active tabs failed WCAG AA (4.5:1) on canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun bauhausAndMetroMagentaActiveTabsMeetWcagAa() {
        for (key in listOf("bauhaus", "metro_magenta")) {
            val cs = buildLinkpointColorScheme(Palettes.byKey(key), LayoutPacks.SWISS)
            val active = resolveSwissGridTabColors(cs, active = true)
            val ratio = ColorContrast.contrastRatio(active.content, active.container)
            assertTrue(
                "Expected $key active tab contrast >= 4.5:1, got ${"%.2f".format(ratio)}:1",
                ratio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun inactiveTabsUseOnSurfaceVariantOnTransparentOverSurfaceContainerLowAcrossAll64Palettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val inactive = resolveSwissGridTabColors(cs, active = false)
            assertEquals("${palette.key}: inactive container must be Transparent", Color.Transparent, inactive.container)
            assertEquals("${palette.key}: inactive content must use onSurfaceVariant", cs.onSurfaceVariant, inactive.content)
            assertEquals("${palette.key}: inactive indicator must be Transparent", Color.Transparent, inactive.indicator)

            val ratio = ColorContrast.contrastRatio(inactive.content, cs.surfaceContainerLow)
            if (ratio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: inactive tab contrast ${"%.2f".format(ratio)}:1 < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell inactive tabs failed WCAG AA (4.5:1) on surfaceContainerLow:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun wordmarkMeetsWcagAaOnRailSurfaceAcrossAll64CanonicalPalettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val wordmarkColor = resolveSwissGridWordmarkColor(cs)
            val ratio = ColorContrast.contrastRatio(wordmarkColor, cs.surfaceContainerLow)
            if (ratio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: wordmark contrast ${"%.2f".format(ratio)}:1 < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell wordmark failed WCAG AA (4.5:1) on surfaceContainerLow:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun activeTabBadgeMeetsWcagContrastAcrossAll64CanonicalPalettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val activeTab = resolveSwissGridTabColors(cs, active = true)
            val activeBadge = resolveShellTabBadgeColors(
                colorScheme = cs,
                active = true,
                activeTabContainerColor = activeTab.container,
            )

            val containerRatio = ColorContrast.contrastRatio(activeBadge.container, activeTab.container)
            if (containerRatio < ColorContrast.WCAG_AA_CHROME) {
                failures += "${palette.key}: active badge container contrast ${"%.2f".format(containerRatio)}:1 < 3.0:1"
            }

            val textRatio = ColorContrast.contrastRatio(activeBadge.content, activeBadge.container)
            if (textRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: active badge text contrast ${"%.2f".format(textRatio)}:1 < 4.5:1"
            }

            if (ColorContrast.contrastRatio(cs.primary, activeTab.container) >= ColorContrast.WCAG_AA_CHROME) {
                assertEquals(
                    "${palette.key}: already-contrasting palette must keep primary active badge container",
                    cs.primary,
                    activeBadge.container,
                )
                if (ColorContrast.contrastRatio(cs.onPrimary, cs.primary) >= ColorContrast.WCAG_AA_TEXT) {
                    assertEquals(
                        "${palette.key}: already-contrasting palette must keep onPrimary active badge content",
                        cs.onPrimary,
                        activeBadge.content,
                    )
                }
            }

            val inactiveBadge = resolveShellTabBadgeColors(
                colorScheme = cs,
                active = false,
                activeTabContainerColor = Color.Transparent,
            )
            assertEquals("${palette.key}: inactive badge container must use primaryContainer", cs.primaryContainer, inactiveBadge.container)
            assertEquals("${palette.key}: inactive badge content must use onPrimaryContainer", cs.onPrimaryContainer, inactiveBadge.content)
        }

        assertTrue(
            "SwissGridShell active tab badges failed WCAG contrast on canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun modularSpacingDerivesFromSpacingUnitAndPackGeometry() {
        val swissGeometry = LpLayoutModel.geometryFor("swiss")
        val spacing = resolveSwissGridSpacing(
            spacingUnit = LayoutPacks.SWISS.spacingUnit,
            panelGap = swissGeometry.panelGapDp.dp,
        )

        assertEquals(8.dp, spacing.railContentVerticalPadding)
        assertEquals(4.dp, spacing.railItemSpacing)
        assertEquals(8.dp, spacing.wordmarkBottomSpacing)
        assertEquals(swissGeometry.panelGapDp.dp, spacing.headerHorizontalPadding)
        assertEquals(8.dp, spacing.headerVerticalPadding)
    }

    @Test
    fun highContrastStrokeTokensScaleSwissShellRulesAndControlsTo2dpAndPreserveStandard1dp() {
        val palette = Palettes.byKey("bauhaus")
        val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, stdScheme, highContrast = false)
        val stdLook = LookResolver.resolve(
            layout = LayoutPacks.SWISS,
            colorScheme = stdScheme,
            extra = stdExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = false,
        )

        val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, hcScheme, highContrast = true)
        val hcLook = LookResolver.resolve(
            layout = LayoutPacks.SWISS,
            colorScheme = hcScheme,
            extra = hcExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = true,
        )

        assertEquals(1.dp, resolveHighContrastHairlineWidth(highContrast = false))
        assertEquals(2.dp, resolveHighContrastHairlineWidth(highContrast = true))
        assertEquals(1.dp, stdLook.cardTopRuleWidth)
        assertEquals(2.dp, hcLook.cardTopRuleWidth)
        assertEquals(
            1.dp,
            resolveHighContrastShellRuleWidth(LayoutPacks.SWISS.borderWidth, stdLook.controlBorderWidth),
        )
        assertEquals(
            2.dp,
            resolveHighContrastShellRuleWidth(LayoutPacks.SWISS.borderWidth, hcLook.controlBorderWidth),
        )
        assertEquals(1.dp, resolveSwissControlBorderWidth(stdLook))
        assertEquals(2.dp, resolveSwissControlBorderWidth(hcLook))
        assertEquals(1.dp, resolveSegmentedTextHairlineWidth(stdLook))
        assertEquals(2.dp, resolveSegmentedTextHairlineWidth(hcLook))
        assertEquals(2.dp, resolveSegmentedTextActiveUnderlineWidth(stdLook))
        assertEquals(3.dp, resolveSegmentedTextActiveUnderlineWidth(hcLook))
    }

    @Test
    fun highContrast2dpDividersPreserveCompactLandscapeRailChromeBudget() {
        val swissGeometry = LpLayoutModel.geometryFor("swiss")
        val spacing = resolveSwissGridSpacing(
            spacingUnit = LayoutPacks.SWISS.spacingUnit,
            panelGap = swissGeometry.panelGapDp.dp,
        )
        val standardBudget = resolveSwissGridRailChromeBudget(
            baseGap = spacing.railItemSpacing,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
        )
        val highContrastBudget = resolveSwissGridRailChromeBudget(
            baseGap = spacing.railItemSpacing,
            mergeHeaderIntoRail = true,
            dividerThickness = 2.dp,
        )

        assertEquals(standardBudget.baseHeaderHeight, highContrastBudget.baseHeaderHeight)
        assertEquals(standardBudget.minHeaderHeight, highContrastBudget.minHeaderHeight)
        assertEquals(
            standardBudget.extraFixedHeight + 1.dp,
            highContrastBudget.extraFixedHeight,
        )
    }

    @Test
    fun highContrastTabsAndWordmarkMeetContrastAcrossAll64CanonicalPalettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = true)
            val active = resolveSwissGridTabColors(cs, active = true)
            val inactive = resolveSwissGridTabColors(cs, active = false)
            val wordmark = resolveSwissGridWordmarkColor(cs)

            if (ColorContrast.contrastRatio(active.content, active.container) < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: HC active tab content < 4.5:1"
            }
            if (ColorContrast.contrastRatio(inactive.content, cs.surfaceContainerLow) < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: HC inactive tab content < 4.5:1"
            }
            if (ColorContrast.contrastRatio(wordmark, cs.surfaceContainerLow) < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: HC wordmark < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell High Contrast failed WCAG AA across canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
