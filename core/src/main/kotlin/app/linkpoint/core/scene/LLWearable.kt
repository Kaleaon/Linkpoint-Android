package app.linkpoint.core.scene

import app.linkpoint.core.model.WearableType
import java.util.Locale
import java.util.UUID

/**
 * Second Life / OpenSim `LLWearable` permissions metadata block (`permissions 0 { ... }`).
 */
data class LLWearablePermissions(
    val baseMask: Long = PERM_ALL,
    val ownerMask: Long = PERM_ALL,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val nextOwnerMask: Long = PERM_DEFAULT_NEXT_OWNER,
    val creatorId: UUID = NULL_UUID,
    val ownerId: UUID = NULL_UUID,
    val lastOwnerId: UUID = NULL_UUID,
    val groupId: UUID = NULL_UUID,
) {
    /** True when the owner has modify rights (`PERM_MODIFY = 0x00004000`). */
    val isModifiable: Boolean
        get() = (ownerMask and PERM_MODIFY) != 0L && (baseMask and PERM_MODIFY) != 0L

    companion object {
        val NULL_UUID: UUID = UUID(0L, 0L)
        const val PERM_TRANSFER: Long = 0x00002000L
        const val PERM_MODIFY: Long = 0x00004000L
        const val PERM_COPY: Long = 0x00008000L
        const val PERM_MOVE: Long = 0x00080000L
        const val PERM_ALL: Long = 0x7FFFFFFFL
        const val PERM_DEFAULT_NEXT_OWNER: Long = 0x00082000L // MOVE | TRANSFER
    }
}

/**
 * Second Life / OpenSim `LLWearable` sale info block (`sale_info 0 { ... }`).
 */
data class LLWearableSaleInfo(
    val saleType: String = "not",
    val salePrice: Int = 10,
)

/**
 * Decoded `LLWearable` v22 asset payload (pure-JVM, supports all [WearableType] variants).
 */
data class LLWearableAsset(
    val version: Int = LLWearableCodec.FORMAT_VERSION,
    val name: String = "New Shape",
    val description: String = "",
    val wearableType: WearableType = WearableType.SHAPE,
    val permissions: LLWearablePermissions = LLWearablePermissions(),
    val saleInfo: LLWearableSaleInfo = LLWearableSaleInfo(),
    /** `avatar_lad.xml` parameter ID -> float value (insertion order preserved). */
    val parameters: Map<Int, Float> = emptyMap(),
    /** Texture entry index -> asset UUID (insertion order preserved). */
    val textures: Map<Int, UUID> = emptyMap(),
)

/**
 * Pure-JVM Second Life / OpenSim `LLWearable` v22 text parser and serializer
 * matching `LLWearable::importStream` / `LLWearable::exportStream` (`llwearable.cpp`).
 */
object LLWearableCodec {
    const val FORMAT_VERSION: Int = 22
    const val MIN_SUPPORTED_VERSION: Int = 16

    /** Parse an `LLWearable` UTF-8 byte payload into an [LLWearableAsset]. */
    fun parse(bytes: ByteArray): LLWearableAsset = parse(bytes.toString(Charsets.UTF_8))

    /** Parse an `LLWearable` text payload into an [LLWearableAsset]. */
    fun parse(text: String): LLWearableAsset {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var idx = 0
        while (idx < lines.size && lines[idx].isBlank()) idx++
        if (idx >= lines.size) {
            throw IllegalArgumentException("Empty LLWearable payload")
        }

        val header = lines[idx++].trim()
        if (!header.startsWith("LLWearable version ")) {
            throw IllegalArgumentException("Invalid LLWearable header: $header")
        }
        val version =
            header.removePrefix("LLWearable version ").trim().toIntOrNull()
                ?: throw IllegalArgumentException("Malformed LLWearable version: $header")
        if (version !in MIN_SUPPORTED_VERSION..FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported LLWearable version: $version")
        }

        val name = if (idx < lines.size) lines[idx++] else ""
        // Optional description line before `permissions 0` (v22 writes a line even when empty).
        val description =
            if (idx < lines.size && !lines[idx].trim().startsWith("permissions")) {
                lines[idx++]
            } else {
                ""
            }

        var baseMask = LLWearablePermissions.PERM_ALL
        var ownerMask = LLWearablePermissions.PERM_ALL
        var groupMask = 0L
        var everyoneMask = 0L
        var nextOwnerMask = LLWearablePermissions.PERM_DEFAULT_NEXT_OWNER
        var creatorId = LLWearablePermissions.NULL_UUID
        var ownerId = LLWearablePermissions.NULL_UUID
        var lastOwnerId = LLWearablePermissions.NULL_UUID
        var groupId = LLWearablePermissions.NULL_UUID

        var saleType = "not"
        var salePrice = 10
        var wearableType = WearableType.SHAPE
        val parameters = LinkedHashMap<Int, Float>()
        val textures = LinkedHashMap<Int, UUID>()

        while (idx < lines.size) {
            val trimmed = lines[idx++].trim()
            if (trimmed.isEmpty()) continue

            when {
                trimmed.startsWith("permissions") -> {
                    while (idx < lines.size) {
                        val pLine = lines[idx++].trim()
                        if (pLine == "{" || pLine.isEmpty()) continue
                        if (pLine == "}") break
                        val parts = pLine.split(WHITESPACE_REGEX, limit = 2)
                        if (parts.size < 2) continue
                        val key = parts[0]
                        val value = parts[1].trim()
                        when (key) {
                            "base_mask" -> baseMask = value.toLongOrNull(16) ?: baseMask
                            "owner_mask" -> ownerMask = value.toLongOrNull(16) ?: ownerMask
                            "group_mask" -> groupMask = value.toLongOrNull(16) ?: groupMask
                            "everyone_mask" -> everyoneMask = value.toLongOrNull(16) ?: everyoneMask
                            "next_owner_mask" -> nextOwnerMask = value.toLongOrNull(16) ?: nextOwnerMask
                            "creator_id" -> parseUuidOrNull(value)?.let { creatorId = it }
                            "owner_id" -> parseUuidOrNull(value)?.let { ownerId = it }
                            "last_owner_id" -> parseUuidOrNull(value)?.let { lastOwnerId = it }
                            "group_id" -> parseUuidOrNull(value)?.let { groupId = it }
                        }
                    }
                }

                trimmed.startsWith("sale_info") -> {
                    while (idx < lines.size) {
                        val sLine = lines[idx++].trim()
                        if (sLine == "{" || sLine.isEmpty()) continue
                        if (sLine == "}") break
                        val parts = sLine.split(WHITESPACE_REGEX, limit = 2)
                        if (parts.size < 2) continue
                        when (parts[0]) {
                            "sale_type" -> saleType = parts[1].trim()
                            "sale_price" -> salePrice = parts[1].trim().toIntOrNull() ?: salePrice
                        }
                    }
                }

                trimmed.startsWith("type ") -> {
                    val code =
                        trimmed.removePrefix("type ").trim().toIntOrNull()
                            ?: throw IllegalArgumentException("Malformed wearable type: $trimmed")
                    wearableType = WearableType.fromCode(code)
                        ?: throw IllegalArgumentException("Unknown wearable type code: $code")
                }

                trimmed.startsWith("parameters ") -> {
                    val count = trimmed.removePrefix("parameters ").trim().toIntOrNull() ?: 0
                    var read = 0
                    while (read < count && idx < lines.size) {
                        val entry = lines[idx++].trim()
                        if (entry.isEmpty()) continue
                        val parts = entry.split(WHITESPACE_REGEX, limit = 2)
                        if (parts.size == 2) {
                            val paramId = parts[0].toIntOrNull()
                            val paramValue = parts[1].toFloatOrNull()
                            if (paramId != null && paramValue != null && paramValue.isFinite()) {
                                parameters[paramId] = paramValue
                            }
                        }
                        read++
                    }
                }

                trimmed.startsWith("textures ") -> {
                    val count = trimmed.removePrefix("textures ").trim().toIntOrNull() ?: 0
                    var read = 0
                    while (read < count && idx < lines.size) {
                        val entry = lines[idx++].trim()
                        if (entry.isEmpty()) continue
                        val parts = entry.split(WHITESPACE_REGEX, limit = 2)
                        if (parts.size == 2) {
                            val teIndex = parts[0].toIntOrNull()
                            val uuid = parseUuidOrNull(parts[1].trim())
                            if (teIndex != null && uuid != null) {
                                textures[teIndex] = uuid
                            }
                        }
                        read++
                    }
                }
            }
        }

        return LLWearableAsset(
            version = version,
            name = name,
            description = description,
            wearableType = wearableType,
            permissions =
                LLWearablePermissions(
                    baseMask = baseMask,
                    ownerMask = ownerMask,
                    groupMask = groupMask,
                    everyoneMask = everyoneMask,
                    nextOwnerMask = nextOwnerMask,
                    creatorId = creatorId,
                    ownerId = ownerId,
                    lastOwnerId = lastOwnerId,
                    groupId = groupId,
                ),
            saleInfo =
                LLWearableSaleInfo(
                    saleType = saleType,
                    salePrice = salePrice,
                ),
            parameters = parameters,
            textures = textures,
        )
    }

    /** Serialize an [LLWearableAsset] into valid `LLWearable version 22` UTF-8 bytes. */
    fun serialize(asset: LLWearableAsset): ByteArray = serializeToString(asset).toByteArray(Charsets.UTF_8)

    /** Serialize an [LLWearableAsset] into valid `LLWearable version 22` text. */
    fun serializeToString(asset: LLWearableAsset): String {
        val sb = StringBuilder(1024)
        val p = asset.permissions
        val s = asset.saleInfo
        sb.append("LLWearable version ").append(FORMAT_VERSION).append('\n')
        sb.append(sanitizeSingleLine(asset.name)).append('\n')
        sb.append(sanitizeSingleLine(asset.description)).append('\n')
        sb.append("\tpermissions 0\n")
        sb.append("\t{\n")
        sb.append("\t\tbase_mask\t").append(formatMask(p.baseMask)).append('\n')
        sb.append("\t\towner_mask\t").append(formatMask(p.ownerMask)).append('\n')
        sb.append("\t\tgroup_mask\t").append(formatMask(p.groupMask)).append('\n')
        sb.append("\t\teveryone_mask\t").append(formatMask(p.everyoneMask)).append('\n')
        sb.append("\t\tnext_owner_mask\t").append(formatMask(p.nextOwnerMask)).append('\n')
        sb.append("\t\tcreator_id\t").append(p.creatorId).append('\n')
        sb.append("\t\towner_id\t").append(p.ownerId).append('\n')
        sb.append("\t\tlast_owner_id\t").append(p.lastOwnerId).append('\n')
        sb.append("\t\tgroup_id\t").append(p.groupId).append('\n')
        sb.append("\t}\n")
        sb.append("\tsale_info\t0\n")
        sb.append("\t{\n")
        sb.append("\t\tsale_type\t").append(s.saleType.ifBlank { "not" }).append('\n')
        sb.append("\t\tsale_price\t").append(s.salePrice).append('\n')
        sb.append("\t}\n")
        sb.append("type ").append(asset.wearableType.code).append('\n')
        sb.append("parameters ").append(asset.parameters.size).append('\n')
        for ((paramId, value) in asset.parameters) {
            sb
                .append(paramId)
                .append(' ')
                .append(formatParamFloat(value))
                .append('\n')
        }
        sb.append("textures ").append(asset.textures.size).append('\n')
        for ((teIndex, uuid) in asset.textures) {
            sb
                .append(teIndex)
                .append(' ')
                .append(uuid)
                .append('\n')
        }
        return sb.toString()
    }

    /**
     * Apply the slider values encoded in [visualParams] onto [base], preserving all unedited
     * visual parameters, permissions, sale info, and textures.
     */
    fun applyVisualParams(
        base: LLWearableAsset,
        visualParams: ByteArray,
        specs: List<ShapeSliderSpec> = VisualParams.EDITABLE_SLIDERS,
    ): LLWearableAsset {
        val merged = LinkedHashMap<Int, Float>(base.parameters)
        for (spec in specs) {
            if (spec.paramIndex in visualParams.indices) {
                val normalized = VisualParams.readSlider(visualParams, spec)
                merged[spec.wearableParamId] = VisualParams.normalizedToWearableFloat(spec, normalized)
            }
        }
        return base.copy(version = FORMAT_VERSION, parameters = merged)
    }

    /**
     * Project an [LLWearableAsset]'s parameter table onto a 218-byte visual-param array for
     * local preview and `AgentSetAppearance`.
     */
    fun extractVisualParams(
        asset: LLWearableAsset,
        baseParams: ByteArray = VisualParams.defaultParams(),
        specs: List<ShapeSliderSpec> = VisualParams.EDITABLE_SLIDERS,
    ): ByteArray {
        var result =
            if (baseParams.size >= VisualParams.STANDARD_PARAM_COUNT) {
                baseParams.copyOf()
            } else {
                VisualParams.defaultParams().also { out ->
                    baseParams.copyInto(out, endIndex = minOf(baseParams.size, out.size))
                }
            }
        for (spec in specs) {
            val rawFloat = asset.parameters[spec.wearableParamId] ?: continue
            val normalized = VisualParams.wearableFloatToNormalized(spec, rawFloat)
            result = VisualParams.writeSlider(result, spec, normalized)
        }
        return result
    }

    private val WHITESPACE_REGEX = Regex("\\s+")

    private fun sanitizeSingleLine(s: String): String = s.replace('\r', ' ').replace('\n', ' ')

    private fun formatMask(mask: Long): String = String.format(Locale.US, "%08x", mask and 0xFFFFFFFFL)

    private fun formatParamFloat(value: Float): String {
        val safe = if (value.isFinite()) value else 0f
        val formatted =
            String
                .format(Locale.US, "%.4f", safe)
                .trimEnd('0')
                .trimEnd('.')
        return if (formatted == "-0" || formatted.isEmpty()) "0" else formatted
    }

    private fun parseUuidOrNull(raw: String): UUID? =
        try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
}
