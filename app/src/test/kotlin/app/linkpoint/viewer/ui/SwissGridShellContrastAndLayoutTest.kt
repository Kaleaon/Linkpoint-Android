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
}
