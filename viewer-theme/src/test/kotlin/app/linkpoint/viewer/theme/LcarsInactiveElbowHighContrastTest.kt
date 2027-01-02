package app.linkpoint.viewer.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies inactive `LCARS_ELBOW` floater chrome contrast in high-contrast mode across all 64
 * canonical palettes, both [DesktopAccentBand] values, and custom low-contrast badge palettes.
 */
class LcarsInactiveElbowHighContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val HIGH_CONTRAST_TEXT_FLOOR = 7.0
        const val HIGH_CONTRAST_CHROME_FLOOR = 4.5
        const val CONTRAST_EPSILON = 0.05
    }

    private fun assertContrast(
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg.copy(alpha = 1f), bg.copy(alpha = 1f))
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 is below ${"%.2f".format(minRatio)}:1",
            ratio + CONTRAST_EPSILON >= minRatio,
        )
    }

    @Test
    fun allPalettesAndLayoutsMeetHighContrastElbowAndSeparatorFloors() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

                val states = listOf(
                    "activeExpanded" to hcLook.resolveFloaterChrome(isActive = true, isShaded = false),
                    "activeShaded" to hcLook.resolveFloaterChrome(isActive = true, isShaded = true),
                    "inactiveExpanded" to hcLook.resolveFloaterChrome(isActive = false, isShaded = false),
                    "inactiveShaded" to hcLook.resolveFloaterChrome(isActive = false, isShaded = true),
                )
                for ((stateName, chrome) in states) {
                    if (!chrome.elbowBadge.visible) continue
                    val ctx = "${palette.key}\u00d7${layout.key}[$stateName]"
                    val opaqueTitleBarBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)

                    assertContrast(
                        "$ctx elbowBadgeBackground/windowSurface",
                        chrome.elbowBadge.background,
                        chrome.windowSurface,
                        HIGH_CONTRAST_CHROME_FLOOR,
                    )
                    assertContrast(
                        "$ctx elbowBadgeSeparator/titleBarBg",
                        chrome.elbowBadge.separatorColor,
                        opaqueTitleBarBg,
                        HIGH_CONTRAST_CHROME_FLOOR,
                    )
                    assertContrast(
                        "$ctx elbowBadgeSeparator/elbowBadgeBackground",
                        chrome.elbowBadge.separatorColor,
                        chrome.elbowBadge.background,
                        HIGH_CONTRAST_CHROME_FLOOR,
                    )
                    assertContrast(
                        "$ctx elbowBadgeForeground/elbowBadgeBackground",
                        chrome.elbowBadge.foreground,
                        chrome.elbowBadge.background,
                        HIGH_CONTRAST_TEXT_FLOOR,
                    )
                    assertContrast(
                        "$ctx titleBarForeground/titleBarBg",
                        chrome.titleBarForeground,
                        opaqueTitleBarBg,
                        HIGH_CONTRAST_TEXT_FLOOR,
                    )
                }
            }
        }
    }

    @Test
    fun inactiveHighContrastLcarsBandsStayDistinctWhileStandardContrastStaysUnchanged() {
        val layout = LayoutPacks.LCARS
        for (palette in Palettes.ALL) {
            val stdScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
            val stdInactive = LookResolver.resolveFloaterChrome(
                layout = layout,
                colorScheme = stdScheme,
                isActive = false,
                isShaded = false,
                highContrast = false,
            )
            assertEquals(
                "${palette.key} standard-contrast inactive LCARS title bar must remain surfaceContainerHigh",
                stdScheme.surfaceContainerHigh,
                stdInactive.titleBarBackground,
            )

            val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
            for (band in DesktopAccentBand.entries) {
                val adaptation = layout.desktopAdaptation.copy(
                    sweep = layout.desktopAdaptation.sweep.copy(accentBand = band),
                )
                val hcInactive = LookResolver.resolveFloaterChrome(
                    layout = layout,
                    colorScheme = hcScheme,
                    isActive = false,
                    isShaded = false,
                    desktopAdaptation = adaptation,
                    highContrast = true,
                )
                val ctx = "${palette.key}[$band]"
                assertTrue("$ctx must show elbow badge", hcInactive.elbowBadge.visible)
                val expectedTitleBar = when (band) {
                    DesktopAccentBand.PRIMARY -> hcScheme.secondary
                    DesktopAccentBand.SECONDARY -> hcScheme.tertiary
                }
                assertEquals("$ctx inactive HC title bar must use accent band", expectedTitleBar, hcInactive.titleBarBackground)
                if (hcScheme.secondary != hcScheme.tertiary) {
                    assertNotEquals(
                        "$ctx inactive HC title bar and elbow badge must remain distinct",
                        hcInactive.titleBarBackground,
                        hcInactive.elbowBadge.background,
                    )
                }
                val opaqueTitleBarBg = ColorContrast.compositeOver(hcInactive.titleBarBackground, hcInactive.windowSurface)
                assertContrast("$ctx elbowBadgeBackground/windowSurface", hcInactive.elbowBadge.background, hcInactive.windowSurface, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast("$ctx elbowBadgeSeparator/titleBarBg", hcInactive.elbowBadge.separatorColor, opaqueTitleBarBg, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast("$ctx elbowBadgeSeparator/elbowBadgeBackground", hcInactive.elbowBadge.separatorColor, hcInactive.elbowBadge.background, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast("$ctx elbowBadgeForeground/elbowBadgeBackground", hcInactive.elbowBadge.foreground, hcInactive.elbowBadge.background, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$ctx titleBarForeground/titleBarBg", hcInactive.titleBarForeground, opaqueTitleBarBg, HIGH_CONTRAST_TEXT_FLOOR)
            }
        }
    }

    @Test
    fun customLowContrastRawBadgeBlendsAwayFromWindowSurface() {
        val layout = LayoutPacks.LCARS
        val lowContrastBadgeScheme = darkColorScheme(
            primary = Color(0xFFFFB84D),
            onPrimary = Color(0xFF000000),
            secondary = Color(0xFF99CCFF),
            onSecondary = Color(0xFF000000),
            tertiary = Color(0xFF1A1A24),
            onTertiary = Color(0xFFFFFFFF),
            background = Color(0xFF000000),
            surface = Color(0xFF0E0E14),
            onSurface = Color(0xFFFFFFFF),
            surfaceContainerHigh = Color(0xFF1A1A24),
        )
        val chrome = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = lowContrastBadgeScheme,
            isActive = false,
            isShaded = false,
            highContrast = true,
        )
        assertTrue(chrome.elbowBadge.visible)
        assertContrast("custom elbowBadgeBackground/windowSurface", chrome.elbowBadge.background, chrome.windowSurface, HIGH_CONTRAST_CHROME_FLOOR)
        assertContrast("custom elbowBadgeSeparator/titleBarBg", chrome.elbowBadge.separatorColor, chrome.titleBarBackground, HIGH_CONTRAST_CHROME_FLOOR)
        assertContrast("custom elbowBadgeSeparator/elbowBadgeBackground", chrome.elbowBadge.separatorColor, chrome.elbowBadge.background, HIGH_CONTRAST_CHROME_FLOOR)
        assertContrast("custom elbowBadgeForeground/elbowBadgeBackground", chrome.elbowBadge.foreground, chrome.elbowBadge.background, HIGH_CONTRAST_TEXT_FLOOR)
    }
}
