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
 * Attribution and location metadata attached to an exported or shared snapshot.
 * Location and photographer fields are gated behind [includeLocation] and
 * [includePhotographer] so private parcels and resident names are never leaked unintentionally.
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

    fun hasAnyAttribution(): Boolean = effectiveRegionName() != null ||
        effectiveParcelName() != null ||
        effectivePhotographerName() != null ||
        effectiveDescription() != null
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
