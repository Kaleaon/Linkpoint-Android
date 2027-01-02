package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.CloudShadingTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.LocalProbeCullingVolume
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SunShadowCullingVolume
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt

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
    private val gpuMipmapsSupported: Boolean = true,
    private val gl: GlesOffscreenGlHooks = GlesOffscreenGlHooks(),
) {
    private val target = GlesPlanarOffscreenTarget(isEs3 = isEs3, gl = gl)
    private var broken = false
    private var renderedThisFrame = false
    private var reusedThisFrame = false
    private var cachedTargetValid = false
    private var wasActivePreviousFrame = false
    private var framesSinceLastRedraw = 0
    private var lastWaterHeight: Float = Float.NaN
    private var lastCameraPose: CameraPose? = null
    private var lastStructuralVersion: Long = Long.MIN_VALUE
    private var lastViewportWidth = 0
    private var lastViewportHeight = 0

    /** Color texture handle for the rendered or reused planar reflection, or `0` when unavailable. */
    val reflectionTextureId: Int get() = if ((renderedThisFrame || reusedThisFrame) && target.colorTex != 0) target.colorTex else 0

    /** True when the planar reflection texture is ready for the current frame (redrawn or reused). */
    val isReadyThisFrame: Boolean get() = (renderedThisFrame || reusedThisFrame) && target.colorTex != 0

    /** True when the planar reflection FBO was actively redrawn during the current frame. */
    val wasRenderedThisFrame: Boolean get() = renderedThisFrame

    /** True when the current frame reused the cached planar reflection target without redrawing. */
    val wasReusedThisFrame: Boolean get() = reusedThisFrame

    /** True when the allocated target holds a valid cached reflection eligible for temporal reuse. */
    val hasValidCachedTarget: Boolean
        get() = cachedTargetValid && target.colorTex != 0 && target.fbo != 0 && target.depthRb != 0 && !broken

    /** Number of consecutive reuse frames since the last full water reflection FBO redraw. */
    val framesSinceRedraw: Int get() = framesSinceLastRedraw

    /** True when GPU resources are currently allocated. */
    val hasAllocatedTargets: Boolean get() = target.hasAllocatedTargets

    /** True if FBO allocation failed and planar reflections are disabled for this context. */
    val isBroken: Boolean get() = broken

    /** True when the allocated color texture is an HDR floating-point target. */
    val isHdrColorTargetActive: Boolean get() = target.isHdrColorTargetActive

    /** Maximum valid `textureLod` mip index for [reflectionTextureId] (`0f` when unmipped). */
    val maxLod: Float get() = (target.targetMipLevels - 1).coerceAtLeast(0).toFloat()

    /** Exact GPU bytes currently allocated for the planar reflection color (including mips) and depth targets. */
    val allocatedTargetBytes: Long
        get() = computeAllocatedTargetBytes(
            width = target.targetWidth,
            height = target.targetHeight,
            hasColorTexture = target.colorTex != 0,
            colorBytesPerPixel = target.activeColorTarget.bytesPerPixel,
            hasDepthRenderbuffer = target.depthRb != 0,
            depthBytesPerPixel = target.depthBytesPerPixel,
            mipLevels = target.targetMipLevels,
        )

    /**
     * Returns `true` when the currently allocated water reflection target holds a valid cached
     * reflection matching [viewportWidth] x [viewportHeight] and [wantHdrColorTarget].
     */
    fun hasValidTargetFor(
        viewportWidth: Int,
        viewportHeight: Int,
        wantHdrColorTarget: Boolean,
    ): Boolean {
        if (!hasValidCachedTarget || !isEs3) return false
        val (w, h) = computeTargetDimensions(viewportWidth, viewportHeight)
        if (w < MIN_TARGET_DIM || h < MIN_TARGET_DIM) return false
        return target.targetWidth == w &&
            target.targetHeight == h &&
            lastViewportWidth == viewportWidth &&
            lastViewportHeight == viewportHeight &&
            target.allocatedHdrRequested == wantHdrColorTarget
    }

    /**
     * Decide whether pass 0 must redraw the water reflection FBO on the current frame or can reuse
     * the cached reflection texture via [reuseCachedTarget], delegating to
     * [FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass].
     */
    fun shouldRedrawForFrame(
        viewportWidth: Int,
        viewportHeight: Int,
        wantHdrColorTarget: Boolean,
        currentWaterHeight: Float,
        currentPose: CameraPose,
        structuralVersion: Long,
        moderateLoad: Boolean,
    ): Boolean = FilamentRenderPolicy.shouldRedrawWaterPlanarReflectionPass(
        hasValidTarget = hasValidTargetFor(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            wantHdrColorTarget = wantHdrColorTarget,
        ),
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw + 1,
        previousWaterHeight = lastWaterHeight,
        currentWaterHeight = currentWaterHeight,
        previousPose = lastCameraPose,
        currentPose = currentPose,
        structuralVersionChanged = structuralVersion != lastStructuralVersion,
        moderateLoad = moderateLoad,
    )

    /**
     * Reuse the previously rendered cached water reflection texture without binding, clearing,
     * redrawing, or regenerating mipmaps on the FBO.
     */
    fun reuseCachedTarget(): Boolean {
        if (!hasValidCachedTarget || !isEs3) {
            markSkippedThisFrame()
            return false
        }
        renderedThisFrame = false
        reusedThisFrame = true
        wasActivePreviousFrame = true
        framesSinceLastRedraw++
        return true
    }

    /** Clear per-frame readiness and invalidate cached temporal state when skipped. */
    fun markSkippedThisFrame() {
        invalidateCachedState()
    }

    /**
     * Reset temporal reuse state without releasing allocated FBOs, forcing stationary water
     * reflections to redraw on the very next frame (e.g. after an RLVa visual epoch change).
     */
    fun invalidateCachedReflection() {
        invalidateCachedState()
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
        reusedThisFrame = false
        cachedTargetValid = false
        if (!isEs3 || broken) return false
        val (w, h) = computeTargetDimensions(viewportWidth, viewportHeight)
        if (w < MIN_TARGET_DIM || h < MIN_TARGET_DIM) return false

        if (target.needsReallocation(w, h, wantHdrColorTarget)) {
            val mipLevels = if (gpuMipmapsSupported) computeMipLevels(w, h) else 1
            if (!target.allocateTarget(w, h, wantHdrColorTarget, restoreFbo, mipLevels = mipLevels)) {
                releaseTargets()
                broken = true
                gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
                gl.glActiveTexture(GLES20.GL_TEXTURE0)
                return false
            }
        }

        lastViewportWidth = viewportWidth
        lastViewportHeight = viewportHeight
        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target.fbo)
        gl.glViewport(0, 0, target.targetWidth, target.targetHeight)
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
        cameraPose: CameraPose? = null,
        waterHeight: Float = Float.NaN,
        structuralVersion: Long = Long.MIN_VALUE,
    ) {
        if (isEs3 && target.fbo != 0) {
            gl.glInvalidateFramebuffer(
                GLES20.GL_FRAMEBUFFER,
                GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true),
            )
            renderedThisFrame = target.colorTex != 0
        }
        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        gl.glViewport(
            restoreViewportX,
            restoreViewportY,
            restoreWidth.coerceAtLeast(1),
            restoreHeight.coerceAtLeast(1),
        )
        if (renderedThisFrame && target.colorTex != 0 && gpuMipmapsSupported && target.targetMipLevels > 1) {
            gl.glActiveTexture(GLES20.GL_TEXTURE0)
            gl.glBindTexture(GLES20.GL_TEXTURE_2D, target.colorTex)
            gl.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            gl.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        if (renderedThisFrame && target.colorTex != 0) {
            cachedTargetValid = true
            wasActivePreviousFrame = true
            framesSinceLastRedraw = 0
            lastWaterHeight = waterHeight
            lastCameraPose = cameraPose
            lastStructuralVersion = structuralVersion
        } else {
            invalidateCachedState()
        }
    }

    /**
     * Release FBO, color texture, and depth renderbuffer while the EGL context is current.
     * Safe to call repeatedly or when unallocated.
     */
    fun releaseTargets() {
        invalidateCachedState()
        lastViewportWidth = 0
        lastViewportHeight = 0
        target.releaseTargets()
    }

    /**
     * Drop all cached GL handles after `EGL_CONTEXT_LOST` without issuing `glDelete*` calls
     * against an invalidated context.
     */
    fun resetAfterContextLoss() {
        target.resetAfterContextLoss()
        broken = false
        invalidateCachedState()
        lastViewportWidth = 0
        lastViewportHeight = 0
    }

    private fun invalidateCachedState() {
        renderedThisFrame = false
        reusedThisFrame = false
        cachedTargetValid = false
        wasActivePreviousFrame = false
        framesSinceLastRedraw = 0
        lastWaterHeight = Float.NaN
        lastCameraPose = null
        lastStructuralVersion = Long.MIN_VALUE
    }

    /** Destroy all GPU resources on an active GL context. */
    fun destroy() {
        releaseTargets()
    }

    companion object {
        const val GL_CONTEXT_LOST: Int = GlesPostBloomPass.GL_CONTEXT_LOST

        /** Minimum camera elevation above `waterHeight` (meters) required to run the planar reflection pass. */
        const val MIN_CAMERA_CLEARANCE_METERS: Float = 0.05f

        /**
         * Drains up to [maxIterations] pre-existing GL error flags before probing reflection FBO
         * attachment formats so EGL context loss cannot spin the GL thread indefinitely.
         *
         * Returns `true` once [getError] reaches [glNoError], or `false` immediately on
         * [glContextLost] (`0x0507`) or if errors persist past [maxIterations].
         */
        fun drainGlErrors(
            glNoError: Int = GLES20.GL_NO_ERROR,
            glContextLost: Int = GL_CONTEXT_LOST,
            maxIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
            getError: () -> Int = GLES20::glGetError,
        ): Boolean = GlesPostBloomPass.drainGlErrors(
            glNoError = glNoError,
            glContextLost = glContextLost,
            maxIterations = maxIterations,
            getError = getError,
        )

        /**
         * Write the mirrored camera position across `z = waterHeight` into [out] without allocating:
         * `(camPos[0], camPos[1], 2 * waterHeight - camPos[2])`.
         */
        fun buildMirroredCameraPos(
            camPos: FloatArray,
            waterHeight: Float,
            out: FloatArray,
        ) {
            out[0] = camPos[0]
            out[1] = camPos[1]
            out[2] = 2f * waterHeight - camPos[2]
        }

        /** Upload `uWaterClipZ` on a non-UBO program when the shader declares the uniform. */
        fun uploadWaterClipUniform(
            program: GlesProgram,
            waterClipZ: Float,
        ) {
            val loc = program.uniform("uWaterClipZ")
            if (loc >= 0) {
                GLES20.glUniform1f(loc, waterClipZ)
            }
        }

        /** Small downward clip bias (meters) below `waterHeight` to prevent shoreline reflection cracks. */
        const val WATER_CLIP_BIAS_METERS: Float = 0.03f

        /** Minimum target dimension (pixels) required before allocating the half-res reflection FBO. */
        const val MIN_TARGET_DIM: Int = 16

        /** Upper cap on reflection FBO dimension (pixels) to bound memory bandwidth on 4K displays. */
        const val MAX_TARGET_DIM: Int = 1024

        /** Compute mipmap level count for a [width] x [height] 2D reflection texture. */
        fun computeMipLevels(width: Int, height: Int): Int {
            val maxDim = maxOf(width, height)
            if (maxDim <= 1) return 1
            return floor(ln(maxDim.toDouble()) / ln(2.0)).toInt() + 1
        }

        fun computeAllocatedTargetBytes(
            width: Int,
            height: Int,
            hasColorTexture: Boolean,
            colorBytesPerPixel: Int,
            hasDepthRenderbuffer: Boolean,
            depthBytesPerPixel: Int,
            mipLevels: Int = 1,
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
         * Pure-Kotlin gate deciding whether filtered transparent scene items (`buckets.transparent`)
         * should be submitted during the water planar reflection pass. Sheds transparent reflection
         * draws under GPU overload, thermal throttling, constrained tiers, or non-FULL governor
         * budgets so opaque water reflections remain available without frame drops.
         */
        fun shouldRenderTransparentReflections(
            deviceTier: DeviceTier,
            gpuOverloaded: Boolean,
            thermalThrottling: Boolean = false,
            budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        ): Boolean = deviceTier != DeviceTier.CONSTRAINED &&
            !gpuOverloaded &&
            !thermalThrottling &&
            budgetTier == AdaptiveFrameGovernor.BudgetTier.FULL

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
            allowPlanarMirrorsBudget: Boolean = true,
            shadowDetail: Int = 1,
        ): Boolean = isEs3 &&
            !fboBroken &&
            optionalPostAllowed &&
            shadowDetail > 0 &&
            allowPlanarMirrorsBudget &&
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

/**
 * Reusable render-thread state for mirrored planar water reflection frustum culling and
 * main/reflection draw-bucket filtering without per-frame scratch allocations.
 */
internal class GlesPlanarReflectionCullingState {
    val reflViewMat = FloatArray(16)
    val reflViewProjMat = FloatArray(16)
    val reflSkyViewMat = FloatArray(16)
    val reflSkyViewProjMat = FloatArray(16)
    val reflCamPos = FloatArray(3)
    var reflectionFrustumCuller: FrustumCuller? = null
        private set
    var localProbeCullingVolume: LocalProbeCullingVolume? = null
        private set
    var planarMirrorFrustumCuller: FrustumCuller? = null
        private set
    var activePlanarMirror: ResolvedPlanarMirror? = null
        private set
    var sunShadowCullingVolume: SunShadowCullingVolume? = null
        private set
    var sunShadowMaxCasters: Int = 0
        private set
    private val _projectorShadowFrustums = ArrayList<FrustumCuller>(MAX_PROJECTOR_SHADOW_FRUSTUMS)
    val projectorShadowFrustums: List<FrustumCuller>
        get() = _projectorShadowFrustums
    val hasAnyActivePass: Boolean
        get() =
            reflectionFrustumCuller != null ||
                localProbeCullingVolume != null ||
                planarMirrorFrustumCuller != null ||
                sunShadowCullingVolume != null ||
                _projectorShadowFrustums.isNotEmpty()
    val nonMainLocalIds = HashSet<Long>()
    val reflectionOnlyLocalIds = HashSet<Long>()
    val waterReflectionOnlyLocalIds = HashSet<Long>()
    val localProbeOnlyLocalIds = HashSet<Long>()
    val planarMirrorOnlyLocalIds = HashSet<Long>()
    val shadowOnlyLocalIds = HashSet<Long>()
    val sunShadowOnlyLocalIds = HashSet<Long>()
    val projectorShadowOnlyLocalIds = HashSet<Long>()
    val mainOpaqueScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    val mainTransparentScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(128)
    val reflOpaqueScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    val reflTransmissiveScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(64)
    val reflTransparentScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(128)
    val planarMirrorOpaqueScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    val planarMirrorTransmissiveScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(64)
    val planarMirrorTransparentScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(128)
    val localProbeOpaqueScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    val localProbeTransmissiveScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(64)
    val sunShadowOpaqueScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    val projectorShadowOpaqueScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(256)
    val transparentSortScratch = GlesTransparentSortScratch(128)

    private var cacheValid = false
    private var eyeX = 0f
    private var eyeY = 0f
    private var eyeZ = 0f
    private var centerX = 0f
    private var centerY = 0f
    private var centerZ = 0f
    private var upX = 0f
    private var upY = 0f
    private var upZ = 0f
    private var fov = 0f
    private var aspect = 0f
    private var far = 0f
    private var waterHeight = 0f

    fun updateFrustum(
        eligible: Boolean,
        pose: CameraPose,
        fovDegrees: Float,
        safeAspect: Float,
        near: Float,
        farDist: Float,
        waterHeight: Float,
    ) {
        if (!eligible) {
            reflectionFrustumCuller = null
            cacheValid = false
            return
        }
        if (cacheValid &&
            reflectionFrustumCuller != null &&
            eyeX == pose.eye.x &&
            eyeY == pose.eye.y &&
            eyeZ == pose.eye.z &&
            centerX == pose.center.x &&
            centerY == pose.center.y &&
            centerZ == pose.center.z &&
            upX == pose.up.x &&
            upY == pose.up.y &&
            upZ == pose.up.z &&
            fov == fovDegrees &&
            aspect == safeAspect &&
            far == farDist &&
            this.waterHeight == waterHeight
        ) {
            return
        }
        reflectionFrustumCuller =
            FrustumCuller.fromMirroredCamera(
                pose = pose.copy(fovYDegrees = fovDegrees),
                waterHeight = waterHeight,
                aspect = safeAspect,
                near = near,
                far = farDist,
            )
        eyeX = pose.eye.x
        eyeY = pose.eye.y
        eyeZ = pose.eye.z
        centerX = pose.center.x
        centerY = pose.center.y
        centerZ = pose.center.z
        upX = pose.up.x
        upY = pose.up.y
        upZ = pose.up.z
        fov = fovDegrees
        aspect = safeAspect
        far = farDist
        this.waterHeight = waterHeight
        cacheValid = true
    }

    fun recordReflectionOnlyCandidates(candidates: List<SceneDrawCandidate>) {
        nonMainLocalIds.clear()
        reflectionOnlyLocalIds.clear()
        waterReflectionOnlyLocalIds.clear()
        localProbeOnlyLocalIds.clear()
        planarMirrorOnlyLocalIds.clear()
        shadowOnlyLocalIds.clear()
        sunShadowOnlyLocalIds.clear()
        projectorShadowOnlyLocalIds.clear()
        for (i in candidates.indices) {
            val c = candidates[i]
            val mask = c.visibilityMask
            val isMain = c.isMainPass
            if (!isMain) {
                val id = c.obj.localId
                val _ = nonMainLocalIds.add(id)
                if (c.reflectionOnly) {
                    val _ = reflectionOnlyLocalIds.add(id)
                    if ((mask and SceneDrawCandidate.PASS_WATER_REFLECTION) != 0) {
                        val _ = waterReflectionOnlyLocalIds.add(id)
                    }
                    if ((mask and SceneDrawCandidate.PASS_LOCAL_PROBE) != 0) {
                        val _ = localProbeOnlyLocalIds.add(id)
                    }
                    if ((mask and SceneDrawCandidate.PASS_PLANAR_MIRROR) != 0) {
                        val _ = planarMirrorOnlyLocalIds.add(id)
                    }
                }
                val hasSunShadow = (mask and SceneDrawCandidate.PASS_SUN_SHADOW) != 0
                val hasProjectorShadow = (mask and SceneDrawCandidate.PASS_PROJECTOR_SHADOW) != 0
                if (hasSunShadow || hasProjectorShadow) {
                    val _ = shadowOnlyLocalIds.add(id)
                    if (hasSunShadow) {
                        val _ = sunShadowOnlyLocalIds.add(id)
                    }
                    if (hasProjectorShadow) {
                        val _ = projectorShadowOnlyLocalIds.add(id)
                    }
                }
            }
        }
    }

    fun isShadowOnly(localId: Long): Boolean = localId in shadowOnlyLocalIds && localId !in reflectionOnlyLocalIds

    fun updateShadowVolumes(
        isEs3: Boolean,
        shadowDetail: Int,
        batterySaverEnabled: Boolean,
        sunCascadeReduction: Int,
        allowSpotShadows: Boolean,
        gpuOverloaded: Boolean,
        thermalThrottling: Boolean,
        deviceTier: DeviceTier,
        focusPos: Vec3,
        drawDistanceMeters: Float,
        lightDir: FloatArray,
        activeProjectors: List<GlesActiveProjector>,
    ) {
        val sunEligible = shouldRenderGlesSunShadowMap(
            isEs3 = isEs3,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            sunCascadeReduction = sunCascadeReduction,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
            deviceTier = deviceTier,
        )
        val sunElevationOk =
            if (sunEligible && lightDir.size >= 3) {
                val lx = lightDir[0]
                val ly = lightDir[1]
                val lz = lightDir[2]
                val len = sqrt(lx * lx + ly * ly + lz * lz)
                len >= 1e-4f && lz / len > 0.03f
            } else {
                false
            }
        if (sunElevationOk) {
            val policy = resolveGlesSunShadowCasterPolicy(
                deviceTier = deviceTier,
                sunCascadeReduction = sunCascadeReduction,
            )
            val cullingHalfExtent = resolveGlesSunShadowCullingHalfExtent(
                deviceTier = deviceTier,
                sunCascadeReduction = sunCascadeReduction,
                policy = policy,
            )
            sunShadowMaxCasters = policy.maxCasters
            val next = SunShadowCullingVolume.fromHalfExtent(
                center = focusPos,
                halfExtentMeters = cullingHalfExtent,
                drawDistanceMeters = drawDistanceMeters,
                tinyObjectRadiusMeters = policy.tinyObjectRadiusMeters,
                tinyObjectMaxDistanceMeters = policy.tinyObjectMaxDistanceMeters,
            )
            val prev = sunShadowCullingVolume
            if (prev == null || prev != next) {
                sunShadowCullingVolume = next
            }
        } else {
            sunShadowCullingVolume = null
            sunShadowMaxCasters = 0
        }

        _projectorShadowFrustums.clear()
        val projectorEligible = shouldRenderGlesProjectorShadowMap(
            isEs3 = isEs3,
            hasActiveProjector = activeProjectors.isNotEmpty(),
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            gpuOverloaded = gpuOverloaded,
            allowSpotShadows = allowSpotShadows,
            sunCascadeReduction = sunCascadeReduction,
            deviceTier = deviceTier,
        )
        if (projectorEligible) {
            val count = minOf(activeProjectors.size, MAX_PROJECTOR_SHADOW_FRUSTUMS)
            for (i in 0 until count) {
                val _ = _projectorShadowFrustums.add(FrustumCuller.fromSpotProjector(activeProjectors[i].projector))
            }
        }
    }

    fun prepareReflectionPassMatrices(
        viewMat: FloatArray,
        projMat: FloatArray,
        skyViewMat: FloatArray,
        viewCamPos: FloatArray,
        waterHeight: Float,
    ): Float {
        GlesWaterPlanarReflectionPass.buildMirroredCameraPos(viewCamPos, waterHeight, reflCamPos)
        GlesWaterPlanarReflectionPass.buildMirroredViewProj(viewMat, projMat, waterHeight, reflViewMat, reflViewProjMat)
        viewMat.copyInto(skyViewMat, destinationOffset = 0, startIndex = 0, endIndex = 16)
        skyViewMat[12] = 0f
        skyViewMat[13] = 0f
        skyViewMat[14] = 0f
        GlesWaterPlanarReflectionPass.buildMirroredSkyViewProj(skyViewMat, projMat, reflSkyViewMat, reflSkyViewProjMat)
        return waterHeight - GlesWaterPlanarReflectionPass.WATER_CLIP_BIAS_METERS
    }

    fun updateLocalProbeVolume(
        eligible: Boolean,
        probeLocalId: Long?,
        probeCenter: Vec3?,
        probeScale: Vec3?,
        drawDistanceMeters: Float,
    ) {
        if (!eligible || probeLocalId == null || probeCenter == null || probeScale == null) {
            localProbeCullingVolume = null
            return
        }
        val next = LocalProbeCullingVolume.fromProbe(
            probeLocalId = probeLocalId,
            center = probeCenter,
            scale = probeScale,
            drawDistanceMeters = drawDistanceMeters,
        )
        val prev = localProbeCullingVolume
        if (prev == null || prev != next) {
            localProbeCullingVolume = next
        }
    }

    fun updatePlanarMirrorFrustum(
        eligible: Boolean,
        mirror: ResolvedPlanarMirror?,
        pose: CameraPose,
        fovDegrees: Float,
        safeAspect: Float,
        near: Float,
        farDist: Float,
    ) {
        if (!eligible || mirror == null) {
            activePlanarMirror = null
            planarMirrorFrustumCuller = null
            return
        }
        activePlanarMirror = mirror
        val reflectedPose = PlanarMirrorMath.reflectCameraPose(
            cameraPose = pose.copy(fovYDegrees = fovDegrees),
            planePoint = mirror.planePoint,
            planeNormal = mirror.planeNormal,
        )
        planarMirrorFrustumCuller = FrustumCuller.fromCamera(
            pose = reflectedPose,
            aspect = safeAspect,
            near = near,
            far = farDist,
        )
    }

    fun filterMainOpaque(opaque: List<GlesDrawItem<GlesMeshBuffer>>): List<GlesDrawItem<GlesMeshBuffer>> = filterDrawItemsForMainPass(opaque, nonMainLocalIds, mainOpaqueScratch)

    fun filterMainTransparent(transparent: List<GlesDrawItem<GlesMeshBuffer>>): List<GlesDrawItem<GlesMeshBuffer>> = filterDrawItemsForMainPass(transparent, nonMainLocalIds, mainTransparentScratch)

    fun filterSunShadowOpaque(opaque: List<GlesDrawItem<GlesMeshBuffer>>): List<GlesDrawItem<GlesMeshBuffer>> = filterOpaqueDrawItemsForShadowPass(
        opaqueItems = opaque,
        nonMainLocalIds = nonMainLocalIds,
        shadowOnlyLocalIds = sunShadowOnlyLocalIds,
        out = sunShadowOpaqueScratch,
    )

    fun filterProjectorShadowOpaque(opaque: List<GlesDrawItem<GlesMeshBuffer>>): List<GlesDrawItem<GlesMeshBuffer>> = filterOpaqueDrawItemsForShadowPass(
        opaqueItems = opaque,
        nonMainLocalIds = nonMainLocalIds,
        shadowOnlyLocalIds = projectorShadowOnlyLocalIds,
        out = projectorShadowOpaqueScratch,
    )

    fun filterReflectionOpaque(opaque: List<GlesDrawItem<GlesMeshBuffer>>): List<GlesDrawItem<GlesMeshBuffer>> = filterOpaqueDrawItemsForReflectionPass(
        opaqueItems = opaque,
        reflectionCuller = reflectionFrustumCuller,
        reflectionOnlyLocalIds = waterReflectionOnlyLocalIds,
        out = reflOpaqueScratch,
        allReflectionOnlyLocalIds = nonMainLocalIds,
    )

    fun filterReflectionTransmissive(
        transmissive: List<GlesDrawItem<GlesMeshBuffer>>,
        cameraPos: FloatArray? = null,
    ): List<GlesDrawItem<GlesMeshBuffer>> = filterTransparentDrawItemsForReflectionPass(
        transparentItems = transmissive,
        reflectionCuller = reflectionFrustumCuller,
        reflectionOnlyLocalIds = waterReflectionOnlyLocalIds,
        out = reflTransmissiveScratch,
        allReflectionOnlyLocalIds = nonMainLocalIds,
        cameraPos = cameraPos,
        sortScratch = transparentSortScratch,
    )

    fun filterReflectionTransparent(
        transparent: List<GlesDrawItem<GlesMeshBuffer>>,
        cameraPos: FloatArray? = null,
    ): List<GlesDrawItem<GlesMeshBuffer>> = filterTransparentDrawItemsForReflectionPass(
        transparentItems = transparent,
        reflectionCuller = reflectionFrustumCuller,
        reflectionOnlyLocalIds = waterReflectionOnlyLocalIds,
        out = reflTransparentScratch,
        allReflectionOnlyLocalIds = nonMainLocalIds,
        cameraPos = cameraPos,
        sortScratch = transparentSortScratch,
    )

    fun filterPlanarMirrorOpaque(opaque: List<GlesDrawItem<GlesMeshBuffer>>): List<GlesDrawItem<GlesMeshBuffer>> = GlesPlanarMirrorPass.filterOpaqueDrawItemsForMirrorPass(
        opaqueItems = opaque,
        out = planarMirrorOpaqueScratch,
        frustumCuller = planarMirrorFrustumCuller,
        allReflectionOnlyLocalIds = nonMainLocalIds,
        planarMirrorOnlyLocalIds = planarMirrorOnlyLocalIds,
    )

    fun filterPlanarMirrorTransmissive(
        transmissive: List<GlesDrawItem<GlesMeshBuffer>>,
        cameraPos: FloatArray? = null,
    ): List<GlesDrawItem<GlesMeshBuffer>> = GlesPlanarMirrorPass.filterTransmissiveDrawItemsForMirrorPass(
        transmissiveItems = transmissive,
        out = planarMirrorTransmissiveScratch,
        frustumCuller = planarMirrorFrustumCuller,
        allReflectionOnlyLocalIds = nonMainLocalIds,
        planarMirrorOnlyLocalIds = planarMirrorOnlyLocalIds,
        cameraPos = cameraPos,
        sortScratch = transparentSortScratch,
    )

    fun filterPlanarMirrorTransparent(
        transparent: List<GlesDrawItem<GlesMeshBuffer>>,
        cameraPos: FloatArray? = null,
    ): List<GlesDrawItem<GlesMeshBuffer>> = GlesPlanarMirrorPass.filterTransparentDrawItemsForMirrorPass(
        transparentItems = transparent,
        out = planarMirrorTransparentScratch,
        frustumCuller = planarMirrorFrustumCuller,
        allReflectionOnlyLocalIds = nonMainLocalIds,
        planarMirrorOnlyLocalIds = planarMirrorOnlyLocalIds,
        cameraPos = cameraPos,
        sortScratch = transparentSortScratch,
    )

    fun filterLocalProbeOpaque(opaque: List<GlesDrawItem<GlesMeshBuffer>>): List<GlesDrawItem<GlesMeshBuffer>> = GlesPlanarMirrorPass.filterOpaqueDrawItemsForLocalProbePass(
        opaqueItems = opaque,
        out = localProbeOpaqueScratch,
        probeVolume = localProbeCullingVolume,
        allReflectionOnlyLocalIds = nonMainLocalIds,
        localProbeOnlyLocalIds = localProbeOnlyLocalIds,
    )

    fun filterLocalProbeTransmissive(
        transmissive: List<GlesDrawItem<GlesMeshBuffer>>,
        cameraPos: FloatArray? = null,
    ): List<GlesDrawItem<GlesMeshBuffer>> = GlesPlanarMirrorPass.filterTransmissiveDrawItemsForLocalProbePass(
        transmissiveItems = transmissive,
        out = localProbeTransmissiveScratch,
        probeVolume = localProbeCullingVolume,
        allReflectionOnlyLocalIds = nonMainLocalIds,
        localProbeOnlyLocalIds = localProbeOnlyLocalIds,
        cameraPos = cameraPos,
        sortScratch = transparentSortScratch,
    )

    fun resetWaterReflectionPass() {
        reflectionFrustumCuller = null
        cacheValid = false
        waterReflectionOnlyLocalIds.clear()
        clearAndTrim(reflOpaqueScratch)
        clearAndTrim(reflTransmissiveScratch)
        clearAndTrim(reflTransparentScratch)
        if (!hasAnyActivePass) {
            reset()
        }
    }

    fun resetLocalProbePass() {
        localProbeCullingVolume = null
        localProbeOnlyLocalIds.clear()
        clearAndTrim(localProbeOpaqueScratch)
        clearAndTrim(localProbeTransmissiveScratch)
        if (!hasAnyActivePass) {
            reset()
        }
    }

    fun resetPlanarMirrorPass() {
        planarMirrorFrustumCuller = null
        activePlanarMirror = null
        planarMirrorOnlyLocalIds.clear()
        clearAndTrim(planarMirrorOpaqueScratch)
        clearAndTrim(planarMirrorTransmissiveScratch)
        clearAndTrim(planarMirrorTransparentScratch)
        if (!hasAnyActivePass) {
            reset()
        }
    }

    fun reset() {
        reflectionFrustumCuller = null
        localProbeCullingVolume = null
        planarMirrorFrustumCuller = null
        activePlanarMirror = null
        sunShadowCullingVolume = null
        sunShadowMaxCasters = 0
        _projectorShadowFrustums.clear()
        cacheValid = false
        nonMainLocalIds.clear()
        reflectionOnlyLocalIds.clear()
        waterReflectionOnlyLocalIds.clear()
        localProbeOnlyLocalIds.clear()
        planarMirrorOnlyLocalIds.clear()
        shadowOnlyLocalIds.clear()
        sunShadowOnlyLocalIds.clear()
        projectorShadowOnlyLocalIds.clear()
        clearAndTrim(mainOpaqueScratch)
        clearAndTrim(mainTransparentScratch)
        clearAndTrim(reflOpaqueScratch)
        clearAndTrim(reflTransmissiveScratch)
        clearAndTrim(reflTransparentScratch)
        clearAndTrim(planarMirrorOpaqueScratch)
        clearAndTrim(planarMirrorTransmissiveScratch)
        clearAndTrim(planarMirrorTransparentScratch)
        clearAndTrim(localProbeOpaqueScratch)
        clearAndTrim(localProbeTransmissiveScratch)
        clearAndTrim(sunShadowOpaqueScratch)
        clearAndTrim(projectorShadowOpaqueScratch)
        transparentSortScratch.clear()
    }

    private fun clearAndTrim(list: ArrayList<GlesDrawItem<GlesMeshBuffer>>) {
        list.clear()
        list.trimToSize()
    }

    companion object {
        private const val MAX_PROJECTOR_SHADOW_FRUSTUMS = 2
    }
}

internal fun GlesWorldRenderer.renderWaterPlanarReflectionPass(
    vx: Int,
    vy: Int,
    vw: Int,
    vh: Int,
    pose: CameraPose,
    fov: Float,
    vpAspect: Float,
    es3Pipeline: Boolean,
    instancingEnabled: Boolean,
    linearSceneOutput: Boolean,
    directToneMap: Boolean,
    shaderTimeSeconds: Float,
    allowOptionalPostForViewport: Boolean,
    lib: GlesShaderLibrary,
    tex: GlesTextureCache,
    env: GlesEnvironmentPasses,
    buckets: GlesDrawListBuckets<GlesMeshBuffer>,
    aurora: AuroraAtmosphereFrame,
    post: GlesPostBloomPass?,
    effectiveFilter: RenderDebugFilter,
    studioOverride: Boolean,
    allowRedraw: Boolean = true,
): Boolean {
    val reflPass = waterReflectionPass
    val canRunPlanarReflection =
        GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
            isEs3 = es3Pipeline,
            fboBroken = post?.isFboBroken == true || reflPass?.isBroken == true,
            optionalPostAllowed = allowOptionalPostForViewport,
            pictureInPictureMode = pictureInPictureMode,
            stereoPreviewEnabled = activeFrameEffectiveStereoActive,
            cubemapOverrideActive = cubemapPoseOverride != null,
            showWater = effectiveFilter.showWater,
            isolatedLocalId = effectiveFilter.isolatedLocalId,
            cameraZ = viewCamPos[2],
            waterHeight = lighting.waterHeight,
            allowPlanarMirrorsBudget = currentBudget.allowPlanarMirrors,
            shadowDetail = effectiveShadowDetail,
        )
    if (reflPass == null) return canRunPlanarReflection

    val reflRestoreFbo = post?.activeSceneFboId ?: 0
    if (!canRunPlanarReflection) {
        val _ = handleGlesWaterPlanarReflectionDisabled(
            canRunWaterReflection = false,
            hasAllocatedTargets = reflPass.hasAllocatedTargets,
            releaseTargets = reflPass::releaseTargets,
            markSkippedThisFrame = reflPass::markSkippedThisFrame,
            resetCullingState = reflectionCulling::resetWaterReflectionPass,
        )
        return false
    }

    val waterVisibleInFrustum = FilamentRenderPolicy.isWaterVisibleInFrustum(
        pose = pose,
        aspect = vpAspect.coerceAtLeast(0.2f),
        fovDegrees = fov,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        waterHeight = lighting.waterHeight,
        near = CAMERA_NEAR,
    )
    if (!waterVisibleInFrustum) {
        reflPass.markSkippedThisFrame()
        return true
    }

    val structuralVer = reflectionCacheVersion()
    val moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL
    val shouldRedrawWater = reflPass.shouldRedrawForFrame(
        viewportWidth = vw,
        viewportHeight = vh,
        wantHdrColorTarget = linearSceneOutput,
        currentWaterHeight = lighting.waterHeight,
        currentPose = pose,
        structuralVersion = structuralVer,
        moderateLoad = moderateLoad,
    )
    if (!shouldRedrawWater && reflPass.reuseCachedTarget()) {
        // Cached water reflection FBO texture and reflViewProjMat reused without redrawing.
        return true
    }
    if (!allowRedraw) {
        // Deferred by OffscreenPassBudgetArbiter: preserve cached reflection target (if any) and
        // increment framesSinceLastRedraw without binding FBO, drawing, or releasing targets.
        if (reflPass.hasValidCachedTarget) {
            val _ = reflPass.reuseCachedTarget()
        }
        return true
    }

    if (reflPass.beginPass(vw, vh, wantHdrColorTarget = linearSceneOutput, restoreFbo = reflRestoreFbo)) {
        runWithMirroredWindingGuard(
            setFrontFace = GLES20::glFrontFace,
            setOffscreenReflectionPassActive = { offscreenReflectionPassActive = it },
            onCompleted = {
                reflPass.endPass(
                    restoreFbo = reflRestoreFbo,
                    restoreViewportX = vx,
                    restoreViewportY = vy,
                    restoreWidth = vw,
                    restoreHeight = vh,
                    cameraPose = pose,
                    waterHeight = lighting.waterHeight,
                    structuralVersion = structuralVer,
                )
            },
            onAborted = {
                reflPass.markSkippedThisFrame()
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, reflRestoreFbo)
                GLES20.glViewport(vx, vy, vw.coerceAtLeast(1), vh.coerceAtLeast(1))
            },
        ) {
            val reflCamPos = reflectionCulling.reflCamPos
            val reflectionClipZ = reflectionCulling.prepareReflectionPassMatrices(viewMat, projMat, skyViewMat, viewCamPos, lighting.waterHeight)
            val suppressReflUnderwaterFog =
                GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(viewCamPos[2], reflCamPos[2], lighting.waterHeight)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LESS)
            GLES20.glDepthMask(true)
            if (es3Pipeline && uniformBuffers.isReady) {
                uniformBuffers.uploadFrame(
                    viewProj = reflectionCulling.reflViewProjMat,
                    fogColor = aurora.skyFogHorizonColor,
                    waterHeight = lighting.waterHeight,
                    fogDensity = aurora.skyFogDensity,
                    fogHeightFalloff = aurora.skyFogHeightFalloff,
                    bloomStrength = aurora.bloomStrength,
                    toneMapEnabled = if (directToneMap) 1f else 0f,
                    fogInscatter = aurora.fogInscatterColor,
                    waterFogColor = lighting.fogColor,
                    waterFogDensity = lighting.fogDensity,
                    waterFogKS = lighting.fogKS,
                    camPos = reflCamPos,
                    lightCount = activeLights.size,
                    lightDir = lighting.lightDir,
                    lightColor = lighting.lightColor,
                    ambientColor = lighting.ambient,
                    lightPosRange = lightPosRangeBuf,
                    lightColorInt = lightColorIntBuf,
                    waterClipZ = reflectionClipZ,
                    suppressUnderwaterCamFog = suppressReflUnderwaterFog,
                )
            }
            if (effectiveFilter.showSky && !studioOverride) {
                env.drawSky(
                    lib[GlesShaderProgramId.SKY],
                    reflectionCulling.reflSkyViewProjMat,
                    shaderTimeSeconds,
                    aurora,
                    directToneMap = directToneMap,
                    allowAurora = false,
                    counters = offscreenFrameCounters,
                    cloudsProgram = if (env.hasActiveClouds) lib[GlesShaderProgramId.SKY_CLOUDS] else null,
                    cloudsPaused = auroraSettings.cloudsPaused,
                    cloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP,
                )
            }
            if (effectiveFilter.showTerrain && effectiveFilter.isolatedLocalId == null) {
                env.drawTerrain(
                    lib[GlesShaderProgramId.TERRAIN],
                    reflectionCulling.reflViewProjMat,
                    lighting,
                    reflCamPos,
                    aurora,
                    linearOutput = linearSceneOutput,
                    frustumCuller = reflectionCulling.reflectionFrustumCuller,
                    maxDrawDistance = effectiveDrawDistanceMeters(),
                    uboReady = es3Pipeline && uniformBuffers.isReady,
                    lightCount = activeLights.size,
                    lightPosRange = lightPosRangeBuf,
                    lightColorInt = lightColorIntBuf,
                    projectors = activeProjectors,
                    projectorBuffers = projectorUniformBuffers,
                    counters = offscreenFrameCounters,
                    skyIbl = skyIblManager,
                    iblAmbiance = localProbeAmbiance.currentAmbiance,
                    waterClipZ = reflectionClipZ,
                    suppressUnderwaterCamFog = suppressReflUnderwaterFog,
                )
            }
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            val reflOpaque = reflectionCulling.filterReflectionOpaque(buckets.opaque)
            val reflOpaqueBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                sourceOpaque = buckets.opaque,
                sourceBatches = buckets.opaqueBatches,
                filteredOpaque = reflOpaque,
                scratch = filteredOpaqueBatchScratch,
                instancingEnabled = instancingEnabled,
            )
            val reflTransmissive = reflectionCulling.filterReflectionTransmissive(buckets.transmissive, reflCamPos)
            val reflTransparent =
                if (GlesWaterPlanarReflectionPass.shouldRenderTransparentReflections(
                        deviceTier = deviceTier,
                        gpuOverloaded = framePacing.isGpuOverloaded,
                        thermalThrottling = isThermalThrottling,
                        budgetTier = currentBudget.tier,
                    )
                ) {
                    reflectionCulling.filterReflectionTransparent(buckets.transparent, reflCamPos)
                } else {
                    emptyList()
                }
            offscreenReflectionPassActive = true
            drawBucket(
                reflOpaque,
                lib,
                tex,
                env,
                aurora,
                directToneMap,
                isTransparentPass = false,
                cameraPos = reflCamPos,
                viewProj = reflectionCulling.reflViewProjMat,
                batches = reflOpaqueBatches,
                counters = offscreenFrameCounters,
                suppressUnderwaterCamFog = suppressReflUnderwaterFog,
            )
            drawTransmissiveReflectionBucket(
                items = reflTransmissive,
                lib = lib,
                tex = tex,
                env = env,
                aurora = aurora,
                directToneMap = directToneMap,
                cameraPos = reflCamPos,
                viewProj = reflectionCulling.reflViewProjMat,
                suppressUnderwaterCamFog = suppressReflUnderwaterFog,
            )
            if (reflTransparent.isNotEmpty()) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDepthMask(false)
                GLES20.glEnable(GLES20.GL_CULL_FACE)
                GLES20.glCullFace(GLES20.GL_BACK)
                try {
                    drawBucket(
                        reflTransparent,
                        lib,
                        tex,
                        env,
                        aurora,
                        directToneMap,
                        isTransparentPass = true,
                        cameraPos = reflCamPos,
                        viewProj = reflectionCulling.reflViewProjMat,
                        counters = offscreenFrameCounters,
                        suppressUnderwaterCamFog = suppressReflUnderwaterFog,
                    )
                } finally {
                    GLES20.glDepthMask(true)
                    GLES20.glDisable(GLES20.GL_BLEND)
                    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                    GLES20.glEnable(GLES20.GL_CULL_FACE)
                    GLES20.glCullFace(GLES20.GL_BACK)
                }
            }
        }
        if (es3Pipeline && uniformBuffers.isReady) {
            uniformBuffers.uploadFrame(
                viewProj = viewProjMat,
                fogColor = aurora.skyFogHorizonColor,
                waterHeight = lighting.waterHeight,
                fogDensity = aurora.skyFogDensity,
                fogHeightFalloff = aurora.skyFogHeightFalloff,
                bloomStrength = aurora.bloomStrength,
                toneMapEnabled = if (directToneMap) 1f else 0f,
                fogInscatter = aurora.fogInscatterColor,
                waterFogColor = lighting.fogColor,
                waterFogDensity = lighting.fogDensity,
                waterFogKS = lighting.fogKS,
                camPos = viewCamPos,
                lightCount = activeLights.size,
                lightDir = lighting.lightDir,
                lightColor = lighting.lightColor,
                ambientColor = lighting.ambient,
                lightPosRange = lightPosRangeBuf,
                lightColorInt = lightColorIntBuf,
                waterClipZ = GlesUniformBuffers.NO_WATER_CLIP_Z,
                suppressUnderwaterCamFog = false,
            )
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES20.glDepthMask(true)
    }
    return true
}

/**
 * Draw filtered `buckets.transmissive` items inside an offscreen reflection pass using the IBL
 * fallback blend state (`GL_SRC_ALPHA`, `GL_ONE_MINUS_SRC_ALPHA`), disabled depth writes, and
 * `isTransparentPass = false`, restoring GL blend/depth/cull state in `finally`.
 */
internal fun GlesWorldRenderer.drawTransmissiveReflectionBucket(
    items: List<GlesDrawItem<GlesMeshBuffer>>,
    lib: GlesShaderLibrary,
    tex: GlesTextureCache,
    env: GlesEnvironmentPasses,
    aurora: AuroraAtmosphereFrame,
    directToneMap: Boolean,
    cameraPos: FloatArray,
    viewProj: FloatArray,
    suppressUnderwaterCamFog: Boolean = false,
) {
    if (items.isEmpty()) return
    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    GLES20.glDepthMask(false)
    GLES20.glEnable(GLES20.GL_CULL_FACE)
    GLES20.glCullFace(GLES20.GL_BACK)
    try {
        drawBucket(
            items,
            lib,
            tex,
            env,
            aurora,
            directToneMap,
            isTransparentPass = false,
            cameraPos = cameraPos,
            viewProj = viewProj,
            counters = offscreenFrameCounters,
            suppressUnderwaterCamFog = suppressUnderwaterCamFog,
        )
    } finally {
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
    }
}
