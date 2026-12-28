package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer

/** Low-level OpenGL ES texture calls, injectable for pure-JVM upload failure testing. */
interface GlesTextureGlOps {
    val supportsEs3StorageAndPbo: Boolean
        get() = false

    fun glGenTexture(): Int
    fun glDeleteTexture(glId: Int)
    fun glActiveTexture(texture: Int)
    fun glBindTexture(target: Int, texture: Int)
    fun glTexParameteri(target: Int, pname: Int, param: Int)
    fun glTexParameterf(target: Int, pname: Int, param: Float) = Unit
    fun glPixelStorei(pname: Int, param: Int)
    fun glTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    )
    fun glTexStorage2D(
        target: Int,
        levels: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
    ) = Unit
    fun glTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    ) = Unit
    fun glTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        offset: Int,
    ) = Unit
    fun glCompressedTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        imageSize: Int,
        data: ByteBuffer,
    )
    fun glCompressedTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        data: ByteBuffer,
    ) = Unit
    fun glCompressedTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        offset: Int,
    ) = Unit
    fun glGenBuffer(): Int = 0
    fun glDeleteBuffer(bufferId: Int) = Unit
    fun glBindBuffer(target: Int, buffer: Int) = Unit
    fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) = Unit
    fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) = Unit
    fun glMapBufferRange(target: Int, offset: Int, length: Int, access: Int): ByteBuffer? = null
    fun glUnmapBuffer(target: Int): Boolean = false
    fun glGenerateMipmap(target: Int)
    fun glGetError(): Int
}

internal object DefaultGlesTextureGlOps : GlesTextureGlOps {
    override val supportsEs3StorageAndPbo: Boolean = true

    override fun glGenTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    override fun glDeleteTexture(glId: Int) {
        GLES20.glDeleteTextures(1, intArrayOf(glId), 0)
    }

    override fun glActiveTexture(texture: Int) {
        GLES20.glActiveTexture(texture)
    }

    override fun glBindTexture(target: Int, texture: Int) {
        GLES20.glBindTexture(target, texture)
    }

    override fun glTexParameteri(target: Int, pname: Int, param: Int) {
        GLES20.glTexParameteri(target, pname, param)
    }

    override fun glTexParameterf(target: Int, pname: Int, param: Float) {
        GLES20.glTexParameterf(target, pname, param)
    }

    override fun glPixelStorei(pname: Int, param: Int) {
        GLES20.glPixelStorei(pname, param)
    }

    override fun glTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    ) {
        GLES20.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels)
    }

    override fun glTexStorage2D(
        target: Int,
        levels: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
    ) {
        GLES30.glTexStorage2D(target, levels, internalFormat, width, height)
    }

    override fun glTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    ) {
        GLES20.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels)
    }

    override fun glTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        offset: Int,
    ) {
        check(offset == 0) { "Android GLES20.glTexSubImage2D Java binding only supports PBO offset 0" }
        GLES20.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, null)
    }

    override fun glCompressedTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        imageSize: Int,
        data: ByteBuffer,
    ) {
        GLES20.glCompressedTexImage2D(target, level, internalFormat, width, height, border, imageSize, data)
    }

    override fun glCompressedTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        data: ByteBuffer,
    ) {
        GLES20.glCompressedTexSubImage2D(target, level, xoffset, yoffset, width, height, format, imageSize, data)
    }

    override fun glCompressedTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        offset: Int,
    ) {
        check(offset == 0) { "Android GLES20.glCompressedTexSubImage2D Java binding only supports PBO offset 0" }
        GLES20.glCompressedTexSubImage2D(target, level, xoffset, yoffset, width, height, format, imageSize, null)
    }

    override fun glGenBuffer(): Int {
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        return ids[0]
    }

    override fun glDeleteBuffer(bufferId: Int) {
        GLES20.glDeleteBuffers(1, intArrayOf(bufferId), 0)
    }

    override fun glBindBuffer(target: Int, buffer: Int) {
        GLES20.glBindBuffer(target, buffer)
    }

    override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) {
        GLES20.glBufferData(target, size, data, usage)
    }

    override fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) {
        GLES20.glBufferSubData(target, offset, size, data)
    }

    override fun glMapBufferRange(target: Int, offset: Int, length: Int, access: Int): ByteBuffer? = GLES30.glMapBufferRange(target, offset, length, access) as? ByteBuffer

    override fun glUnmapBuffer(target: Int): Boolean = GLES30.glUnmapBuffer(target)

    override fun glGenerateMipmap(target: Int) {
        GLES20.glGenerateMipmap(target)
    }

    override fun glGetError(): Int = GLES20.glGetError()
}
