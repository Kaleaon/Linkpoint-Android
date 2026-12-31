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
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shader channel-mask constants for `uSheenChannelMask` in GLES ES 3.0 extended PBR shaders:
 * bit 0 (`1f`) = sRGB RGB -> `sheenColor`, bit 1 (`2f`) = linear A -> `sheenRoughness`.
 */
object SheenChannelMask {
    const val NONE: Float = 0f
    const val COLOR: Float = 1f
    const val ROUGHNESS: Float = 2f
    const val COLOR_AND_ROUGHNESS: Float = 3f
}

/**
 * Cache key for a CPU-composited `RGBA8` split `KHR_materials_sheen`
 * (`sheenColorTexture` sRGB RGB + `sheenRoughnessTexture` linear A) texture pair.
 */
data class SplitSheenKey(
    val sheenColorTextureId: UUID,
    val sheenColorTransform: TextureTransform,
    val sheenRoughnessTextureId: UUID,
    val sheenRoughnessTransform: TextureTransform,
    val targetMaxDimension: Int,
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun SplitSheenKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(sheenColorTextureId) ||
    isDisallowedSplitSpecularTextureId(sheenRoughnessTextureId)

/** A repeating packed tile is valid for arbitrary UVs only when its baked transforms repeat at unit intervals. */
internal fun canPackSheenTransforms(
    color: TextureTransform,
    roughness: TextureTransform,
): Boolean = color == roughness || (isSheenUnitPeriodicTransform(color) && isSheenUnitPeriodicTransform(roughness))

private fun isSheenUnitPeriodicTransform(transform: TextureTransform): Boolean = transform.rotation == 0f &&
    transform.offsetU.isFinite() &&
    transform.offsetV.isFinite() &&
    transform.scaleU.isFinite() &&
    transform.scaleV.isFinite() &&
    transform.scaleU.toDouble() == floor(transform.scaleU.toDouble()) &&
    transform.scaleV.toDouble() == floor(transform.scaleV.toDouble())

internal fun SplitSheenKey.hasUnsupportedTransforms(): Boolean = !canPackSheenTransforms(sheenColorTransform, sheenRoughnessTransform)

/**
 * Output of [packSplitSheenRgba]: a bottom-up `RGBA8` [TextureData] whose RGB channels come from
 * `sheenColorTexture` (sRGB byte space) and whose A channel comes from `sheenRoughnessTexture`
 * (linear byte space).
 */
data class PackedSheenResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active sheen texture, UV transform, and shader channel mask for a face
 * on GLES ES 3.0 extended PBR shaders.
 */
data class ProgressiveSheenSelection<T>(
    val texture: T?,
    val transform: TextureTransform,
    val channelMask: Float,
    val usingPackedRgba: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive sheen selection for GLES ES 3.0 extended PBR shaders.
 */
fun <T> resolveProgressiveSheen(
    sheenColorTextureId: UUID?,
    sheenColorTransform: TextureTransform,
    sheenRoughnessTextureId: UUID?,
    sheenRoughnessTransform: TextureTransform,
    sheenColorTexture: T?,
    sheenRoughnessTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveSheenSelection<T> {
    val hasColor = sheenColorTextureId != null
    val hasRough = sheenRoughnessTextureId != null
    if (!hasColor && !hasRough) {
        return ProgressiveSheenSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SheenChannelMask.NONE,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    if (hasColor && !hasRough) {
        return ProgressiveSheenSelection(
            texture = sheenColorTexture,
            transform = sheenColorTransform,
            channelMask = if (sheenColorTexture != null) {
                SheenChannelMask.COLOR
            } else {
                SheenChannelMask.NONE
            },
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    if (!hasColor && hasRough) {
        return ProgressiveSheenSelection(
            texture = sheenRoughnessTexture,
            transform = sheenRoughnessTransform,
            channelMask = if (sheenRoughnessTexture != null) {
                SheenChannelMask.ROUGHNESS
            } else {
                SheenChannelMask.NONE
            },
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    if (sheenColorTextureId == sheenRoughnessTextureId && sheenColorTransform == sheenRoughnessTransform) {
        val shared = sheenColorTexture ?: sheenRoughnessTexture
        return ProgressiveSheenSelection(
            texture = shared,
            transform = sheenColorTransform,
            channelMask = if (shared != null) {
                SheenChannelMask.COLOR_AND_ROUGHNESS
            } else {
                SheenChannelMask.NONE
            },
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    val canPack = canPackSheenTransforms(sheenColorTransform, sheenRoughnessTransform)
    return when {
        canPack && packedTexture != null -> ProgressiveSheenSelection(
            texture = packedTexture,
            transform = packedTransform ?: TextureTransform(),
            channelMask = SheenChannelMask.COLOR_AND_ROUGHNESS,
            usingPackedRgba = true,
            needsPacking = false,
        )

        sheenColorTexture != null -> ProgressiveSheenSelection(
            texture = sheenColorTexture,
            transform = sheenColorTransform,
            channelMask = SheenChannelMask.COLOR,
            usingPackedRgba = false,
            needsPacking = canPack,
        )

        sheenRoughnessTexture != null -> ProgressiveSheenSelection(
            texture = sheenRoughnessTexture,
            transform = sheenRoughnessTransform,
            channelMask = SheenChannelMask.ROUGHNESS,
            usingPackedRgba = false,
            needsPacking = canPack,
        )

        else -> ProgressiveSheenSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SheenChannelMask.NONE,
            usingPackedRgba = false,
            needsPacking = canPack,
        )
    }
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_sheen` (`sheenColorTexture` sRGB RGB +
 * `sheenRoughnessTexture` linear A) textures.
 *
 * Packs sRGB RGB from [sheenColorData] and linear A from [sheenRoughnessData] into a single
 * bottom-up `RGBA8` [TextureData] with an sRGB-aware RGB + linear-A box-filter mip chain.
 */
fun packSplitSheenRgba(
    sheenColorData: TextureData,
    sheenRoughnessData: TextureData,
    sheenColorTransform: TextureTransform = TextureTransform(),
    sheenRoughnessTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
): PackedSheenResult? {
    if (!canPackSheenTransforms(sheenColorTransform, sheenRoughnessTransform)) return null
    if (sheenColorData.pixelFormat != TexturePixelFormat.RGBA8 ||
        sheenRoughnessData.pixelFormat != TexturePixelFormat.RGBA8
    ) {
        return null
    }
    val cw = sheenColorData.width
    val ch = sheenColorData.height
    val rw = sheenRoughnessData.width
    val rh = sheenRoughnessData.height
    if (cw <= 0 || ch <= 0 || rw <= 0 || rh <= 0) return null
    val colorSrc = sheenColorData.levels.firstOrNull() ?: return null
    val roughSrc = sheenRoughnessData.levels.firstOrNull() ?: return null
    if (colorSrc.size < cw * ch * 4 || roughSrc.size < rw * rh * 4) return null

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

    val bakeTransforms = sheenColorTransform != sheenRoughnessTransform
    val outRgba = ByteArray(outW * outH * 4)

    if (!bakeTransforms && cw == outW && ch == outH && rw == outW && rh == outH &&
        !sheenColorData.isTopDown && !sheenRoughnessData.isTopDown
    ) {
        val pixelCount = outW * outH
        var off = 0
        for (p in 0 until pixelCount) {
            outRgba[off] = colorSrc[off]
            outRgba[off + 1] = colorSrc[off + 1]
            outRgba[off + 2] = colorSrc[off + 2]
            outRgba[off + 3] = roughSrc[off + 3]
            off += 4
        }
    } else {
        val cCos = cos(sheenColorTransform.rotation.toDouble()).toFloat()
        val cSin = sin(sheenColorTransform.rotation.toDouble()).toFloat()
        val rCos = cos(sheenRoughnessTransform.rotation.toDouble()).toFloat()
        val rSin = sin(sheenRoughnessTransform.rotation.toDouble()).toFloat()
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
                    val su = u * sheenColorTransform.scaleU
                    val sv = v * sheenColorTransform.scaleV
                    cu = su * cCos - sv * cSin + sheenColorTransform.offsetU
                    cv = su * cSin + sv * cCos + sheenColorTransform.offsetV

                    val rsu = u * sheenRoughnessTransform.scaleU
                    val rsv = v * sheenRoughnessTransform.scaleV
                    ru = rsu * rCos - rsv * rSin + sheenRoughnessTransform.offsetU
                    rv = rsu * rSin + rsv * rCos + sheenRoughnessTransform.offsetV
                } else {
                    cu = u
                    cv = v
                    ru = u
                    rv = v
                }
                val dst = (y * outW + x) * 4
                sampleSheenColorBilinear(
                    src = colorSrc,
                    width = cw,
                    height = ch,
                    isTopDown = sheenColorData.isTopDown,
                    u = cu,
                    v = cv,
                    dst = outRgba,
                    dstOffset = dst,
                )
                outRgba[dst + 3] = sampleSheenAlphaBilinear(
                    src = roughSrc,
                    width = rw,
                    height = rh,
                    isTopDown = sheenRoughnessData.isTopDown,
                    u = ru,
                    v = rv,
                ).toByte()
            }
        }
    }

    val levels = if (generateMipChain) {
        buildSheenSrgbRgba8MipChain(outRgba, outW, outH)
    } else {
        listOf(outRgba)
    }
    var totalBytes = 0L
    for (level in levels) {
        totalBytes += level.size.toLong()
    }
    val data = TextureData(
        width = outW,
        height = outH,
        levels = levels,
        hasAlpha = true,
        isTopDown = false,
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = TextureUsage.SRGB_COLOR,
    )
    return PackedSheenResult(
        data = data,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else sheenColorTransform,
        estimatedBytes = totalBytes,
    )
}

private val SHEEN_SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(256) { i ->
    val s = i / 255f
    if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
}

private fun sheenLinearToSrgbByte(linear: Float): Int {
    val c = linear.coerceIn(0f, 1f)
    val s = if (c <= 0.0031308f) {
        c * 12.92f
    } else {
        (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }
    return (s * 255f).roundToInt().coerceIn(0, 255)
}

private fun sampleSheenColorBilinear(
    src: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
    dst: ByteArray,
    dstOffset: Int,
) {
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

    val i00 = (iy0 * width + ix0) * 4
    val i10 = (iy0 * width + ix1) * 4
    val i01 = (iy1 * width + ix0) * 4
    val i11 = (iy1 * width + ix1) * 4

    for (ch in 0 until 3) {
        val c00 = SHEEN_SRGB_TO_LINEAR_LUT[src[i00 + ch].toInt() and 0xFF]
        val c10 = SHEEN_SRGB_TO_LINEAR_LUT[src[i10 + ch].toInt() and 0xFF]
        val c01 = SHEEN_SRGB_TO_LINEAR_LUT[src[i01 + ch].toInt() and 0xFF]
        val c11 = SHEEN_SRGB_TO_LINEAR_LUT[src[i11 + ch].toInt() and 0xFF]
        val top = c00 + (c10 - c00) * tx
        val bot = c01 + (c11 - c01) * tx
        dst[dstOffset + ch] = sheenLinearToSrgbByte(top + (bot - top) * ty).toByte()
    }
}

private fun sampleSheenAlphaBilinear(
    src: ByteArray,
    width: Int,
    height: Int,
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

    val c00 = src[(iy0 * width + ix0) * 4 + 3].toInt() and 0xFF
    val c10 = src[(iy0 * width + ix1) * 4 + 3].toInt() and 0xFF
    val c01 = src[(iy1 * width + ix0) * 4 + 3].toInt() and 0xFF
    val c11 = src[(iy1 * width + ix1) * 4 + 3].toInt() and 0xFF

    val top = c00 + (c10 - c00) * tx
    val bot = c01 + (c11 - c01) * tx
    return (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
}

private fun buildSheenSrgbRgba8MipChain(
    baseRgba: ByteArray,
    width: Int,
    height: Int,
): List<ByteArray> {
    val levels = ArrayList<ByteArray>(12)
    levels.add(baseRgba)
    var cur = baseRgba
    var cw = width
    var ch = height
    while (cw > 1 || ch > 1) {
        val nw = max(1, cw / 2)
        val nh = max(1, ch / 2)
        val next = ByteArray(nw * nh * 4)
        for (y in 0 until nh) {
            val sy0 = (y * 2).coerceAtMost(ch - 1)
            val sy1 = (sy0 + 1).coerceAtMost(ch - 1)
            for (x in 0 until nw) {
                val sx0 = (x * 2).coerceAtMost(cw - 1)
                val sx1 = (sx0 + 1).coerceAtMost(cw - 1)
                val i00 = (sy0 * cw + sx0) * 4
                val i10 = (sy0 * cw + sx1) * 4
                val i01 = (sy1 * cw + sx0) * 4
                val i11 = (sy1 * cw + sx1) * 4
                val dst = (y * nw + x) * 4
                for (chIdx in 0 until 3) {
                    val lin = 0.25f * (
                        SHEEN_SRGB_TO_LINEAR_LUT[cur[i00 + chIdx].toInt() and 0xFF] +
                            SHEEN_SRGB_TO_LINEAR_LUT[cur[i10 + chIdx].toInt() and 0xFF] +
                            SHEEN_SRGB_TO_LINEAR_LUT[cur[i01 + chIdx].toInt() and 0xFF] +
                            SHEEN_SRGB_TO_LINEAR_LUT[cur[i11 + chIdx].toInt() and 0xFF]
                        )
                    next[dst + chIdx] = sheenLinearToSrgbByte(lin).toByte()
                }
                val a = (
                    (cur[i00 + 3].toInt() and 0xFF) +
                        (cur[i10 + 3].toInt() and 0xFF) +
                        (cur[i01 + 3].toInt() and 0xFF) +
                        (cur[i11 + 3].toInt() and 0xFF) + 2
                    ) shr 2
                next[dst + 3] = a.toByte()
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
 * Thread-safe bounded LRU background cache for CPU-packed `RGBA8` split `KHR_materials_sheen`
 * textures (sRGB RGB color + linear A roughness).
 */
class SplitSheenPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
    workerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers),
) {
    private val delegate = AsyncSplitPackCache<SplitSheenKey, PackedSheenResult>(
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

    fun get(key: SplitSheenKey): PackedSheenResult? = delegate.get(key)

    fun put(
        key: SplitSheenKey,
        result: PackedSheenResult,
    ): List<SplitSheenKey> = delegate.put(key, result)

    fun getOrEnqueue(
        key: SplitSheenKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((SplitSheenKey) -> Unit)? = null,
    ): PackedSheenResult? = delegate.getOrEnqueue(key = key, onReady = onReady) { k ->
        val colorData = fetchUncompressed(k.sheenColorTextureId, k.targetMaxDimension)
        val roughData = fetchUncompressed(k.sheenRoughnessTextureId, k.targetMaxDimension)
        if (colorData != null && roughData != null) {
            packSplitSheenRgba(
                sheenColorData = colorData,
                sheenRoughnessData = roughData,
                sheenColorTransform = k.sheenColorTransform,
                sheenRoughnessTransform = k.sheenRoughnessTransform,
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
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES
    }
}
