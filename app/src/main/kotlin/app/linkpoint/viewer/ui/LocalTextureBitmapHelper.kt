package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Android bitmap preparation helpers for CameraX texture capture and session-scoped Local Textures.
 *
 * Enforces [AssetUploadLogic] power-of-two dimension caps (`<= 1024 px`, or `<= 256 px` on
 * `DeviceTier.CONSTRAINED` devices) before GPU upload or JPEG2000 encoding.
 */
internal object LocalTextureBitmapHelper {

    /**
     * Compute a power-of-two `inSampleSize` for center-square cropping so the shorter decoded edge
     * remains `>= targetMaxDimension` whenever possible while avoiding full-sensor allocations on
     * 12–48 MP camera frames.
     */
    fun computeInSampleSizeForSquareCrop(
        srcWidth: Int,
        srcHeight: Int,
        targetMaxDimension: Int,
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0) return 1
        val target = targetMaxDimension.coerceAtLeast(1)
        var sampleSize = 1
        while ((srcWidth / (sampleSize * 2)) >= target &&
            (srcHeight / (sampleSize * 2)) >= target
        ) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /**
     * Two-pass `inJustDecodeBounds` + `inSampleSize` decode of an encoded image byte array (such
     * as a CameraX JPEG frame) bounded to [targetMaxDimension] for square-crop preparation.
     */
    fun decodeSubsampledByteArray(
        bytes: ByteArray,
        targetMaxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    ): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val _ = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val clampedCap = targetMaxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
        val sampleSize = computeInSampleSizeForSquareCrop(
            srcWidth = bounds.outWidth,
            srcHeight = bounds.outHeight,
            targetMaxDimension = clampedCap,
        )
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    /**
     * Decode a compact UI thumbnail off the main thread using two-pass bounds probing so small
     * local textures stay crisp while large textures subsample down to roughly [targetSizePx].
     */
    fun decodeThumbnail(
        pngBytes: ByteArray,
        targetSizePx: Int = 128,
    ): Bitmap? = runCatching {
        if (pngBytes.isEmpty()) return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val _ = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val sampleSize = computeInSampleSizeForSquareCrop(
            srcWidth = bounds.outWidth,
            srcHeight = bounds.outHeight,
            targetMaxDimension = targetSizePx.coerceAtLeast(1),
        )
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, opts)
    }.getOrNull()

    /**
     * Center-crop [source] to a 1:1 square (after optional [rotationDegrees]) and scale to the
     * nearest power-of-two dimension capped at [maxDimension] (`<= 1024 px`) in a single
     * [Bitmap.Config.ARGB_8888] destination bitmap allocation without intermediate rotated or
     * cropped bitmaps.
     */
    fun cropSquareAndScalePot(
        source: Bitmap,
        rotationDegrees: Int = 0,
        maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    ): Bitmap {
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val side = min(srcW, srcH).coerceAtLeast(1)
        val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
        val (targetDim, _) = app.linkpoint.core.image.J2kEncoder.computeTargetDimensions(
            width = side,
            height = side,
            maxDimension = clampedCap,
            resizeToPowerOfTwo = true,
        )
        val normDeg = ((rotationDegrees % 360) + 360) % 360
        val scale = targetDim.toFloat() / side.toFloat()
        val matrix = Matrix().apply {
            val _ = postTranslate(-srcW / 2f, -srcH / 2f)
            if (normDeg != 0) {
                val _ = postRotate(normDeg.toFloat())
            }
            val _ = postScale(scale, scale)
            val _ = postTranslate(targetDim / 2f, targetDim / 2f)
        }
        val dst = createBitmap(targetDim, targetDim, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        Canvas(dst).drawBitmap(source, matrix, paint)
        return dst
    }

    /**
     * Resize [source] to power-of-two dimensions (`<= maxDimension` per axis) preserving aspect
     * ratio as closely as power-of-two allows, returning an ARGB_8888 bitmap.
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
        maxDimension: Int = registry.maxDimension,
    ): Pair<LocalTextureEntry, List<java.util.UUID>> {
        val effectiveCap = maxDimension.coerceIn(1, registry.maxDimension)
        val potBitmap = scaleToPowerOfTwo(bitmap, maxDimension = effectiveCap)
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
        maxDimension: Int = registry.maxDimension,
    ): Pair<LocalTextureEntry, List<java.util.UUID>>? {
        val effectiveCap = maxDimension.coerceIn(1, registry.maxDimension)
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            val _ = BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while ((bounds.outWidth / sampleSize) > effectiveCap * 2 ||
            (bounds.outHeight / sampleSize) > effectiveCap * 2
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
            val matrix = Matrix().apply { val _ = postRotate(orientationDeg.toFloat()) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (!decoded.isRecycled) decoded.recycle()
            }
        } else {
            decoded
        }
        return try {
            registerBitmap(registry, oriented, displayName, maxDimension = effectiveCap)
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
