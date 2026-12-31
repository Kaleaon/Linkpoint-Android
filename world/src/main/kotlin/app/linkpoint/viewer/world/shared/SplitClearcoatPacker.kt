package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.UUID
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shader channel-mask constants for `uClearcoatChannelMask` in GLES ES 3.0 extended PBR shaders:
 * bit 0 (`1f`) = R -> `clearCoat`, bit 1 (`2f`) = G -> `clearCoatRoughness`.
 */
object ClearcoatChannelMask {
    const val NONE: Float = 0f
    const val CLEARCOAT: Float = 1f
    const val ROUGHNESS: Float = 2f
    const val CLEARCOAT_AND_ROUGHNESS: Float = 3f
}

/**
 * Cache key for a CPU-composited linear `RG8` split `KHR_materials_clearcoat`
 * (`clearcoatTexture` R + `clearcoatRoughnessTexture` G) texture pair.
 */
data class SplitClearcoatKey(
    val clearcoatTextureId: UUID,
    val clearcoatTransform: TextureTransform,
    val clearcoatRoughnessTextureId: UUID,
    val clearcoatRoughnessTransform: TextureTransform,
    val targetMaxDimension: Int,
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun SplitClearcoatKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(clearcoatTextureId) ||
    isDisallowedSplitSpecularTextureId(clearcoatRoughnessTextureId)

/** A repeating packed tile is valid for arbitrary UVs only when its baked transforms repeat at unit intervals. */
internal fun canPackClearcoatTransforms(
    clearcoat: TextureTransform,
    roughness: TextureTransform,
): Boolean = clearcoat == roughness || (isClearcoatUnitPeriodicTransform(clearcoat) && isClearcoatUnitPeriodicTransform(roughness))

private fun isClearcoatUnitPeriodicTransform(transform: TextureTransform): Boolean = transform.rotation == 0f &&
    transform.offsetU.isFinite() &&
    transform.offsetV.isFinite() &&
    transform.scaleU.isFinite() &&
    transform.scaleV.isFinite() &&
    transform.scaleU.toDouble() == floor(transform.scaleU.toDouble()) &&
    transform.scaleV.toDouble() == floor(transform.scaleV.toDouble())

internal fun SplitClearcoatKey.hasUnsupportedTransforms(): Boolean = !canPackClearcoatTransforms(clearcoatTransform, clearcoatRoughnessTransform)

/**
 * Output of [packSplitClearcoatRg]: a bottom-up linear `RG8` [TextureData] whose R channel comes
 * from `clearcoatTexture` and whose G channel comes from `clearcoatRoughnessTexture`.
 */
data class PackedClearcoatResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active clearcoat texture, UV transform, and shader channel mask for a
 * face on GLES ES 3.0 extended PBR shaders.
 *
 * - When only one slot is populated or both slots reference the same UUID (shared RG texture),
 *   binds the source texture directly with zero CPU compositing.
 * - When two distinct UUIDs are populated, binds the cached packed linear RG8 texture when ready
 *   (`mask = 3f`), or falls back progressively to whichever source texture is already resident
 *   while signaling [needsPacking] so callers can enqueue background compositing.
 */
data class ProgressiveClearcoatSelection<T>(
    val texture: T?,
    val transform: TextureTransform,
    val channelMask: Float,
    val usingPackedRg: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive clearcoat selection for GLES ES 3.0 extended PBR shaders.
 */
fun <T> resolveProgressiveClearcoat(
    clearcoatTextureId: UUID?,
    clearcoatTransform: TextureTransform,
    clearcoatRoughnessTextureId: UUID?,
    clearcoatRoughnessTransform: TextureTransform,
    clearcoatTexture: T?,
    clearcoatRoughnessTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveClearcoatSelection<T> {
    val hasCc = clearcoatTextureId != null
    val hasRough = clearcoatRoughnessTextureId != null
    if (!hasCc && !hasRough) {
        return ProgressiveClearcoatSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = ClearcoatChannelMask.NONE,
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (hasCc && !hasRough) {
        return ProgressiveClearcoatSelection(
            texture = clearcoatTexture,
            transform = clearcoatTransform,
            channelMask = if (clearcoatTexture != null) {
                ClearcoatChannelMask.CLEARCOAT
            } else {
                ClearcoatChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (!hasCc && hasRough) {
        return ProgressiveClearcoatSelection(
            texture = clearcoatRoughnessTexture,
            transform = clearcoatRoughnessTransform,
            channelMask = if (clearcoatRoughnessTexture != null) {
                ClearcoatChannelMask.ROUGHNESS
            } else {
                ClearcoatChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (clearcoatTextureId == clearcoatRoughnessTextureId && clearcoatTransform == clearcoatRoughnessTransform) {
        val shared = clearcoatTexture ?: clearcoatRoughnessTexture
        return ProgressiveClearcoatSelection(
            texture = shared,
            transform = clearcoatTransform,
            channelMask = if (shared != null) {
                ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS
            } else {
                ClearcoatChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    val canPack = canPackClearcoatTransforms(clearcoatTransform, clearcoatRoughnessTransform)
    return when {
        canPack && packedTexture != null -> ProgressiveClearcoatSelection(
            texture = packedTexture,
            transform = packedTransform ?: TextureTransform(),
            channelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS,
            usingPackedRg = true,
            needsPacking = false,
        )

        clearcoatTexture != null -> ProgressiveClearcoatSelection(
            texture = clearcoatTexture,
            transform = clearcoatTransform,
            channelMask = ClearcoatChannelMask.CLEARCOAT,
            usingPackedRg = false,
            needsPacking = canPack,
        )

        clearcoatRoughnessTexture != null -> ProgressiveClearcoatSelection(
            texture = clearcoatRoughnessTexture,
            transform = clearcoatRoughnessTransform,
            channelMask = ClearcoatChannelMask.ROUGHNESS,
            usingPackedRg = false,
            needsPacking = canPack,
        )

        else -> ProgressiveClearcoatSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = ClearcoatChannelMask.NONE,
            usingPackedRg = false,
            needsPacking = canPack,
        )
    }
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_clearcoat` (R) +
 * `clearcoatRoughnessTexture` (G) textures.
 *
 * Packs linear R from [clearcoatData] and linear G from [clearcoatRoughnessData] into a single
 * bottom-up `RG8` [TextureData] with a linear box-filter mip chain.
 */
fun packSplitClearcoatRg(
    clearcoatData: TextureData,
    clearcoatRoughnessData: TextureData,
    clearcoatTransform: TextureTransform = TextureTransform(),
    clearcoatRoughnessTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
): PackedClearcoatResult? {
    if (!canPackClearcoatTransforms(clearcoatTransform, clearcoatRoughnessTransform)) return null
    val ccStride = clearcoatPixelByteStride(clearcoatData.pixelFormat) ?: return null
    val roughStride = clearcoatPixelByteStride(clearcoatRoughnessData.pixelFormat) ?: return null
    val cw = clearcoatData.width
    val ch = clearcoatData.height
    val rw = clearcoatRoughnessData.width
    val rh = clearcoatRoughnessData.height
    if (cw <= 0 || ch <= 0 || rw <= 0 || rh <= 0) return null
    val ccSrc = clearcoatData.levels.firstOrNull() ?: return null
    val roughSrc = clearcoatRoughnessData.levels.firstOrNull() ?: return null
    if (ccSrc.size < cw * ch * ccStride || roughSrc.size < rw * rh * roughStride) return null

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = max(cw, rw)
    val rawH = max(ch, rh)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val bakeTransforms = clearcoatTransform != clearcoatRoughnessTransform
    val outRg = ByteArray(outW * outH * 2)

    if (!bakeTransforms && cw == outW && ch == outH && rw == outW && rh == outH &&
        !clearcoatData.isTopDown && !clearcoatRoughnessData.isTopDown
    ) {
        var cOff = 0
        var rOff = 0
        var oOff = 0
        val pixelCount = outW * outH
        for (p in 0 until pixelCount) {
            outRg[oOff] = ccSrc[cOff]
            outRg[oOff + 1] = roughSrc[rOff + 1]
            cOff += ccStride
            rOff += roughStride
            oOff += 2
        }
    } else {
        val ccCos = cos(clearcoatTransform.rotation.toDouble()).toFloat()
        val ccSin = sin(clearcoatTransform.rotation.toDouble()).toFloat()
        val roughCos = cos(clearcoatRoughnessTransform.rotation.toDouble()).toFloat()
        val roughSin = sin(clearcoatRoughnessTransform.rotation.toDouble()).toFloat()
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()

        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val cu: Float
                val cv: Float
                val ru: Float
                val rv: Float
                if (bakeTransforms) {
                    val su = u * clearcoatTransform.scaleU
                    val sv = v * clearcoatTransform.scaleV
                    cu = su * ccCos - sv * ccSin + clearcoatTransform.offsetU
                    cv = su * ccSin + sv * ccCos + clearcoatTransform.offsetV

                    val rsu = u * clearcoatRoughnessTransform.scaleU
                    val rsv = v * clearcoatRoughnessTransform.scaleV
                    ru = rsu * roughCos - rsv * roughSin + clearcoatRoughnessTransform.offsetU
                    rv = rsu * roughSin + rsv * roughCos + clearcoatRoughnessTransform.offsetV
                } else {
                    cu = u
                    cv = v
                    ru = u
                    rv = v
                }
                val r = sampleClearcoatChannelBilinear(
                    src = ccSrc,
                    width = cw,
                    height = ch,
                    stride = ccStride,
                    channelOffset = 0,
                    isTopDown = clearcoatData.isTopDown,
                    u = cu,
                    v = cv,
                )
                val g = sampleClearcoatChannelBilinear(
                    src = roughSrc,
                    width = rw,
                    height = rh,
                    stride = roughStride,
                    channelOffset = 1,
                    isTopDown = clearcoatRoughnessData.isTopDown,
                    u = ru,
                    v = rv,
                )
                val dst = (y * outW + x) * 2
                outRg[dst] = r.toByte()
                outRg[dst + 1] = g.toByte()
            }
        }
    }

    val levels = if (generateMipChain) {
        buildClearcoatLinearRg8MipChain(outRg, outW, outH)
    } else {
        listOf(outRg)
    }
    var totalBytes = 0L
    for (level in levels) {
        totalBytes += level.size.toLong()
    }
    val data = TextureData(
        width = outW,
        height = outH,
        levels = levels,
        hasAlpha = false,
        isTopDown = false,
        pixelFormat = TexturePixelFormat.RG8,
        usage = TextureUsage.LINEAR_DATA,
    )
    return PackedClearcoatResult(
        data = data,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else clearcoatTransform,
        estimatedBytes = totalBytes,
    )
}

private fun clearcoatPixelByteStride(format: TexturePixelFormat): Int? = when (format) {
    TexturePixelFormat.RGBA8 -> 4
    TexturePixelFormat.RG8 -> 2
    else -> null
}

private fun sampleClearcoatChannelBilinear(
    src: ByteArray,
    width: Int,
    height: Int,
    stride: Int,
    channelOffset: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
): Int {
    val wu = u - floor(u.toDouble()).toFloat()
    val wv = v - floor(v.toDouble()).toFloat()
    val fx = wu * width.toFloat() - 0.5f
    val fy = (if (isTopDown) 1f - wv else wv) * height.toFloat() - 0.5f
    val x0 = floor(fx.toDouble()).toInt()
    val y0 = floor(fy.toDouble()).toInt()
    val tx = fx - x0.toFloat()
    val ty = fy - y0.toFloat()
    val ix0 = ((x0 % width) + width) % width
    val ix1 = (ix0 + 1) % width
    val iy0 = ((y0 % height) + height) % height
    val iy1 = (iy0 + 1) % height

    val c00 = src[(iy0 * width + ix0) * stride + channelOffset].toInt() and 0xFF
    val c10 = src[(iy0 * width + ix1) * stride + channelOffset].toInt() and 0xFF
    val c01 = src[(iy1 * width + ix0) * stride + channelOffset].toInt() and 0xFF
    val c11 = src[(iy1 * width + ix1) * stride + channelOffset].toInt() and 0xFF

    val top = c00 + (c10 - c00) * tx
    val bot = c01 + (c11 - c01) * tx
    return (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
}

private fun buildClearcoatLinearRg8MipChain(
    baseRg: ByteArray,
    width: Int,
    height: Int,
): List<ByteArray> {
    val levels = ArrayList<ByteArray>(12)
    levels.add(baseRg)
    var cur = baseRg
    var cw = width
    var ch = height
    while (cw > 1 || ch > 1) {
        val nw = max(1, cw / 2)
        val nh = max(1, ch / 2)
        val next = ByteArray(nw * nh * 2)
        for (y in 0 until nh) {
            val sy0 = (y * 2).coerceAtMost(ch - 1)
            val sy1 = (sy0 + 1).coerceAtMost(ch - 1)
            for (x in 0 until nw) {
                val sx0 = (x * 2).coerceAtMost(cw - 1)
                val sx1 = (sx0 + 1).coerceAtMost(cw - 1)
                val i00 = (sy0 * cw + sx0) * 2
                val i10 = (sy0 * cw + sx1) * 2
                val i01 = (sy1 * cw + sx0) * 2
                val i11 = (sy1 * cw + sx1) * 2
                val r = (
                    (cur[i00].toInt() and 0xFF) +
                        (cur[i10].toInt() and 0xFF) +
                        (cur[i01].toInt() and 0xFF) +
                        (cur[i11].toInt() and 0xFF) + 2
                    ) shr 2
                val g = (
                    (cur[i00 + 1].toInt() and 0xFF) +
                        (cur[i10 + 1].toInt() and 0xFF) +
                        (cur[i01 + 1].toInt() and 0xFF) +
                        (cur[i11 + 1].toInt() and 0xFF) + 2
                    ) shr 2
                val dst = (y * nw + x) * 2
                next[dst] = r.toByte()
                next[dst + 1] = g.toByte()
            }
        }
        levels.add(next)
        cur = next
        cw = nw
        ch = nh
    }
    return levels
}

/**
 * Thread-safe bounded LRU background cache for CPU-packed linear `RG8` split
 * `KHR_materials_clearcoat` textures.
 */
class SplitClearcoatPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
    workerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers),
) {
    private val delegate = AsyncSplitPackCache<SplitClearcoatKey, PackedClearcoatResult>(
        maxEntries = maxEntries,
        maxBytes = maxBytes,
        workerScope = workerScope,
        ownsScope = ownsScope,
        workerPermitLimiter = workerPermitLimiter,
        isDisallowedKey = { it.hasDisallowedTextureId() || it.hasUnsupportedTransforms() },
        estimatedBytesOf = { it.estimatedBytes },
    )

    val maxEntries: Int get() = delegate.maxEntries
    val maxBytes: Long get() = delegate.maxBytes
    val maxConcurrentWorkers: Int get() = delegate.maxConcurrentWorkers
    val readyGeneration: Long get() = delegate.readyGeneration
    val size: Int get() = delegate.size
    val totalBytes: Long get() = delegate.totalBytes
    internal val pendingJobCount: Int get() = delegate.pendingJobCount

    fun get(key: SplitClearcoatKey): PackedClearcoatResult? = delegate.get(key)

    fun put(
        key: SplitClearcoatKey,
        result: PackedClearcoatResult,
    ): List<SplitClearcoatKey> = delegate.put(key, result)

    fun getOrEnqueue(
        key: SplitClearcoatKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((SplitClearcoatKey) -> Unit)? = null,
    ): PackedClearcoatResult? = delegate.getOrEnqueue(key = key, onReady = onReady) { k ->
        val ccData = fetchUncompressed(k.clearcoatTextureId, k.targetMaxDimension)
        val roughData = fetchUncompressed(k.clearcoatRoughnessTextureId, k.targetMaxDimension)
        if (ccData != null && roughData != null) {
            packSplitClearcoatRg(
                clearcoatData = ccData,
                clearcoatRoughnessData = roughData,
                clearcoatTransform = k.clearcoatTransform,
                clearcoatRoughnessTransform = k.clearcoatRoughnessTransform,
                maxDimension = k.targetMaxDimension,
            )
        } else {
            null
        }
    }

    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        delegate.resize(newMaxEntries, newMaxBytes)
    }

    fun trimMemory(aggressive: Boolean) {
        delegate.trimMemory(aggressive)
    }

    fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        delegate.updateWorkerConcurrency(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        )
    }

    fun clear() {
        delegate.clear()
    }

    fun close() {
        delegate.close()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_BYTES
    }
}
