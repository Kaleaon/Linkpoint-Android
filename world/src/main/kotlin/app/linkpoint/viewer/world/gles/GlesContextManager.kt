package app.linkpoint.viewer.world.gles

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLES30
import android.view.Surface
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.TerrainPbrArrayFormatProfile
import app.linkpoint.viewer.world.shared.TextureColorSpace

/** Typed outcome of an EGL make-current or swap-buffers operation. */
enum class GlesEglStatus {
    OK,
    CONTEXT_LOST,
    SURFACE_ERROR,
    NOT_READY,
}

/** Pure-JVM helper classifying EGL call results and distinguishing `EGL_CONTEXT_LOST`. */
internal object GlesEglErrorPolicy {
    const val EGL_SUCCESS: Int = 0x3000
    const val EGL_CONTEXT_LOST: Int = 0x300E

    fun classify(succeeded: Boolean, eglError: Int): GlesEglStatus = when {
        succeeded -> GlesEglStatus.OK
        eglError == EGL_CONTEXT_LOST -> GlesEglStatus.CONTEXT_LOST
        else -> GlesEglStatus.SURFACE_ERROR
    }

    /**
     * Pure-JVM coordinator for attaching a window surface and propagating [GlesEglStatus],
     * detaching the newly created surface if `makeCurrentWindow` fails.
     */
    inline fun attachWindowSurface(
        ensureReady: () -> Boolean,
        detachCurrent: () -> Unit,
        createWindowSurface: () -> GlesEglStatus,
        makeCurrentWindow: () -> GlesEglStatus,
        onAttached: () -> Unit,
    ): GlesEglStatus {
        if (!ensureReady()) return GlesEglStatus.NOT_READY
        detachCurrent()
        val createStatus = createWindowSurface()
        if (createStatus != GlesEglStatus.OK) return createStatus
        val makeCurrentStatus = makeCurrentWindow()
        if (makeCurrentStatus != GlesEglStatus.OK) {
            detachCurrent()
            return makeCurrentStatus
        }
        onAttached()
        return GlesEglStatus.OK
    }

    /**
     * Pure-JVM coordinator for recovering from a transient window surface error
     * (`EGL_BAD_SURFACE` / `EGL_BAD_NATIVE_WINDOW`): resets pacing state, detaches the broken
     * window surface while preserving the EGL context on the 1x1 pbuffer, and attempts a single
     * immediate re-attachment when a valid [Surface] is available.
     *
     * If the surface is invalid or immediate re-attachment fails with a non-context-loss error,
     * the window surface stays detached so subsequent frames wait cleanly for `surfaceCreated` /
     * `surfaceChanged` without spinning in a tight retry loop.
     */
    inline fun recoverWindowSurface(
        destroyed: Boolean,
        hasValidSurface: Boolean,
        resetPacing: () -> Unit,
        detachWindowSurface: () -> Unit,
        attachWindowSurface: () -> GlesEglStatus,
        onRecovered: () -> Unit,
        onContextLost: () -> Unit,
        onAttachFailed: (GlesEglStatus) -> Unit = {},
    ): GlesEglStatus {
        if (destroyed) return GlesEglStatus.NOT_READY
        resetPacing()
        detachWindowSurface()
        if (!hasValidSurface) return GlesEglStatus.NOT_READY
        return when (val status = attachWindowSurface()) {
            GlesEglStatus.OK -> {
                onRecovered()
                GlesEglStatus.OK
            }

            GlesEglStatus.CONTEXT_LOST -> {
                onContextLost()
                GlesEglStatus.CONTEXT_LOST
            }

            GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> {
                onAttachFailed(status)
                status
            }
        }
    }
}

/**
 * Pure-JVM state machine tracking whether the EGL window surface is the active draw surface
 * and caching the last swap interval applied to it.
 *
 * Per Khronos EGL 1.4 section 3.9.3, `eglSwapInterval` affects only the current draw surface and
 * is a no-op returning `EGL_TRUE` when a pbuffer surface is bound.
 */
internal class GlesSwapIntervalState {
    var windowSurfaceCurrent: Boolean = false
        private set
    var appliedSwapInterval: Int = 0
        private set

    fun onMakeCurrentWindow(status: GlesEglStatus) {
        windowSurfaceCurrent = status == GlesEglStatus.OK
    }

    fun onMakeCurrentOffscreen() {
        windowSurfaceCurrent = false
    }

    fun onWindowSurfaceAttached() {
        appliedSwapInterval = 0
    }

    fun onWindowSurfaceDetached() {
        windowSurfaceCurrent = false
        appliedSwapInterval = 0
    }

    fun onDestroyed() {
        windowSurfaceCurrent = false
        appliedSwapInterval = 0
    }

    inline fun setSwapInterval(
        interval: Int,
        isInitialized: Boolean,
        hasWindowSurface: Boolean,
        applyEglSwapInterval: (Int) -> Boolean,
    ): Boolean {
        val clamped = interval.coerceAtLeast(1)
        if (!isInitialized || !hasWindowSurface || !windowSurfaceCurrent) return false
        if (appliedSwapInterval == clamped) return true
        val succeeded = applyEglSwapInterval(clamped)
        if (succeeded) {
            appliedSwapInterval = clamped
        }
        return succeeded
    }
}

/**
 * Pure-JVM helper for selecting the active OpenGL ES feature tier and reporting the
 * user-facing engine badge label.
 */
object GlesVersionPolicy {
    const val EGL_OPENGL_ES3_BIT_KHR: Int = 0x0040
    const val EXT_ELEMENT_INDEX_UINT: String = "GL_OES_element_index_uint"

    fun engineLabel(majorVersion: Int): String = when {
        majorVersion >= 3 -> "GLES 3.0"
        else -> "GLES 2.0"
    }

    fun supportsGpuSkinning(majorVersion: Int, maxVertexUniformVectors: Int): Boolean = majorVersion >= 3 && maxVertexUniformVectors >= 256

    fun hasExtension(extensions: String?, extensionName: String): Boolean {
        if (extensions.isNullOrEmpty() || extensionName.isEmpty()) return false
        return extensions
            .split(' ', '\t', '\n', '\r')
            .any { it == extensionName }
    }

    fun supportsUintIndices(majorVersion: Int, extensions: String?): Boolean = majorVersion >= 3 || hasExtension(extensions, EXT_ELEMENT_INDEX_UINT)

    fun resolveMajorVersion(requestedMajorVersion: Int, glVersionString: String?): Int = if (requestedMajorVersion >= 3 && glVersionString?.contains("ES 3", ignoreCase = true) != true) {
        2
    } else {
        requestedMajorVersion
    }

    inline fun queryExtensions(
        majorVersion: Int,
        queryIndexedCount: () -> Int,
        queryIndexedExtension: (Int) -> String?,
        queryLegacyExtensions: () -> String?,
    ): String? = if (majorVersion >= 3) {
        val count = queryIndexedCount().coerceAtLeast(0)
        (0 until count)
            .mapNotNull { queryIndexedExtension(it)?.trim()?.ifEmpty { null } }
            .joinToString(" ")
            .ifEmpty { null }
    } else {
        queryLegacyExtensions()
    }
}

/**
 * Pure-JVM policy for probing `GL_EXT_texture_filter_anisotropic` and clamping requested
 * anisotropy levels to the device's reported `GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT` ceiling.
 */
internal object GlesAnisotropyPolicy {
    const val EXT_TEXTURE_FILTER_ANISOTROPIC: String = "GL_EXT_texture_filter_anisotropic"
    const val GL_TEXTURE_MAX_ANISOTROPY_EXT: Int = 0x84FE
    const val GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT: Int = 0x84FF
    const val DEFAULT_MAX_ANISOTROPY: Float = 1.0f

    fun supportsAnisotropy(extensions: String?): Boolean = extensions
        ?.split(' ', '\t', '\n', '\r')
        ?.any { it == EXT_TEXTURE_FILTER_ANISOTROPIC } == true

    fun resolveHardwareMaxAnisotropy(
        extensions: String?,
        queryMaxAnisotropy: () -> Float,
    ): Float {
        if (!supportsAnisotropy(extensions)) return DEFAULT_MAX_ANISOTROPY
        val queried = queryMaxAnisotropy()
        if (!queried.isFinite() || queried <= DEFAULT_MAX_ANISOTROPY) return DEFAULT_MAX_ANISOTROPY
        return queried
    }

    /**
     * Clamp [requestedLevel] (e.g. `GraphicsPreset.anisotropyLevel` in `0f..8f`) to a valid
     * `GL_TEXTURE_MAX_ANISOTROPY_EXT` value in `[1.0f, maxHardwareAnisotropy]`.
     */
    fun clampAnisotropy(
        requestedLevel: Float,
        maxHardwareAnisotropy: Float,
    ): Float {
        val hwMax = if (maxHardwareAnisotropy.isFinite() && maxHardwareAnisotropy >= DEFAULT_MAX_ANISOTROPY) {
            maxHardwareAnisotropy
        } else {
            DEFAULT_MAX_ANISOTROPY
        }
        if (!requestedLevel.isFinite() || requestedLevel <= DEFAULT_MAX_ANISOTROPY) {
            return DEFAULT_MAX_ANISOTROPY
        }
        return requestedLevel.coerceIn(DEFAULT_MAX_ANISOTROPY, hwMax)
    }
}

/**
 * Pure-JVM policy for probing OpenGL ES hardware compressed texture support and mapping
 * [TexturePixelFormat] values to their OpenGL ES linear or hardware sRGB internal format enums.
 *
 * Priority order matches Filament (`GpuTextures.selectCompressionProfile`):
 * 1. `GL_KHR_texture_compression_astc_ldr` (`GL_COMPRESSED_RGBA_ASTC_4x4_KHR`, 1.0 B/px) for
 *    high-detail avatars, HUDs, and linear/PBR data maps, paired with `ASTC_6X6` (0.44 B/px) for
 *    standard world diffuse textures and `ASTC_8X8` (0.25 B/px) for distant or pressured world
 *    diffuse textures when supported by the driver.
 * 2. OpenGL ES 3.0 mandatory `ETC2_RGB8` (0.5 B/px) + `ETC2_EAC_RGBA8` (1.0 B/px)
 * 3. `TextureCompressionProfile.UNCOMPRESSED` (`RGBA8`) fallback on legacy ES 2.0 devices.
 */
internal object GlesTextureCompressionPolicy {
    const val EXT_ASTC_LDR: String = "GL_KHR_texture_compression_astc_ldr"
    const val GL_RGBA: Int = 0x1908
    const val GL_RGBA8: Int = 0x8058
    const val GL_RG8: Int = 0x822B
    const val GL_SRGB8_ALPHA8: Int = 0x8C43
    const val GL_COMPRESSED_RGBA_ASTC_4x4_KHR: Int = 0x93B0
    const val GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR: Int = 0x93D0
    const val GL_COMPRESSED_RGBA_ASTC_6x6_KHR: Int = 0x93B4
    const val GL_COMPRESSED_SRGB8_ALPHA8_ASTC_6x6_KHR: Int = 0x93D4
    const val GL_COMPRESSED_RGBA_ASTC_8x8_KHR: Int = 0x93B7
    const val GL_COMPRESSED_SRGB8_ALPHA8_ASTC_8x8_KHR: Int = 0x93D7
    const val GL_COMPRESSED_RGB8_ETC2: Int = 0x9274
    const val GL_COMPRESSED_SRGB8_ETC2: Int = 0x9275
    const val GL_COMPRESSED_RGBA8_ETC2_EAC: Int = 0x9278
    const val GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC: Int = 0x9279
    const val GL_COMPRESSED_RG11_EAC: Int = 0x9272

    fun selectCompressionProfile(
        glMajorVersion: Int,
        extensions: String?,
        compressedFormats: IntArray,
    ): TextureCompressionProfile {
        val isEs3 = glMajorVersion >= 3
        val normalMapFormat = if (isEs3) TexturePixelFormat.EAC_RG11 else TexturePixelFormat.RG8
        val hasAstcExt = extensions
            ?.split(' ', '\t', '\n', '\r')
            ?.any { it == EXT_ASTC_LDR } == true
        val hasAstcFmt = compressedFormats.any { it == GL_COMPRESSED_RGBA_ASTC_4x4_KHR }
        if (hasAstcExt || hasAstcFmt) {
            val worldDiffuse: TexturePixelFormat
            val pressureDiffuse: TexturePixelFormat
            if (hasAstcExt) {
                worldDiffuse = TexturePixelFormat.ASTC_6X6
                pressureDiffuse = TexturePixelFormat.ASTC_8X8
            } else {
                val hasSrgbAstc4x4 = isEs3 && compressedFormats.any { it == GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR }
                val hasLinearAstc6x6 = compressedFormats.any { it == GL_COMPRESSED_RGBA_ASTC_6x6_KHR }
                val hasSrgbAstc6x6 = compressedFormats.any { it == GL_COMPRESSED_SRGB8_ALPHA8_ASTC_6x6_KHR }
                val hasLinearAstc8x8 = compressedFormats.any { it == GL_COMPRESSED_RGBA_ASTC_8x8_KHR }
                val hasSrgbAstc8x8 = compressedFormats.any { it == GL_COMPRESSED_SRGB8_ALPHA8_ASTC_8x8_KHR }
                worldDiffuse = if (hasLinearAstc6x6 && (hasSrgbAstc6x6 || !hasSrgbAstc4x4)) {
                    TexturePixelFormat.ASTC_6X6
                } else {
                    TexturePixelFormat.ASTC_4X4
                }
                pressureDiffuse = if (hasLinearAstc8x8 && (hasSrgbAstc8x8 || !hasSrgbAstc4x4)) {
                    TexturePixelFormat.ASTC_8X8
                } else {
                    worldDiffuse
                }
            }
            return TextureCompressionProfile(
                opaqueFormat = TexturePixelFormat.ASTC_4X4,
                alphaFormat = TexturePixelFormat.ASTC_4X4,
                worldDiffuseOpaqueFormat = worldDiffuse,
                worldDiffuseAlphaFormat = worldDiffuse,
                pressureDiffuseOpaqueFormat = pressureDiffuse,
                pressureDiffuseAlphaFormat = pressureDiffuse,
                normalMapFormat = normalMapFormat,
            )
        }
        val hasEtc2Rgb = isEs3 || compressedFormats.any { it == GL_COMPRESSED_RGB8_ETC2 }
        val hasEtc2Rgba = isEs3 || compressedFormats.any { it == GL_COMPRESSED_RGBA8_ETC2_EAC }
        val opaque = when {
            hasEtc2Rgb -> TexturePixelFormat.ETC2_RGB8
            hasEtc2Rgba -> TexturePixelFormat.ETC2_EAC_RGBA8
            else -> TexturePixelFormat.RGBA8
        }
        val alpha = if (hasEtc2Rgba) TexturePixelFormat.ETC2_EAC_RGBA8 else TexturePixelFormat.RGBA8
        return TextureCompressionProfile(
            opaqueFormat = opaque,
            alphaFormat = alpha,
            normalMapFormat = normalMapFormat,
        )
    }

    /**
     * Probe per-block OpenGL ES 3.0 hardware sRGB support for ASTC (`4x4`, `6x6`, `8x8`).
     *
     * Advertising `GL_KHR_texture_compression_astc_ldr` on ES 3.0+ mandates all LDR RGBA and
     * sRGB8_ALPHA8 ASTC block sizes. When only `GL_COMPRESSED_TEXTURE_FORMATS` is available,
     * each sRGB ASTC block size is probed independently so linear-only ASTC drivers fall back
     * cleanly to linear ASTC with shader sRGB decode.
     */
    fun probeCompressedSrgbCaps(
        glMajorVersion: Int,
        extensions: String?,
        compressedFormats: IntArray,
    ): GlesCompressedSrgbCaps {
        if (glMajorVersion < 3) return GlesCompressedSrgbCaps.NONE
        val hasAstcExt = extensions
            ?.split(' ', '\t', '\n', '\r')
            ?.any { it == EXT_ASTC_LDR } == true
        if (hasAstcExt) {
            return GlesCompressedSrgbCaps.ALL_ASTC
        }
        return GlesCompressedSrgbCaps(
            astc4x4 = compressedFormats.any { it == GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR },
            astc6x6 = compressedFormats.any { it == GL_COMPRESSED_SRGB8_ALPHA8_ASTC_6x6_KHR },
            astc8x8 = compressedFormats.any { it == GL_COMPRESSED_SRGB8_ALPHA8_ASTC_8x8_KHR },
        )
    }

    /**
     * Resolve the [TerrainPbrArrayFormatProfile] for ES 3.0 4-layer terrain PBR texture arrays
     * from the context's [compressionProfile] and block-compressor availability.
     *
     * Priority order matches Filament (`selectTerrainPbrArrayFormatProfile`) while preserving
     * 1.0 B/px 4-channel RGBA for `uDetailArray`/`uEmissiveArray`/`uMrArray` (retaining `.a`
     * occlusion, never selecting `ETC2_RGB8`) and 1.0 B/px 2-channel `EAC_RG11`
     * (`GL_COMPRESSED_RG11_EAC`, core in ES 3.0) for `uNormalArray`:
     * 1. `ASTC_4X4` (`GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR` / `GL_COMPRESSED_RGBA_ASTC_4x4_KHR`)
     * 2. `ETC2_EAC_RGBA8` (`GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC` / `GL_COMPRESSED_RGBA8_ETC2_EAC`)
     * 3. `EAC_RG11` (`GL_COMPRESSED_RG11_EAC`) for tangent-space normal arrays on ES 3.0
     * 4. Uncompressed `RGBA8` (`GL_SRGB8_ALPHA8` / `GL_RGBA8`) fallback.
     */
    fun selectTerrainPbrArrayFormatProfile(
        isEs3: Boolean,
        supportsSrgb8A8: Boolean,
        compressionProfile: TextureCompressionProfile,
        compressorAvailable: Boolean,
        @Suppress("UNUSED_PARAMETER")
        allowEtc2NormalCompression: Boolean = false,
        isSrgbSupported: (TexturePixelFormat) -> Boolean = { true },
    ): TerrainPbrArrayFormatProfile {
        if (!isEs3 || !compressorAvailable) {
            return TerrainPbrArrayFormatProfile.uncompressed(supportsSrgb8A8 = isEs3 && supportsSrgb8A8)
        }
        val hasAstc =
            compressionProfile.alphaFormat == TexturePixelFormat.ASTC_4X4 ||
                compressionProfile.opaqueFormat == TexturePixelFormat.ASTC_4X4
        val hasEtc2Rgba =
            compressionProfile.alphaFormat == TexturePixelFormat.ETC2_EAC_RGBA8 ||
                compressionProfile.opaqueFormat == TexturePixelFormat.ETC2_EAC_RGBA8
        val srgbFormat = when {
            hasAstc -> TexturePixelFormat.ASTC_4X4
            hasEtc2Rgba -> TexturePixelFormat.ETC2_EAC_RGBA8
            else -> TexturePixelFormat.RGBA8
        }
        val srgbHardwareDecode = when (srgbFormat) {
            TexturePixelFormat.ASTC_4X4 ->
                supportsSrgb8A8 &&
                    isSrgbSupported(TexturePixelFormat.ASTC_4X4) &&
                    glCompressedInternalFormat(
                        format = TexturePixelFormat.ASTC_4X4,
                        colorSpace = TextureColorSpace.SRGB,
                        isEs3 = true,
                        isSrgbSupported = isSrgbSupported,
                    ) == GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR

            TexturePixelFormat.ETC2_EAC_RGBA8 ->
                supportsSrgb8A8 &&
                    isSrgbSupported(TexturePixelFormat.ETC2_EAC_RGBA8) &&
                    glCompressedInternalFormat(
                        format = TexturePixelFormat.ETC2_EAC_RGBA8,
                        colorSpace = TextureColorSpace.SRGB,
                        isEs3 = true,
                        isSrgbSupported = isSrgbSupported,
                    ) == GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC

            else -> supportsSrgb8A8
        }
        val mrFormat = when {
            hasAstc -> TexturePixelFormat.ASTC_4X4
            hasEtc2Rgba -> TexturePixelFormat.ETC2_EAC_RGBA8
            else -> TexturePixelFormat.RGBA8
        }
        val normalFormat = TexturePixelFormat.EAC_RG11
        return TerrainPbrArrayFormatProfile(
            srgbFormat = srgbFormat,
            srgbHardwareDecode = srgbHardwareDecode,
            normalFormat = normalFormat,
            mrFormat = mrFormat,
        )
    }

    fun glCompressedInternalFormat(
        format: TexturePixelFormat,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        isEs3: Boolean = true,
        isSrgbSupported: (TexturePixelFormat) -> Boolean = { true },
    ): Int? {
        val useSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && isSrgbSupported(format)
        return when (format) {
            TexturePixelFormat.ASTC_4X4 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR else GL_COMPRESSED_RGBA_ASTC_4x4_KHR

            TexturePixelFormat.ASTC_6X6 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ALPHA8_ASTC_6x6_KHR else GL_COMPRESSED_RGBA_ASTC_6x6_KHR

            TexturePixelFormat.ASTC_8X8 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ALPHA8_ASTC_8x8_KHR else GL_COMPRESSED_RGBA_ASTC_8x8_KHR

            TexturePixelFormat.ETC2_RGB8 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ETC2 else GL_COMPRESSED_RGB8_ETC2

            TexturePixelFormat.ETC2_EAC_RGBA8 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC else GL_COMPRESSED_RGBA8_ETC2_EAC

            TexturePixelFormat.EAC_RG11 ->
                if (isEs3) GL_COMPRESSED_RG11_EAC else null

            TexturePixelFormat.RGBA8, TexturePixelFormat.RG8 -> null
        }
    }

    /**
     * Map any [TexturePixelFormat] to its OpenGL ES internal format enum for [colorSpace] and
     * [isEs3]. Hardware sRGB formats are only selected for color formats on OpenGL ES 3.0; `RG8`
     * always stays linear on ES 3.0 and returns `null` on ES 2.0.
     */
    fun glInternalFormat(
        format: TexturePixelFormat,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        isEs3: Boolean = true,
        isSrgbSupported: (TexturePixelFormat) -> Boolean = { true },
    ): Int? {
        val useSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && isSrgbSupported(format)
        return when (format) {
            TexturePixelFormat.ASTC_4X4,
            TexturePixelFormat.ASTC_6X6,
            TexturePixelFormat.ASTC_8X8,
            TexturePixelFormat.ETC2_RGB8,
            TexturePixelFormat.ETC2_EAC_RGBA8,
            TexturePixelFormat.EAC_RG11,
            -> glCompressedInternalFormat(format, colorSpace, isEs3, isSrgbSupported)

            TexturePixelFormat.RGBA8 -> when {
                useSrgb -> GL_SRGB8_ALPHA8
                isEs3 -> GL_RGBA8
                else -> GL_RGBA
            }

            TexturePixelFormat.RG8 -> if (isEs3) GL_RG8 else null
        }
    }
}

/**
 * Pure-JVM policy for building ordered `eglChooseConfig` attribute lists.
 *
 * - OpenGL ES 3.0 always selects a single-sample window config because MSAA is handled via
 *   runtime-switchable offscreen multisampled renderbuffers (`sceneMsaaFbo`) without recreating
 *   the EGL context or window surface.
 * - OpenGL ES 2.0 optionally probes multisampled default-framebuffer configs (`EGL_SAMPLE_BUFFERS`,
 *   `EGL_SAMPLES` 4x then 2x) before automatically falling back to single-sample configs.
 */
internal object GlesEglConfigPolicy {
    const val EGL_RED_SIZE: Int = 0x3024
    const val EGL_GREEN_SIZE: Int = 0x3023
    const val EGL_BLUE_SIZE: Int = 0x3022
    const val EGL_ALPHA_SIZE: Int = 0x3021
    const val EGL_DEPTH_SIZE: Int = 0x3025
    const val EGL_SAMPLE_BUFFERS: Int = 0x3032
    const val EGL_SAMPLES: Int = 0x3031
    const val EGL_SURFACE_TYPE: Int = 0x3033
    const val EGL_RENDERABLE_TYPE: Int = 0x3040
    const val EGL_WINDOW_BIT: Int = 0x0004
    const val EGL_PBUFFER_BIT: Int = 0x0001
    const val EGL_OPENGL_ES2_BIT: Int = 0x0004
    const val EGL_NONE: Int = 0x3038

    data class ConfigCandidate(
        val depthBits: Int,
        val msaaSamples: Int,
        val attribs: IntArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ConfigCandidate) return false
            return depthBits == other.depthBits &&
                msaaSamples == other.msaaSamples &&
                attribs.contentEquals(other.attribs)
        }

        override fun hashCode(): Int {
            var result = depthBits
            result = 31 * result + msaaSamples
            result = 31 * result + attribs.contentHashCode()
            return result
        }
    }

    fun buildConfigCandidates(
        preferEs3: Boolean,
        allowEs2WindowMsaa: Boolean = false,
    ): List<ConfigCandidate> {
        val renderableType = if (preferEs3) {
            GlesVersionPolicy.EGL_OPENGL_ES3_BIT_KHR
        } else {
            EGL_OPENGL_ES2_BIT
        }
        val depthCandidates = intArrayOf(24, 16)
        val sampleCandidates = if (!preferEs3 && allowEs2WindowMsaa) intArrayOf(4, 2, 0) else intArrayOf(0)
        val out = ArrayList<ConfigCandidate>(depthCandidates.size * sampleCandidates.size)
        for (samples in sampleCandidates) {
            for (depthBits in depthCandidates) {
                val attribs = if (samples >= GlesAntiAliasingPolicy.MIN_MSAA_SAMPLES) {
                    intArrayOf(
                        EGL_RED_SIZE, 8,
                        EGL_GREEN_SIZE, 8,
                        EGL_BLUE_SIZE, 8,
                        EGL_ALPHA_SIZE, 8,
                        EGL_DEPTH_SIZE, depthBits,
                        EGL_SAMPLE_BUFFERS, 1,
                        EGL_SAMPLES, samples,
                        EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT,
                        EGL_RENDERABLE_TYPE, renderableType,
                        EGL_NONE,
                    )
                } else {
                    intArrayOf(
                        EGL_RED_SIZE, 8,
                        EGL_GREEN_SIZE, 8,
                        EGL_BLUE_SIZE, 8,
                        EGL_ALPHA_SIZE, 8,
                        EGL_DEPTH_SIZE, depthBits,
                        EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT,
                        EGL_RENDERABLE_TYPE, renderableType,
                        EGL_NONE,
                    )
                }
                out.add(ConfigCandidate(depthBits = depthBits, msaaSamples = samples, attribs = attribs))
            }
        }
        return out
    }
}

/**
 * Per-format OpenGL ES 3.0 multisampled renderbuffer sample count caps probed via
 * `GLES30.glGetInternalformativ(GL_RENDERBUFFER, internalFormat, GL_SAMPLES, ...)`.
 */
data class GlesFormatMsaaCaps(
    val maxRgba8Samples: Int = 0,
    val maxR11fG11fB10fSamples: Int = 0,
    val maxRgba16fSamples: Int = 0,
) {
    /** Highest supported multisample count among the HDR floating-point scene renderbuffer formats. */
    val maxHdrSamples: Int
        get() = maxOf(maxR11fG11fB10fSamples, maxRgba16fSamples)

    fun maxSamplesForFormat(internalFormat: Int): Int = when (internalFormat) {
        GlesOffscreenFormatPolicy.GL_RGBA8 -> maxRgba8Samples
        GlesOffscreenFormatPolicy.GL_R11F_G11F_B10F -> maxR11fG11fB10fSamples
        GlesOffscreenFormatPolicy.GL_RGBA16F -> maxRgba16fSamples
        else -> 0
    }
}

/**
 * Per-block OpenGL ES 3.0 hardware sRGB support caps for compressed ASTC formats.
 *
 * OpenGL ES 3.0 mandates `GL_COMPRESSED_SRGB8_ETC2` and `GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC`,
 * whereas ASTC is optional and some drivers expose linear `GL_COMPRESSED_RGBA_ASTC_*_KHR`
 * formats without `GL_KHR_texture_compression_astc_ldr` or `GL_COMPRESSED_SRGB8_ALPHA8_ASTC_*_KHR`.
 */
data class GlesCompressedSrgbCaps(
    val astc4x4: Boolean = false,
    val astc6x6: Boolean = false,
    val astc8x8: Boolean = false,
) {
    fun isSrgbSupported(
        format: TexturePixelFormat,
        isEs3: Boolean = true,
    ): Boolean = isEs3 && when (format) {
        TexturePixelFormat.ASTC_4X4 -> astc4x4

        TexturePixelFormat.ASTC_6X6 -> astc6x6

        TexturePixelFormat.ASTC_8X8 -> astc8x8

        TexturePixelFormat.ETC2_RGB8,
        TexturePixelFormat.ETC2_EAC_RGBA8,
        TexturePixelFormat.RGBA8,
        -> true

        TexturePixelFormat.RG8,
        TexturePixelFormat.EAC_RG11,
        -> false
    }

    companion object {
        val NONE: GlesCompressedSrgbCaps = GlesCompressedSrgbCaps()
        val ALL_ASTC: GlesCompressedSrgbCaps = GlesCompressedSrgbCaps(
            astc4x4 = true,
            astc6x6 = true,
            astc8x8 = true,
        )
    }
}

/**
 * Pure-JVM policy for probing per-format ES 3.0 renderbuffer multisample counts via
 * `glGetInternalformativ`, safely draining GL errors on buggy drivers so a failing format
 * resolves to `0` samples without leaking errors into subsequent GL calls.
 */
internal object GlesMsaaCapsPolicy {
    const val MAX_SAMPLE_COUNT_QUERY_SIZE: Int = 64

    fun resolveFormatMaxSamples(
        globalMaxSamples: Int,
        drainErrors: () -> Boolean,
        queryNumSampleCounts: () -> Int,
        querySamples: (bufSize: Int) -> IntArray,
        getError: () -> Int,
        glNoError: Int = 0,
    ): Int {
        if (globalMaxSamples <= 0 || !drainErrors()) return 0
        val numCounts = queryNumSampleCounts()
        if (getError() != glNoError) {
            return if (drainErrors()) 0 else 0
        }
        if (numCounts <= 0) return 0
        val bufSize = numCounts.coerceAtMost(MAX_SAMPLE_COUNT_QUERY_SIZE)
        val samples = querySamples(bufSize)
        if (getError() != glNoError) {
            return if (drainErrors()) 0 else 0
        }
        var maxFound = 0
        for (sampleCount in samples) {
            if (sampleCount > maxFound) {
                maxFound = sampleCount
            }
        }
        return minOf(maxFound, globalMaxSamples)
    }

    fun resolveCaps(
        glMajorVersion: Int,
        globalMaxSamples: Int,
        queryFormatMaxSamples: (internalFormat: Int) -> Int,
    ): GlesFormatMsaaCaps {
        val safeGlobalMax = globalMaxSamples.coerceAtLeast(0)
        if (glMajorVersion < 3 || safeGlobalMax <= 0) {
            return GlesFormatMsaaCaps()
        }
        return GlesFormatMsaaCaps(
            maxRgba8Samples = queryFormatMaxSamples(GlesOffscreenFormatPolicy.GL_RGBA8).coerceIn(0, safeGlobalMax),
            maxR11fG11fB10fSamples = queryFormatMaxSamples(GlesOffscreenFormatPolicy.GL_R11F_G11F_B10F)
                .coerceIn(0, safeGlobalMax),
            maxRgba16fSamples = queryFormatMaxSamples(GlesOffscreenFormatPolicy.GL_RGBA16F).coerceIn(0, safeGlobalMax),
        )
    }
}

/**
 * Manages an [EGL14] display, OpenGL ES 3.0 (with automatic ES 2.0 fallback) context,
 * a persistent 1x1 offscreen pbuffer surface, and the active [Surface] window surface.
 *
 * Keeping a 1x1 pbuffer surface allows Linkpoint to detach the window [EGLSurface] when
 * [WorldSurfaceView] is hidden in the background (e.g., swapping to Chat/IM with background
 * retention enabled) without losing the [EGLContext], shader programs, VBOs, or GPU textures.
 */
class GlesContextManager {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var config: EGLConfig? = null
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    var glMajorVersion: Int = 2
        private set
    val isEs3: Boolean get() = glMajorVersion >= 3
    val engineLabel: String get() = GlesVersionPolicy.engineLabel(glMajorVersion)

    var glVendor: String = "—"
        private set
    var glRenderer: String = "—"
        private set
    var glVersionString: String = "—"
        private set
    var maxTextureSize: Int = 2048
        private set
    var maxVertexUniformVectors: Int = 128
        private set
    var maxSamples: Int = 0
        private set
    var maxHdrMsaaSamples: Int = 0
        private set
    var msaaFormatCaps: GlesFormatMsaaCaps = GlesFormatMsaaCaps()
        private set
    var eglConfigSamples: Int = 0
        private set
    var es2WindowMsaaHardwareFallback: Boolean = false
        private set
    var compressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED
        private set
    var compressedSrgbCaps: GlesCompressedSrgbCaps = GlesCompressedSrgbCaps.NONE
        private set
    var supportsUintIndices: Boolean = false
        private set
    var supportsAnisotropicFiltering: Boolean = false
        private set
    var maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set
    var supportsPresentationTime: Boolean = false
        private set
    var supportsDisjointTimerQuery: Boolean = false
        private set
    private val swapIntervalState = GlesSwapIntervalState()
    val appliedSwapInterval: Int get() = swapIntervalState.appliedSwapInterval
    val isWindowSurfaceCurrent: Boolean get() = swapIntervalState.windowSurfaceCurrent
    var lastError: String? = null
        private set

    val isInitialized: Boolean get() = context != EGL14.EGL_NO_CONTEXT && display != EGL14.EGL_NO_DISPLAY
    val hasWindowSurface: Boolean get() = windowSurface != EGL14.EGL_NO_SURFACE

    val supportsHardwareSkinning: Boolean
        get() = GlesVersionPolicy.supportsGpuSkinning(glMajorVersion, maxVertexUniformVectors)

    /**
     * Initialize EGL display, choose an RGBA8 + Depth24 (fallback Depth16) config, create an
     * OpenGL ES 3.0 context (falling back cleanly to ES 2.0), and bind the persistent 1x1 pbuffer.
     */
    fun initialize(allowEs2WindowMsaa: Boolean = false): Boolean {
        if (isInitialized) return true
        lastError = null

        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (dpy == EGL14.EGL_NO_DISPLAY) {
            lastError = "eglGetDisplay returned EGL_NO_DISPLAY"
            return false
        }
        val major = IntArray(1)
        val minor = IntArray(1)
        if (!EGL14.eglInitialize(dpy, major, 0, minor, 0)) {
            lastError = "eglInitialize failed (0x${EGL14.eglGetError().toString(16)})"
            return false
        }
        display = dpy

        // Try OpenGL ES 3.0 first, then fall back to OpenGL ES 2.0.
        var chosenConfig = chooseConfig(dpy, preferEs3 = true)
        var ctx = chosenConfig?.let { createContext(dpy, it, clientVersion = 3) } ?: EGL14.EGL_NO_CONTEXT
        var activeMajor = 3
        if (ctx == EGL14.EGL_NO_CONTEXT) {
            chosenConfig = chooseConfig(dpy, preferEs3 = false, allowEs2WindowMsaa = allowEs2WindowMsaa)
            ctx = chosenConfig?.let { createContext(dpy, it, clientVersion = 2) } ?: EGL14.EGL_NO_CONTEXT
            activeMajor = 2
        }
        if (chosenConfig == null || ctx == EGL14.EGL_NO_CONTEXT) {
            lastError = "Failed to create EGL GLES 3.0 or 2.0 context (0x${EGL14.eglGetError().toString(16)})"
            destroy()
            return false
        }

        val pbufAttribs = intArrayOf(
            EGL14.EGL_WIDTH,
            1,
            EGL14.EGL_HEIGHT,
            1,
            EGL14.EGL_NONE,
        )
        val pbuf = EGL14.eglCreatePbufferSurface(dpy, chosenConfig, pbufAttribs, 0)
        if (pbuf == EGL14.EGL_NO_SURFACE) {
            lastError = "eglCreatePbufferSurface failed (0x${EGL14.eglGetError().toString(16)})"
            EGL14.eglDestroyContext(dpy, ctx)
            destroy()
            return false
        }

        config = chosenConfig
        context = ctx
        pbufferSurface = pbuf
        glMajorVersion = activeMajor

        if (!makeCurrentOffscreen()) {
            lastError = "eglMakeCurrent(pbuffer) failed (0x${EGL14.eglGetError().toString(16)})"
            destroy()
            return false
        }

        queryDriverCaps()
        if (activeMajor >= 3 &&
            glMajorVersion < 3 &&
            allowEs2WindowMsaa &&
            eglConfigSamples < GlesAntiAliasingPolicy.MIN_MSAA_SAMPLES
        ) {
            es2WindowMsaaHardwareFallback = true
        }
        return true
    }

    /** Attach a [Surface] from [android.view.SurfaceHolder] as the active swap target and return its EGL status. */
    fun attachWindowSurfaceStatus(
        surface: Surface,
        allowEs2WindowMsaa: Boolean = false,
    ): GlesEglStatus = GlesEglErrorPolicy.attachWindowSurface(
        ensureReady = { (isInitialized || initialize(allowEs2WindowMsaa = allowEs2WindowMsaa)) && config != null },
        detachCurrent = ::detachWindowSurface,
        createWindowSurface = {
            val cfg = config
            if (cfg == null) {
                GlesEglStatus.NOT_READY
            } else {
                val surfAttribs = intArrayOf(EGL14.EGL_NONE)
                val win = EGL14.eglCreateWindowSurface(display, cfg, surface, surfAttribs, 0)
                if (win == EGL14.EGL_NO_SURFACE) {
                    val err = EGL14.eglGetError()
                    lastError = "eglCreateWindowSurface failed (0x${err.toString(16)})"
                    GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
                } else {
                    windowSurface = win
                    GlesEglStatus.OK
                }
            }
        },
        makeCurrentWindow = ::makeCurrentWindowStatus,
        onAttached = {
            swapIntervalState.onWindowSurfaceAttached()
            val _ = setSwapInterval(1)
        },
    )

    /** Attach a [Surface] from [android.view.SurfaceHolder] as the active swap target. */
    fun attachWindowSurface(
        surface: Surface,
        allowEs2WindowMsaa: Boolean = false,
    ): Boolean = attachWindowSurfaceStatus(surface, allowEs2WindowMsaa = allowEs2WindowMsaa) == GlesEglStatus.OK

    /**
     * Release the window [EGLSurface] while keeping the [EGLContext] alive on the 1x1 pbuffer so
     * GL shaders, meshes, and textures survive tab switches / background retention.
     */
    fun detachWindowSurface() {
        swapIntervalState.onWindowSurfaceDetached()
        if (display == EGL14.EGL_NO_DISPLAY) return
        if (pbufferSurface != EGL14.EGL_NO_SURFACE && context != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(display, pbufferSurface, pbufferSurface, context)
        } else {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
        if (windowSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(display, windowSurface)
            windowSurface = EGL14.EGL_NO_SURFACE
        }
    }

    fun makeCurrentWindowStatus(): GlesEglStatus {
        if (!isInitialized || windowSurface == EGL14.EGL_NO_SURFACE) {
            swapIntervalState.onMakeCurrentWindow(GlesEglStatus.NOT_READY)
            return GlesEglStatus.NOT_READY
        }
        if (EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) {
            swapIntervalState.onMakeCurrentWindow(GlesEglStatus.OK)
            return GlesEglStatus.OK
        }
        val err = EGL14.eglGetError()
        lastError = "eglMakeCurrent(window) failed (0x${err.toString(16)})"
        val status = GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
        swapIntervalState.onMakeCurrentWindow(status)
        return status
    }

    fun makeCurrentOffscreenStatus(): GlesEglStatus {
        swapIntervalState.onMakeCurrentOffscreen()
        if (!isInitialized || pbufferSurface == EGL14.EGL_NO_SURFACE) return GlesEglStatus.NOT_READY
        if (EGL14.eglMakeCurrent(display, pbufferSurface, pbufferSurface, context)) return GlesEglStatus.OK
        val err = EGL14.eglGetError()
        lastError = "eglMakeCurrent(pbuffer) failed (0x${err.toString(16)})"
        return GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
    }

    /**
     * Updates the active window surface's `EGL14.eglSwapInterval`, caching the last successfully
     * applied interval to avoid redundant EGL calls on every frame. Returns `false` without
     * calling EGL when `windowSurface` is not the current draw surface.
     */
    fun setSwapInterval(interval: Int): Boolean = swapIntervalState.setSwapInterval(
        interval = interval,
        isInitialized = isInitialized,
        hasWindowSurface = hasWindowSurface,
    ) { clamped ->
        EGL14.eglSwapInterval(display, clamped)
    }

    fun swapBuffersStatus(presentationTimeNanos: Long? = null): GlesEglStatus {
        if (!isInitialized || windowSurface == EGL14.EGL_NO_SURFACE) return GlesEglStatus.NOT_READY
        if (presentationTimeNanos != null && presentationTimeNanos > 0L && supportsPresentationTime) {
            val _ = runCatching {
                EGLExt.eglPresentationTimeANDROID(display, windowSurface, presentationTimeNanos)
            }
        }
        if (EGL14.eglSwapBuffers(display, windowSurface)) return GlesEglStatus.OK
        val err = EGL14.eglGetError()
        lastError = "eglSwapBuffers failed (0x${err.toString(16)})"
        return GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
    }

    fun makeCurrentWindow(): Boolean = makeCurrentWindowStatus() == GlesEglStatus.OK

    fun makeCurrentOffscreen(): Boolean = makeCurrentOffscreenStatus() == GlesEglStatus.OK

    fun swapBuffers(presentationTimeNanos: Long? = null): Boolean = swapBuffersStatus(presentationTimeNanos) == GlesEglStatus.OK

    fun destroy() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (windowSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, windowSurface)
                windowSurface = EGL14.EGL_NO_SURFACE
            }
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, pbufferSurface)
                pbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context)
                context = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
        config = null
        maxSamples = 0
        maxHdrMsaaSamples = 0
        msaaFormatCaps = GlesFormatMsaaCaps()
        eglConfigSamples = 0
        es2WindowMsaaHardwareFallback = false
        compressionProfile = TextureCompressionProfile.UNCOMPRESSED
        compressedSrgbCaps = GlesCompressedSrgbCaps.NONE
        supportsUintIndices = false
        supportsAnisotropicFiltering = false
        maxTextureAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        supportsPresentationTime = false
        supportsDisjointTimerQuery = false
        swapIntervalState.onDestroyed()
    }

    private fun chooseConfig(
        dpy: EGLDisplay,
        preferEs3: Boolean,
        allowEs2WindowMsaa: Boolean = false,
    ): EGLConfig? {
        for (
        candidate in GlesEglConfigPolicy.buildConfigCandidates(
            preferEs3 = preferEs3,
            allowEs2WindowMsaa = allowEs2WindowMsaa,
        )
        ) {
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (EGL14.eglChooseConfig(dpy, candidate.attribs, 0, configs, 0, 1, numConfigs, 0) &&
                numConfigs[0] > 0 && configs[0] != null
            ) {
                val chosen = configs[0]!!
                if (!preferEs3 && candidate.msaaSamples >= GlesAntiAliasingPolicy.MIN_MSAA_SAMPLES) {
                    val sampleAttr = IntArray(1)
                    eglConfigSamples = if (EGL14.eglGetConfigAttrib(dpy, chosen, EGL14.EGL_SAMPLES, sampleAttr, 0)) {
                        sampleAttr[0].coerceAtLeast(0)
                    } else {
                        candidate.msaaSamples
                    }
                } else {
                    eglConfigSamples = 0
                }
                es2WindowMsaaHardwareFallback = GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                    preferEs3 = preferEs3,
                    allowEs2WindowMsaa = allowEs2WindowMsaa,
                    chosenSamples = eglConfigSamples,
                )
                return chosen
            }
        }
        eglConfigSamples = 0
        es2WindowMsaaHardwareFallback = false
        return null
    }

    private fun createContext(dpy: EGLDisplay, cfg: EGLConfig, clientVersion: Int): EGLContext {
        val attribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION,
            clientVersion,
            EGL14.EGL_NONE,
        )
        return EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, attribs, 0)
    }

    private fun queryDriverCaps() {
        glVendor = GLES20.glGetString(GLES20.GL_VENDOR)?.trim().orEmpty().ifEmpty { "—" }
        glRenderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim().orEmpty().ifEmpty { "—" }
        glVersionString = GLES20.glGetString(GLES20.GL_VERSION)?.trim().orEmpty().ifEmpty { "—" }
        // Confirm the driver actually returned OpenGL ES 3.x when ES 3.0 was requested.
        glMajorVersion = GlesVersionPolicy.resolveMajorVersion(glMajorVersion, glVersionString)
        val tmp = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, tmp, 0)
        if (tmp[0] > 0) maxTextureSize = tmp[0]
        GLES20.glGetIntegerv(GLES20.GL_MAX_VERTEX_UNIFORM_VECTORS, tmp, 0)
        if (tmp[0] > 0) maxVertexUniformVectors = tmp[0]
        if (glMajorVersion >= 3) {
            tmp[0] = 0
            GLES20.glGetIntegerv(GLES30.GL_MAX_SAMPLES, tmp, 0)
            val globalMaxSamples = tmp[0].coerceAtLeast(0)
            msaaFormatCaps = GlesMsaaCapsPolicy.resolveCaps(
                glMajorVersion = glMajorVersion,
                globalMaxSamples = globalMaxSamples,
                queryFormatMaxSamples = { internalFormat ->
                    GlesMsaaCapsPolicy.resolveFormatMaxSamples(
                        globalMaxSamples = globalMaxSamples,
                        drainErrors = { GlesPostBloomPass.drainGlErrors() },
                        queryNumSampleCounts = {
                            val countBuf = IntArray(1)
                            GLES30.glGetInternalformativ(
                                GLES30.GL_RENDERBUFFER,
                                internalFormat,
                                GLES30.GL_NUM_SAMPLE_COUNTS,
                                1,
                                countBuf,
                                0,
                            )
                            countBuf[0]
                        },
                        querySamples = { bufSize ->
                            IntArray(bufSize).also { samplesBuf ->
                                GLES30.glGetInternalformativ(
                                    GLES30.GL_RENDERBUFFER,
                                    internalFormat,
                                    GLES30.GL_SAMPLES,
                                    bufSize,
                                    samplesBuf,
                                    0,
                                )
                            }
                        },
                        getError = GLES20::glGetError,
                    )
                },
            )
            maxSamples = msaaFormatCaps.maxRgba8Samples
            maxHdrMsaaSamples = msaaFormatCaps.maxHdrSamples
        } else {
            msaaFormatCaps = GlesFormatMsaaCaps()
            maxSamples = 0
            maxHdrMsaaSamples = 0
        }
        // glGetString(GL_EXTENSIONS) is not valid in core ES 3.0 (indexed queries
        // are required); strict ES 3.0 drivers return null there, silently losing
        // anisotropic filtering and the disjoint timer query. Query indexed on
        // an ES3 context, keep the ES2 string form on ES2 (including downgraded contexts).
        val extensions = GlesVersionPolicy.queryExtensions(
            majorVersion = glMajorVersion,
            queryIndexedCount = {
                val extCount = IntArray(1)
                GLES30.glGetIntegerv(GLES30.GL_NUM_EXTENSIONS, extCount, 0)
                extCount[0]
            },
            queryIndexedExtension = { index ->
                GLES30.glGetStringi(GLES30.GL_EXTENSIONS, index)
            },
            queryLegacyExtensions = {
                GLES20.glGetString(GLES20.GL_EXTENSIONS)
            },
        )
        supportsUintIndices = GlesVersionPolicy.supportsUintIndices(glMajorVersion, extensions)
        tmp[0] = 0
        GLES20.glGetIntegerv(GLES20.GL_NUM_COMPRESSED_TEXTURE_FORMATS, tmp, 0)
        val numCompressed = tmp[0].coerceAtLeast(0)
        val compressedFormats = if (numCompressed > 0) {
            IntArray(numCompressed).also { formats ->
                GLES20.glGetIntegerv(GLES20.GL_COMPRESSED_TEXTURE_FORMATS, formats, 0)
            }
        } else {
            IntArray(0)
        }
        compressionProfile = GlesTextureCompressionPolicy.selectCompressionProfile(
            glMajorVersion = glMajorVersion,
            extensions = extensions,
            compressedFormats = compressedFormats,
        )
        compressedSrgbCaps = GlesTextureCompressionPolicy.probeCompressedSrgbCaps(
            glMajorVersion = glMajorVersion,
            extensions = extensions,
            compressedFormats = compressedFormats,
        )
        supportsAnisotropicFiltering = GlesAnisotropyPolicy.supportsAnisotropy(extensions)
        supportsDisjointTimerQuery = GlesGpuTimerPolicy.supportsDisjointTimerQuery(extensions)
        maxTextureAnisotropy = GlesAnisotropyPolicy.resolveHardwareMaxAnisotropy(extensions) {
            val maxAniso = FloatArray(1)
            GLES20.glGetFloatv(GlesAnisotropyPolicy.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, maxAniso, 0)
            maxAniso[0]
        }
        val eglExtensions = if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS)
        } else {
            null
        }
        supportsPresentationTime = GlesPresentationPacingPolicy.supportsPresentationTime(eglExtensions)
    }
}
