package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.core.scene.ToneMapperCurve
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Color-attachment format descriptor probed by [GlesOffscreenFormatPolicy] when allocating
 * offscreen scene, bloom, and DoF framebuffers.
 */
internal data class GlesColorTargetSpec(
    val internalFormat: Int,
    val format: Int,
    val type: Int,
    val isHdrFloat: Boolean,
    val label: String,
    val bytesPerPixel: Int = 4,
)

/**
 * Pure-Kotlin format selection policy for [GlesPostBloomPass] offscreen depth renderbuffers
 * and color textures so JVM unit tests can verify ES 3.0 HDR/24-bit preference and ES 2.0 /
 * driver-rejection fallbacks without an active EGL context.
 */
internal object GlesOffscreenFormatPolicy {
    const val GL_DEPTH_COMPONENT24: Int = 0x81A6
    const val GL_DEPTH_COMPONENT16: Int = 0x81A5
    const val GL_RGBA16F: Int = 0x881A
    const val GL_R11F_G11F_B10F: Int = 0x8C3A
    const val GL_RGBA8: Int = 0x8058
    const val GL_RGBA: Int = 0x1908
    const val GL_RGB: Int = 0x1907
    const val GL_HALF_FLOAT: Int = 0x140B
    const val GL_UNSIGNED_INT_10F_11F_11F_REV: Int = 0x8C3B
    const val GL_UNSIGNED_BYTE: Int = 0x1401

    val SPEC_RGBA16F: GlesColorTargetSpec =
        GlesColorTargetSpec(
            internalFormat = GL_RGBA16F,
            format = GL_RGBA,
            type = GL_HALF_FLOAT,
            isHdrFloat = true,
            label = "RGBA16F",
            bytesPerPixel = 8,
        )

    val SPEC_R11F_G11F_B10F: GlesColorTargetSpec =
        GlesColorTargetSpec(
            internalFormat = GL_R11F_G11F_B10F,
            format = GL_RGB,
            type = GL_UNSIGNED_INT_10F_11F_11F_REV,
            isHdrFloat = true,
            label = "R11F_G11F_B10F",
            bytesPerPixel = 4,
        )

    val SPEC_RGBA8: GlesColorTargetSpec =
        GlesColorTargetSpec(
            internalFormat = GL_RGBA8,
            format = GL_RGBA,
            type = GL_UNSIGNED_BYTE,
            isHdrFloat = false,
            label = "RGBA8",
            bytesPerPixel = 4,
        )

    val SPEC_RGBA_ES2: GlesColorTargetSpec =
        GlesColorTargetSpec(
            internalFormat = GL_RGBA,
            format = GL_RGBA,
            type = GL_UNSIGNED_BYTE,
            isHdrFloat = false,
            label = "RGBA",
            bytesPerPixel = 4,
        )

    fun colorBytesPerPixel(spec: GlesColorTargetSpec): Int = spec.bytesPerPixel

    fun depthBytesPerPixel(depthFormat: Int): Int = when (depthFormat) {
        GL_DEPTH_COMPONENT24 -> 3
        GL_DEPTH_COMPONENT16 -> 2
        else -> 0
    }

    fun depthRenderbufferFormats(isEs3: Boolean): List<Int> = if (isEs3) {
        listOf(GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT16)
    } else {
        listOf(GL_DEPTH_COMPONENT16)
    }

    fun colorTargetCandidates(
        isEs3: Boolean,
        requireHdr: Boolean = true,
    ): List<GlesColorTargetSpec> = when {
        !isEs3 -> listOf(SPEC_RGBA_ES2)
        requireHdr -> listOf(SPEC_RGBA16F, SPEC_R11F_G11F_B10F, SPEC_RGBA8)
        else -> listOf(SPEC_RGBA8)
    }

    fun selectDepthRenderbufferFormat(
        isEs3: Boolean,
        isSupported: (Int) -> Boolean,
    ): Int? = depthRenderbufferFormats(isEs3).firstOrNull(isSupported)

    fun selectColorTarget(
        isEs3: Boolean,
        requireHdr: Boolean = true,
        isSupported: (GlesColorTargetSpec) -> Boolean,
    ): GlesColorTargetSpec? = colorTargetCandidates(isEs3, requireHdr).firstOrNull(isSupported)
}

/**
 * Pure-Kotlin attachment invalidation policy for OpenGL ES 3.0 `glInvalidateFramebuffer` calls in
 * [GlesPostBloomPass]. Reuses preallocated [IntArray] buffers to avoid per-frame heap allocations
 * on the GL thread, and returns empty arrays on OpenGL ES 2.0 where `glInvalidateFramebuffer` is
 * unavailable.
 */
internal object GlesFramebufferInvalidationPolicy {
    const val GL_COLOR_ATTACHMENT0: Int = 0x8CE0
    const val GL_DEPTH_ATTACHMENT: Int = 0x8D00

    private val EMPTY: IntArray = IntArray(0)
    private val DEPTH_ONLY: IntArray = intArrayOf(GL_DEPTH_ATTACHMENT)
    private val COLOR0_ONLY: IntArray = intArrayOf(GL_COLOR_ATTACHMENT0)
    private val COLOR0_AND_DEPTH: IntArray = intArrayOf(GL_COLOR_ATTACHMENT0, GL_DEPTH_ATTACHMENT)

    /** Attachments on `sceneFbo` that may be discarded before `glBlitFramebuffer`. */
    fun scenePreBlitAttachments(isEs3: Boolean): IntArray = if (isEs3) DEPTH_ONLY else EMPTY

    /** Attachments on `sceneFbo` (`GL_READ_FRAMEBUFFER`) that may be discarded after `glBlitFramebuffer`. */
    fun scenePostBlitAttachments(isEs3: Boolean): IntArray = if (isEs3) COLOR0_ONLY else EMPTY

    /**
     * Attachments on `sceneFbo` that may be discarded before switching to post-processing or
     * composite passes. Preserves `GL_DEPTH_ATTACHMENT` when [dofActive] is true so DoF passes
     * and the final composite can sample `sceneDepthTex`.
     */
    fun scenePreCompositeAttachments(
        isEs3: Boolean,
        dofActive: Boolean,
    ): IntArray = if (isEs3 && !dofActive) DEPTH_ONLY else EMPTY

    /**
     * Attachments on `sceneFbo` (`GL_READ_FRAMEBUFFER`) that may be discarded after the final
     * `POST_BLOOM` composite pass finishes sampling `sceneColorTex` (and `sceneDepthTex` when
     * [dofActive] is true).
     */
    fun scenePostCompositeAttachments(
        isEs3: Boolean,
        dofActive: Boolean,
    ): IntArray = when {
        !isEs3 -> EMPTY
        dofActive -> COLOR0_AND_DEPTH
        else -> COLOR0_ONLY
    }

    /**
     * Attachments on a transient offscreen color-only FBO (Dual-Kawase bloom pyramid FBOs,
     * `dofFboA`, `dofFboB`) that may be discarded once later passes finish reading it.
     */
    fun transientColorAttachments(isEs3: Boolean): IntArray = if (isEs3) COLOR0_ONLY else EMPTY
}

/**
 * Dimensions of a single mip level in the Dual-Kawase bloom pyramid (`1/2`, `1/4`, `1/8`, `1/16`).
 */
internal data class GlesBloomMipLevel(
    val width: Int,
    val height: Int,
)

/**
 * Pure-Kotlin resolved uniform snapshot for [GlesPostBloomPass] and `POST_BLOOM` shader composite.
 * Exposed as `internal` so JVM unit tests can verify every [ResolvedCinematicGrade] field and
 * ES 2.0 / `fboBroken` / Battery Saver / `GL_RGBA8` SDR fallbacks without an active EGL context.
 */
internal data class GlesPostProcessUniforms(
    val offscreenEnabled: Boolean,
    val bloomActive: Boolean,
    val bloomThreshold: Float,
    val bloomStrength: Float,
    val bloomAnamorphism: Float = CinematicLook.DEFAULT_BLOOM_ANAMORPHISM,
    val bloomLensFlare: Boolean = false,
    val baseExposure: Float,
    val toneMapperId: Int,
    val gradeExposureEv: Float,
    val contrast: Float,
    val saturation: Float,
    val temperature: Float,
    val tint: Float,
    val shadowsBalance: FloatArray,
    val midtonesBalance: FloatArray,
    val highlightsBalance: FloatArray,
    val threeWayRanges: FloatArray,
    val vignetteEnabled: Boolean = false,
    val vignetteMidPoint: Float = 0.5f,
    val vignetteRoundness: Float = 0.5f,
    val vignetteFeather: Float = 0.5f,
    val dofActive: Boolean,
    val dofFocusDistanceMeters: Float,
    val dofCocScale: Float,
    val cameraNear: Float,
    val cameraFar: Float,
    val hdrInputActive: Boolean = true,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GlesPostProcessUniforms) return false
        return offscreenEnabled == other.offscreenEnabled &&
            bloomActive == other.bloomActive &&
            bloomThreshold == other.bloomThreshold &&
            bloomStrength == other.bloomStrength &&
            bloomAnamorphism == other.bloomAnamorphism &&
            bloomLensFlare == other.bloomLensFlare &&
            baseExposure == other.baseExposure &&
            toneMapperId == other.toneMapperId &&
            gradeExposureEv == other.gradeExposureEv &&
            contrast == other.contrast &&
            saturation == other.saturation &&
            temperature == other.temperature &&
            tint == other.tint &&
            shadowsBalance.contentEquals(other.shadowsBalance) &&
            midtonesBalance.contentEquals(other.midtonesBalance) &&
            highlightsBalance.contentEquals(other.highlightsBalance) &&
            threeWayRanges.contentEquals(other.threeWayRanges) &&
            vignetteEnabled == other.vignetteEnabled &&
            vignetteMidPoint == other.vignetteMidPoint &&
            vignetteRoundness == other.vignetteRoundness &&
            vignetteFeather == other.vignetteFeather &&
            dofActive == other.dofActive &&
            dofFocusDistanceMeters == other.dofFocusDistanceMeters &&
            dofCocScale == other.dofCocScale &&
            cameraNear == other.cameraNear &&
            cameraFar == other.cameraFar &&
            hdrInputActive == other.hdrInputActive
    }

    override fun hashCode(): Int {
        var result = offscreenEnabled.hashCode()
        result = 31 * result + bloomActive.hashCode()
        result = 31 * result + bloomThreshold.hashCode()
        result = 31 * result + bloomStrength.hashCode()
        result = 31 * result + bloomAnamorphism.hashCode()
        result = 31 * result + bloomLensFlare.hashCode()
        result = 31 * result + baseExposure.hashCode()
        result = 31 * result + toneMapperId
        result = 31 * result + gradeExposureEv.hashCode()
        result = 31 * result + contrast.hashCode()
        result = 31 * result + saturation.hashCode()
        result = 31 * result + temperature.hashCode()
        result = 31 * result + tint.hashCode()
        result = 31 * result + shadowsBalance.contentHashCode()
        result = 31 * result + midtonesBalance.contentHashCode()
        result = 31 * result + highlightsBalance.contentHashCode()
        result = 31 * result + threeWayRanges.contentHashCode()
        result = 31 * result + vignetteEnabled.hashCode()
        result = 31 * result + vignetteMidPoint.hashCode()
        result = 31 * result + vignetteRoundness.hashCode()
        result = 31 * result + vignetteFeather.hashCode()
        result = 31 * result + dofActive.hashCode()
        result = 31 * result + dofFocusDistanceMeters.hashCode()
        result = 31 * result + dofCocScale.hashCode()
        result = 31 * result + cameraNear.hashCode()
        result = 31 * result + cameraFar.hashCode()
        result = 31 * result + hdrInputActive.hashCode()
        return result
    }
}

/**
 * Pure-Kotlin FBO allocation plan for [GlesPostBloomPass] so JVM unit tests can verify that
 * Battery Saver, Picture-in-Picture, and scaled-scene-only modes allocate only `sceneFbo` without
 * creating unused bloom or DoF FBOs, and that ES 2.0 / broken-FBO fallbacks allocate nothing.
 */
internal data class GlesOffscreenAllocationPlan(
    val allocateSceneFbo: Boolean,
    val allocateBloomFbos: Boolean,
    val allocateDofFbos: Boolean,
    val allocateDepthTexture: Boolean,
    val sceneWidth: Int,
    val sceneHeight: Int,
    val preferHdrColorTarget: Boolean = true,
    val allocateWaterRefractionFbo: Boolean = false,
)

/**
 * Pure-Kotlin scene color-space routing policy for OpenGL ES 3.0:
 * - When `usePostComposite` and `isHdrColorTargetActive` are both true, all scene passes write
 *   linear HDR radiance (`uLinearOutput = 1`, `uToneMapEnabled = 0`) into the float `sceneFbo` so
 *   `POST_BLOOM` performs tone mapping and `linearToSrgb` encoding exactly once when compositing
 *   to framebuffer `0`.
 * - When `usePostComposite` is false or `isHdrColorTargetActive` is false (8-bit `GL_RGBA8`
 *   fallback, direct-to-screen, scaled-blit, stereo, cubemap, or ES 2.0), every scene pass outputs
 *   tone-mapped display sRGB (`uLinearOutput = 0`, `uToneMapEnabled = 1`).
 */
internal data class GlesSceneColorSpaceMode(
    val linearOutput: Boolean,
    val directToneMap: Boolean,
    val linearOutputUniform: Float,
    val toneMapEnabledUniform: Float,
)

/**
 * Full-screen post-processing, scaled-scene FBO upscaling, cinematic color grading,
 * depth-of-field bokeh, and crepuscular god-rays pass for Linkpoint's OpenGL ES renderer.
 *
 * - On **GLES 3.0** (when post-processing or dynamic resolution scaling is active), renders the
 *   3D world into an offscreen color+depth `sceneFbo` at scaled or native scene dimensions.
 *   Allocates half-resolution `bloomFboA/B` and `dofFboA/B` only when bloom or DoF is active so
 *   Battery Saver and Picture-in-Picture allocate only `sceneFbo`.
 * - When post-processing is active, runs optional bloom/DoF and composites onto default
 *   framebuffer `0` at full native viewport dimensions. When post-processing is inactive and the
 *   scene is scaled, blits `sceneFbo` linearly to framebuffer `0` via `GLES30.glBlitFramebuffer`.
 * - On **GLES 2.0** or if any GPU rejects the FBO attachment, gracefully skips offscreen FBO
 *   allocation and lets the forward shaders render directly into framebuffer `0` with direct
 *   ACES tone mapping + analytic glow.
 * - If a mobile ES 3.0 GPU rejects sampleable depth-texture FBO attachment, falls back cleanly to a
 *   standard depth renderbuffer and disables DoF while keeping bloom, scaling, and grading active.
 * - Also drives the additive **Sun & Moon God Rays** screen-space scattering overlay on both ES 3.0 & ES 2.0.
 */
internal class GlesPostBloomPass(
    private val isEs3: Boolean,
    private val glBindFramebuffer: (target: Int, framebuffer: Int) -> Unit = GLES20::glBindFramebuffer,
    private val glViewport: (x: Int, y: Int, width: Int, height: Int) -> Unit = GLES20::glViewport,
    private val glActiveTexture: (texture: Int) -> Unit = GLES20::glActiveTexture,
    private val glBindTexture: (target: Int, texture: Int) -> Unit = GLES20::glBindTexture,
    private val glUniform1i: (location: Int, x: Int) -> Unit = GLES20::glUniform1i,
    private val glUniform1f: (location: Int, x: Float) -> Unit = GLES20::glUniform1f,
    private val glDrawArrays: (mode: Int, first: Int, count: Int) -> Unit = GLES20::glDrawArrays,
) {
    private var quadVbo = 0
    private var sceneFbo = 0
    private var sceneColorTex = 0
    private var sceneDepthRb = 0
    private var sceneDepthTex = 0
    private var bloomFbos: IntArray = IntArray(0)
    private var bloomTextures: IntArray = IntArray(0)
    private var bloomWidths: IntArray = IntArray(0)
    private var bloomHeights: IntArray = IntArray(0)
    private var bloomLevelCount: Int = 0
    private var dofFboA = 0
    private var dofTexA = 0
    private var dofFboB = 0
    private var dofTexB = 0
    private var refractFbo = 0
    private var refractColorTex = 0
    private var refractDepthTex = 0
    private var refractWidth = 0
    private var refractHeight = 0
    private var refractFboAllocated = false
    private var refractFboUnsupported = false
    private var refractDepthBytesPerPixel = 0
    private var sceneDepthBytesPerPixel = 0
    private var lastDepthTexBytesPerPixel = 0
    private var fboWidth = 0
    private var fboHeight = 0
    private var fboBroken = false
    private var bloomFbosAllocated = false
    private var depthTexAllocated = false
    private var depthTexUnsupported = false
    private var activeOffscreen = false
    private var allocatedHdrRequested = false
    private var activeColorTarget: GlesColorTargetSpec =
        if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2

    @Volatile
    var lastCompositeExecuted: Boolean = false
        private set

    @Volatile
    var lastBloomExecuted: Boolean = false
        private set

    @Volatile
    var lastAppliedBloomStrength: Float = 0f
        private set

    @Volatile
    var lastBloomLevels: Int = 0
        private set

    val isOffscreenActive: Boolean get() = activeOffscreen
    val activeSceneFboId: Int get() = if (activeOffscreen) sceneFbo else 0
    val isFboBroken: Boolean get() = fboBroken
    val isBloomFbosAllocated: Boolean get() = bloomFbosAllocated
    val bloomPyramidLevelCount: Int get() = bloomLevelCount
    val hasAllocatedTargets: Boolean
        get() = sceneFbo != 0 || bloomFbosAllocated || dofFboA != 0 || dofFboB != 0 || refractFboAllocated
    val isHdrColorTargetActive: Boolean get() = activeColorTarget.isHdrFloat
    val isDepthTexReady: Boolean get() = depthTexAllocated && sceneDepthTex != 0 && dofFboA != 0 && dofFboB != 0
    val isWaterRefractionReady: Boolean get() = activeOffscreen && refractFboAllocated && refractFbo != 0 && refractColorTex != 0
    val waterRefractionColorTexId: Int get() = if (isWaterRefractionReady) refractColorTex else 0
    val waterRefractionDepthTexId: Int
        get() = if (isWaterRefractionReady && sceneDepthTex != 0 && refractDepthTex != 0) refractDepthTex else 0

    /** Exact GPU bytes currently allocated for scene, depth, bloom pyramid, DoF, and refraction targets. */
    val allocatedTargetBytes: Long
        get() {
            var bloomPixels = 0L
            val count = minOf(bloomLevelCount, bloomTextures.size, bloomWidths.size, bloomHeights.size)
            for (i in 0 until count) {
                if (bloomTextures[i] != 0 && bloomWidths[i] > 0 && bloomHeights[i] > 0) {
                    bloomPixels += bloomWidths[i].toLong() * bloomHeights[i].toLong()
                }
            }
            return computeAllocatedTargetBytes(
                fboWidth = fboWidth,
                fboHeight = fboHeight,
                hasSceneColor = sceneColorTex != 0,
                colorBytesPerPixel = activeColorTarget.bytesPerPixel,
                hasSceneDepth = sceneDepthTex != 0 || sceneDepthRb != 0,
                sceneDepthBytesPerPixel = sceneDepthBytesPerPixel,
                bloomPixels = bloomPixels,
                dofTargetCount = (if (dofTexA != 0) 1 else 0) + (if (dofTexB != 0) 1 else 0),
                refractWidth = refractWidth,
                refractHeight = refractHeight,
                hasRefractColor = refractColorTex != 0,
                hasRefractDepth = refractDepthTex != 0,
                refractDepthBytesPerPixel = refractDepthBytesPerPixel,
            )
        }

    /** GPU VBO bytes currently resident for the fullscreen post-processing quad. */
    val estimatedGeometryBytes: Long
        get() = if (quadVbo != 0) QUAD_VBO_BYTES else 0L

    fun initGpuResources() {
        if (quadVbo != 0) return
        // Fullscreen quad: pos2f (clip -1..1) + uv2f (0..1)
        val verts =
            floatArrayOf(
                -1f,
                -1f,
                0f,
                0f,
                1f,
                -1f,
                1f,
                0f,
                -1f,
                1f,
                0f,
                1f,
                1f,
                1f,
                1f,
                1f,
            )
        val buf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(verts)
        buf.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        quadVbo = ids[0]
        if (quadVbo != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.size * 4, buf, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
    }

    /**
     * Prepare the render target for the 3D world pass at [sceneWidth] x [sceneHeight] (which may
     * be scaled independently of the native display viewport).
     *
     * Returns `true` when rendering into the offscreen ES 3.0 `sceneFbo`, or `false` when
     * rendering directly into the default surface framebuffer (`0`).
     */
    fun beginScenePass(
        sceneWidth: Int,
        sceneHeight: Int,
        wantOffscreenScene: Boolean,
        wantBloom: Boolean = false,
        wantDofDepth: Boolean = false,
        wantHdrColorTarget: Boolean = true,
        wantWaterRefraction: Boolean = false,
    ): Boolean {
        activeOffscreen = false
        val plan =
            resolveAllocationPlan(
                isEs3 = isEs3,
                fboBroken = fboBroken,
                sceneWidth = sceneWidth,
                sceneHeight = sceneHeight,
                wantOffscreenScene = wantOffscreenScene,
                wantBloom = wantBloom,
                wantDofDepth = wantDofDepth,
                depthTexUnsupported = depthTexUnsupported,
                preferHdrColorTarget = wantHdrColorTarget,
                wantWaterRefraction = wantWaterRefraction && !refractFboUnsupported,
            )
        if (!plan.allocateSceneFbo || quadVbo == 0) {
            destroyFbos()
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }
        val needSceneRealloc =
            needsSceneFboReallocation(
                hasSceneFbo = sceneFbo != 0,
                allocatedWidth = fboWidth,
                allocatedHeight = fboHeight,
                allocatedHdrRequested = allocatedHdrRequested,
                depthTexAllocated = depthTexAllocated,
                plan = plan,
                isHdrColorTargetActive = isHdrColorTargetActive,
            )
        if (needSceneRealloc) {
            if (!allocateFbos(
                    width = plan.sceneWidth,
                    height = plan.sceneHeight,
                    wantBloom = plan.allocateBloomFbos,
                    wantDofFbos = plan.allocateDofFbos,
                    wantDepthTex = plan.allocateDepthTexture,
                    wantHdrColorTarget = plan.preferHdrColorTarget,
                    wantWaterRefraction = plan.allocateWaterRefractionFbo,
                )
            ) {
                destroyFbos()
                fboBroken = true
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return false
            }
        } else {
            val halfW = (fboWidth / 2).coerceAtLeast(1)
            val halfH = (fboHeight / 2).coerceAtLeast(1)
            if (plan.allocateBloomFbos && !bloomFbosAllocated) {
                if (!allocateBloomFbos(fboWidth, fboHeight, activeColorTarget)) {
                    destroyFbos()
                    fboBroken = true
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    return false
                }
            } else if (!plan.allocateBloomFbos && bloomFbosAllocated) {
                destroyBloomFbos()
            }
            if (plan.allocateDofFbos && depthTexAllocated && (dofFboA == 0 || dofFboB == 0)) {
                if (!allocateDofFbos(halfW, halfH)) {
                    destroyDofFbos()
                    depthTexUnsupported = true
                    depthTexAllocated = false
                }
            } else if (!plan.allocateDofFbos && (dofFboA != 0 || dofFboB != 0)) {
                destroyDofFbos()
            }
            if (plan.allocateWaterRefractionFbo && !refractFboAllocated) {
                if (!allocateRefractionFbo(halfW, halfH, activeColorTarget, attachDepth = depthTexAllocated)) {
                    destroyRefractionFbo()
                    refractFboUnsupported = true
                }
            } else if (!plan.allocateWaterRefractionFbo && refractFboAllocated) {
                destroyRefractionFbo()
            }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        activeOffscreen = true
        return true
    }

    /**
     * Snapshot the opaque pre-water color (and depth when available) from `sceneFbo` into the
     * half-resolution `refractFbo` via `GLES30.glBlitFramebuffer`, then rebind `sceneFbo` and
     * restore the active scene viewport so water draws without a framebuffer feedback loop.
     */
    fun capturePreWaterSnapshot(
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreWidth: Int,
        restoreHeight: Int,
    ): Boolean {
        if (!isEs3 || !isWaterRefractionReady || sceneFbo == 0 || fboWidth <= 0 || fboHeight <= 0) {
            return false
        }
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, refractFbo)
        GLES30.glBlitFramebuffer(
            0,
            0,
            fboWidth,
            fboHeight,
            0,
            0,
            refractWidth,
            refractHeight,
            GLES20.GL_COLOR_BUFFER_BIT,
            GLES20.GL_LINEAR,
        )
        if (sceneDepthTex != 0 && refractDepthTex != 0) {
            GLES30.glBlitFramebuffer(
                0,
                0,
                fboWidth,
                fboHeight,
                0,
                0,
                refractWidth,
                refractHeight,
                GLES20.GL_DEPTH_BUFFER_BIT,
                GLES20.GL_NEAREST,
            )
        }
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        glViewport(
            restoreViewportX,
            restoreViewportY,
            restoreWidth.coerceAtLeast(1),
            restoreHeight.coerceAtLeast(1),
        )
        return true
    }

    /**
     * Finish the offscreen ES 3.0 scaled-scene pass when post-processing is inactive by linearly
     * upscaling `sceneFbo` onto default framebuffer `0` at full native [viewportWidth] x
     * [viewportHeight], then restoring the default framebuffer and native viewport for HUD drawing.
     */
    fun finishAndBlitToDefault(
        viewportWidth: Int,
        viewportHeight: Int,
    ) {
        if (!activeOffscreen) return
        activeOffscreen = false
        val dstW = viewportWidth.coerceAtLeast(1)
        val dstH = viewportHeight.coerceAtLeast(1)
        if (!isEs3 || sceneFbo == 0 || fboWidth <= 0 || fboHeight <= 0) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            glViewport(0, 0, dstW, dstH)
            return
        }
        // Discard sceneFbo depth before switching away from sceneFbo so TBDR GPUs skip depth writeback.
        invalidateFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3),
        )
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
        GLES30.glBlitFramebuffer(
            0,
            0,
            fboWidth,
            fboHeight,
            0,
            0,
            dstW,
            dstH,
            GLES20.GL_COLOR_BUFFER_BIT,
            GLES20.GL_LINEAR,
        )
        // Discard sceneFbo color on GL_READ_FRAMEBUFFER now that the blit has consumed it.
        invalidateFramebuffer(
            GLES30.GL_READ_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePostBlitAttachments(isEs3),
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, dstW, dstH)
        clearLastCompositeTelemetry()
    }

    /**
     * Draw additive crepuscular sun & moon god rays over the rendered 3D world (works on both
     * ES 3.0 offscreen FBO and ES 2.0 default framebuffer).
     *
     * Returns `true` when the god-rays quad was actually issued.
     */
    fun drawGodRays(
        program: GlesProgram?,
        frame: AuroraAtmosphereFrame,
        timeSeconds: Float,
        aspect: Float,
        linearOutput: Boolean = false,
        counters: GlesFrameCounters? = null,
    ): Boolean {
        if (program == null || quadVbo == 0 || frame.godRaysStrength <= 0.004f) return false
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)

        program.use()
        GLES20.glUniform2f(program.uniform("uSunScreenPos"), frame.sunScreenU, frame.sunScreenV)
        GLES20.glUniform3fv(program.uniform("uRayColor"), 1, frame.godRaysColor, 0)
        GLES20.glUniform1f(program.uniform("uRayStrength"), frame.godRaysStrength)
        GLES20.glUniform1f(program.uniform("uTime"), timeSeconds)
        GLES20.glUniform1f(program.uniform("uAspect"), aspect.coerceIn(0.35f, 4.0f))
        val linearOutLoc = program.uniform("uLinearOutput")
        if (linearOutLoc >= 0) {
            GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
        }

        drawQuad(program)
        counters?.recordQuad()

        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        return true
    }

    /**
     * Finish the offscreen ES 3.0 scene pass, run optional Dual-Kawase bloom pyramid and
     * depth-aware separable DoF bokeh blur, and composite the graded + vignetted result to the
     * default framebuffer (`0`) for both float HDR and `GL_RGBA8` SDR fallback targets.
     */
    fun finishAndComposite(
        program: GlesProgram?,
        viewportWidth: Int,
        viewportHeight: Int,
        frame: AuroraAtmosphereFrame,
        grade: ResolvedCinematicGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT),
        cameraNear: Float = 0.25f,
        cameraFar: Float = 512f,
        cameraTargetDistanceMeters: Float? = null,
        counters: GlesFrameCounters? = null,
    ) {
        clearLastCompositeTelemetry()
        if (!activeOffscreen) return
        activeOffscreen = false
        val dstW = viewportWidth.coerceAtLeast(1)
        val dstH = viewportHeight.coerceAtLeast(1)
        if (program == null || quadVbo == 0 || sceneColorTex == 0) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            glViewport(0, 0, dstW, dstH)
            return
        }
        val uniforms =
            resolveUniforms(
                frame = frame,
                grade = grade,
                isEs3 = isEs3,
                fboBroken = fboBroken,
                depthTexAvailable = isDepthTexReady,
                batterySaverEnabled = false,
                cameraNear = cameraNear,
                cameraFar = cameraFar,
                cameraTargetDistanceMeters = cameraTargetDistanceMeters,
                isHdrColorTargetActive = isHdrColorTargetActive,
            )
        val halfW = (fboWidth / 2).coerceAtLeast(1)
        val halfH = (fboHeight / 2).coerceAtLeast(1)

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        program.use()

        val uScene = program.uniform("uSceneTex")
        val uBloom = program.uniform("uBloomTex")
        val uDepth = program.uniform("uDepthTex")
        val uDof = program.uniform("uDofTex")
        val uFlare = program.uniform("uFlareTex")
        val uTexel = program.uniform("uTexelSize")
        val uMode = program.uniform("uPassMode")
        val uThresh = program.uniform("uBloomThreshold")
        val uStrength = program.uniform("uBloomStrength")
        val uExp = program.uniform("uExposure")

        val bloomReady =
            bloomFbosAllocated &&
                bloomLevelCount > 0 &&
                bloomFbos.size >= bloomLevelCount &&
                bloomTextures.size >= bloomLevelCount &&
                bloomWidths.size >= bloomLevelCount &&
                bloomHeights.size >= bloomLevelCount &&
                bloomFbos[0] != 0 &&
                bloomTextures[0] != 0
        val runBloom = uniforms.bloomActive && bloomReady
        val appliedBloomStrength = if (runBloom) uniforms.bloomStrength else 0f
        val runLensFlare = runBloom && uniforms.bloomLensFlare

        glUniform1f(uThresh, uniforms.bloomThreshold)
        glUniform1f(uStrength, appliedBloomStrength)
        glUniform1f(program.uniform("uBloomLensFlare"), if (runLensFlare) 1f else 0f)
        glUniform1f(program.uniform("uHdrInput"), if (uniforms.hdrInputActive) 1f else 0f)
        glUniform1f(uExp, uniforms.baseExposure)
        glUniform1i(program.uniform("uToneMapper"), uniforms.toneMapperId)
        glUniform1f(program.uniform("uGradeExposureEv"), uniforms.gradeExposureEv)
        glUniform1f(program.uniform("uContrast"), uniforms.contrast)
        glUniform1f(program.uniform("uSaturation"), uniforms.saturation)
        GLES20.glUniform2f(program.uniform("uWhiteBalance"), uniforms.temperature, uniforms.tint)
        GLES20.glUniform4fv(program.uniform("uShadowsBalance"), 1, uniforms.shadowsBalance, 0)
        GLES20.glUniform4fv(program.uniform("uMidtonesBalance"), 1, uniforms.midtonesBalance, 0)
        GLES20.glUniform4fv(program.uniform("uHighlightsBalance"), 1, uniforms.highlightsBalance, 0)
        GLES20.glUniform4fv(program.uniform("uThreeWayRanges"), 1, uniforms.threeWayRanges, 0)
        GLES20.glUniform4f(
            program.uniform("uVignetteParams"),
            uniforms.vignetteMidPoint,
            uniforms.vignetteRoundness,
            uniforms.vignetteFeather,
            if (uniforms.vignetteEnabled) 1f else 0f,
        )
        glUniform1f(program.uniform("uDofEnabled"), if (uniforms.dofActive) 1f else 0f)
        glUniform1f(program.uniform("uDofFocusDistance"), uniforms.dofFocusDistanceMeters)
        glUniform1f(program.uniform("uDofCocScale"), uniforms.dofCocScale)
        GLES20.glUniform2f(program.uniform("uCameraNearFar"), uniforms.cameraNear, uniforms.cameraFar)

        // Discard sceneFbo depth before switching framebuffers when DoF will not sample sceneDepthTex.
        invalidateFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
                isEs3 = isEs3,
                dofActive = uniforms.dofActive,
            ),
        )
        val transientColor = GlesFramebufferInvalidationPolicy.transientColorAttachments(isEs3)

        // Redirect uDofTex and uFlareTex to GL_TEXTURE0 before intermediate bloom/DoF passes so
        // writing into bloom pyramid or dofFboB never creates a feedback loop with stale bindings.
        glUniform1i(uDof, 0)
        glUniform1i(uFlare, 0)

        if (runBloom) {
            val (anamorphicScaleX, anamorphicScaleY) =
                resolveBloomAnamorphicStepScale(uniforms.bloomAnamorphism)

            // Pass 0: Karis-weighted bright-pass extract + Dual-Kawase downsample (sceneColorTex -> bloomFbos[0])
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFbos[0])
            glViewport(0, 0, bloomWidths[0], bloomHeights[0])
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            glUniform1i(uBloom, 0)
            GLES20.glUniform2f(
                uTexel,
                anamorphicScaleX / fboWidth.coerceAtLeast(1),
                anamorphicScaleY / fboHeight.coerceAtLeast(1),
            )
            glUniform1i(uMode, 0)
            drawQuad(program)
            counters?.recordQuad()

            // Pass 1: Dual-Kawase downsample chain (bloomTextures[i - 1] -> bloomFbos[i])
            for (i in 1 until bloomLevelCount) {
                glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFbos[i])
                glViewport(0, 0, bloomWidths[i], bloomHeights[i])
                glActiveTexture(GLES20.GL_TEXTURE0)
                glBindTexture(GLES20.GL_TEXTURE_2D, bloomTextures[i - 1])
                glUniform1i(uScene, 0)
                GLES20.glUniform2f(
                    uTexel,
                    anamorphicScaleX / bloomWidths[i - 1].coerceAtLeast(1),
                    anamorphicScaleY / bloomHeights[i - 1].coerceAtLeast(1),
                )
                glUniform1i(uMode, 1)
                drawQuad(program)
                counters?.recordQuad()
            }

            // Pass 5: Dual-Kawase additive upsample chain (bloomTextures[i] -> bloomFbos[i - 1])
            if (bloomLevelCount > 1) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
                for (i in bloomLevelCount - 1 downTo 1) {
                    val dstLevel = i - 1
                    glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFbos[dstLevel])
                    glViewport(0, 0, bloomWidths[dstLevel], bloomHeights[dstLevel])
                    glActiveTexture(GLES20.GL_TEXTURE0)
                    glBindTexture(GLES20.GL_TEXTURE_2D, bloomTextures[i])
                    glUniform1i(uScene, 0)
                    GLES20.glUniform2f(
                        uTexel,
                        anamorphicScaleX / bloomWidths[i].coerceAtLeast(1),
                        anamorphicScaleY / bloomHeights[i].coerceAtLeast(1),
                    )
                    glUniform1i(uMode, 5)
                    drawQuad(program)
                    counters?.recordQuad()

                    // Keep the lowest mip alive until Pass 2 finishes sampling it for lens flare.
                    val keepForFlare = runLensFlare && i == bloomLevelCount - 1
                    if (isEs3 && !keepForFlare) {
                        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[i])
                        invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                    }
                }
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }

        if (uniforms.dofActive) {
            glActiveTexture(GLES20.GL_TEXTURE2)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneDepthTex)
            glUniform1i(uDepth, 2)

            // Pass 3: Horizontal depth-aware separable DoF bokeh blur (sceneColorTex -> dofFboA)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboA)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 1.4f / halfW, 0f)
            glUniform1i(uMode, 3)
            drawQuad(program)
            counters?.recordQuad()

            // Pass 4: Vertical depth-aware separable DoF bokeh blur (dofTexA -> dofFboB)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboB)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, dofTexA)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 0f, 1.4f / halfH)
            glUniform1i(uMode, 4)
            drawQuad(program)
            counters?.recordQuad()

            if (isEs3) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, dofFboA)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
        }

        // Pass 2: Final composite + bloom/flare + cinematic grading + vignette onto default framebuffer (0)
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        glViewport(0, 0, dstW, dstH)
        glActiveTexture(GLES20.GL_TEXTURE0)
        glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
        glUniform1i(uScene, 0)
        glActiveTexture(GLES20.GL_TEXTURE1)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runBloom) bloomTextures[0] else sceneColorTex)
        glUniform1i(uBloom, 1)
        glActiveTexture(GLES20.GL_TEXTURE2)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (uniforms.dofActive) sceneDepthTex else sceneColorTex)
        glUniform1i(uDepth, 2)
        glActiveTexture(GLES20.GL_TEXTURE3)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (uniforms.dofActive) dofTexB else sceneColorTex)
        glUniform1i(uDof, 3)
        glActiveTexture(GLES20.GL_TEXTURE4)
        glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (runLensFlare) bloomTextures[bloomLevelCount - 1] else sceneColorTex,
        )
        glUniform1i(uFlare, 4)
        GLES20.glUniform2f(uTexel, 1f / dstW, 1f / dstH)
        glUniform1i(uMode, 2)
        drawQuad(program)
        counters?.recordQuad()

        lastCompositeExecuted = true
        lastBloomExecuted = runBloom
        lastAppliedBloomStrength = appliedBloomStrength
        lastBloomLevels = if (runBloom) bloomLevelCount else 0

        if (isEs3) {
            if (runBloom) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[0])
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                if (runLensFlare && bloomLevelCount > 1) {
                    GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[bloomLevelCount - 1])
                    invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                }
            }
            if (uniforms.dofActive) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, dofFboB)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (sceneFbo != 0) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
                invalidateFramebuffer(
                    GLES30.GL_READ_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
                        isEs3 = isEs3,
                        dofActive = uniforms.dofActive,
                    ),
                )
            }
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 0)
        }

        // Unbind post-process texture units before returning so FBO attachments do not leak across frames.
        glActiveTexture(GLES20.GL_TEXTURE4)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE3)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE2)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE1)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun invalidateFramebuffer(
        target: Int,
        attachments: IntArray,
    ) {
        if (!isEs3 || attachments.isEmpty()) return
        GLES30.glInvalidateFramebuffer(target, attachments.size, attachments, 0)
    }

    private fun drawQuad(program: GlesProgram) {
        val locPos = program.attrib("aPosition")
        val locUv = program.attrib("aUv")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        if (locPos >= 0) {
            GLES20.glEnableVertexAttribArray(locPos)
            GLES20.glVertexAttribPointer(locPos, 2, GLES20.GL_FLOAT, false, 16, 0)
        }
        if (locUv >= 0) {
            GLES20.glEnableVertexAttribArray(locUv)
            GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, 16, 8)
        }
        glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
        if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun allocateFbos(
        width: Int,
        height: Int,
        wantBloom: Boolean,
        wantDofFbos: Boolean,
        wantDepthTex: Boolean,
        wantHdrColorTarget: Boolean,
        wantWaterRefraction: Boolean,
    ): Boolean {
        destroyFbos()
        val halfW = (width / 2).coerceAtLeast(1)
        val halfH = (height / 2).coerceAtLeast(1)

        val fbos = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        sceneFbo = fbos[0]
        if (sceneFbo == 0) return false

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        var chosenColorSpec: GlesColorTargetSpec? = null
        for (spec in GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3, requireHdr = wantHdrColorTarget)) {
            val candidateTex = createColorTexture(width, height, spec)
            if (candidateTex == 0) continue
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                candidateTex,
                0,
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                sceneColorTex = candidateTex
                chosenColorSpec = spec
                break
            }
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                0,
                0,
            )
            GLES20.glDeleteTextures(1, intArrayOf(candidateTex), 0)
        }
        if (sceneColorTex == 0 || chosenColorSpec == null) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }
        activeColorTarget = chosenColorSpec

        var depthAttached = false
        if (wantDepthTex && isEs3 && !depthTexUnsupported) {
            val depthTex = createDepthTextureEs3(width, height)
            if (depthTex != 0) {
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES20.GL_DEPTH_ATTACHMENT,
                    GLES20.GL_TEXTURE_2D,
                    depthTex,
                    0,
                )
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    sceneDepthTex = depthTex
                    sceneDepthBytesPerPixel = lastDepthTexBytesPerPixel
                    depthTexAllocated = true
                    depthAttached = true
                } else {
                    GLES20.glFramebufferTexture2D(
                        GLES20.GL_FRAMEBUFFER,
                        GLES20.GL_DEPTH_ATTACHMENT,
                        GLES20.GL_TEXTURE_2D,
                        0,
                        0,
                    )
                    GLES20.glDeleteTextures(1, intArrayOf(depthTex), 0)
                    depthTexUnsupported = true
                    depthTexAllocated = false
                }
            } else {
                depthTexUnsupported = true
                depthTexAllocated = false
            }
        }

        if (!depthAttached) {
            val rbs = IntArray(1)
            GLES20.glGenRenderbuffers(1, rbs, 0)
            sceneDepthRb = rbs[0]
            if (sceneDepthRb == 0) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return false
            }
            val chosenDepthFormat =
                GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3) { depthFormat ->
                    if (!drainGlErrors()) return@selectDepthRenderbufferFormat false
                    GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, sceneDepthRb)
                    GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, depthFormat, width, height)
                    GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
                    if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return@selectDepthRenderbufferFormat false
                    GLES20.glFramebufferRenderbuffer(
                        GLES20.GL_FRAMEBUFFER,
                        GLES20.GL_DEPTH_ATTACHMENT,
                        GLES20.GL_RENDERBUFFER,
                        sceneDepthRb,
                    )
                    GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
                }
            if (chosenDepthFormat == null) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return false
            }
            sceneDepthBytesPerPixel = GlesOffscreenFormatPolicy.depthBytesPerPixel(chosenDepthFormat)
        }

        if (wantBloom) {
            if (!allocateBloomFbos(width, height, chosenColorSpec)) {
                return false
            }
        }

        if (wantDofFbos && depthTexAllocated) {
            if (!allocateDofFbos(halfW, halfH)) {
                destroyDofFbos()
                depthTexUnsupported = true
                depthTexAllocated = false
            }
        }

        if (wantWaterRefraction && isEs3 && !refractFboUnsupported) {
            if (!allocateRefractionFbo(halfW, halfH, chosenColorSpec, attachDepth = depthTexAllocated)) {
                destroyRefractionFbo()
                refractFboUnsupported = true
            }
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        fboWidth = width
        fboHeight = height
        allocatedHdrRequested = wantHdrColorTarget
        return true
    }

    private fun allocateBloomFbos(
        sceneW: Int,
        sceneH: Int,
        colorSpec: GlesColorTargetSpec,
    ): Boolean {
        destroyBloomFbos()
        val planned = resolveBloomPyramid(sceneW, sceneH)
        if (planned.isEmpty()) return false

        val allocFbos = IntArray(planned.size)
        val allocTexs = IntArray(planned.size)
        val allocWidths = IntArray(planned.size)
        val allocHeights = IntArray(planned.size)
        var builtLevels = 0

        for (i in planned.indices) {
            val level = planned[i]
            val fboArr = IntArray(1)
            GLES20.glGenFramebuffers(1, fboArr, 0)
            val fbo = fboArr[0]
            if (fbo == 0) break
            val tex = createColorTexture(level.width, level.height, colorSpec)
            if (tex == 0) {
                GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
                break
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                tex,
                0,
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
                GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
                break
            }
            allocFbos[builtLevels] = fbo
            allocTexs[builtLevels] = tex
            allocWidths[builtLevels] = level.width
            allocHeights[builtLevels] = level.height
            builtLevels++
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (builtLevels == 0) {
            destroyBloomFbos()
            return false
        }
        bloomFbos = allocFbos.copyOf(builtLevels)
        bloomTextures = allocTexs.copyOf(builtLevels)
        bloomWidths = allocWidths.copyOf(builtLevels)
        bloomHeights = allocHeights.copyOf(builtLevels)
        bloomLevelCount = builtLevels
        bloomFbosAllocated = true
        return true
    }

    private fun allocateDofFbos(
        halfW: Int,
        halfH: Int,
    ): Boolean {
        val fbos = IntArray(2)
        GLES20.glGenFramebuffers(2, fbos, 0)
        dofFboA = fbos[0]
        dofFboB = fbos[1]
        dofTexA = createColorTexture(halfW, halfH, activeColorTarget)
        dofTexB = createColorTexture(halfW, halfH, activeColorTarget)
        if (dofFboA == 0 || dofFboB == 0 || dofTexA == 0 || dofTexB == 0) return false

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboA)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            dofTexA,
            0,
        )
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboB)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            dofTexB,
            0,
        )
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }
        return true
    }

    private fun createDepthTextureEs3(
        width: Int,
        height: Int,
    ): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        if (!drainGlErrors()) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        var allocatedDepthBpp = GlesOffscreenFormatPolicy.depthBytesPerPixel(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT24)
        GLES30.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES30.GL_DEPTH_COMPONENT24,
            width,
            height,
            0,
            GLES20.GL_DEPTH_COMPONENT,
            GLES20.GL_UNSIGNED_INT,
            null,
        )
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
            allocatedDepthBpp = GlesOffscreenFormatPolicy.depthBytesPerPixel(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_DEPTH_COMPONENT16,
                width,
                height,
                0,
                GLES20.GL_DEPTH_COMPONENT,
                GLES20.GL_UNSIGNED_SHORT,
                null,
            )
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                lastDepthTexBytesPerPixel = 0
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
                GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
                return 0
            }
        }
        lastDepthTexBytesPerPixel = allocatedDepthBpp
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES20.GL_NONE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return tex
    }

    private fun createColorTexture(
        width: Int,
        height: Int,
        spec: GlesColorTargetSpec = activeColorTarget,
    ): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (!drainGlErrors()) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        GLES20.glTexImage2D(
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
        val failed = GLES20.glGetError() != GLES20.GL_NO_ERROR
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        if (failed) {
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        return tex
    }

    private fun destroyBloomFbos() {
        val fbos = bloomFbos.filter { it != 0 }.toIntArray()
        if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
        val texs = bloomTextures.filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        bloomFbos = IntArray(0)
        bloomTextures = IntArray(0)
        bloomWidths = IntArray(0)
        bloomHeights = IntArray(0)
        bloomLevelCount = 0
        bloomFbosAllocated = false
    }

    private fun allocateRefractionFbo(
        halfW: Int,
        halfH: Int,
        colorSpec: GlesColorTargetSpec,
        attachDepth: Boolean,
    ): Boolean {
        destroyRefractionFbo()
        val fbos = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        refractFbo = fbos[0]
        if (refractFbo == 0) return false

        refractColorTex = createColorTexture(halfW, halfH, colorSpec)
        if (refractColorTex == 0) {
            destroyRefractionFbo()
            return false
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, refractFbo)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            refractColorTex,
            0,
        )
        if (attachDepth) {
            val depthTex = createDepthTextureEs3(halfW, halfH)
            if (depthTex != 0) {
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES20.GL_DEPTH_ATTACHMENT,
                    GLES20.GL_TEXTURE_2D,
                    depthTex,
                    0,
                )
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    refractDepthTex = depthTex
                    refractDepthBytesPerPixel = lastDepthTexBytesPerPixel
                } else {
                    GLES20.glFramebufferTexture2D(
                        GLES20.GL_FRAMEBUFFER,
                        GLES20.GL_DEPTH_ATTACHMENT,
                        GLES20.GL_TEXTURE_2D,
                        0,
                        0,
                    )
                    GLES20.glDeleteTextures(1, intArrayOf(depthTex), 0)
                }
            }
        }
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            destroyRefractionFbo()
            return false
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        refractWidth = halfW
        refractHeight = halfH
        refractFboAllocated = true
        return true
    }

    private fun destroyRefractionFbo() {
        if (refractFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(refractFbo), 0)
        val texs = intArrayOf(refractColorTex, refractDepthTex).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        refractFbo = 0
        refractColorTex = 0
        refractDepthTex = 0
        refractDepthBytesPerPixel = 0
        refractWidth = 0
        refractHeight = 0
        refractFboAllocated = false
    }

    private fun destroyDofFbos() {
        val fbos = intArrayOf(dofFboA, dofFboB).filter { it != 0 }.toIntArray()
        if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
        val texs = intArrayOf(dofTexA, dofTexB).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        dofFboA = 0
        dofFboB = 0
        dofTexA = 0
        dofTexB = 0
    }

    /**
     * Release all offscreen scene, bloom, and DoF framebuffers and textures to reclaim VRAM
     * while keeping [quadVbo] alive for lazy reallocation on the next offscreen [beginScenePass].
     * Must be called while the EGL context is current.
     */
    fun releaseTargets() {
        destroyFbos()
    }

    private fun destroyFbos() {
        destroyBloomFbos()
        destroyDofFbos()
        destroyRefractionFbo()
        if (sceneFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(sceneFbo), 0)
        val texs = intArrayOf(sceneColorTex, sceneDepthTex).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        if (sceneDepthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(sceneDepthRb), 0)
        sceneFbo = 0
        sceneColorTex = 0
        sceneDepthTex = 0
        sceneDepthRb = 0
        sceneDepthBytesPerPixel = 0
        lastDepthTexBytesPerPixel = 0
        depthTexAllocated = false
        allocatedHdrRequested = false
        activeOffscreen = false
        clearLastCompositeTelemetry()
        activeColorTarget =
            if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
        fboWidth = 0
        fboHeight = 0
    }

    private fun clearLastCompositeTelemetry() {
        lastCompositeExecuted = false
        lastBloomExecuted = false
        lastAppliedBloomStrength = 0f
        lastBloomLevels = 0
    }

    fun destroy() {
        destroyFbos()
        if (quadVbo != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
    }

    companion object {
        const val GL_CONTEXT_LOST: Int = 0x0507
        const val MAX_BLOOM_MIP_LEVELS: Int = 4
        const val MIN_BLOOM_MIP_EXTENT: Int = 2

        /** Fullscreen quad VBO size: 4 vertices * (pos2f + uv2f) * 4 bytes = 64 bytes. */
        const val QUAD_VBO_BYTES: Long = 16L * 4L

        /**
         * Pure-Kotlin byte calculation for all live offscreen attachments owned by [GlesPostBloomPass].
         */
        fun computeAllocatedTargetBytes(
            fboWidth: Int,
            fboHeight: Int,
            hasSceneColor: Boolean,
            colorBytesPerPixel: Int,
            hasSceneDepth: Boolean,
            sceneDepthBytesPerPixel: Int,
            bloomPixels: Long = 0L,
            bloomTargetCount: Int = 0,
            dofTargetCount: Int = 0,
            refractWidth: Int = 0,
            refractHeight: Int = 0,
            hasRefractColor: Boolean = false,
            hasRefractDepth: Boolean = false,
            refractDepthBytesPerPixel: Int = 0,
        ): Long {
            var total = 0L
            if (fboWidth > 0 && fboHeight > 0) {
                val fullPixels = fboWidth.toLong() * fboHeight.toLong()
                if (hasSceneColor && colorBytesPerPixel > 0) {
                    total += fullPixels * colorBytesPerPixel.toLong()
                }
                if (hasSceneDepth && sceneDepthBytesPerPixel > 0) {
                    total += fullPixels * sceneDepthBytesPerPixel.toLong()
                }
                val halfPixels = (fboWidth / 2).coerceAtLeast(1).toLong() * (fboHeight / 2).coerceAtLeast(1).toLong()
                val halfColorTargets = bloomTargetCount.coerceAtLeast(0) + dofTargetCount.coerceAtLeast(0)
                if (halfColorTargets > 0 && colorBytesPerPixel > 0) {
                    total += halfPixels * colorBytesPerPixel.toLong() * halfColorTargets.toLong()
                }
            }
            if (bloomPixels > 0L && colorBytesPerPixel > 0) {
                total += bloomPixels * colorBytesPerPixel.toLong()
            }
            if (refractWidth > 0 && refractHeight > 0) {
                val refractPixels = refractWidth.toLong() * refractHeight.toLong()
                if (hasRefractColor && colorBytesPerPixel > 0) {
                    total += refractPixels * colorBytesPerPixel.toLong()
                }
                if (hasRefractDepth && refractDepthBytesPerPixel > 0) {
                    total += refractPixels * refractDepthBytesPerPixel.toLong()
                }
            }
            return total
        }

        const val TONE_MAPPER_NEUTRAL: Int = 0
        const val TONE_MAPPER_ACES: Int = 1
        const val TONE_MAPPER_FILMIC: Int = 2
        const val TONE_MAPPER_LINEAR: Int = 3
        const val TONE_MAPPER_AGX: Int = 4
        const val TONE_MAPPER_AGX_PUNCHY: Int = 5
        const val TONE_MAPPER_AGX_GOLDEN: Int = 6
        const val TONE_MAPPER_PBR_NEUTRAL: Int = 7

        /**
         * Plans the Dual-Kawase bloom mip pyramid (`1/2`, `1/4`, `1/8`, `1/16`) from [sceneWidth] x
         * [sceneHeight], capping depth dynamically so every mip target is at least `2x2` pixels.
         */
        fun resolveBloomPyramid(
            sceneWidth: Int,
            sceneHeight: Int,
            maxLevels: Int = MAX_BLOOM_MIP_LEVELS,
        ): List<GlesBloomMipLevel> {
            val clampedMax = maxLevels.coerceIn(0, MAX_BLOOM_MIP_LEVELS)
            if (clampedMax == 0 || sceneWidth < MIN_BLOOM_MIP_EXTENT * 2 || sceneHeight < MIN_BLOOM_MIP_EXTENT * 2) {
                return emptyList()
            }
            val levels = ArrayList<GlesBloomMipLevel>(clampedMax)
            var w = sceneWidth
            var h = sceneHeight
            repeat(clampedMax) {
                w /= 2
                h /= 2
                if (w < MIN_BLOOM_MIP_EXTENT || h < MIN_BLOOM_MIP_EXTENT) return levels
                levels.add(GlesBloomMipLevel(width = w, height = h))
            }
            return levels
        }

        /**
         * Resolves area-preserving horizontal and vertical texel step multipliers from
         * [bloomAnamorphism] (`scaleX / scaleY == clampedAnamorphism`, `scaleX * scaleY == 1`).
         */
        fun resolveBloomAnamorphicStepScale(bloomAnamorphism: Float): Pair<Float, Float> {
            val safe =
                if (bloomAnamorphism.isFinite()) {
                    bloomAnamorphism.coerceIn(
                        CinematicLook.MIN_BLOOM_ANAMORPHISM,
                        CinematicLook.MAX_BLOOM_ANAMORPHISM,
                    )
                } else {
                    CinematicLook.DEFAULT_BLOOM_ANAMORPHISM
                }
            val scaleX = kotlin.math.sqrt(safe)
            val scaleY = 1f / scaleX
            return scaleX to scaleY
        }

        /**
         * Drains up to [maxIterations] pre-existing GL error flags before probing an offscreen FBO
         * attachment format so a lost or detached EGL context cannot spin forever.
         *
         * Returns `true` once [getError] reaches [glNoError], or `false` immediately on
         * [glContextLost] (`0x0507`) or if errors persist past [maxIterations].
         */
        fun drainGlErrors(
            glNoError: Int = GLES20.GL_NO_ERROR,
            glContextLost: Int = GL_CONTEXT_LOST,
            maxIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
            getError: () -> Int = GLES20::glGetError,
        ): Boolean {
            val limit = maxIterations.coerceAtLeast(0)
            repeat(limit) {
                when (getError()) {
                    glNoError -> return true
                    glContextLost -> return false
                }
            }
            return false
        }

        fun toneMapperId(curve: ToneMapperCurve): Int = when (curve) {
            ToneMapperCurve.NEUTRAL -> TONE_MAPPER_NEUTRAL
            ToneMapperCurve.ACES -> TONE_MAPPER_ACES
            ToneMapperCurve.FILMIC -> TONE_MAPPER_FILMIC
            ToneMapperCurve.LINEAR -> TONE_MAPPER_LINEAR
            ToneMapperCurve.AGX -> TONE_MAPPER_AGX
            ToneMapperCurve.AGX_PUNCHY -> TONE_MAPPER_AGX_PUNCHY
            ToneMapperCurve.AGX_GOLDEN -> TONE_MAPPER_AGX_GOLDEN
            ToneMapperCurve.PBR_NEUTRAL -> TONE_MAPPER_PBR_NEUTRAL
        }

        fun resolvePostCompositeActive(
            usingOffscreen: Boolean,
            wantOffscreenPost: Boolean,
            @Suppress("UNUSED_PARAMETER") isHdrColorTargetActive: Boolean = true,
        ): Boolean = usingOffscreen && wantOffscreenPost

        fun resolveSceneColorSpace(
            usePostComposite: Boolean,
            isHdrColorTargetActive: Boolean = true,
        ): GlesSceneColorSpaceMode {
            val linearHdr = usePostComposite && isHdrColorTargetActive
            return GlesSceneColorSpaceMode(
                linearOutput = linearHdr,
                directToneMap = !linearHdr,
                linearOutputUniform = if (linearHdr) 1f else 0f,
                toneMapEnabledUniform = if (linearHdr) 0f else 1f,
            )
        }

        fun needsSceneFboReallocation(
            hasSceneFbo: Boolean,
            allocatedWidth: Int,
            allocatedHeight: Int,
            allocatedHdrRequested: Boolean,
            depthTexAllocated: Boolean,
            plan: GlesOffscreenAllocationPlan,
            @Suppress("UNUSED_PARAMETER") isHdrColorTargetActive: Boolean = true,
        ): Boolean = !hasSceneFbo ||
            plan.sceneWidth != allocatedWidth ||
            plan.sceneHeight != allocatedHeight ||
            plan.preferHdrColorTarget != allocatedHdrRequested ||
            (plan.allocateDepthTexture && !depthTexAllocated)

        fun resolveAllocationPlan(
            isEs3: Boolean,
            fboBroken: Boolean,
            sceneWidth: Int,
            sceneHeight: Int,
            wantOffscreenScene: Boolean,
            wantBloom: Boolean,
            wantDofDepth: Boolean,
            depthTexUnsupported: Boolean = false,
            preferHdrColorTarget: Boolean = true,
            wantWaterRefraction: Boolean = false,
        ): GlesOffscreenAllocationPlan {
            val canAllocate = isEs3 && !fboBroken && wantOffscreenScene && sceneWidth >= 16 && sceneHeight >= 16
            if (!canAllocate) {
                return GlesOffscreenAllocationPlan(
                    allocateSceneFbo = false,
                    allocateBloomFbos = false,
                    allocateDofFbos = false,
                    allocateDepthTexture = false,
                    sceneWidth = sceneWidth.coerceAtLeast(0),
                    sceneHeight = sceneHeight.coerceAtLeast(0),
                    preferHdrColorTarget = false,
                    allocateWaterRefractionFbo = false,
                )
            }
            val needDofDepth = wantDofDepth && !depthTexUnsupported
            val needDepthTex = (wantDofDepth || wantWaterRefraction) && !depthTexUnsupported
            return GlesOffscreenAllocationPlan(
                allocateSceneFbo = true,
                allocateBloomFbos = wantBloom,
                allocateDofFbos = needDofDepth,
                allocateDepthTexture = needDepthTex,
                sceneWidth = sceneWidth,
                sceneHeight = sceneHeight,
                preferHdrColorTarget = preferHdrColorTarget || wantBloom || needDofDepth,
                allocateWaterRefractionFbo = wantWaterRefraction,
            )
        }

        fun resolveUniforms(
            frame: AuroraAtmosphereFrame,
            grade: ResolvedCinematicGrade,
            isEs3: Boolean,
            fboBroken: Boolean = false,
            depthTexAvailable: Boolean = isEs3 && !fboBroken,
            batterySaverEnabled: Boolean = false,
            cameraNear: Float = 0.25f,
            cameraFar: Float = 512f,
            cameraTargetDistanceMeters: Float? = null,
            isHdrColorTargetActive: Boolean = true,
        ): GlesPostProcessUniforms {
            val offscreen =
                isEs3 && !fboBroken && !batterySaverEnabled &&
                    (frame.bloomEnabled || grade.active)
            val bloomActive = offscreen && frame.bloomEnabled
            val dofActive = offscreen && grade.dofEnabled && depthTexAvailable
            val vignetteActive = offscreen && grade.vignetteEnabled
            val resolvedFocusDistanceMeters = if (dofActive) {
                CinematicLook.resolveLiveDofFocusDistanceMeters(grade, cameraTargetDistanceMeters)
            } else {
                grade.dofFocusDistanceMeters
            }
            val safeVignetteMidPoint =
                if (grade.vignetteMidPoint.isFinite()) grade.vignetteMidPoint.coerceIn(0f, 1f) else 0.5f
            val safeVignetteRoundness =
                if (grade.vignetteRoundness.isFinite()) grade.vignetteRoundness.coerceIn(0f, 1f) else 0.5f
            val safeVignetteFeather =
                if (grade.vignetteFeather.isFinite()) grade.vignetteFeather.coerceIn(0.05f, 1f) else 0.5f
            val safeBloomAnamorphism =
                if (grade.bloomAnamorphism.isFinite()) {
                    grade.bloomAnamorphism.coerceIn(
                        CinematicLook.MIN_BLOOM_ANAMORPHISM,
                        CinematicLook.MAX_BLOOM_ANAMORPHISM,
                    )
                } else {
                    CinematicLook.DEFAULT_BLOOM_ANAMORPHISM
                }
            val threeWay = CinematicLook.threeWayWeights(grade)
            return GlesPostProcessUniforms(
                offscreenEnabled = offscreen,
                bloomActive = bloomActive,
                bloomThreshold = frame.bloomThreshold,
                bloomStrength = if (bloomActive) frame.bloomStrength else 0f,
                bloomAnamorphism = safeBloomAnamorphism,
                bloomLensFlare = bloomActive && grade.bloomLensFlare,
                baseExposure = frame.exposure,
                toneMapperId = toneMapperId(grade.toneMapper),
                gradeExposureEv = grade.exposureEv,
                contrast = grade.contrast,
                saturation = grade.saturation,
                temperature = grade.temperature,
                tint = grade.tint,
                shadowsBalance = threeWay.shadows,
                midtonesBalance = threeWay.midtones,
                highlightsBalance = threeWay.highlights,
                threeWayRanges = threeWay.ranges,
                vignetteEnabled = vignetteActive,
                vignetteMidPoint = safeVignetteMidPoint,
                vignetteRoundness = safeVignetteRoundness,
                vignetteFeather = safeVignetteFeather,
                dofActive = dofActive,
                dofFocusDistanceMeters = resolvedFocusDistanceMeters,
                dofCocScale = grade.dofCocScale,
                cameraNear = cameraNear.coerceAtLeast(0.05f),
                cameraFar = cameraFar.coerceAtLeast(cameraNear + 1f),
                hdrInputActive = isHdrColorTargetActive,
            )
        }
    }
}

internal fun GlesShaderCatalog.buildGlesPostBloomShader(isEs3: Boolean): GlesShaderPair {
    val d = GlesShaderCatalog.GlslDialect(isEs3)
    return GlesShaderPair(
        glslVersionLabel = d.label,
        vertexSource =
        """
            ${d.header}
            precision highp float;
            ${d.attr} vec2 aPosition;
            ${d.attr} vec2 aUv;
            ${d.vOut} vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """.trimIndent(),
        fragmentSource =
        """
            ${d.header}
            ${d.fragPrecisionPreamble("            ")}
            ${d.vIn} vec2 vUv;
            uniform sampler2D uSceneTex;
            uniform sampler2D uBloomTex;
            uniform ${d.highp} sampler2D uDepthTex;
            uniform sampler2D uDofTex;
            uniform sampler2D uFlareTex;
            uniform vec2 uTexelSize;
            uniform int uPassMode;
            uniform float uBloomThreshold;
            uniform float uBloomStrength;
            uniform float uBloomLensFlare;
            uniform float uHdrInput;
            uniform float uExposure;
            uniform int uToneMapper;
            uniform float uGradeExposureEv;
            uniform float uContrast;
            uniform float uSaturation;
            uniform vec2 uWhiteBalance;
            uniform vec4 uShadowsBalance;
            uniform vec4 uMidtonesBalance;
            uniform vec4 uHighlightsBalance;
            uniform vec4 uThreeWayRanges;
            uniform vec4 uVignetteParams;
            uniform float uDofEnabled;
            uniform ${d.highp} float uDofFocusDistance;
            uniform float uDofCocScale;
            uniform ${d.highp} vec2 uCameraNearFar;
            ${d.outDecl}

            ${acesFilmSnippet("            ")}

            ${srgbToLinearSnippet("            ")}

            ${linearToSrgbSnippet("            ")}

            vec3 decodeSceneInput(vec3 c) {
                return (uHdrInput > 0.5) ? max(c, vec3(0.0)) : srgbToLinear(clamp(c, 0.0, 1.0));
            }

            float karisWeight(vec3 c) {
                float luma = max(dot(c, vec3(0.2126, 0.7152, 0.0722)), 0.0);
                return 1.0 / (1.0 + luma);
            }

            vec3 filmicCurve(vec3 x) {
                vec3 a = x * (0.15 * x + 0.05) + 0.004;
                vec3 b = x * (0.15 * x + 0.50) + 0.06;
                vec3 raw = (a / max(b, vec3(0.0001))) - (0.02 / 0.30);
                float w = ((11.2 * (0.15 * 11.2 + 0.05) + 0.004) / (11.2 * (0.15 * 11.2 + 0.50) + 0.06)) - (0.02 / 0.30);
                return clamp(raw / max(w, 0.0001), 0.0, 1.0);
            }

            vec3 neutralTone(vec3 x) {
                vec3 safeX = max(x, vec3(0.0));
                return clamp(safeX / (vec3(1.0) + safeX * 0.65) * 1.18, 0.0, 1.0);
            }

            ${d.highp} vec3 agxTone(${d.highp} vec3 val, int look) {
                ${d.highp} mat3 agxInset = mat3(
                    0.842479062253094, 0.0423282422610123, 0.0423756549057051,
                    0.0784335999999992, 0.878468636469772, 0.0784336,
                    0.0792237451477643, 0.0791661274605434, 0.879142973793104
                );
                ${d.highp} mat3 agxOutset = mat3(
                    1.19687900512017, -0.0528968517574562, -0.0529716355144438,
                    -0.0980208811401368, 1.15190312990417, -0.0980434501171241,
                    -0.0990297440797205, -0.0989611768448433, 1.15107367264116
                );
                ${d.highp} float minEv = -12.47393;
                ${d.highp} float maxEv = 4.026069;
                ${d.highp} vec3 v = max(agxInset * max(val, vec3(0.0)), vec3(1e-4));
                v = clamp(log2(v), minEv, maxEv);
                v = (v - minEv) / (maxEv - minEv);
                ${d.highp} vec3 x2 = v * v;
                ${d.highp} vec3 x4 = x2 * x2;
                v = 15.5 * x4 * x2
                    - 40.14 * x4 * v
                    + 31.96 * x4
                    - 6.868 * x2 * v
                    + 0.4298 * x2
                    + 0.1191 * v
                    - 0.00232;
                if (look == 1) {
                    ${d.highp} vec3 lw = vec3(0.2126, 0.7152, 0.0722);
                    ${d.highp} float luma = dot(v, lw);
                    v = pow(max(v, vec3(0.0)), vec3(1.35));
                    v = vec3(luma) + 1.4 * (v - vec3(luma));
                } else if (look == 2) {
                    ${d.highp} vec3 lw = vec3(0.2126, 0.7152, 0.0722);
                    ${d.highp} float luma = dot(v, lw);
                    v = pow(max(v * vec3(1.0, 0.9, 0.5), vec3(0.0)), vec3(0.8));
                    v = vec3(luma) + 0.8 * (v - vec3(luma));
                }
                v = clamp(agxOutset * v, 0.0, 1.0);
                return pow(v, vec3(2.2));
            }

            vec3 pbrNeutralTone(vec3 color) {
                vec3 c = max(color, vec3(0.0));
                float startCompression = 0.8 - 0.04;
                float desaturation = 0.15;
                float x = min(c.r, min(c.g, c.b));
                float offset = x < 0.08 ? x - 6.25 * x * x : 0.04;
                c -= offset;
                float peak = max(c.r, max(c.g, c.b));
                if (peak < startCompression) return clamp(c, 0.0, 1.0);
                float d = 1.0 - startCompression;
                float newPeak = 1.0 - d * d / (peak + d - startCompression);
                c *= newPeak / peak;
                float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
                return clamp(mix(c, vec3(newPeak), g), 0.0, 1.0);
            }

            vec3 applyToneMap(vec3 x, int curve) {
                if (curve == 1) return acesFilm(x);
                if (curve == 2) return filmicCurve(x);
                if (curve == 3) return clamp(x, 0.0, 1.0);
                if (curve == 4) return agxTone(x, 0);
                if (curve == 5) return agxTone(x, 1);
                if (curve == 6) return agxTone(x, 2);
                if (curve == 7) return pbrNeutralTone(x);
                return neutralTone(x);
            }

            ${d.highp} float linearizeDepth(${d.highp} float rawDepth) {
                ${d.highp} float zNdc = rawDepth * 2.0 - 1.0;
                ${d.highp} float n = uCameraNearFar.x;
                ${d.highp} float f = uCameraNearFar.y;
                return (2.0 * n * f) / max(f + n - zNdc * (f - n), 0.001);
            }

            ${d.highp} float computeSignedCoc(vec2 uv) {
                ${d.highp} float rawDepth = ${d.texFn}(uDepthTex, uv).r;
                ${d.highp} float linearD = linearizeDepth(rawDepth);
                ${d.highp} float distDelta = abs(linearD - uDofFocusDistance);
                ${d.highp} float signDir = (linearD < uDofFocusDistance) ? -1.0 : 1.0;
                return signDir * clamp((distDelta / max(uDofFocusDistance, 0.5)) * uDofCocScale, 0.0, 1.0);
            }

            float computeCoc(vec2 uv) {
                return abs(computeSignedCoc(uv));
            }

            float dofTapWeight(${d.highp} float centerDepth, float centerSignedCoc, ${d.highp} float tapDepth, float tapSignedCoc) {
                float centerCoc = abs(centerSignedCoc);
                float tapCoc = abs(tapSignedCoc);
                ${d.highp} float depthScale = max(centerDepth * 0.12, 0.35);
                float depthCompat = 1.0;
                if (tapDepth < centerDepth) {
                    float nearFactor = smoothstep(depthScale * 0.25, depthScale, centerDepth - tapDepth);
                    float blurCompat = smoothstep(0.04, max(centerCoc * 0.85, 0.12), tapCoc);
                    depthCompat = mix(1.0, blurCompat, nearFactor);
                } else {
                    float farFactor = smoothstep(depthScale * 0.25, depthScale, tapDepth - centerDepth);
                    float centerBlur = smoothstep(0.05, 0.25, centerCoc);
                    depthCompat = mix(1.0, centerBlur, farFactor);
                }
                float cocCompat = 1.0 / (1.0 + abs(tapCoc - centerCoc) * 4.0);
                return depthCompat * cocCompat;
            }

            vec3 sampleLensFlare(vec2 uv) {
                vec2 ghostVec = vec2(0.5) - uv;
                vec3 flare = vec3(0.0);
                vec2 uv1 = uv + ghostVec * 0.45;
                float w1 = pow(max(0.0, 1.0 - length(vec2(0.5) - uv1) * 1.414), 2.5);
                flare += ${d.texFn}(uFlareTex, clamp(uv1, vec2(0.001), vec2(0.999))).rgb * vec3(1.0, 0.86, 0.72) * (w1 * 0.55);

                vec2 uv2 = uv + ghostVec * 0.90;
                float w2 = pow(max(0.0, 1.0 - length(vec2(0.5) - uv2) * 1.414), 2.5);
                flare += ${d.texFn}(uFlareTex, clamp(uv2, vec2(0.001), vec2(0.999))).rgb * vec3(0.75, 0.92, 1.0) * (w2 * 0.45);

                vec2 uv3 = uv + ghostVec * 1.45;
                float w3 = pow(max(0.0, 1.0 - length(vec2(0.5) - uv3) * 1.414), 2.5);
                flare += ${d.texFn}(uFlareTex, clamp(uv3, vec2(0.001), vec2(0.999))).rgb * vec3(0.96, 0.78, 1.0) * (w3 * 0.32);

                float distToCenter = length(ghostVec);
                vec2 haloDir = ghostVec / max(distToCenter, 1e-4);
                vec2 haloUv = uv + haloDir * 0.32;
                float haloW = pow(max(0.0, 1.0 - abs(distToCenter - 0.32) * 3.8), 3.0);
                flare += ${d.texFn}(uFlareTex, clamp(haloUv, vec2(0.001), vec2(0.999))).rgb * vec3(0.88, 0.94, 1.0) * (haloW * 0.40);
                return flare;
            }

            vec3 applyCinematicGrade(vec3 hdr) {
                float effectiveBaseExposure = (uHdrInput > 0.5) ? uExposure : 1.0;
                vec3 col = max(hdr * effectiveBaseExposure * exp2(uGradeExposureEv), vec3(0.0));
                float temp = uWhiteBalance.x * 0.22;
                float tint = uWhiteBalance.y * 0.18;
                col *= vec3(1.0 + temp + tint * 0.5, 1.0 - tint, 1.0 - temp + tint * 0.5);
                col = max(col, vec3(0.0));

                float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
                float sWeight = 1.0 - smoothstep(uThreeWayRanges.x, uThreeWayRanges.y, luma);
                float hWeight = smoothstep(uThreeWayRanges.z, uThreeWayRanges.w, luma);
                float mWeight = max(0.0, 1.0 - sWeight - hWeight);
                vec3 sCol = col * uShadowsBalance.rgb + vec3(uShadowsBalance.w * 0.18);
                vec3 mCol = col * uMidtonesBalance.rgb + vec3(uMidtonesBalance.w * 0.18);
                vec3 hCol = col * uHighlightsBalance.rgb + vec3(uHighlightsBalance.w * 0.18);
                col = max(sCol * sWeight + mCol * mWeight + hCol * hWeight, vec3(0.0));

                vec3 mapped = (uHdrInput > 0.5)
                    ? linearToSrgb(applyToneMap(col, uToneMapper))
                    : linearToSrgb(clamp(col, 0.0, 1.0));
                vec3 contrasted = clamp((mapped - vec3(0.5)) * uContrast + vec3(0.5), 0.0, 1.0);
                float outLuma = dot(contrasted, vec3(0.2126, 0.7152, 0.0722));
                return clamp(mix(vec3(outLuma), contrasted, uSaturation), 0.0, 1.0);
            }

            vec3 applyVignette(vec3 col, vec2 uv) {
                if (uVignetteParams.w <= 0.5) return col;
                vec2 p = abs(uv * 2.0 - vec2(1.0));
                float mid = clamp(uVignetteParams.x, 0.0, 1.0);
                float roundness = clamp(uVignetteParams.y, 0.0, 1.0);
                float feather = clamp(uVignetteParams.z, 0.05, 1.0);
                float exponent = mix(6.0, 2.0, roundness);
                float dist = pow(pow(max(p.x, 1e-4), exponent) + pow(max(p.y, 1e-4), exponent), 1.0 / exponent);
                float inner = max(mid * 1.25 - feather * 0.55, 0.0);
                float outer = max(inner + feather * 1.15, inner + 0.02);
                float vig = 1.0 - smoothstep(inner, outer, dist);
                return col * vig;
            }

            void main() {
                if (uPassMode == 0) {
                    vec2 halfPixel = uTexelSize * 0.5;
                    vec3 c0 = decodeSceneInput(${d.texFn}(uSceneTex, vUv).rgb);
                    vec3 c1 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv - halfPixel, vec2(0.001), vec2(0.999))).rgb);
                    vec3 c2 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv + halfPixel, vec2(0.001), vec2(0.999))).rgb);
                    vec3 c3 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb);
                    vec3 c4 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv - vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb);
                    float w0 = karisWeight(c0) * 4.0;
                    float w1 = karisWeight(c1);
                    float w2 = karisWeight(c2);
                    float w3 = karisWeight(c3);
                    float w4 = karisWeight(c4);
                    vec3 c = (c0 * w0 + c1 * w1 + c2 * w2 + c3 * w3 + c4 * w4) / max(w0 + w1 + w2 + w3 + w4, 1e-4);
                    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
                    float effThreshold = (uHdrInput > 0.5) ? uBloomThreshold : min(uBloomThreshold, 0.75);
                    float soft = clamp((luma - effThreshold * 0.72) / max(0.35, 1.0 - effThreshold * 0.5), 0.0, 1.0);
                    ${d.outAssign} = vec4(c * soft * soft, 1.0);
                } else if (uPassMode == 1) {
                    vec2 halfPixel = uTexelSize * 0.5;
                    vec3 sum = ${d.texFn}(uSceneTex, vUv).rgb * 4.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv - halfPixel, vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + halfPixel, vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv - vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb;
                    ${d.outAssign} = vec4(sum * 0.125, 1.0);
                } else if (uPassMode == 5) {
                    vec2 halfPixel = uTexelSize * 0.5;
                    vec3 sum = ${d.texFn}(uSceneTex, clamp(vUv + vec2(-halfPixel.x * 2.0, 0.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(-halfPixel.x, halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(0.0, halfPixel.y * 2.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x * 2.0, 0.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(0.0, -halfPixel.y * 2.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(-halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    ${d.outAssign} = vec4(sum * (0.65 / 12.0), 1.0);
                } else if (uPassMode == 3 || uPassMode == 4) {
                    ${d.highp} float centerDepth = linearizeDepth(${d.texFn}(uDepthTex, vUv).r);
                    float centerSignedCoc = computeSignedCoc(vUv);
                    float centerCoc = abs(centerSignedCoc);
                    vec2 stepVec = uTexelSize * (0.65 + centerCoc * 2.6);
                    vec3 centerRaw = ${d.texFn}(uSceneTex, vUv).rgb;
                    vec3 centerCol = (uPassMode == 3) ? decodeSceneInput(centerRaw) : centerRaw;
                    float totalWeight = 0.227027;
                    vec3 sum = centerCol * totalWeight;

                    vec2 uvP1 = clamp(vUv + stepVec * 1.3846, vec2(0.001), vec2(0.999));
                    float wP1 = 0.316216 * dofTapWeight(centerDepth, centerSignedCoc, linearizeDepth(${d.texFn}(uDepthTex, uvP1).r), computeSignedCoc(uvP1));
                    vec3 tapP1 = ${d.texFn}(uSceneTex, uvP1).rgb;
                    sum += ((uPassMode == 3) ? decodeSceneInput(tapP1) : tapP1) * wP1;
                    totalWeight += wP1;

                    vec2 uvM1 = clamp(vUv - stepVec * 1.3846, vec2(0.001), vec2(0.999));
                    float wM1 = 0.316216 * dofTapWeight(centerDepth, centerSignedCoc, linearizeDepth(${d.texFn}(uDepthTex, uvM1).r), computeSignedCoc(uvM1));
                    vec3 tapM1 = ${d.texFn}(uSceneTex, uvM1).rgb;
                    sum += ((uPassMode == 3) ? decodeSceneInput(tapM1) : tapM1) * wM1;
                    totalWeight += wM1;

                    vec2 uvP2 = clamp(vUv + stepVec * 3.2308, vec2(0.001), vec2(0.999));
                    float wP2 = 0.070270 * dofTapWeight(centerDepth, centerSignedCoc, linearizeDepth(${d.texFn}(uDepthTex, uvP2).r), computeSignedCoc(uvP2));
                    vec3 tapP2 = ${d.texFn}(uSceneTex, uvP2).rgb;
                    sum += ((uPassMode == 3) ? decodeSceneInput(tapP2) : tapP2) * wP2;
                    totalWeight += wP2;

                    vec2 uvM2 = clamp(vUv - stepVec * 3.2308, vec2(0.001), vec2(0.999));
                    float wM2 = 0.070270 * dofTapWeight(centerDepth, centerSignedCoc, linearizeDepth(${d.texFn}(uDepthTex, uvM2).r), computeSignedCoc(uvM2));
                    vec3 tapM2 = ${d.texFn}(uSceneTex, uvM2).rgb;
                    sum += ((uPassMode == 3) ? decodeSceneInput(tapM2) : tapM2) * wM2;
                    totalWeight += wM2;

                    ${d.outAssign} = vec4(sum / max(totalWeight, 1e-4), 1.0);
                } else {
                    vec3 sceneCol = decodeSceneInput(${d.texFn}(uSceneTex, vUv).rgb);
                    if (uDofEnabled > 0.5) {
                        float coc = computeCoc(vUv);
                        vec3 dofCol = ${d.texFn}(uDofTex, vUv).rgb;
                        sceneCol = mix(sceneCol, dofCol, smoothstep(0.06, 0.85, coc));
                    }
                    vec3 hdr = sceneCol;
                    if (uBloomStrength > 0.001) {
                        vec3 bloomCol = ${d.texFn}(uBloomTex, vUv).rgb;
                        hdr += bloomCol * (uBloomStrength * 0.55);
                        if (uBloomLensFlare > 0.5) {
                            hdr += sampleLensFlare(vUv) * (uBloomStrength * 0.35);
                        }
                    }
                    vec3 graded = applyCinematicGrade(hdr);
                    ${d.outAssign} = vec4(applyVignette(graded, vUv), 1.0);
                }
            }
        """.trimIndent(),
    )
}
