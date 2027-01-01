package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.shared.SyntheticPbrPackCompressionConfig
import com.google.android.filament.Engine
import com.google.android.filament.Texture

/**
 * Hardware-probed storage format profile for all seven Filament synthetic glTF 2.0 PBR repack
 * caches (ORM, split specular, split sheen, split clearcoat, split transmission-thickness,
 * clearcoat+iridescence, and diffuse transmission).
 */
internal data class SyntheticPbrFormatProfile(
    /** Target pixel/block format for sRGB synthetic PBR caches (`ASTC_4X4`, `ETC2_EAC_RGBA8`, or `RGBA8`). */
    val srgbFormat: TexturePixelFormat,
    /** True when the GPU supports hardware sRGB decoding for [srgbFormat]. */
    val srgbHardwareDecode: Boolean,
    /** Target pixel/block format for linear synthetic PBR caches (`ASTC_4X4`, `ETC2_EAC_RGBA8`, or `RGBA8`). */
    val linearFormat: TexturePixelFormat,
    /** True when the GPU supports uncompressed `SRGB8_A8` hardware sRGB decoding. */
    val supportsSrgb8A8: Boolean = false,
    /** True when the GPU supports `SRGB8_ALPHA8_ASTC_4x4` hardware sRGB decoding. */
    val supportsSrgbAstc4x4: Boolean = false,
    /** True when the GPU supports `ETC2_EAC_SRGBA8` hardware sRGB decoding. */
    val supportsSrgbEtc2Rgba8: Boolean = false,
) {
    val isAnyCompressed: Boolean
        get() = srgbFormat.isCompressed || linearFormat.isCompressed

    /** True when hardware sRGB decoding is supported for [format]. */
    fun isSrgbSupported(format: TexturePixelFormat): Boolean = when (format) {
        TexturePixelFormat.ASTC_4X4 -> supportsSrgbAstc4x4
        TexturePixelFormat.ETC2_EAC_RGBA8 -> supportsSrgbEtc2Rgba8
        TexturePixelFormat.RGBA8 -> supportsSrgb8A8
        else -> false
    }

    /** Convert this Filament profile into a shared CPU repack cache configuration. */
    fun toPackCompressionConfig(
        blockCompressor: TextureBlockCompressor?,
    ): SyntheticPbrPackCompressionConfig = if (blockCompressor != null && isAnyCompressed) {
        SyntheticPbrPackCompressionConfig(
            srgbFormat = srgbFormat,
            linearFormat = linearFormat,
            blockCompressor = blockCompressor,
        )
    } else {
        SyntheticPbrPackCompressionConfig.UNCOMPRESSED
    }

    companion object {
        fun uncompressed(supportsSrgb8A8: Boolean = false): SyntheticPbrFormatProfile = SyntheticPbrFormatProfile(
            srgbFormat = TexturePixelFormat.RGBA8,
            srgbHardwareDecode = supportsSrgb8A8,
            linearFormat = TexturePixelFormat.RGBA8,
            supportsSrgb8A8 = supportsSrgb8A8,
            supportsSrgbAstc4x4 = false,
            supportsSrgbEtc2Rgba8 = false,
        )
    }
}

/**
 * Select the highest-priority hardware format profile for the seven synthetic glTF 2.0 PBR caches:
 * 1. `SRGB8_ALPHA8_ASTC_4x4` / `RGBA_ASTC_4x4` (1.0 B/px, 75% VRAM reduction vs RGBA8).
 * 2. `ETC2_EAC_SRGBA8` / `ETC2_EAC_RGBA8` (1.0 B/px, 4-channel 4x4 block precision).
 * 3. Uncompressed `SRGB8_A8` / `RGBA8` (and `RG8` for 2-channel linear packers) when hardware
 *    block compression or [NativeTextureCompressor] is unavailable.
 */
internal fun selectSyntheticPbrFormatProfile(
    compressorAvailable: Boolean,
    isSupported: (Texture.InternalFormat) -> Boolean,
): SyntheticPbrFormatProfile {
    val supportsSrgb8A8 = isSupported(Texture.InternalFormat.SRGB8_A8)
    if (!compressorAvailable) {
        return SyntheticPbrFormatProfile.uncompressed(supportsSrgb8A8 = supportsSrgb8A8)
    }
    val hasLinearAstc = isSupported(Texture.InternalFormat.RGBA_ASTC_4x4)
    val hasSrgbAstc = isSupported(Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4)
    val hasLinearEtc2 = isSupported(Texture.InternalFormat.ETC2_EAC_RGBA8)
    val hasSrgbEtc2 = isSupported(Texture.InternalFormat.ETC2_EAC_SRGBA8)

    val (srgbFormat, srgbHardwareDecode) = when {
        hasSrgbAstc -> TexturePixelFormat.ASTC_4X4 to true
        hasLinearAstc -> TexturePixelFormat.ASTC_4X4 to false
        hasSrgbEtc2 -> TexturePixelFormat.ETC2_EAC_RGBA8 to true
        hasLinearEtc2 -> TexturePixelFormat.ETC2_EAC_RGBA8 to false
        else -> TexturePixelFormat.RGBA8 to supportsSrgb8A8
    }
    val linearFormat = when {
        hasLinearAstc -> TexturePixelFormat.ASTC_4X4
        hasLinearEtc2 -> TexturePixelFormat.ETC2_EAC_RGBA8
        else -> TexturePixelFormat.RGBA8
    }
    return SyntheticPbrFormatProfile(
        srgbFormat = srgbFormat,
        srgbHardwareDecode = srgbHardwareDecode,
        linearFormat = linearFormat,
        supportsSrgb8A8 = supportsSrgb8A8,
        supportsSrgbAstc4x4 = hasSrgbAstc,
        supportsSrgbEtc2Rgba8 = hasSrgbEtc2,
    )
}

/** Probe Filament's supported synthetic PBR compression formats once at startup (safe on JVM tests). */
internal fun probeSyntheticPbrFormatProfile(
    engine: Engine,
    compressorAvailable: Boolean = NativeTextureCompressor.isAvailable,
): SyntheticPbrFormatProfile = selectSyntheticPbrFormatProfile(
    compressorAvailable = compressorAvailable,
    isSupported = { format -> GpuTextures.probeFormatSupport(engine, format) },
)
