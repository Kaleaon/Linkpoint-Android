package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MacAquaPanelChromeTokensTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val contrastTolerance = 0.01

    @Test
    fun belowHeaderSubtitleCalibratesAgainstAquaPorcelainEnvelopeAcrossAll64Palettes() {
        val pack = LayoutPacks.MAC_AQUA
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                val surface = look.panelSurface.copy(alpha = 1f)
                val colors = resolveMacAquaPanelChromeColors(
                    navChrome = pack.navChrome,
                    resolved = look,
                    colorScheme = cs,
                    effectivePanelSurface = surface,
                    subtitlePlacement = PanelSubtitlePlacement.BELOW_HEADER,
                    glassEnabled = true,
                )
                val isLight = ColorContrast.isLightSurface(surface)
                val envelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                    base = surface,
                    highlight = ColorContrast.aquaPorcelainHighlightFor(
                        colorScheme = cs,
                        isLightBackdrop = isLight,
                        specularHighlight = look.specularHighlight,
                    ),
                    shadow = cs.scrim,
                    isLightBackdrop = isLight,
                )
                val floor = ColorContrast.textFloor(highContrast)
                for (bg in envelope) {
                    val ratio = ColorContrast.contrastRatio(colors.subtitleColor, bg)
                    if (ratio < floor - contrastTolerance) {
                        failures += "${palette.key}(hc=$highContrast): ${"%.2f".format(ratio)}:1 < $floor"
                    }
                }
            }
        }

        assertTrue(
            "BELOW_HEADER porcelain subtitle contrast failures:\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun nonAquaPackReturnsAllUnspecifiedColors() {
        val pack = LayoutPacks.LCARS
        val palette = Palettes.byKey("stargate_atlantis")
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, cs)
        val look = LookResolver.resolve(pack, cs, extra)

        val colors = resolveMacAquaPanelChromeColors(
            navChrome = pack.navChrome,
            resolved = look,
            colorScheme = cs,
            effectivePanelSurface = look.panelSurface.copy(alpha = 1f),
            subtitlePlacement = PanelSubtitlePlacement.IN_HEADER,
            glassEnabled = true,
        )

        assertEquals(Color.Unspecified, colors.titleColor)
        assertEquals(Color.Unspecified, colors.bodyContentColor)
        assertEquals(Color.Unspecified, colors.subtitleColor)
        assertEquals(Color.Unspecified, colors.headerSubtitleColor)
        assertEquals(Color.Unspecified, colors.closeIconTint)
    }
}
