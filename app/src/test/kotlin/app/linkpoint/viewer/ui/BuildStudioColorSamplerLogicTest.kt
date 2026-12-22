package app.linkpoint.viewer.ui

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.MaterialEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildStudioColorSamplerLogicTest {

    private fun packRgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun sample3x3AverageComputesExactNeighborhoodMean() {
        // 3x3 image where 8 pixels are black (0,0,0) and center is white (255,255,255) -> avg = 255/9 = 28.33
        val pixels = IntArray(9) { packRgb(0, 0, 0) }
        pixels[4] = packRgb(255, 255, 255)

        val sampled = BuildStudioColorSamplerLogic.sample3x3Average(
            pixels = pixels,
            width = 3,
            height = 3,
            centerX = 1,
            centerY = 1,
        )

        val expected = (255f / 9f) / 255f
        assertEquals(expected, sampled.r, 1e-4f)
        assertEquals(expected, sampled.g, 1e-4f)
        assertEquals(expected, sampled.b, 1e-4f)
    }

    @Test
    fun sample3x3AverageClampsEdgeAndCornerCoordinatesSafely() {
        // 2x2 image: top-left red, top-right green, bottom-left blue, bottom-right white
        val pixels = intArrayOf(
            packRgb(255, 0, 0),
            packRgb(0, 255, 0),
            packRgb(0, 0, 255),
            packRgb(255, 255, 255),
        )

        // Corner (0,0) clamps (-1,-1), (-1,0), (0,-1), (0,0) to (0,0) -> 4 red, 2 green, 2 blue, 1 white
        val sampled = BuildStudioColorSamplerLogic.sample3x3Average(
            pixels = pixels,
            width = 2,
            height = 2,
            centerX = 0,
            centerY = 0,
        )

        assertEquals(5f / 9f, sampled.r, 1e-4f)
        assertEquals(3f / 9f, sampled.g, 1e-4f)
        assertEquals(3f / 9f, sampled.b, 1e-4f)
    }

    @Test
    fun convertForTargetAppliesSrgbToLinearForPbrBaseAndEmissive() {
        val midTone = SampledSrgbColor(0.5f, 0.25f, 0.75f)

        val linear = BuildStudioColorSamplerLogic.convertForTarget(midTone, ColorSamplingTarget.LINEAR_PBR)
        val baseEdit = MaterialEdit.BaseColor(linear)
        val emissiveEdit = MaterialEdit.EmissiveColor(linear)

        val expectedR = DynamicSH.srgbToLinear(0.5).toFloat()
        val expectedG = DynamicSH.srgbToLinear(0.25).toFloat()
        val expectedB = DynamicSH.srgbToLinear(0.75).toFloat()

        assertEquals(expectedR, baseEdit.rgb[0], 1e-5f)
        assertEquals(expectedG, baseEdit.rgb[1], 1e-5f)
        assertEquals(expectedB, baseEdit.rgb[2], 1e-5f)
        assertEquals(expectedR, emissiveEdit.rgb[0], 1e-5f)
        assertEquals(expectedG, emissiveEdit.rgb[1], 1e-5f)
        assertEquals(expectedB, emissiveEdit.rgb[2], 1e-5f)
        // Verify midtone is linearized (darker than raw sRGB) rather than passed through unchanged
        assertTrue(linear[0] < 0.25f)
    }

    @Test
    fun convertForTargetPreservesDisplaySrgbForLegacyTintAndPointLights() {
        val color = SampledSrgbColor(0.5f, 0.25f, 0.75f)

        val display = BuildStudioColorSamplerLogic.convertForTarget(color, ColorSamplingTarget.DISPLAY_SRGB)

        assertEquals(0.5f, display[0], 1e-6f)
        assertEquals(0.25f, display[1], 1e-6f)
        assertEquals(0.75f, display[2], 1e-6f)
    }

    @Test
    fun addRecentSwatchDeduplicatesMovesToFrontAndCapsAtEight() {
        var list = emptyList<SampledSrgbColor>()
        for (i in 0 until 10) {
            list = BuildStudioColorSamplerLogic.addRecentSwatch(
                existing = list,
                added = SampledSrgbColor.fromRgb8(i * 25, 40, 200),
            )
        }
        assertEquals(BuildStudioColorSamplerLogic.MAX_RECENT_SWATCHES, list.size)
        // Most recent (i=9 -> R=225) is first
        assertEquals(225, list.first().red8)

        // Adding an existing swatch (i=5 -> R=125) deduplicates and promotes it to index 0
        val promoted = BuildStudioColorSamplerLogic.addRecentSwatch(
            existing = list,
            added = SampledSrgbColor.fromRgb8(125, 40, 200),
        )
        assertEquals(BuildStudioColorSamplerLogic.MAX_RECENT_SWATCHES, promoted.size)
        assertEquals(125, promoted.first().red8)
        assertEquals(1, promoted.count { it.red8 == 125 })
    }

    @Test
    fun extractDominantPaletteReturnsUpToFiveDistinctColors() {
        val samples = mutableListOf<Int>()
        repeat(40) { samples.add(packRgb(220, 30, 30)) }
        repeat(30) { samples.add(packRgb(30, 200, 40)) }
        repeat(25) { samples.add(packRgb(30, 60, 220)) }
        repeat(20) { samples.add(packRgb(235, 220, 40)) }
        repeat(15) { samples.add(packRgb(180, 40, 210)) }
        repeat(10) { samples.add(packRgb(40, 210, 210)) }

        val palette = BuildStudioColorSamplerLogic.extractDominantPalette(
            argbSamples = samples.toIntArray(),
            maxSwatches = 5,
        )

        assertEquals(5, palette.size)
        assertEquals("#DC1E1E", palette[0].toHexString())
        assertEquals("#1EC828", palette[1].toHexString())
        assertEquals("#1E3CDC", palette[2].toHexString())
    }

    @Test
    fun yuvToArgbConvertsNeutralGrayAndWhiteAccurately() {
        val grayArgb = BuildStudioColorSamplerLogic.yuvToArgb(y = 128, u = 128, v = 128)
        assertEquals(128, (grayArgb ushr 16) and 0xFF)
        assertEquals(128, (grayArgb ushr 8) and 0xFF)
        assertEquals(128, grayArgb and 0xFF)

        val whiteArgb = BuildStudioColorSamplerLogic.yuvToArgb(y = 255, u = 128, v = 128)
        assertEquals(255, (whiteArgb ushr 16) and 0xFF)
        assertEquals(255, (whiteArgb ushr 8) and 0xFF)
        assertEquals(255, whiteArgb and 0xFF)
    }

    @Test
    fun sampledColorFormatsUppercaseHexDeterministically() {
        val swatch = SampledSrgbColor.fromRgb8(0x0A, 0x7F, 0xFF)
        assertEquals("#0A7FFF", swatch.toHexString())
    }
}
