package app.linkpoint.core.scene

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.util.XmlSupport
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Structured failure reason returned by [ShapeXmlCodec.importXml]. */
enum class ShapeXmlImportError {
    EMPTY_INPUT,
    TOO_LARGE,
    MALFORMED_XML,
    UNSUPPORTED_VERSION,
    INVALID_SCHEMA,
    EMPTY_PARAMS,
}

/** Outcome of parsing a Firestorm / Second Life `linden_genepool` XML shape document. */
sealed interface ShapeXmlImportResult {
    data class Success(
        val archetypeName: String?,
        val parameters: Map<Int, Float>,
        val skippedNonShapeCount: Int = 0,
        val clampedParamIds: Set<Int> = emptySet(),
    ) : ShapeXmlImportResult

    data class Failure(
        val error: ShapeXmlImportError,
        val message: String,
    ) : ShapeXmlImportResult
}

/**
 * Pure-Kotlin serializer and XXE-hardened parser for Firestorm / Second Life `linden_genepool`
 * version 1.0 XML shape files (`LLVOAvatar::dumpArchetypeXML` / `LLPanelEditWearable::importFromXML`).
 */
object ShapeXmlCodec {
    /** Strict byte cap for imported XML shape files (512 KiB). */
    const val MAX_IMPORT_BYTES: Int = 512 * 1024

    /** Supported `linden_genepool` XML schema version. */
    const val FORMAT_VERSION: String = "1.0"

    private const val ROOT_TAG = "linden_genepool"
    private const val ARCHETYPE_TAG = "archetype"
    private const val PARAM_TAG = "param"
    private const val DEFAULT_ARCHETYPE_NAME = "My Shape"

    private val SHAPE_SLIDER_BY_ID: Map<Int, ShapeSliderSpec> by lazy {
        VisualParams.EDITABLE_SLIDERS.associateBy { it.id }
    }

    /**
     * Serialize all 83 [WearableType.SHAPE] parameters from [visualParams] into a UTF-8
     * `<linden_genepool version="1.0"><archetype>` XML document matching Firestorm's
     * `LLVOAvatar::dumpArchetypeXML` format with US-locale decimal formatting.
     */
    fun exportXml(
        visualParams: ByteArray,
        archetypeName: String = DEFAULT_ARCHETYPE_NAME,
    ): String {
        val padded = padToStandardLength(visualParams)
        val extracted = VisualParams.extractWireParams(WearableType.SHAPE, padded)
        val cleanArchetypeName = sanitizeAttribute(archetypeName).ifEmpty { DEFAULT_ARCHETYPE_NAME }

        return buildString(8192) {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
            append('<').append(ROOT_TAG).append(" version=\"").append(FORMAT_VERSION).append("\">\n")
            append("  <").append(ARCHETYPE_TAG).append(" name=\"")
                .append(XmlSupport.escapeXml(cleanArchetypeName, escapeQuotes = true))
                .append("\">\n")

            for ((paramId, rawValue) in extracted) {
                val spec = SHAPE_SLIDER_BY_ID[paramId] ?: continue
                val clamped = rawValue.coerceIn(spec.valueMin, spec.valueMax)
                val normalized = VisualParams.wearableFloatToNormalized(spec, clamped)
                val u8 = (normalized * 255f).roundToInt().coerceIn(0, 255)
                append("    <").append(PARAM_TAG)
                    .append(" id=\"").append(paramId).append('"')
                    .append(" name=\"").append(XmlSupport.escapeXml(spec.label, escapeQuotes = true)).append('"')
                    .append(" value=\"").append(formatXmlFloat(clamped)).append('"')
                    .append(" u8=\"").append(u8).append('"')
                    .append(" type=\"f32\"")
                    .append(" wearable=\"shape\"")
                    .append(" group=\"0\"/>\n")
            }

            append("  </").append(ARCHETYPE_TAG).append(">\n")
            append("</").append(ROOT_TAG).append(">\n")
        }
    }

    /**
     * Parse a UTF-8 `<linden_genepool version="1.0">` or `<archetype>` XML string into a validated
     * map of `avatar_lad.xml` [WearableType.SHAPE] parameter IDs and clamped float weights.
     */
    fun importXml(xml: String): ShapeXmlImportResult {
        if (xml.isBlank()) {
            return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.EMPTY_INPUT,
                message = "Shape XML input is empty.",
            )
        }
        return importXml(xml.toByteArray(Charsets.UTF_8))
    }

    /**
     * Parse raw UTF-8 XML [bytes] into a validated map of [WearableType.SHAPE] parameters,
     * enforcing [MAX_IMPORT_BYTES] and XXE-hardened DOM parsing via [XmlSupport].
     */
    fun importXml(bytes: ByteArray): ShapeXmlImportResult {
        if (bytes.isEmpty()) {
            return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.EMPTY_INPUT,
                message = "Shape XML input is empty.",
            )
        }
        if (bytes.size > MAX_IMPORT_BYTES) {
            return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.TOO_LARGE,
                message = "Shape XML exceeds the $MAX_IMPORT_BYTES byte limit.",
            )
        }
        val cleanBytes = stripUtf8Bom(bytes)
        if (cleanBytes.all { it == ' '.code.toByte() || it == '\n'.code.toByte() || it == '\r'.code.toByte() || it == '\t'.code.toByte() }) {
            return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.EMPTY_INPUT,
                message = "Shape XML input is empty.",
            )
        }

        val doc = try {
            XmlSupport.parseDocument(cleanBytes)
        } catch (e: Exception) {
            return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.MALFORMED_XML,
                message = e.message?.takeIf { it.isNotBlank() } ?: "Malformed shape XML.",
            )
        }

        val root = doc.documentElement
            ?: return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.INVALID_SCHEMA,
                message = "Missing root XML element.",
            )

        val archetypeElement = when (root.tagName) {
            ROOT_TAG -> {
                val version = root.getAttribute("version").trim()
                if (version.isNotEmpty() && version != FORMAT_VERSION) {
                    return ShapeXmlImportResult.Failure(
                        error = ShapeXmlImportError.UNSUPPORTED_VERSION,
                        message = "Unsupported linden_genepool version: $version",
                    )
                }
                XmlSupport.firstChildByTag(root, ARCHETYPE_TAG)
                    ?: return ShapeXmlImportResult.Failure(
                        error = ShapeXmlImportError.INVALID_SCHEMA,
                        message = "Missing <archetype> element inside <linden_genepool>.",
                    )
            }

            ARCHETYPE_TAG -> root

            else -> return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.INVALID_SCHEMA,
                message = "Expected <linden_genepool> or <archetype> root element, found <${root.tagName}>.",
            )
        }

        val archetypeName = archetypeElement.getAttribute("name")
            .trim()
            .takeIf { it.isNotEmpty() }

        val parsedParams = LinkedHashMap<Int, Float>()
        val clampedIds = LinkedHashSet<Int>()
        var skippedNonShape = 0

        for (paramEl in XmlSupport.childElementsByTag(archetypeElement, PARAM_TAG)) {
            val paramId = paramEl.getAttribute("id").trim().toIntOrNull()
            val rawValue = paramEl.getAttribute("value").trim().toFloatOrNull()
            if (paramId == null || rawValue == null || !rawValue.isFinite()) {
                skippedNonShape++
                continue
            }

            val spec = SHAPE_SLIDER_BY_ID[paramId]
            val projected = VisualParams.projectWireParam(WearableType.SHAPE, paramId, rawValue)
            if (spec == null || projected == null) {
                skippedNonShape++
                continue
            }

            val clamped = rawValue.coerceIn(spec.valueMin, spec.valueMax)
            if (clamped != rawValue) {
                clampedIds.add(paramId)
            }
            parsedParams[paramId] = clamped
        }

        if (parsedParams.isEmpty()) {
            return ShapeXmlImportResult.Failure(
                error = ShapeXmlImportError.EMPTY_PARAMS,
                message = "No valid shape parameters were found in the XML file.",
            )
        }

        return ShapeXmlImportResult.Success(
            archetypeName = archetypeName,
            parameters = parsedParams,
            skippedNonShapeCount = skippedNonShape,
            clampedParamIds = clampedIds,
        )
    }

    private fun padToStandardLength(raw: ByteArray): ByteArray = if (raw.size >= VisualParams.STANDARD_PARAM_COUNT) {
        raw.copyOf()
    } else {
        VisualParams.defaultParams().also { padded ->
            if (raw.isNotEmpty()) {
                raw.copyInto(padded, endIndex = minOf(raw.size, padded.size))
            }
        }
    }

    private fun stripUtf8Bom(bytes: ByteArray): ByteArray = if (
        bytes.size >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte()
    ) {
        bytes.copyOfRange(3, bytes.size)
    } else {
        bytes
    }

    private fun sanitizeAttribute(raw: String): String = raw.replace('\r', ' ').replace('\n', ' ').trim()

    private fun formatXmlFloat(value: Float): String {
        if (!value.isFinite() || abs(value) < 1e-7f) return "0.000000"
        val formatted = String.format(Locale.US, "%.6f", value)
        return if (formatted == "-0.000000") "0.000000" else formatted
    }
}
