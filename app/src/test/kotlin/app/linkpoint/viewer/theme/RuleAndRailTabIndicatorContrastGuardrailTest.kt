package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.resolveArtDecoRuleHeaderColors
import app.linkpoint.viewer.ui.resolveRuleAndRailActiveTabIndicatorColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette pure-JVM contrast guardrails for Art Deco `RuleAndRailShell` chrome
 * (Standard 3.0:1 and High-Contrast 4.5:1) and `resolveArtDecoRuleHeaderColors` text (Standard
 * 4.5:1 and High-Contrast 7.0:1 across both boosted and unboosted schemes).
 */
class RuleAndRailTabIndicatorContrastGuardrailTest {

    @Test
    fun activeTabIndicatorMeetsWcagAaChromeAcrossAll64PalettesAndPreservesPassingPrimary() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()
        var keptRawPrimaryCount = 0
        var fallbackToOnPrimaryContainerCount = 0

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val opaqueContainer = cs.primaryContainer.copy(alpha = 1f)
            val opaquePrimary = cs.primary.copy(alpha = 1f)
            val opaqueOnPrimaryContainer = cs.onPrimaryContainer.copy(alpha = 1f)

            val resolved = resolveRuleAndRailActiveTabIndicatorColor(
                primary = cs.primary,
                primaryContainer = cs.primaryContainer,
                onPrimaryContainer = cs.onPrimaryContainer,
            )

            if (resolved.alpha < 1f) {
                failures += "${palette.key}: resolved indicator must be opaque (alpha=${resolved.alpha})"
                continue
            }

            val resolvedRatio = ColorContrast.contrastRatio(resolved, opaqueContainer)
            if (resolvedRatio < ColorContrast.WCAG_AA_CHROME) {
                failures += "${palette.key}: resolved indicator contrast ${"%.2f".format(resolvedRatio)}:1 < ${"%.1f".format(ColorContrast.WCAG_AA_CHROME)}:1"
            }

            val rawPrimaryRatio = ColorContrast.contrastRatio(opaquePrimary, opaqueContainer)
            if (rawPrimaryRatio >= ColorContrast.WCAG_AA_CHROME) {
                keptRawPrimaryCount++
                if (resolved != opaquePrimary) {
                    failures += "${palette.key}: raw primary already passes (${"%.2f".format(rawPrimaryRatio)}:1) and must be kept unchanged"
                }
            } else {
                fallbackToOnPrimaryContainerCount++
                if (resolved != opaqueOnPrimaryContainer) {
                    failures += "${palette.key}: raw primary fails (${"%.2f".format(rawPrimaryRatio)}:1); expected fallback to onPrimaryContainer"
                }
            }
        }

        assertTrue(
            "RuleAndRailShell active tab indicator failed WCAG 2.1 AA non-text contrast (3.0:1) across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
        assertTrue(
            "Expected passing canonical palettes to keep raw primary unchanged (got $keptRawPrimaryCount)",
            keptRawPrimaryCount > 0,
        )
        assertTrue(
            "Expected failing canonical palettes to fall back to onPrimaryContainer (got $fallbackToOnPrimaryContainerCount)",
            fallbackToOnPrimaryContainerCount > 0,
        )
        assertEquals(64, keptRawPrimaryCount + fallbackToOnPrimaryContainerCount)
    }

    @Test
    fun decoPaletteFallsBackToIvoryOnPrimaryContainerWithStrongContrast() {
        val decoPalette = Palettes.byKey("deco")
        val cs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)

        val rawRatio = ColorContrast.contrastRatio(cs.primary, cs.primaryContainer)
        assertTrue(
            "Expected deco raw primary on primaryContainer to fail 3.0:1 (was ${"%.2f".format(rawRatio)}:1)",
            rawRatio < ColorContrast.WCAG_AA_CHROME,
        )

        val resolved = resolveRuleAndRailActiveTabIndicatorColor(
            primary = cs.primary,
            primaryContainer = cs.primaryContainer,
            onPrimaryContainer = cs.onPrimaryContainer,
        )

        assertEquals(1f, resolved.alpha, 0f)
        assertEquals(cs.onPrimaryContainer.copy(alpha = 1f), resolved)
        val resolvedRatio = ColorContrast.contrastRatio(resolved, cs.primaryContainer)
        assertTrue(
            "Expected deco resolved indicator contrast >= 4.5:1 (was ${"%.2f".format(resolvedRatio)}:1)",
            resolvedRatio >= ColorContrast.WCAG_AA_TEXT,
        )
    }

    @Test
    fun syntheticLowContrastCustomPaletteAdjustsLightnessToMeetWcagAaChrome() {
        val primaryContainer = Color(0xFF7A6A40)
        val lowContrastPrimary = Color(0xFF8C7A4B)
        val lowContrastOnPrimaryContainer = Color(0xFF6B5D38)

        assertTrue(
            "Synthetic primary must start below 3.0:1",
            ColorContrast.contrastRatio(lowContrastPrimary, primaryContainer) < ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Synthetic onPrimaryContainer must start below 3.0:1",
            ColorContrast.contrastRatio(lowContrastOnPrimaryContainer, primaryContainer) < ColorContrast.WCAG_AA_CHROME,
        )

        val resolved = resolveRuleAndRailActiveTabIndicatorColor(
            primary = lowContrastPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = lowContrastOnPrimaryContainer,
        )

        assertEquals(1f, resolved.alpha, 0f)
        val resolvedRatio = ColorContrast.contrastRatio(resolved, primaryContainer)
        assertTrue(
            "Expected synthetic custom palette indicator contrast >= 3.0:1 (was ${"%.2f".format(resolvedRatio)}:1)",
            resolvedRatio >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    fun activeTabIndicatorMeetsHighContrastChromeFloorAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()
        var keptRawPrimaryCount = 0
        var fallbackCount = 0

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = cs,
                extra = extra,
                highContrast = true,
            )
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, look.chromeFloor, 0.0)
            val opaqueContainer = cs.primaryContainer.copy(alpha = 1f)
            val opaquePrimary = cs.primary.copy(alpha = 1f)
            val opaqueOnPrimaryContainer = cs.onPrimaryContainer.copy(alpha = 1f)

            val resolved = resolveRuleAndRailActiveTabIndicatorColor(
                primary = cs.primary,
                primaryContainer = cs.primaryContainer,
                onPrimaryContainer = cs.onPrimaryContainer,
                chromeFloor = look.chromeFloor,
            )

            if (resolved.alpha < 1f) {
                failures += "${palette.key}: resolved HC indicator must be opaque (alpha=${resolved.alpha})"
                continue
            }

            val resolvedRatio = ColorContrast.contrastRatio(resolved, opaqueContainer)
            if (resolvedRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                failures += "${palette.key}: resolved HC indicator contrast ${"%.2f".format(resolvedRatio)}:1 < ${"%.1f".format(ColorContrast.WCAG_HIGH_CONTRAST_CHROME)}:1"
            }

            val rawPrimaryRatio = ColorContrast.contrastRatio(opaquePrimary, opaqueContainer)
            if (rawPrimaryRatio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                keptRawPrimaryCount++
                if (resolved != opaquePrimary) {
                    failures += "${palette.key}: HC raw primary already passes (${"%.2f".format(rawPrimaryRatio)}:1) and must be kept unchanged"
                }
            } else {
                fallbackCount++
                val onPrimaryContainerRatio = ColorContrast.contrastRatio(opaqueOnPrimaryContainer, opaqueContainer)
                if (onPrimaryContainerRatio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME && resolved != opaqueOnPrimaryContainer) {
                    failures += "${palette.key}: HC raw primary fails (${"%.2f".format(rawPrimaryRatio)}:1); expected fallback to onPrimaryContainer"
                }
            }
        }

        assertTrue(
            "RuleAndRailShell active tab indicator failed High-Contrast chrome floor (4.5:1) across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
        assertTrue(
            "Expected passing HC palettes to keep raw primary unchanged (got $keptRawPrimaryCount)",
            keptRawPrimaryCount > 0,
        )
        assertTrue(
            "Expected failing HC palettes to fall back when raw primary < 4.5:1 (got $fallbackCount)",
            fallbackCount > 0,
        )
        assertEquals(64, keptRawPrimaryCount + fallbackCount)
    }

    @Test
    fun decoPaletteInHighContrastModeFallsBackToIvoryOnPrimaryContainerAboveChromeFloor() {
        val decoPalette = Palettes.byKey("deco")
        val cs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL, highContrast = true)
        val extra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL)
        val look = LookResolver.resolve(
            layout = LayoutPacks.RULE_RAIL,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )

        val rawRatio = ColorContrast.contrastRatio(cs.primary, cs.primaryContainer)
        assertTrue(
            "Expected deco HC raw primary on primaryContainer to fail 4.5:1 (was ${"%.2f".format(rawRatio)}:1)",
            rawRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )

        val resolved = resolveRuleAndRailActiveTabIndicatorColor(
            primary = cs.primary,
            primaryContainer = cs.primaryContainer,
            onPrimaryContainer = cs.onPrimaryContainer,
            chromeFloor = look.chromeFloor,
        )

        assertEquals(1f, resolved.alpha, 0f)
        assertEquals(cs.onPrimaryContainer.copy(alpha = 1f), resolved)
        val resolvedRatio = ColorContrast.contrastRatio(resolved, cs.primaryContainer)
        assertTrue(
            "Expected deco HC resolved indicator contrast >= 4.5:1 (was ${"%.2f".format(resolvedRatio)}:1)",
            resolvedRatio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )
    }

    @Test
    fun railPrimaryAccentOverSurfaceContainerLowMeetsHighContrastChromeFloorAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrastScheme in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrastScheme)
                val guardedAccent = ColorContrast.ensureMinContrast(
                    fg = cs.primary,
                    bg = cs.surfaceContainerLow,
                    minRatio = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                val ratio = ColorContrast.contrastRatio(guardedAccent, cs.surfaceContainerLow)
                if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                    failures += "${palette.key} (schemeHC=$highContrastScheme): guarded primary on surfaceContainerLow ${"%.2f".format(ratio)}:1 < 4.5:1"
                }
            }
        }

        assertTrue(
            "RuleAndRailShell guarded primary accents over surfaceContainerLow failed 4.5:1:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun artDecoRuleHeaderColorsEnforceHighContrastTextFloorAcrossAll64PalettesAndUnboostedSchemes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val standardCs = buildLinkpointColorScheme(palette, layout, highContrast = false)
            val standardColors = resolveArtDecoRuleHeaderColors(
                colorScheme = standardCs,
                surfaceBackground = standardCs.background,
            )
            val stdEyebrowRatio = ColorContrast.contrastRatio(standardColors.eyebrow, standardCs.background)
            if (stdEyebrowRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key} (standard): eyebrow ${"%.2f".format(stdEyebrowRatio)}:1 < 4.5:1"
            }
            val stdSubtitleRatio = ColorContrast.contrastRatio(standardColors.subtitle, standardCs.background)
            if (stdSubtitleRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key} (standard): subtitle ${"%.2f".format(stdSubtitleRatio)}:1 < 4.5:1"
            }

            val hcCs = buildLinkpointColorScheme(palette, layout, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, layout)
            val hcLook = LookResolver.resolve(
                layout = layout,
                colorScheme = hcCs,
                extra = extra,
                highContrast = true,
            )
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, hcLook.textFloor, 0.0)

            for ((highContrastScheme, cs) in listOf(false to standardCs, true to hcCs)) {
                for ((surfaceName, surfaceBg) in listOf("background" to cs.background, "surface" to cs.surface)) {
                    val resolved = resolveArtDecoRuleHeaderColors(
                        colorScheme = cs,
                        surfaceBackground = surfaceBg,
                        textFloor = hcLook.textFloor,
                    )
                    val eyebrowRatio = ColorContrast.contrastRatio(resolved.eyebrow, surfaceBg)
                    if (eyebrowRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key} (schemeHC=$highContrastScheme, $surfaceName): eyebrow ${"%.2f".format(eyebrowRatio)}:1 < 7.0:1"
                    }
                    val subtitleRatio = ColorContrast.contrastRatio(resolved.subtitle, surfaceBg)
                    if (subtitleRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key} (schemeHC=$highContrastScheme, $surfaceName): subtitle ${"%.2f".format(subtitleRatio)}:1 < 7.0:1"
                    }
                }
            }
        }

        assertTrue(
            "resolveArtDecoRuleHeaderColors failed contrast floor guardrails:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
