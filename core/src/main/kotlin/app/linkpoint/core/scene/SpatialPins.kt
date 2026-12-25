package app.linkpoint.core.scene

import app.linkpoint.core.tools.SlurlDestination
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** Category classification for a persistent 3D spatial pin and region field note. */
enum class SpatialPinCategory(
    val wireKey: String,
    val defaultLabel: String,
) {
    PHOTO_SPOT("photo", "Photo Spot"),
    BUILD_NOTE("build", "Build Note"),
    LANDMARK("landmark", "Landmark"),
    GENERAL("note", "Field Note"),
    ;

    companion object {
        fun fromWireKey(raw: String?): SpatialPinCategory {
            val key = raw?.trim()?.lowercase(Locale.ROOT) ?: return GENERAL
            return entries.firstOrNull { it.wireKey == key || it.name.equals(key, ignoreCase = true) }
                ?: GENERAL
        }
    }
}

/** High-contrast accent palette for 3D spatial pin badges and minimap markers. */
enum class SpatialPinColor(
    val wireKey: String,
    val argb: Int,
) {
    CYAN("cyan", 0xFF00E5FF.toInt()),
    AMBER("amber", 0xFFFFB95F.toInt()),
    VIOLET("violet", 0xFFCEBDFF.toInt()),
    EMERALD("emerald", 0xFF34D399.toInt()),
    ROSE("rose", 0xFFFDA4AF.toInt()),
    ;

    companion object {
        fun fromWireKey(raw: String?): SpatialPinColor {
            val key = raw?.trim()?.lowercase(Locale.ROOT) ?: return CYAN
            return entries.firstOrNull { it.wireKey == key || it.name.equals(key, ignoreCase = true) }
                ?: CYAN
        }

        fun defaultForCategory(category: SpatialPinCategory): SpatialPinColor = when (category) {
            SpatialPinCategory.PHOTO_SPOT -> CYAN
            SpatialPinCategory.BUILD_NOTE -> AMBER
            SpatialPinCategory.LANDMARK -> VIOLET
            SpatialPinCategory.GENERAL -> EMERALD
        }
    }
}

/**
 * Persistent 3D spatial pin / region field note scoped to a resident account and grid.
 * Coordinates are clamped to valid region bounds (`0..255` for X and Y, `0..4096` for Z).
 */
data class SpatialPin(
    val id: UUID = UUID.randomUUID(),
    val gridScope: String,
    val regionName: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val title: String,
    val note: String = "",
    val category: SpatialPinCategory = SpatialPinCategory.GENERAL,
    val color: SpatialPinColor = SpatialPinColor.defaultForCategory(category),
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = createdAtEpochMs,
    val linkedSnapshotId: UUID? = null,
) {
    /** Formatted integer coordinate string matching Second Life region coordinates. */
    fun coordinatesLabel(): String =
        "$regionName · ${SpatialPinLimits.roundedCoordinate(x, 128f, SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY)}, " +
            "${SpatialPinLimits.roundedCoordinate(y, 128f, SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY)}, " +
            "${SpatialPinLimits.roundedCoordinate(z, 25f, SpatialPinLimits.MIN_Z, SpatialPinLimits.MAX_Z)}"

    /** Converts this pin into a standard [SlurlDestination] for teleport or World Map handoff. */
    fun toSlurlDestination(gridHost: String? = null): SlurlDestination = SlurlDestination(
        region = regionName,
        x = SpatialPinLimits.roundedCoordinate(x, 128f, SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY),
        y = SpatialPinLimits.roundedCoordinate(y, 128f, SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY),
        z = SpatialPinLimits.roundedCoordinate(z, 25f, SpatialPinLimits.MIN_Z, 4095f),
        gridHost = gridHost,
    )

    /** Returns a sanitized copy with clamped coordinates and bounded title/note text. */
    fun sanitized(): SpatialPin {
        val safeX = if (x.isFinite()) x.coerceIn(SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY) else 128f
        val safeY = if (y.isFinite()) y.coerceIn(SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY) else 128f
        val safeZ = if (z.isFinite()) z.coerceIn(SpatialPinLimits.MIN_Z, SpatialPinLimits.MAX_Z) else 25f
        val safeRegion = SpatialPinLimits.sanitizeSingleLine(regionName, SpatialPinLimits.MAX_REGION_LENGTH)
        val safeTitle = SpatialPinLimits.sanitizeSingleLine(title, SpatialPinLimits.MAX_TITLE_LENGTH)
            .ifEmpty { category.defaultLabel }
        val safeNote = SpatialPinLimits.sanitizeMultiline(note, SpatialPinLimits.MAX_NOTE_LENGTH)
        val safeGrid = SpatialPinLimits.sanitizeSingleLine(gridScope, SpatialPinLimits.MAX_GRID_SCOPE_LENGTH)
        return copy(
            gridScope = safeGrid,
            regionName = safeRegion,
            x = safeX,
            y = safeY,
            z = safeZ,
            title = safeTitle,
            note = safeNote,
        )
    }

    /** Lightweight 2D minimap marker projection of this pin. */
    fun toMiniMapPin(): MiniMapSpatialPin = MiniMapSpatialPin(
        id = id,
        title = title,
        x = x,
        y = y,
        z = z,
        category = category,
        colorArgb = color.argb,
    )
}

/**
 * Validated, sanitized spatial pin entry decoded from a Linkpoint pin SLURL or pin pack SLURL,
 * awaiting explicit user confirmation before being imported into local storage.
 */
data class SharedSpatialPinEntry(
    val regionName: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val title: String,
    val note: String = "",
    val category: SpatialPinCategory = SpatialPinCategory.GENERAL,
    val color: SpatialPinColor = SpatialPinColor.defaultForCategory(category),
    val gridHost: String? = null,
) {
    fun coordinatesLabel(): String =
        "$regionName · ${SpatialPinLimits.roundedCoordinate(x, 128f, SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY)}, " +
            "${SpatialPinLimits.roundedCoordinate(y, 128f, SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY)}, " +
            "${SpatialPinLimits.roundedCoordinate(z, 25f, SpatialPinLimits.MIN_Z, SpatialPinLimits.MAX_Z)}"

    fun toSpatialPin(
        gridScope: String,
        nowMs: Long = System.currentTimeMillis(),
        id: UUID = UUID.randomUUID(),
    ): SpatialPin = SpatialPin(
        id = id,
        gridScope = gridScope,
        regionName = regionName,
        x = x,
        y = y,
        z = z,
        title = title,
        note = note,
        category = category,
        color = color,
        createdAtEpochMs = nowMs,
        updatedAtEpochMs = nowMs,
    ).sanitized()
}

/** Shared validation bounds and text sanitizers for spatial pins and pin SLURLs. */
object SpatialPinLimits {
    const val MIN_XY: Float = 0f
    const val MAX_XY: Float = 255f
    const val MIN_Z: Float = 0f
    const val MAX_Z: Float = 4096f
    const val MAX_REGION_LENGTH: Int = 64
    const val MAX_GRID_SCOPE_LENGTH: Int = 128
    const val MAX_TITLE_LENGTH: Int = 80
    const val MAX_NOTE_LENGTH: Int = 500
    const val MAX_PACK_TITLE_LENGTH: Int = 80
    const val MAX_PACK_PINS: Int = 12
    const val MAX_SLURL_LENGTH: Int = 4096

    fun isBidiControl(ch: Char): Boolean = ch == '\u200E' ||
        ch == '\u200F' ||
        ch == '\u061C' ||
        ch in '\u202A'..'\u202E' ||
        ch in '\u2066'..'\u2069'

    /** Rounds a coordinate for display/teleport, substituting [default] for non-finite values. */
    fun roundedCoordinate(
        value: Float,
        default: Float,
        min: Float,
        max: Float,
    ): Int = (if (value.isFinite()) value else default).coerceIn(min, max).roundToInt()

    fun sanitizeSingleLine(raw: String, maxLength: Int): String {
        val sb = StringBuilder(minOf(raw.length, maxLength))
        var pendingSpace = false
        var index = 0
        while (index < raw.length) {
            val ch = raw[index]
            if (isBidiControl(ch)) {
                index++
                continue
            }
            if (ch.isISOControl() || ch == '\r' || ch == '\n' || ch == '\t' || ch.isWhitespace()) {
                if (sb.isNotEmpty()) pendingSpace = true
                index++
                continue
            }
            // Keep surrogate pairs atomic: never truncate between a high and low
            // surrogate (a lone surrogate corrupts to U+FFFD in UTF-8 storage/SLURLs),
            // and drop unpaired surrogates from the input entirely.
            val pairLength = when {
                ch.isHighSurrogate() ->
                    if (index + 1 < raw.length && raw[index + 1].isLowSurrogate()) 2 else 0
                ch.isLowSurrogate() -> 0
                else -> 1
            }
            if (pairLength == 0) {
                index++
                continue
            }
            val spaceLength = if (pendingSpace) 1 else 0
            if (sb.length + spaceLength + pairLength > maxLength) break
            if (pendingSpace) {
                sb.append(' ')
                pendingSpace = false
            }
            sb.append(raw, index, index + pairLength)
            index += pairLength
        }
        return sb.toString().trim()
    }

    fun sanitizeMultiline(raw: String, maxLength: Int): String {
        val sb = StringBuilder(minOf(raw.length, maxLength))
        var prevWasCr = false
        var index = 0
        while (index < raw.length) {
            val ch = raw[index]
            index++
            if (isBidiControl(ch)) continue
            if (ch == '\r') {
                if (sb.length >= maxLength) break
                sb.append('\n')
                prevWasCr = true
                continue
            }
            if (ch == '\n') {
                if (prevWasCr) {
                    prevWasCr = false
                    continue
                }
                if (sb.length >= maxLength) break
                sb.append('\n')
                continue
            }
            prevWasCr = false
            if (ch.isISOControl() && ch != '\t') continue
            if (ch.isHighSurrogate()) {
                // Atomic pair or nothing: see sanitizeSingleLine.
                if (index >= raw.length || !raw[index].isLowSurrogate()) continue
                if (sb.length + 2 > maxLength) break
                sb.append(ch)
                sb.append(raw[index])
                index++
                continue
            }
            if (ch.isLowSurrogate()) continue
            if (sb.length >= maxLength) break
            sb.append(if (ch == '\t') ' ' else ch)
        }
        return sb.toString().trim()
    }
}
