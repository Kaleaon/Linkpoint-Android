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
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Cache key for a CPU-repacked linear `RGBA8` ORM (Occlusion-Roughness-Metallic) texture combining
 * a separate `occlusionTexture` (R) with a `metallicRoughnessTexture` (G, B).
 */
data class OrmRepackKey(
    val mrTextureId: UUID,
    val occlusionTextureId: UUID,
    val targetMaxDimension: Int,
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun OrmRepackKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(mrTextureId) ||
    isDisallowedSplitSpecularTextureId(occlusionTextureId)

/** True when this repacked ORM entry depends on [sourceId] as either its MR or occlusion source. */
fun OrmRepackKey.referencesSourceTexture(sourceId: UUID): Boolean = mrTextureId == sourceId || occlusionTextureId == sourceId

/**
 * True when a separate `occlusionTexture` and `metallicRoughnessTexture` share the exact same UV
 * transform (including both being identity) and can therefore be packed into a single ORM texture
 * sampled through `uMetallicRoughnessMap` (`OCCLUSION_MODE_PACKED_MR_R`).
 */
fun canRepackOrm(
    mrTransform: TextureTransform,
    occlusionTransform: TextureTransform,
): Boolean = mrTransform == occlusionTransform

/**
 * Output of [packOrmRgba]: a bottom-up linear `RGBA8` [TextureData] with:
 * - `R` = `occlusion.r`
 * - `G` = `metallicRoughness.g` (roughness)
 * - `B` = `metallicRoughness.b` (metallic)
 * - `A` = `255`
 */
data class OrmRepackResult(
    val data: TextureData,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving progressive ORM repacking for a material face that specifies a separate
 * `occlusionTexture` alongside `metallicRoughnessTexture`.
 *
 * When [usingPackedOrm] is `true`, both [mrTexture] and [occlusionTexture] point to the cached
 * repacked ORM texture with matching [occlusionTransform], so `LitMaterial.resolveOcclusionMode`
 * automatically selects `OCCLUSION_MODE_PACKED_MR_R` (`1f`) with zero extra fragment samplers.
 */
data class ProgressiveOrmSelection<T>(
    val mrTexture: T?,
    val occlusionTexture: T?,
    val occlusionTransform: TextureTransform,
    val usingPackedOrm: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive ORM repacking resolver for extended PBR faces.
 *
 * Only activates when both [mrTextureId] and [occlusionTextureId] are present, distinct,
 * [occlusionStrength] > 0, and [canRepackOrm] holds for their UV transforms.
 */
fun <T> resolveProgressiveOrm(
    mrTextureId: UUID?,
    mrTransform: TextureTransform,
    occlusionTextureId: UUID?,
    occlusionTransform: TextureTransform,
    occlusionStrength: Float,
    mrTexture: T?,
    occlusionTexture: T?,
    packedOrmTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveOrmSelection<T> {
    val eligible = mrTextureId != null &&
        occlusionTextureId != null &&
        mrTextureId != occlusionTextureId &&
        occlusionStrength > 0f &&
        canRepackOrm(mrTransform, occlusionTransform)
    if (!eligible) {
        return ProgressiveOrmSelection(
            mrTexture = mrTexture,
            occlusionTexture = occlusionTexture,
            occlusionTransform = occlusionTransform,
            usingPackedOrm = false,
            needsPacking = false,
        )
    }
    if (packedOrmTexture != null) {
        val outTransform = packedTransform ?: mrTransform
        return ProgressiveOrmSelection(
            mrTexture = packedOrmTexture,
            occlusionTexture = packedOrmTexture,
            occlusionTransform = outTransform,
            usingPackedOrm = true,
            needsPacking = false,
        )
    }
    return ProgressiveOrmSelection(
        mrTexture = mrTexture,
        occlusionTexture = occlusionTexture,
        occlusionTransform = occlusionTransform,
        usingPackedOrm = false,
        needsPacking = true,
    )
}

/**
 * Pure-Kotlin CPU repacker that combines a separate `occlusionTexture` (`R`) with a
 * `metallicRoughnessTexture` (`G`, `B`) into a single bottom-up linear `RGBA8` ORM texture
 * (`R = occlusion.r`, `G = mr.g`, `B = mr.b`, `A = 255`) with a linear 2x2 box-filter mip chain.
 *
 * - Output dimensions are `(max(mrW, occW), max(mrH, occH))`, proportionally clamped to
 *   [maxDimension], so smaller occlusion or MR maps are smoothly bilinearly resampled onto the
 *   larger map's resolution.
 * - Takes a zero-resample byte-copy fast path when both inputs already match the output
 *   dimensions and are bottom-up.
 */
fun packOrmRgba(
    mrData: TextureData,
    occlusionData: TextureData,
    sharedTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
): OrmRepackResult? {
    val mrStride = mrByteStride(mrData.pixelFormat) ?: return null
    val occStride = occlusionByteStride(occlusionData.pixelFormat) ?: return null
    val mw = mrData.width
    val mh = mrData.height
    val ow = occlusionData.width
    val oh = occlusionData.height
    if (mw <= 0 || mh <= 0 || ow <= 0 || oh <= 0) return null
    val mrSrc = mrData.levels.firstOrNull() ?: return null
    val occSrc = occlusionData.levels.firstOrNull() ?: return null
    if (mrSrc.size < mw * mh * mrStride || occSrc.size < ow * oh * occStride) return null

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = max(mw, ow)
    val rawH = max(mh, oh)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val outRgba = ByteArray(outW * outH * 4)
    val mrExact = mw == outW && mh == outH && !mrData.isTopDown
    val occExact = ow == outW && oh == outH && !occlusionData.isTopDown

    if (mrExact && occExact) {
        var mrOff = 0
        var occOff = 0
        var dstOff = 0
        val pixelCount = outW * outH
        for (p in 0 until pixelCount) {
            outRgba[dstOff] = occSrc[occOff]
            outRgba[dstOff + 1] = mrSrc[mrOff + 1]
            outRgba[dstOff + 2] = mrSrc[mrOff + 2]
            outRgba[dstOff + 3] = 0xFF.toByte()
            mrOff += mrStride
            occOff += occStride
            dstOff += 4
        }
    } else {
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()
        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val dst = (y * outW + x) * 4
                val occR = if (occExact) {
                    occSrc[(y * outW + x) * occStride]
                } else {
                    sampleBilinearChannel(
                        src = occSrc,
                        width = ow,
                        height = oh,
                        stride = occStride,
                        channelOffset = 0,
                        isTopDown = occlusionData.isTopDown,
                        u = u,
                        v = v,
                    )
                }
                val mrG: Byte
                val mrB: Byte
                if (mrExact) {
                    val mIdx = (y * outW + x) * mrStride
                    mrG = mrSrc[mIdx + 1]
                    mrB = mrSrc[mIdx + 2]
                } else {
                    mrG = sampleBilinearChannel(
                        src = mrSrc,
                        width = mw,
                        height = mh,
                        stride = mrStride,
                        channelOffset = 1,
                        isTopDown = mrData.isTopDown,
                        u = u,
                        v = v,
                    )
                    mrB = sampleBilinearChannel(
                        src = mrSrc,
                        width = mw,
                        height = mh,
                        stride = mrStride,
                        channelOffset = 2,
                        isTopDown = mrData.isTopDown,
                        u = u,
                        v = v,
                    )
                }
                outRgba[dst] = occR
                outRgba[dst + 1] = mrG
                outRgba[dst + 2] = mrB
                outRgba[dst + 3] = 0xFF.toByte()
            }
        }
    }

    val levels = if (generateMipChain) {
        buildLinearOrmRgba8MipChain(outRgba, outW, outH)
    } else {
        listOf(outRgba)
    }
    var totalBytes = 0L
    for (level in levels) {
        totalBytes += level.size.toLong()
    }
    val packedData = TextureData(
        width = outW,
        height = outH,
        hasAlpha = false,
        levels = levels,
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(outW, outH),
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = TextureUsage.LINEAR_DATA,
        isTopDown = false,
    )
    return OrmRepackResult(
        data = packedData,
        outputTransform = sharedTransform,
        estimatedBytes = totalBytes,
    )
}

private fun mrByteStride(format: TexturePixelFormat): Int? = when (format) {
    TexturePixelFormat.RGBA8 -> 4
    else -> null
}

private fun occlusionByteStride(format: TexturePixelFormat): Int? = when (format) {
    TexturePixelFormat.RGBA8 -> 4
    TexturePixelFormat.RG8 -> 2
    else -> null
}

private fun sampleBilinearChannel(
    src: ByteArray,
    width: Int,
    height: Int,
    stride: Int,
    channelOffset: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
): Byte {
    val wu = wrapUnitCoord(u)
    val wv = wrapUnitCoord(v)
    val vOriented = if (isTopDown) 1f - wv else wv
    val fx = wu * width - 0.5f
    val fy = vOriented * height - 0.5f
    val x0i = floor(fx.toDouble()).toInt()
    val y0i = floor(fy.toDouble()).toInt()
    val tx = fx - x0i
    val ty = fy - y0i
    val x0 = Math.floorMod(x0i, width)
    val x1 = Math.floorMod(x0i + 1, width)
    val y0 = Math.floorMod(y0i, height)
    val y1 = Math.floorMod(y0i + 1, height)

    val c00 = src[(y0 * width + x0) * stride + channelOffset].toInt() and 0xFF
    val c10 = src[(y0 * width + x1) * stride + channelOffset].toInt() and 0xFF
    val c01 = src[(y1 * width + x0) * stride + channelOffset].toInt() and 0xFF
    val c11 = src[(y1 * width + x1) * stride + channelOffset].toInt() and 0xFF

    val w00 = (1f - tx) * (1f - ty)
    val w10 = tx * (1f - ty)
    val w01 = (1f - tx) * ty
    val w11 = tx * ty

    val blended = c00 * w00 + c10 * w10 + c01 * w01 + c11 * w11
    return blended.roundToInt().coerceIn(0, 255).toByte()
}

private fun buildLinearOrmRgba8MipChain(base: ByteArray, width: Int, height: Int): List<ByteArray> {
    val levels = ArrayList<ByteArray>()
    levels.add(base)
    var cur = base
    var cw = width
    var ch = height
    while (cw > 1 || ch > 1) {
        val nw = max(1, cw / 2)
        val nh = max(1, ch / 2)
        val next = ByteArray(nw * nh * 4)
        for (y in 0 until nh) {
            val y0 = minOf(2 * y, ch - 1)
            val y1 = minOf(2 * y + 1, ch - 1)
            for (x in 0 until nw) {
                val x0 = minOf(2 * x, cw - 1)
                val x1 = minOf(2 * x + 1, cw - 1)
                val i00 = (y0 * cw + x0) * 4
                val i10 = (y0 * cw + x1) * 4
                val i01 = (y1 * cw + x0) * 4
                val i11 = (y1 * cw + x1) * 4
                val dst = (y * nw + x) * 4
                for (c in 0 until 3) {
                    val avg = (
                        (cur[i00 + c].toInt() and 0xFF) +
                            (cur[i10 + c].toInt() and 0xFF) +
                            (cur[i01 + c].toInt() and 0xFF) +
                            (cur[i11 + c].toInt() and 0xFF) + 2
                        ) shr 2
                    next[dst + c] = avg.toByte()
                }
                next[dst + 3] = 0xFF.toByte()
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
 * Thread-safe bounded LRU background cache for CPU-repacked linear `RGBA8` ORM textures
 * (`R = occlusion.r`, `G = mr.g`, `B = mr.b`, `A = 255`).
 */
class OrmRepackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
    workerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers),
) {
    private val delegate = AsyncSplitPackCache<OrmRepackKey, OrmRepackResult>(
        maxEntries = maxEntries,
        maxBytes = maxBytes,
        workerScope = workerScope,
        ownsScope = ownsScope,
        workerPermitLimiter = workerPermitLimiter,
        isDisallowedKey = { it.hasDisallowedTextureId() },
        estimatedBytesOf = { it.estimatedBytes },
    )

    val maxEntries: Int get() = delegate.maxEntries
    val maxBytes: Long get() = delegate.maxBytes
    val maxConcurrentWorkers: Int get() = delegate.maxConcurrentWorkers

    /** Monotonically increasing counter incremented whenever a background repack completes. */
    val readyGeneration: Long get() = delegate.readyGeneration

    val size: Int get() = delegate.size
    val totalBytes: Long get() = delegate.totalBytes

    /** Admitted current-generation work, including active jobs and permit waiters. */
    internal val pendingJobCount: Int get() = delegate.pendingJobCount

    /** Peek a packed ORM result without triggering background work. */
    fun get(key: OrmRepackKey): OrmRepackResult? = delegate.get(key)

    /** Directly insert a pre-packed result (used by tests and synchronous helpers). */
    fun put(key: OrmRepackKey, result: OrmRepackResult): List<OrmRepackKey> = delegate.put(key, result)

    /**
     * Returns the cached [OrmRepackResult] for [key] if resident, or enqueues a single
     * deduplicated background worker job that fetches both uncompressed source textures via
     * [fetchUncompressed], repacks them with [packOrmRgba], and stores the result.
     */
    fun getOrEnqueue(
        key: OrmRepackKey,
        sharedTransform: TextureTransform = TextureTransform(),
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((OrmRepackKey) -> Unit)? = null,
    ): OrmRepackResult? = delegate.getOrEnqueue(key = key, onReady = onReady) { k ->
        val mrData = fetchUncompressed(k.mrTextureId, k.targetMaxDimension)
        val occData = fetchUncompressed(k.occlusionTextureId, k.targetMaxDimension)
        if (mrData != null && occData != null) {
            packOrmRgba(
                mrData = mrData,
                occlusionData = occData,
                sharedTransform = sharedTransform,
                maxDimension = k.targetMaxDimension,
            )
        } else {
            null
        }
    }

    /**
     * Evicts all cached repacked ORM results (and cancels any matching in-flight repack jobs)
     * that reference [sourceId] as either their MR or occlusion texture.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = delegate.evictWhere { it.referencesSourceTexture(sourceId) }

    /** Updates entry and byte limits and immediately evicts eldest entries exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        delegate.resize(newMaxEntries, newMaxBytes)
    }

    /** Evicts cached CPU-repacked results under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        delegate.trimMemory(aggressive)
    }

    /** Adjusts the maximum concurrent packing jobs for [deviceTier]. */
    fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        delegate.updateWorkerConcurrency(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        )
    }

    /** Clears cached results and cancels this cache's stale generation of active/queued jobs. */
    fun clear() {
        delegate.clear()
    }

    /** Cancels background worker scope if owned by this cache and clears entries. */
    fun close() {
        delegate.close()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_BYTES
    }
}
