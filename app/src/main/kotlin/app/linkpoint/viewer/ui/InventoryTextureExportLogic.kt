package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TgaImageEncoder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import kotlin.math.max

/** Export file format supported by `InventoryTexturePreviewDialog`. */
enum class TextureExportFormat(
    val extension: String,
    val mimeType: String,
    val displayLabel: String,
) {
    PNG(extension = "png", mimeType = "image/png", displayLabel = "PNG"),
    TGA(extension = "tga", mimeType = "image/x-tga", displayLabel = "TGA"),
}

/**
 * Pure-Kotlin permission guard and filename sanitization for exporting inventory textures from
 * `InventoryTexturePreviewDialog`.
 *
 * Matches Firestorm (`LLPreviewTexture::canSaveAs`) and official Second Life Viewer
 * (`LLPreviewTexture::saveAs`) by requiring full Copy + Modify + Transfer permissions on the
 * live inventory item's [InventoryItem.effectiveAllowedMask] and rejecting synthetic embedded
 * notecard items (`parentId == Messages.NULL_UUID`) or items absent from live [InventoryState].
 */
object InventoryTextureExportLogic {
    private const val DEFAULT_BASE_NAME = "texture"
    private const val MAX_BASE_NAME_LENGTH = 80
    private val KNOWN_IMAGE_EXTENSIONS = listOf(".png", ".tga", ".j2k", ".jp2")

    /**
     * Returns `true` only when [item] resolves to a real, non-synthetic texture entry in live
     * [state] with a valid non-null asset UUID and full Copy + Modify + Transfer permissions on
     * [InventoryItem.effectiveAllowedMask] (`ownerMask and baseMask`).
     */
    fun canSaveAs(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean {
        if (item.parentId == Messages.NULL_UUID) return false
        val liveEntry = state.findItem(item.id) ?: return false
        if (liveEntry.parentId == Messages.NULL_UUID) return false
        val resolved = state.resolveItem(liveEntry)
        if (resolved.isLink || resolved.parentId == Messages.NULL_UUID) return false
        if (resolved.assetType != InventoryActionLogic.ASSET_TEXTURE) return false
        val assetId = resolved.assetId ?: return false
        if (assetId == Messages.NULL_UUID) return false
        return (resolved.effectiveAllowedMask() and InventoryPermissions.PERM_CMT) == InventoryPermissions.PERM_CMT
    }

    /**
     * Build a filesystem-safe suggested export filename for [itemName] and [format] (e.g.
     * `"Oak Planks Diffuse"` + `PNG` -> `"Oak Planks Diffuse.png"`).
     */
    fun suggestedFileName(
        itemName: String,
        format: TextureExportFormat,
    ): String {
        val cleaned = buildString(itemName.length) {
            var lastWasUnderscore = false
            for (ch in itemName) {
                val invalid = ch.code < 0x20 || ch in "/\\:*?\"<>|"
                if (invalid) {
                    if (!lastWasUnderscore && isNotEmpty()) {
                        append('_')
                        lastWasUnderscore = true
                    }
                } else {
                    append(ch)
                    lastWasUnderscore = false
                }
            }
        }.trim().trim('.', '_')

        val stripped = stripKnownImageExtension(cleaned).trim().trim('.', '_')
        val base = if (stripped.isEmpty()) {
            DEFAULT_BASE_NAME
        } else {
            stripped.take(MAX_BASE_NAME_LENGTH).trimEnd('.', ' ', '_')
                .ifEmpty { DEFAULT_BASE_NAME }
        }
        return "$base.${format.extension}"
    }

    private fun stripKnownImageExtension(name: String): String {
        if (name.length <= 4) return name
        val lower = name.lowercase()
        for (ext in KNOWN_IMAGE_EXTENSIONS) {
            if (lower.endsWith(ext) && name.length > ext.length) {
                return name.substring(0, name.length - ext.length)
            }
        }
        return name
    }
}

/**
 * Returns the maximum preview bitmap dimension (in pixels) for [InventoryTexturePreviewDialog]
 * on [deviceTier].
 */
internal fun texturePreviewMaxDimensionPx(deviceTier: DeviceTier): Int = when (deviceTier) {
    DeviceTier.CONSTRAINED -> 512
    DeviceTier.STANDARD, DeviceTier.HIGH_END -> 1024
}

/**
 * Converts an RGBA8 [TextureData] mip level 0 (bottom-up or [TextureData.isTopDown]) into an
 * upright full-resolution Android `ARGB_8888` [Bitmap] via [TextureData.toUiBitmap] without
 * allocating an intermediate `IntArray`.
 */
internal fun textureDataToAndroidBitmap(data: TextureData): Bitmap? {
    val maxDim = max(data.width, data.height)
    if (maxDim <= 0) return null
    return data.toUiBitmap(maxDimensionPx = maxDim)
}

/**
 * Fetches full-resolution [TextureData] on demand, encodes it to PNG or TGA via [writeOutput],
 * and recycles any temporary PNG [Bitmap] in a `finally` block.
 */
internal suspend fun exportFullResolutionTexture(
    format: TextureExportFormat,
    loadFullResTexture: suspend () -> TextureData?,
    writeOutput: suspend ((OutputStream) -> Unit) -> Result<Unit>,
    downloadFailedMessage: String,
    bufferEmptyMessage: String,
    encodeFailedMessage: String,
    decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    onTempPngBitmapAllocated: ((Bitmap) -> Unit)? = null,
): Result<Unit> {
    val fullResTexture = loadFullResTexture()
        ?: return Result.failure(IllegalStateException(downloadFailedMessage))
    var tempPngBitmap: Bitmap? = null
    return try {
        if (format == TextureExportFormat.PNG) {
            tempPngBitmap = withContext(decodeDispatcher) {
                textureDataToAndroidBitmap(fullResTexture)
            }
            val pngBitmap = tempPngBitmap
                ?: return Result.failure(IllegalStateException(bufferEmptyMessage))
            onTempPngBitmapAllocated?.invoke(pngBitmap)
        }
        withContext(ioDispatcher) {
            writeOutput { out ->
                when (format) {
                    TextureExportFormat.PNG -> {
                        val compressed = tempPngBitmap!!.compress(Bitmap.CompressFormat.PNG, 100, out)
                        if (!compressed) {
                            error(encodeFailedMessage)
                        }
                    }

                    TextureExportFormat.TGA -> {
                        TgaImageEncoder.encode(fullResTexture, out)
                    }
                }
            }
        }
    } finally {
        val bmp = tempPngBitmap
        tempPngBitmap = null
        if (bmp != null && !bmp.isRecycled) {
            bmp.recycle()
        }
    }
}
