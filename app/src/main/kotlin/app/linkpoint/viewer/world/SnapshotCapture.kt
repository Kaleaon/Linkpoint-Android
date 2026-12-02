package app.linkpoint.viewer.world

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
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

/**
 * Captures 2D snapshots and 360-degree equirectangular panoramic snapshots (with Google Photo Sphere
 * `GPano` XMP metadata) from the Filament [SurfaceView] and saves them cleanly via [MediaStore]
 * into `Pictures/Linkpoint` (zero storage permissions required on Android 10+).
 */
object SnapshotCapture {

    /** Capture one RGBA bitmap from [surfaceView] using PixelCopy. */
    suspend fun captureSurfaceBitmap(surfaceView: SurfaceView, targetWidth: Int = 0, targetHeight: Int = 0): Bitmap? {
        val w = if (targetWidth > 0) targetWidth else surfaceView.width
        val h = if (targetHeight > 0) targetHeight else surfaceView.height
        if (w <= 0 || h <= 0 || !surfaceView.holder.surface.isValid) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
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
        return if (ok) bmp else { bmp.recycle(); null }
    }

    /** Save a standard 2D JPEG snapshot to `Pictures/Linkpoint` via MediaStore. Returns display filename or null. */
    suspend fun save2dSnapshot(context: Context, surfaceView: SurfaceView): String? {
        val bmp = captureSurfaceBitmap(surfaceView) ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val baos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 94, baos)
                saveJpegToMediaStore(context, baos.toByteArray(), "Linkpoint_${timestamp()}.jpg")
            } finally {
                bmp.recycle()
            }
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
                saveJpegToMediaStore(context, taggedJpeg, "Linkpoint_360_${timestamp()}.jpg")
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

    private fun saveJpegToMediaStore(context: Context, jpegBytes: ByteArray, fileName: String): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Linkpoint")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { it.write(jpegBytes) } ?: return null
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
