package app.linkpoint.core.scene

import app.linkpoint.core.model.WearableType
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Permissions block inside an `LLWearable` version 22 asset (`LLPermissions::exportLegacyStream`).
 */
data class WearablePermissions(
    val version: Int = 0,
    val baseMask: Long = 0x7FFFFFFFL,
    val ownerMask: Long = 0x7FFFFFFFL,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val nextOwnerMask: Long = 0x00082000L,
    val creatorId: UUID = NULL_UUID,
    val ownerId: UUID = NULL_UUID,
    val lastOwnerId: UUID = NULL_UUID,
    val groupId: UUID = NULL_UUID,
) {
    companion object {
        val NULL_UUID: UUID = UUID(0L, 0L)
    }
}

/**
 * Sale info block inside an `LLWearable` version 22 asset (`LLSaleInfo::exportLegacyStream`).
 */
data class WearableSaleInfo(
    val version: Int = 0,
    val saleType: String = "not",
    val salePrice: Int = 10,
)

/**
 * Lossless Second Life / OpenSim `LLWearable` version 22 asset model, parser, and serializer.
 *
 * Preserves header fields, permissions, sale info, wearable type code, all parameter IDs
 * (including unrecognized desktop-authored visual params), and all texture entry indices/UUIDs
 * in deterministic insertion order across parse -> edit -> serialize round trips.
 */
data class LLWearable(
    val version: Int = FORMAT_VERSION,
    val name: String = "",
    val description: String = "",
    val permissions: WearablePermissions = WearablePermissions(),
    val saleInfo: WearableSaleInfo = WearableSaleInfo(),
    val typeCode: Int = WearableType.SHAPE.code,
    val parameters: Map<Int, Float> = emptyMap(),
    val textures: Map<Int, UUID> = emptyMap(),
) {
    /** Resolved [WearableType] for [typeCode], or null for unrecognized future wearable codes. */
    val wearableType: WearableType?
        get() = WearableType.fromCode(typeCode)

    /** Return a copy with [paramId] set to [value], preserving all other parameters and order. */
    fun withParameter(paramId: Int, value: Float): LLWearable {
        val next = LinkedHashMap(parameters)
        next[paramId] = value
        return copy(parameters = next)
    }

    /** Return a copy with [teIndex] set to [textureId], preserving all other texture entries and order. */
    fun withTexture(teIndex: Int, textureId: UUID): LLWearable {
        val next = LinkedHashMap(textures)
        next[teIndex] = textureId
        return copy(textures = next)
    }

    /** Read the normalized `0f..1f` slider value for [spec] from [parameters], falling back to [ShapeSliderSpec.defaultNormalized]. */
    fun readSliderNormalized(spec: ShapeSliderSpec): Float {
        val raw = parameters[spec.id] ?: return spec.defaultNormalized
        val span = spec.maxValue - spec.minValue
        if (span <= 0f) return spec.defaultNormalized
        return ((raw - spec.minValue) / span).coerceIn(0f, 1f)
    }

    /** Return a copy with [spec] updated from a normalized `0f..1f` slider value. */
    fun withSliderNormalized(spec: ShapeSliderSpec, normalized: Float): LLWearable {
        val clamped = normalized.coerceIn(0f, 1f)
        val raw = spec.minValue + clamped * (spec.maxValue - spec.minValue)
        return withParameter(spec.id, raw)
    }

    /**
     * Apply all known slider parameters from this wearable onto a 218-byte `AvatarAppearance.visualParams`
     * array for live local preview and `AgentSetAppearance` sync.
     */
    fun applyToVisualParams(base: ByteArray): ByteArray {
        val out = if (base.size >= VisualParams.STANDARD_PARAM_COUNT) {
            base.copyOf()
        } else {
            VisualParams.defaultParams().also { dst ->
                base.copyInto(dst, endIndex = minOf(base.size, dst.size))
            }
        }
        for ((paramId, rawValue) in parameters) {
            val spec = VisualParams.SLIDER_BY_ID[paramId] ?: continue
            val span = spec.maxValue - spec.minValue
            val normalized = if (span > 0f) ((rawValue - spec.minValue) / span).coerceIn(0f, 1f) else spec.defaultNormalized
            if (spec.paramIndex in out.indices) {
                out[spec.paramIndex] = (normalized * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    /** Serialize to canonical `LLWearable version 22` text format (`LLWearable::exportStream`). */
    fun serialize(): String = buildString {
        append("LLWearable version ").append(version).append('\n')
        append(sanitizeSingleLine(name)).append('\n')
        append(sanitizeSingleLine(description)).append('\n')
        append('\n')
        append("\tpermissions ").append(permissions.version).append('\n')
        append("\t{\n")
        append("\t\tbase_mask\t").append(formatMask(permissions.baseMask)).append('\n')
        append("\t\towner_mask\t").append(formatMask(permissions.ownerMask)).append('\n')
        append("\t\tgroup_mask\t").append(formatMask(permissions.groupMask)).append('\n')
        append("\t\teveryone_mask\t").append(formatMask(permissions.everyoneMask)).append('\n')
        append("\t\tnext_owner_mask\t").append(formatMask(permissions.nextOwnerMask)).append('\n')
        append("\t\tcreator_id\t").append(permissions.creatorId).append('\n')
        append("\t\towner_id\t").append(permissions.ownerId).append('\n')
        append("\t\tlast_owner_id\t").append(permissions.lastOwnerId).append('\n')
        append("\t\tgroup_id\t").append(permissions.groupId).append('\n')
        append("\t}\n")
        append("\tsale_info\t").append(saleInfo.version).append('\n')
        append("\t{\n")
        append("\t\tsale_type\t").append(saleInfo.saleType.ifBlank { "not" }).append('\n')
        append("\t\tsale_price\t").append(saleInfo.salePrice).append('\n')
        append("\t}\n")
        append("type ").append(typeCode).append('\n')
        append("parameters ").append(parameters.size).append('\n')
        for ((paramId, value) in parameters) {
            append(paramId).append(' ').append(formatParamFloat(value)).append('\n')
        }
        append("textures ").append(textures.size).append('\n')
        for ((teIndex, textureId) in textures) {
            append(teIndex).append(' ').append(textureId).append('\n')
        }
    }

    /** Serialize to UTF-8 bytes suitable for `UpdateWearableAgentInventory` / `NewFileAgentInventory` upload. */
    fun serializeBytes(): ByteArray = serialize().toByteArray(Charsets.UTF_8)

    companion object {
        const val FORMAT_VERSION = 22
        private const val HEADER_PREFIX = "LLWearable version "

        /** Build a default wearable populated with curated default sliders for [wearableType]. */
        fun createDefault(
            wearableType: WearableType,
            name: String = "New ${wearableType.label}",
            description: String = "",
            creatorId: UUID = WearablePermissions.NULL_UUID,
            ownerId: UUID = WearablePermissions.NULL_UUID,
            seedVisualParams: ByteArray? = null,
        ): LLWearable {
            val params = LinkedHashMap<Int, Float>()
            for (spec in VisualParams.slidersFor(wearableType)) {
                val normalized = if (seedVisualParams != null && seedVisualParams.isNotEmpty()) {
                    VisualParams.readSlider(seedVisualParams, spec)
                } else {
                    spec.defaultNormalized
                }
                params[spec.id] = spec.minValue + normalized * (spec.maxValue - spec.minValue)
            }
            return LLWearable(
                version = FORMAT_VERSION,
                name = name,
                description = description,
                permissions = WearablePermissions(
                    creatorId = creatorId,
                    ownerId = ownerId,
                    lastOwnerId = ownerId,
                ),
                saleInfo = WearableSaleInfo(),
                typeCode = wearableType.code,
                parameters = params,
                textures = emptyMap(),
            )
        }

        /** Parse an `LLWearable` asset from raw UTF-8/ASCII bytes (stripping optional UTF-8 BOM or trailing NUL). */
        fun parse(bytes: ByteArray): LLWearable {
            if (bytes.isEmpty()) {
                throw IllegalArgumentException("Wearable asset payload is empty.")
            }
            var start = 0
            if (bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()
            ) {
                start = 3
            }
            var end = bytes.size
            while (end > start && bytes[end - 1] == 0.toByte()) {
                end--
            }
            return parse(String(bytes, start, end - start, Charsets.UTF_8))
        }

        /** Parse an `LLWearable` version 18..22 asset text. */
        fun parse(text: String): LLWearable {
            val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            var idx = 0
            while (idx < lines.size && lines[idx].isBlank()) idx++
            if (idx >= lines.size) {
                throw IllegalArgumentException("Wearable asset is blank.")
            }
            val headerLine = lines[idx].trim()
            if (!headerLine.startsWith(HEADER_PREFIX)) {
                throw IllegalArgumentException("Invalid LLWearable header: '$headerLine'")
            }
            val version = headerLine.removePrefix(HEADER_PREFIX).trim().toIntOrNull()
                ?: throw IllegalArgumentException("Invalid LLWearable version in header: '$headerLine'")
            idx++

            val name = if (idx < lines.size && !lines[idx].trim().startsWith("permissions")) {
                lines[idx++].trimEnd()
            } else {
                ""
            }

            // Optional description line before the blank separator / `permissions` block.
            val description = if (idx < lines.size && !lines[idx].trim().startsWith("permissions")) {
                val candidate = lines[idx].trimEnd()
                idx++
                candidate
            } else {
                ""
            }

            var permissions = WearablePermissions()
            var saleInfo = WearableSaleInfo()
            var typeCode = WearableType.SHAPE.code
            val parameters = LinkedHashMap<Int, Float>()
            val textures = LinkedHashMap<Int, UUID>()

            while (idx < lines.size) {
                val trimmed = lines[idx].trim()
                idx++
                if (trimmed.isEmpty()) continue

                when {
                    trimmed.startsWith("permissions") -> {
                        val permVer = trimmed.substringAfter("permissions").trim().toIntOrNull() ?: 0
                        val (block, nextIdx) = readBracedBlock(lines, idx)
                        idx = nextIdx
                        permissions = parsePermissions(permVer, block)
                    }
                    trimmed.startsWith("sale_info") -> {
                        val saleVer = trimmed.substringAfter("sale_info").trim().toIntOrNull() ?: 0
                        val (block, nextIdx) = readBracedBlock(lines, idx)
                        idx = nextIdx
                        saleInfo = parseSaleInfo(saleVer, block)
                    }
                    trimmed.startsWith("type ") || trimmed.startsWith("type\t") -> {
                        typeCode = trimmed.substringAfter("type").trim().toIntOrNull()
                            ?: throw IllegalArgumentException("Invalid LLWearable type line: '$trimmed'")
                    }
                    trimmed.startsWith("parameters") -> {
                        val declaredCount = trimmed.substringAfter("parameters").trim().toIntOrNull() ?: 0
                        var read = 0
                        while (idx < lines.size && read < declaredCount) {
                            val paramLine = lines[idx].trim()
                            if (paramLine.isEmpty()) {
                                idx++
                                continue
                            }
                            if (paramLine.startsWith("textures")) break
                            val tokens = paramLine.split(WHITESPACE_REGEX)
                            if (tokens.size >= 2) {
                                val paramId = tokens[0].toIntOrNull()
                                val value = tokens[1].toFloatOrNull()
                                if (paramId != null && value != null && value.isFinite()) {
                                    parameters[paramId] = value
                                }
                            }
                            idx++
                            read++
                        }
                    }
                    trimmed.startsWith("textures") -> {
                        val declaredCount = trimmed.substringAfter("textures").trim().toIntOrNull() ?: 0
                        var read = 0
                        while (idx < lines.size && read < declaredCount) {
                            val texLine = lines[idx].trim()
                            if (texLine.isEmpty()) {
                                idx++
                                continue
                            }
                            val tokens = texLine.split(WHITESPACE_REGEX)
                            if (tokens.size >= 2) {
                                val teIndex = tokens[0].toIntOrNull()
                                val uuid = runCatching { UUID.fromString(tokens[1]) }.getOrNull()
                                if (teIndex != null && uuid != null) {
                                    textures[teIndex] = uuid
                                }
                            }
                            idx++
                            read++
                        }
                    }
                }
            }

            return LLWearable(
                version = version,
                name = name,
                description = description,
                permissions = permissions,
                saleInfo = saleInfo,
                typeCode = typeCode,
                parameters = parameters,
                textures = textures,
            )
        }

        private val WHITESPACE_REGEX = Regex("\\s+")

        private fun readBracedBlock(lines: List<String>, startIdx: Int): Pair<List<String>, Int> {
            var idx = startIdx
            while (idx < lines.size && lines[idx].trim().isEmpty()) idx++
            if (idx < lines.size && lines[idx].trim() == "{") {
                idx++
            }
            val content = ArrayList<String>()
            while (idx < lines.size) {
                val t = lines[idx].trim()
                idx++
                if (t == "}") break
                if (t.isNotEmpty()) content += t
            }
            return content to idx
        }

        private fun parsePermissions(version: Int, blockLines: List<String>): WearablePermissions {
            var baseMask = 0x7FFFFFFFL
            var ownerMask = 0x7FFFFFFFL
            var groupMask = 0L
            var everyoneMask = 0L
            var nextOwnerMask = 0x00082000L
            var creatorId = WearablePermissions.NULL_UUID
            var ownerId = WearablePermissions.NULL_UUID
            var lastOwnerId = WearablePermissions.NULL_UUID
            var groupId = WearablePermissions.NULL_UUID

            for (line in blockLines) {
                val tokens = line.split(WHITESPACE_REGEX, limit = 2)
                if (tokens.size < 2) continue
                val key = tokens[0]
                val rawVal = tokens[1].trim()
                when (key) {
                    "base_mask" -> rawVal.toLongOrNull(16)?.let { baseMask = it and 0xFFFFFFFFL }
                    "owner_mask" -> rawVal.toLongOrNull(16)?.let { ownerMask = it and 0xFFFFFFFFL }
                    "group_mask" -> rawVal.toLongOrNull(16)?.let { groupMask = it and 0xFFFFFFFFL }
                    "everyone_mask" -> rawVal.toLongOrNull(16)?.let { everyoneMask = it and 0xFFFFFFFFL }
                    "next_owner_mask" -> rawVal.toLongOrNull(16)?.let { nextOwnerMask = it and 0xFFFFFFFFL }
                    "creator_id" -> runCatching { UUID.fromString(rawVal) }.getOrNull()?.let { creatorId = it }
                    "owner_id" -> runCatching { UUID.fromString(rawVal) }.getOrNull()?.let { ownerId = it }
                    "last_owner_id" -> runCatching { UUID.fromString(rawVal) }.getOrNull()?.let { lastOwnerId = it }
                    "group_id" -> runCatching { UUID.fromString(rawVal) }.getOrNull()?.let { groupId = it }
                }
            }
            return WearablePermissions(
                version = version,
                baseMask = baseMask,
                ownerMask = ownerMask,
                groupMask = groupMask,
                everyoneMask = everyoneMask,
                nextOwnerMask = nextOwnerMask,
                creatorId = creatorId,
                ownerId = ownerId,
                lastOwnerId = lastOwnerId,
                groupId = groupId,
            )
        }

        private fun parseSaleInfo(version: Int, blockLines: List<String>): WearableSaleInfo {
            var saleType = "not"
            var salePrice = 10
            for (line in blockLines) {
                val tokens = line.split(WHITESPACE_REGEX, limit = 2)
                if (tokens.size < 2) continue
                when (tokens[0]) {
                    "sale_type" -> saleType = tokens[1].trim()
                    "sale_price" -> tokens[1].trim().toIntOrNull()?.let { salePrice = it }
                }
            }
            return WearableSaleInfo(version = version, saleType = saleType, salePrice = salePrice)
        }

        private fun formatMask(mask: Long): String =
            String.format(Locale.US, "%08x", mask and 0xFFFFFFFFL)

        private fun formatParamFloat(value: Float): String {
            if (!value.isFinite() || value == 0f) return "0"
            if (abs(value) < 1e-6f) return value.toString()
            val formatted = String.format(Locale.US, "%.6f", value)
                .trimEnd('0')
                .trimEnd('.')
            return if (formatted == "-0" || formatted.isEmpty()) "0" else formatted
        }

        private fun sanitizeSingleLine(raw: String): String =
            raw.replace('\r', ' ').replace('\n', ' ')
    }
}
