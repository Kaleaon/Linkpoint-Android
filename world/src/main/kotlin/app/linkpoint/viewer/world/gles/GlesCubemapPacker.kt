package app.linkpoint.viewer.world.gles

import app.linkpoint.core.env.DynamicCubemap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Pure-JVM cubemap face packer for OpenGL ES 3.0 `GL_TEXTURE_CUBE_MAP` uploads in
 * `GL_R11F_G11F_B10F` (`GL_RGB`, `GL_UNSIGNED_INT_10F_11F_11F_REV`) format, plus a
 * `GL_RGBA8` (`GL_RGBA`, `GL_UNSIGNED_BYTE`) fallback converter.
 */
internal object GlesCubemapPacker {
    class PackedCubemap(
        val size: Int,
        val levels: Int,
        val r11g11b10fFaces: Array<Array<ByteBuffer>>,
    ) {
        fun levelSize(level: Int): Int = size shr level
    }

    /** Packs all 6 faces across all mip levels of [cubemap] into native-order `R11F_G11F_B10F` buffers. */
    fun packR11G11B10F(cubemap: DynamicCubemap.Cubemap): PackedCubemap {
        val faces = Array(cubemap.levels) { level ->
            Array(DynamicCubemap.FACE_COUNT) { face ->
                cubemap.faceBuffer(level, face)
            }
        }
        return PackedCubemap(size = cubemap.size, levels = cubemap.levels, r11g11b10fFaces = faces)
    }

    /**
     * Converts a native-order `R11F_G11F_B10F` face buffer into a `GL_RGBA8` (`GL_UNSIGNED_BYTE`)
     * fallback buffer, clamping linear radiance to `[0, 1]`. Does not mutate [src]'s position.
     */
    fun unpackR11G11B10FToRgba8(
        src: ByteBuffer,
        texelCount: Int,
        dst: ByteBuffer = ByteBuffer.allocateDirect(texelCount * 4).order(ByteOrder.nativeOrder()),
    ): ByteBuffer {
        val bytes = texelCount * 4
        require(src.remaining() >= bytes) { "src remaining ${src.remaining()} < required $bytes" }
        require(dst.capacity() >= bytes) { "dst capacity ${dst.capacity()} < required $bytes" }
        val view = src.duplicate().order(ByteOrder.nativeOrder())
        val _ = dst.order(ByteOrder.nativeOrder())
        val _ = dst.clear()
        val _ = dst.limit(bytes)
        for (i in 0 until texelCount) {
            val rgb = DynamicCubemap.unpackPixel(view.getInt())
            val r = (rgb[0].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val g = (rgb[1].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val b = (rgb[2].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val _ = dst.put(r.toByte())
            val _ = dst.put(g.toByte())
            val _ = dst.put(b.toByte())
            val _ = dst.put(255.toByte())
        }
        val _ = dst.flip()
        return dst
    }

    /** Packs one face of [cubemap] directly into `GL_RGBA8` bytes (convenience for tests). */
    fun packFaceRgba8(cubemap: DynamicCubemap.Cubemap, level: Int, face: Int): ByteBuffer {
        val r11 = cubemap.faceBuffer(level, face)
        val s = cubemap.levelSize(level)
        return unpackR11G11B10FToRgba8(r11, s * s)
    }
}
