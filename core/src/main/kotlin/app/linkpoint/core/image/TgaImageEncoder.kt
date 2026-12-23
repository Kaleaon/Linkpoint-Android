package app.linkpoint.core.image

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Pure-Kotlin uncompressed true-color Type 2 TGA (Truevision Targa) encoder.
 *
 * Encodes [TextureData] mip level 0 ([TexturePixelFormat.RGBA8]) into a standard bottom-left
 * origin Type 2 TGA stream:
 * - 32-bit BGRA with 8-bit alpha descriptor (`0x08`) when [TextureData.hasAlpha] is `true`.
 * - 24-bit BGR with 0-bit alpha descriptor (`0x00`) when [TextureData.hasAlpha] is `false`.
 *
 * Handles both standard bottom-up SL [TextureData] (`isTopDown == false`, row 0 = bottom)
 * and top-down [TextureData] (`isTopDown == true`, row 0 = top), always emitting upright
 * bottom-left-origin TGA rows.
 */
object TgaImageEncoder {
    private const val HEADER_BYTES = 18
    private const val IMAGE_TYPE_UNCOMPRESSED_TRUE_COLOR = 2
    private const val MAX_TGA_DIMENSION = 65_535
    private const val DESCRIPTOR_ALPHA_8_BOTTOM_LEFT = 0x08
    private const val DESCRIPTOR_OPAQUE_BOTTOM_LEFT = 0x00

    /**
     * Encode [data] mip level 0 into [output] as an uncompressed Type 2 TGA stream.
     *
     * @throws IllegalArgumentException if [data] is not [TexturePixelFormat.RGBA8], has invalid
     *   dimensions (`<= 0` or `> 65535`), or has a missing/truncated level-0 RGBA8 buffer.
     */
    fun encode(data: TextureData, output: OutputStream) {
        require(data.pixelFormat == TexturePixelFormat.RGBA8) {
            "TgaImageEncoder only supports RGBA8 textures (got ${data.pixelFormat})"
        }
        val width = data.width
        val height = data.height
        require(width in 1..MAX_TGA_DIMENSION && height in 1..MAX_TGA_DIMENSION) {
            "TGA dimensions out of range: ${width}x$height"
        }
        val rgba = data.levels.firstOrNull()
            ?: throw IllegalArgumentException("TextureData has no mip level 0 buffer")
        val requiredBytes = width.toLong() * height.toLong() * 4L
        require(rgba.size.toLong() >= requiredBytes) {
            "TextureData level 0 buffer too small: ${rgba.size} < $requiredBytes"
        }

        val includeAlpha = data.hasAlpha
        val bytesPerPixel = if (includeAlpha) 4 else 3
        val header = ByteArray(HEADER_BYTES)
        header[2] = IMAGE_TYPE_UNCOMPRESSED_TRUE_COLOR.toByte()
        header[12] = (width and 0xFF).toByte()
        header[13] = ((width ushr 8) and 0xFF).toByte()
        header[14] = (height and 0xFF).toByte()
        header[15] = ((height ushr 8) and 0xFF).toByte()
        header[16] = (bytesPerPixel * 8).toByte()
        header[17] = (if (includeAlpha) DESCRIPTOR_ALPHA_8_BOTTOM_LEFT else DESCRIPTOR_OPAQUE_BOTTOM_LEFT).toByte()
        output.write(header)

        val rowBuffer = ByteArray(width * bytesPerPixel)
        val srcStride = width * 4
        for (y in 0 until height) {
            // TGA bottom-left origin expects row 0 at the bottom.
            // Bottom-up TextureData already stores row 0 at the bottom; top-down TextureData
            // stores row 0 at the top and must be flipped vertically.
            val srcRow = if (data.isTopDown) height - 1 - y else y
            var srcOffset = srcRow * srcStride
            var dstOffset = 0
            if (includeAlpha) {
                for (x in 0 until width) {
                    rowBuffer[dstOffset] = rgba[srcOffset + 2] // B
                    rowBuffer[dstOffset + 1] = rgba[srcOffset + 1] // G
                    rowBuffer[dstOffset + 2] = rgba[srcOffset] // R
                    rowBuffer[dstOffset + 3] = rgba[srcOffset + 3] // A
                    srcOffset += 4
                    dstOffset += 4
                }
            } else {
                for (x in 0 until width) {
                    rowBuffer[dstOffset] = rgba[srcOffset + 2] // B
                    rowBuffer[dstOffset + 1] = rgba[srcOffset + 1] // G
                    rowBuffer[dstOffset + 2] = rgba[srcOffset] // R
                    srcOffset += 4
                    dstOffset += 3
                }
            }
            output.write(rowBuffer)
        }
    }

    /** Convenience helper returning the encoded Type 2 TGA bytes. */
    fun encodeToByteArray(data: TextureData): ByteArray {
        val bytesPerPixel = if (data.hasAlpha) 4 else 3
        val estimatedSize = (HEADER_BYTES.toLong() + data.width.toLong() * data.height.toLong() * bytesPerPixel)
            .coerceIn(HEADER_BYTES.toLong(), Int.MAX_VALUE.toLong())
            .toInt()
        val out = ByteArrayOutputStream(estimatedSize)
        encode(data, out)
        return out.toByteArray()
    }
}
