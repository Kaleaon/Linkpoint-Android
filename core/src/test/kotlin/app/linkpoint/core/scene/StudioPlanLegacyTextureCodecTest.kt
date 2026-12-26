package app.linkpoint.core.scene

import app.linkpoint.core.image.MinimalRgbaPngCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.io.encoding.Base64

class StudioPlanLegacyTextureCodecTest {
    private val textureId = UUID.fromString("00000000-0000-4000-8000-000000000101")

    private fun legacyPlan(encoded: String): String = """{"version":1,"name":"Texture plan","prims":[],"localTextures":[{"localTextureId":"$textureId","name":"Pixel","imageBytesBase64":"$encoded"}]}"""

    private fun pngWithPaddedEncoding(): ByteArray = (1..5).asSequence().map { width ->
        MinimalRgbaPngCodec.encodePng(ByteArray(width * 4) { 64 }, width, 1)
    }.first { it.size % 3 != 0 }

    @Test
    fun legacyPaddedTextureStillRoundTripsThroughProjectImport() {
        val png = pngWithPaddedEncoding()
        val padded = Base64.Default.encode(png)
        assertTrue(padded.endsWith("="))
        val json = legacyPlan(padded)
        val texture = StudioPlanCodec.parse(json).localTextures.single()
        assertEquals(textureId, texture.localTextureId)
        assertEquals("Pixel", texture.name)
        assertArrayEquals(png, texture.imageBytes)
        val project = StudioPlanCodec.readProject(json.byteInputStream())
        assertArrayEquals(png, requireNotNull(project.assets[textureId]).bytes)
    }

    @Test
    fun legacyUnpaddedTextureStillRoundTripsThroughProjectImport() {
        val png = pngWithPaddedEncoding()
        val padded = Base64.Default.encode(png)
        val unpadded = padded.trimEnd('=')
        assertTrue(unpadded.length < padded.length)
        val json = legacyPlan(unpadded)
        val texture = StudioPlanCodec.parse(json).localTextures.single()
        assertEquals(textureId, texture.localTextureId)
        assertArrayEquals(png, texture.imageBytes)
        val project = StudioPlanCodec.readProject(json.byteInputStream())
        assertArrayEquals(png, requireNotNull(project.assets[textureId]).bytes)
    }

    @Test
    fun legacyEmptyTextureRemainsEmpty() {
        assertArrayEquals(ByteArray(0), StudioPlanCodec.parse(legacyPlan("")).localTextures.single().imageBytes)
    }
}
