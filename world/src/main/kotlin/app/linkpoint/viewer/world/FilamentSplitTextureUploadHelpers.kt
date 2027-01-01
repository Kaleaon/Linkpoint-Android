package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.isSupportedSyntheticPbrCompressedFormat
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor

internal val DIRECT_FILAMENT_UPLOAD_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

internal data class UploadedFilamentTexture(
    val texture: Texture,
    val gpuBytes: Long,
    val requiresShaderSrgbDecode: Boolean = false,
)

/**
 * Pure-Kotlin upload plan for a packed synthetic PBR [TextureData], capturing the resolved
 * Filament [internalFormat], optional [compressedType], shader sRGB decode requirement, and exact
 * GPU byte size across all mip levels.
 */
internal data class PackedFilamentUploadPlan(
    val width: Int,
    val height: Int,
    val levelCount: Int,
    val internalFormat: Texture.InternalFormat,
    val compressedType: Texture.CompressedType?,
    val uploadFormat: Texture.Format?,
    val bytesPerPixel: Int,
    val requiresShaderSrgbDecode: Boolean,
    val gpuBytes: Long,
) {
    val isCompressed: Boolean get() = compressedType != null
}

/**
 * Resolves the Filament texture format, compressed upload type (if any), shader sRGB decode flag,
 * and exact GPU mip-chain byte count for a packed synthetic PBR [TextureData].
 *
 * Accepts either hardware-compressed top-down `ASTC_4X4` / `ETC2_EAC_RGBA8` mip chains or
 * uncompressed [expectedUncompressedFormat] (`RGBA8` or `RG8`) mip chains.
 */
internal fun resolvePackedFilamentUploadPlan(
    data: TextureData,
    expectedUncompressedFormat: TexturePixelFormat,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    isSrgbSupported: (TexturePixelFormat) -> Boolean = { false },
): PackedFilamentUploadPlan? {
    val w = data.width
    val h = data.height
    if (w <= 0 || h <= 0 || data.levels.isEmpty()) return null

    if (data.pixelFormat.isCompressed) {
        if (!isSupportedSyntheticPbrCompressedFormat(data.pixelFormat) || !data.isTopDown) return null
        val internalFormat = GpuTextures.filamentInternalFormat(data.pixelFormat, colorSpace, isSrgbSupported)
        val compressedType = GpuTextures.filamentCompressedType(data.pixelFormat, colorSpace, isSrgbSupported)
            ?: return null
        val requiresShaderSrgbDecode = GpuTextures.requiresShaderSrgbDecode(colorSpace, internalFormat)
        var gpuBytes = 0L
        for (level in data.levels.indices) {
            val lw = data.levelWidth(level)
            val lh = data.levelHeight(level)
            val expectedBytes = data.pixelFormat.mipLevelBytes(lw, lh)
            if (data.levels[level].size.toLong() != expectedBytes) return null
            gpuBytes += expectedBytes
        }
        return PackedFilamentUploadPlan(
            width = w,
            height = h,
            levelCount = data.levels.size,
            internalFormat = internalFormat,
            compressedType = compressedType,
            uploadFormat = null,
            bytesPerPixel = 0,
            requiresShaderSrgbDecode = requiresShaderSrgbDecode,
            gpuBytes = gpuBytes,
        )
    }

    if (data.pixelFormat != expectedUncompressedFormat) return null
    val internalFormat = GpuTextures.filamentInternalFormat(data.pixelFormat, colorSpace, isSrgbSupported)
    val requiresShaderSrgbDecode = GpuTextures.requiresShaderSrgbDecode(colorSpace, internalFormat)
    val uploadFormat = if (data.pixelFormat == TexturePixelFormat.RG8) Texture.Format.RG else Texture.Format.RGBA
    val bytesPerPixel = if (data.pixelFormat == TexturePixelFormat.RG8) 2 else 4
    var gpuBytes = 0L
    var uploadLevels = 0
    for (level in data.levels.indices) {
        val lw = data.levelWidth(level)
        val lh = data.levelHeight(level)
        val expectedBytes = data.pixelFormat.mipLevelBytes(lw, lh)
        if (data.levels[level].size.toLong() < expectedBytes) break
        gpuBytes += expectedBytes
        uploadLevels++
    }
    if (uploadLevels <= 0) return null
    return PackedFilamentUploadPlan(
        width = w,
        height = h,
        levelCount = uploadLevels,
        internalFormat = internalFormat,
        compressedType = null,
        uploadFormat = uploadFormat,
        bytesPerPixel = bytesPerPixel,
        requiresShaderSrgbDecode = requiresShaderSrgbDecode,
        gpuBytes = gpuBytes,
    )
}

/**
 * Copies a single uncompressed mip level (`bytesPerPixel` = 4 for `RGBA8`, 2 for `RG8`) into a
 * direct buffer borrowed from [stagingPool] (when provided) and passes it to [upload] with a
 * completion callback that returns the slab to [stagingPool]. Releases the acquired slab
 * immediately if [upload] throws before callback registration.
 */
internal inline fun stageAndUploadMipLevel(
    src: ByteArray,
    width: Int,
    height: Int,
    bytesPerPixel: Int,
    isTopDown: Boolean,
    stagingPool: NativeBufferPool?,
    upload: (buffer: ByteBuffer, callbackExecutor: Executor?, callback: Runnable?) -> Unit,
) {
    val byteCount = width * height * bytesPerPixel
    val raw = stagingPool?.acquire(byteCount)
        ?: ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
    try {
        val buf = if (isTopDown) {
            raw.put(src, 0, byteCount)
        } else {
            val rowBytes = width * bytesPerPixel
            var cursor = raw
            for (y in height - 1 downTo 0) {
                cursor = cursor.put(src, y * rowBytes, rowBytes)
            }
            cursor
        }
        val _ = buf.flip()
        if (stagingPool != null) {
            upload(buf, DIRECT_FILAMENT_UPLOAD_CALLBACK_EXECUTOR, Runnable { stagingPool.release(buf) })
        } else {
            upload(buf, null, null)
        }
    } catch (err: Throwable) {
        stagingPool?.release(raw)
        throw err
    }
}

/**
 * Builds and uploads a 2D Filament [Texture] from packed [TextureData] mip levels — either
 * pre-compressed top-down `ASTC_4X4` / `ETC2_EAC_RGBA8` blocks uploaded via `Texture.CompressedType`
 * (zero render-thread compression or row-flipping, no `generateMipmaps`) or uncompressed
 * [expectedUncompressedFormat] (`RGBA8` / `RG8`) levels uploaded via `Texture.Type.UBYTE`.
 */
internal fun uploadPackedFilamentTexture(
    engine: Engine,
    data: TextureData,
    expectedUncompressedFormat: TexturePixelFormat,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    isSrgbSupported: (TexturePixelFormat) -> Boolean = { false },
    stagingPool: NativeBufferPool?,
): UploadedFilamentTexture? {
    val plan = resolvePackedFilamentUploadPlan(
        data = data,
        expectedUncompressedFormat = expectedUncompressedFormat,
        colorSpace = colorSpace,
        isSrgbSupported = isSrgbSupported,
    ) ?: return null

    val tex = Texture.Builder()
        .width(plan.width)
        .height(plan.height)
        .levels(plan.levelCount)
        .sampler(Texture.Sampler.SAMPLER_2D)
        .format(plan.internalFormat)
        .usage(Texture.Usage.DEFAULT)
        .build(engine)

    val compressedType = plan.compressedType
    if (compressedType != null) {
        try {
            for (level in 0 until plan.levelCount) {
                val src = data.levels[level]
                val descriptor = if (stagingPool != null) {
                    GpuTextures.createCompressedLevelDescriptor(src, compressedType, stagingPool)
                } else {
                    val buf = ByteBuffer.allocateDirect(src.size).order(ByteOrder.nativeOrder())
                    val _ = buf.put(src)
                    val _ = buf.flip()
                    compressedPixelBufferDescriptor(
                        buffer = buf,
                        compressedType = compressedType,
                        compressedSizeInBytes = src.size,
                    )
                }
                try {
                    tex.setImage(engine, level, descriptor)
                } catch (err: Throwable) {
                    if (stagingPool != null) {
                        stagingPool.release(descriptor.storage as? ByteBuffer)
                    }
                    throw err
                }
            }
        } catch (err: Throwable) {
            try {
                engine.destroyTexture(tex)
            } catch (_: Throwable) {
                // Ignore cleanup failure while propagating upload error.
            }
            throw err
        }
        return UploadedFilamentTexture(
            texture = tex,
            gpuBytes = plan.gpuBytes,
            requiresShaderSrgbDecode = plan.requiresShaderSrgbDecode,
        )
    }

    val uploadFormat = plan.uploadFormat ?: return null
    try {
        for (level in 0 until plan.levelCount) {
            val lw = data.levelWidth(level)
            val lh = data.levelHeight(level)
            val src = data.levels[level]
            stageAndUploadMipLevel(
                src = src,
                width = lw,
                height = lh,
                bytesPerPixel = plan.bytesPerPixel,
                isTopDown = data.isTopDown,
                stagingPool = stagingPool,
            ) { buf, callbackExecutor, callback ->
                tex.uploadImage(
                    engine = engine,
                    level = level,
                    buffer = buf,
                    format = uploadFormat,
                    type = Texture.Type.UBYTE,
                    callbackExecutor = callbackExecutor,
                    callback = callback,
                )
            }
        }
    } catch (err: Throwable) {
        try {
            engine.destroyTexture(tex)
        } catch (_: Throwable) {
            // Ignore cleanup failure while propagating upload error.
        }
        throw err
    }
    return UploadedFilamentTexture(
        texture = tex,
        gpuBytes = plan.gpuBytes,
        requiresShaderSrgbDecode = plan.requiresShaderSrgbDecode,
    )
}

/**
 * Destroys a Filament [Texture] either via [textureDestroyer] (immediately on teardown or enqueued
 * for deferred disposal during active rendering) or directly on [engine].
 */
internal fun destroyFilamentTexture(
    engine: Engine,
    textureDestroyer: FilamentTextureDestroyer?,
    tex: Texture,
    immediate: Boolean,
) {
    if (textureDestroyer != null) {
        if (immediate) {
            textureDestroyer.destroyImmediately(tex)
        } else {
            textureDestroyer.enqueue(tex)
        }
    } else {
        try {
            engine.destroyTexture(tex)
        } catch (_: Throwable) {
            // Ignore teardown errors when destroying textures directly.
        }
    }
}
