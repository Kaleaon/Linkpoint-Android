package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.viewer.world.SsaoQuality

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
        visionSphereActive: Boolean = false,
    ): IntArray = if (isEs3 && !(dofActive || ssaoActive || ssrActive || visionSphereActive)) DEPTH_ONLY else EMPTY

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
        visionSphereActive: Boolean = false,
    ): IntArray = when {
        !isEs3 -> EMPTY
        (dofActive || ssaoActive || ssrActive || visionSphereActive) && materialMaskActive -> COLOR0_COLOR1_AND_DEPTH
        dofActive || ssaoActive || ssrActive || visionSphereActive -> COLOR0_AND_DEPTH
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
    val visionSphereActive: Boolean = false,
    val visionSphereDistMin: Float = 0f,
    val visionSphereDistMax: Float = 10f,
    val visionSphereValueMin: Float = 0f,
    val visionSphereValueMax: Float = 1f,
    val visionSphereTintRed: Float = 0f,
    val visionSphereTintGreen: Float = 0f,
    val visionSphereTintBlue: Float = 0f,
    val visionSphereMode: Int = 0,
    val visionSphereOriginViewX: Float = 0f,
    val visionSphereOriginViewY: Float = 0f,
    val visionSphereOriginViewZ: Float = 0f,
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
            refBloomLensFlare == other.refBloomLensFlare &&
            visionSphereActive == other.visionSphereActive &&
            visionSphereDistMin == other.visionSphereDistMin &&
            visionSphereDistMax == other.visionSphereDistMax &&
            visionSphereValueMin == other.visionSphereValueMin &&
            visionSphereValueMax == other.visionSphereValueMax &&
            visionSphereTintRed == other.visionSphereTintRed &&
            visionSphereTintGreen == other.visionSphereTintGreen &&
            visionSphereTintBlue == other.visionSphereTintBlue &&
            visionSphereMode == other.visionSphereMode &&
            visionSphereOriginViewX == other.visionSphereOriginViewX &&
            visionSphereOriginViewY == other.visionSphereOriginViewY &&
            visionSphereOriginViewZ == other.visionSphereOriginViewZ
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
        result = 31 * result + visionSphereActive.hashCode()
        result = 31 * result + visionSphereDistMin.hashCode()
        result = 31 * result + visionSphereDistMax.hashCode()
        result = 31 * result + visionSphereValueMin.hashCode()
        result = 31 * result + visionSphereValueMax.hashCode()
        result = 31 * result + visionSphereTintRed.hashCode()
        result = 31 * result + visionSphereTintGreen.hashCode()
        result = 31 * result + visionSphereTintBlue.hashCode()
        result = 31 * result + visionSphereMode
        result = 31 * result + visionSphereOriginViewX.hashCode()
        result = 31 * result + visionSphereOriginViewY.hashCode()
        result = 31 * result + visionSphereOriginViewZ.hashCode()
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
