package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacAquaGelTest {

    private val baseRgb = Color(red = 0.16f, green = 0.48f, blue = 0.92f, alpha = 1.0f)
    private val highlight = Color.White
    private val alphaTolerance = 1f / 255f

    @Test
    fun opaqueBaseWithGlassEnabledPreservesExactReferenceAlphas() {
        val palette = macAquaGelColorStops(
            base = baseRgb,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(3, palette.bodyStops.size)
        assertEquals(0.0f, palette.bodyStops[0].first, 1e-6f)
        assertEquals(0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(0.55f, palette.bodyStops[1].first, 1e-6f)
        assertEquals(1.0f, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(1.0f, palette.bodyStops[2].first, 1e-6f)
        assertEquals(0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(2, palette.specularStops.size)
        assertEquals(0.46f, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f, palette.specularStops[1].alpha, alphaTolerance)

        assertEquals(2, palette.bottomBounceStops.size)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun nearOpaqueDockAlphaScalesAllStopsProportionally() {
        val base = baseRgb.copy(alpha = 0.92f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(base.alpha * 0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(base.alpha, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(base.alpha * 0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(0.46f * base.alpha, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f * base.alpha, palette.specularStops[1].alpha, alphaTolerance)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f * base.alpha, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun disabledChipAlphaScalesAllStopsWithoutClobberingAlpha() {
        val base = baseRgb.copy(alpha = 0.38f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(base.alpha * 0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(base.alpha, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(base.alpha * 0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(0.46f * base.alpha, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f * base.alpha, palette.specularStops[1].alpha, alphaTolerance)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f * base.alpha, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun zeroAlphaBaseResolvesEveryStopAndHighlightToZero() {
        val base = baseRgb.copy(alpha = 0.0f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        for ((_, color) in palette.bodyStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
        for (color in palette.specularStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
        for (color in palette.bottomBounceStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
    }

    @Test
    fun glassDisabledReturnsFlatBaseFillAndOmitsSpecularHighlights() {
        for (alpha in listOf(1.0f, 0.92f, 0.38f, 0.0f)) {
            val base = baseRgb.copy(alpha = alpha)
            val palette = macAquaGelColorStops(
                base = base,
                highlight = highlight,
                glassEnabled = false,
            )

            assertEquals(base, palette.flatFillColor)
            assertTrue(palette.bodyStops.isEmpty())
            assertTrue(palette.specularStops.isEmpty())
            assertTrue(palette.bottomBounceStops.isEmpty())
        }
    }
}
