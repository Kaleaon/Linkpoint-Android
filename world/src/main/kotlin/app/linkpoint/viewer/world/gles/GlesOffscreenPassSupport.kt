package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.Buffer

/**
 * Shared OpenGL ES 2.0/3.0 function hook bundle for offscreen rendering passes
 * ([GlesWaterPlanarReflectionPass], [GlesPlanarMirrorPass], and [GlesLocalProbeCapturePass]) so
 * production callers use default GL bindings while pure-JVM unit tests inject fake GL harnesses.
 */
internal class GlesOffscreenGlHooks(
    val glBindFramebuffer: (target: Int, framebuffer: Int) -> Unit = GLES20::glBindFramebuffer,
    val glViewport: (x: Int, y: Int, width: Int, height: Int) -> Unit = GLES20::glViewport,
    val glInvalidateFramebuffer: (target: Int, attachments: IntArray) -> Unit = { target, attachments ->
        if (attachments.isNotEmpty()) {
            GLES30.glInvalidateFramebuffer(target, attachments.size, attachments, 0)
        }
    },
    val glGenFramebuffers: (n: Int, framebuffers: IntArray, offset: Int) -> Unit = GLES20::glGenFramebuffers,
    val glDeleteFramebuffers: (n: Int, framebuffers: IntArray, offset: Int) -> Unit = GLES20::glDeleteFramebuffers,
    val glGenTextures: (n: Int, textures: IntArray, offset: Int) -> Unit = GLES20::glGenTextures,
    val glDeleteTextures: (n: Int, textures: IntArray, offset: Int) -> Unit = GLES20::glDeleteTextures,
    val glGenRenderbuffers: (n: Int, renderbuffers: IntArray, offset: Int) -> Unit = GLES20::glGenRenderbuffers,
    val glDeleteRenderbuffers: (n: Int, renderbuffers: IntArray, offset: Int) -> Unit = GLES20::glDeleteRenderbuffers,
    val glFramebufferTexture2D: (target: Int, attachment: Int, textarget: Int, texture: Int, level: Int) -> Unit =
        GLES20::glFramebufferTexture2D,
    val glCheckFramebufferStatus: (target: Int) -> Int = GLES20::glCheckFramebufferStatus,
    val glGetError: () -> Int = GLES20::glGetError,
    val glBindRenderbuffer: (target: Int, renderbuffer: Int) -> Unit = GLES20::glBindRenderbuffer,
    val glRenderbufferStorage: (target: Int, internalformat: Int, width: Int, height: Int) -> Unit =
        GLES20::glRenderbufferStorage,
    val glFramebufferRenderbuffer: (target: Int, attachment: Int, renderbuffertarget: Int, renderbuffer: Int) -> Unit =
        GLES20::glFramebufferRenderbuffer,
    val glActiveTexture: (texture: Int) -> Unit = GLES20::glActiveTexture,
    val glBindTexture: (target: Int, texture: Int) -> Unit = GLES20::glBindTexture,
    val glTexParameteri: (target: Int, pname: Int, param: Int) -> Unit = GLES20::glTexParameteri,
    val glTexImage2D: (
        target: Int,
        level: Int,
        internalformat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: Buffer?,
    ) -> Unit = GLES20::glTexImage2D,
    val glGenerateMipmap: (target: Int) -> Unit = GLES20::glGenerateMipmap,
) {
    fun drainGlErrors(): Boolean = GlesPostBloomPass.drainGlErrors(getError = glGetError)

    fun selectDepthRenderbufferFormat(
        depthRb: Int,
        width: Int,
        height: Int,
        isEs3: Boolean = true,
    ): Int? = GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = isEs3) { depthFormat ->
        if (!drainGlErrors()) return@selectDepthRenderbufferFormat false
        glBindRenderbuffer(GLES20.GL_RENDERBUFFER, depthRb)
        glRenderbufferStorage(GLES20.GL_RENDERBUFFER, depthFormat, width, height)
        glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
        if (glGetError() != GLES20.GL_NO_ERROR) return@selectDepthRenderbufferFormat false
        glFramebufferRenderbuffer(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_DEPTH_ATTACHMENT,
            GLES20.GL_RENDERBUFFER,
            depthRb,
        )
        glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
    }
}

/**
 * Shared 2D offscreen framebuffer + color texture + depth renderbuffer target helper used by
 * planar reflection passes ([GlesWaterPlanarReflectionPass] and [GlesPlanarMirrorPass]).
 */
internal class GlesPlanarOffscreenTarget(
    private val isEs3: Boolean,
    private val gl: GlesOffscreenGlHooks,
) {
    var fbo: Int = 0
        private set
    var colorTex: Int = 0
        private set
    var depthRb: Int = 0
        private set
    var depthBytesPerPixel: Int = 0
        private set
    var targetWidth: Int = 0
        private set
    var targetHeight: Int = 0
        private set
    var targetMipLevels: Int = 1
        private set
    var allocatedHdrRequested: Boolean = false
        private set
    var activeColorTarget: GlesColorTargetSpec = defaultColorTarget()
        private set

    val hasAllocatedTargets: Boolean
        get() = fbo != 0 || colorTex != 0 || depthRb != 0

    val isHdrColorTargetActive: Boolean
        get() = activeColorTarget.isHdrFloat

    fun needsReallocation(
        width: Int,
        height: Int,
        wantHdrColorTarget: Boolean,
    ): Boolean = fbo == 0 ||
        colorTex == 0 ||
        depthRb == 0 ||
        targetWidth != width ||
        targetHeight != height ||
        allocatedHdrRequested != wantHdrColorTarget

    fun releaseTargets() {
        if (fbo != 0) {
            gl.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            fbo = 0
        }
        if (colorTex != 0) {
            gl.glDeleteTextures(1, intArrayOf(colorTex), 0)
            colorTex = 0
        }
        if (depthRb != 0) {
            gl.glDeleteRenderbuffers(1, intArrayOf(depthRb), 0)
            depthRb = 0
        }
        depthBytesPerPixel = 0
        targetWidth = 0
        targetHeight = 0
        targetMipLevels = 1
        allocatedHdrRequested = false
        activeColorTarget = defaultColorTarget()
    }

    fun resetAfterContextLoss() {
        fbo = 0
        colorTex = 0
        depthRb = 0
        depthBytesPerPixel = 0
        targetWidth = 0
        targetHeight = 0
        targetMipLevels = 1
        allocatedHdrRequested = false
        activeColorTarget = defaultColorTarget()
    }

    fun allocateTarget(
        width: Int,
        height: Int,
        wantHdrColorTarget: Boolean,
        restoreFbo: Int,
        mipLevels: Int = 1,
    ): Boolean {
        releaseTargets()
        val fbos = IntArray(1)
        gl.glGenFramebuffers(1, fbos, 0)
        fbo = fbos[0]
        if (fbo == 0) return false

        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        val safeMipLevels = mipLevels.coerceAtLeast(1)
        var chosenSpec: GlesColorTargetSpec? = null
        for (spec in GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = true, requireHdr = wantHdrColorTarget)) {
            val candidate = createColorTexture(width, height, spec, mipmapped = safeMipLevels > 1)
            if (candidate == 0) continue
            gl.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                candidate,
                0,
            )
            if (gl.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                colorTex = candidate
                chosenSpec = spec
                break
            }
            gl.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                0,
                0,
            )
            gl.glDeleteTextures(1, intArrayOf(candidate), 0)
        }
        if (colorTex == 0 || chosenSpec == null) {
            gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }

        val rbs = IntArray(1)
        gl.glGenRenderbuffers(1, rbs, 0)
        depthRb = rbs[0]
        if (depthRb == 0) {
            gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }
        val chosenDepthFormat = gl.selectDepthRenderbufferFormat(
            depthRb = depthRb,
            width = width,
            height = height,
        )
        if (chosenDepthFormat == null) {
            gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }

        activeColorTarget = chosenSpec
        depthBytesPerPixel = GlesOffscreenFormatPolicy.depthBytesPerPixel(chosenDepthFormat)
        allocatedHdrRequested = wantHdrColorTarget
        targetWidth = width
        targetHeight = height
        targetMipLevels = safeMipLevels
        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        gl.glActiveTexture(GLES20.GL_TEXTURE0)
        return true
    }

    private fun createColorTexture(
        width: Int,
        height: Int,
        spec: GlesColorTargetSpec,
        mipmapped: Boolean,
    ): Int {
        val ids = IntArray(1)
        gl.glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0
        gl.glActiveTexture(GLES20.GL_TEXTURE0)
        gl.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        gl.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (mipmapped) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        gl.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        gl.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        gl.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (!gl.drainGlErrors()) {
            gl.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            gl.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        gl.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            spec.internalFormat,
            width,
            height,
            0,
            spec.format,
            spec.type,
            null,
        )
        val failed = gl.glGetError() != GLES20.GL_NO_ERROR
        gl.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        if (failed) {
            gl.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        return tex
    }

    private fun defaultColorTarget(): GlesColorTargetSpec = if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
}

/**
 * Execute an offscreen mirrored reflection pass (`GL_CW` winding due to negative-determinant
 * reflection transforms) while unconditionally restoring `GL_CCW` winding,
 * `offscreenReflectionPassActive = false`, and framebuffer/viewport/clear-color state even if a
 * draw call throws.
 */
internal inline fun runWithMirroredWindingGuard(
    setFrontFace: (Int) -> Unit,
    setOffscreenReflectionPassActive: (Boolean) -> Unit,
    onCompleted: () -> Unit,
    onAborted: () -> Unit,
    onFinallyRestore: () -> Unit = {},
    block: () -> Unit,
) {
    var completed = false
    setFrontFace(GLES20.GL_CW)
    try {
        block()
        completed = true
    } finally {
        setOffscreenReflectionPassActive(false)
        setFrontFace(GLES20.GL_CCW)
        try {
            if (completed) {
                onCompleted()
            } else {
                onAborted()
            }
        } finally {
            onFinallyRestore()
        }
    }
}
