package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.resolveRuleAndRailActiveTabIndicatorColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.1 AA non-text (3.0:1) contrast guardrail for the
 * `RuleAndRailShell` active tab indicator (wide left rail vertical bar and compact bottom bar
 * top stripe) painted over `primaryContainer`.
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
}
