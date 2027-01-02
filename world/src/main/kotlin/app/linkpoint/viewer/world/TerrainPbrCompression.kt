package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor
import kotlin.math.log2

internal fun resolveTerrainPbrArrayMipLevels(dim: Int = TERRAIN_PBR_ARRAY_DIMENSION): Int = (floor(log2(dim.coerceAtLeast(1).toDouble())).toInt() + 1).coerceAtLeast(1)

internal fun resolveTerrainPbrArrayMipPlan(
    dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    supportsRgba8Mipmaps: Boolean,
): GpuTextures.Companion.UncompressedMipPlan {
    val requestedLevels = resolveTerrainPbrArrayMipLevels(dim)
    return GpuTextures.resolveUncompressedMipPlan(
        requestedLevels = requestedLevels,
        formatMipmappable = supportsRgba8Mipmaps,
    )
}

/**
 * Resolved per-channel storage formats for the four 4-layer terrain PBR `SAMPLER_2D_ARRAY`
 * textures (`uDetailArray`, `uNormalArray`, `uMrArray`, `uEmissiveArray`).
 */
internal data class TerrainPbrArrayFormatProfile(
    /** Pixel/block format for sRGB color arrays (`uDetailArray`, `uEmissiveArray`). */
    val srgbFormat: TexturePixelFormat,
    /** True when the GPU supports hardware sRGB decoding for [srgbFormat] (`uDetailUse`/`uEmissiveUse = 1f`). */
    val srgbHardwareDecode: Boolean,
    /** Pixel/block format for the linear tangent-space normal array (`uNormalArray`). */
    val normalFormat: TexturePixelFormat,
    /** Pixel/block format for the linear metallic-roughness + occlusion array (`uMrArray`). */
    val mrFormat: TexturePixelFormat,
) {
    val isAnyCompressed: Boolean
        get() = srgbFormat.isCompressed || normalFormat.isCompressed || mrFormat.isCompressed

    companion object {
        fun uncompressed(supportsSrgb8A8: Boolean = false): TerrainPbrArrayFormatProfile = TerrainPbrArrayFormatProfile(
            srgbFormat = TexturePixelFormat.RGBA8,
            srgbHardwareDecode = supportsSrgb8A8,
            normalFormat = TexturePixelFormat.RGBA8,
            mrFormat = TexturePixelFormat.RGBA8,
        )
    }
}

/**
 * Select the highest-priority hardware format profile for the four 4-layer terrain PBR texture
 * arrays:
 * 1. `SRGB8_ALPHA8_ASTC_4x4` / `RGBA_ASTC_4x4` (1.0 B/px, ~75% VRAM reduction for detail,
 *    metallic-roughness, and emissive arrays).
 * 2. `ETC2_EAC_SRGBA8` / `ETC2_EAC_RGBA8` (1.0 B/px, preserving 4-channel `.a` occlusion in
 *    `uMrArray`).
 * 3. `SRGB8_A8` / `RGBA8` uncompressed fallback when block compression or [NativeTextureCompressor]
 *    is unavailable.
 *
 * `uNormalArray` uses 2-channel `EAC_RG11` (1.0 B/px, ~75% VRAM reduction) when
 * [NativeTextureCompressor] and hardware `EAC_RG11` are available, reconstructing Z from `.rg` in
 * `terrain.mat` / `terrain_low.mat`, and falls back to uncompressed `RGBA8` with pre-renormalized
 * tangent-space mipmaps otherwise.
 */
internal fun selectTerrainPbrArrayFormatProfile(
    compressorAvailable: Boolean,
    isSupported: (Texture.InternalFormat) -> Boolean,
    @Suppress("UNUSED_PARAMETER")
    allowEtc2NormalCompression: Boolean = false,
): TerrainPbrArrayFormatProfile {
    val supportsSrgb8A8 = isSupported(Texture.InternalFormat.SRGB8_A8)
    if (!compressorAvailable) {
        return TerrainPbrArrayFormatProfile.uncompressed(supportsSrgb8A8 = supportsSrgb8A8)
    }
    val hasLinearAstc = isSupported(Texture.InternalFormat.RGBA_ASTC_4x4)
    val hasSrgbAstc = isSupported(Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4)
    val hasLinearEtc2 = isSupported(Texture.InternalFormat.ETC2_EAC_RGBA8)
    val hasSrgbEtc2 = isSupported(Texture.InternalFormat.ETC2_EAC_SRGBA8)
    val hasEacRg11 = isSupported(Texture.InternalFormat.EAC_RG11)

    val (srgbFormat, srgbHardwareDecode) = when {
        hasSrgbAstc -> TexturePixelFormat.ASTC_4X4 to true
        hasLinearAstc -> TexturePixelFormat.ASTC_4X4 to false
        hasSrgbEtc2 -> TexturePixelFormat.ETC2_EAC_RGBA8 to true
        hasLinearEtc2 -> TexturePixelFormat.ETC2_EAC_RGBA8 to false
        else -> TexturePixelFormat.RGBA8 to supportsSrgb8A8
    }
    val mrFormat = when {
        hasLinearAstc -> TexturePixelFormat.ASTC_4X4
        hasLinearEtc2 -> TexturePixelFormat.ETC2_EAC_RGBA8
        else -> TexturePixelFormat.RGBA8
    }
    val normalFormat = if (hasEacRg11) TexturePixelFormat.EAC_RG11 else TexturePixelFormat.RGBA8
    return TerrainPbrArrayFormatProfile(
        srgbFormat = srgbFormat,
        srgbHardwareDecode = srgbHardwareDecode,
        normalFormat = normalFormat,
        mrFormat = mrFormat,
    )
}

/** Probe Filament's supported terrain PBR array formats once at startup (safe on JVM tests). */
internal fun probeTerrainPbrArrayFormatProfile(
    engine: Engine,
    compressorAvailable: Boolean = NativeTextureCompressor.isAvailable,
    allowEtc2NormalCompression: Boolean = false,
): TerrainPbrArrayFormatProfile = selectTerrainPbrArrayFormatProfile(
    compressorAvailable = compressorAvailable,
    isSupported = { format -> GpuTextures.probeFormatSupport(engine, format) },
    allowEtc2NormalCompression = allowEtc2NormalCompression,
)

internal fun resolveTerrainSrgbArrayMipmappable(
    supportsSrgb8A8: Boolean,
    supportsSrgb8A8Mipmaps: Boolean,
    supportsRgba8Mipmaps: Boolean,
): Boolean = if (supportsSrgb8A8) supportsSrgb8A8Mipmaps else supportsRgba8Mipmaps

/**
 * Resolve the per-layer `uDetailUse` / `uEmissiveUse` uniform value for `terrain.mat`:
 * - `0f` when no texture is bound to the layer
 * - `1f` when the GPU supports hardware sRGB decoding (`SRGB8_ALPHA8_ASTC_4x4`, `ETC2_EAC_SRGBA8`, or `SRGB8_A8`)
 * - `2f` when the array fell back to a linear format and `terrain.mat` must run `srgbToLinear`.
 */
fun resolveTerrainSrgbUseFlag(
    applied: Boolean,
    supportsSrgb8A8: Boolean,
): Float = when {
    !applied -> 0f
    supportsSrgb8A8 -> 1f
    else -> 2f
}

/**
 * Pure-Kotlin, zero-allocation GPU byte estimate for one square 4-layer RGBA8 / SRGB8_A8
 * mipmapped terrain PBR texture array.
 */
internal fun computeTerrainPbrArrayTextureBytes(
    dim: Int,
    levels: Int,
    layers: Int = 4,
    bytesPerPixel: Int = 4,
): Long {
    if (dim <= 0 || levels <= 0 || layers <= 0 || bytesPerPixel <= 0) return 0L
    var total = 0L
    var size = dim
    var level = 0
    while (level < levels) {
        total += size.toLong() * size.toLong() * bytesPerPixel.toLong() * layers.toLong()
        size = (size shr 1).coerceAtLeast(1)
        level++
    }
    return total
}

/**
 * Pure-Kotlin, zero-allocation GPU byte estimate for one square 4-layer mipmapped terrain PBR
 * texture array in [format] (`RGBA8`, `ASTC_4X4`, `ETC2_EAC_RGBA8`, etc.).
 */
internal fun computeTerrainPbrArrayTextureBytes(
    dim: Int,
    levels: Int,
    format: TexturePixelFormat,
    layers: Int = 4,
): Long {
    if (dim <= 0 || levels <= 0 || layers <= 0) return 0L
    var total = 0L
    var size = dim
    var level = 0
    while (level < levels) {
        total += format.mipLevelBytes(size, size) * layers.toLong()
        size = (size shr 1).coerceAtLeast(1)
        level++
    }
    return total
}

/**
 * One pre-compressed mip level held in a direct staging [ByteBuffer] acquired from a
 * [NativeBufferPool]. Reference-counted so a cached slice can be uploaded to multiple terrain
 * layers concurrently without racing Filament's async completion callback and is recycled back to
 * [pool] exactly once when the cache and all in-flight uploads release it.
 */
internal class PooledMipBuffer(
    val level: Int,
    val width: Int,
    val height: Int,
    val sizeInBytes: Int,
    private val buffer: ByteBuffer,
    private val pool: NativeBufferPool,
) {
    private val refCount = AtomicInteger(1)

    /**
     * Increment reference count and return an independent-cursor duplicate view of the direct
     * staging buffer (`position = 0`, `limit = sizeInBytes`). Returns `null` if already released.
     */
    fun retainDuplicate(): ByteBuffer? {
        while (true) {
            val current = refCount.get()
            if (current <= 0) return null
            if (refCount.compareAndSet(current, current + 1)) {
                val dup = buffer.duplicate().order(ByteOrder.nativeOrder())
                val _ = dup.position(0)
                val _ = dup.limit(sizeInBytes)
                return dup
            }
        }
    }

    /** Decrement reference count and return [buffer] to [pool] when the last reference drops. */
    fun release() {
        while (true) {
            val current = refCount.get()
            if (current <= 0) return
            if (refCount.compareAndSet(current, current - 1)) {
                if (current == 1) {
                    pool.release(buffer)
                }
                return
            }
        }
    }
}

/**
 * Complete compressed mip pyramid for a single `dim x dim` terrain PBR slice, compressed
 * off-thread inside [TerrainPbrSliceCache]'s background worker into pooled direct staging buffers.
 */
internal class CompressedTerrainSlice(
    val dim: Int,
    val format: TexturePixelFormat,
    val mipLevels: List<PooledMipBuffer>,
) {
    fun releaseAll() {
        for (mip in mipLevels) {
            mip.release()
        }
    }
}

/**
 * Build a full `RGBA8` pre-renormalized tangent-space normal mip chain for a `dim x dim` terrain
 * slice, preferring the native C++ compressor when available and falling back to pure-Kotlin
 * [TextureOps.buildNormalMipChain] (`hasAlpha = true`).
 */
internal fun buildTerrainNormalMipChain(
    rgbaTopDown: ByteArray,
    dim: Int,
    blockCompressor: TextureBlockCompressor? = null,
): List<ByteArray> {
    val expectedLevels = resolveTerrainPbrArrayMipLevels(dim)
    val nativeLevels = blockCompressor?.compressMipChain(
        rgbaTopDown = rgbaTopDown,
        width = dim,
        height = dim,
        format = TexturePixelFormat.RGBA8,
        usage = TextureUsage.TANGENT_NORMAL,
    )
    if (nativeLevels != null && nativeLevels.size == expectedLevels) {
        return nativeLevels
    }
    return TextureOps.buildNormalMipChain(
        rgbaTopDown = rgbaTopDown,
        w = dim,
        h = dim,
        hasAlpha = true,
    )
}

/** Prepared terrain slice payload ready for render-thread upload into a 2D-array layer. */
internal sealed interface TerrainPreparedSlice {
    val dim: Int
    val format: TexturePixelFormat

    class Uncompressed(
        override val dim: Int,
        val rgba: ByteArray,
        val mipLevels: List<ByteArray>? = null,
    ) : TerrainPreparedSlice {
        override val format: TexturePixelFormat get() = TexturePixelFormat.RGBA8
    }

    class UncompressedMipChain(
        val slice: CompressedTerrainSlice,
    ) : TerrainPreparedSlice {
        override val dim: Int get() = slice.dim
        override val format: TexturePixelFormat get() = TexturePixelFormat.RGBA8
    }

    class Compressed(
        val slice: CompressedTerrainSlice,
    ) : TerrainPreparedSlice {
        override val dim: Int get() = slice.dim
        override val format: TexturePixelFormat get() = slice.format
    }
}

internal fun compositeMrOcclusionRgba(
    mrRgba: ByteArray?,
    occRgba: ByteArray?,
    dim: Int,
): ByteArray {
    val expectedBytes = dim * dim * 4
    val mr = mrRgba?.takeIf { it.size == expectedBytes }
    val occ = occRgba?.takeIf { it.size == expectedBytes }
    if (occ == null && mr != null) return mr
    val out = ByteArray(expectedBytes)
    val white = 0xFF.toByte()
    val pixelCount = dim * dim
    for (p in 0 until pixelCount) {
        val base = p * 4
        out[base] = mr?.get(base) ?: white
        out[base + 1] = mr?.get(base + 1) ?: white
        out[base + 2] = mr?.get(base + 2) ?: white
        out[base + 3] = occ?.get(base) ?: white
    }
    return out
}

internal data class PreparedTerrainSliceKey(
    val id: UUID?,
    val companionOccId: UUID?,
    val format: TexturePixelFormat,
    val usage: TextureUsage,
)
