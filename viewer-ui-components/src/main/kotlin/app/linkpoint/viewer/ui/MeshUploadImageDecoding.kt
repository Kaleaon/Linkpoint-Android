package app.linkpoint.viewer.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.scale
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.viewer.host.ViewerResourceBridge
private const val IMAGE_PREVIEW_MAX_DIM_PX = 512

data class PickedUriMetadata(
    val displayName: String,
    val reportedSizeBytes: Long?,
)

/**
 * Query both [OpenableColumns.DISPLAY_NAME] and [OpenableColumns.SIZE] for a picked URI.
 * Providers that return `null` or `-1` for `SIZE` yield `reportedSizeBytes = null` so callers
 * fall back to the streaming byte cap during read.
 */
fun queryPickedUriMetadata(
    contentResolver: ContentResolver,
    uri: Uri,
    overrideDisplayName: String? = null,
): PickedUriMetadata {
    var resolvedName = overrideDisplayName?.takeIf { it.isNotBlank() } ?: "asset"
    var reportedSize: Long? = null
    try {
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                if (overrideDisplayName.isNullOrBlank()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        resolvedName = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: resolvedName
                    }
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    val size = cursor.getLong(sizeIdx)
                    if (size >= 0L) {
                        reportedSize = size
                    }
                }
            }
        }
    } catch (_: Exception) {
        // Provider may not support OpenableColumns; rely on fallback display name and streaming cap.
    }
    if (reportedSize == null && uri.scheme == "file") {
        val fileLen = uri.path?.let { java.io.File(it).takeIf { f -> f.isFile }?.length() }
        if (fileLen != null && fileLen >= 0L) {
            reportedSize = fileLen
        }
    }
    return PickedUriMetadata(
        displayName = resolvedName,
        reportedSizeBytes = reportedSize,
    )
}

private fun extractInterleavedPixels(bitmap: Bitmap): Pair<Int, ByteArray> {
    val w = bitmap.width
    val h = bitmap.height
    val hasAlpha = bitmap.hasAlpha()
    val components = if (hasAlpha) 4 else 3
    val argb = IntArray(w * h)
    bitmap.getPixels(argb, 0, w, 0, 0, w, h)
    val interleaved = ByteArray(w * h * components)
    if (hasAlpha) {
        for (i in argb.indices) {
            val px = argb[i]
            val o = i * 4
            interleaved[o] = ((px ushr 16) and 0xFF).toByte()
            interleaved[o + 1] = ((px ushr 8) and 0xFF).toByte()
            interleaved[o + 2] = (px and 0xFF).toByte()
            interleaved[o + 3] = ((px ushr 24) and 0xFF).toByte()
        }
    } else {
        for (i in argb.indices) {
            val px = argb[i]
            val o = i * 3
            interleaved[o] = ((px ushr 16) and 0xFF).toByte()
            interleaved[o + 1] = ((px ushr 8) and 0xFF).toByte()
            interleaved[o + 2] = (px and 0xFF).toByte()
        }
    }
    return components to interleaved
}

/**
 * Generates a `<= 512 px` preview thumbnail, scales [decodedBitmap] to [targetWidth]×[targetHeight],
 * extracts interleaved RGB/RGBA bytes in an isolated scope so the temporary `IntArray` is immediately
 * GC-eligible, and recycles all working bitmaps before returning.
 */
private fun buildPreviewAndExtractPixels(
    decodedBitmap: Bitmap,
    targetWidth: Int,
    targetHeight: Int,
): Triple<Bitmap, Int, ByteArray> {
    var previewBitmap: Bitmap? = null
    var workingBitmap: Bitmap? = null
    try {
        val dw = decodedBitmap.width
        val dh = decodedBitmap.height
        previewBitmap = if (dw > IMAGE_PREVIEW_MAX_DIM_PX || dh > IMAGE_PREVIEW_MAX_DIM_PX) {
            val scale = minOf(
                IMAGE_PREVIEW_MAX_DIM_PX.toFloat() / dw,
                IMAGE_PREVIEW_MAX_DIM_PX.toFloat() / dh,
            )
            val pw = (dw * scale).toInt().coerceAtLeast(1)
            val ph = (dh * scale).toInt().coerceAtLeast(1)
            decodedBitmap.scale(pw, ph)
        } else {
            decodedBitmap.copy(decodedBitmap.config ?: Bitmap.Config.ARGB_8888, false)
                ?: decodedBitmap.scale(dw, dh)
        }

        workingBitmap = if (dw != targetWidth || dh != targetHeight) {
            decodedBitmap.scale(targetWidth, targetHeight).also { scaled ->
                if (scaled !== decodedBitmap && !decodedBitmap.isRecycled) {
                    decodedBitmap.recycle()
                }
            }
        } else {
            decodedBitmap
        }

        val (components, interleaved) = extractInterleavedPixels(workingBitmap)
        return Triple(previewBitmap, components, interleaved)
    } catch (t: Throwable) {
        if (previewBitmap != null && previewBitmap !== decodedBitmap && !previewBitmap.isRecycled) {
            previewBitmap.recycle()
        }
        throw t
    } finally {
        if (workingBitmap != null && workingBitmap !== previewBitmap && !workingBitmap.isRecycled) {
            workingBitmap.recycle()
        }
        if (decodedBitmap !== previewBitmap && !decodedBitmap.isRecycled) {
            decodedBitmap.recycle()
        }
    }
}

private fun inspectRawJ2cForUpload(
    j2cBytes: ByteArray,
    fileName: String,
): Pair<AssetInspection.Image, Bitmap?> {
    val metadata = J2kHeader.probe(j2cBytes)
    val w = metadata?.width ?: 0
    val h = metadata?.height ?: 0
    val hasAlpha = (metadata?.components ?: 0) == 4
    return AssetUploadLogic.inspectImage(
        bytes = j2cBytes,
        fileName = fileName,
        widthPx = w,
        heightPx = h,
        encodedJ2cBytes = j2cBytes,
        encodedWidthPx = w,
        encodedHeightPx = h,
        hasAlpha = hasAlpha,
        wasResizedForPot = false,
    ) to null
}

/**
 * Stream-decode an image directly from [uri] via [contentResolver] in two passes
 * (`inJustDecodeBounds = true` followed by power-of-two `inSampleSize` targeting
 * [J2kEncoder.SL_MAX_TEXTURE_DIMENSION]), or pass through raw `.j2c` codestreams using the
 * bounded stream reader. Enforces [maxBytes] even when `OpenableColumns.SIZE` is unavailable.
 */
fun decodeAndEncodeImageFromUri(
    contentResolver: ContentResolver,
    uri: Uri,
    fileName: String,
    headerBytes: ByteArray,
    reportedByteSize: Long?,
    maxBytes: Long = AssetUploadLogic.MAX_IMAGE_INGESTION_BYTES,
    options: J2kEncodeOptions = J2kEncodeOptions(),
    emptyFileError: String = "Selected file is empty or unreadable.",
    openImageError: (String) -> String = { "Could not open image file \"$it\"." },
    decodeImageError: (String) -> String = { "Could not decode image file \"$it\"." },
): Pair<AssetInspection.Image, Bitmap?> {
    if (reportedByteSize != null && reportedByteSize > maxBytes) {
        throw AssetTooLargeStreamException(maxBytes)
    }

    if (AssetUploadLogic.isRawJ2cHeader(headerBytes)) {
        val readResult = contentResolver.openInputStream(uri)?.use { stream ->
            AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
        } ?: BoundedReadResult.Empty
        return when (readResult) {
            BoundedReadResult.Empty -> throw IllegalArgumentException(emptyFileError)
            is BoundedReadResult.TooLarge -> throw AssetTooLargeStreamException(readResult.maxBytes)
            is BoundedReadResult.Success -> inspectRawJ2cForUpload(readResult.bytes, fileName)
        }
    }

    // Pass 1: Read original image bounds without allocating pixel memory.
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    contentResolver.openInputStream(uri)?.use { rawStream ->
        val bounded = BoundedInputStream(rawStream, maxBytes)
        try {
            val _ = BitmapFactory.decodeStream(bounded, null, boundsOpts)
        } catch (tooLarge: AssetTooLargeStreamException) {
            throw tooLarge
        } catch (err: Exception) {
            if (bounded.exceeded) throw AssetTooLargeStreamException(maxBytes)
            throw err
        }
        if (bounded.exceeded) throw AssetTooLargeStreamException(maxBytes)
    } ?: throw IllegalArgumentException(openImageError(fileName))

    val origW = boundsOpts.outWidth
    val origH = boundsOpts.outHeight
    if (origW <= 0 || origH <= 0) {
        throw IllegalArgumentException(decodeImageError(fileName))
    }

    val sampleSize = AssetUploadLogic.computeDecodeSampleSize(origW, origH, options.maxDimension)
    val (targetW, targetH) = J2kEncoder.computeTargetDimensions(
        width = origW,
        height = origH,
        maxDimension = options.maxDimension,
        resizeToPowerOfTwo = options.resizeToPowerOfTwo,
    )

    // Pass 2: Decode subsampled bitmap directly from ContentResolver with streaming byte cap.
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    var streamedBytes = 0L
    val decodedBitmap = contentResolver.openInputStream(uri)?.use { rawStream ->
        val bounded = BoundedInputStream(rawStream, maxBytes)
        val bmp = try {
            BitmapFactory.decodeStream(bounded, null, decodeOpts)
        } catch (tooLarge: AssetTooLargeStreamException) {
            throw tooLarge
        } catch (err: Exception) {
            if (bounded.exceeded) throw AssetTooLargeStreamException(maxBytes)
            throw err
        }
        if (bounded.exceeded) {
            if (bmp != null && !bmp.isRecycled) bmp.recycle()
            throw AssetTooLargeStreamException(maxBytes)
        }
        streamedBytes = bounded.bytesRead
        bmp
    } ?: throw IllegalArgumentException(decodeImageError(fileName))

    val sourceByteSize = (reportedByteSize ?: streamedBytes)
        .coerceIn(0L, Int.MAX_VALUE.toLong())
        .toInt()
    val (previewBitmap, components, interleaved) = buildPreviewAndExtractPixels(
        decodedBitmap = decodedBitmap,
        targetWidth = targetW,
        targetHeight = targetH,
    )
    return try {
        val inspection = AssetUploadLogic.encodeImagePixelsToJ2c(
            headerBytes = headerBytes,
            sourceByteSize = sourceByteSize,
            fileName = fileName,
            widthPx = targetW,
            heightPx = targetH,
            components = components,
            pixels = interleaved,
            options = options,
            sourceWidthPx = origW,
            sourceHeightPx = origH,
        )
        inspection to previewBitmap
    } catch (t: Throwable) {
        if (!previewBitmap.isRecycled) previewBitmap.recycle()
        throw t
    }
}

/**
 * Decode an Android image file (PNG/JPEG/WebP/BMP) or pass through an existing `.j2c` codestream,
 * producing an [AssetInspection.Image] populated with a Second Life JPEG2000 `.j2c` payload
 * (`<= 1024 px` power-of-two, lossless alpha) and an optional preview thumbnail.
 */
fun decodeAndEncodeImageForUpload(
    bytes: ByteArray,
    fileName: String,
    options: J2kEncodeOptions = J2kEncodeOptions(),
    decodeImageError: (String) -> String = { "Could not decode image file \"$it\"." },
): Pair<AssetInspection.Image, Bitmap?> {
    if (AssetUploadLogic.isRawJ2cHeader(bytes)) {
        return inspectRawJ2cForUpload(bytes, fileName)
    }

    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
    val origW = boundsOpts.outWidth
    val origH = boundsOpts.outHeight
    if (origW <= 0 || origH <= 0) {
        throw IllegalArgumentException(decodeImageError(fileName))
    }

    val sampleSize = AssetUploadLogic.computeDecodeSampleSize(origW, origH, options.maxDimension)
    val (targetW, targetH) = J2kEncoder.computeTargetDimensions(
        width = origW,
        height = origH,
        maxDimension = options.maxDimension,
        resizeToPowerOfTwo = options.resizeToPowerOfTwo,
    )
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decodedBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        ?: throw IllegalArgumentException(decodeImageError(fileName))

    val (previewBitmap, components, interleaved) = buildPreviewAndExtractPixels(
        decodedBitmap = decodedBitmap,
        targetWidth = targetW,
        targetHeight = targetH,
    )
    return try {
        val inspection = AssetUploadLogic.encodeImagePixelsToJ2c(
            headerBytes = bytes,
            sourceByteSize = bytes.size,
            fileName = fileName,
            widthPx = targetW,
            heightPx = targetH,
            components = components,
            pixels = interleaved,
            options = options,
            sourceWidthPx = origW,
            sourceHeightPx = origH,
        )
        inspection to previewBitmap
    } catch (t: Throwable) {
        if (!previewBitmap.isRecycled) previewBitmap.recycle()
        throw t
    }
}

/**
 * Transcode an embedded glTF/COLLADA texture (PNG, JPEG, WebP, or pass-through `.j2c`) into a
 * Second Life JPEG 2000 (`.j2c`) codestream (`<= 1024 px`, power-of-two) using bounded
 * `BitmapFactory` subsampling and [J2kEncoder.encode], recycling temporary bitmaps immediately.
 */
fun transcodeEmbeddedTextureToJ2c(
    bytes: ByteArray,
    index: Int = 0,
    options: J2kEncodeOptions = J2kEncodeOptions(),
): ByteArray {
    if (bytes.isEmpty() || AssetUploadLogic.isRawJ2cHeader(bytes)) {
        return bytes
    }

    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
    val origW = boundsOpts.outWidth
    val origH = boundsOpts.outHeight
    if (origW <= 0 || origH <= 0) {
        throw IllegalArgumentException(
            "Could not decode embedded texture #${index + 1} for mesh upload; disable texture inclusion or fix the source image.",
        )
    }

    val sampleSize = AssetUploadLogic.computeDecodeSampleSize(origW, origH, options.maxDimension)
    val (targetW, targetH) = J2kEncoder.computeTargetDimensions(
        width = origW,
        height = origH,
        maxDimension = options.maxDimension,
        resizeToPowerOfTwo = options.resizeToPowerOfTwo,
    )
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decodedBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        ?: throw IllegalArgumentException(
            "Could not decode embedded texture #${index + 1} for mesh upload; disable texture inclusion or fix the source image.",
        )

    var workingBitmap: Bitmap? = null
    val (components, interleaved) = try {
        workingBitmap = if (decodedBitmap.width != targetW || decodedBitmap.height != targetH) {
            decodedBitmap.scale(targetW, targetH).also { scaled ->
                if (scaled !== decodedBitmap && !decodedBitmap.isRecycled) {
                    decodedBitmap.recycle()
                }
            }
        } else {
            decodedBitmap
        }
        extractInterleavedPixels(workingBitmap)
    } finally {
        if (workingBitmap != null && !workingBitmap.isRecycled) {
            workingBitmap.recycle()
        }
        if (!decodedBitmap.isRecycled) {
            decodedBitmap.recycle()
        }
    }

    return J2kEncoder.encode(
        width = targetW,
        height = targetH,
        components = components,
        pixels = interleaved,
        options = options,
    ).bytes
}

/**
 * Decodes a picked image for upload with localized failure messages, keeping the
 * [AssetUploadScreen] composable inside its line-count ratchet ceiling.
 */
fun decodePickedImage(
    ctx: Context,
    uri: Uri,
    fileName: String,
    headerBytes: ByteArray,
    reportedSize: Long?,
    maxBytes: Long,
    options: J2kEncodeOptions = J2kEncodeOptions(),
): Pair<AssetInspection.Image, Bitmap?> = decodeAndEncodeImageFromUri(
    contentResolver = ctx.contentResolver,
    uri = uri,
    fileName = fileName,
    headerBytes = headerBytes,
    reportedByteSize = reportedSize,
    maxBytes = maxBytes,
    options = options,
    emptyFileError = ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")),
    openImageError = { name ->
        ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_open_image_file", "Could not open image file \\\"%1\$s\\\"."), name)
    },
    decodeImageError = { name ->
        ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_decode_image_file", "Could not decode image file \\\"%1\$s\\\"."), name)
    },
)
