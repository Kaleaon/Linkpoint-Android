package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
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
}
