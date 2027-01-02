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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contrast sweep for disabled [WorldInlineGfxReadoutTile] and locked
 * [WorldInlineGfxPolicyIndicator] token pairings across standard and high-contrast modes over
 * `#000000`, `#B8DCFF`, and `#FFFFFF` 3D scene backdrops.
 */
class WorldInlineGfxReadoutContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val sceneBackdrops = listOf(
        "#000000" to Color(red = 0f, green = 0f, blue = 0f, alpha = 1f),
        "#B8DCFF" to Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f),
        "#FFFFFF" to Color(red = 1f, green = 1f, blue = 1f, alpha = 1f),
    )

    @Test
    fun disabledHudReadoutAndPolicyTokensMeetContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val layout = LayoutPacks.DEFAULT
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

                    val lockedTint = resolveWorldInlineGfxPolicyIndicatorTint(
                        colorScheme = cs,
                        stateTokens = stateTokens,
                        locked = true,
                    )

                    for (highlighted in listOf(false, true)) {
                        val ctx = "${palette.key}/hc=$highContrast/glass=$glassEnabled/hl=$highlighted"
                        val tileColors = resolveWorldInlineGfxReadoutTileColors(
                            look = look,
                            colorScheme = cs,
                            stateTokens = stateTokens,
                            enabled = false,
                            highlighted = highlighted,
                        )
                        val container = tileColors.containerColorOverride
                        val border = tileColors.borderColorOverride
                        assertNotNull("$ctx containerColorOverride must be set when disabled", container)
                        assertNotNull("$ctx borderColorOverride must be set when disabled", border)
                        container!!
                        border!!

                        if (tileColors.labelColor.alpha < 1f) {
                            failures += "$ctx labelColor must be opaque"
                        }
                        if (tileColors.valueColor.alpha < 1f) {
                            failures += "$ctx valueColor must be opaque"
                        }
                        if (lockedTint.alpha < 1f) {
                            failures += "$ctx lockedTint must be opaque"
                        }
                        if (border.alpha < 1f) {
                            failures += "$ctx borderColorOverride must be opaque"
                        }

                        for ((backdropName, backdrop) in sceneBackdrops) {
                            val compositedBg = ColorContrast.compositeOver(container, backdrop)
                            val labelRatio = ColorContrast.contrastRatio(tileColors.labelColor, compositedBg)
                            if (labelRatio < contentFloor) {
                                failures += "$ctx labelColor over $backdropName ${"%.2f".format(labelRatio)}:1 < $contentFloor"
                            }
                            val valueRatio = ColorContrast.contrastRatio(tileColors.valueColor, compositedBg)
                            if (valueRatio < contentFloor) {
                                failures += "$ctx valueColor over $backdropName ${"%.2f".format(valueRatio)}:1 < $contentFloor"
                            }
                            val lockRatio = ColorContrast.contrastRatio(lockedTint, compositedBg)
                            if (lockRatio < contentFloor) {
                                failures += "$ctx lockedTint over $backdropName ${"%.2f".format(lockRatio)}:1 < $contentFloor"
                            }
                            val borderRatio = ColorContrast.contrastRatio(border, compositedBg)
                            if (borderRatio < borderFloor) {
                                failures += "$ctx border over $backdropName ${"%.2f".format(borderRatio)}:1 < $borderFloor"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Disabled HUD readout contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
