package app.linkpoint.viewer.ui.components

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

/**
 * Pure-JVM 64-palette contract test verifying [resolveParcelAudioBarPorcelainForegrounds]
 * against [ColorContrast.aquaPorcelainCompositeEnvelope] across standard (4.5:1) and
 * high-contrast (7.0:1) modes.
 */
class ParcelAudioBarPorcelainContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val contrastTolerance = 0.01

    @Test
    fun all64PalettesMeetPorcelainContrastFloorsForParcelAudioBar() {
        assertEquals(64, Palettes.ALL.size)
        val pack = LayoutPacks.MAC_AQUA
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val tag = "${palette.key}(hc=$highContrast)"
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
                val baseContainer = cs.surfaceContainerLow
                val foregrounds = resolveParcelAudioBarPorcelainForegrounds(
                    colorScheme = cs,
                    look = look,
                    highlight = extra.specularHighlight,
                    baseContainerColor = baseContainer,
                )
                val isLight = ColorContrast.isLightSurface(baseContainer)
                val envelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                    base = baseContainer,
                    highlight = ColorContrast.aquaPorcelainHighlightFor(
                        colorScheme = cs,
                        isLightBackdrop = isLight,
                        specularHighlight = extra.specularHighlight,
                    ),
                    shadow = cs.scrim,
                    isLightBackdrop = isLight,
                )
                val floor = ColorContrast.textFloor(highContrast)
                for (bg in envelope) {
                    val titleRatio = ColorContrast.contrastRatio(foregrounds.titleColor, bg)
                    if (titleRatio < floor - contrastTolerance) {
                        failures += "$tag titleColor ${"%.2f".format(titleRatio)}:1 < $floor"
                    }
                    val secondaryRatio = ColorContrast.contrastRatio(foregrounds.secondaryIconColor, bg)
                    if (secondaryRatio < floor - contrastTolerance) {
                        failures += "$tag secondaryIconColor ${"%.2f".format(secondaryRatio)}:1 < $floor"
                    }
                    val liveRatio = ColorContrast.contrastRatio(foregrounds.liveIconColor, bg)
                    if (liveRatio < floor - contrastTolerance) {
                        failures += "$tag liveIconColor ${"%.2f".format(liveRatio)}:1 < $floor"
                    }
                }
            }
        }

        assertTrue(
            "ParcelAudioBar porcelain contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
