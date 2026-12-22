package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.Buffer

/**
 * Reusable OpenGL ES 3.0 half-resolution planar reflection pass for the region water surface
 * (`z = waterHeight`).
 *
 * - Owns a half-resolution color texture (`GL_R11F_G11F_B10F` / `GL_RGBA16F` when HDR linear
 *   output is active, or `GL_RGBA8` otherwise) and a depth renderbuffer selected via
 *   [GlesOffscreenFormatPolicy].
 * - Allocates zero GPU resources on OpenGL ES 2.0 or when gated off by device tier, Battery Saver,
 *   GPU overload, Picture-in-Picture, stereoscopic preview, or 360° cubemap capture.
 * - Builds a reflection matrix across `z = waterHeight` (`M = diag(1, 1, -1, 1)` with
 *   `m[14] = 2 * waterHeight`) so `proj * view * M` projects every point on the water plane to the
 *   exact same screen coordinates as the main camera while reversing triangle winding (`det = -1`),
 *   which the caller compensates with `GLES20.glFrontFace(GLES20.GL_CW)` during the reflection
 *   pass and restores to `GLES20.GL_CCW` immediately afterward.
 * - Calls `GLES30.glInvalidateFramebuffer` on the reflection depth renderbuffer in [endPass] so
 *   mobile TBDR GPUs skip depth writeback.
 */
internal class GlesWaterPlanarReflectionPass(
    private val isEs3: Boolean,
    private val glBindFramebuffer: (target: Int, framebuffer: Int) -> Unit = GLES20::glBindFramebuffer,
    private val glViewport: (x: Int, y: Int, width: Int, height: Int) -> Unit = GLES20::glViewport,
    private val glInvalidateFramebuffer: (target: Int, attachments: IntArray) -> Unit = { target, attachments ->
        if (attachments.isNotEmpty()) {
            GLES30.glInvalidateFramebuffer(target, attachments.size, attachments, 0)
        }
    },
    private val glGenFramebuffers: (n: Int, framebuffers: IntArray, offset: Int) -> Unit = GLES20::glGenFramebuffers,
    private val glDeleteFramebuffers: (n: Int, framebuffers: IntArray, offset: Int) -> Unit = GLES20::glDeleteFramebuffers,
    private val glGenTextures: (n: Int, textures: IntArray, offset: Int) -> Unit = GLES20::glGenTextures,
    private val glDeleteTextures: (n: Int, textures: IntArray, offset: Int) -> Unit = GLES20::glDeleteTextures,
    private val glGenRenderbuffers: (n: Int, renderbuffers: IntArray, offset: Int) -> Unit = GLES20::glGenRenderbuffers,
    private val glDeleteRenderbuffers: (n: Int, renderbuffers: IntArray, offset: Int) -> Unit = GLES20::glDeleteRenderbuffers,
    private val glFramebufferTexture2D: (target: Int, attachment: Int, textarget: Int, texture: Int, level: Int) -> Unit =
        GLES20::glFramebufferTexture2D,
    private val glCheckFramebufferStatus: (target: Int) -> Int = GLES20::glCheckFramebufferStatus,
    private val glGetError: () -> Int = GLES20::glGetError,
    private val glBindRenderbuffer: (target: Int, renderbuffer: Int) -> Unit = GLES20::glBindRenderbuffer,
    private val glRenderbufferStorage: (target: Int, internalformat: Int, width: Int, height: Int) -> Unit =
        GLES20::glRenderbufferStorage,
    private val glFramebufferRenderbuffer: (target: Int, attachment: Int, renderbuffertarget: Int, renderbuffer: Int) -> Unit =
        GLES20::glFramebufferRenderbuffer,
    private val glActiveTexture: (texture: Int) -> Unit = GLES20::glActiveTexture,
    private val glBindTexture: (target: Int, texture: Int) -> Unit = GLES20::glBindTexture,
    private val glTexParameteri: (target: Int, pname: Int, param: Int) -> Unit = GLES20::glTexParameteri,
    private val glTexImage2D: (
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
) {
    private var fbo = 0
    private var colorTex = 0
    private var depthRb = 0
    private var targetWidth = 0
    private var targetHeight = 0
    private var allocatedHdrRequested = false
    private var broken = false
    private var renderedThisFrame = false
    private var activeColorTarget: GlesColorTargetSpec =
        if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2

    /** Color texture handle for the rendered planar reflection, or `0` when unavailable. */
    val reflectionTextureId: Int get() = if (renderedThisFrame) colorTex else 0

    /** True when the planar reflection FBO rendered successfully for the current frame. */
    val isReadyThisFrame: Boolean get() = renderedThisFrame && colorTex != 0

    /** True when GPU resources are currently allocated. */
    val hasAllocatedTargets: Boolean get() = fbo != 0 || colorTex != 0 || depthRb != 0

    /** True if FBO allocation failed and planar reflections are disabled for this context. */
    val isBroken: Boolean get() = broken

    /** True when the allocated color texture is an HDR floating-point target. */
    val isHdrColorTargetActive: Boolean get() = activeColorTarget.isHdrFloat

    /** Clear per-frame readiness before deciding whether to execute this pass. */
    fun markSkippedThisFrame() {
        renderedThisFrame = false
    }

    /**
     * Lazily allocate or resize the half-resolution reflection FBO, bind it, set the viewport,
     * and clear color + depth. Returns `true` when ready for sky, terrain, and opaque draws.
     * On allocation failure, releases partial resources, restores [restoreFbo], and returns `false`.
     */
    fun beginPass(
        viewportWidth: Int,
        viewportHeight: Int,
        wantHdrColorTarget: Boolean,
        restoreFbo: Int = 0,
    ): Boolean {
        renderedThisFrame = false
        if (!isEs3 || broken) return false
        val (w, h) = computeTargetDimensions(viewportWidth, viewportHeight)
        if (w < MIN_TARGET_DIM || h < MIN_TARGET_DIM) return false

        val needRealloc =
            fbo == 0 ||
                colorTex == 0 ||
                depthRb == 0 ||
                targetWidth != w ||
                targetHeight != h ||
                allocatedHdrRequested != wantHdrColorTarget
        if (needRealloc && !allocateTarget(w, h, wantHdrColorTarget, restoreFbo)) {
            releaseTargets()
            broken = true
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }

        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        glViewport(0, 0, targetWidth, targetHeight)
        return true
    }

    /**
     * Finish the planar reflection pass: mark the texture ready for this frame, invalidate the
     * transient reflection depth renderbuffer for TBDR GPUs, and restore [restoreFbo] and the
     * main scene viewport immediately.
     */
    fun endPass(
        restoreFbo: Int,
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreWidth: Int,
        restoreHeight: Int,
    ) {
        if (isEs3 && fbo != 0) {
            glInvalidateFramebuffer(
                GLES20.GL_FRAMEBUFFER,
                GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true),
            )
            renderedThisFrame = colorTex != 0
        }
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        glViewport(
            restoreViewportX,
            restoreViewportY,
            restoreWidth.coerceAtLeast(1),
            restoreHeight.coerceAtLeast(1),
        )
    }

    /**
     * Release FBO, color texture, and depth renderbuffer while the EGL context is current.
     * Safe to call repeatedly or when unallocated.
     */
    fun releaseTargets() {
        renderedThisFrame = false
        if (fbo != 0) {
            glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            fbo = 0
        }
        if (colorTex != 0) {
            glDeleteTextures(1, intArrayOf(colorTex), 0)
            colorTex = 0
        }
        if (depthRb != 0) {
            glDeleteRenderbuffers(1, intArrayOf(depthRb), 0)
            depthRb = 0
        }
        targetWidth = 0
        targetHeight = 0
        allocatedHdrRequested = false
        activeColorTarget =
            if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
    }

    /**
     * Drop all cached GL handles after `EGL_CONTEXT_LOST` without issuing `glDelete*` calls
     * against an invalidated context.
     */
    fun resetAfterContextLoss() {
        fbo = 0
        colorTex = 0
        depthRb = 0
        targetWidth = 0
        targetHeight = 0
        allocatedHdrRequested = false
        broken = false
        renderedThisFrame = false
        activeColorTarget =
            if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
    }

    /** Destroy all GPU resources on an active GL context. */
    fun destroy() {
        releaseTargets()
    }

    private fun allocateTarget(
        width: Int,
        height: Int,
        wantHdrColorTarget: Boolean,
        restoreFbo: Int,
    ): Boolean {
        releaseTargets()
        val fbos = IntArray(1)
        glGenFramebuffers(1, fbos, 0)
        fbo = fbos[0]
        if (fbo == 0) return false

        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        var chosenSpec: GlesColorTargetSpec? = null
        for (spec in GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = true, requireHdr = wantHdrColorTarget)) {
            val candidate = createColorTexture(width, height, spec)
            if (candidate == 0) continue
            glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                candidate,
                0,
            )
            if (glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                colorTex = candidate
                chosenSpec = spec
                break
            }
            glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                0,
                0,
            )
            glDeleteTextures(1, intArrayOf(candidate), 0)
        }
        if (colorTex == 0 || chosenSpec == null) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }

        val rbs = IntArray(1)
        glGenRenderbuffers(1, rbs, 0)
        depthRb = rbs[0]
        if (depthRb == 0) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }
        val depthOk =
            GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = true) { depthFormat ->
                while (glGetError() != GLES20.GL_NO_ERROR) {
                    // Drain prior GL error state before probing depth renderbuffer precision.
                }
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
        if (depthOk == null) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }

        activeColorTarget = chosenSpec
        allocatedHdrRequested = wantHdrColorTarget
        targetWidth = width
        targetHeight = height
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        return true
    }

    private fun createColorTexture(
        width: Int,
        height: Int,
        spec: GlesColorTargetSpec,
    ): Int {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0
        glActiveTexture(GLES20.GL_TEXTURE0)
        glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        while (glGetError() != GLES20.GL_NO_ERROR) {
            // Drain prior GL error state before probing color attachment format support.
        }
        glTexImage2D(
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
        val failed = glGetError() != GLES20.GL_NO_ERROR
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        if (failed) {
            glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        return tex
    }

    companion object {
        /** Minimum camera elevation above `waterHeight` (meters) required to run the planar reflection pass. */
        const val MIN_CAMERA_CLEARANCE_METERS: Float = 0.05f

        /** Small downward clip bias (meters) below `waterHeight` to prevent shoreline reflection cracks. */
        const val WATER_CLIP_BIAS_METERS: Float = 0.03f

        /** Minimum target dimension (pixels) required before allocating the half-res reflection FBO. */
        const val MIN_TARGET_DIM: Int = 16

        /** Upper cap on reflection FBO dimension (pixels) to bound memory bandwidth on 4K displays. */
        const val MAX_TARGET_DIM: Int = 1024

        /**
         * Pure-Kotlin gate deciding whether the half-resolution ES 3.0 planar water reflection
         * pass may execute for the active viewport.
         */
        fun shouldRenderPlanarReflection(
            isEs3: Boolean,
            fboBroken: Boolean,
            optionalPostAllowed: Boolean,
            pictureInPictureMode: Boolean,
            stereoPreviewEnabled: Boolean,
            cubemapOverrideActive: Boolean,
            showWater: Boolean,
            isolatedLocalId: Long?,
            cameraZ: Float,
            waterHeight: Float,
            minClearanceMeters: Float = MIN_CAMERA_CLEARANCE_METERS,
        ): Boolean = isEs3 &&
            !fboBroken &&
            optionalPostAllowed &&
            !pictureInPictureMode &&
            !stereoPreviewEnabled &&
            !cubemapOverrideActive &&
            showWater &&
            isolatedLocalId == null &&
            cameraZ > waterHeight + minClearanceMeters

        /**
         * Compute the half-resolution reflection target dimensions preserving aspect ratio while
         * capping the longer side at [MAX_TARGET_DIM].
         */
        fun computeTargetDimensions(
            viewportWidth: Int,
            viewportHeight: Int,
        ): Pair<Int, Int> {
            if (viewportWidth <= 0 || viewportHeight <= 0) return 0 to 0
            var w = (viewportWidth / 2).coerceAtLeast(1)
            var h = (viewportHeight / 2).coerceAtLeast(1)
            val maxSide = maxOf(w, h)
            if (maxSide > MAX_TARGET_DIM) {
                val scale = MAX_TARGET_DIM.toFloat() / maxSide.toFloat()
                w = (w * scale).toInt().coerceAtLeast(1)
                h = (h * scale).toInt().coerceAtLeast(1)
            }
            return w to h
        }

        /**
         * Write the column-major 4×4 planar reflection matrix across `z = waterHeight` into [out]:
         * `(x, y, z, 1) -> (x, y, 2 * waterHeight - z, 1)`.
         */
        fun buildReflectionMatrix(
            waterHeight: Float,
            out: FloatArray,
        ) {
            out.fill(0f, 0, 16)
            out[0] = 1f
            out[5] = 1f
            out[10] = -1f
            out[14] = 2f * waterHeight
            out[15] = 1f
        }

        /**
         * Compute the mirrored view (`viewMat * M(waterHeight)`) and view-projection
         * (`projMat * mirroredView`) matrices in column-major OpenGL order without Android SDK
         * dependencies so pure-JVM unit tests can verify exact projection math.
         */
        fun buildMirroredViewProj(
            viewMat: FloatArray,
            projMat: FloatArray,
            waterHeight: Float,
            outMirroredView: FloatArray,
            outMirroredViewProj: FloatArray,
        ) {
            // Right-multiplying viewMat by M(h) where col 2 is (0, 0, -1, 0) and col 3 is (0, 0, 2h, 1):
            // col 0 = V_col0
            // col 1 = V_col1
            // col 2 = -V_col2
            // col 3 = V_col3 + 2h * V_col2
            val twoH = 2f * waterHeight
            for (row in 0 until 4) {
                val c0 = viewMat[row]
                val c1 = viewMat[4 + row]
                val c2 = viewMat[8 + row]
                val c3 = viewMat[12 + row]
                outMirroredView[row] = c0
                outMirroredView[4 + row] = c1
                outMirroredView[8 + row] = -c2
                outMirroredView[12 + row] = c3 + twoH * c2
            }
            multiplyMat4(projMat, outMirroredView, outMirroredViewProj)
        }

        /**
         * Compute the mirrored rotation-only sky dome view-projection matrix across `z = 0`
         * (`projMat * (skyViewMat * diag(1, 1, -1, 1))`).
         */
        fun buildMirroredSkyViewProj(
            skyViewMat: FloatArray,
            projMat: FloatArray,
            outMirroredSkyView: FloatArray,
            outMirroredSkyViewProj: FloatArray,
        ) {
            for (row in 0 until 4) {
                outMirroredSkyView[row] = skyViewMat[row]
                outMirroredSkyView[4 + row] = skyViewMat[4 + row]
                outMirroredSkyView[8 + row] = -skyViewMat[8 + row]
                outMirroredSkyView[12 + row] = if (row == 3) 1f else 0f
            }
            multiplyMat4(projMat, outMirroredSkyView, outMirroredSkyViewProj)
        }

        /** Column-major 4×4 matrix multiplication `out = lhs * rhs` (safe when [out] is distinct from inputs). */
        internal fun multiplyMat4(
            lhs: FloatArray,
            rhs: FloatArray,
            out: FloatArray,
        ) {
            for (col in 0 until 4) {
                val r0 = rhs[col * 4]
                val r1 = rhs[col * 4 + 1]
                val r2 = rhs[col * 4 + 2]
                val r3 = rhs[col * 4 + 3]
                for (row in 0 until 4) {
                    out[col * 4 + row] =
                        lhs[row] * r0 +
                        lhs[4 + row] * r1 +
                        lhs[8 + row] * r2 +
                        lhs[12 + row] * r3
                }
            }
        }
    }
}
