package app.linkpoint.viewer.data

import android.graphics.Bitmap
import android.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OutfitColorPaletteTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun extractDominantColorsFromSolidAndSplitBitmaps() {
        val emerald = Color.rgb(0, 165, 114)
        val crimson = Color.rgb(147, 0, 10)

        val solid = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(emerald)
        }
        try {
            val swatches = OutfitColorPalette.extractDominantSwatches(solid)
            assertEquals(1, swatches.size)
            assertTrue(
                "Extracted swatch should be close to emerald",
                OutfitColorPalette.cieLabDistance(swatches.first(), emerald) < 12.0,
            )
        } finally {
            solid.recycle()
        }

        val split = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(100 * 100) { idx ->
                val x = idx % 100
                if (x < 65) emerald else crimson
            }
            split.setPixels(pixels, 0, 100, 0, 0, 100, 100)

            val swatches = OutfitColorPalette.extractDominantSwatches(split, maxSwatches = 5)
            assertTrue("Expected at least 2 dominant swatches, got ${swatches.size}", swatches.size >= 2)
            assertTrue(
                "Emerald should be represented in dominant swatches",
                (OutfitColorPalette.minCieLabDistance(emerald, swatches) ?: Double.POSITIVE_INFINITY) < 12.0,
            )
            assertTrue(
                "Crimson should be represented in dominant swatches",
                (OutfitColorPalette.minCieLabDistance(crimson, swatches) ?: Double.POSITIVE_INFINITY) < 12.0,
            )
        } finally {
            split.recycle()
        }
    }

    @Test
    fun cieLabDistanceRanksPerceptuallyCloserColorsFirst() {
        val deepEmerald = 0xFF00A572.toInt()
        val slightlyLighterEmerald = 0xFF0CB882.toInt()
        val cobalt = 0xFF4EA8DE.toInt()
        val crimson = 0xFF93000A.toInt()

        val distSame = OutfitColorPalette.cieLabDistance(deepEmerald, deepEmerald)
        val distNear = OutfitColorPalette.cieLabDistance(deepEmerald, slightlyLighterEmerald)
        val distMedium = OutfitColorPalette.cieLabDistance(deepEmerald, cobalt)
        val distFar = OutfitColorPalette.cieLabDistance(deepEmerald, crimson)

        assertEquals(0.0, distSame, 0.001)
        assertTrue("Near emerald ($distNear) < cobalt ($distMedium)", distNear < distMedium)
        assertTrue("Cobalt ($distMedium) < crimson ($distFar)", distMedium < distFar)
        assertEquals(100, OutfitColorPalette.matchPercentageForDistance(0.0))
        assertTrue(OutfitColorPalette.matchPercentageForDistance(distNear) > 85)
        assertTrue(OutfitColorPalette.matchPercentageForDistance(distFar) < 40)
    }

    @Test
    fun hexCodecRoundTripsAndDeduplicatesNormalizedColors() {
        val encoded = OutfitColorPalette.encodeHexList(
            listOf(
                0xFF00A572.toInt(),
                0x8000A572.toInt(), // same RGB with different alpha -> deduplicated
                0xFF93000A.toInt(),
                0xFF4EA8DE.toInt(),
            ),
        )
        assertEquals("00A572,93000A,4EA8DE", encoded)

        val decoded = OutfitColorPalette.decodeHexList(encoded)
        assertEquals(
            listOf(0xFF00A572.toInt(), 0xFF93000A.toInt(), 0xFF4EA8DE.toInt()),
            decoded,
        )
        assertTrue(OutfitColorPalette.decodeHexList("invalid,zzz").isEmpty())
    }
}
