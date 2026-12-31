package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
 * `GL_NONE` draw/read buffers. When [enableHardwarePcf] is `true`, configures `GL_LINEAR`
 * filtering with `GL_COMPARE_REF_TO_TEXTURE` and `GL_LEQUAL` for `sampler2DShadow` hardware
 * bilinear PCF; otherwise preserves `GL_NEAREST` and `GL_NONE` compare mode for manual depth reads.
 * Cleans up all partially allocated GL objects and restores `0` texture/framebuffer bindings on
 * any failure path.
 *
 * Must be called while an ES 3.0 EGL context is current.
 */
internal fun createGlesShadowDepthTarget(
    targetWidth: Int,
    targetHeight: Int = targetWidth,
    enableHardwarePcf: Boolean = false,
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
    val filterMode = if (enableHardwarePcf) GLES20.GL_LINEAR else GLES20.GL_NEAREST
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filterMode)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filterMode)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    if (enableHardwarePcf) {
        GLES30.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_COMPARE_MODE,
            GLES30.GL_COMPARE_REF_TO_TEXTURE,
        )
        GLES30.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_COMPARE_FUNC,
            GLES20.GL_LEQUAL,
        )
    } else {
        GLES30.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES20.GL_NONE)
    }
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

/**
 * Allocates a 1x1 `GL_DEPTH_COMPONENT16` `GL_TEXTURE_2D` texture initialized to depth `1.0`
 * (`0xFFFF`) with `GL_LINEAR` filtering and `GL_COMPARE_REF_TO_TEXTURE` / `GL_LEQUAL` compare
 * state. Bound to `sampler2DShadow` uniforms whenever sun shadows are inactive so ES 3.0 drivers
 * never see a color texture bound to a shadow sampler.
 *
 * Returns `0` if texture allocation fails. Must be called while an ES 3.0 EGL context is current.
 */
internal fun createGlesShadowDummyTexture(): Int {
    val texIds = IntArray(1)
    GLES20.glGenTextures(1, texIds, 0)
    val texId = texIds[0]
    if (texId == 0) return 0
    val depthBuf = ByteBuffer.allocateDirect(2).order(ByteOrder.nativeOrder()).apply {
        putShort(0xFFFF.toShort())
        rewind()
    }
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
    GLES20.glTexImage2D(
        GLES20.GL_TEXTURE_2D,
        0,
        GLES30.GL_DEPTH_COMPONENT16,
        1,
        1,
        0,
        GLES20.GL_DEPTH_COMPONENT,
        GLES20.GL_UNSIGNED_SHORT,
        depthBuf,
    )
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(
        GLES20.GL_TEXTURE_2D,
        GLES30.GL_TEXTURE_COMPARE_MODE,
        GLES30.GL_COMPARE_REF_TO_TEXTURE,
    )
    GLES30.glTexParameteri(
        GLES20.GL_TEXTURE_2D,
        GLES30.GL_TEXTURE_COMPARE_FUNC,
        GLES20.GL_LEQUAL,
    )
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    return texId
}
