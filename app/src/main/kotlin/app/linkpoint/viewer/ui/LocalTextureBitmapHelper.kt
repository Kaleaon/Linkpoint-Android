package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Android bitmap preparation helpers for CameraX texture capture and session-scoped Local Textures.
 *
 * Enforces [AssetUploadLogic] power-of-two dimension caps (`<= 1024 px`) before GPU upload or
 * JPEG2000 encoding.
 */
internal object LocalTextureBitmapHelper {

    /**
     * Center-crop [source] to a 1:1 square (after optional [rotationDegrees]) and scale to the
     * nearest power-of-two dimension capped at [maxDimension] (`<= 1024 px`).
     */
    fun cropSquareAndScalePot(
        source: Bitmap,
        rotationDegrees: Int = 0,
        maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    ): Bitmap {
        val rotated = if (rotationDegrees % 360 != 0) {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        } else {
            source
        }
        val side = min(rotated.width, rotated.height).coerceAtLeast(1)
        val left = (rotated.width - side) / 2
        val top = (rotated.height - side) / 2
        val cropped = if (left == 0 && top == 0 && rotated.width == side && rotated.height == side) {
            rotated
        } else {
            Bitmap.createBitmap(rotated, left, top, side, side).also {
                if (rotated !== source && !rotated.isRecycled) rotated.recycle()
            }
        }
        val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
        val (targetDim, _) = app.linkpoint.core.image.J2kEncoder.computeTargetDimensions(
            width = side,
            height = side,
            maxDimension = clampedCap,
            resizeToPowerOfTwo = true,
        )
        return if (cropped.width == targetDim && cropped.height == targetDim) {
            if (cropped === source) cropped.copy(Bitmap.Config.ARGB_8888, false) else cropped
        } else {
            cropped.scale(targetDim, targetDim, filter = true).also {
                if (cropped !== source && !cropped.isRecycled) cropped.recycle()
            }
        }
    }

    /**
     * Resize [source] to power-of-two dimensions (`<= 1024 px` per axis) preserving aspect ratio
     * as closely as power-of-two allows, returning an ARGB_8888 bitmap.
     */
    fun scaleToPowerOfTwo(
        source: Bitmap,
        maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    ): Bitmap {
        val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
        val (targetW, targetH) = app.linkpoint.core.image.J2kEncoder.computeTargetDimensions(
            width = source.width,
            height = source.height,
            maxDimension = clampedCap,
            resizeToPowerOfTwo = true,
        )
        val scaled = if (source.width == targetW && source.height == targetH) {
            source
        } else {
            source.scale(targetW, targetH, filter = true)
        }
        return if (scaled.config == Bitmap.Config.ARGB_8888) {
            if (scaled === source) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
        } else {
            scaled.copy(Bitmap.Config.ARGB_8888, false).also {
                if (scaled !== source && !scaled.isRecycled) scaled.recycle()
            }
        }
    }

    /**
     * Convert an ARGB_8888 [bitmap] into Second Life bottom-up RGBA8 bytes (`v = 0` at row 0),
     * PNG bytes for upload promotion/thumbnails, and an alpha presence flag.
     */
    fun registerBitmap(
        registry: LocalTextureRegistry,
        bitmap: Bitmap,
        displayName: String,
        maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    ): Pair<LocalTextureEntry, List<java.util.UUID>> {
        val potBitmap = scaleToPowerOfTwo(bitmap, maxDimension = maxDimension)
        try {
            val w = potBitmap.width
            val h = potBitmap.height
            val argb = IntArray(w * h)
            potBitmap.getPixels(argb, 0, w, 0, 0, w, h)
            val rgbaBottomUp = ByteArray(w * h * 4)
            var hasAlpha = false
            for (y in 0 until h) {
                val srcRow = (h - 1 - y) * w
                val dstRow = y * w
                for (x in 0 until w) {
                    val p = argb[srcRow + x]
                    val a = (p ushr 24) and 0xFF
                    if (a < 255) hasAlpha = true
                    val outIdx = (dstRow + x) * 4
                    rgbaBottomUp[outIdx] = ((p ushr 16) and 0xFF).toByte()
                    rgbaBottomUp[outIdx + 1] = ((p ushr 8) and 0xFF).toByte()
                    rgbaBottomUp[outIdx + 2] = (p and 0xFF).toByte()
                    rgbaBottomUp[outIdx + 3] = a.toByte()
                }
            }
            val pngStream = ByteArrayOutputStream()
            val _ = potBitmap.compress(Bitmap.CompressFormat.PNG, 100, pngStream)
            return registry.register(
                displayName = displayName,
                width = w,
                height = h,
                rgbaBottomUp = rgbaBottomUp,
                hasAlpha = hasAlpha,
                pngBytes = pngStream.toByteArray(),
            )
        } finally {
            if (!potBitmap.isRecycled) potBitmap.recycle()
        }
    }

    /**
     * Decode a user-picked [uri] safely with bounded subsampling and register it in [registry].
     */
    fun registerUri(
        context: Context,
        registry: LocalTextureRegistry,
        uri: Uri,
        displayName: String,
    ): Pair<LocalTextureEntry, List<java.util.UUID>>? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            val _ = BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while ((bounds.outWidth / sampleSize) > LocalTextureRegistry.MAX_DIMENSION * 2 ||
            (bounds.outHeight / sampleSize) > LocalTextureRegistry.MAX_DIMENSION * 2
        ) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val orientationDeg = runCatching {
            resolver.openInputStream(uri)?.use { exifStream ->
                when (ExifInterface(exifStream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)

        val oriented = if (orientationDeg != 0) {
            val matrix = Matrix().apply { postRotate(orientationDeg.toFloat()) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (!decoded.isRecycled) decoded.recycle()
            }
        } else {
            decoded
        }
        return try {
            registerBitmap(registry, oriented, displayName)
        } finally {
            if (!oriented.isRecycled) oriented.recycle()
        }
    }

    /** Compress a prepared [bitmap] to PNG bytes for feeding into Upload Studio's J2K encoder. */
    fun encodeBitmapToPngBytes(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        val _ = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}
