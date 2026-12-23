package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PlanarMirrorBindingState
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.viewer.world.shared.LocalProbeCullingVolume
import java.nio.Buffer
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max

/**
 * Portable OpenGL ES 3.0 half-resolution (capped at 512 px) planar mirror reflection pass for
 * Second Life `isMirror` reflection probe prims.
 *
 * - Reuses `:core` [PlanarMirrorMath] (`findNearestVisibleMirror`, `resolveMirrorTargetSize`,
 *   `reflectCameraPose`, `buildPerspectiveProjectionMatrix`, `buildObliqueProjectionMatrix`) and
 *   [PlanarMirrorBindingState] to scope the live mirror reflection texture and `uMirrorViewProj`
 *   to the single nearest frustum-visible mirror prim per frame.
 * - Uses [GlesOffscreenFormatPolicy] (`GL_R11F_G11F_B10F` / `GL_RGBA16F` with automatic
 *   `GL_RGBA8` fallback) and a depth renderbuffer (`GL_DEPTH_COMPONENT24` -> `GL_DEPTH_COMPONENT16`).
 * - Applies a clip-space X flip (`diag(-1, 1, 1, 1) * obliqueProj`) on top of the right-handed
 *   reflected camera view so oblique near-plane clipping (`z_clip`, `w_clip`) stays exact while
 *   triangle winding reverses (`det = -1`), compensated by `GLES20.glFrontFace(GLES20.GL_CW)` during
 *   the mirror pass and restored to `GLES20.GL_CCW` immediately afterward.
 * - Excludes all `isMirror` prims from the reflected opaque draw list via
 *   [filterOpaqueDrawItemsForMirrorPass] to prevent self-reflection feedback loops.
 * - Calls `GLES30.glInvalidateFramebuffer` on the transient depth renderbuffer in [endPass] and
 *   restores `GL_TEXTURE0`, `restoreFbo`, and the main scene viewport immediately.
 */
internal class GlesPlanarMirrorPass(
    private val isEs3: Boolean,
    private val gpuMipmapsSupported: Boolean = true,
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
    private val glGenerateMipmap: (target: Int) -> Unit = GLES20::glGenerateMipmap,
) {
    /** Scoping state machine tracking the single active mirror `localId`, texture, and matrix. */
    val bindingState: PlanarMirrorBindingState<Int> = PlanarMirrorBindingState()

    private var fbo = 0
    private var colorTex = 0
    private var depthRb = 0
    private var depthBytesPerPixel = 0
    private var targetWidth = 0
    private var targetHeight = 0
    private var targetMipLevels = 1
    private var allocatedHdrRequested = false
    private var broken = false
    private var renderedThisFrame = false
    private var activeColorTarget: GlesColorTargetSpec =
        if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2

    /** Scratch matrices reused per frame without heap allocation. */
    val mirrorViewMat: FloatArray = FloatArray(16)
    val mirrorProjMat: FloatArray = FloatArray(16)
    val mirrorViewProjMat: FloatArray = FloatArray(16)
    val mirrorSkyViewProjMat: FloatArray = FloatArray(16)
    val mirrorCamPos: FloatArray = FloatArray(3)
    private val standardProjBuf = DoubleArray(16)
    private val obliqueProjBuf = DoubleArray(16)

    /** Color texture handle for the rendered planar mirror reflection, or `0` when unavailable. */
    val reflectionTextureId: Int get() = if (renderedThisFrame) colorTex else 0

    /** True when the planar mirror FBO rendered successfully for the current frame. */
    val isReadyThisFrame: Boolean get() = renderedThisFrame && colorTex != 0

    /** True when GPU resources are currently allocated. */
    val hasAllocatedTargets: Boolean get() = fbo != 0 || colorTex != 0 || depthRb != 0

    /** True if FBO allocation failed and planar mirrors are disabled for this context. */
    val isBroken: Boolean get() = broken

    /** True when the allocated color texture is an HDR floating-point target. */
    val isHdrColorTargetActive: Boolean get() = activeColorTarget.isHdrFloat

    /** Maximum valid `textureLod` mip index for [reflectionTextureId] (`0f` when unmipped). */
    val maxLod: Float get() = (targetMipLevels - 1).coerceAtLeast(0).toFloat()

    /** Allocated target width in pixels (`0` when unallocated). */
    val allocatedWidth: Int get() = targetWidth

    /** Allocated target height in pixels (`0` when unallocated). */
    val allocatedHeight: Int get() = targetHeight

    /** Exact GPU bytes currently allocated for the planar mirror color + depth targets. */
    val allocatedTargetBytes: Long
        get() = computeAllocatedTargetBytes(
            width = targetWidth,
            height = targetHeight,
            mipLevels = targetMipLevels,
            hasColorTexture = colorTex != 0,
            colorBytesPerPixel = activeColorTarget.bytesPerPixel,
            hasDepthRenderbuffer = depthRb != 0,
            depthBytesPerPixel = depthBytesPerPixel,
        )

    /** Clear per-frame readiness and unbind active mirror when skipped. */
    fun markSkippedThisFrame() {
        renderedThisFrame = false
        val _ = bindingState.update(texture = null, mirrorMatrix = null, activeMirrorLocalId = null)
    }

    /**
     * Lazily allocate or resize the half-resolution (capped at 512 px) mirror FBO, bind it, and
     * set the viewport. Returns `true` when ready for sky, terrain, and non-mirror opaque draws.
     */
    fun beginPass(
        viewportWidth: Int,
        viewportHeight: Int,
        wantHdrColorTarget: Boolean,
        restoreFbo: Int = 0,
    ): Boolean {
        renderedThisFrame = false
        if (!isEs3 || broken) return false
        val (w, h) = PlanarMirrorMath.resolveMirrorTargetSize(viewportWidth, viewportHeight)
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
            glActiveTexture(GLES20.GL_TEXTURE0)
            return false
        }

        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        glViewport(0, 0, targetWidth, targetHeight)
        return true
    }

    /**
     * Compute reflected camera pose, oblique near-plane projection (with standard perspective
     * fallback), `mirrorViewProjMat`, `mirrorSkyViewProjMat`, and `mirrorCamPos` for [mirror].
     * Returns `true` when oblique near-plane clipping is active, or `false` on grazing fallback.
     */
    fun prepareMatrices(
        mainCameraPose: CameraPose,
        fovYDegrees: Double,
        aspect: Double,
        mirror: ResolvedPlanarMirror,
        cameraNear: Float,
        cameraFar: Float,
    ): Boolean = prepareMirrorPassMatrices(
        mainCameraPose = mainCameraPose,
        fovYDegrees = fovYDegrees,
        aspect = aspect,
        mirror = mirror,
        cameraNear = cameraNear,
        cameraFar = cameraFar,
        standardProjScratch = standardProjBuf,
        obliqueProjScratch = obliqueProjBuf,
        outView = mirrorViewMat,
        outProj = mirrorProjMat,
        outViewProj = mirrorViewProjMat,
        outSkyViewProj = mirrorSkyViewProjMat,
        outCamPos = mirrorCamPos,
    )

    /**
     * Finish the planar mirror pass: invalidate the transient depth renderbuffer for TBDR GPUs,
     * generate mipmaps for roughness-aware sampling, update [bindingState] for [activeMirror], and
     * restore [restoreFbo], the main viewport, and `GL_TEXTURE0` immediately.
     */
    fun endPass(
        activeMirror: ResolvedPlanarMirror,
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
        if (renderedThisFrame && colorTex != 0 && gpuMipmapsSupported && targetMipLevels > 1) {
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, colorTex)
            glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        glActiveTexture(GLES20.GL_TEXTURE0)
        if (renderedThisFrame && colorTex != 0) {
            val _ = bindingState.update(
                texture = colorTex,
                mirrorMatrix = mirrorViewProjMat,
                activeMirrorLocalId = activeMirror.localId,
                strength = 1f,
                maxLod = maxLod,
            )
        } else {
            val _ = bindingState.update(texture = null, mirrorMatrix = null, activeMirrorLocalId = null)
        }
    }

    /**
     * Release FBO, color texture, and depth renderbuffer while the EGL context is current.
     * Safe to call repeatedly or when unallocated.
     */
    fun releaseTargets() {
        renderedThisFrame = false
        bindingState.clear()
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
        depthBytesPerPixel = 0
        targetWidth = 0
        targetHeight = 0
        targetMipLevels = 1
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
        depthBytesPerPixel = 0
        targetWidth = 0
        targetHeight = 0
        targetMipLevels = 1
        allocatedHdrRequested = false
        broken = false
        renderedThisFrame = false
        bindingState.clear()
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
        val mipLevels = if (gpuMipmapsSupported) computeMipLevels(width, height) else 1
        var chosenSpec: GlesColorTargetSpec? = null
        for (spec in GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = true, requireHdr = wantHdrColorTarget)) {
            val candidate = createColorTexture(width, height, spec, mipLevels > 1)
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
        val chosenDepthFormat =
            GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = true) { depthFormat ->
                if (!GlesWaterPlanarReflectionPass.drainGlErrors(getError = glGetError)) {
                    return@selectDepthRenderbufferFormat false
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
        if (chosenDepthFormat == null) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
            return false
        }

        activeColorTarget = chosenSpec
        depthBytesPerPixel = GlesOffscreenFormatPolicy.depthBytesPerPixel(chosenDepthFormat)
        allocatedHdrRequested = wantHdrColorTarget
        targetWidth = width
        targetHeight = height
        targetMipLevels = mipLevels
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        glActiveTexture(GLES20.GL_TEXTURE0)
        return true
    }

    private fun createColorTexture(
        width: Int,
        height: Int,
        spec: GlesColorTargetSpec,
        mipmapped: Boolean,
    ): Int {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0
        glActiveTexture(GLES20.GL_TEXTURE0)
        glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (mipmapped) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (!GlesWaterPlanarReflectionPass.drainGlErrors(getError = glGetError)) {
            glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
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
        /** Minimum target dimension (pixels) before allocating the mirror FBO. */
        const val MIN_TARGET_DIM: Int = 16

        /** Upper cap on mirror target dimension (pixels), matching [PlanarMirrorMath.MAX_MIRROR_TARGET_SIZE]. */
        const val MAX_TARGET_DIM: Int = PlanarMirrorMath.MAX_MIRROR_TARGET_SIZE

        /** Minimum near clip plane distance (meters) for planar mirror rendering. */
        const val MIN_MIRROR_NEAR: Float = 0.05f

        /**
         * Pure-Kotlin gate deciding whether the ES 3.0 planar mirror reflection pass may execute.
         * Matches [GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection] power/tier/mode
         * guardrails so zero offscreen GPU resources allocate on ES 2.0, software renderers,
         * Battery Saver, GPU overload, constrained tier, PiP, stereo, or 360 cubemap capture.
         */
        fun shouldRenderPlanarMirror(
            isEs3: Boolean,
            fboBroken: Boolean,
            optionalPostAllowed: Boolean,
            pictureInPictureMode: Boolean,
            stereoPreviewEnabled: Boolean,
            cubemapOverrideActive: Boolean,
            isolatedLocalId: Long?,
            hasReflectionProbes: Boolean,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            allowPlanarMirrorsBudget: Boolean = true,
        ): Boolean = isEs3 &&
            !fboBroken &&
            optionalPostAllowed &&
            !pictureInPictureMode &&
            !stereoPreviewEnabled &&
            !cubemapOverrideActive &&
            isolatedLocalId == null &&
            hasReflectionProbes &&
            deviceTier != DeviceTier.CONSTRAINED &&
            allowPlanarMirrorsBudget

        /**
         * Populate reusable [out] with opaque draw items eligible for the planar mirror reflection
         * pass, excluding all `isMirror` prims so mirrors never reflect themselves or create a
         * read/write texture feedback loop. Items in [allReflectionOnlyLocalIds] are included only
         * when they belong to [planarMirrorOnlyLocalIds]; remaining main-pass static items outside
         * [frustumCuller] are skipped while rigged/unbounded items are kept conservatively.
         */
        fun <T> filterOpaqueDrawItemsForMirrorPass(
            opaqueItems: List<GlesDrawItem<T>>,
            out: MutableList<GlesDrawItem<T>>,
            frustumCuller: FrustumCuller? = null,
            allReflectionOnlyLocalIds: Set<Long> = emptySet(),
            planarMirrorOnlyLocalIds: Set<Long> = emptySet(),
        ): List<GlesDrawItem<T>> {
            out.clear()
            for (i in opaqueItems.indices) {
                val item = opaqueItems[i]
                if (item.isMirror) continue
                if (allReflectionOnlyLocalIds.isNotEmpty() && item.localId in allReflectionOnlyLocalIds) {
                    if (planarMirrorOnlyLocalIds.isNotEmpty() && item.localId in planarMirrorOnlyLocalIds) {
                        out += item
                    }
                    continue
                }
                if (frustumCuller != null && !item.isRigged) {
                    val radius = item.worldBoundingRadius
                    if (radius.isFinite() &&
                        item.modelMatrix.size >= 15 &&
                        !frustumCuller.intersectsSphere(
                            item.modelMatrix[12],
                            item.modelMatrix[13],
                            item.modelMatrix[14],
                            radius,
                        )
                    ) {
                        continue
                    }
                }
                out += item
            }
            return out
        }

        /**
         * Populate reusable [out] with opaque draw items eligible for the local reflection probe
         * cubemap pass, excluding all `isMirror` prims. Items in [allReflectionOnlyLocalIds] are
         * included only when they belong to [localProbeOnlyLocalIds]; remaining main-pass static
         * items outside [probeVolume] are skipped while rigged/unbounded items are kept conservatively.
         */
        fun <T> filterOpaqueDrawItemsForLocalProbePass(
            opaqueItems: List<GlesDrawItem<T>>,
            out: MutableList<GlesDrawItem<T>>,
            probeVolume: LocalProbeCullingVolume? = null,
            allReflectionOnlyLocalIds: Set<Long> = emptySet(),
            localProbeOnlyLocalIds: Set<Long> = emptySet(),
        ): List<GlesDrawItem<T>> {
            out.clear()
            for (i in opaqueItems.indices) {
                val item = opaqueItems[i]
                if (item.isMirror) continue
                if (allReflectionOnlyLocalIds.isNotEmpty() && item.localId in allReflectionOnlyLocalIds) {
                    if (localProbeOnlyLocalIds.isNotEmpty() && item.localId in localProbeOnlyLocalIds) {
                        out += item
                    }
                    continue
                }
                if (probeVolume != null && !item.isRigged) {
                    val radius = item.worldBoundingRadius
                    if (radius.isFinite() &&
                        item.modelMatrix.size >= 15 &&
                        !probeVolume.intersectsSphere(
                            item.modelMatrix[12],
                            item.modelMatrix[13],
                            item.modelMatrix[14],
                            radius,
                        )
                    ) {
                        continue
                    }
                }
                out += item
            }
            return out
        }

        /** Compute mipmap level count for a [width] x [height] 2D texture. */
        fun computeMipLevels(width: Int, height: Int): Int {
            val maxDim = maxOf(width, height)
            if (maxDim <= 1) return 1
            return floor(ln(maxDim.toDouble()) / ln(2.0)).toInt() + 1
        }

        /** Exact GPU bytes allocated for the mirror color texture (including mips) + depth renderbuffer. */
        fun computeAllocatedTargetBytes(
            width: Int,
            height: Int,
            mipLevels: Int,
            hasColorTexture: Boolean,
            colorBytesPerPixel: Int,
            hasDepthRenderbuffer: Boolean,
            depthBytesPerPixel: Int,
        ): Long {
            if (width <= 0 || height <= 0) return 0L
            var total = 0L
            if (hasColorTexture && colorBytesPerPixel > 0) {
                var w = width
                var h = height
                val levels = mipLevels.coerceAtLeast(1)
                for (level in 0 until levels) {
                    total += w.toLong() * h.toLong() * colorBytesPerPixel.toLong()
                    w = (w / 2).coerceAtLeast(1)
                    h = (h / 2).coerceAtLeast(1)
                }
            }
            if (hasDepthRenderbuffer && depthBytesPerPixel > 0) {
                total += width.toLong() * height.toLong() * depthBytesPerPixel.toLong()
            }
            return total
        }

        /**
         * Build the reflected view, oblique near-plane projection (with standard perspective
         * fallback), X-flipped `mirrorViewProj` (`det < 0`, matching `GL_CW` winding reversal),
         * `mirrorSkyViewProj`, and `mirrorCamPos` for [mirror].
         *
         * Returns `true` when oblique clipping is active, or `false` when falling back to standard
         * perspective projection (e.g. grazing view angle).
         */
        fun prepareMirrorPassMatrices(
            mainCameraPose: CameraPose,
            fovYDegrees: Double,
            aspect: Double,
            mirror: ResolvedPlanarMirror,
            cameraNear: Float,
            cameraFar: Float,
            standardProjScratch: DoubleArray = DoubleArray(16),
            obliqueProjScratch: DoubleArray = DoubleArray(16),
            outView: FloatArray,
            outProj: FloatArray,
            outViewProj: FloatArray,
            outSkyViewProj: FloatArray,
            outCamPos: FloatArray,
        ): Boolean {
            val reflected = PlanarMirrorMath.reflectCameraPose(
                cameraPose = mainCameraPose,
                planePoint = mirror.planePoint,
                planeNormal = mirror.planeNormal,
            )
            val clampedFov = fovYDegrees.coerceIn(10.0, 150.0)
            val clampedAspect = aspect.coerceIn(0.2, 5.0)
            val near = max(mirror.clipDistance, cameraNear).coerceAtLeast(MIN_MIRROR_NEAR)
            val far = max(cameraFar, near + 1f)

            val standardProj = PlanarMirrorMath.buildPerspectiveProjectionMatrix(
                fovYDegrees = clampedFov,
                aspect = clampedAspect,
                near = near.toDouble(),
                far = far.toDouble(),
                out = standardProjScratch,
            )
            val obliqueProj = PlanarMirrorMath.buildObliqueProjectionMatrix(
                reflectedPose = reflected,
                planePoint = mirror.planePoint,
                planeNormal = mirror.planeNormal,
                standardProjection = standardProj,
                out = obliqueProjScratch,
            )
            val chosenProj = obliqueProj ?: standardProj
            for (i in 0 until 16) {
                outProj[i] = chosenProj[i].toFloat()
            }
            // Flip clip-space X (negate row 0: indices 0, 4, 8, 12) so handedness reverses
            // (det < 0 -> GL_CW winding) while keeping clip-space Z and W bit-identical for exact
            // Lengyel oblique near-plane clipping.
            outProj[0] = -outProj[0]
            outProj[4] = -outProj[4]
            outProj[8] = -outProj[8]
            outProj[12] = -outProj[12]

            GlesLocalProbeCapturePass.buildLookAtMatrix(
                eyeX = reflected.eye.x,
                eyeY = reflected.eye.y,
                eyeZ = reflected.eye.z,
                targetX = reflected.center.x,
                targetY = reflected.center.y,
                targetZ = reflected.center.z,
                upX = reflected.up.x,
                upY = reflected.up.y,
                upZ = reflected.up.z,
                out = outView,
            )
            GlesWaterPlanarReflectionPass.multiplyMat4(outProj, outView, outViewProj)

            // Sky dome uses the standard (non-oblique) X-flipped projection + rotation-only view.
            val skyProj = FloatArray(16) { standardProj[it].toFloat() }
            skyProj[0] = -skyProj[0]
            skyProj[4] = -skyProj[4]
            skyProj[8] = -skyProj[8]
            skyProj[12] = -skyProj[12]
            val skyView = outView.copyOf()
            skyView[12] = 0f
            skyView[13] = 0f
            skyView[14] = 0f
            GlesWaterPlanarReflectionPass.multiplyMat4(skyProj, skyView, outSkyViewProj)

            outCamPos[0] = reflected.eye.x
            outCamPos[1] = reflected.eye.y
            outCamPos[2] = reflected.eye.z
            return obliqueProj != null
        }
    }
}
