package app.linkpoint.core.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PbrMaterialSynthesizerTest {

    private fun gradientRgba(size: Int): ByteArray {
        val rgba = ByteArray(size * size * 4)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = (y * size + x) * 4
                val r = ((x * 255) / (size - 1)).coerceIn(0, 255)
                val g = ((y * 255) / (size - 1)).coerceIn(0, 255)
                val b = (((x + y) * 127) / (size - 1)).coerceIn(0, 255)
                rgba[idx] = r.toByte()
                rgba[idx + 1] = g.toByte()
                rgba[idx + 2] = b.toByte()
                rgba[idx + 3] = 255.toByte()
            }
        }
        return rgba
    }

    private fun flatRgba(size: Int, r: Int, g: Int, b: Int): ByteArray {
        val rgba = ByteArray(size * size * 4)
        for (i in 0 until size * size) {
            val idx = i * 4
            rgba[idx] = r.toByte()
            rgba[idx + 1] = g.toByte()
            rgba[idx + 2] = b.toByte()
            rgba[idx + 3] = 255.toByte()
        }
        return rgba
    }

    private fun averageSeamEdgeDelta(rgba: ByteArray, size: Int): Double {
        var total = 0.0
        var count = 0
        // Horizontal wrap seam between x = size - 1 and x = 0
        for (y in 0 until size) {
            val left = (y * size + 0) * 4
            val right = (y * size + (size - 1)) * 4
            for (c in 0..2) {
                total += abs((rgba[left + c].toInt() and 0xFF) - (rgba[right + c].toInt() and 0xFF))
                count++
            }
        }
        // Vertical wrap seam between y = size - 1 and y = 0
        for (x in 0 until size) {
            val bottom = (0 * size + x) * 4
            val top = ((size - 1) * size + x) * 4
            for (c in 0..2) {
                total += abs((rgba[bottom + c].toInt() and 0xFF) - (rgba[top + c].toInt() and 0xFF))
                count++
            }
        }
        return total / count
    }

    @Test
    fun `seamless blend dramatically reduces wrap-around seam discontinuity`() {
        val size = 64
        val raw = gradientRgba(size)
        val rawSeamDelta = averageSeamEdgeDelta(raw, size)

        val unblended = PbrMaterialSynthesizer.synthesize(
            rgbaBottomUp = raw,
            size = size,
            params = PbrSynthesisParams(seamBlendWidth = 0f),
        )
        val blended = PbrMaterialSynthesizer.synthesize(
            rgbaBottomUp = raw,
            size = size,
            params = PbrSynthesisParams(seamBlendWidth = 0.25f),
        )

        val unblendedDelta = averageSeamEdgeDelta(unblended.baseColorRgbaBottomUp, size)
        val blendedDelta = averageSeamEdgeDelta(blended.baseColorRgbaBottomUp, size)

        assertEquals(rawSeamDelta, unblendedDelta, 0.01)
        assertTrue(
            "Expected seamless blend ($blendedDelta) to be much smaller than raw seam ($rawSeamDelta)",
            blendedDelta < rawSeamDelta * 0.25,
        )
    }

    @Test
    fun `flat diffuse produces neutral tangent-space normal and expected ORM channels`() {
        val size = 32
        val flat = flatRgba(size, 140, 140, 140)
        val maps = PbrMaterialSynthesizer.synthesize(
            rgbaBottomUp = flat,
            size = size,
            params = PbrSynthesisParams(
                seamBlendWidth = 0.2f,
                normalStrength = 2.0f,
                invertNormalY = false,
                roughnessBias = 0.7f,
                metallicFactor = 0.4f,
            ),
        )

        assertEquals(size * size * 4, maps.baseColorRgbaBottomUp.size)
        assertEquals(size * size * 4, maps.normalRgbaBottomUp.size)
        assertEquals(size * size * 4, maps.ormRgbaBottomUp.size)

        val centerIdx = ((size / 2) * size + (size / 2)) * 4
        // Neutral normal (0, 0, 1) -> (128, 128, 255, 255)
        assertEquals(128, maps.normalRgbaBottomUp[centerIdx].toInt() and 0xFF)
        assertEquals(128, maps.normalRgbaBottomUp[centerIdx + 1].toInt() and 0xFF)
        assertEquals(255, maps.normalRgbaBottomUp[centerIdx + 2].toInt() and 0xFF)
        assertEquals(255, maps.normalRgbaBottomUp[centerIdx + 3].toInt() and 0xFF)

        // ORM: R=AO (0.8 + 0.2 * luma = ~232 for flat mid-gray 140), G=Roughness (~179), B=Metallic (~102), A=255
        val ao = maps.ormRgbaBottomUp[centerIdx].toInt() and 0xFF
        val roughness = maps.ormRgbaBottomUp[centerIdx + 1].toInt() and 0xFF
        val metallic = maps.ormRgbaBottomUp[centerIdx + 2].toInt() and 0xFF
        val alpha = maps.ormRgbaBottomUp[centerIdx + 3].toInt() and 0xFF
        assertTrue("Expected high AO (~232) on flat surface, got $ao", ao in 225..240)
        assertTrue("Expected roughness near 179, got $roughness", abs(roughness - 179) <= 4)
        assertTrue("Expected metallic near 102, got $metallic", abs(metallic - 102) <= 2)
        assertEquals(255, alpha)
    }

    @Test
    fun `invertNormalY flips tangent-space normal green channel around 128`() {
        val size = 32
        // Vertical luminance ramp so dY is non-zero while dX is zero
        val ramp = ByteArray(size * size * 4)
        for (y in 0 until size) {
            val luma = ((y * 255) / (size - 1)).coerceIn(0, 255)
            for (x in 0 until size) {
                val idx = (y * size + x) * 4
                ramp[idx] = luma.toByte()
                ramp[idx + 1] = luma.toByte()
                ramp[idx + 2] = luma.toByte()
                ramp[idx + 3] = 255.toByte()
            }
        }

        val normalOpenGl = PbrMaterialSynthesizer.synthesize(
            rgbaBottomUp = ramp,
            size = size,
            params = PbrSynthesisParams(seamBlendWidth = 0f, normalStrength = 3.0f, invertNormalY = false),
        )
        val normalDirectX = PbrMaterialSynthesizer.synthesize(
            rgbaBottomUp = ramp,
            size = size,
            params = PbrSynthesisParams(seamBlendWidth = 0f, normalStrength = 3.0f, invertNormalY = true),
        )

        val idx = ((size / 2) * size + (size / 2)) * 4
        val gOpenGl = normalOpenGl.normalRgbaBottomUp[idx + 1].toInt() and 0xFF
        val gDirectX = normalDirectX.normalRgbaBottomUp[idx + 1].toInt() and 0xFF
        assertTrue("Expected non-neutral Y slope in normal map, got $gOpenGl", gOpenGl != 128)
        assertTrue(
            "Expected inverted normal Y ($gDirectX) to mirror OpenGL Y ($gOpenGl) around 128",
            abs((gOpenGl - 128) + (gDirectX - 128)) <= 2,
        )
    }

    @Test
    fun `roughness bias and metallic factor clamp cleanly and modulate ORM output`() {
        val size = 16
        val flat = flatRgba(size, 128, 128, 128)
        val clamped = PbrSynthesisParams(
            seamBlendWidth = 9.0f,
            normalStrength = -2.0f,
            roughnessBias = 1.5f,
            metallicFactor = -0.5f,
        ).clamped()
        assertEquals(PbrSynthesisParams.MAX_SEAM_BLEND_WIDTH, clamped.seamBlendWidth, 0.0001f)
        assertEquals(0f, clamped.normalStrength, 0.0001f)
        assertEquals(1f, clamped.roughnessBias, 0.0001f)
        assertEquals(0f, clamped.metallicFactor, 0.0001f)

        val maps = PbrMaterialSynthesizer.synthesize(size = size, rgbaBottomUp = flat, params = clamped)
        val idx = 0
        assertEquals(255, maps.ormRgbaBottomUp[idx + 1].toInt() and 0xFF)
        assertEquals(0, maps.ormRgbaBottomUp[idx + 2].toInt() and 0xFF)
    }

    @Test
    fun `reuseInputBuffer overwrites input in place and produces bit-exact maps`() {
        val size = 64
        val params = PbrSynthesisParams(
            seamBlendWidth = 0.25f,
            normalStrength = 2.5f,
            invertNormalY = true,
            roughnessBias = 0.6f,
            metallicFactor = 0.2f,
        )
        val sourceCopy = gradientRgba(size)
        val ownedBuffer = sourceCopy.copyOf()

        val reference = PbrMaterialSynthesizer.synthesize(
            size = size,
            rgbaBottomUp = sourceCopy,
            params = params,
            reuseInputBuffer = false,
        )
        val reused = PbrMaterialSynthesizer.synthesize(
            size = size,
            rgbaBottomUp = ownedBuffer,
            params = params,
            reuseInputBuffer = true,
        )

        assertSame(
            "Expected reuseInputBuffer=true to reuse owned input array as baseColorRgbaBottomUp",
            ownedBuffer,
            reused.baseColorRgbaBottomUp,
        )
        assertArrayEquals(reference.baseColorRgbaBottomUp, reused.baseColorRgbaBottomUp)
        assertArrayEquals(reference.normalRgbaBottomUp, reused.normalRgbaBottomUp)
        assertArrayEquals(reference.ormRgbaBottomUp, reused.ormRgbaBottomUp)

        val unblendedOwned = gradientRgba(size)
        val unblended = PbrMaterialSynthesizer.synthesize(
            size = size,
            rgbaBottomUp = unblendedOwned,
            params = params.copy(seamBlendWidth = 0f),
            reuseInputBuffer = true,
        )
        assertSame(unblendedOwned, unblended.baseColorRgbaBottomUp)
    }
}
