package app.linkpoint.viewer.world

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import app.linkpoint.core.image.EquirectangularStitcher
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

import android.net.Uri
import android.graphics.BitmapFactory
import android.util.Base64
import kotlin.math.roundToInt

enum class SnapshotFormat(val label: String, val mime: String, val ext: String) {
    JPEG("JPEG", "image/jpeg", "jpg"),
    PNG("PNG", "image/png", "png"),
}

enum class SnapshotResolution(val label: String, val width: Int, val height: Int) {
    NATIVE("Screen", 0, 0),
    HD_1080P("1080p", 1920, 1080),
    SQUARE_1080("1:1 Square", 1080, 1080),
    HI_RES_2K("Hi-Res 2K", 2048, 2048),
}

data class CapturedSnapshot(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val thumbnailDataUri: String,
    val mimeType: String = "image/jpeg",
    val sourceLabel: String = "3D Viewport Snapshot",
)

/**
 * Captures 2D snapshots and 360-degree equirectangular panoramic snapshots (with Google Photo Sphere
 * `GPano` XMP metadata) from the Filament [SurfaceView] and saves them cleanly via [MediaStore]
 * into `Pictures/Linkpoint` (zero storage permissions required on Android 10+).
 */
object SnapshotCapture {

    private const val MAX_ENDPOINT_THUMBNAIL_RAW_BYTES = 28 * 1024

    /** Capture one RGBA bitmap from [surfaceView] using PixelCopy. */
    suspend fun captureSurfaceBitmap(surfaceView: SurfaceView, targetWidth: Int = 0, targetHeight: Int = 0): Bitmap? {
        val srcW = surfaceView.width
        val srcH = surfaceView.height
        if (srcW <= 0 || srcH <= 0 || !surfaceView.holder.surface.isValid) return null
        val bmp = createBitmap(srcW, srcH)
        val ok = suspendCancellableCoroutine<Boolean> { cont ->
            try {
                PixelCopy.request(
                    surfaceView,
                    bmp,
                    { code -> cont.resume(code == PixelCopy.SUCCESS) },
                    Handler(Looper.getMainLooper()),
                )
            } catch (_: Exception) {
                cont.resume(false)
            }
        }
        if (!ok) {
            bmp.recycle()
            return null
        }
        if (targetWidth > 0 && targetHeight > 0 && (targetWidth != srcW || targetHeight != srcH)) {
            val scaled = bmp.scale(targetWidth, targetHeight)
            if (scaled !== bmp) bmp.recycle()
            return scaled
        }
        return bmp
    }

    /** Capture a 2D snapshot as encoded image bytes ([SnapshotFormat.JPEG] or [SnapshotFormat.PNG]). */
    suspend fun capture2dBytes(
        surfaceView: SurfaceView,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
    ): ByteArray? {
        val bmp = captureSurfaceBitmap(surfaceView, resolution.width, resolution.height) ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val baos = ByteArrayOutputStream()
                val compressFormat = when (format) {
                    SnapshotFormat.JPEG -> Bitmap.CompressFormat.JPEG
                    SnapshotFormat.PNG -> Bitmap.CompressFormat.PNG
                }
                bmp.compress(compressFormat, 95, baos)
                baos.toByteArray()
            } finally {
                bmp.recycle()
            }
        }
    }

    /**
     * Capture the live 3D viewport as both a high-resolution shareable JPEG (`<= 1280px` edge)
     * and a compact inline JPEG thumbnail data URI (`<= 28 KB` raw) suitable for bug reports.
     */
    suspend fun captureBugReportSnapshot(
        surfaceView: SurfaceView,
        maxEdgePx: Int = 1280,
        quality: Int = 82,
        thumbnailMaxEdgePx: Int = 320,
        thumbnailQuality: Int = 58,
    ): CapturedSnapshot? {
        val bmp = captureSurfaceBitmap(surfaceView) ?: return null
        return prepareSnapshotFromBitmap(
            bitmap = bmp,
            recycleSource = true,
            maxEdgePx = maxEdgePx,
            quality = quality,
            thumbnailMaxEdgePx = thumbnailMaxEdgePx,
            thumbnailQuality = thumbnailQuality,
            sourceLabel = "Live 3D Viewport",
        )
    }

    /**
     * Decode a user-selected Photo Picker (`PickVisualMedia`) URI into a shareable JPEG + compact
     * endpoint thumbnail without requiring broad storage permissions.
     */
    suspend fun loadSnapshotFromUri(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = 1280,
        quality: Int = 82,
    ): CapturedSnapshot? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: return@withContext null
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return@withContext null
        var sampleSize = 1
        while (maxOf(srcW / sampleSize, srcH / sampleSize) > maxEdgePx * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, opts)
        } ?: return@withContext null
        prepareSnapshotFromBitmap(
            bitmap = decoded,
            recycleSource = true,
            maxEdgePx = maxEdgePx,
            quality = quality,
            sourceLabel = "Attached Image",
        )
    }

    suspend fun prepareSnapshotFromBitmap(
        bitmap: Bitmap,
        recycleSource: Boolean = false,
        maxEdgePx: Int = 1280,
        quality: Int = 82,
        thumbnailMaxEdgePx: Int = 320,
        thumbnailQuality: Int = 58,
        sourceLabel: String = "3D Viewport Snapshot",
    ): CapturedSnapshot? = withContext(Dispatchers.Default) {
        var displayBmp: Bitmap? = null
        var thumbBmp: Bitmap? = null
        try {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return@withContext null
            displayBmp = scaleDownPreservingAspect(bitmap, maxEdgePx)
            val fullBytes = compressJpeg(displayBmp, quality)

            var edge = thumbnailMaxEdgePx
            var q = thumbnailQuality
            var thumbBytes = ByteArray(0)
            while (edge >= 120) {
                val candidate = scaleDownPreservingAspect(displayBmp, edge)
                if (thumbBmp !== candidate && thumbBmp != null && thumbBmp !== displayBmp && thumbBmp !== bitmap) {
                    thumbBmp.recycle()
                }
                thumbBmp = candidate
                thumbBytes = compressJpeg(candidate, q)
                if (thumbBytes.size <= MAX_ENDPOINT_THUMBNAIL_RAW_BYTES) break
                if (q > 42) {
                    q -= 10
                } else {
                    edge = (edge * 3) / 4
                }
            }
            val thumbDataUri = if (thumbBytes.isNotEmpty()) {
                "data:image/jpeg;base64," + Base64.encodeToString(thumbBytes, Base64.NO_WRAP)
            } else {
                ""
            }
            CapturedSnapshot(
                jpegBytes = fullBytes,
                width = displayBmp.width,
                height = displayBmp.height,
                thumbnailDataUri = thumbDataUri,
                mimeType = "image/jpeg",
                sourceLabel = sourceLabel,
            )
        } finally {
            if (thumbBmp != null && thumbBmp !== displayBmp && thumbBmp !== bitmap && !thumbBmp.isRecycled) {
                thumbBmp.recycle()
            }
            if (displayBmp != null && displayBmp !== bitmap && !displayBmp.isRecycled) {
                displayBmp.recycle()
            }
            if (recycleSource && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun scaleDownPreservingAspect(src: Bitmap, maxEdgePx: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (maxEdgePx <= 0 || longest <= maxEdgePx) return src
        val ratio = maxEdgePx.toFloat() / longest.toFloat()
        val dstW = (w * ratio).roundToInt().coerceAtLeast(1)
        val dstH = (h * ratio).roundToInt().coerceAtLeast(1)
        return src.scale(dstW, dstH)
    }

    private fun compressJpeg(bmp: Bitmap, quality: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(25, 100), baos)
        return baos.toByteArray()
    }

    /** Save an already-encoded JPEG snapshot into `Pictures/Linkpoint` via MediaStore. */
    suspend fun saveJpegBytesToPictures(
        context: Context,
        jpegBytes: ByteArray,
        fileName: String = "Linkpoint_${timestamp()}.jpg",
    ): String? = saveSnapshotBytesToPictures(
        context = context,
        imageBytes = jpegBytes,
        format = SnapshotFormat.JPEG,
        fileName = fileName,
    )

    /** Save already-encoded 2D snapshot bytes ([SnapshotFormat.JPEG] or [SnapshotFormat.PNG]) into `Pictures/Linkpoint`. */
    suspend fun saveSnapshotBytesToPictures(
        context: Context,
        imageBytes: ByteArray,
        format: SnapshotFormat,
        fileName: String = "Linkpoint_${timestamp()}.${format.ext}",
    ): String? = withContext(Dispatchers.IO) {
        saveImageToMediaStore(
            context = context,
            imageBytes = imageBytes,
            fileName = fileName,
            mimeType = format.mime,
        )
    }

    /** Save a 2D JPEG or PNG snapshot to `Pictures/Linkpoint` via MediaStore. Returns display filename or null. */
    suspend fun save2dSnapshot(
        context: Context,
        surfaceView: SurfaceView,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
    ): String? {
        val bytes = capture2dBytes(surfaceView, format, resolution) ?: return null
        return withContext(Dispatchers.IO) {
            saveImageToMediaStore(
                context = context,
                imageBytes = bytes,
                fileName = "Linkpoint_${timestamp()}.${format.ext}",
                mimeType = format.mime,
            )
        }
    }

    /**
     * Stitch 6 captured square cubemap bitmaps (`+X, -X, +Y, -Y, +Z, -Z`) into a 2:1
     * equirectangular JPEG with Google Photo Sphere (`GPano`) XMP metadata and save via MediaStore.
     */
    suspend fun stitchAndSave360Panorama(
        context: Context,
        faces: Array<Bitmap>,
        outWidth: Int = 2048,
        outHeight: Int = 1024,
    ): String? = withContext(Dispatchers.Default) {
        if (faces.size != 6) return@withContext null
        try {
            val faceSize = minOf(faces[0].width, faces[0].height).coerceAtLeast(16)
            val rgbaFaces = Array(6) { idx -> bitmapCenterSquareToRgba(faces[idx], faceSize) }
            val stitchedRgba = EquirectangularStitcher.stitch(rgbaFaces.toList(), faceSize, outWidth, outHeight)
            val pixels = IntArray(outWidth * outHeight)
            var p = 0
            for (i in pixels.indices) {
                val r = stitchedRgba[p++].toInt() and 0xFF
                val g = stitchedRgba[p++].toInt() and 0xFF
                val b = stitchedRgba[p++].toInt() and 0xFF
                val a = stitchedRgba[p++].toInt() and 0xFF
                pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            val eqBmp = Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888)
            val rawJpeg = ByteArrayOutputStream().use { baos ->
                eqBmp.compress(Bitmap.CompressFormat.JPEG, 92, baos)
                eqBmp.recycle()
                baos.toByteArray()
            }
            val xmp = EquirectangularStitcher.buildGpanoXmp(outWidth, outHeight)
            val taggedJpeg = EquirectangularStitcher.injectXmpIntoJpeg(rawJpeg, xmp)
            withContext(Dispatchers.IO) {
                saveImageToMediaStore(context, taggedJpeg, "Linkpoint_360_${timestamp()}.jpg", "image/jpeg")
            }
        } finally {
            for (f in faces) {
                if (!f.isRecycled) f.recycle()
            }
        }
    }

    private fun bitmapCenterSquareToRgba(bmp: Bitmap, size: Int): ByteArray {
        val x0 = ((bmp.width - size) / 2).coerceAtLeast(0)
        val y0 = ((bmp.height - size) / 2).coerceAtLeast(0)
        val pixels = IntArray(size * size)
        bmp.getPixels(pixels, 0, size, x0, y0, size, size)
        val out = ByteArray(size * size * 4)
        var dst = 0
        for (px in pixels) {
            out[dst++] = ((px ushr 16) and 0xFF).toByte()
            out[dst++] = ((px ushr 8) and 0xFF).toByte()
            out[dst++] = (px and 0xFF).toByte()
            out[dst++] = ((px ushr 24) and 0xFF).toByte()
        }
        return out
    }

    private fun saveImageToMediaStore(
        context: Context,
        imageBytes: ByteArray,
        fileName: String,
        mimeType: String,
    ): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Linkpoint")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { it.write(imageBytes) } ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return fileName
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
}
