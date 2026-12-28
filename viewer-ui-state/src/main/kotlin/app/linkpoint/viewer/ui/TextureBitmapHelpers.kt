package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

const val DEFAULT_PROFILE_PREVIEW_MAX_PX = 256

fun TextureData.toUiBitmap(
    maxDimensionPx: Int = DEFAULT_PROFILE_PREVIEW_MAX_PX,
): Bitmap? {
    if (pixelFormat != TexturePixelFormat.RGBA8) return null
    if (levels.isEmpty() || width <= 0 || height <= 0) return null
    val targetPx = maxDimensionPx.coerceAtLeast(1)

    var firstValidLevel = -1
    var coveringLevel = -1
    var validLevelCount = 0
    for (levelIndex in levels.indices) {
        val raw = levels[levelIndex]
        val lw = levelWidth(levelIndex)
        val lh = levelHeight(levelIndex)
        val requiredBytes = lw.toLong() * lh.toLong() * 4L
        if (raw.isEmpty() || requiredBytes <= 0L || raw.size.toLong() < requiredBytes) continue
        if (firstValidLevel < 0) firstValidLevel = levelIndex
        validLevelCount += 1
        if (lw >= targetPx && lh >= targetPx) {
            coveringLevel = levelIndex
        }
    }
    val selectedLevel = if (coveringLevel >= 0) coveringLevel else firstValidLevel
    if (selectedLevel < 0) return null

    val raw = levels[selectedLevel]
    val lw = levelWidth(selectedLevel)
    val lh = levelHeight(selectedLevel)
    val rowBytes = lw * 4
    val totalBytes = rowBytes * lh
    val pixelBytes = if (isTopDown) {
        if (raw.size == totalBytes) raw else raw.copyOf(totalBytes)
    } else {
        ByteArray(totalBytes).also { flipped ->
            for (y in 0 until lh) {
                val srcOffset = (lh - 1 - y) * rowBytes
                raw.copyInto(flipped, destinationOffset = y * rowBytes, startIndex = srcOffset, endIndex = srcOffset + rowBytes)
            }
        }
    }

    return runCatching {
        val bmp = createBitmap(lw, lh)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(pixelBytes))
        if (validLevelCount == 1 && max(lw, lh) > targetPx) {
            val scale = targetPx.toFloat() / max(lw, lh).toFloat()
            val dstW = (lw * scale).roundToInt().coerceIn(1, targetPx)
            val dstH = (lh * scale).roundToInt().coerceIn(1, targetPx)
            val scaled = bmp.scale(dstW, dstH)
            if (scaled !== bmp && !bmp.isRecycled) {
                bmp.recycle()
            }
            scaled
        } else {
            bmp
        }
    }.getOrNull()
}
