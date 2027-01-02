package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ViewportDualToneStrokeColors
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure JVM contrast tests for [resolveProjectedPointAtBeamStrokeColors] and
 * [resolveProjectedPointAtCoreColors] verifying >= 3.0:1 standard and >= 4.5:1 High Contrast
 * dual-layer visibility over both `#000000` and `#FFFFFF` scenes.
 */
class ProjectedPointAtBeamOverlayContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun assertDualLayerContrast(
        label: String,
        pair: ViewportDualToneStrokeColors,
        highContrast: Boolean,
    ) {
        val minRatio = ColorContrast.chromeFloor(highContrast)
        for ((backdropName, backdrop) in listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)) {
            val haloComp = ColorContrast.compositeOver(pair.halo, backdrop)
            val strokeComp = ColorContrast.compositeOver(pair.stroke, haloComp)
            val fgVsHalo = ColorContrast.contrastRatio(strokeComp, haloComp)
            val bestVsBackdrop = maxOf(
                ColorContrast.contrastRatio(strokeComp, backdrop),
                ColorContrast.contrastRatio(haloComp, backdrop),
            )
            assertTrue(
                "$label ($backdropName, hc=$highContrast): stroke vs halo ($fgVsHalo) must be >= $minRatio",
                fgVsHalo >= minRatio - 0.05,
            )
            assertTrue(
                "$label ($backdropName, hc=$highContrast): pair vs $backdropName ($bestVsBackdrop) must be >= $minRatio",
                bestVsBackdrop >= minRatio - 0.05,
            )
        }
    }

    @Test
    fun pointAtBeamAndCoreColorsMeetStandardAndHighContrastFloorsAcrossPalettesAndBeamAccents() {
        val beamAccents = intArrayOf(
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF808080.toInt(),
            0xFF33B5E5.toInt(),
            0xFFFFBB33.toInt(),
            0xFFFF4444.toInt(),
            0xFF99CC00.toInt(),
        )
        val layout = LayoutPacks.DEFAULT
        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val core = resolveProjectedPointAtCoreColors(
                    coreColor = cs.onPrimary,
                    preferredHalo = extra.reticleHalo,
                    alternateHalo = cs.onSurface,
                    highContrast = highContrast,
                )
                assertDualLayerContrast("${palette.key}:core", core, highContrast)

                for (argb in beamAccents) {
                    val set = resolveProjectedPointAtBeamStrokeColors(
                        colorArgb = argb,
                        preferredHalo = extra.reticleHalo,
                        alternateHalo = cs.onSurface,
                        highContrast = highContrast,
                    )
                    assertDualLayerContrast("${palette.key}:midGlow:${argb.toUInt().toString(16)}", set.midGlow, highContrast)
                    assertDualLayerContrast("${palette.key}:outerRing:${argb.toUInt().toString(16)}", set.outerRing, highContrast)
                    assertDualLayerContrast("${palette.key}:innerRing:${argb.toUInt().toString(16)}", set.innerRing, highContrast)
                    assertDualLayerContrast("${palette.key}:sourceAnchor:${argb.toUInt().toString(16)}", set.sourceAnchor, highContrast)
                }
            }
        }
    }

    @Test
    fun transparentAndUnspecifiedColorsShortCircuitCleanly() {
        val transparentSet = resolveProjectedPointAtBeamStrokeColors(
            colorArgb = 0x00000000,
            preferredHalo = Color.Black,
            alternateHalo = Color.White,
            highContrast = false,
        )
        assertEquals(Color.Transparent, transparentSet.midGlow.stroke)
        assertEquals(Color.Transparent, transparentSet.midGlow.halo)
        assertEquals(Color.Transparent, transparentSet.outerRing.halo)
        assertEquals(Color.Transparent, transparentSet.innerRing.halo)
        assertEquals(Color.Transparent, transparentSet.sourceAnchor.halo)

        val unspecifiedCore = resolveProjectedPointAtCoreColors(
            coreColor = Color.Unspecified,
            preferredHalo = Color.Black,
            alternateHalo = Color.White,
            highContrast = true,
        )
        assertEquals(Color.Unspecified, unspecifiedCore.stroke)
        assertEquals(Color.Transparent, unspecifiedCore.halo)
    }
}
