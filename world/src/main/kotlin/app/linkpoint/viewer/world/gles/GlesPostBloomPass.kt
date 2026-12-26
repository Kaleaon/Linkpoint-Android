package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.world.SsaoQuality
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.tan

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
    const val GL_RG8: Int = 0x822B
    const val GL_RGBA: Int = 0x1908
    const val GL_RGB: Int = 0x1907
    const val GL_RG: Int = 0x8227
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

    val SPEC_RG8: GlesColorTargetSpec =
        GlesColorTargetSpec(
            internalFormat = GL_RG8,
            format = GL_RG,
            type = GL_UNSIGNED_BYTE,
            isHdrFloat = false,
            label = "RG8",
            bytesPerPixel = 2,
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
        requireHdr -> listOf(SPEC_R11F_G11F_B10F, SPEC_RGBA16F, SPEC_RGBA8)
        else -> listOf(SPEC_RGBA8)
    }

    fun rgbaColorTargetCandidates(
        isEs3: Boolean,
        requireHdr: Boolean = true,
    ): List<GlesColorTargetSpec> = when {
        !isEs3 -> listOf(SPEC_RGBA_ES2)
        requireHdr -> listOf(SPEC_RGBA16F, SPEC_RGBA8)
        else -> listOf(SPEC_RGBA8)
    }

    fun ssrTargetCandidates(
        isEs3: Boolean,
        sceneColorTarget: GlesColorTargetSpec,
    ): List<GlesColorTargetSpec> = rgbaColorTargetCandidates(
        isEs3 = isEs3,
        requireHdr = sceneColorTarget.isHdrFloat,
    )

    fun materialMaskTargetCandidates(isEs3: Boolean): List<GlesColorTargetSpec> = if (isEs3) {
        listOf(SPEC_RG8, SPEC_RGBA8)
    } else {
        emptyList()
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
    const val GL_COLOR_ATTACHMENT1: Int = 0x8CE1
    const val GL_DEPTH_ATTACHMENT: Int = 0x8D00

    private val EMPTY: IntArray = IntArray(0)
    private val DEPTH_ONLY: IntArray = intArrayOf(GL_DEPTH_ATTACHMENT)
    private val COLOR0_ONLY: IntArray = intArrayOf(GL_COLOR_ATTACHMENT0)
    private val COLOR1_ONLY: IntArray = intArrayOf(GL_COLOR_ATTACHMENT1)
    private val COLOR0_AND_DEPTH: IntArray = intArrayOf(GL_COLOR_ATTACHMENT0, GL_DEPTH_ATTACHMENT)
    private val COLOR1_AND_DEPTH: IntArray = intArrayOf(GL_COLOR_ATTACHMENT1, GL_DEPTH_ATTACHMENT)
    private val COLOR0_AND_COLOR1: IntArray = intArrayOf(GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1)
    private val COLOR0_COLOR1_AND_DEPTH: IntArray =
        intArrayOf(GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1, GL_DEPTH_ATTACHMENT)

    /** Attachments on `sceneFbo` that may be discarded before `glBlitFramebuffer`. */
    fun scenePreBlitAttachments(
        isEs3: Boolean,
        materialMaskActive: Boolean = false,
    ): IntArray = when {
        !isEs3 -> EMPTY
        materialMaskActive -> COLOR1_AND_DEPTH
        else -> DEPTH_ONLY
    }

    /** Attachments on `sceneFbo` (`GL_READ_FRAMEBUFFER`) that may be discarded after `glBlitFramebuffer`. */
    fun scenePostBlitAttachments(isEs3: Boolean): IntArray = if (isEs3) COLOR0_ONLY else EMPTY

    /**
     * Attachments on `sceneFbo` that may be discarded before switching to post-processing or
     * composite passes. Preserves `GL_DEPTH_ATTACHMENT` when [dofActive], [ssaoActive], or
     * [ssrActive] is true so depth-driven passes and the final composite can sample `sceneDepthTex`.
     */
    fun scenePreCompositeAttachments(
        isEs3: Boolean,
        dofActive: Boolean,
        ssaoActive: Boolean = false,
        ssrActive: Boolean = false,
    ): IntArray = if (isEs3 && !(dofActive || ssaoActive || ssrActive)) DEPTH_ONLY else EMPTY

    /**
     * Attachments on `sceneFbo` (`GL_READ_FRAMEBUFFER`) that may be discarded immediately after
     * Pass 8 (SSR) finishes sampling `sceneMaterialTex` (`GL_COLOR_ATTACHMENT1`).
     */
    fun scenePostSsrAttachments(
        isEs3: Boolean,
        materialMaskActive: Boolean,
    ): IntArray = if (isEs3 && materialMaskActive) COLOR1_ONLY else EMPTY

    /**
     * Attachments on `sceneFbo` (`GL_READ_FRAMEBUFFER`) that may be discarded after the final
     * `POST_BLOOM` composite pass finishes sampling `sceneColorTex` (and `sceneDepthTex` when
     * [dofActive], [ssaoActive], or [ssrActive] is true).
     */
    fun scenePostCompositeAttachments(
        isEs3: Boolean,
        dofActive: Boolean,
        ssaoActive: Boolean = false,
        ssrActive: Boolean = false,
        materialMaskActive: Boolean = false,
    ): IntArray = when {
        !isEs3 -> EMPTY
        (dofActive || ssaoActive || ssrActive) && materialMaskActive -> COLOR0_COLOR1_AND_DEPTH
        dofActive || ssaoActive || ssrActive -> COLOR0_AND_DEPTH
        materialMaskActive -> COLOR0_AND_COLOR1
        else -> COLOR0_ONLY
    }

    /**
     * Attachments on a transient offscreen color-only FBO (Dual-Kawase bloom pyramid FBOs,
     * `dofFboA`, `dofFboB`, `ssaoFboA`, `ssaoFboB`, `ssrFbo`) that may be discarded once later
     * passes finish reading it.
     */
    fun transientColorAttachments(isEs3: Boolean): IntArray = if (isEs3) COLOR0_ONLY else EMPTY
}

/**
 * Pure-Kotlin SSAO tuning parameters derived from [SsaoQuality] for the ES 3.0 half-resolution
 * depth-only ambient occlusion pass.
 */
data class GlesSsaoParams(
    val enabled: Boolean,
    val sampleCount: Int,
    val radiusMeters: Float,
    val intensity: Float,
    val bias: Float,
)

/**
 * Dimensions of a single mip level in the Dual-Kawase bloom pyramid (`1/2`, `1/4`, `1/8`, `1/16`).
 */
data class GlesBloomMipLevel(
    val width: Int,
    val height: Int,
)

/**
 * Pure-Kotlin resolved uniform snapshot for [GlesPostBloomPass] and `POST_BLOOM` shader composite.
 * Exposed as `internal` so JVM unit tests can verify every [ResolvedCinematicGrade] field, SSAO,
 * SSR, adaptive exposure, and ES 2.0 / `fboBroken` / Battery Saver / `GL_RGBA8` SDR fallbacks
 * without an active EGL context.
 */
data class GlesPostProcessUniforms(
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
    val adaptiveExposureEv: Float = 0f,
    val ssaoActive: Boolean = false,
    val ssaoSampleCount: Int = 0,
    val ssaoRadius: Float = 0f,
    val ssaoIntensity: Float = 0f,
    val ssaoBias: Float = 0.025f,
    val ssrActive: Boolean = false,
    val ssrStrength: Float = 0f,
    val hdrInputActive: Boolean = true,
    val splitWipeEnabled: Boolean = false,
    val splitWipeRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
    val refToneMapperId: Int = GlesPostBloomPass.TONE_MAPPER_NEUTRAL,
    val refGradeExposureEv: Float = 0f,
    val refContrast: Float = 1f,
    val refSaturation: Float = 1f,
    val refTemperature: Float = 0f,
    val refTint: Float = 0f,
    val refShadowsBalance: FloatArray = floatArrayOf(1f, 1f, 1f, 0f),
    val refMidtonesBalance: FloatArray = floatArrayOf(1f, 1f, 1f, 0f),
    val refHighlightsBalance: FloatArray = floatArrayOf(1f, 1f, 1f, 0f),
    val refThreeWayRanges: FloatArray = floatArrayOf(0f, 0.33f, 0.66f, 1f),
    val refVignetteEnabled: Boolean = false,
    val refVignetteMidPoint: Float = 0.5f,
    val refVignetteRoundness: Float = 0.5f,
    val refVignetteFeather: Float = 0.5f,
    val refDofActive: Boolean = false,
    val refBloomLensFlare: Boolean = false,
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
            adaptiveExposureEv == other.adaptiveExposureEv &&
            ssaoActive == other.ssaoActive &&
            ssaoSampleCount == other.ssaoSampleCount &&
            ssaoRadius == other.ssaoRadius &&
            ssaoIntensity == other.ssaoIntensity &&
            ssaoBias == other.ssaoBias &&
            ssrActive == other.ssrActive &&
            ssrStrength == other.ssrStrength &&
            hdrInputActive == other.hdrInputActive &&
            splitWipeEnabled == other.splitWipeEnabled &&
            splitWipeRatio == other.splitWipeRatio &&
            refToneMapperId == other.refToneMapperId &&
            refGradeExposureEv == other.refGradeExposureEv &&
            refContrast == other.refContrast &&
            refSaturation == other.refSaturation &&
            refTemperature == other.refTemperature &&
            refTint == other.refTint &&
            refShadowsBalance.contentEquals(other.refShadowsBalance) &&
            refMidtonesBalance.contentEquals(other.refMidtonesBalance) &&
            refHighlightsBalance.contentEquals(other.refHighlightsBalance) &&
            refThreeWayRanges.contentEquals(other.refThreeWayRanges) &&
            refVignetteEnabled == other.refVignetteEnabled &&
            refVignetteMidPoint == other.refVignetteMidPoint &&
            refVignetteRoundness == other.refVignetteRoundness &&
            refVignetteFeather == other.refVignetteFeather &&
            refDofActive == other.refDofActive &&
            refBloomLensFlare == other.refBloomLensFlare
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
        result = 31 * result + adaptiveExposureEv.hashCode()
        result = 31 * result + ssaoActive.hashCode()
        result = 31 * result + ssaoSampleCount
        result = 31 * result + ssaoRadius.hashCode()
        result = 31 * result + ssaoIntensity.hashCode()
        result = 31 * result + ssaoBias.hashCode()
        result = 31 * result + ssrActive.hashCode()
        result = 31 * result + ssrStrength.hashCode()
        result = 31 * result + hdrInputActive.hashCode()
        result = 31 * result + splitWipeEnabled.hashCode()
        result = 31 * result + splitWipeRatio.hashCode()
        result = 31 * result + refToneMapperId
        result = 31 * result + refGradeExposureEv.hashCode()
        result = 31 * result + refContrast.hashCode()
        result = 31 * result + refSaturation.hashCode()
        result = 31 * result + refTemperature.hashCode()
        result = 31 * result + refTint.hashCode()
        result = 31 * result + refShadowsBalance.contentHashCode()
        result = 31 * result + refMidtonesBalance.contentHashCode()
        result = 31 * result + refHighlightsBalance.contentHashCode()
        result = 31 * result + refThreeWayRanges.contentHashCode()
        result = 31 * result + refVignetteEnabled.hashCode()
        result = 31 * result + refVignetteMidPoint.hashCode()
        result = 31 * result + refVignetteRoundness.hashCode()
        result = 31 * result + refVignetteFeather.hashCode()
        result = 31 * result + refDofActive.hashCode()
        result = 31 * result + refBloomLensFlare.hashCode()
        return result
    }
}

/**
 * Pure-Kotlin FBO allocation plan for [GlesPostBloomPass] so JVM unit tests can verify that
 * Battery Saver, Picture-in-Picture, and scaled-scene-only modes allocate only `sceneFbo` without
 * creating unused bloom, DoF, SSAO, or SSR FBOs, and that ES 2.0 / broken-FBO fallbacks allocate nothing.
 */
data class GlesOffscreenAllocationPlan(
    val allocateSceneFbo: Boolean,
    val allocateBloomFbos: Boolean,
    val allocateDofFbos: Boolean,
    val allocateDepthTexture: Boolean,
    val sceneWidth: Int,
    val sceneHeight: Int,
    val preferHdrColorTarget: Boolean = true,
    val allocateWaterRefractionFbo: Boolean = false,
    val allocateSsaoFbos: Boolean = false,
    val allocateSsrFbo: Boolean = false,
    val allocateMaterialMask: Boolean = false,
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
data class GlesSceneColorSpaceMode(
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
class GlesPostBloomPass(
    private val isEs3: Boolean,
    private val glBindFramebuffer: (target: Int, framebuffer: Int) -> Unit = GLES20::glBindFramebuffer,
    private val glViewport: (x: Int, y: Int, width: Int, height: Int) -> Unit = GLES20::glViewport,
    private val glActiveTexture: (texture: Int) -> Unit = GLES20::glActiveTexture,
    private val glBindTexture: (target: Int, texture: Int) -> Unit = GLES20::glBindTexture,
    private val glUniform1i: (location: Int, x: Int) -> Unit = GLES20::glUniform1i,
    private val glUniform1f: (location: Int, x: Float) -> Unit = GLES20::glUniform1f,
    private val glDrawArrays: (mode: Int, first: Int, count: Int) -> Unit = GLES20::glDrawArrays,
    private val glEnable: (cap: Int) -> Unit = GLES20::glEnable,
    private val glDisable: (cap: Int) -> Unit = GLES20::glDisable,
    private val glDepthMask: (flag: Boolean) -> Unit = GLES20::glDepthMask,
    private val glUniform2f: (location: Int, x: Float, y: Float) -> Unit = GLES20::glUniform2f,
    private val glUniform4f: (location: Int, x: Float, y: Float, z: Float, w: Float) -> Unit = GLES20::glUniform4f,
    private val glUniform4fv: (location: Int, count: Int, v: FloatArray, offset: Int) -> Unit = GLES20::glUniform4fv,
) {
    private var quadVbo = 0
    private var sceneFbo = 0
    private var sceneColorTex = 0
    private var sceneMaterialTex = 0
    private var sceneDepthRb = 0
    private var sceneDepthTex = 0
    private val drawBuffersColor0Only: IntArray = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)
    private val drawBuffersColor0And1: IntArray =
        intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1)
    private val materialMaskClearValue: FloatArray = floatArrayOf(1f, 0f, 0f, 0f)
    private var bloomFbos: IntArray = IntArray(0)
    private var bloomTextures: IntArray = IntArray(0)
    private var bloomWidths: IntArray = IntArray(0)
    private var bloomHeights: IntArray = IntArray(0)
    private var bloomLevelCount: Int = 0
    private var dofFboA = 0
    private var dofTexA = 0
    private var dofFboB = 0
    private var dofTexB = 0
    private var ssaoFboA = 0
    private var ssaoTexA = 0
    private var ssaoFboB = 0
    private var ssaoTexB = 0
    private var ssaoFboUnsupported = false
    private var ssrFbo = 0
    private var ssrTex = 0
    private var ssrBytesPerPixel = 0
    private var ssrFboUnsupported = false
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
    private var materialMaskAllocated = false
    private var activeOffscreen = false
    private var allocatedHdrRequested = false
    private var activeColorTarget: GlesColorTargetSpec =
        if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
    private var activeMaterialMaskTarget: GlesColorTargetSpec = GlesOffscreenFormatPolicy.SPEC_RG8
    private var activeSsrTarget: GlesColorTargetSpec = GlesOffscreenFormatPolicy.SPEC_RGBA8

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
    val isDepthTexUnsupported: Boolean get() = depthTexUnsupported
    val isBloomFbosAllocated: Boolean get() = bloomFbosAllocated
    val bloomPyramidLevelCount: Int get() = bloomLevelCount
    val hasAllocatedTargets: Boolean
        get() = sceneFbo != 0 ||
            bloomFbosAllocated ||
            dofFboA != 0 ||
            dofFboB != 0 ||
            ssaoFboA != 0 ||
            ssaoFboB != 0 ||
            ssrFbo != 0 ||
            refractFboAllocated
    val isHdrColorTargetActive: Boolean get() = activeColorTarget.isHdrFloat
    val isHdrSsrTargetActive: Boolean get() = activeSsrTarget.isHdrFloat
    val isSceneDepthTexAllocated: Boolean get() = depthTexAllocated && sceneDepthTex != 0
    val isMaterialMaskReady: Boolean get() = isEs3 && materialMaskAllocated && sceneMaterialTex != 0
    val isMaterialMaskActive: Boolean get() = activeOffscreen && isMaterialMaskReady
    val isDepthTexReady: Boolean get() = isSceneDepthTexAllocated && dofFboA != 0 && dofFboB != 0
    val isSsaoReady: Boolean get() = isSceneDepthTexAllocated && ssaoFboA != 0 && ssaoFboB != 0 && ssaoTexA != 0 && ssaoTexB != 0
    val isSsrReady: Boolean get() = isSceneDepthTexAllocated && isMaterialMaskReady && ssrFbo != 0 && ssrTex != 0
    val isWaterRefractionReady: Boolean get() = activeOffscreen && refractFboAllocated && refractFbo != 0 && refractColorTex != 0
    val waterRefractionColorTexId: Int get() = if (isWaterRefractionReady) refractColorTex else 0
    val waterRefractionDepthTexId: Int
        get() = if (isWaterRefractionReady && sceneDepthTex != 0 && refractDepthTex != 0) refractDepthTex else 0

    /** Exact GPU bytes currently allocated for scene, depth, bloom pyramid, DoF, SSAO, SSR, and refraction targets. */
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
                ssaoTargetCount = (if (ssaoTexA != 0) 1 else 0) + (if (ssaoTexB != 0) 1 else 0),
                hasSsrTarget = ssrTex != 0,
                ssrBytesPerPixel = ssrBytesPerPixel,
                hasMaterialMask = sceneMaterialTex != 0,
                materialMaskBytesPerPixel = if (sceneMaterialTex != 0) activeMaterialMaskTarget.bytesPerPixel else 0,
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
        wantSsao: Boolean = false,
        wantSsr: Boolean = false,
        wantParticleDepthSnapshot: Boolean = false,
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
                wantSsao = wantSsao && !ssaoFboUnsupported,
                wantSsr = wantSsr && !ssrFboUnsupported,
                wantParticleDepthSnapshot = wantParticleDepthSnapshot && !refractFboUnsupported,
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
                materialMaskAllocated = materialMaskAllocated,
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
                    wantSsaoFbos = plan.allocateSsaoFbos,
                    wantSsrFbo = plan.allocateSsrFbo,
                    wantMaterialMask = plan.allocateMaterialMask,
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
            if (plan.allocateSsaoFbos && depthTexAllocated && (ssaoFboA == 0 || ssaoFboB == 0)) {
                if (!allocateSsaoFbos(halfW, halfH)) {
                    destroySsaoFbos()
                    ssaoFboUnsupported = true
                }
            } else if (!plan.allocateSsaoFbos && (ssaoFboA != 0 || ssaoFboB != 0)) {
                destroySsaoFbos()
            }
            if (plan.allocateSsrFbo && depthTexAllocated && materialMaskAllocated && ssrFbo == 0) {
                if (!allocateSsrFbo(halfW, halfH)) {
                    destroySsrFbo()
                    ssrFboUnsupported = true
                }
            } else if (!plan.allocateSsrFbo && ssrFbo != 0) {
                destroySsrFbo()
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
        if (isEs3 && materialMaskAllocated) {
            GLES30.glDrawBuffers(1, drawBuffersColor0Only, 0)
        }
        activeOffscreen = true
        return true
    }

    /**
     * Enables MRT writes to both `GL_COLOR_ATTACHMENT0` (scene color) and `GL_COLOR_ATTACHMENT1`
     * (material mask `(roughness, metallic)`) and clears `GL_COLOR_ATTACHMENT1` to `(1, 0, 0, 0)`
     * before opaque scene passes when ES 3.0 SSR material mask is active.
     */
    fun beginOpaqueMaterialMaskPass() {
        if (!isEs3 || !activeOffscreen || !isMaterialMaskReady) return
        GLES30.glDrawBuffers(2, drawBuffersColor0And1, 0)
        GLES30.glClearBufferfv(GLES30.GL_COLOR, 1, materialMaskClearValue, 0)
    }

    /**
     * Switches `sceneFbo` draw buffers back to `GL_COLOR_ATTACHMENT0` before transparent, water,
     * particle, and overlay passes so blended geometry preserves the opaque material mask.
     */
    fun endOpaqueMaterialMaskPass() {
        if (!isEs3 || !activeOffscreen || !isMaterialMaskReady) return
        GLES30.glDrawBuffers(1, drawBuffersColor0Only, 0)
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
     * Snapshot only the opaque scene depth from `sceneFbo` into the half-resolution `refractFbo`
     * via `GLES30.glBlitFramebuffer`, then rebind `sceneFbo` and restore the active scene viewport.
     * Used by ES 3.0 soft particles when water did not already capture a depth snapshot on the frame.
     */
    fun captureSceneDepthSnapshot(
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreWidth: Int,
        restoreHeight: Int,
    ): Boolean {
        if (!isEs3 || !isWaterRefractionReady || sceneFbo == 0 || sceneDepthTex == 0 || refractDepthTex == 0 || fboWidth <= 0 || fboHeight <= 0) {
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
            GLES20.GL_DEPTH_BUFFER_BIT,
            GLES20.GL_NEAREST,
        )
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
            GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(
                isEs3 = isEs3,
                materialMaskActive = isMaterialMaskReady,
            ),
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
        ssaoQuality: SsaoQuality = SsaoQuality.OFF,
        ssrEnabled: Boolean = false,
        adaptiveExposureEnabled: Boolean = false,
        adaptiveExposureEv: Float = 0f,
        fovDegrees: Float = 60f,
        aspect: Float = viewportWidth.coerceAtLeast(1).toFloat() / viewportHeight.coerceAtLeast(1).toFloat(),
        counters: GlesFrameCounters? = null,
        referenceGrade: ResolvedCinematicGrade? = null,
        splitWipeEnabled: Boolean = false,
        splitWipeRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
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
                ssaoQuality = ssaoQuality,
                ssaoTargetsAvailable = isSsaoReady,
                ssrEnabled = ssrEnabled,
                ssrTargetsAvailable = isSsrReady,
                adaptiveExposureEnabled = adaptiveExposureEnabled,
                adaptiveExposureEv = adaptiveExposureEv,
                referenceGrade = referenceGrade,
                splitWipeEnabled = splitWipeEnabled,
                splitWipeRatio = splitWipeRatio,
            )
        val halfW = (fboWidth / 2).coerceAtLeast(1)
        val halfH = (fboHeight / 2).coerceAtLeast(1)

        glDisable(GLES20.GL_DEPTH_TEST)
        glDepthMask(false)
        glDisable(GLES20.GL_BLEND)
        glDisable(GLES20.GL_CULL_FACE)
        program.use()

        val uScene = program.uniform("uSceneTex")
        val uBloom = program.uniform("uBloomTex")
        val uDepth = program.uniform("uDepthTex")
        val uDof = program.uniform("uDofTex")
        val uFlare = program.uniform("uFlareTex")
        val uSsao = program.uniform("uSsaoTex")
        val uSsr = program.uniform("uSsrTex")
        val uMaterialMask = program.uniform("uMaterialMaskTex")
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
        val runRefLensFlare = runBloom && uniforms.refBloomLensFlare
        val runDof = uniforms.dofActive || uniforms.refDofActive
        val runSsao = uniforms.ssaoActive && isSsaoReady
        val runSsr = uniforms.ssrActive && isSsrReady
        val depthSampled = runDof || runSsao || runSsr

        val clampedFov = fovDegrees.coerceIn(20f, 120f)
        val tanHalfFov = tan(Math.toRadians(clampedFov.toDouble() * 0.5)).toFloat()
        val safeAspect = aspect.coerceIn(0.25f, 4.0f)

        glUniform1f(uThresh, uniforms.bloomThreshold)
        glUniform1f(uStrength, appliedBloomStrength)
        glUniform1f(program.uniform("uBloomLensFlare"), if (runLensFlare) 1f else 0f)
        glUniform1f(program.uniform("uHdrInput"), if (uniforms.hdrInputActive) 1f else 0f)
        glUniform1f(uExp, uniforms.baseExposure)
        glUniform1i(program.uniform("uToneMapper"), uniforms.toneMapperId)
        glUniform1f(program.uniform("uGradeExposureEv"), uniforms.gradeExposureEv)
        glUniform1f(program.uniform("uAdaptiveExposureEv"), uniforms.adaptiveExposureEv)
        glUniform1f(program.uniform("uContrast"), uniforms.contrast)
        glUniform1f(program.uniform("uSaturation"), uniforms.saturation)
        glUniform2f(program.uniform("uWhiteBalance"), uniforms.temperature, uniforms.tint)
        glUniform4fv(program.uniform("uShadowsBalance"), 1, uniforms.shadowsBalance, 0)
        glUniform4fv(program.uniform("uMidtonesBalance"), 1, uniforms.midtonesBalance, 0)
        glUniform4fv(program.uniform("uHighlightsBalance"), 1, uniforms.highlightsBalance, 0)
        glUniform4fv(program.uniform("uThreeWayRanges"), 1, uniforms.threeWayRanges, 0)
        glUniform4f(
            program.uniform("uVignetteParams"),
            uniforms.vignetteMidPoint,
            uniforms.vignetteRoundness,
            uniforms.vignetteFeather,
            if (uniforms.vignetteEnabled) 1f else 0f,
        )
        glUniform1f(program.uniform("uDofEnabled"), if (uniforms.dofActive) 1f else 0f)
        glUniform1f(program.uniform("uDofFocusDistance"), uniforms.dofFocusDistanceMeters)
        glUniform1f(program.uniform("uDofCocScale"), uniforms.dofCocScale)
        glUniform2f(program.uniform("uCameraNearFar"), uniforms.cameraNear, uniforms.cameraFar)
        glUniform2f(program.uniform("uProjScale"), tanHalfFov * safeAspect, tanHalfFov)
        glUniform1f(program.uniform("uSsaoEnabled"), if (runSsao) 1f else 0f)
        glUniform4f(
            program.uniform("uSsaoParams"),
            uniforms.ssaoSampleCount.toFloat(),
            uniforms.ssaoRadius,
            uniforms.ssaoIntensity,
            uniforms.ssaoBias,
        )
        glUniform1f(program.uniform("uSsrEnabled"), if (runSsr) 1f else 0f)
        glUniform1f(program.uniform("uSsrStrength"), if (runSsr) uniforms.ssrStrength else 0f)
        glUniform1f(program.uniform("uSsrHdrTarget"), if (activeSsrTarget.isHdrFloat) 1f else 0f)
        glUniform4f(
            program.uniform("uSplitWipeParams"),
            if (uniforms.splitWipeEnabled) 1f else 0f,
            uniforms.splitWipeRatio,
            if (uniforms.refDofActive) 1f else 0f,
            if (runRefLensFlare) 1f else 0f,
        )
        glUniform1i(program.uniform("uRefToneMapper"), uniforms.refToneMapperId)
        glUniform1f(program.uniform("uRefGradeExposureEv"), uniforms.refGradeExposureEv)
        glUniform1f(program.uniform("uRefContrast"), uniforms.refContrast)
        glUniform1f(program.uniform("uRefSaturation"), uniforms.refSaturation)
        glUniform2f(program.uniform("uRefWhiteBalance"), uniforms.refTemperature, uniforms.refTint)
        glUniform4fv(program.uniform("uRefShadowsBalance"), 1, uniforms.refShadowsBalance, 0)
        glUniform4fv(program.uniform("uRefMidtonesBalance"), 1, uniforms.refMidtonesBalance, 0)
        glUniform4fv(program.uniform("uRefHighlightsBalance"), 1, uniforms.refHighlightsBalance, 0)
        glUniform4fv(program.uniform("uRefThreeWayRanges"), 1, uniforms.refThreeWayRanges, 0)
        glUniform4f(
            program.uniform("uRefVignetteParams"),
            uniforms.refVignetteMidPoint,
            uniforms.refVignetteRoundness,
            uniforms.refVignetteFeather,
            if (uniforms.refVignetteEnabled) 1f else 0f,
        )

        // Discard sceneFbo depth before switching framebuffers when no depth-driven pass will sample sceneDepthTex.
        invalidateFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
                isEs3 = isEs3,
                dofActive = runDof,
                ssaoActive = runSsao,
                ssrActive = runSsr,
            ),
        )
        val transientColor = GlesFramebufferInvalidationPolicy.transientColorAttachments(isEs3)

        // Redirect secondary post samplers to GL_TEXTURE0 before intermediate passes so no pass
        // creates a framebuffer feedback loop with stale bindings from a previous frame.
        glUniform1i(uDof, 0)
        glUniform1i(uFlare, 0)
        glUniform1i(uSsao, 0)
        glUniform1i(uSsr, 0)
        glUniform1i(uMaterialMask, 0)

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
                    val keepForFlare = (runLensFlare || runRefLensFlare) && i == bloomLevelCount - 1
                    if (isEs3 && !keepForFlare) {
                        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[i])
                        invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                    }
                }
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }

        if (depthSampled) {
            glActiveTexture(GLES20.GL_TEXTURE2)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneDepthTex)
            glUniform1i(uDepth, 2)
        }

        if (runSsao) {
            // Pass 6: Half-resolution depth-only SSAO occlusion (sceneDepthTex -> ssaoFboA)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboA)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 1f / fboWidth.coerceAtLeast(1), 1f / fboHeight.coerceAtLeast(1))
            glUniform1i(uMode, 6)
            drawQuad(program)
            counters?.recordQuad()

            // Pass 7a: Horizontal depth-aware separable bilateral blur (ssaoTexA -> ssaoFboB)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboB)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, ssaoTexA)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 1f / halfW, 0f)
            glUniform1i(uMode, 7)
            drawQuad(program)
            counters?.recordQuad()

            // Pass 7b: Vertical depth-aware separable bilateral blur (ssaoTexB -> ssaoFboA)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboA)
            invalidateFramebuffer(GLES20.GL_FRAMEBUFFER, transientColor)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, ssaoTexB)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 0f, 1f / halfH)
            glUniform1i(uMode, 7)
            drawQuad(program)
            counters?.recordQuad()

            if (isEs3) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, ssaoFboB)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
        }

        if (runSsr) {
            // Pass 8: Half-resolution ES 3.0 screen-space reflections (sceneColorTex + sceneMaterialTex + sceneDepthTex -> ssrFbo)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssrFbo)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            glActiveTexture(GLES20.GL_TEXTURE1)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneMaterialTex)
            glUniform1i(uMaterialMask, 1)
            GLES20.glUniform2f(uTexel, 1f / fboWidth.coerceAtLeast(1), 1f / fboHeight.coerceAtLeast(1))
            glUniform1i(uMode, 8)
            drawQuad(program)
            counters?.recordQuad()

            if (isEs3 && sceneFbo != 0 && isMaterialMaskReady) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
                invalidateFramebuffer(
                    GLES30.GL_READ_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.scenePostSsrAttachments(
                        isEs3 = isEs3,
                        materialMaskActive = true,
                    ),
                )
            }
        }

        if (runDof) {
            // Pass 3: Horizontal depth-aware separable DoF bokeh blur (sceneColorTex + SSAO + SSR -> dofFboA)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboA)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            glActiveTexture(GLES20.GL_TEXTURE5)
            glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsao) ssaoTexA else sceneColorTex)
            glUniform1i(uSsao, 5)
            glActiveTexture(GLES20.GL_TEXTURE6)
            glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsr) ssrTex else sceneColorTex)
            glUniform1i(uSsr, 6)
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

        // Pass 2: Final composite + SSAO + SSR + DoF + bloom/flare + cinematic grading + vignette onto default framebuffer (0)
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        glViewport(0, 0, dstW, dstH)
        glActiveTexture(GLES20.GL_TEXTURE0)
        glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
        glUniform1i(uScene, 0)
        glActiveTexture(GLES20.GL_TEXTURE1)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runBloom) bloomTextures[0] else sceneColorTex)
        glUniform1i(uBloom, 1)
        glActiveTexture(GLES20.GL_TEXTURE2)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (depthSampled) sceneDepthTex else sceneColorTex)
        glUniform1i(uDepth, 2)
        glActiveTexture(GLES20.GL_TEXTURE3)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runDof) dofTexB else sceneColorTex)
        glUniform1i(uDof, 3)
        glActiveTexture(GLES20.GL_TEXTURE4)
        glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (runLensFlare || runRefLensFlare) bloomTextures[bloomLevelCount - 1] else sceneColorTex,
        )
        glUniform1i(uFlare, 4)
        glActiveTexture(GLES20.GL_TEXTURE5)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsao) ssaoTexA else sceneColorTex)
        glUniform1i(uSsao, 5)
        glActiveTexture(GLES20.GL_TEXTURE6)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsr) ssrTex else sceneColorTex)
        glUniform1i(uSsr, 6)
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
                if ((runLensFlare || runRefLensFlare) && bloomLevelCount > 1) {
                    GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[bloomLevelCount - 1])
                    invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                }
            }
            if (runSsao) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, ssaoFboA)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (runSsr) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, ssrFbo)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (runDof) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, dofFboB)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (sceneFbo != 0) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
                invalidateFramebuffer(
                    GLES30.GL_READ_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
                        isEs3 = isEs3,
                        dofActive = runDof,
                        ssaoActive = runSsao,
                        ssrActive = runSsr,
                    ),
                )
            }
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 0)
        }

        // Unbind post-process texture units before returning so FBO attachments do not leak across frames.
        glActiveTexture(GLES20.GL_TEXTURE6)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE5)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE4)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE3)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE2)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE1)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE0)
        glEnable(GLES20.GL_CULL_FACE)
        glDepthMask(true)
        glEnable(GLES20.GL_DEPTH_TEST)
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
        wantSsaoFbos: Boolean = false,
        wantSsrFbo: Boolean = false,
        wantMaterialMask: Boolean = false,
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

        if (wantMaterialMask && isEs3 && depthTexAllocated) {
            var chosenMaskSpec: GlesColorTargetSpec? = null
            for (spec in GlesOffscreenFormatPolicy.materialMaskTargetCandidates(isEs3)) {
                val candidateTex = createColorTexture(width, height, spec, filter = GLES20.GL_NEAREST)
                if (candidateTex == 0) continue
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES30.GL_COLOR_ATTACHMENT1,
                    GLES20.GL_TEXTURE_2D,
                    candidateTex,
                    0,
                )
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    sceneMaterialTex = candidateTex
                    chosenMaskSpec = spec
                    materialMaskAllocated = true
                    break
                }
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES30.GL_COLOR_ATTACHMENT1,
                    GLES20.GL_TEXTURE_2D,
                    0,
                    0,
                )
                GLES20.glDeleteTextures(1, intArrayOf(candidateTex), 0)
            }
            if (chosenMaskSpec != null) {
                activeMaterialMaskTarget = chosenMaskSpec
            } else {
                materialMaskAllocated = false
                ssrFboUnsupported = true
            }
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

        if (wantSsaoFbos && depthTexAllocated) {
            if (!allocateSsaoFbos(halfW, halfH)) {
                destroySsaoFbos()
                ssaoFboUnsupported = true
            }
        }

        if (wantSsrFbo && depthTexAllocated && materialMaskAllocated) {
            if (!allocateSsrFbo(halfW, halfH)) {
                destroySsrFbo()
                ssrFboUnsupported = true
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
        filter: Int = GLES20.GL_LINEAR,
    ): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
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

    private fun allocateSsaoFbos(
        halfW: Int,
        halfH: Int,
    ): Boolean {
        destroySsaoFbos()
        val fbos = IntArray(2)
        GLES20.glGenFramebuffers(2, fbos, 0)
        ssaoFboA = fbos[0]
        ssaoFboB = fbos[1]
        val ssaoSpec = GlesOffscreenFormatPolicy.SPEC_RGBA8
        ssaoTexA = createColorTexture(halfW, halfH, ssaoSpec)
        ssaoTexB = createColorTexture(halfW, halfH, ssaoSpec)
        if (ssaoFboA == 0 || ssaoFboB == 0 || ssaoTexA == 0 || ssaoTexB == 0) {
            destroySsaoFbos()
            return false
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboA)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            ssaoTexA,
            0,
        )
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            destroySsaoFbos()
            return false
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboB)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            ssaoTexB,
            0,
        )
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            destroySsaoFbos()
            return false
        }
        return true
    }

    private fun destroySsaoFbos() {
        val fbos = intArrayOf(ssaoFboA, ssaoFboB).filter { it != 0 }.toIntArray()
        if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
        val texs = intArrayOf(ssaoTexA, ssaoTexB).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        ssaoFboA = 0
        ssaoFboB = 0
        ssaoTexA = 0
        ssaoTexB = 0
    }

    private fun allocateSsrFbo(
        halfW: Int,
        halfH: Int,
    ): Boolean {
        destroySsrFbo()
        val fbos = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        ssrFbo = fbos[0]
        if (ssrFbo == 0) return false

        // SSR stores (reflectedRgb, confidenceAlpha), so always use an RGBA format
        // even when sceneFbo uses 3-channel R11F_G11F_B10F.
        val candidates = GlesOffscreenFormatPolicy.ssrTargetCandidates(isEs3, activeColorTarget)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssrFbo)
        for (spec in candidates) {
            val tex = createColorTexture(halfW, halfH, spec)
            if (tex == 0) continue
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                tex,
                0,
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                ssrTex = tex
                ssrBytesPerPixel = spec.bytesPerPixel
                activeSsrTarget = spec
                return true
            }
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                0,
                0,
            )
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroySsrFbo()
        return false
    }

    private fun destroySsrFbo() {
        if (ssrFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(ssrFbo), 0)
        if (ssrTex != 0) GLES20.glDeleteTextures(1, intArrayOf(ssrTex), 0)
        ssrFbo = 0
        ssrTex = 0
        ssrBytesPerPixel = 0
        activeSsrTarget = GlesOffscreenFormatPolicy.SPEC_RGBA8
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
     * Release all offscreen scene, bloom, DoF, SSAO, SSR, and water refraction framebuffers and
     * textures to reclaim VRAM while keeping [quadVbo] alive for lazy reallocation on the next
     * offscreen [beginScenePass].
     * Must be called while the EGL context is current.
     */
    fun releaseTargets() {
        destroyFbos()
    }

    private fun destroyFbos() {
        destroyBloomFbos()
        destroyDofFbos()
        destroySsaoFbos()
        destroySsrFbo()
        destroyRefractionFbo()
        if (sceneFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(sceneFbo), 0)
        val texs = intArrayOf(sceneColorTex, sceneMaterialTex, sceneDepthTex).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        if (sceneDepthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(sceneDepthRb), 0)
        sceneFbo = 0
        sceneColorTex = 0
        sceneMaterialTex = 0
        sceneDepthTex = 0
        sceneDepthRb = 0
        sceneDepthBytesPerPixel = 0
        lastDepthTexBytesPerPixel = 0
        depthTexAllocated = false
        materialMaskAllocated = false
        allocatedHdrRequested = false
        activeOffscreen = false
        clearLastCompositeTelemetry()
        activeColorTarget =
            if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
        activeMaterialMaskTarget = GlesOffscreenFormatPolicy.SPEC_RG8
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
            ssaoTargetCount: Int = 0,
            hasSsrTarget: Boolean = false,
            ssrBytesPerPixel: Int = 0,
            hasMaterialMask: Boolean = false,
            materialMaskBytesPerPixel: Int = 0,
        ): Long {
            var total = 0L
            if (fboWidth > 0 && fboHeight > 0) {
                val fullPixels = fboWidth.toLong() * fboHeight.toLong()
                if (hasSceneColor && colorBytesPerPixel > 0) {
                    total += fullPixels * colorBytesPerPixel.toLong()
                }
                if (hasMaterialMask && materialMaskBytesPerPixel > 0) {
                    total += fullPixels * materialMaskBytesPerPixel.toLong()
                }
                if (hasSceneDepth && sceneDepthBytesPerPixel > 0) {
                    total += fullPixels * sceneDepthBytesPerPixel.toLong()
                }
                val halfPixels = (fboWidth / 2).coerceAtLeast(1).toLong() * (fboHeight / 2).coerceAtLeast(1).toLong()
                val halfColorTargets = bloomTargetCount.coerceAtLeast(0) + dofTargetCount.coerceAtLeast(0)
                if (halfColorTargets > 0 && colorBytesPerPixel > 0) {
                    total += halfPixels * colorBytesPerPixel.toLong() * halfColorTargets.toLong()
                }
                val safeSsaoTargets = ssaoTargetCount.coerceAtLeast(0)
                if (safeSsaoTargets > 0) {
                    total += halfPixels * GlesOffscreenFormatPolicy.SPEC_RGBA8.bytesPerPixel.toLong() * safeSsaoTargets.toLong()
                }
                if (hasSsrTarget && ssrBytesPerPixel > 0) {
                    total += halfPixels * ssrBytesPerPixel.toLong()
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
            materialMaskAllocated: Boolean = false,
        ): Boolean = !hasSceneFbo ||
            plan.sceneWidth != allocatedWidth ||
            plan.sceneHeight != allocatedHeight ||
            plan.preferHdrColorTarget != allocatedHdrRequested ||
            (plan.allocateDepthTexture != depthTexAllocated) ||
            (plan.allocateMaterialMask != materialMaskAllocated)

        const val DEFAULT_SSR_STRENGTH: Float = 0.36f

        fun resolveSsaoParams(quality: SsaoQuality): GlesSsaoParams = when (quality) {
            SsaoQuality.OFF -> GlesSsaoParams(
                enabled = false,
                sampleCount = 0,
                radiusMeters = 0f,
                intensity = 0f,
                bias = 0.025f,
            )

            SsaoQuality.LOW -> GlesSsaoParams(
                enabled = true,
                sampleCount = 4,
                radiusMeters = 0.45f,
                intensity = 0.45f,
                bias = 0.030f,
            )

            SsaoQuality.MEDIUM -> GlesSsaoParams(
                enabled = true,
                sampleCount = 8,
                radiusMeters = 0.65f,
                intensity = 0.65f,
                bias = 0.025f,
            )

            SsaoQuality.HIGH -> GlesSsaoParams(
                enabled = true,
                sampleCount = 12,
                radiusMeters = 0.85f,
                intensity = 0.80f,
                bias = 0.020f,
            )
        }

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
            wantSsao: Boolean = false,
            wantSsr: Boolean = false,
            wantParticleDepthSnapshot: Boolean = false,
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
                    allocateSsaoFbos = false,
                    allocateSsrFbo = false,
                    allocateMaterialMask = false,
                )
            }
            val needDofDepth = wantDofDepth && !depthTexUnsupported
            val needSsaoDepth = wantSsao && !depthTexUnsupported
            val needSsrDepth = wantSsr && !depthTexUnsupported
            val needRefractTarget = wantWaterRefraction || (wantParticleDepthSnapshot && !depthTexUnsupported)
            val needDepthTex = (wantDofDepth || wantSsao || wantSsr || needRefractTarget) && !depthTexUnsupported
            return GlesOffscreenAllocationPlan(
                allocateSceneFbo = true,
                allocateBloomFbos = wantBloom,
                allocateDofFbos = needDofDepth,
                allocateDepthTexture = needDepthTex,
                sceneWidth = sceneWidth,
                sceneHeight = sceneHeight,
                preferHdrColorTarget = preferHdrColorTarget || wantBloom || needDofDepth || needSsaoDepth || needSsrDepth,
                allocateWaterRefractionFbo = needRefractTarget,
                allocateSsaoFbos = needSsaoDepth,
                allocateSsrFbo = needSsrDepth,
                allocateMaterialMask = needSsrDepth,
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
            ssaoQuality: SsaoQuality = SsaoQuality.OFF,
            ssaoTargetsAvailable: Boolean = depthTexAvailable,
            ssrEnabled: Boolean = false,
            ssrTargetsAvailable: Boolean = depthTexAvailable,
            adaptiveExposureEnabled: Boolean = false,
            adaptiveExposureEv: Float = 0f,
            referenceGrade: ResolvedCinematicGrade? = null,
            splitWipeEnabled: Boolean = false,
            splitWipeRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
        ): GlesPostProcessUniforms {
            val effectiveRefGrade = referenceGrade ?: CinematicLook.resolve(CinematicLookSettings.DEFAULT)
            val clampedSplitRatio = CinematicLook.clampSplitRatio(splitWipeRatio)
            val ssaoSpec = resolveSsaoParams(ssaoQuality)
            val clampedAdaptiveEv = if (adaptiveExposureEv.isFinite()) {
                adaptiveExposureEv.coerceIn(AdaptiveExposure.ABSOLUTE_MIN_EV, AdaptiveExposure.ABSOLUTE_MAX_EV)
            } else {
                0f
            }
            val adaptiveRequested = adaptiveExposureEnabled || abs(clampedAdaptiveEv) > 1e-4f
            val toneMapperRequested =
                grade.toneMapper != ToneMapperCurve.NEUTRAL ||
                    (splitWipeEnabled && effectiveRefGrade.toneMapper != ToneMapperCurve.NEUTRAL)
            val ssaoRequested = ssaoSpec.enabled && ssaoTargetsAvailable
            val ssrRequested = ssrEnabled && ssrTargetsAvailable
            val offscreen =
                isEs3 && !fboBroken && !batterySaverEnabled &&
                    (
                        frame.bloomEnabled ||
                            grade.active ||
                            (splitWipeEnabled && effectiveRefGrade.active) ||
                            toneMapperRequested ||
                            adaptiveRequested ||
                            ssaoRequested ||
                            ssrRequested
                        )
            val bloomActive = offscreen && frame.bloomEnabled
            val splitWipeActive = offscreen && splitWipeEnabled
            val dofActive = offscreen && grade.dofEnabled && depthTexAvailable
            val refDofActive = splitWipeActive && effectiveRefGrade.dofEnabled && depthTexAvailable
            val vignetteActive = offscreen && grade.vignetteEnabled
            val refVignetteActive = splitWipeActive && effectiveRefGrade.vignetteEnabled
            val ssaoActive = offscreen && ssaoRequested
            val ssrActive = offscreen && ssrRequested
            val appliedAdaptiveEv = if (offscreen && adaptiveRequested) clampedAdaptiveEv else 0f
            val dofSourceGrade = if (dofActive || !refDofActive) grade else effectiveRefGrade
            val resolvedFocusDistanceMeters = if (dofActive || refDofActive) {
                CinematicLook.resolveLiveDofFocusDistanceMeters(dofSourceGrade, cameraTargetDistanceMeters)
            } else {
                grade.dofFocusDistanceMeters
            }
            val safeVignetteMidPoint =
                if (grade.vignetteMidPoint.isFinite()) grade.vignetteMidPoint.coerceIn(0f, 1f) else 0.5f
            val safeVignetteRoundness =
                if (grade.vignetteRoundness.isFinite()) grade.vignetteRoundness.coerceIn(0f, 1f) else 0.5f
            val safeVignetteFeather =
                if (grade.vignetteFeather.isFinite()) grade.vignetteFeather.coerceIn(0.05f, 1f) else 0.5f
            val safeRefVignetteMidPoint =
                if (effectiveRefGrade.vignetteMidPoint.isFinite()) effectiveRefGrade.vignetteMidPoint.coerceIn(0f, 1f) else 0.5f
            val safeRefVignetteRoundness =
                if (effectiveRefGrade.vignetteRoundness.isFinite()) effectiveRefGrade.vignetteRoundness.coerceIn(0f, 1f) else 0.5f
            val safeRefVignetteFeather =
                if (effectiveRefGrade.vignetteFeather.isFinite()) effectiveRefGrade.vignetteFeather.coerceIn(0.05f, 1f) else 0.5f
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
            val refThreeWay = CinematicLook.threeWayWeights(effectiveRefGrade)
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
                dofCocScale = dofSourceGrade.dofCocScale,
                cameraNear = cameraNear.coerceAtLeast(0.05f),
                cameraFar = cameraFar.coerceAtLeast(cameraNear + 1f),
                adaptiveExposureEv = appliedAdaptiveEv,
                ssaoActive = ssaoActive,
                ssaoSampleCount = if (ssaoActive) ssaoSpec.sampleCount else 0,
                ssaoRadius = if (ssaoActive) ssaoSpec.radiusMeters else 0f,
                ssaoIntensity = if (ssaoActive) ssaoSpec.intensity else 0f,
                ssaoBias = ssaoSpec.bias,
                ssrActive = ssrActive,
                ssrStrength = if (ssrActive) DEFAULT_SSR_STRENGTH else 0f,
                hdrInputActive = isHdrColorTargetActive,
                splitWipeEnabled = splitWipeActive,
                splitWipeRatio = clampedSplitRatio,
                refToneMapperId = toneMapperId(effectiveRefGrade.toneMapper),
                refGradeExposureEv = effectiveRefGrade.exposureEv,
                refContrast = effectiveRefGrade.contrast,
                refSaturation = effectiveRefGrade.saturation,
                refTemperature = effectiveRefGrade.temperature,
                refTint = effectiveRefGrade.tint,
                refShadowsBalance = refThreeWay.shadows,
                refMidtonesBalance = refThreeWay.midtones,
                refHighlightsBalance = refThreeWay.highlights,
                refThreeWayRanges = refThreeWay.ranges,
                refVignetteEnabled = refVignetteActive,
                refVignetteMidPoint = safeRefVignetteMidPoint,
                refVignetteRoundness = safeRefVignetteRoundness,
                refVignetteFeather = safeRefVignetteFeather,
                refDofActive = refDofActive,
                refBloomLensFlare = splitWipeActive && bloomActive && effectiveRefGrade.bloomLensFlare,
            )
        }
    }
}
