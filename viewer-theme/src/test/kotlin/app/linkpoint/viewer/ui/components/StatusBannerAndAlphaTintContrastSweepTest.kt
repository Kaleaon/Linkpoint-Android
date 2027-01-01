package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.lerp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette WCAG AA (4.5:1 text / 3.0:1 chrome) and High-Contrast (7.0:1 text / 4.5:1
 * chrome) contrast sweep covering:
 * 1. `InventoryUnpackStatusBanner` inline warning/error alerts ([resolveInventoryUnpackInlineAlertColors])
 * 2. Inverted Pip-Boy inventory suitcase and attached badges ([resolvePipBoyRuntimeContrastTokens])
 * 3. Single-line and two-row `Win95ClassicShell` titlebars ([resolveWin95TitlebarGradientColors])
 * 4. Protected group member names on `surfaceContainerLow` (`LocalLinkpoint.current.mutedOnSurface`)
 */
class StatusBannerAndAlphaTintContrastSweepTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun inventoryUnpackInlineAlertColorsPassAll64PalettesInNormalAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val modeLabel = if (highContrast) "HC" else "AA"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val parentContainer = cs.primaryContainer.copy(alpha = 1f)
                val alert = resolveInventoryUnpackInlineAlertColors(
                    colorScheme = cs,
                    parentContainer = parentContainer,
                    highContrast = highContrast,
                )

                if (alert.containerColor.alpha < 1f) {
                    failures += "${palette.key} [$modeLabel] containerColor must be opaque (alpha=${alert.containerColor.alpha})"
                }
                if (alert.contentColor.alpha < 1f) {
                    failures += "${palette.key} [$modeLabel] contentColor must be opaque (alpha=${alert.contentColor.alpha})"
                }
                val textRatio = ColorContrast.contrastRatio(alert.contentColor, alert.containerColor)
                if (textRatio < textFloor) {
                    failures += "${palette.key} [$modeLabel] alert text=${"%.2f".format(textRatio)} < $textFloor"
                }
                val borderRatio = ColorContrast.contrastRatio(alert.borderColor, parentContainer)
                if (borderRatio < chromeFloor) {
                    failures += "${palette.key} [$modeLabel] alert border=${"%.2f".format(borderRatio)} < $chromeFloor"
                }
                val parentTextRatio = ColorContrast.contrastRatio(cs.onPrimaryContainer, parentContainer)
                if (parentTextRatio < textFloor) {
                    failures += "${palette.key} [$modeLabel] parent onPrimaryContainer=${"%.2f".format(parentTextRatio)} < $textFloor"
                }
            }
        }

        assertTrue(
            "InventoryUnpackStatusBanner 64-palette contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun pipBoyInvertedBadgeTokensPassAll64PalettesInNormalAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val modeLabel = if (highContrast) "HC" else "AA"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = cs, highContrast = highContrast)
                val tokens = resolvePipBoyRuntimeContrastTokens(
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    highContrast = highContrast,
                )

                if (tokens.invertedBadgeFill.alpha < 1f) {
                    failures += "${palette.key} [$modeLabel] invertedBadgeFill must be opaque (alpha=${tokens.invertedBadgeFill.alpha})"
                }
                if (tokens.invertedBadgeContent.alpha < 1f) {
                    failures += "${palette.key} [$modeLabel] invertedBadgeContent must be opaque (alpha=${tokens.invertedBadgeContent.alpha})"
                }
                val textRatio = ColorContrast.contrastRatio(tokens.invertedBadgeContent, tokens.invertedBadgeFill)
                if (textRatio < textFloor) {
                    failures += "${palette.key} [$modeLabel] inverted badge text=${"%.2f".format(textRatio)} < $textFloor"
                }
                val borderRatio = ColorContrast.contrastRatio(tokens.invertedBadgeBorder, cs.primary.copy(alpha = 1f))
                if (borderRatio < chromeFloor) {
                    failures += "${palette.key} [$modeLabel] inverted badge border=${"%.2f".format(borderRatio)} < $chromeFloor"
                }
            }
        }

        assertTrue(
            "Pip-Boy inverted badge 64-palette contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun win95TitlebarGradientColorsPassAll64PalettesInNormalAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val sampleStops = listOf(0.0f, 0.25f, 0.5f, 0.75f, 1.0f)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val modeLabel = if (highContrast) "HC" else "AA"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95, highContrast = highContrast)
                val variants = listOf(
                    Triple("active", cs.primary, cs.onPrimary),
                    Triple("inactive-secondary", cs.secondary, cs.onSecondary),
                    Triple("inactive-surfaceVariant", cs.surfaceVariant, cs.onSurfaceVariant),
                )
                for ((variantLabel, startColor, preferredContent) in variants) {
                    val titlebar = resolveWin95TitlebarGradientColors(
                        colorScheme = cs,
                        highContrast = highContrast,
                        startColor = startColor,
                        preferredContent = preferredContent,
                    )

                    if (titlebar.start.alpha < 1f) {
                        failures += "${palette.key} [$modeLabel/$variantLabel] titlebar start must be opaque (alpha=${titlebar.start.alpha})"
                    }
                    if (titlebar.end.alpha < 1f) {
                        failures += "${palette.key} [$modeLabel/$variantLabel] titlebar end must be opaque (alpha=${titlebar.end.alpha})"
                    }
                    if (titlebar.content.alpha < 1f) {
                        failures += "${palette.key} [$modeLabel/$variantLabel] titlebar content must be opaque (alpha=${titlebar.content.alpha})"
                    }
                    for (t in sampleStops) {
                        val stopColor = lerp(titlebar.start, titlebar.end, t)
                        val ratio = ColorContrast.contrastRatio(titlebar.content, stopColor)
                        if (ratio < textFloor) {
                            failures += "${palette.key} [$modeLabel/$variantLabel] titlebar t=$t text=${"%.2f".format(ratio)} < $textFloor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Win95 titlebar 64-palette contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun protectedGroupMemberNameMutedOnSurfacePassesAll64PalettesInNormalAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val modeLabel = if (highContrast) "HC" else "AA"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, scheme = cs, highContrast = highContrast)
                val fg = lp.mutedOnSurface
                val bg = cs.surfaceContainerLow.copy(alpha = 1f)

                if (fg.alpha < 1f) {
                    failures += "${palette.key} [$modeLabel] mutedOnSurface must be opaque (alpha=${fg.alpha})"
                }
                val ratio = ColorContrast.contrastRatio(fg, bg)
                if (ratio < textFloor) {
                    failures += "${palette.key} [$modeLabel] protected member text=${"%.2f".format(ratio)} < $textFloor"
                }
            }
        }

        assertTrue(
            "Protected group member 64-palette contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
