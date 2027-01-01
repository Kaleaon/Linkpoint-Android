package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PlanarMirrorBindingState
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.viewer.world.canReuseDeferredPlanarMirror
import app.linkpoint.viewer.world.shared.LocalProbeCullingVolume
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
    private val gl: GlesOffscreenGlHooks = GlesOffscreenGlHooks(),
) {
    /** Scoping state machine tracking the single active mirror `localId`, texture, and matrix. */
    val bindingState: PlanarMirrorBindingState<Int> = PlanarMirrorBindingState()

    private val target = GlesPlanarOffscreenTarget(isEs3 = isEs3, gl = gl)
    private var broken = false
    private var renderedThisFrame = false
    private var reusedThisFrame = false
    private var cachedTargetValid = false
    private var wasActivePreviousFrame = false
    private var framesSinceLastRedraw = 0
    private var lastMirrorLocalId: Long? = null
    private var lastCameraPose: CameraPose? = null
    private var lastStructuralVersion: Long = Long.MIN_VALUE
    private var lastViewportWidth = 0
    private var lastViewportHeight = 0

    /** Scratch matrices reused per frame without heap allocation. */
    val mirrorViewMat: FloatArray = FloatArray(16)
    val mirrorProjMat: FloatArray = FloatArray(16)
    val mirrorViewProjMat: FloatArray = FloatArray(16)
    val mirrorSkyViewProjMat: FloatArray = FloatArray(16)
    val mirrorCamPos: FloatArray = FloatArray(3)
    private val standardProjBuf = DoubleArray(16)
    private val obliqueProjBuf = DoubleArray(16)
    private val skyProjBuf = FloatArray(16)
    private val skyViewBuf = FloatArray(16)

    /** Color texture handle for the rendered or reused planar mirror reflection, or `0` when unavailable. */
    val reflectionTextureId: Int get() = if ((renderedThisFrame || reusedThisFrame) && target.colorTex != 0) target.colorTex else 0

    /** True when the planar mirror texture is ready for the current frame (redrawn or reused). */
    val isReadyThisFrame: Boolean get() = (renderedThisFrame || reusedThisFrame) && target.colorTex != 0

    /** True when the planar mirror FBO was actively redrawn during the current frame. */
    val wasRenderedThisFrame: Boolean get() = renderedThisFrame

    /** True when the current frame reused the cached planar mirror target without redrawing. */
    val wasReusedThisFrame: Boolean get() = reusedThisFrame

    /** True when the allocated target holds a valid cached reflection eligible for temporal reuse. */
    val hasValidCachedTarget: Boolean
        get() = cachedTargetValid && target.colorTex != 0 && target.fbo != 0 && target.depthRb != 0 && !broken

    /** Number of consecutive reuse frames since the last full mirror FBO redraw. */
    val framesSinceRedraw: Int get() = framesSinceLastRedraw

    /** Local ID of the mirror prim currently captured in the cached target, or `null`. */
    val lastRenderedMirrorLocalId: Long? get() = lastMirrorLocalId

    /** True when GPU resources are currently allocated. */
    val hasAllocatedTargets: Boolean get() = target.hasAllocatedTargets

    /** True if FBO allocation failed and planar mirrors are disabled for this context. */
    val isBroken: Boolean get() = broken

    /** True when the allocated color texture is an HDR floating-point target. */
    val isHdrColorTargetActive: Boolean get() = target.isHdrColorTargetActive

    /** Maximum valid `textureLod` mip index for [reflectionTextureId] (`0f` when unmipped). */
    val maxLod: Float get() = (target.targetMipLevels - 1).coerceAtLeast(0).toFloat()

    /** Allocated target width in pixels (`0` when unallocated). */
    val allocatedWidth: Int get() = target.targetWidth

    /** Allocated target height in pixels (`0` when unallocated). */
    val allocatedHeight: Int get() = target.targetHeight

    /** Exact GPU bytes currently allocated for the planar mirror color + depth targets. */
    val allocatedTargetBytes: Long
        get() = computeAllocatedTargetBytes(
            width = target.targetWidth,
            height = target.targetHeight,
            mipLevels = target.targetMipLevels,
            hasColorTexture = target.colorTex != 0,
            colorBytesPerPixel = target.activeColorTarget.bytesPerPixel,
            hasDepthRenderbuffer = target.depthRb != 0,
            depthBytesPerPixel = target.depthBytesPerPixel,
        )

    /**
     * Returns `true` when the currently allocated mirror target holds a valid cached reflection
     * matching [viewportWidth] x [viewportHeight] and [wantHdrColorTarget].
     */
    fun hasValidTargetFor(
        viewportWidth: Int,
        viewportHeight: Int,
        wantHdrColorTarget: Boolean,
    ): Boolean {
        if (!hasValidCachedTarget || !isEs3) return false
        val (w, h) = PlanarMirrorMath.resolveMirrorTargetSize(viewportWidth, viewportHeight)
        if (w < MIN_TARGET_DIM || h < MIN_TARGET_DIM) return false
        return target.targetWidth == w &&
            target.targetHeight == h &&
            lastViewportWidth == viewportWidth &&
            lastViewportHeight == viewportHeight &&
            target.allocatedHdrRequested == wantHdrColorTarget
    }

    /**
     * Decide whether pass 0c must redraw the mirror FBO on the current frame or can reuse the
     * cached reflection texture via [reuseCachedTarget], delegating to
     * [FilamentRenderPolicy.shouldRedrawPlanarMirrorPass].
     */
    fun shouldRedrawForFrame(
        viewportWidth: Int,
        viewportHeight: Int,
        wantHdrColorTarget: Boolean,
        activeMirrorLocalId: Long,
        currentPose: CameraPose,
        structuralVersion: Long,
        moderateLoad: Boolean,
    ): Boolean = FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
        hasValidTarget = hasValidTargetFor(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            wantHdrColorTarget = wantHdrColorTarget,
        ),
        wasActivePreviousFrame = wasActivePreviousFrame,
        framesSinceLastRedraw = framesSinceLastRedraw + 1,
        previousMirrorLocalId = lastMirrorLocalId,
        currentMirrorLocalId = activeMirrorLocalId,
        previousPose = lastCameraPose,
        currentPose = currentPose,
        structuralVersionChanged = structuralVersion != lastStructuralVersion,
        moderateLoad = moderateLoad,
    )

    /**
     * Reuse the previously rendered cached mirror texture and `mirrorViewProjMat` for
     * [activeMirror] without binding, clearing, redrawing, or regenerating mipmaps on the FBO.
     */
    fun reuseCachedTarget(activeMirror: ResolvedPlanarMirror): Boolean {
        if (!hasValidCachedTarget || !isEs3) {
            markSkippedThisFrame()
            return false
        }
        renderedThisFrame = false
        reusedThisFrame = true
        wasActivePreviousFrame = true
        framesSinceLastRedraw++
        val _ = bindingState.update(
            texture = target.colorTex,
            mirrorMatrix = mirrorViewProjMat,
            activeMirrorLocalId = activeMirror.localId,
            strength = 1f,
            maxLod = maxLod,
        )
        return true
    }

    /**
     * Reuse the cached mirror target when deferred by `OffscreenPassBudgetArbiter` ONLY if it
     * matches [activeMirror]. When uncached or belonging to a different mirror ID, unbinds the
     * active mirror without releasing or invalidating allocated FBO targets.
     */
    fun reuseDeferredCachedTarget(activeMirror: ResolvedPlanarMirror): Boolean {
        if (!isEs3 || !canReuseDeferredPlanarMirror(
                hasValidTarget = hasValidCachedTarget,
                renderedMirrorLocalId = lastMirrorLocalId,
                visibleMirrorLocalId = activeMirror.localId,
            )
        ) {
            renderedThisFrame = false
            reusedThisFrame = false
            val _ = bindingState.update(texture = null, mirrorMatrix = null, activeMirrorLocalId = null)
            return false
        }
        return reuseCachedTarget(activeMirror)
    }

    /** Clear per-frame readiness, invalidate cached temporal state, and unbind active mirror when skipped. */
    fun markSkippedThisFrame() {
        invalidateCachedState()
        val _ = bindingState.update(texture = null, mirrorMatrix = null, activeMirrorLocalId = null)
    }

    /**
     * Reset temporal reuse state and unbind the active mirror without releasing allocated FBOs,
     * forcing stationary planar mirrors to redraw on the very next frame (e.g. after an RLVa visual
     * epoch change).
     */
    fun invalidateCachedReflection() {
        invalidateCachedState()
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
        reusedThisFrame = false
        cachedTargetValid = false
        if (!isEs3 || broken) return false
        val (w, h) = PlanarMirrorMath.resolveMirrorTargetSize(viewportWidth, viewportHeight)
        if (w < MIN_TARGET_DIM || h < MIN_TARGET_DIM) return false

        if (target.needsReallocation(w, h, wantHdrColorTarget)) {
            bindingState.clear()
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
        skyProjScratch = skyProjBuf,
        skyViewScratch = skyViewBuf,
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
        cameraPose: CameraPose? = null,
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
        gl.glActiveTexture(GLES20.GL_TEXTURE0)
        if (renderedThisFrame && target.colorTex != 0) {
            cachedTargetValid = true
            wasActivePreviousFrame = true
            framesSinceLastRedraw = 0
            lastMirrorLocalId = activeMirror.localId
            lastCameraPose = cameraPose
            lastStructuralVersion = structuralVersion
            val _ = bindingState.update(
                texture = target.colorTex,
                mirrorMatrix = mirrorViewProjMat,
                activeMirrorLocalId = activeMirror.localId,
                strength = 1f,
                maxLod = maxLod,
            )
        } else {
            invalidateCachedState()
            val _ = bindingState.update(texture = null, mirrorMatrix = null, activeMirrorLocalId = null)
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
        bindingState.clear()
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
        bindingState.clear()
    }

    private fun invalidateCachedState() {
        renderedThisFrame = false
        reusedThisFrame = false
        cachedTargetValid = false
        wasActivePreviousFrame = false
        framesSinceLastRedraw = 0
        lastMirrorLocalId = null
        lastCameraPose = null
        lastStructuralVersion = Long.MIN_VALUE
    }

    /** Destroy all GPU resources on an active GL context. */
    fun destroy() {
        releaseTargets()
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
         * Battery Saver, GPU overload, constrained tier, disabled shadows, PiP, stereo, or 360
         * cubemap capture.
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
            shadowDetail: Int = 1,
        ): Boolean = isEs3 &&
            !fboBroken &&
            optionalPostAllowed &&
            shadowDetail > 0 &&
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
        ): List<GlesDrawItem<T>> = filterDrawItemsForMirrorPass(
            items = opaqueItems,
            out = out,
            frustumCuller = frustumCuller,
            allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
            planarMirrorOnlyLocalIds = planarMirrorOnlyLocalIds,
        )

        /**
         * Populate reusable [out] with transparent draw items eligible for the planar mirror
         * reflection pass, excluding all `isMirror` prims so mirrors never reflect themselves or
         * create a read/write texture feedback loop. Items in [allReflectionOnlyLocalIds] are
         * included only when they belong to [planarMirrorOnlyLocalIds]; remaining main-pass static
         * items outside [frustumCuller] are skipped while rigged/unbounded items are kept
         * conservatively. When [cameraPos] has at least three finite coordinates, stably sorts
         * [out] back-to-front relative to [cameraPos] using [sortScratch] without mutating
         * [transparentItems] or [GlesDrawItem.distSq].
         */
        fun <T> filterTransparentDrawItemsForMirrorPass(
            transparentItems: List<GlesDrawItem<T>>,
            out: MutableList<GlesDrawItem<T>>,
            frustumCuller: FrustumCuller? = null,
            allReflectionOnlyLocalIds: Set<Long> = emptySet(),
            planarMirrorOnlyLocalIds: Set<Long> = emptySet(),
            cameraPos: FloatArray? = null,
            sortScratch: GlesTransparentSortScratch? = null,
        ): List<GlesDrawItem<T>> {
            val filtered = filterDrawItemsForMirrorPass(
                items = transparentItems,
                out = out,
                frustumCuller = frustumCuller,
                allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
                planarMirrorOnlyLocalIds = planarMirrorOnlyLocalIds,
            )
            if (cameraPos != null && out.size >= 2) {
                sortTransparentDrawItemsBackToFront(out, cameraPos, sortScratch)
            }
            return filtered
        }

        /**
         * Populate reusable [out] with transmissive PBR draw items eligible for the planar mirror
         * reflection pass, excluding all `isMirror` prims and sorting surviving items back-to-front
         * relative to [cameraPos] when finite.
         */
        fun <T> filterTransmissiveDrawItemsForMirrorPass(
            transmissiveItems: List<GlesDrawItem<T>>,
            out: MutableList<GlesDrawItem<T>>,
            frustumCuller: FrustumCuller? = null,
            allReflectionOnlyLocalIds: Set<Long> = emptySet(),
            planarMirrorOnlyLocalIds: Set<Long> = emptySet(),
            cameraPos: FloatArray? = null,
            sortScratch: GlesTransparentSortScratch? = null,
        ): List<GlesDrawItem<T>> = filterTransparentDrawItemsForMirrorPass(
            transparentItems = transmissiveItems,
            out = out,
            frustumCuller = frustumCuller,
            allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
            planarMirrorOnlyLocalIds = planarMirrorOnlyLocalIds,
            cameraPos = cameraPos,
            sortScratch = sortScratch,
        )

        private fun <T> filterDrawItemsForMirrorPass(
            items: List<GlesDrawItem<T>>,
            out: MutableList<GlesDrawItem<T>>,
            frustumCuller: FrustumCuller?,
            allReflectionOnlyLocalIds: Set<Long>,
            planarMirrorOnlyLocalIds: Set<Long>,
        ): List<GlesDrawItem<T>> {
            out.clear()
            for (i in items.indices) {
                val item = items[i]
                if (item.isMirror) continue
                if (item.regionHandle == 0L && allReflectionOnlyLocalIds.isNotEmpty() && item.localId in allReflectionOnlyLocalIds) {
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
        ): List<GlesDrawItem<T>> = filterDrawItemsForLocalProbePass(
            items = opaqueItems,
            out = out,
            probeVolume = probeVolume,
            allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
            localProbeOnlyLocalIds = localProbeOnlyLocalIds,
        )

        /**
         * Populate reusable [out] with transmissive PBR draw items eligible for the local
         * reflection probe cubemap pass, excluding all `isMirror` prims, culling static items
         * against [probeVolume], and sorting surviving items back-to-front relative to [cameraPos]
         * using [sortScratch] without mutating [transmissiveItems] or [GlesDrawItem.distSq].
         */
        fun <T> filterTransmissiveDrawItemsForLocalProbePass(
            transmissiveItems: List<GlesDrawItem<T>>,
            out: MutableList<GlesDrawItem<T>>,
            probeVolume: LocalProbeCullingVolume? = null,
            allReflectionOnlyLocalIds: Set<Long> = emptySet(),
            localProbeOnlyLocalIds: Set<Long> = emptySet(),
            cameraPos: FloatArray? = null,
            sortScratch: GlesTransparentSortScratch? = null,
        ): List<GlesDrawItem<T>> {
            val filtered = filterDrawItemsForLocalProbePass(
                items = transmissiveItems,
                out = out,
                probeVolume = probeVolume,
                allReflectionOnlyLocalIds = allReflectionOnlyLocalIds,
                localProbeOnlyLocalIds = localProbeOnlyLocalIds,
            )
            if (cameraPos != null && out.size >= 2) {
                sortTransparentDrawItemsBackToFront(out, cameraPos, sortScratch)
            }
            return filtered
        }

        private fun <T> filterDrawItemsForLocalProbePass(
            items: List<GlesDrawItem<T>>,
            out: MutableList<GlesDrawItem<T>>,
            probeVolume: LocalProbeCullingVolume?,
            allReflectionOnlyLocalIds: Set<Long>,
            localProbeOnlyLocalIds: Set<Long>,
        ): List<GlesDrawItem<T>> {
            out.clear()
            for (i in items.indices) {
                val item = items[i]
                if (item.isMirror) continue
                if (item.regionHandle == 0L && allReflectionOnlyLocalIds.isNotEmpty() && item.localId in allReflectionOnlyLocalIds) {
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
            skyProjScratch: FloatArray = FloatArray(16),
            skyViewScratch: FloatArray = FloatArray(16),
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
            for (i in 0 until 16) {
                skyProjScratch[i] = standardProj[i].toFloat()
            }
            skyProjScratch[0] = -skyProjScratch[0]
            skyProjScratch[4] = -skyProjScratch[4]
            skyProjScratch[8] = -skyProjScratch[8]
            skyProjScratch[12] = -skyProjScratch[12]
            outView.copyInto(skyViewScratch, destinationOffset = 0, startIndex = 0, endIndex = 16)
            skyViewScratch[12] = 0f
            skyViewScratch[13] = 0f
            skyViewScratch[14] = 0f
            GlesWaterPlanarReflectionPass.multiplyMat4(skyProjScratch, skyViewScratch, outSkyViewProj)

            outCamPos[0] = reflected.eye.x
            outCamPos[1] = reflected.eye.y
            outCamPos[2] = reflected.eye.z
            return obliqueProj != null
        }
    }
}
