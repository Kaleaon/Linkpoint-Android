package app.linkpoint.core

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.ShapeXmlCodec
import app.linkpoint.core.scene.ShapeXmlImportError
import app.linkpoint.core.scene.ShapeXmlImportResult
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.roundToInt

class ShapeXmlCodecTest {

    @Test
    fun exportAndImportRoundTripPreservesAll83ShapeParamsWithoutDrift() {
        val original = VisualParams.defaultParams()
        for ((index, spec) in VisualParams.EDITABLE_SLIDERS.withIndex()) {
            // Deterministic varied byte values across the full 0..255 range.
            val targetByte = ((index * 17 + 23) % 256)
            original[spec.paramIndex] = targetByte.toByte()
        }

        val xml = ShapeXmlCodec.exportXml(original, archetypeName = "Lelutka \"Evo\" & Test")
        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\""))
        assertTrue(xml.contains("<linden_genepool version=\"1.0\">"))
        assertTrue(xml.contains("<archetype name=\"Lelutka &quot;Evo&quot; &amp; Test\">"))

        val result = ShapeXmlCodec.importXml(xml)
        assertTrue("Expected Success, got $result", result is ShapeXmlImportResult.Success)
        val success = result as ShapeXmlImportResult.Success
        assertEquals("Lelutka \"Evo\" & Test", success.archetypeName)
        assertEquals(83, success.parameters.size)
        assertEquals(0, success.skippedNonShapeCount)
        assertTrue(success.clampedParamIds.isEmpty())

        // Re-apply imported floats back onto a fresh visualParams array and verify zero byte drift.
        var reconstructed = VisualParams.defaultParams()
        for ((paramId, value) in success.parameters) {
            val spec = VisualParams.sliderFor(WearableType.SHAPE, paramId)!!
            val normalized = VisualParams.wearableFloatToNormalized(spec, value)
            reconstructed = VisualParams.writeSlider(reconstructed, spec, normalized)
        }

        for (spec in VisualParams.EDITABLE_SLIDERS) {
            assertEquals(
                "Byte drift for slider ${spec.label} (id=${spec.id})",
                original[spec.paramIndex].toInt() and 0xFF,
                reconstructed[spec.paramIndex].toInt() and 0xFF,
            )
        }
    }

    @Test
    fun exportUsesUsLocaleDecimalSeparatorsUnderCommaDecimalDefaultLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val params = VisualParams.defaultParams().also {
                it[VisualParams.IDX_HEIGHT] = 180.toByte()
            }
            val xml = ShapeXmlCodec.exportXml(params, archetypeName = "French Locale Test")
            assertFalse("XML float values must not contain comma decimals", xml.contains("value=\"0,"))
            assertTrue("XML must contain dot decimals", xml.contains("value=\"0."))
            val parsed = ShapeXmlCodec.importXml(xml)
            assertTrue(parsed is ShapeXmlImportResult.Success)
            assertEquals(83, (parsed as ShapeXmlImportResult.Success).parameters.size)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun importClampsOutOfRangeWeightsAndIgnoresUnknownOrNonShapeParams() {
        val heightSpec = VisualParams.sliderFor(WearableType.SHAPE, 33)!!
        val hoverSpec = VisualParams.sliderFor(WearableType.SHAPE, VisualParams.PARAM_ID_HOVER)!!
        val xml = """
            <?xml version="1.0" encoding="US-ASCII" standalone="yes"?>
            <linden_genepool version="1.0">
              <archetype name="Firestorm Export">
                <param id="33" name="Height" value="99.5" wearable="shape" group="0"/>
                <param id="11001" name="Hover" value="-15.0" wearable="shape" group="0"/>
                <param id="682" name="Head Size" value="0.5" wearable="shape" group="0"/>
                <param id="110" name="Skin Color" value="0.4" wearable="skin" group="0"/>
                <param id="999999" name="Unknown Param" value="0.5"/>
                <param id="bad" value="0.5"/>
                <param id="34" value="NaN"/>
              </archetype>
            </linden_genepool>
        """.trimIndent()

        val result = ShapeXmlCodec.importXml(xml)
        assertTrue("Expected Success, got $result", result is ShapeXmlImportResult.Success)
        val success = result as ShapeXmlImportResult.Success
        assertEquals(3, success.parameters.size)
        assertEquals(heightSpec.valueMax, success.parameters.getValue(33), 1e-6f)
        assertEquals(hoverSpec.valueMin, success.parameters.getValue(VisualParams.PARAM_ID_HOVER), 1e-6f)
        assertEquals(setOf(33, VisualParams.PARAM_ID_HOVER), success.clampedParamIds)
        assertEquals(4, success.skippedNonShapeCount)
    }

    @Test
    fun importAcceptsStandaloneArchetypeRootAndUtf8Bom() {
        val xml = "\uFEFF<archetype name=\"Standalone\"><param id=\"33\" value=\"0.5\"/></archetype>"
        val result = ShapeXmlCodec.importXml(xml.toByteArray(Charsets.UTF_8))
        assertTrue("Expected Success, got $result", result is ShapeXmlImportResult.Success)
        val success = result as ShapeXmlImportResult.Success
        assertEquals("Standalone", success.archetypeName)
        assertEquals(1, success.parameters.size)
        assertEquals(0.5f, success.parameters.getValue(33), 1e-6f)
    }

    @Test
    fun importRejectsMalformedEmptyOversizedAndXxeDocuments() {
        val empty = ShapeXmlCodec.importXml("   ")
        assertEquals(ShapeXmlImportError.EMPTY_INPUT, (empty as ShapeXmlImportResult.Failure).error)

        val oversized = ShapeXmlCodec.importXml(ByteArray(ShapeXmlCodec.MAX_IMPORT_BYTES + 1) { ' '.code.toByte() })
        assertEquals(ShapeXmlImportError.TOO_LARGE, (oversized as ShapeXmlImportResult.Failure).error)

        val malformed = ShapeXmlCodec.importXml("<linden_genepool><archetype><param id=\"33\"")
        assertEquals(ShapeXmlImportError.MALFORMED_XML, (malformed as ShapeXmlImportResult.Failure).error)

        val xxe = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <linden_genepool version="1.0"><archetype name="&xxe;"><param id="33" value="0.5"/></archetype></linden_genepool>
        """.trimIndent()
        val xxeResult = ShapeXmlCodec.importXml(xxe)
        assertEquals(ShapeXmlImportError.MALFORMED_XML, (xxeResult as ShapeXmlImportResult.Failure).error)

        val wrongVersion = ShapeXmlCodec.importXml(
            "<linden_genepool version=\"2.0\"><archetype><param id=\"33\" value=\"0.5\"/></archetype></linden_genepool>",
        )
        assertEquals(ShapeXmlImportError.UNSUPPORTED_VERSION, (wrongVersion as ShapeXmlImportResult.Failure).error)

        val wrongRoot = ShapeXmlCodec.importXml("<llsd><map/></llsd>")
        assertEquals(ShapeXmlImportError.INVALID_SCHEMA, (wrongRoot as ShapeXmlImportResult.Failure).error)

        val noArchetype = ShapeXmlCodec.importXml("<linden_genepool version=\"1.0\"></linden_genepool>")
        assertEquals(ShapeXmlImportError.INVALID_SCHEMA, (noArchetype as ShapeXmlImportResult.Failure).error)

        val emptyParams = ShapeXmlCodec.importXml(
            "<linden_genepool version=\"1.0\"><archetype><param id=\"110\" value=\"0.4\"/></archetype></linden_genepool>",
        )
        assertEquals(ShapeXmlImportError.EMPTY_PARAMS, (emptyParams as ShapeXmlImportResult.Failure).error)
    }

    @Test
    fun exportHandlesShortVisualParamsByPaddingWithDefaults() {
        val xml = ShapeXmlCodec.exportXml(ByteArray(0))
        val parsed = ShapeXmlCodec.importXml(xml) as ShapeXmlImportResult.Success
        assertEquals(83, parsed.parameters.size)
        val heightSpec = VisualParams.sliderFor(WearableType.SHAPE, 33)!!
        val expectedByte = (VisualParams.defaultParams()[heightSpec.paramIndex].toInt() and 0xFF)
        val actualByte = (VisualParams.wearableFloatToNormalized(heightSpec, parsed.parameters.getValue(33)) * 255f).roundToInt()
        assertEquals(expectedByte, actualByte)
    }
}
