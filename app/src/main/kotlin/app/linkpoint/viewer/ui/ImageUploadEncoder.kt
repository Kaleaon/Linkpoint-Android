package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder

/**
 * Android-side texture preparation bridge for [J2kEncoder]: decodes PNG, JPEG, WebP, or BMP
 * inputs with [BitmapFactory], resizes to valid Second Life power-of-two bounds up to 1024×1024,
 * and encodes a pure-Kotlin reversible 5/3 JPEG 2000 codestream. Already-valid J2K/JP2 inputs
 * are verified through [J2kDecoder.decode] and passed through unchanged.
 */
object ImageUploadEncoder {
    private fun isJ2kOrJp2(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        // Raw J2K codestream SOC marker (0xFF4F)
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0x4F.toByte()) return true
        // JP2 signature box: 00 00 00 0C 6A 50 20 20
        if (bytes.size >= 12 &&
            bytes[4] == 0x6A.toByte() &&
            bytes[5] == 0x50.toByte() &&
            bytes[6] == 0x20.toByte() &&
            bytes[7] == 0x20.toByte()
        ) {
            return true
        }
        return false
    }

    /**
     * Converts [rawBytes] into a Second Life-ready JPEG 2000 codestream.
     * Throws [IllegalArgumentException] if the input cannot be decoded as a supported image format.
     */
    fun encodeToJ2k(
        rawBytes: ByteArray,
        maxDimension: Int = J2kEncoder.MAX_SL_TEXTURE_DIMENSION,
    ): ByteArray {
        require(rawBytes.isNotEmpty()) { "Image payload is empty." }
        if (isJ2kOrJp2(rawBytes)) {
            // Verify the codestream decodes cleanly before charging an upload fee.
            J2kDecoder.decode(rawBytes)
            return rawBytes
        }

        val decoded =
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                ?: throw IllegalArgumentException(
                    "Could not decode image. Use PNG, JPEG, WebP, or JPEG 2000 (.j2k/.jp2).",
                )

        var working = decoded
        try {
            val (targetW, targetH) =
                J2kEncoder.targetPowerOfTwoDimensions(
                    width = working.width,
                    height = working.height,
                    maxDimension = maxDimension,
                )
            if (working.width != targetW || working.height != targetH) {
                val scaled = working.scale(targetW, targetH)
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            }
            if (working.config != Bitmap.Config.ARGB_8888) {
                val converted =
                    working.copy(Bitmap.Config.ARGB_8888, false)
                        ?: throw IllegalArgumentException("Could not convert image to RGBA pixel buffer.")
                if (converted !== working) {
                    working.recycle()
                    working = converted
                }
            }

            val w = working.width
            val h = working.height
            val argb = IntArray(w * h)
            working.getPixels(argb, 0, w, 0, 0, w, h)

            val rgba = ByteArray(w * h * 4)
            var hasTransparency = false
            var dst = 0
            for (px in argb) {
                val a = (px ushr 24) and 0xFF
                if (a != 0xFF) hasTransparency = true
                rgba[dst] = ((px ushr 16) and 0xFF).toByte()
                rgba[dst + 1] = ((px ushr 8) and 0xFF).toByte()
                rgba[dst + 2] = (px and 0xFF).toByte()
                rgba[dst + 3] = a.toByte()
                dst += 4
            }
            return J2kEncoder.encodeRgba(
                rgba = rgba,
                width = w,
                height = h,
                stripOpaqueAlpha = !hasTransparency,
            )
        } finally {
            if (!working.isRecycled) {
                working.recycle()
            }
        }
    }
}
