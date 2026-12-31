package app.linkpoint.core

import app.linkpoint.core.net.Messages
import java.util.UUID

/**
 * Explicit outcome of parsing a UUID field (such as `new_asset`, `asset_id`, or
 * `new_inventory_item`) from a decoded LLSD upload completion response map.
 *
 * `Llsd.parseXml` decodes `<uuid>` tags as [UUID] and `<string>` tags as [String].
 * Second Life simulators typically return `<uuid>`, whereas OpenSim and third-party
 * simulators may return `<string>`.
 */
internal sealed interface LlsdUploadUuidResult {
    /** The field was absent, `<undef/>`, or an empty/whitespace-only `<string>`. */
    data object Absent : LlsdUploadUuidResult

    /** The field contained [Messages.NULL_UUID] (as `<uuid>` or `<string>`), a malformed string, or a non-UUID type. */
    data object Invalid : LlsdUploadUuidResult

    /** The field contained a valid, non-nil [UUID]. */
    data class Valid(val uuid: UUID) : LlsdUploadUuidResult
}

internal fun LlsdUploadUuidResult.validOrNull(): UUID? = (this as? LlsdUploadUuidResult.Valid)?.uuid

/**
 * Parse a UUID field from a decoded LLSD upload response value, accepting both [UUID]
 * (`<uuid>`) and trimmed [String] (`<string>`) representations.
 */
internal fun parseLlsdUploadUuid(raw: Any?): LlsdUploadUuidResult = when (raw) {
    null -> LlsdUploadUuidResult.Absent

    is UUID -> if (raw == Messages.NULL_UUID) {
        LlsdUploadUuidResult.Invalid
    } else {
        LlsdUploadUuidResult.Valid(raw)
    }

    is String -> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            LlsdUploadUuidResult.Absent
        } else {
            val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull()
            if (parsed == null || parsed == Messages.NULL_UUID) {
                LlsdUploadUuidResult.Invalid
            } else {
                LlsdUploadUuidResult.Valid(parsed)
            }
        }
    }

    else -> LlsdUploadUuidResult.Invalid
}

/**
 * Parse a non-nil LLSD UUID field from an upload response, returning `null` if absent or invalid.
 * Texture and baked-texture uploads use this directly because blank/invisible texture UUIDs
 * remain real texture assets there.
 */
internal fun parseNonNilLlsdUuid(raw: Any?): UUID? = parseLlsdUploadUuid(raw).validOrNull()

/**
 * Parse a readable text or inventory asset UUID from an upload response.
 *
 * A script/notecard save or inventory item ID whose `new_asset`/`new_inventory_item` comes back
 * as a blank/invisible/default-avatar/BoM texture sentinel is masked exactly like the null UUID:
 * it names no readable text asset, so it must never be cached under a sentinel key, stamped onto
 * the inventory/task item, or handed back as the new asset ID.
 */
internal fun parseReadableTextAssetId(raw: Any?): UUID? = parseNonNilLlsdUuid(raw)?.takeUnless { isSentinelTextAssetId(it) }
