package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor

internal val DIRECT_FILAMENT_UPLOAD_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

internal data class UploadedFilamentTexture(
    val texture: Texture,
    val gpuBytes: Long,
)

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
 * Builds and uploads a 2D Filament [Texture] from packed uncompressed [TextureData] mip levels
 * (`RGBA8` or `RG8`), returning the created [Texture] and uploaded GPU byte count or `null` when
 * [data] does not match [expectedPixelFormat] or has invalid dimensions.
 */
internal fun uploadPackedFilamentTexture(
    engine: Engine,
    data: TextureData,
    expectedPixelFormat: TexturePixelFormat,
    internalFormat: Texture.InternalFormat,
    uploadFormat: Texture.Format,
    bytesPerPixel: Int,
    stagingPool: NativeBufferPool?,
): UploadedFilamentTexture? {
    if (data.pixelFormat != expectedPixelFormat) return null
    val w = data.width
    val h = data.height
    if (w <= 0 || h <= 0 || data.levels.isEmpty()) return null
    val levelsToUpload = data.levels.size.coerceAtLeast(1)
    val tex = Texture.Builder()
        .width(w)
        .height(h)
        .levels(levelsToUpload)
        .sampler(Texture.Sampler.SAMPLER_2D)
        .format(internalFormat)
        .build(engine)
    var gpuBytes = 0L
    for (level in 0 until levelsToUpload) {
        val lw = data.levelWidth(level)
        val lh = data.levelHeight(level)
        val src = data.levels[level]
        val byteCount = lw * lh * bytesPerPixel
        if (src.size < byteCount) break
        stageAndUploadMipLevel(
            src = src,
            width = lw,
            height = lh,
            bytesPerPixel = bytesPerPixel,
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
        gpuBytes += byteCount.toLong()
    }
    return UploadedFilamentTexture(texture = tex, gpuBytes = gpuBytes)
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
