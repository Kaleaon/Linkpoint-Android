package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.StringRes
import app.linkpoint.core.tools.SlurlParser
import java.time.Instant

enum class SnapshotFormat(
    val label: String,
    val mime: String,
    val ext: String,
    @param:StringRes val labelRes: Int,
) {
    JPEG(
        label = "JPEG",
        mime = "image/jpeg",
        ext = "jpg",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SNAPSHOT_FORMAT_JPEG),
    ),
    ULTRA_HDR(
        label = "Ultra HDR",
        mime = "image/jpeg",
        ext = "jpg",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SNAPSHOT_FORMAT_ULTRA_HDR),
    ),
    PNG(
        label = "PNG",
        mime = "image/png",
        ext = "png",
        labelRes = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SNAPSHOT_FORMAT_PNG),
    ),
}

/** Result of persisting a rendered snapshot into `Pictures/Linkpoint` via MediaStore. */
data class SavedMediaStoreSnapshot(
    val fileName: String,
    val contentUri: Uri,
)

/**
 * Pure SLURL formatter shared between [SnapshotMetadata] and `SnapshotCapture`.
 */
object SnapshotSlurlFormatter {
    const val DEFAULT_SLURL_Z: Int = 25
    private val HEX_DIGITS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F')

    /**
     * Format a canonical web SLURL (`https://maps.secondlife.com/secondlife/<Region>/<x>/<y>/<z>`)
     * using RFC 3986 percent-encoding for the region path segment. Returns null if [regionName] is blank.
     */
    fun buildSlurl(
        regionName: String?,
        x: Int? = null,
        y: Int? = null,
        z: Int? = null,
    ): String? {
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val encodedRegion = encodeSlurlPathSegment(cleanRegion)
        val cx = (x ?: SlurlParser.DEFAULT_X).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cy = (y ?: SlurlParser.DEFAULT_Y).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cz = (z ?: DEFAULT_SLURL_Z).coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        return "https://maps.secondlife.com/secondlife/$encodedRegion/$cx/$cy/$cz"
    }

    private fun encodeSlurlPathSegment(segment: String): String {
        val bytes = segment.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val isUnreserved = (v in 'A'.code..'Z'.code) ||
                (v in 'a'.code..'z'.code) ||
                (v in '0'.code..'9'.code) ||
                v == '-'.code || v == '.'.code || v == '_'.code || v == '~'.code
            if (isUnreserved) {
                sb.append(v.toChar())
            } else {
                sb.append('%')
                sb.append(HEX_DIGITS[v ushr 4])
                sb.append(HEX_DIGITS[v and 0x0F])
            }
        }
        return sb.toString()
    }
}

/**
 * Single worn wearable or attachment attribution entry captured alongside a snapshot.
 *
 * HUD attachments default to [isHud] = `true` and [included] = `false` so private tools never
 * leak into public credits unless the resident explicitly opts them in.
 */
data class SnapshotOutfitCredit(
    val itemName: String,
    val slot: String,
    val creatorName: String? = null,
    val creatorId: String? = null,
    val isHud: Boolean = false,
    val included: Boolean = !isHud,
) {
    fun normalizedItemName(): String = itemName.trim()

    fun normalizedSlot(): String = slot.trim()

    fun normalizedCreatorName(): String? = creatorName?.trim()?.takeIf { it.isNotEmpty() }

    fun normalizedCreatorId(): String? = creatorId?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Pure style-card and tag formatter shared between snapshot shares, Flickr uploads, and journal entries.
 */
object SnapshotOutfitCreditsFormatter {
    const val DEFAULT_STYLE_CARD_HEADER: String = "Outfit Credits:"

    /** Format a single attribution line (e.g. `Hair: Waves by Luna Studio`), or `null` if [credit] has no item name. */
    fun formatCreditLine(credit: SnapshotOutfitCredit): String? {
        val name = credit.normalizedItemName()
        if (name.isEmpty()) return null
        val slot = credit.normalizedSlot()
        val creator = credit.normalizedCreatorName()
        return when {
            slot.isNotEmpty() && creator != null -> "$slot: $name by $creator"
            slot.isNotEmpty() -> "$slot: $name"
            creator != null -> "$name by $creator"
            else -> name
        }
    }

    /**
     * Format enabled [credits] as a multi-line style card block, or `null` when no included credits exist.
     */
    fun formatStyleCard(
        credits: List<SnapshotOutfitCredit>,
        onlyIncluded: Boolean = true,
        header: String = DEFAULT_STYLE_CARD_HEADER,
    ): String? {
        val lines = credits.asSequence()
            .filter { !onlyIncluded || it.included }
            .mapNotNull(::formatCreditLine)
            .toList()
        if (lines.isEmpty()) return null
        val cleanHeader = header.trim()
        return if (cleanHeader.isNotEmpty()) {
            "$cleanHeader\n${lines.joinToString("\n")}"
        } else {
            lines.joinToString("\n")
        }
    }

    /**
     * Append [styleCard] to [existingDescription] without overwriting manual notes or duplicating
     * an already-inserted block.
     */
    fun appendStyleCardToDescription(
        existingDescription: String,
        styleCard: String,
        maxLength: Int = Int.MAX_VALUE,
    ): String {
        val cleanCard = styleCard.trim()
        if (cleanCard.isEmpty()) return existingDescription
        val trimmedExisting = existingDescription.trimEnd()
        if (trimmedExisting.contains(cleanCard)) {
            return existingDescription.take(maxLength)
        }
        val combined = if (trimmedExisting.isEmpty()) {
            cleanCard
        } else {
            "$trimmedExisting\n\n$cleanCard"
        }
        return combined.take(maxLength)
    }

    /**
     * Extract unique creator names from [credits] formatted as Flickr space-separated tag tokens
     * (quoting multi-word creator names so each creator stays a single tag).
     */
    fun formatCreatorTags(
        credits: List<SnapshotOutfitCredit>,
        onlyIncluded: Boolean = true,
    ): List<String> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<String>()
        for (credit in credits) {
            if (onlyIncluded && !credit.included) continue
            val creator = credit.normalizedCreatorName() ?: continue
            val clean = creator.replace("\"", "").replace('\r', ' ').replace('\n', ' ').trim()
            if (clean.isEmpty()) continue
            val key = clean.lowercase()
            if (!seen.add(key)) continue
            out += if (clean.any { it.isWhitespace() }) "\"$clean\"" else clean
        }
        return out
    }

    /**
     * Append [newTags] to a space-separated Flickr tags string without overwriting manual tags or
     * adding case-insensitive duplicates.
     */
    fun appendTags(
        existingTags: String,
        newTags: List<String>,
        maxLength: Int = Int.MAX_VALUE,
    ): String {
        if (newTags.isEmpty()) return existingTags
        val existingLower = existingTags.lowercase()
        val toAdd = newTags.filter { tag ->
            val clean = tag.trim()
            clean.isNotEmpty() && !existingLower.contains(clean.lowercase())
        }
        if (toAdd.isEmpty()) return existingTags.take(maxLength)
        val trimmedExisting = existingTags.trim()
        val combined = if (trimmedExisting.isEmpty()) {
            toAdd.joinToString(" ")
        } else {
            "$trimmedExisting ${toAdd.joinToString(" ")}"
        }
        return combined.take(maxLength)
    }
}

/**
 * Attribution and location metadata attached to an exported or shared snapshot.
 * Location, photographer, and outfit credit fields are gated behind [includeLocation],
 * [includePhotographer], and [includeOutfitCredits] so private parcels, resident names, and worn
 * items are never leaked unintentionally.
 */
data class SnapshotMetadata(
    val regionName: String? = null,
    val parcelName: String? = null,
    val x: Int? = null,
    val y: Int? = null,
    val z: Int? = null,
    val gridX: Int? = null,
    val gridY: Int? = null,
    val photographerName: String? = null,
    val description: String? = null,
    val includeLocation: Boolean = true,
    val includePhotographer: Boolean = false,
    val includeOutfitCredits: Boolean = false,
    val outfitCredits: List<SnapshotOutfitCredit> = emptyList(),
    val capturedAt: Instant = Instant.now(),
) {
    fun effectiveRegionName(): String? = if (includeLocation) regionName?.trim()?.takeIf { it.isNotEmpty() } else null

    fun effectiveParcelName(): String? = if (includeLocation) parcelName?.trim()?.takeIf { it.isNotEmpty() } else null

    fun effectiveX(): Int? = if (includeLocation) x else null

    fun effectiveY(): Int? = if (includeLocation) y else null

    fun effectiveZ(): Int? = if (includeLocation) z else null

    fun effectiveGridX(): Int? = if (includeLocation) gridX else null

    fun effectiveGridY(): Int? = if (includeLocation) gridY else null

    fun effectivePhotographerName(): String? = if (includePhotographer) photographerName?.trim()?.takeIf { it.isNotEmpty() } else null

    fun effectiveDescription(): String? = description?.trim()?.takeIf { it.isNotEmpty() }

    fun effectiveSlurl(): String? = if (includeLocation) SnapshotSlurlFormatter.buildSlurl(regionName, x, y, z) else null

    fun effectiveCoordinatesLabel(): String? {
        if (!includeLocation || effectiveRegionName() == null) return null
        val cx = (x ?: SlurlParser.DEFAULT_X).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cy = (y ?: SlurlParser.DEFAULT_Y).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cz = (z ?: SnapshotSlurlFormatter.DEFAULT_SLURL_Z).coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        return "$cx, $cy, $cz"
    }

    fun effectiveOutfitCredits(): List<SnapshotOutfitCredit> = if (includeOutfitCredits) {
        outfitCredits.filter { it.included && it.normalizedItemName().isNotEmpty() }
    } else {
        emptyList()
    }

    fun effectiveStyleCard(header: String = SnapshotOutfitCreditsFormatter.DEFAULT_STYLE_CARD_HEADER): String? = SnapshotOutfitCreditsFormatter.formatStyleCard(
        credits = effectiveOutfitCredits(),
        onlyIncluded = false,
        header = header,
    )

    fun hasAnyAttribution(): Boolean = effectiveRegionName() != null ||
        effectiveParcelName() != null ||
        effectivePhotographerName() != null ||
        effectiveDescription() != null ||
        effectiveOutfitCredits().isNotEmpty()
}

/** Minimal snapshot journal sink implemented by `SnapshotJournalStore` in `:viewer-data`. */
interface WorldSnapshotJournalSink {
    fun recordWorldSnapshot(
        accountScope: String,
        saved: SavedMediaStoreSnapshot,
        format: SnapshotFormat,
        is360Panorama: Boolean,
        metadata: SnapshotMetadata?,
        thumbnailBitmap: Bitmap? = null,
    )

    fun recordWorldSnapshotFromEncodedBytes(
        accountScope: String,
        saved: SavedMediaStoreSnapshot,
        format: SnapshotFormat,
        is360Panorama: Boolean,
        metadata: SnapshotMetadata?,
        encodedImageBytes: ByteArray,
    )
}
