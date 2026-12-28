package app.linkpoint.viewer.ui

import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import kotlin.math.roundToInt

/**
 * Analyzes an [ImageProxy] frame off the main thread without allocating full-frame bitmaps.
 * Supports both `YUV_420_888` (CameraX default) and `RGBA_8888`.
 * Caller MUST close [image] in a `finally` block.
 */
fun BuildStudioColorSamplerLogic.analyzeImageProxy(image: ImageProxy): CameraColorFrameSample? {
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    return when (image.format) {
        ImageFormat.YUV_420_888 -> analyzeYuvImageProxy(image, width, height)
        else -> analyzeRgbaImageProxy(image, width, height)
    }
}

private fun analyzeYuvImageProxy(
    image: ImageProxy,
    width: Int,
    height: Int,
): CameraColorFrameSample? {
    if (image.planes.size < 3) return null
    val yPlane = image.planes[0]
    val uPlane = image.planes[1]
    val vPlane = image.planes[2]
    val yBuf = yPlane.buffer
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer
    val yRowStride = yPlane.rowStride
    val yPixelStride = yPlane.pixelStride
    val uRowStride = uPlane.rowStride
    val uPixelStride = uPlane.pixelStride
    val vRowStride = vPlane.rowStride
    val vPixelStride = vPlane.pixelStride

    fun readYuvArgb(x: Int, y: Int): Int {
        val px = x.coerceIn(0, width - 1)
        val py = y.coerceIn(0, height - 1)
        val yIdx = py * yRowStride + px * yPixelStride
        val uvX = px ushr 1
        val uvY = py ushr 1
        val uIdx = uvY * uRowStride + uvX * uPixelStride
        val vIdx = uvY * vRowStride + uvX * vPixelStride
        if (yIdx !in 0 until yBuf.limit() || uIdx !in 0 until uBuf.limit() || vIdx !in 0 until vBuf.limit()) {
            return 0xFFFFFFFF.toInt()
        }
        val yVal = yBuf.get(yIdx).toInt() and 0xFF
        val uVal = uBuf.get(uIdx).toInt() and 0xFF
        val vVal = vBuf.get(vIdx).toInt() and 0xFF
        return BuildStudioColorSamplerLogic.yuvToArgb(yVal, uVal, vVal)
    }

    // Average a compact 9x9 center reticle region (radius 4)
    val cx = width / 2
    val cy = height / 2
    val radius = minOf(4, width / 4, height / 4)
    var sumR = 0L
    var sumG = 0L
    var sumB = 0L
    var count = 0
    for (dy in -radius..radius) {
        for (dx in -radius..radius) {
            val argb = readYuvArgb(cx + dx, cy + dy)
            sumR += (argb ushr 16) and 0xFF
            sumG += (argb ushr 8) and 0xFF
            sumB += argb and 0xFF
            count++
        }
    }
    val centerColor = if (count > 0) {
        SampledSrgbColor(
            r = (sumR.toFloat() / count / 255f).coerceIn(0f, 1f),
            g = (sumG.toFloat() / count / 255f).coerceIn(0f, 1f),
            b = (sumB.toFloat() / count / 255f).coerceIn(0f, 1f),
        )
    } else {
        SampledSrgbColor.WHITE
    }

    // Sample a 16x16 grid across the central 70% of the frame for dominant palette extraction
    val gridDim = 16
    val samples = IntArray(gridDim * gridDim)
    val startX = (width * 0.15f).roundToInt()
    val endX = (width * 0.85f).roundToInt().coerceAtLeast(startX + 1)
    val startY = (height * 0.15f).roundToInt()
    val endY = (height * 0.85f).roundToInt().coerceAtLeast(startY + 1)
    var idx = 0
    for (gy in 0 until gridDim) {
        val py = startY + ((endY - startY) * gy) / (gridDim - 1)
        for (gx in 0 until gridDim) {
            val px = startX + ((endX - startX) * gx) / (gridDim - 1)
            samples[idx++] = readYuvArgb(px, py)
        }
    }
    return CameraColorFrameSample(centerColor = centerColor, gridArgbSamples = samples)
}

private fun analyzeRgbaImageProxy(
    image: ImageProxy,
    width: Int,
    height: Int,
): CameraColorFrameSample? {
    if (image.planes.isEmpty()) return null
    val plane = image.planes[0]
    val buf = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride.coerceAtLeast(4)

    fun readRgbaArgb(x: Int, y: Int): Int {
        val px = x.coerceIn(0, width - 1)
        val py = y.coerceIn(0, height - 1)
        val base = py * rowStride + px * pixelStride
        if (base + 2 >= buf.limit()) return 0xFFFFFFFF.toInt()
        val r = buf.get(base).toInt() and 0xFF
        val g = buf.get(base + 1).toInt() and 0xFF
        val b = buf.get(base + 2).toInt() and 0xFF
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    val cx = width / 2
    val cy = height / 2
    val radius = minOf(4, width / 4, height / 4)
    var sumR = 0L
    var sumG = 0L
    var sumB = 0L
    var count = 0
    for (dy in -radius..radius) {
        for (dx in -radius..radius) {
            val argb = readRgbaArgb(cx + dx, cy + dy)
            sumR += (argb ushr 16) and 0xFF
            sumG += (argb ushr 8) and 0xFF
            sumB += argb and 0xFF
            count++
        }
    }
    val centerColor = if (count > 0) {
        SampledSrgbColor(
            r = (sumR.toFloat() / count / 255f).coerceIn(0f, 1f),
            g = (sumG.toFloat() / count / 255f).coerceIn(0f, 1f),
            b = (sumB.toFloat() / count / 255f).coerceIn(0f, 1f),
        )
    } else {
        SampledSrgbColor.WHITE
    }

    val gridDim = 16
    val samples = IntArray(gridDim * gridDim)
    val startX = (width * 0.15f).roundToInt()
    val endX = (width * 0.85f).roundToInt().coerceAtLeast(startX + 1)
    val startY = (height * 0.15f).roundToInt()
    val endY = (height * 0.85f).roundToInt().coerceAtLeast(startY + 1)
    var idx = 0
    for (gy in 0 until gridDim) {
        val py = startY + ((endY - startY) * gy) / (gridDim - 1)
        for (gx in 0 until gridDim) {
            val px = startX + ((endX - startX) * gx) / (gridDim - 1)
            samples[idx++] = readRgbaArgb(px, py)
        }
    }
    return CameraColorFrameSample(centerColor = centerColor, gridArgbSamples = samples)
}
