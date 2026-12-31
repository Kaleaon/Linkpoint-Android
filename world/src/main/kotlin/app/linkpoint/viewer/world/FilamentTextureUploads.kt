package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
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

/** Resolved mip level count, Filament `Texture.Usage` mask, and GPU mipmap-generation flag. */
data class StudioMipPlan(val levels: Int, val usage: Int, val generateMipmaps: Boolean)

fun resolveStudioMipPlan(
    width: Int,
    height: Int,
    internalFormat: Texture.InternalFormat,
    allowGpuMipmapGeneration: Boolean,
    formatMipmappable: Boolean,
): StudioMipPlan {
    val fullLevels = computeMipLevels(width, height)
    val canGenerate = fullLevels > 1 && isUncompressedColorRenderableFormat(internalFormat) &&
        allowGpuMipmapGeneration && formatMipmappable
    return if (canGenerate) {
        StudioMipPlan(fullLevels, Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, generateMipmaps = true)
    } else {
        StudioMipPlan(1, Texture.Usage.DEFAULT, generateMipmaps = false)
    }
}

/**
 * Uploads an RGBA8 studio texture via [stagingBufferPool] with async release and failure cleanup.
 * When [enableMipmaps] is `false`, keeps `levels = 1` without probing or generating mipmaps.
 */
internal fun uploadStudioRgba8Texture(
    engine: Engine,
    texData: TextureData,
    internalFormat: Texture.InternalFormat,
    stagingBufferPool: DressingRoomStagingBufferPool,
    enableMipmaps: Boolean,
    allowGpuMipmapGeneration: Boolean = enableMipmaps,
): Texture? {
    val rgba = texData.levels.firstOrNull() ?: return null
    return runCatching {
        val mipPlan = if (enableMipmaps) {
            val formatMipmappable = runCatching { Texture.isTextureFormatMipmappable(engine, internalFormat) }.getOrDefault(false)
            resolveStudioMipPlan(texData.width, texData.height, internalFormat, allowGpuMipmapGeneration, formatMipmappable)
        } else {
            StudioMipPlan(1, Texture.Usage.DEFAULT, generateMipmaps = false)
        }
        val builder = Texture.Builder()
            .width(texData.width)
            .height(texData.height)
            .levels(mipPlan.levels)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(internalFormat)
        if (enableMipmaps) {
            val _ = builder.usage(Texture.Usage.DEFAULT or mipPlan.usage)
        }
        val tex = builder.build(engine)
        val buf = stagingBufferPool.acquire(rgba.size)
        var handedToFilament = false
        try {
            val _ = buf.put(rgba)
            val _ = buf.flip()
            tex.uploadImage(
                engine,
                0,
                buf,
                Texture.Format.RGBA,
                Texture.Type.UBYTE,
                STUDIO_DIRECT_CALLBACK_EXECUTOR,
                Runnable { stagingBufferPool.release(buf) },
            )
            handedToFilament = true
            if (mipPlan.generateMipmaps) tex.generateMipmaps(engine)
            tex
        } catch (e: Throwable) {
            if (!handedToFilament) stagingBufferPool.release(buf)
            engine.destroyTexture(tex)
            throw e
        }
    }.getOrNull()
}
