package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer

/**
 * Pure-Kotlin gate for whether OpenGL ES 3.0 dynamic sky IBL may dispatch background rebuilds
 * or upload new cubemaps on the current frame, matching Filament `ReflectionsManager.update()`.
 */
internal fun shouldAllowGlesDynamicSkyIblRebuild(
    dynamicSkyIbl: Boolean,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    budgetAllowsDynamicIblRebuilds: Boolean,
    isGpuOverloaded: Boolean,
): Boolean = dynamicSkyIbl &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    budgetAllowsDynamicIblRebuilds &&
    !isGpuOverloaded

/**
 * Thin GL operations adapter for [GlesSkyIblManager], defaulting to [GLES20]/[GLES30] on device
 * while enabling deterministic pure-JVM unit tests for placeholder startup, async uploads,
 * sampler unit binding, and teardown.
 */
internal interface GlesSkyIblGlOps {
    fun genTexture(): Int
    fun deleteTextures(count: Int, ids: IntArray)
    fun activeTexture(texture: Int)
    fun bindTexture(target: Int, texture: Int)
    fun texParameteri(target: Int, pname: Int, param: Int)
    fun pixelStorei(pname: Int, param: Int)
    fun texImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer?,
    )
    fun getError(): Int
    fun uniform1i(location: Int, value: Int)
    fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float)
    fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int)
}

internal object AndroidGlesSkyIblGlOps : GlesSkyIblGlOps {
    override fun genTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    override fun deleteTextures(count: Int, ids: IntArray) {
        GLES20.glDeleteTextures(count, ids, 0)
    }

    override fun activeTexture(texture: Int) {
        GLES20.glActiveTexture(texture)
    }

    override fun bindTexture(target: Int, texture: Int) {
        GLES20.glBindTexture(target, texture)
    }

    override fun texParameteri(target: Int, pname: Int, param: Int) {
        GLES20.glTexParameteri(target, pname, param)
    }

    override fun pixelStorei(pname: Int, param: Int) {
        GLES20.glPixelStorei(pname, param)
    }

    override fun texImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer?,
    ) {
        GLES20.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels)
    }

    override fun getError(): Int = GLES20.glGetError()

    override fun uniform1i(location: Int, value: Int) {
        GLES20.glUniform1i(location, value)
    }

    override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) {
        GLES20.glUniform4f(location, x, y, z, w)
    }

    override fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int) {
        GLES20.glUniform3fv(location, count, value, offset)
    }
}
