package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30

/**
 * Container for an allocated OpenGL ES 3.0 depth-only shadow framebuffer and its attached 2D depth
 * texture.
 */
internal data class GlesShadowDepthTarget(
    val fbo: Int,
    val depthTex: Int,
    val depthBytesPerPixel: Int,
)

/**
 * Allocates a [targetWidth]x[targetHeight] OpenGL ES 3.0 depth-only shadow texture (probing
 * 24-bit depth storage with 16-bit fallback) and attaches it to a newly created framebuffer with
 * `GL_NONE` draw/read buffers. Cleans up all partially allocated GL objects and restores `0`
 * texture/framebuffer bindings on any failure path.
 *
 * Must be called while an ES 3.0 EGL context is current.
 */
internal fun createGlesShadowDepthTarget(
    targetWidth: Int,
    targetHeight: Int = targetWidth,
): GlesShadowDepthTarget? {
    if (targetWidth <= 0 || targetHeight <= 0) return null
    val texIds = IntArray(1)
    GLES20.glGenTextures(1, texIds, 0)
    val texId = texIds[0]
    if (texId == 0) return null
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
    val depthBits = allocateShadowDepthTextureWithPrecision(
        glNoError = GLES20.GL_NO_ERROR,
        getError = GLES20::glGetError,
        allocate24Bit = {
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_DEPTH_COMPONENT24,
                targetWidth,
                targetHeight,
                0,
                GLES20.GL_DEPTH_COMPONENT,
                GLES20.GL_UNSIGNED_INT,
                null,
            )
        },
        allocate16Bit = {
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_DEPTH_COMPONENT16,
                targetWidth,
                targetHeight,
                0,
                GLES20.GL_DEPTH_COMPONENT,
                GLES20.GL_UNSIGNED_SHORT,
                null,
            )
        },
    )
    if (depthBits <= 0) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
        return null
    }
    val depthBytesPerPixel = if (depthBits >= 24) 3 else 2
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES20.GL_NONE)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

    val fboIds = IntArray(1)
    GLES20.glGenFramebuffers(1, fboIds, 0)
    val fboId = fboIds[0]
    if (fboId == 0) {
        GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
        return null
    }
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_DEPTH_ATTACHMENT,
        GLES20.GL_TEXTURE_2D,
        texId,
        0,
    )
    GLES30.glDrawBuffers(1, intArrayOf(GLES20.GL_NONE), 0)
    GLES30.glReadBuffer(GLES20.GL_NONE)
    val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
        GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
        return null
    }
    return GlesShadowDepthTarget(
        fbo = fboId,
        depthTex = texId,
        depthBytesPerPixel = depthBytesPerPixel,
    )
}
