package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contrast sweep for [resolveSoftKeyBarColors] across standard and
 * high-contrast modes, verifying active text floors (4.5:1 standard, 7.0:1 high contrast) and
 * opaque disabled label floors (3.0:1 standard, 4.5:1 high contrast) over `surfaceContainerHigh`.
 */
class SoftKeyBarContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun softKeyBarColorsMeetActiveAndDisabledContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val layout = LayoutPacks.DEFAULT
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, layout, highContrast = highContrast)
                val look = LookResolver.resolve(layout, cs, lp, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    trackFill = lp.trackFill,
                    highContrast = highContrast,
                    isLight = lp.isLight,
                    specularHighlight = lp.specularHighlight,
                )
                val resolved = resolveSoftKeyBarColors(
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    highContrast = highContrast,
                )
                val ctx = "${palette.key}/hc=$highContrast"
                val surfaceOpaque = cs.surface.copy(alpha = 1f)
                val containerOpaque = if (resolved.containerColor.alpha < 1f) {
                    ColorContrast.compositeOver(resolved.containerColor, surfaceOpaque)
                } else {
                    resolved.containerColor
                }
                val activeFloor = ColorContrast.textFloor(highContrast)
                val disabledFloor = ColorContrast.chromeFloor(highContrast)

                if (resolved.foregroundColor.alpha < 1f) {
                    failures += "$ctx foregroundColor must be opaque (alpha=${resolved.foregroundColor.alpha})"
                }
                if (resolved.disabledColor.alpha < 1f) {
                    failures += "$ctx disabledColor must be opaque (alpha=${resolved.disabledColor.alpha})"
                }

                val activeRatio = ColorContrast.contrastRatio(resolved.foregroundColor, containerOpaque)
                if (activeRatio < activeFloor) {
                    failures += "$ctx active foregroundColor contrast ${"%.2f".format(activeRatio)}:1 < $activeFloor"
                }

                val disabledRatio = ColorContrast.contrastRatio(resolved.disabledColor, containerOpaque)
                if (disabledRatio < disabledFloor) {
                    failures += "$ctx disabledColor contrast ${"%.2f".format(disabledRatio)}:1 < $disabledFloor"
                }
            }
        }

        assertTrue(
            "SoftKeyBar contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun softKeySlotColorPreservesLegendOnlyAndTextInputFocusedRouting() {
        val layout = LayoutPacks.DEFAULT
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, layout, highContrast = true)
        val lp = buildLinkpointExtraColors(palette, layout, highContrast = true)
        val look = LookResolver.resolve(layout, cs, lp, highContrast = true)
        val stateTokens = ThemedControlStateTokens.resolve(
            look = look,
            colorScheme = cs,
            trackFill = lp.trackFill,
            highContrast = true,
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
        )
        val colors = resolveSoftKeyBarColors(cs, stateTokens, highContrast = true)

        assertEquals(
            colors.foregroundColor,
            softKeySlotColor(
                action = SoftKeyAction(label = "Select", legendOnly = true, enabled = false),
                foregroundColor = colors.foregroundColor,
                disabledColor = colors.disabledColor,
                textInputFocused = true,
            ),
        )
        assertEquals(
            colors.disabledColor,
            softKeySlotColor(
                action = SoftKeyAction(label = "Menu", enabled = false),
                foregroundColor = colors.foregroundColor,
                disabledColor = colors.disabledColor,
                textInputFocused = false,
            ),
        )
        assertEquals(
            colors.disabledColor,
            softKeySlotColor(
                action = SoftKeyAction(label = "Menu", enabled = true, allowDuringTextInput = false),
                foregroundColor = colors.foregroundColor,
                disabledColor = colors.disabledColor,
                textInputFocused = true,
            ),
        )
        assertEquals(
            colors.foregroundColor,
            softKeySlotColor(
                action = SoftKeyAction(label = "Back", enabled = true, allowDuringTextInput = true),
                foregroundColor = colors.foregroundColor,
                disabledColor = colors.disabledColor,
                textInputFocused = true,
            ),
        )
    }

    @Test
    fun disabledHudTokensMeetContentAndBorderContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val layout = LayoutPacks.DEFAULT
        val sceneBackdrops = listOf(
            "#000000" to Color(red = 0f, green = 0f, blue = 0f, alpha = 1f),
            "#B8DCFF" to Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f),
            "#FFFFFF" to Color(red = 1f, green = 1f, blue = 1f, alpha = 1f),
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                for (glassEnabled in listOf(true, false)) {
                    val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                    val lp = buildLinkpointExtraColors(palette, layout, highContrast = highContrast)
                    val look = LookResolver.resolve(layout, cs, lp, highContrast = highContrast)
                    val stateTokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = highContrast,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                        glassEnabled = glassEnabled,
                    )
                    val contentFloor = ColorContrast.chromeFloor(highContrast)
                    val borderFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 2.0
                    val ctx = "${palette.key}/hc=$highContrast/glass=$glassEnabled"

                    if (stateTokens.hudDisabledContentColor.alpha < 1f) {
                        failures += "$ctx hudDisabledContentColor must be opaque"
                    }
                    if (stateTokens.hudDisabledBorderColor.alpha < 1f) {
                        failures += "$ctx hudDisabledBorderColor must be opaque"
                    }

                    for ((backdropName, backdrop) in sceneBackdrops) {
                        val compositedBg = ColorContrast.compositeOver(
                            stateTokens.hudDisabledContainerColor,
                            backdrop,
                        )
                        val contentRatio = ColorContrast.contrastRatio(
                            stateTokens.hudDisabledContentColor,
                            compositedBg,
                        )
                        if (contentRatio < contentFloor) {
                            failures += "$ctx hudDisabledContentColor over $backdropName ${"%.2f".format(contentRatio)}:1 < $contentFloor"
                        }
                        val borderRatio = ColorContrast.contrastRatio(
                            stateTokens.hudDisabledBorderColor,
                            compositedBg,
                        )
                        if (borderRatio < borderFloor) {
                            failures += "$ctx hudDisabledBorderColor over $backdropName ${"%.2f".format(borderRatio)}:1 < $borderFloor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Disabled HUD token contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
