package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shader channel-mask constants for `uTransmissionThicknessChannelMask` in `prim_lit_refract.mat`:
 * bit 0 (`1f`) = R -> `material.transmission`, bit 1 (`2f`) = G -> `material.thickness`.
 */
object TransmissionThicknessChannelMask {
    const val NONE: Float = 0f
    const val TRANSMISSION: Float = 1f
    const val THICKNESS: Float = 2f
    const val TRANSMISSION_AND_THICKNESS: Float = 3f
}

/**
 * Cache key for a CPU-composited linear `RG8` split `KHR_materials_transmission` +
 * `KHR_materials_volume` (`thicknessTexture`) texture pair.
 */
data class SplitTransmissionThicknessKey(
    val transmissionTextureId: UUID,
    val transmissionTransform: TextureTransform,
    val thicknessTextureId: UUID,
    val thicknessTransform: TextureTransform,
    val targetMaxDimension: Int,
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun SplitTransmissionThicknessKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(transmissionTextureId) ||
    isDisallowedSplitSpecularTextureId(thicknessTextureId)

/** A repeating packed tile is valid for arbitrary UVs only when its baked transforms repeat at unit intervals. */
internal fun canPackTransmissionThicknessTransforms(
    transmission: TextureTransform,
    thickness: TextureTransform,
): Boolean = transmission == thickness || (isUnitPeriodicTransform(transmission) && isUnitPeriodicTransform(thickness))

private fun isUnitPeriodicTransform(transform: TextureTransform): Boolean = transform.rotation == 0f && transform.offsetU.isFinite() && transform.offsetV.isFinite() &&
        transform.scaleU.isFinite() && transform.scaleV.isFinite() &&
        transform.scaleU.toDouble() == floor(transform.scaleU.toDouble()) &&
        transform.scaleV.toDouble() == floor(transform.scaleV.toDouble())

internal fun SplitTransmissionThicknessKey.hasUnsupportedTransforms(): Boolean = !canPackTransmissionThicknessTransforms(transmissionTransform, thicknessTransform)

/**
 * Output of [packSplitTransmissionThicknessRg]: a bottom-up linear `RG8` [TextureData] whose R
 * channel comes from `transmissionTexture` and whose G channel comes from `thicknessTexture`.
 */
data class PackedTransmissionThicknessResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active transmission/thickness texture, per-slot UV transforms, and
 * shader channel mask for a refractive face.
 *
 * - When only one slot is populated or both slots reference the same UUID (shared RG texture),
 *   binds the source texture directly with zero CPU compositing while preserving independent
 *   per-slot `KHR_texture_transform` uniforms.
 * - When two distinct UUIDs are populated, binds the cached packed linear RG texture when ready
 *   (`mask = 3f`), or falls back progressively to whichever source texture is already resident
 *   while signaling [needsPacking] so callers can enqueue background compositing, provided
 *   the packed tile can reproduce both UV transforms across repeated mesh UVs. Otherwise keep
 *   one correctly transformed source map and use the scalar factor for the other slot.
 */
data class ProgressiveTransmissionThicknessSelection<T>(
    val texture: T?,
    val transmissionTransform: TextureTransform,
    val thicknessTransform: TextureTransform,
    val channelMask: Float,
    val usingPackedRg: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive transmission/thickness selection for `prim_lit_refract.mat`.
 */
fun <T> resolveProgressiveTransmissionThickness(
    transmissionTextureId: UUID?,
    transmissionTransform: TextureTransform,
    thicknessTextureId: UUID?,
    thicknessTransform: TextureTransform,
    transmissionTexture: T?,
    thicknessTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveTransmissionThicknessSelection<T> {
    val hasTrans = transmissionTextureId != null
    val hasThick = thicknessTextureId != null
    if (!hasTrans && !hasThick) {
        return ProgressiveTransmissionThicknessSelection(
            texture = null,
            transmissionTransform = TextureTransform(),
            thicknessTransform = TextureTransform(),
            channelMask = TransmissionThicknessChannelMask.NONE,
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (hasTrans && !hasThick) {
        return ProgressiveTransmissionThicknessSelection(
            texture = transmissionTexture,
            transmissionTransform = transmissionTransform,
            thicknessTransform = TextureTransform(),
            channelMask = if (transmissionTexture != null) {
                TransmissionThicknessChannelMask.TRANSMISSION
            } else {
                TransmissionThicknessChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (!hasTrans && hasThick) {
        return ProgressiveTransmissionThicknessSelection(
            texture = thicknessTexture,
            transmissionTransform = TextureTransform(),
            thicknessTransform = thicknessTransform,
            channelMask = if (thicknessTexture != null) {
                TransmissionThicknessChannelMask.THICKNESS
            } else {
                TransmissionThicknessChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (transmissionTextureId == thicknessTextureId) {
        val shared = transmissionTexture ?: thicknessTexture
        return ProgressiveTransmissionThicknessSelection(
            texture = shared,
            transmissionTransform = transmissionTransform,
            thicknessTransform = thicknessTransform,
            channelMask = if (shared != null) {
                TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS
            } else {
                TransmissionThicknessChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    val canPack = canPackTransmissionThicknessTransforms(transmissionTransform, thicknessTransform)
    return when {
        canPack && packedTexture != null -> {
            val outXform = packedTransform ?: TextureTransform()
            ProgressiveTransmissionThicknessSelection(
                texture = packedTexture,
                transmissionTransform = outXform,
                thicknessTransform = outXform,
                channelMask = TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS,
                usingPackedRg = true,
                needsPacking = false,
            )
        }

        transmissionTexture != null -> ProgressiveTransmissionThicknessSelection(
            texture = transmissionTexture,
            transmissionTransform = transmissionTransform,
            thicknessTransform = TextureTransform(),
            channelMask = TransmissionThicknessChannelMask.TRANSMISSION,
            usingPackedRg = false,
            needsPacking = canPack,
        )

        thicknessTexture != null -> ProgressiveTransmissionThicknessSelection(
            texture = thicknessTexture,
            transmissionTransform = TextureTransform(),
            thicknessTransform = thicknessTransform,
            channelMask = TransmissionThicknessChannelMask.THICKNESS,
            usingPackedRg = false,
            needsPacking = canPack,
        )

        else -> ProgressiveTransmissionThicknessSelection(
            texture = null,
            transmissionTransform = TextureTransform(),
            thicknessTransform = TextureTransform(),
            channelMask = TransmissionThicknessChannelMask.NONE,
            usingPackedRg = false,
            needsPacking = canPack,
        )
    }
}

/** Convenience overload deriving texture IDs and transforms directly from [ResolvedPbr]. */
fun <T> resolveProgressiveTransmissionThickness(
    pbr: ResolvedPbr?,
    transmissionTexture: T?,
    thicknessTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveTransmissionThicknessSelection<T> {
    if (pbr == null) {
        return ProgressiveTransmissionThicknessSelection(
            texture = null,
            transmissionTransform = TextureTransform(),
            thicknessTransform = TextureTransform(),
            channelMask = TransmissionThicknessChannelMask.NONE,
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    return resolveProgressiveTransmissionThickness(
        transmissionTextureId = pbr.transmissionTextureId,
        transmissionTransform = pbr.transmissionTextureTransform,
        thicknessTextureId = pbr.thicknessTextureId,
        thicknessTransform = pbr.thicknessTextureTransform,
        transmissionTexture = transmissionTexture,
        thicknessTexture = thicknessTexture,
        packedTexture = packedTexture,
        packedTransform = packedTransform,
    )
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_transmission` (R) +
 * `KHR_materials_volume` thickness (G) textures.
 *
 * Packs linear R from [transmissionData] and linear G from [thicknessData] into a single bottom-up
 * `RG8` [TextureData] with a linear box-filter mip chain.
 *
 * - Output dimensions are `(max(w1, w2), max(h1, h2))` proportionally clamped to [maxDimension].
 * - When [transmissionTransform] == [thicknessTransform], transforms are not baked into pixels and
 *   [PackedTransmissionThicknessResult.outputTransform] preserves the shared transform (taking a
 *   zero-resample byte-copy fast path when dimensions and row orientation also match).
 * - Distinct, axis-aligned integer-scale transforms can be baked with an identity output
 *   transform. Other distinct transforms are not unit-periodic and cannot safely be represented
 *   by a single repeating UV tile; reject them and let callers keep a correctly transformed map.
 */
fun packSplitTransmissionThicknessRg(
    transmissionData: TextureData,
    thicknessData: TextureData,
    transmissionTransform: TextureTransform = TextureTransform(),
    thicknessTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
): PackedTransmissionThicknessResult? {
    if (!canPackTransmissionThicknessTransforms(transmissionTransform, thicknessTransform)) return null
    val transStride = pixelByteStride(transmissionData.pixelFormat) ?: return null
    val thickStride = pixelByteStride(thicknessData.pixelFormat) ?: return null
    val tw = transmissionData.width
    val th = transmissionData.height
    val vw = thicknessData.width
    val vh = thicknessData.height
    if (tw <= 0 || th <= 0 || vw <= 0 || vh <= 0) return null
    val transSrc = transmissionData.levels.firstOrNull() ?: return null
    val thickSrc = thicknessData.levels.firstOrNull() ?: return null
    if (transSrc.size < tw * th * transStride || thickSrc.size < vw * vh * thickStride) return null

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = max(tw, vw)
    val rawH = max(th, vh)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val bakeTransforms = transmissionTransform != thicknessTransform
    val outRg = ByteArray(outW * outH * 2)

    if (!bakeTransforms && tw == outW && th == outH && vw == outW && vh == outH &&
        !transmissionData.isTopDown && !thicknessData.isTopDown
    ) {
        var tOff = 0
        var vOff = 0
        var oOff = 0
        val pixelCount = outW * outH
        for (p in 0 until pixelCount) {
            outRg[oOff] = transSrc[tOff]
            outRg[oOff + 1] = thickSrc[vOff + 1]
            tOff += transStride
            vOff += thickStride
            oOff += 2
        }
    } else {
        val transCos = cos(transmissionTransform.rotation.toDouble()).toFloat()
        val transSin = sin(transmissionTransform.rotation.toDouble()).toFloat()
        val thickCos = cos(thicknessTransform.rotation.toDouble()).toFloat()
        val thickSin = sin(thicknessTransform.rotation.toDouble()).toFloat()
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()

        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val tu: Float
                val tv: Float
                val vu: Float
                val vv: Float
                if (bakeTransforms) {
                    val tKuvX = u * transmissionTransform.scaleU
                    val tKuvY = v * transmissionTransform.scaleV
                    tu = tKuvX * transCos + tKuvY * transSin + transmissionTransform.offsetU
                    tv = -tKuvX * transSin + tKuvY * transCos + transmissionTransform.offsetV

                    val vKuvX = u * thicknessTransform.scaleU
                    val vKuvY = v * thicknessTransform.scaleV
                    vu = vKuvX * thickCos + vKuvY * thickSin + thicknessTransform.offsetU
                    vv = -vKuvX * thickSin + vKuvY * thickCos + thicknessTransform.offsetV
                } else {
                    tu = u
                    tv = v
                    vu = u
                    vv = v
                }

                val dst = (y * outW + x) * 2
                outRg[dst] = sampleBilinearChannel(
                    src = transSrc,
                    width = tw,
                    height = th,
                    stride = transStride,
                    channelOffset = 0,
                    isTopDown = transmissionData.isTopDown,
                    u = tu,
                    v = tv,
                )
                outRg[dst + 1] = sampleBilinearChannel(
                    src = thickSrc,
                    width = vw,
                    height = vh,
                    stride = thickStride,
                    channelOffset = 1,
                    isTopDown = thicknessData.isTopDown,
                    u = vu,
                    v = vv,
                )
            }
        }
    }

    val levels = if (generateMipChain) {
        buildLinearRg8MipChain(outRg, outW, outH)
    } else {
        listOf(outRg)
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
        pixelFormat = TexturePixelFormat.RG8,
        usage = TextureUsage.LINEAR_DATA,
        isTopDown = false,
    )
    return PackedTransmissionThicknessResult(
        data = packedData,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else transmissionTransform,
        estimatedBytes = totalBytes,
    )
}

private fun pixelByteStride(format: TexturePixelFormat): Int? = when (format) {
    TexturePixelFormat.RGBA8 -> 4
    TexturePixelFormat.RG8 -> 2
    else -> null
}

private fun wrapUnitCoord(coord: Float): Float {
    val wrapped = coord - floor(coord.toDouble()).toFloat()
    return if (wrapped < 0f) {
        wrapped + 1f
    } else if (wrapped >= 1f) {
        0f
    } else {
        wrapped
    }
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

private fun buildLinearRg8MipChain(base: ByteArray, width: Int, height: Int): List<ByteArray> {
    val levels = ArrayList<ByteArray>()
    levels.add(base)
    var cur = base
    var cw = width
    var ch = height
    while (cw > 1 || ch > 1) {
        val nw = max(1, cw / 2)
        val nh = max(1, ch / 2)
        val next = ByteArray(nw * nh * 2)
        for (y in 0 until nh) {
            val y0 = minOf(2 * y, ch - 1)
            val y1 = minOf(2 * y + 1, ch - 1)
            for (x in 0 until nw) {
                val x0 = minOf(2 * x, cw - 1)
                val x1 = minOf(2 * x + 1, cw - 1)
                val i00 = (y0 * cw + x0) * 2
                val i10 = (y0 * cw + x1) * 2
                val i01 = (y1 * cw + x0) * 2
                val i11 = (y1 * cw + x1) * 2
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
 * `KHR_materials_transmission` + `KHR_materials_volume` textures.
 */
class SplitTransmissionThicknessPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    private val workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
) {
    private val lock = Any()
    private val lru = LinkedHashMap<SplitTransmissionThicknessKey, PackedTransmissionThicknessResult>(16, 0.75f, true)
    private val inFlight = HashSet<SplitTransmissionThicknessKey>()
    private val pendingWorkerWaiters = ArrayDeque<CompletableDeferred<Unit>>()
    private var activeWorkers: Int = 0
    private var currentBytes: Long = 0L
    private var clearGeneration: Long = 0L
    private val completedGeneration = AtomicLong(0L)

    @Volatile var maxEntries: Int = maxEntries.coerceAtLeast(1)
        private set

    @Volatile var maxBytes: Long = maxBytes.coerceAtLeast(1L)
        private set

    @Volatile var maxConcurrentWorkers: Int = initialMaxConcurrentWorkers.coerceAtLeast(1)
        private set

    /** Monotonically increasing counter incremented whenever a background pack completes. */
    val readyGeneration: Long
        get() = completedGeneration.get()

    val size: Int
        get() = synchronized(lock) { lru.size }

    val totalBytes: Long
        get() = synchronized(lock) { currentBytes }

    /** Peek a packed result without triggering background work. */
    fun get(key: SplitTransmissionThicknessKey): PackedTransmissionThicknessResult? {
        if (key.hasDisallowedTextureId() || key.hasUnsupportedTransforms()) return null
        return synchronized(lock) { lru[key] }
    }

    /** Directly insert a pre-packed result (used by tests and synchronous helpers). */
    fun put(
        key: SplitTransmissionThicknessKey,
        result: PackedTransmissionThicknessResult,
    ): List<SplitTransmissionThicknessKey> {
        if (key.hasDisallowedTextureId() || key.hasUnsupportedTransforms()) return emptyList()
        return synchronized(lock) { putLocked(key, result) }
    }

    /**
     * Returns the cached [PackedTransmissionThicknessResult] for [key] if resident, or enqueues a
     * single deduplicated background worker job that fetches both uncompressed source textures via
     * [fetchUncompressed], composites them with [packSplitTransmissionThicknessRg], and stores the
     * result.
     */
    fun getOrEnqueue(
        key: SplitTransmissionThicknessKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((SplitTransmissionThicknessKey) -> Unit)? = null,
    ): PackedTransmissionThicknessResult? {
        if (key.hasDisallowedTextureId() || key.hasUnsupportedTransforms()) return null
        var jobGeneration = 0L
        val shouldDispatch = synchronized(lock) {
            lru[key]?.let { return it }
            if (key in inFlight) {
                false
            } else {
                val _ = inFlight.add(key)
                jobGeneration = clearGeneration
                true
            }
        }
        if (!shouldDispatch) return null

        val _ = workerScope.launch {
            try {
                acquireWorkerPermit()
                try {
                    val transData = fetchUncompressed(key.transmissionTextureId, key.targetMaxDimension)
                    val thickData = fetchUncompressed(key.thicknessTextureId, key.targetMaxDimension)
                    if (transData != null && thickData != null) {
                        val packed = packSplitTransmissionThicknessRg(
                            transmissionData = transData,
                            thicknessData = thickData,
                            transmissionTransform = key.transmissionTransform,
                            thicknessTransform = key.thicknessTransform,
                            maxDimension = key.targetMaxDimension,
                        )
                        if (packed != null) {
                            val stored = synchronized(lock) {
                                if (clearGeneration == jobGeneration) {
                                    val _ = putLocked(key, packed)
                                    true
                                } else {
                                    false
                                }
                            }
                            if (stored) {
                                val _ = completedGeneration.incrementAndGet()
                                onReady?.invoke(key)
                            }
                        }
                    }
                } finally {
                    releaseWorkerPermit()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Transient decode or network failure: leave uncached so future frames can retry.
            } finally {
                synchronized(lock) {
                    if (clearGeneration == jobGeneration) {
                        val _ = inFlight.remove(key)
                    }
                }
            }
        }
        return null
    }

    /** Updates entry and byte limits and immediately evicts eldest entries exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        synchronized(lock) {
            maxEntries = newMaxEntries.coerceAtLeast(1)
            maxBytes = newMaxBytes.coerceAtLeast(1L)
            val _ = evictToLimitsLocked(
                targetEntries = maxEntries,
                targetBytes = maxBytes,
                keepAtLeastOne = false,
            )
        }
    }

    /** Evicts cached CPU-packed results under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        synchronized(lock) {
            if (aggressive) {
                lru.clear()
                currentBytes = 0L
            } else {
                val targetEntries = minOf(maxEntries / 2, lru.size / 2)
                val targetBytes = minOf(maxBytes / 2L, currentBytes / 2L)
                val _ = evictToLimitsLocked(
                    targetEntries = targetEntries,
                    targetBytes = targetBytes,
                    keepAtLeastOne = false,
                )
            }
        }
    }

    /** Adjusts the maximum concurrent packing jobs for [deviceTier]. */
    fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        val nextLimit = SharedTextureStreamer.workerCountForDeviceTier(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        ).coerceAtLeast(1)
        val toWake = ArrayList<CompletableDeferred<Unit>>()
        synchronized(lock) {
            maxConcurrentWorkers = nextLimit
            while (activeWorkers < maxConcurrentWorkers && pendingWorkerWaiters.isNotEmpty()) {
                activeWorkers++
                val _ = toWake.add(pendingWorkerWaiters.removeFirst())
            }
        }
        for (waiter in toWake) {
            val _ = waiter.complete(Unit)
        }
    }

    /** Clears all cached CPU-packed results, resets byte accounting, and invalidates in-flight jobs. */
    fun clear() {
        synchronized(lock) {
            clearGeneration++
            lru.clear()
            inFlight.clear()
            currentBytes = 0L
        }
    }

    /** Cancels background worker scope if owned by this cache and clears entries. */
    fun close() {
        clear()
        if (ownsScope) {
            workerScope.cancel()
        }
    }

    private suspend fun acquireWorkerPermit() {
        val waiter: CompletableDeferred<Unit>? = synchronized(lock) {
            if (activeWorkers < maxConcurrentWorkers) {
                activeWorkers++
                null
            } else {
                CompletableDeferred<Unit>().also { pendingWorkerWaiters.addLast(it) }
            }
        }
        if (waiter != null) {
            try {
                waiter.await()
            } catch (e: CancellationException) {
                val handedOff = synchronized(lock) {
                    val removed = pendingWorkerWaiters.remove(waiter)
                    !removed && waiter.isCompleted
                }
                if (handedOff) {
                    releaseWorkerPermit()
                }
                throw e
            }
        }
    }

    private fun releaseWorkerPermit() {
        val nextToWake: CompletableDeferred<Unit>? = synchronized(lock) {
            if (activeWorkers <= maxConcurrentWorkers && pendingWorkerWaiters.isNotEmpty()) {
                pendingWorkerWaiters.removeFirst()
            } else {
                activeWorkers = (activeWorkers - 1).coerceAtLeast(0)
                null
            }
        }
        val _ = nextToWake?.complete(Unit)
    }

    private fun putLocked(
        key: SplitTransmissionThicknessKey,
        result: PackedTransmissionThicknessResult,
    ): List<SplitTransmissionThicknessKey> {
        lru.remove(key)?.let { previous ->
            currentBytes = (currentBytes - previous.estimatedBytes).coerceAtLeast(0L)
        }
        lru[key] = result
        currentBytes += result.estimatedBytes
        return evictToLimitsLocked(
            targetEntries = maxEntries,
            targetBytes = maxBytes,
            keepAtLeastOne = true,
        )
    }

    private fun evictToLimitsLocked(
        targetEntries: Int,
        targetBytes: Long,
        keepAtLeastOne: Boolean,
    ): List<SplitTransmissionThicknessKey> {
        val evicted = ArrayList<SplitTransmissionThicknessKey>()
        val iter = lru.entries.iterator()
        while (
            iter.hasNext() &&
            (lru.size > targetEntries || (currentBytes > targetBytes && (!keepAtLeastOne || lru.size > 1)))
        ) {
            val eldest = iter.next()
            currentBytes = (currentBytes - eldest.value.estimatedBytes).coerceAtLeast(0L)
            evicted += eldest.key
            iter.remove()
        }
        return evicted
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES
    }
}
