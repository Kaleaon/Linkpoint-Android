package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Engine
import com.google.android.filament.RenderTarget
import com.google.android.filament.Renderer
import com.google.android.filament.Texture
import java.nio.Buffer
import java.nio.ByteBuffer
import java.util.concurrent.Executor

/**
 * Centralized Filament texture upload helpers isolating `Texture.PixelBufferDescriptor`.
 *
 * Filament `1.81.0` (`gradle/libs.versions.toml`) marks `Texture.PixelBufferDescriptor` as
 * `@Deprecated` in `Texture.java` (`L870-L1154`), yet all three `Texture.setImage` overloads
 * still require a `Texture.PixelBufferDescriptor` parameter. Routing all world-renderer uploads
 * through these internal extensions keeps the single required `@Suppress("DEPRECATION")` in one
 * file so future Filament upgrades only need to update this file.
 */
@Suppress("DEPRECATION")
private object FilamentPixelBufferDescriptors {
    fun uncompressed(
        buffer: Buffer,
        format: Texture.Format,
        type: Texture.Type,
        callbackExecutor: Executor? = null,
        callback: Runnable? = null,
    ) = if (callbackExecutor != null && callback != null) {
        Texture.PixelBufferDescriptor(buffer, format, type, callbackExecutor, callback)
    } else {
        Texture.PixelBufferDescriptor(buffer, format, type)
    }

    fun compressed(
        buffer: ByteBuffer,
        compressedType: Texture.CompressedType,
        compressedSizeInBytes: Int,
        callbackExecutor: Executor? = null,
        callback: Runnable? = null,
    ) = if (callbackExecutor != null && callback != null) {
        Texture.PixelBufferDescriptor(buffer, compressedType, compressedSizeInBytes, callbackExecutor, callback)
    } else {
        Texture.PixelBufferDescriptor(buffer, compressedType, compressedSizeInBytes)
    }
}

internal fun pixelBufferDescriptor(
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
    callbackExecutor: Executor? = null,
    callback: Runnable? = null,
) = FilamentPixelBufferDescriptors.uncompressed(buffer, format, type, callbackExecutor, callback)

/**
 * Build a Filament `PixelBufferDescriptor` for a pre-compressed block mip level
 * (ASTC 4x4, ETC2 EAC RGBA8, or ETC2 RGB8).
 */
internal fun compressedPixelBufferDescriptor(
    buffer: ByteBuffer,
    compressedType: Texture.CompressedType,
    compressedSizeInBytes: Int,
    callbackExecutor: Executor? = null,
    callback: Runnable? = null,
) = FilamentPixelBufferDescriptors.compressed(
    buffer,
    compressedType,
    compressedSizeInBytes,
    callbackExecutor,
    callback,
)

/** Upload a full 2D mip [level] from [buffer] into this Filament [Texture]. */
internal fun Texture.uploadImage(
    engine: Engine,
    level: Int,
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
    callbackExecutor: Executor? = null,
    callback: Runnable? = null,
) {
    setImage(engine, level, pixelBufferDescriptor(buffer, format, type, callbackExecutor, callback))
}

/** Upload a 2D sub-rectangle at ([xOffset], [yOffset]) into mip [level] of this [Texture]. */
internal fun Texture.uploadImage(
    engine: Engine,
    level: Int,
    xOffset: Int,
    yOffset: Int,
    width: Int,
    height: Int,
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
) {
    setImage(engine, level, xOffset, yOffset, width, height, pixelBufferDescriptor(buffer, format, type))
}

/**
 * Upload a 3D slice or cubemap face range ([zOffset] = starting face index, [depth] = face count,
 * e.g. `zOffset = 0`, `depth = 6` for all 6 faces packed contiguously) into mip [level].
 */
internal fun Texture.uploadImage(
    engine: Engine,
    level: Int,
    xOffset: Int,
    yOffset: Int,
    zOffset: Int,
    width: Int,
    height: Int,
    depth: Int,
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
    callbackExecutor: Executor? = null,
    callback: Runnable? = null,
) {
    setImage(
        engine,
        level,
        xOffset,
        yOffset,
        zOffset,
        width,
        height,
        depth,
        pixelBufferDescriptor(buffer, format, type, callbackExecutor, callback),
    )
}

/**
 * Upload a pre-compressed 3D or 2D-array slice range ([zOffset] = starting layer index,
 * [depth] = layer count) into mip [level] without invoking `generateMipmaps`.
 */
internal fun Texture.uploadCompressedImage(
    engine: Engine,
    level: Int,
    xOffset: Int,
    yOffset: Int,
    zOffset: Int,
    width: Int,
    height: Int,
    depth: Int,
    buffer: ByteBuffer,
    compressedType: Texture.CompressedType,
    compressedSizeInBytes: Int,
    callbackExecutor: Executor? = null,
    callback: Runnable? = null,
) {
    setImage(
        engine,
        level,
        xOffset,
        yOffset,
        zOffset,
        width,
        height,
        depth,
        compressedPixelBufferDescriptor(
            buffer = buffer,
            compressedType = compressedType,
            compressedSizeInBytes = compressedSizeInBytes,
            callbackExecutor = callbackExecutor,
            callback = callback,
        ),
    )
}

/**
 * Asynchronously read pixels from [renderTarget] into [buffer] on the Filament driver thread.
 * Invokes [onComplete] on [callbackExecutor] once the GPU readback finishes without stalling
 * the render thread.
 */
internal fun Renderer.readRenderTargetPixels(
    renderTarget: RenderTarget,
    xOffset: Int,
    yOffset: Int,
    width: Int,
    height: Int,
    buffer: ByteBuffer,
    format: Texture.Format,
    type: Texture.Type,
    callbackExecutor: Executor,
    onComplete: Runnable,
) {
    readPixels(
        renderTarget,
        xOffset,
        yOffset,
        width,
        height,
        pixelBufferDescriptor(buffer, format, type, callbackExecutor, onComplete),
    )
}

private val STUDIO_DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

fun computeMipLevels(width: Int, height: Int): Int {
    val maxDim = maxOf(width, height)
    return if (maxDim <= 1) 1 else 32 - Integer.numberOfLeadingZeros(maxDim)
}

fun isUncompressedColorRenderableFormat(format: Texture.InternalFormat): Boolean = format == Texture.InternalFormat.RGBA8 || format == Texture.InternalFormat.SRGB8_A8

/**
 * Probed GPU capabilities for off-thread studio texture mip preparation and render-thread uploads.
 */
data class StudioTextureUploadCapabilities(
    val compressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
    val supportsSrgb8A8: Boolean = false,
    val supportsCompressedSrgb: (TexturePixelFormat) -> Boolean = { false },
    val allowGpuMipmapGeneration: Boolean = true,
) {
    fun isSrgbSupported(format: TexturePixelFormat): Boolean = when (format) {
        TexturePixelFormat.RGBA8 -> supportsSrgb8A8
        TexturePixelFormat.RG8 -> false
        else -> supportsCompressedSrgb(format)
    }

    companion object {
        fun probe(
            engine: Engine,
            allowGpuMipmapGeneration: Boolean,
        ): StudioTextureUploadCapabilities {
            val profile = GpuTextures.probeCompressionProfile(engine)
            val supportsSrgb8A8 = GpuTextures.probeFormatSupport(engine, Texture.InternalFormat.SRGB8_A8)
            val supportedCompressedSrgb = HashSet<TexturePixelFormat>()
            for (fmt in listOf(
                TexturePixelFormat.ASTC_4X4,
                TexturePixelFormat.ASTC_6X6,
                TexturePixelFormat.ASTC_8X8,
                TexturePixelFormat.ETC2_EAC_RGBA8,
                TexturePixelFormat.ETC2_RGB8,
            )) {
                val srgbInternal = GpuTextures.filamentInternalFormat(fmt, TextureColorSpace.SRGB) { true }
                if (GpuTextures.probeFormatSupport(engine, srgbInternal)) {
                    val _ = supportedCompressedSrgb.add(fmt)
                }
            }
            return StudioTextureUploadCapabilities(
                compressionProfile = profile,
                supportsSrgb8A8 = supportsSrgb8A8,
                supportsCompressedSrgb = { it in supportedCompressedSrgb },
                allowGpuMipmapGeneration = allowGpuMipmapGeneration,
            )
        }
    }
}

/** Resolved mip level count, Filament `Texture.Usage` mask, and GPU mipmap-generation flag. */
data class StudioMipPlan(val levels: Int, val usage: Int, val generateMipmaps: Boolean)

fun resolveStudioMipPlan(
    width: Int,
    height: Int,
    internalFormat: Texture.InternalFormat,
    allowGpuMipmapGeneration: Boolean,
    formatMipmappable: Boolean,
    usage: TextureUsage = TextureUsage.LINEAR_DATA,
    colorSpace: TextureColorSpace = studioTextureColorSpace(usage),
    preparedLevelCount: Int = 1,
): StudioMipPlan {
    val fullLevels = computeMipLevels(width, height)
    val isFallbackSrgbRgba8 = colorSpace == TextureColorSpace.SRGB && internalFormat == Texture.InternalFormat.RGBA8
    if (usage.isTangentNormalMap || !isUncompressedColorRenderableFormat(internalFormat) || isFallbackSrgbRgba8) {
        val levels = when {
            preparedLevelCount > 1 -> minOf(preparedLevelCount, fullLevels).coerceAtLeast(1)
            isFallbackSrgbRgba8 && fullLevels > 1 -> fullLevels
            else -> 1
        }
        return StudioMipPlan(levels = levels, usage = Texture.Usage.DEFAULT, generateMipmaps = false)
    }
    if (preparedLevelCount > 1) {
        return StudioMipPlan(
            levels = minOf(preparedLevelCount, fullLevels).coerceAtLeast(1),
            usage = Texture.Usage.DEFAULT,
            generateMipmaps = false,
        )
    }
    val canGenerate = fullLevels > 1 && isUncompressedColorRenderableFormat(internalFormat) &&
        allowGpuMipmapGeneration && formatMipmappable
    return if (canGenerate) {
        StudioMipPlan(fullLevels, Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, generateMipmaps = true)
    } else {
        StudioMipPlan(1, Texture.Usage.DEFAULT, generateMipmaps = false)
    }
}

/**
 * Prepares a usage-aware studio texture mip chain on a background decode worker, matching the
 * main world `TextureFetcher` / `GpuTextures` pipeline:
 * - [TextureUsage.TANGENT_NORMAL] (and luminance bump roles): builds a pre-renormalized top-down
 *   `RG8` (opaque) or `RGBA8` (alpha-bearing) mip chain via [blockCompressor], falling back to
 *   [TextureOps.buildNormalMipChain] when native compression is unavailable.
 * - [TextureUsage.SRGB_COLOR] and [TextureUsage.LINEAR_DATA]: compresses to ASTC or ETC2 via
 *   [blockCompressor] when [capabilities.compressionProfile] is enabled; otherwise falls back to
 *   a CPU sRGB mip chain via [TextureOps.buildSrgbMipChain] when `SRGB8_A8` is unavailable, or
 *   top-down level-0 `RGBA8` when hardware mip generation is safe.
 */
fun prepareStudioTextureMipChain(
    base: TextureData,
    usage: TextureUsage,
    capabilities: StudioTextureUploadCapabilities,
    blockCompressor: TextureBlockCompressor? = NativeTextureCompressor,
): TextureData {
    val w = base.width
    val h = base.height
    val level0 = base.levels.firstOrNull() ?: return base
    if (w <= 0 || h <= 0 || level0.isEmpty()) return base
    if (base.pixelFormat.isCompressed || base.pixelFormat == TexturePixelFormat.RG8) {
        return base
    }
    val expectedRgbaBytes = w.toLong() * h.toLong() * 4L
    if (level0.size.toLong() < expectedRgbaBytes) return base
    val rgbaTopDown = if (base.isTopDown) {
        level0
    } else {
        TextureOps.flipRgbaVertical(level0, w, h)
    }
    if (usage.isTangentNormalMap) {
        val targetFormat = if (base.hasAlpha && !usage.isLuminanceBump) {
            TexturePixelFormat.RGBA8
        } else {
            TexturePixelFormat.RG8
        }
        val levels = blockCompressor?.compressMipChain(
            rgbaTopDown = rgbaTopDown,
            width = w,
            height = h,
            format = targetFormat,
            usage = TextureUsage.TANGENT_NORMAL,
        )?.takeIf { it.isNotEmpty() }
            ?: TextureOps.buildNormalMipChain(
                rgbaTopDown = rgbaTopDown,
                w = w,
                h = h,
                hasAlpha = targetFormat == TexturePixelFormat.RGBA8,
            )
        return TextureData(
            width = w,
            height = h,
            hasAlpha = base.hasAlpha,
            levels = levels,
            isFullyTransparent = base.isFullyTransparent,
            isPreviewMip = base.isPreviewMip,
            targetMaxDimension = base.targetMaxDimension,
            pixelFormat = targetFormat,
            usage = usage,
            isTopDown = true,
        )
    }
    if (capabilities.compressionProfile.isEnabled && blockCompressor != null) {
        val targetFormat = capabilities.compressionProfile.formatFor(
            hasAlpha = base.hasAlpha,
            usage = usage,
            highPriority = true,
        )
        if (targetFormat.isCompressed) {
            val compressedLevels = blockCompressor.compressMipChain(
                rgbaTopDown = rgbaTopDown,
                width = w,
                height = h,
                format = targetFormat,
                usage = usage,
            )
            if (!compressedLevels.isNullOrEmpty()) {
                return TextureData(
                    width = w,
                    height = h,
                    hasAlpha = base.hasAlpha,
                    levels = compressedLevels,
                    isFullyTransparent = base.isFullyTransparent,
                    isPreviewMip = base.isPreviewMip,
                    targetMaxDimension = base.targetMaxDimension,
                    pixelFormat = targetFormat,
                    usage = usage,
                    isTopDown = true,
                )
            }
        }
    }
    if (usage == TextureUsage.SRGB_COLOR && !capabilities.supportsSrgb8A8 && computeMipLevels(w, h) > 1) {
        val srgbLevels = TextureOps.buildSrgbMipChain(
            rgba = rgbaTopDown,
            w = w,
            h = h,
            flipSourceVertically = false,
            packRgb565 = false,
        )
        if (srgbLevels.isNotEmpty()) {
            return TextureData(
                width = w,
                height = h,
                hasAlpha = base.hasAlpha,
                levels = srgbLevels,
                isFullyTransparent = base.isFullyTransparent,
                isPreviewMip = base.isPreviewMip,
                targetMaxDimension = base.targetMaxDimension,
                pixelFormat = TexturePixelFormat.RGBA8,
                usage = usage,
                isTopDown = true,
            )
        }
    }
    return TextureData(
        width = w,
        height = h,
        hasAlpha = base.hasAlpha,
        levels = listOf(rgbaTopDown),
        isFullyTransparent = base.isFullyTransparent,
        isPreviewMip = base.isPreviewMip,
        targetMaxDimension = base.targetMaxDimension,
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = usage,
        isTopDown = true,
    )
}

internal enum class StudioUploadSourceKind {
    COMPRESSED_LEVELS,
    PREBUILT_UNCOMPRESSED_LEVELS,
    CPU_NORMAL_MIP_CHAIN,
    CPU_SRGB_MIP_CHAIN,
    LEVEL0_UNCOMPRESSED,
}

internal data class StudioTextureUploadPlan(
    val internalFormat: Texture.InternalFormat,
    val pixelFormat: TexturePixelFormat,
    val compressedType: Texture.CompressedType?,
    val uncompressedFormat: Texture.Format?,
    val mipPlan: StudioMipPlan,
    val sourceKind: StudioUploadSourceKind,
    val requiresShaderSrgbDecode: Boolean,
    val estimatedGpuBytes: Long,
)

internal fun resolveStudioTextureUploadPlan(
    texData: TextureData,
    colorSpace: TextureColorSpace,
    usage: TextureUsage,
    capabilities: StudioTextureUploadCapabilities,
    isFormatMipmappable: (Texture.InternalFormat) -> Boolean,
): StudioTextureUploadPlan {
    val effectiveUsage = if (usage.isTangentNormalMap) {
        usage
    } else if (texData.usage.isTangentNormalMap) {
        texData.usage
    } else {
        usage
    }
    val fullLevels = computeMipLevels(texData.width, texData.height)
    val compressedType = if (texData.pixelFormat.isCompressed && texData.levels.isNotEmpty()) {
        GpuTextures.filamentCompressedType(texData.pixelFormat, colorSpace, capabilities::isSrgbSupported)
    } else {
        null
    }
    if (compressedType != null) {
        val internalFormat = GpuTextures.filamentInternalFormat(texData.pixelFormat, colorSpace, capabilities::isSrgbSupported)
        val levels = minOf(texData.levels.size, fullLevels).coerceAtLeast(1)
        var bytes = 0L
        for (i in 0 until levels) {
            bytes += texData.levels[i].size.toLong()
        }
        return StudioTextureUploadPlan(
            internalFormat = internalFormat,
            pixelFormat = texData.pixelFormat,
            compressedType = compressedType,
            uncompressedFormat = null,
            mipPlan = StudioMipPlan(levels = levels, usage = Texture.Usage.DEFAULT, generateMipmaps = false),
            sourceKind = StudioUploadSourceKind.COMPRESSED_LEVELS,
            requiresShaderSrgbDecode = GpuTextures.requiresShaderSrgbDecode(colorSpace, internalFormat),
            estimatedGpuBytes = bytes,
        )
    }
    if (texData.pixelFormat == TexturePixelFormat.RG8 || effectiveUsage.isTangentNormalMap) {
        val isPrebuiltRg8 = texData.pixelFormat == TexturePixelFormat.RG8
        val hasPrebuiltMultiLevel = texData.levels.size > 1 && texData.isTopDown
        return when {
            hasPrebuiltMultiLevel || (isPrebuiltRg8 && texData.isTopDown) -> {
                val levels = minOf(texData.levels.size, fullLevels).coerceAtLeast(1)
                val pixelFormat = if (isPrebuiltRg8) TexturePixelFormat.RG8 else TexturePixelFormat.RGBA8
                val internalFormat = if (isPrebuiltRg8) Texture.InternalFormat.RG8 else Texture.InternalFormat.RGBA8
                val uncompressedFormat = if (isPrebuiltRg8) Texture.Format.RG else Texture.Format.RGBA
                var bytes = 0L
                for (i in 0 until levels) {
                    bytes += texData.levels[i].size.toLong()
                }
                StudioTextureUploadPlan(
                    internalFormat = internalFormat,
                    pixelFormat = pixelFormat,
                    compressedType = null,
                    uncompressedFormat = uncompressedFormat,
                    mipPlan = StudioMipPlan(levels = levels, usage = Texture.Usage.DEFAULT, generateMipmaps = false),
                    sourceKind = StudioUploadSourceKind.PREBUILT_UNCOMPRESSED_LEVELS,
                    requiresShaderSrgbDecode = false,
                    estimatedGpuBytes = bytes,
                )
            }

            else -> {
                val targetPixelFormat = if (texData.hasAlpha && !effectiveUsage.isLuminanceBump) {
                    TexturePixelFormat.RGBA8
                } else {
                    TexturePixelFormat.RG8
                }
                val internalFormat = if (targetPixelFormat == TexturePixelFormat.RG8) {
                    Texture.InternalFormat.RG8
                } else {
                    Texture.InternalFormat.RGBA8
                }
                val uncompressedFormat = if (targetPixelFormat == TexturePixelFormat.RG8) {
                    Texture.Format.RG
                } else {
                    Texture.Format.RGBA
                }
                StudioTextureUploadPlan(
                    internalFormat = internalFormat,
                    pixelFormat = targetPixelFormat,
                    compressedType = null,
                    uncompressedFormat = uncompressedFormat,
                    mipPlan = StudioMipPlan(levels = fullLevels, usage = Texture.Usage.DEFAULT, generateMipmaps = false),
                    sourceKind = StudioUploadSourceKind.CPU_NORMAL_MIP_CHAIN,
                    requiresShaderSrgbDecode = false,
                    estimatedGpuBytes = TextureEviction.gpuBytes(texData.width, texData.height, targetPixelFormat),
                )
            }
        }
    }
    val internalFormat = dressingRoomTextureInternalFormat(colorSpace, capabilities.supportsSrgb8A8)
    val needsShaderSrgbDecode = dressingRoomRequiresShaderSrgbDecode(colorSpace, capabilities.supportsSrgb8A8)
    if (needsShaderSrgbDecode && fullLevels > 1) {
        if (texData.levels.size >= fullLevels && texData.isTopDown) {
            var bytes = 0L
            for (i in 0 until fullLevels) {
                bytes += texData.levels[i].size.toLong()
            }
            return StudioTextureUploadPlan(
                internalFormat = internalFormat,
                pixelFormat = TexturePixelFormat.RGBA8,
                compressedType = null,
                uncompressedFormat = Texture.Format.RGBA,
                mipPlan = StudioMipPlan(levels = fullLevels, usage = Texture.Usage.DEFAULT, generateMipmaps = false),
                sourceKind = StudioUploadSourceKind.PREBUILT_UNCOMPRESSED_LEVELS,
                requiresShaderSrgbDecode = true,
                estimatedGpuBytes = bytes,
            )
        }
        return StudioTextureUploadPlan(
            internalFormat = internalFormat,
            pixelFormat = TexturePixelFormat.RGBA8,
            compressedType = null,
            uncompressedFormat = Texture.Format.RGBA,
            mipPlan = StudioMipPlan(levels = fullLevels, usage = Texture.Usage.DEFAULT, generateMipmaps = false),
            sourceKind = StudioUploadSourceKind.CPU_SRGB_MIP_CHAIN,
            requiresShaderSrgbDecode = true,
            estimatedGpuBytes = TextureEviction.gpuBytes(texData.width, texData.height, TexturePixelFormat.RGBA8),
        )
    }
    if (texData.levels.size > 1 && texData.isTopDown) {
        val levels = minOf(texData.levels.size, fullLevels).coerceAtLeast(1)
        var bytes = 0L
        for (i in 0 until levels) {
            bytes += texData.levels[i].size.toLong()
        }
        return StudioTextureUploadPlan(
            internalFormat = internalFormat,
            pixelFormat = TexturePixelFormat.RGBA8,
            compressedType = null,
            uncompressedFormat = Texture.Format.RGBA,
            mipPlan = StudioMipPlan(levels = levels, usage = Texture.Usage.DEFAULT, generateMipmaps = false),
            sourceKind = StudioUploadSourceKind.PREBUILT_UNCOMPRESSED_LEVELS,
            requiresShaderSrgbDecode = needsShaderSrgbDecode,
            estimatedGpuBytes = bytes,
        )
    }
    val formatMipmappable = isFormatMipmappable(internalFormat)
    val mipPlan = resolveStudioMipPlan(
        width = texData.width,
        height = texData.height,
        internalFormat = internalFormat,
        allowGpuMipmapGeneration = capabilities.allowGpuMipmapGeneration,
        formatMipmappable = formatMipmappable,
        usage = effectiveUsage,
        colorSpace = colorSpace,
        preparedLevelCount = 1,
    )
    val gpuBytes = if (mipPlan.levels > 1) {
        TextureEviction.gpuBytes(texData.width, texData.height, TexturePixelFormat.RGBA8)
    } else {
        texData.levels.firstOrNull()?.size?.toLong() ?: (texData.width.toLong() * texData.height.toLong() * 4L)
    }
    return StudioTextureUploadPlan(
        internalFormat = internalFormat,
        pixelFormat = TexturePixelFormat.RGBA8,
        compressedType = null,
        uncompressedFormat = Texture.Format.RGBA,
        mipPlan = mipPlan,
        sourceKind = StudioUploadSourceKind.LEVEL0_UNCOMPRESSED,
        requiresShaderSrgbDecode = needsShaderSrgbDecode,
        estimatedGpuBytes = gpuBytes,
    )
}

/**
 * Usage-aware multi-level studio texture upload helper matching the main world [GpuTextures]
 * pipeline. Uploads all prepared compressed (ASTC/ETC2) or uncompressed (`RG8`/`RGBA8`) mip
 * levels directly via [stagingBufferPool] with strict async callback release and failure cleanup,
 * skipping `Texture.generateMipmaps(engine)` for tangent-space normals, compressed formats, and
 * fallback `RGBA8` sRGB mip chains.
 */
internal fun uploadStudioTexture(
    engine: Engine,
    texData: TextureData,
    colorSpace: TextureColorSpace,
    usage: TextureUsage,
    capabilities: StudioTextureUploadCapabilities,
    stagingBufferPool: DressingRoomStagingBufferPool,
): StudioUploadedTexture<Texture>? {
    if (texData.width <= 0 || texData.height <= 0 || texData.levels.isEmpty()) return null
    return runCatching {
        val plan = resolveStudioTextureUploadPlan(
            texData = texData,
            colorSpace = colorSpace,
            usage = usage,
            capabilities = capabilities,
            isFormatMipmappable = { fmt -> GpuTextures.probeFormatMipmappable(engine, fmt) },
        )
        val tex = Texture.Builder()
            .width(texData.width)
            .height(texData.height)
            .levels(plan.mipPlan.levels)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(plan.internalFormat)
            .usage(Texture.Usage.DEFAULT or plan.mipPlan.usage)
            .build(engine)
        try {
            when (plan.sourceKind) {
                StudioUploadSourceKind.COMPRESSED_LEVELS -> {
                    val compressedType = plan.compressedType!!
                    val levelCount = minOf(plan.mipPlan.levels, texData.levels.size)
                    for (level in 0 until levelCount) {
                        val levelBytes = texData.levels[level]
                        val buf = stagingBufferPool.acquire(levelBytes.size)
                        var handedToFilament = false
                        try {
                            val _ = buf.put(levelBytes)
                            val _ = buf.flip()
                            tex.setImage(
                                engine,
                                level,
                                compressedPixelBufferDescriptor(
                                    buffer = buf,
                                    compressedType = compressedType,
                                    compressedSizeInBytes = levelBytes.size,
                                    callbackExecutor = STUDIO_DIRECT_CALLBACK_EXECUTOR,
                                    callback = Runnable { stagingBufferPool.release(buf) },
                                ),
                            )
                            handedToFilament = true
                        } catch (e: Throwable) {
                            if (!handedToFilament) stagingBufferPool.release(buf)
                            throw e
                        }
                    }
                }

                StudioUploadSourceKind.PREBUILT_UNCOMPRESSED_LEVELS -> {
                    val uploadFormat = plan.uncompressedFormat ?: Texture.Format.RGBA
                    val levelCount = minOf(plan.mipPlan.levels, texData.levels.size)
                    for (level in 0 until levelCount) {
                        val levelBytes = texData.levels[level]
                        uploadStudioStagingLevel(
                            engine = engine,
                            tex = tex,
                            level = level,
                            bytes = levelBytes,
                            format = uploadFormat,
                            stagingBufferPool = stagingBufferPool,
                        )
                    }
                }

                StudioUploadSourceKind.CPU_NORMAL_MIP_CHAIN -> {
                    val topDownLevel0 = if (texData.isTopDown) {
                        texData.levels[0]
                    } else {
                        TextureOps.flipRgbaVertical(texData.levels[0], texData.width, texData.height)
                    }
                    val normalLevels = TextureOps.buildNormalMipChain(
                        rgbaTopDown = topDownLevel0,
                        w = texData.width,
                        h = texData.height,
                        hasAlpha = plan.pixelFormat == TexturePixelFormat.RGBA8,
                    )
                    val uploadFormat = plan.uncompressedFormat ?: Texture.Format.RG
                    val levelCount = minOf(plan.mipPlan.levels, normalLevels.size)
                    for (level in 0 until levelCount) {
                        uploadStudioStagingLevel(
                            engine = engine,
                            tex = tex,
                            level = level,
                            bytes = normalLevels[level],
                            format = uploadFormat,
                            stagingBufferPool = stagingBufferPool,
                        )
                    }
                }

                StudioUploadSourceKind.CPU_SRGB_MIP_CHAIN -> {
                    val srgbLevels = TextureOps.buildSrgbMipChain(
                        rgba = texData.levels[0],
                        w = texData.width,
                        h = texData.height,
                        flipSourceVertically = !texData.isTopDown,
                        packRgb565 = false,
                    )
                    val levelCount = minOf(plan.mipPlan.levels, srgbLevels.size)
                    for (level in 0 until levelCount) {
                        uploadStudioStagingLevel(
                            engine = engine,
                            tex = tex,
                            level = level,
                            bytes = srgbLevels[level],
                            format = Texture.Format.RGBA,
                            stagingBufferPool = stagingBufferPool,
                        )
                    }
                }

                StudioUploadSourceKind.LEVEL0_UNCOMPRESSED -> {
                    val level0 = if (texData.isTopDown) {
                        texData.levels[0]
                    } else {
                        TextureOps.flipRgbaVertical(texData.levels[0], texData.width, texData.height)
                    }
                    uploadStudioStagingLevel(
                        engine = engine,
                        tex = tex,
                        level = 0,
                        bytes = level0,
                        format = Texture.Format.RGBA,
                        stagingBufferPool = stagingBufferPool,
                    )
                    if (plan.mipPlan.generateMipmaps) {
                        tex.generateMipmaps(engine)
                    }
                }
            }
            StudioUploadedTexture(
                texture = tex,
                pixelFormat = plan.pixelFormat,
                gpuBytes = plan.estimatedGpuBytes,
                requiresShaderSrgbDecode = plan.requiresShaderSrgbDecode,
            )
        } catch (e: Throwable) {
            engine.destroyTexture(tex)
            throw e
        }
    }.getOrNull()
}

private fun uploadStudioStagingLevel(
    engine: Engine,
    tex: Texture,
    level: Int,
    bytes: ByteArray,
    format: Texture.Format,
    stagingBufferPool: DressingRoomStagingBufferPool,
) {
    val buf = stagingBufferPool.acquire(bytes.size)
    var handedToFilament = false
    try {
        val _ = buf.put(bytes)
        val _ = buf.flip()
        tex.uploadImage(
            engine,
            level,
            buf,
            format,
            Texture.Type.UBYTE,
            STUDIO_DIRECT_CALLBACK_EXECUTOR,
            Runnable { stagingBufferPool.release(buf) },
        )
        handedToFilament = true
    } catch (e: Throwable) {
        if (!handedToFilament) stagingBufferPool.release(buf)
        throw e
    }
}

/**
 * Legacy single-level RGBA8 upload wrapper kept for source compatibility. Prefer
 * [uploadStudioTexture] for usage-aware compressed/mipmapped uploads.
 */
internal fun uploadStudioRgba8Texture(
    engine: Engine,
    texData: TextureData,
    internalFormat: Texture.InternalFormat,
    stagingBufferPool: DressingRoomStagingBufferPool,
    enableMipmaps: Boolean,
    allowGpuMipmapGeneration: Boolean = enableMipmaps,
): Texture? {
    val colorSpace = if (internalFormat == Texture.InternalFormat.SRGB8_A8) {
        TextureColorSpace.SRGB
    } else {
        TextureColorSpace.LINEAR
    }
    val usage = if (colorSpace == TextureColorSpace.SRGB) {
        TextureUsage.SRGB_COLOR
    } else {
        TextureUsage.LINEAR_DATA
    }
    val capabilities = StudioTextureUploadCapabilities(
        compressionProfile = TextureCompressionProfile.UNCOMPRESSED,
        supportsSrgb8A8 = internalFormat == Texture.InternalFormat.SRGB8_A8,
        allowGpuMipmapGeneration = enableMipmaps && allowGpuMipmapGeneration,
    )
    return uploadStudioTexture(
        engine = engine,
        texData = texData,
        colorSpace = colorSpace,
        usage = usage,
        capabilities = capabilities,
        stagingBufferPool = stagingBufferPool,
    )?.texture
}
