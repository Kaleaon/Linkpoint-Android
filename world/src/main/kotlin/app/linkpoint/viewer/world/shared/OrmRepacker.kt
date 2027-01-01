package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureBlockCompressor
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
 * Cache key for a CPU-repacked linear `RGBA8` ORM (Occlusion-Roughness-Metallic) texture combining
 * a separate `occlusionTexture` (R) with an optional `metallicRoughnessTexture` (G, B), including
 * each source's `KHR_texture_transform` so differing UV transforms never collide in cache.
 */
data class OrmRepackKey(
    val mrTextureId: UUID?,
    val occlusionTextureId: UUID,
    val targetMaxDimension: Int,
    val mrTransform: TextureTransform = TextureTransform(),
    val occlusionTransform: TextureTransform = TextureTransform(),
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun OrmRepackKey.hasDisallowedTextureId(): Boolean = (mrTextureId != null && isDisallowedSplitSpecularTextureId(mrTextureId)) ||
    isDisallowedSplitSpecularTextureId(occlusionTextureId)

/** True when this repacked ORM entry depends on [sourceId] as either its MR or occlusion source. */
fun OrmRepackKey.referencesSourceTexture(sourceId: UUID): Boolean = mrTextureId == sourceId || occlusionTextureId == sourceId

/**
 * True when a separate `occlusionTexture` and `metallicRoughnessTexture` share the exact same UV
 * transform (including both being identity) and can therefore be packed into a single ORM texture
 * without baking `KHR_texture_transform` into texels.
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
 * Activates whenever [occlusionTextureId] is present, [occlusionStrength] > 0, and the face is not
 * already a naturally packed ORM texture (`!(mrTextureId == occlusionTextureId && mrTransform == occlusionTransform)`).
 * Supports standalone occlusion maps ([mrTextureId] == null) as well as mismatched UV transforms.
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
    val eligible = occlusionTextureId != null &&
        occlusionStrength > 0f &&
        !(mrTextureId == occlusionTextureId && mrTransform == occlusionTransform)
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
        val defaultPackedTransform = when {
            mrTextureId == null -> occlusionTransform
            mrTransform == occlusionTransform -> mrTransform
            else -> TextureTransform()
        }
        val outTransform = packedTransform ?: defaultPackedTransform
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
 * Pure-Kotlin CPU repacker that combines a separate `occlusionTexture` (`R`) with an optional
 * `metallicRoughnessTexture` (`G`, `B`) into a single bottom-up linear `RGBA8` ORM texture
 * (`R = occlusion.r`, `G = mr.g` or `255`, `B = mr.b` or `255`, `A = 255`) with a linear 2x2
 * box-filter mip chain.
 *
 * - When [mrData] is `null`, writes `R = occlusion.r, G = 255, B = 255, A = 255` and preserves
 *   [occlusionTransform] in [OrmRepackResult.outputTransform].
 * - When [mrData] is present and [mrTransform] == [occlusionTransform], preserves the shared
 *   transform without baking and takes a zero-resample byte-copy fast path when dimensions and
 *   bottom-up orientation already match.
 * - When [mrData] is present and [mrTransform] != [occlusionTransform], bakes each source's
 *   `KHR_texture_transform` (matching `khrUv()` in shaders) during bilinear resampling and returns
 *   identity [TextureTransform] in [OrmRepackResult.outputTransform].
 */
fun packOrmRgba(
    mrData: TextureData?,
    occlusionData: TextureData,
    mrTransform: TextureTransform = TextureTransform(),
    occlusionTransform: TextureTransform = mrTransform,
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
): OrmRepackResult? {
    val occStride = occlusionByteStride(occlusionData.pixelFormat) ?: return null
    val ow = occlusionData.width
    val oh = occlusionData.height
    if (ow <= 0 || oh <= 0) return null
    val occSrc = occlusionData.levels.firstOrNull() ?: return null
    if (occSrc.size < ow * oh * occStride) return null

    val mrStride: Int
    val mw: Int
    val mh: Int
    val mrSrc: ByteArray?
    if (mrData != null) {
        mrStride = mrByteStride(mrData.pixelFormat) ?: return null
        mw = mrData.width
        mh = mrData.height
        if (mw <= 0 || mh <= 0) return null
        mrSrc = mrData.levels.firstOrNull() ?: return null
        if (mrSrc.size < mw * mh * mrStride) return null
    } else {
        mrStride = 0
        mw = 0
        mh = 0
        mrSrc = null
    }

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = if (mrData != null) max(mw, ow) else ow
    val rawH = if (mrData != null) max(mh, oh) else oh
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val bakeTransforms = mrData != null && mrTransform != occlusionTransform
    val outputTransform = when {
        mrData == null -> occlusionTransform
        bakeTransforms -> TextureTransform()
        else -> mrTransform
    }

    val outRgba = ByteArray(outW * outH * 4)
    val occExact = !bakeTransforms && ow == outW && oh == outH && !occlusionData.isTopDown
    val mrExact = !bakeTransforms && mrData != null && mw == outW && mh == outH && !mrData.isTopDown

    if (mrSrc == null && occExact) {
        var occOff = 0
        var dstOff = 0
        val pixelCount = outW * outH
        for (p in 0 until pixelCount) {
            outRgba[dstOff] = occSrc[occOff]
            outRgba[dstOff + 1] = 0xFF.toByte()
            outRgba[dstOff + 2] = 0xFF.toByte()
            outRgba[dstOff + 3] = 0xFF.toByte()
            occOff += occStride
            dstOff += 4
        }
    } else if (mrSrc != null && mrExact && occExact) {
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
        val mrCos = if (bakeTransforms) cos(mrTransform.rotation.toDouble()).toFloat() else 1f
        val mrSin = if (bakeTransforms) sin(mrTransform.rotation.toDouble()).toFloat() else 0f
        val occCos = if (bakeTransforms) cos(occlusionTransform.rotation.toDouble()).toFloat() else 1f
        val occSin = if (bakeTransforms) sin(occlusionTransform.rotation.toDouble()).toFloat() else 0f
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()
        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val mu: Float
                val mv: Float
                val ou: Float
                val ov: Float
                if (bakeTransforms) {
                    val mKuvX = u * mrTransform.scaleU
                    val mKuvY = v * mrTransform.scaleV
                    mu = mKuvX * mrCos + mKuvY * mrSin + mrTransform.offsetU
                    mv = -mKuvX * mrSin + mKuvY * mrCos + mrTransform.offsetV

                    val oKuvX = u * occlusionTransform.scaleU
                    val oKuvY = v * occlusionTransform.scaleV
                    ou = oKuvX * occCos + oKuvY * occSin + occlusionTransform.offsetU
                    ov = -oKuvX * occSin + oKuvY * occCos + occlusionTransform.offsetV
                } else {
                    mu = u
                    mv = v
                    ou = u
                    ov = v
                }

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
                        u = ou,
                        v = ov,
                    )
                }
                val mrG: Byte
                val mrB: Byte
                if (mrSrc == null) {
                    mrG = 0xFF.toByte()
                    mrB = 0xFF.toByte()
                } else if (mrExact) {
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
                        isTopDown = mrData!!.isTopDown,
                        u = mu,
                        v = mv,
                    )
                    mrB = sampleBilinearChannel(
                        src = mrSrc,
                        width = mw,
                        height = mh,
                        stride = mrStride,
                        channelOffset = 2,
                        isTopDown = mrData.isTopDown,
                        u = mu,
                        v = mv,
                    )
                }
                outRgba[dst] = occR
                outRgba[dst + 1] = mrG
                outRgba[dst + 2] = mrB
                outRgba[dst + 3] = 0xFF.toByte()
            }
        }
    }

    val compressedLevels = if (generateMipChain && blockCompressor != null && isSupportedSyntheticPbrCompressedFormat(targetPixelFormat)) {
        val topDown = flipBottomUpRgbaToTopDown(outRgba, outW, outH)
        compressSyntheticPbrMipChain(
            rgbaTopDown = topDown,
            width = outW,
            height = outH,
            targetFormat = targetPixelFormat,
            usage = TextureUsage.LINEAR_DATA,
            blockCompressor = blockCompressor,
        )
    } else {
        null
    }
    val levels: List<ByteArray>
    val outputPixelFormat: TexturePixelFormat
    val outputIsTopDown: Boolean
    if (compressedLevels != null) {
        levels = compressedLevels
        outputPixelFormat = targetPixelFormat
        outputIsTopDown = true
    } else {
        levels = if (generateMipChain) {
            buildLinearOrmRgba8MipChain(outRgba, outW, outH)
        } else {
            listOf(outRgba)
        }
        outputPixelFormat = TexturePixelFormat.RGBA8
        outputIsTopDown = false
    }
    val totalBytes = computeMipChainBytes(levels)
    val packedData = TextureData(
        width = outW,
        height = outH,
        hasAlpha = false,
        levels = levels,
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(outW, outH),
        pixelFormat = outputPixelFormat,
        usage = TextureUsage.LINEAR_DATA,
        isTopDown = outputIsTopDown,
    )
    return OrmRepackResult(
        data = packedData,
        outputTransform = outputTransform,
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
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
) {
    private val compressionLock = Any()
    private var activeTargetPixelFormat: TexturePixelFormat = targetPixelFormat
    private var activeBlockCompressor: TextureBlockCompressor? = blockCompressor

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
     * deduplicated background worker job that fetches the required uncompressed source texture(s)
     * via [fetchUncompressed], repacks them with [packOrmRgba], and stores the result.
     */
    fun getOrEnqueue(
        key: OrmRepackKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((OrmRepackKey) -> Unit)? = null,
    ): OrmRepackResult? = delegate.getOrEnqueue(key = key, onReady = onReady) { k ->
        val occData: TextureData
        val mrData: TextureData?
        if (k.mrTextureId == null) {
            occData = fetchUncompressed(k.occlusionTextureId, k.targetMaxDimension) ?: return@getOrEnqueue null
            mrData = null
        } else {
            val (fetchedOcc, fetchedMr) = fetchTexturePairConcurrently(
                firstId = k.occlusionTextureId,
                secondId = k.mrTextureId,
                targetMaxDimension = k.targetMaxDimension,
                fetchUncompressed = fetchUncompressed,
            ) ?: return@getOrEnqueue null
            occData = fetchedOcc
            mrData = fetchedMr
        }
        val (targetFormat, compressor) = synchronized(compressionLock) {
            activeTargetPixelFormat to activeBlockCompressor
        }
        packOrmRgba(
            mrData = mrData,
            occlusionData = occData,
            mrTransform = k.mrTransform,
            occlusionTransform = k.occlusionTransform,
            maxDimension = k.targetMaxDimension,
            targetPixelFormat = targetFormat,
            blockCompressor = compressor,
        )
    }

    /**
     * Configures background block compression for newly repacked ORM textures. Clears cached
     * entries and cancels stale in-flight jobs whenever the effective output pixel format changes
     * (e.g. across Filament <-> OpenGL ES backend swaps).
     */
    fun configureCompression(
        targetPixelFormat: TexturePixelFormat,
        blockCompressor: TextureBlockCompressor?,
    ) {
        val shouldClear = synchronized(compressionLock) {
            val previousEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = activeTargetPixelFormat,
                blockCompressor = activeBlockCompressor,
                fallbackUncompressedFormat = TexturePixelFormat.RGBA8,
            )
            val nextEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = targetPixelFormat,
                blockCompressor = blockCompressor,
                fallbackUncompressedFormat = TexturePixelFormat.RGBA8,
            )
            activeTargetPixelFormat = targetPixelFormat
            activeBlockCompressor = blockCompressor
            previousEffective != nextEffective
        }
        if (shouldClear) {
            clear()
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
