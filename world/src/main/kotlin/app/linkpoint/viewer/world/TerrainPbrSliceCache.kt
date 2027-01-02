package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.terrain.TerrainComposition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal val TERRAIN_IDENTITY_TRANSFORM = TextureTransform()
internal val TERRAIN_LINEAR_FALLBACK_COLORS: Array<FloatArray> = Array(4) {
    linearizeTerrainFallbackColor(TerrainComposition.FALLBACK_COLORS[it])
}

/**
 * Exact 2D affine UV transform `p' = M * p + offset`, representing the composition of a region
 * terrain transform followed by a glTF `KHR_texture_transform` without losing non-commutative
 * rotation and unequal-scale ordering.
 */
data class TerrainAffineTransform(
    val m00: Float = 1f,
    val m01: Float = 0f,
    val m10: Float = 0f,
    val m11: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
) {
    fun applyUv(u: Float, v: Float): Pair<Float, Float> = (m00 * u + m01 * v + offsetU) to (m10 * u + m11 * v + offsetV)

    fun applyGrad(du: Float, dv: Float): Pair<Float, Float> = (m00 * du + m01 * dv) to (m10 * du + m11 * dv)

    companion object {
        val IDENTITY = TerrainAffineTransform()

        fun fromTextureTransform(transform: TextureTransform): TerrainAffineTransform {
            if (transform == TERRAIN_IDENTITY_TRANSFORM) return IDENTITY
            val cs = cos(transform.rotation.toDouble()).toFloat()
            val sn = sin(transform.rotation.toDouble()).toFloat()
            return TerrainAffineTransform(
                m00 = transform.scaleU * cs,
                m01 = transform.scaleV * sn,
                m10 = -transform.scaleU * sn,
                m11 = transform.scaleV * cs,
                offsetU = transform.offsetU,
                offsetV = transform.offsetV,
            )
        }
    }
}

internal fun composeTerrainTransform(
    regionTransform: TextureTransform,
    slotTransform: TextureTransform,
): TerrainAffineTransform {
    if (regionTransform == TERRAIN_IDENTITY_TRANSFORM) {
        return TerrainAffineTransform.fromTextureTransform(slotTransform)
    }
    if (slotTransform == TERRAIN_IDENTITY_TRANSFORM) {
        return TerrainAffineTransform.fromTextureTransform(regionTransform)
    }
    val a = TerrainAffineTransform.fromTextureTransform(regionTransform)
    val b = TerrainAffineTransform.fromTextureTransform(slotTransform)
    return TerrainAffineTransform(
        m00 = b.m00 * a.m00 + b.m01 * a.m10,
        m01 = b.m00 * a.m01 + b.m01 * a.m11,
        m10 = b.m10 * a.m00 + b.m11 * a.m10,
        m11 = b.m10 * a.m01 + b.m11 * a.m11,
        offsetU = b.m00 * a.offsetU + b.m01 * a.offsetV + b.offsetU,
        offsetV = b.m10 * a.offsetU + b.m11 * a.offsetV + b.offsetV,
    )
}

private val SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(256) { i ->
    val s = i / 255.0
    (if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)).toFloat()
}

private fun linearToSrgbByte(linear: Float): Byte {
    val c = linear.coerceIn(0f, 1f)
    val s = if (c <= 0.0031308f) {
        c * 12.92f
    } else {
        (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }
    return (s * 255f).roundToInt().coerceIn(0, 255).toByte()
}

private class AxisFilterTable(
    val offsets: IntArray,
    val counts: IntArray,
    val indices: IntArray,
    val weights: FloatArray,
)

private fun buildAxisFilterTable(srcDim: Int, dstDim: Int): AxisFilterTable {
    val offsets = IntArray(dstDim)
    val counts = IntArray(dstDim)
    if (srcDim <= dstDim) {
        // Bilinear upscaling (2 taps per destination coordinate).
        val indices = IntArray(dstDim * 2)
        val weights = FloatArray(dstDim * 2)
        val scale = srcDim.toFloat() / dstDim.toFloat()
        val maxIdx = srcDim - 1
        var cursor = 0
        for (d in 0 until dstDim) {
            offsets[d] = cursor
            val srcCoord = ((d + 0.5f) * scale - 0.5f).coerceIn(0f, maxIdx.toFloat())
            val i0 = floor(srcCoord.toDouble()).toInt().coerceIn(0, maxIdx)
            val i1 = (i0 + 1).coerceAtMost(maxIdx)
            val frac = (srcCoord - i0).coerceIn(0f, 1f)
            if (i0 == i1 || frac <= 0f) {
                counts[d] = 1
                indices[cursor] = i0
                weights[cursor] = 1f
                cursor++
            } else {
                counts[d] = 2
                indices[cursor] = i0
                weights[cursor] = 1f - frac
                indices[cursor + 1] = i1
                weights[cursor + 1] = frac
                cursor += 2
            }
        }
        return AxisFilterTable(offsets, counts, indices, weights)
    }

    // Area-box downscaling: exact fractional overlap across covered source pixels.
    val scale = srcDim.toFloat() / dstDim.toFloat()
    val maxTapsPerDst = ceil(scale.toDouble()).toInt() + 2
    val indices = IntArray(dstDim * maxTapsPerDst)
    val weights = FloatArray(dstDim * maxTapsPerDst)
    var cursor = 0
    for (d in 0 until dstDim) {
        offsets[d] = cursor
        val srcStart = d * scale
        val srcEnd = ((d + 1) * scale).coerceAtMost(srcDim.toFloat())
        val first = floor(srcStart.toDouble()).toInt().coerceIn(0, srcDim - 1)
        val last = (ceil(srcEnd.toDouble()).toInt() - 1).coerceIn(first, srcDim - 1)
        val invSpan = 1f / (srcEnd - srcStart).coerceAtLeast(1e-6f)
        var tapCount = 0
        for (s in first..last) {
            val overlap = (minOf(srcEnd, (s + 1).toFloat()) - maxOf(srcStart, s.toFloat())).coerceAtLeast(0f)
            if (overlap > 0f) {
                indices[cursor] = s
                weights[cursor] = overlap * invSpan
                cursor++
                tapCount++
            }
        }
        if (tapCount == 0) {
            indices[cursor] = first
            weights[cursor] = 1f
            cursor++
            tapCount = 1
        }
        counts[d] = tapCount
    }
    return AxisFilterTable(offsets, counts, indices, weights)
}

internal fun resampleRgba8Slice(
    srcRgba: ByteArray,
    srcWidth: Int,
    srcHeight: Int,
    dstDim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    flipVertical: Boolean = false,
    usage: TextureUsage = TextureUsage.LINEAR_DATA,
): ByteArray {
    val dstBytes = dstDim * dstDim * 4
    if (srcWidth == dstDim && srcHeight == dstDim && srcRgba.size >= dstBytes) {
        if (!flipVertical) {
            return if (srcRgba.size == dstBytes) srcRgba else srcRgba.copyOf(dstBytes)
        }
        val out = ByteArray(dstBytes)
        val rowBytes = dstDim * 4
        for (dy in 0 until dstDim) {
            val sy = dstDim - 1 - dy
            val _ = srcRgba.copyInto(
                destination = out,
                destinationOffset = dy * rowBytes,
                startIndex = sy * rowBytes,
                endIndex = (sy + 1) * rowBytes,
            )
        }
        return out
    }
    val out = ByteArray(dstBytes)
    if (srcWidth <= 0 || srcHeight <= 0 || dstDim <= 0 || srcRgba.size < srcWidth * srcHeight * 4) return out

    val xTable = buildAxisFilterTable(srcWidth, dstDim)
    val yTable = buildAxisFilterTable(srcHeight, dstDim)

    when (usage) {
        TextureUsage.SRGB_COLOR,
        TextureUsage.SRGB_COLOR_ALPHA_MASK,
        -> {
            for (dy in 0 until dstDim) {
                val yOff = yTable.offsets[dy]
                val yCnt = yTable.counts[dy]
                val dstRow = dy * dstDim
                for (dx in 0 until dstDim) {
                    val xOff = xTable.offsets[dx]
                    val xCnt = xTable.counts[dx]
                    var rLin = 0f
                    var gLin = 0f
                    var bLin = 0f
                    var aSum = 0f
                    for (yi in 0 until yCnt) {
                        val rawSy = yTable.indices[yOff + yi]
                        val sy = if (flipVertical) srcHeight - 1 - rawSy else rawSy
                        val wy = yTable.weights[yOff + yi]
                        val srcRow = sy * srcWidth
                        for (xi in 0 until xCnt) {
                            val sx = xTable.indices[xOff + xi]
                            val w = wy * xTable.weights[xOff + xi]
                            val s = (srcRow + sx) * 4
                            rLin += SRGB_TO_LINEAR_LUT[srcRgba[s].toInt() and 0xFF] * w
                            gLin += SRGB_TO_LINEAR_LUT[srcRgba[s + 1].toInt() and 0xFF] * w
                            bLin += SRGB_TO_LINEAR_LUT[srcRgba[s + 2].toInt() and 0xFF] * w
                            aSum += (srcRgba[s + 3].toInt() and 0xFF) * w
                        }
                    }
                    val d = (dstRow + dx) * 4
                    out[d] = linearToSrgbByte(rLin)
                    out[d + 1] = linearToSrgbByte(gLin)
                    out[d + 2] = linearToSrgbByte(bLin)
                    out[d + 3] = aSum.roundToInt().coerceIn(0, 255).toByte()
                }
            }
        }

        TextureUsage.TANGENT_NORMAL -> {
            val scaleToSigned = 2f / 255f
            for (dy in 0 until dstDim) {
                val yOff = yTable.offsets[dy]
                val yCnt = yTable.counts[dy]
                val dstRow = dy * dstDim
                for (dx in 0 until dstDim) {
                    val xOff = xTable.offsets[dx]
                    val xCnt = xTable.counts[dx]
                    var nx = 0f
                    var ny = 0f
                    var nz = 0f
                    var aSum = 0f
                    for (yi in 0 until yCnt) {
                        val rawSy = yTable.indices[yOff + yi]
                        val sy = if (flipVertical) srcHeight - 1 - rawSy else rawSy
                        val wy = yTable.weights[yOff + yi]
                        val srcRow = sy * srcWidth
                        for (xi in 0 until xCnt) {
                            val sx = xTable.indices[xOff + xi]
                            val w = wy * xTable.weights[xOff + xi]
                            val s = (srcRow + sx) * 4
                            nx += ((srcRgba[s].toInt() and 0xFF) * scaleToSigned - 1f) * w
                            ny += ((srcRgba[s + 1].toInt() and 0xFF) * scaleToSigned - 1f) * w
                            nz += ((srcRgba[s + 2].toInt() and 0xFF) * scaleToSigned - 1f) * w
                            aSum += (srcRgba[s + 3].toInt() and 0xFF) * w
                        }
                    }
                    val lenSq = nx * nx + ny * ny + nz * nz
                    if (lenSq < 1e-4f) {
                        nx = 0f
                        ny = 0f
                        nz = 1f
                    } else {
                        val invLen = 1f / sqrt(lenSq)
                        nx *= invLen
                        ny *= invLen
                        nz *= invLen
                    }
                    val d = (dstRow + dx) * 4
                    out[d] = ((nx * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                    out[d + 1] = ((ny * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                    out[d + 2] = ((nz * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                    out[d + 3] = aSum.roundToInt().coerceIn(0, 255).toByte()
                }
            }
        }

        TextureUsage.LINEAR_DATA,
        TextureUsage.LUMINANCE_BUMP_BRIGHTNESS,
        TextureUsage.LUMINANCE_BUMP_DARKNESS,
        -> {
            for (dy in 0 until dstDim) {
                val yOff = yTable.offsets[dy]
                val yCnt = yTable.counts[dy]
                val dstRow = dy * dstDim
                for (dx in 0 until dstDim) {
                    val xOff = xTable.offsets[dx]
                    val xCnt = xTable.counts[dx]
                    var rSum = 0f
                    var gSum = 0f
                    var bSum = 0f
                    var aSum = 0f
                    for (yi in 0 until yCnt) {
                        val rawSy = yTable.indices[yOff + yi]
                        val sy = if (flipVertical) srcHeight - 1 - rawSy else rawSy
                        val wy = yTable.weights[yOff + yi]
                        val srcRow = sy * srcWidth
                        for (xi in 0 until xCnt) {
                            val sx = xTable.indices[xOff + xi]
                            val w = wy * xTable.weights[xOff + xi]
                            val s = (srcRow + sx) * 4
                            rSum += (srcRgba[s].toInt() and 0xFF) * w
                            gSum += (srcRgba[s + 1].toInt() and 0xFF) * w
                            bSum += (srcRgba[s + 2].toInt() and 0xFF) * w
                            aSum += (srcRgba[s + 3].toInt() and 0xFF) * w
                        }
                    }
                    val d = (dstRow + dx) * 4
                    out[d] = rSum.roundToInt().coerceIn(0, 255).toByte()
                    out[d + 1] = gSum.roundToInt().coerceIn(0, 255).toByte()
                    out[d + 2] = bSum.roundToInt().coerceIn(0, 255).toByte()
                    out[d + 3] = aSum.roundToInt().coerceIn(0, 255).toByte()
                }
            }
        }
    }
    return out
}

class TerrainPbrSliceCache(
    dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    maxEntries: Int = TERRAIN_PBR_SLICE_CACHE_MAX_ENTRIES,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockNanos: () -> Long = System::nanoTime,
    private val initialBackoffNanos: Long = INITIAL_RETRY_BACKOFF_NANOS,
    private val maxBackoffNanos: Long = MAX_RETRY_BACKOFF_NANOS,
    private val fetchTexture: suspend (TextureFetcher, UUID, Int) -> TextureData? = { fetcher, id, targetMaxDimension ->
        fetcher.awaitTexture(id, targetMaxDimension = targetMaxDimension)
    },
    private val onJobSettled: (UUID) -> Unit = {},
    private val resample: (
        srcRgba: ByteArray,
        srcWidth: Int,
        srcHeight: Int,
        dstDim: Int,
        flipVertical: Boolean,
        usage: TextureUsage,
    ) -> ByteArray = ::resampleRgba8Slice,
    private val blockCompressor: TextureBlockCompressor? = null,
    private val stagingPool: NativeBufferPool? = null,
) {
    private data class FailureBackoff(
        val attempts: Int,
        val retryAtNanos: Long,
    )

    @Volatile
    private var dim: Int = dim

    @Volatile
    private var maxEntries: Int = maxEntries

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateLock = Any()
    private val generation = AtomicLong(0L)
    private val ready = ConcurrentHashMap<UUID, ByteArray>()
    private val inFlight = ConcurrentHashMap<UUID, Long>()
    private val retryAfter = ConcurrentHashMap<UUID, FailureBackoff>()
    private val readyPrepared = ConcurrentHashMap<PreparedTerrainSliceKey, CompressedTerrainSlice>()
    private val inFlightPrepared = ConcurrentHashMap<PreparedTerrainSliceKey, Long>()
    private val retryAfterPrepared = ConcurrentHashMap<PreparedTerrainSliceKey, FailureBackoff>()

    val currentDim: Int get() = dim
    val currentMaxEntries: Int get() = maxEntries
    val readyCount: Int get() = ready.size
    val readyPreparedCount: Int get() = readyPrepared.size
    val failedCount: Int get() = retryAfter.size
    val inFlightCount: Int get() = inFlight.size

    fun requestOrGet(
        id: UUID,
        fetcher: TextureFetcher?,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): ByteArray? {
        if (fetcher == null) return ready[id]
        val targetDim = dim
        return requestOrGet(id, usage) { fetchTexture(fetcher, it, targetDim) }
    }

    fun requestOrGet(id: UUID, fetch: suspend (UUID) -> TextureData?): ByteArray? = requestOrGet(id, TextureUsage.LINEAR_DATA, fetch)

    fun requestOrGet(
        id: UUID,
        usage: TextureUsage,
        fetch: suspend (UUID) -> TextureData?,
    ): ByteArray? {
        ready[id]?.let { return it }
        val backoff = retryAfter[id]
        if (backoff != null && (clockNanos() - backoff.retryAtNanos) < 0L) return null
        val requestGen = generation.get()
        val targetDim = dim
        if (inFlight.putIfAbsent(id, requestGen) != null) return null
        if (generation.get() != requestGen) {
            val _ = inFlight.remove(id, requestGen)
            return null
        }
        val _ = scope.launch {
            try {
                val data = fetch(id)
                if (generation.get() != requestGen) return@launch
                val level0 = data?.levels?.firstOrNull()
                if (data != null && level0 != null && !data.pixelFormat.isCompressed) {
                    val resampled = resample(level0, data.width, data.height, targetDim, !data.isTopDown, usage)
                    synchronized(stateLock) {
                        if (generation.get() != requestGen) return@synchronized
                        val cap = maxEntries.coerceAtLeast(1)
                        while (ready.size >= cap) {
                            val oldest = ready.keys.firstOrNull { it != id } ?: break
                            val _ = ready.remove(oldest)
                        }
                        ready[id] = resampled
                        val _ = retryAfter.remove(id)
                    }
                } else {
                    synchronized(stateLock) {
                        if (generation.get() == requestGen) {
                            recordFailure(id)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                synchronized(stateLock) {
                    if (generation.get() == requestGen) {
                        recordFailure(id)
                    }
                }
            } finally {
                val _ = inFlight.remove(id, requestGen)
                onJobSettled(id)
            }
        }
        return null
    }

    private fun wrapPreparedSlice(slice: CompressedTerrainSlice): TerrainPreparedSlice = if (slice.format.isCompressed) {
        TerrainPreparedSlice.Compressed(slice)
    } else {
        TerrainPreparedSlice.UncompressedMipChain(slice)
    }

    internal fun requestOrGetPrepared(
        id: UUID,
        format: TexturePixelFormat,
        usage: TextureUsage,
        fetcher: TextureFetcher?,
    ): TerrainPreparedSlice? {
        val isPreparedNormal = !format.isCompressed && usage == TextureUsage.TANGENT_NORMAL
        val usePreparedPipeline =
            stagingPool != null && (isPreparedNormal || (format.isCompressed && blockCompressor != null))
        if (!usePreparedPipeline) {
            val targetDim = dim
            val rgba = requestOrGet(id, fetcher, usage)
                ?.takeIf { it.size == targetDim * targetDim * 4 }
                ?: return null
            return if (isPreparedNormal) {
                TerrainPreparedSlice.Uncompressed(
                    dim = targetDim,
                    rgba = rgba,
                    mipLevels = buildTerrainNormalMipChain(rgba, targetDim, blockCompressor),
                )
            } else {
                TerrainPreparedSlice.Uncompressed(targetDim, rgba)
            }
        }
        val key = PreparedTerrainSliceKey(id = id, companionOccId = null, format = format, usage = usage)
        if (fetcher == null) {
            return readyPrepared[key]?.let(::wrapPreparedSlice)
        }
        val targetDim = dim
        return requestOrGetPreparedKey(key) { fetchTexture(fetcher, it, targetDim) }
    }

    internal fun requestOrGetPrepared(
        id: UUID,
        format: TexturePixelFormat,
        usage: TextureUsage,
        fetch: suspend (UUID) -> TextureData?,
    ): TerrainPreparedSlice? {
        val isPreparedNormal = !format.isCompressed && usage == TextureUsage.TANGENT_NORMAL
        val usePreparedPipeline =
            stagingPool != null && (isPreparedNormal || (format.isCompressed && blockCompressor != null))
        if (!usePreparedPipeline) {
            val targetDim = dim
            val rgba = requestOrGet(id, usage, fetch)
                ?.takeIf { it.size == targetDim * targetDim * 4 }
                ?: return null
            return if (isPreparedNormal) {
                TerrainPreparedSlice.Uncompressed(
                    dim = targetDim,
                    rgba = rgba,
                    mipLevels = buildTerrainNormalMipChain(rgba, targetDim, blockCompressor),
                )
            } else {
                TerrainPreparedSlice.Uncompressed(targetDim, rgba)
            }
        }
        val key = PreparedTerrainSliceKey(id = id, companionOccId = null, format = format, usage = usage)
        return requestOrGetPreparedKey(key, fetch)
    }

    internal fun requestOrGetCompositedMr(
        mrId: UUID?,
        occId: UUID,
        format: TexturePixelFormat,
        fetcher: TextureFetcher?,
    ): TerrainPreparedSlice? {
        if (!format.isCompressed || blockCompressor == null || stagingPool == null) {
            val targetDim = dim
            return requestOrGet(occId, fetcher)
                ?.takeIf { it.size == targetDim * targetDim * 4 }
                ?.let { TerrainPreparedSlice.Uncompressed(targetDim, it) }
        }
        val key = PreparedTerrainSliceKey(
            id = mrId,
            companionOccId = occId,
            format = format,
            usage = TextureUsage.LINEAR_DATA,
        )
        if (fetcher == null) {
            return readyPrepared[key]?.let { TerrainPreparedSlice.Compressed(it) }
        }
        val targetDim = dim
        return requestOrGetPreparedKey(key) { fetchTexture(fetcher, it, targetDim) }
    }

    internal fun requestOrGetCompositedMr(
        mrId: UUID?,
        occId: UUID,
        format: TexturePixelFormat,
        fetch: suspend (UUID) -> TextureData?,
    ): TerrainPreparedSlice? {
        if (!format.isCompressed || blockCompressor == null || stagingPool == null) {
            val targetDim = dim
            return requestOrGet(occId, fetch)
                ?.takeIf { it.size == targetDim * targetDim * 4 }
                ?.let { TerrainPreparedSlice.Uncompressed(targetDim, it) }
        }
        val key = PreparedTerrainSliceKey(
            id = mrId,
            companionOccId = occId,
            format = format,
            usage = TextureUsage.LINEAR_DATA,
        )
        return requestOrGetPreparedKey(key, fetch)
    }

    private fun requestOrGetPreparedKey(
        key: PreparedTerrainSliceKey,
        fetch: suspend (UUID) -> TextureData?,
    ): TerrainPreparedSlice? {
        val isPreparedNormal = !key.format.isCompressed && key.usage == TextureUsage.TANGENT_NORMAL
        val compressor = blockCompressor
        if (!isPreparedNormal && compressor == null) return null
        val pool = stagingPool ?: return null
        readyPrepared[key]?.let { return wrapPreparedSlice(it) }
        val backoff = retryAfterPrepared[key]
        if (backoff != null && (clockNanos() - backoff.retryAtNanos) < 0L) return null
        val requestGen = generation.get()
        val targetDim = dim
        if (inFlightPrepared.putIfAbsent(key, requestGen) != null) return null
        if (generation.get() != requestGen) {
            val _ = inFlightPrepared.remove(key, requestGen)
            return null
        }
        val settleId = key.companionOccId ?: key.id
        val _ = scope.launch {
            var builtSlice: CompressedTerrainSlice? = null
            try {
                val resampledRgba = if (key.companionOccId != null) {
                    val mrRgba = key.id?.let { mrId ->
                        val mrData = fetch(mrId)
                        val mrLevel0 = mrData?.levels?.firstOrNull()
                        if (mrData != null && mrLevel0 != null && !mrData.pixelFormat.isCompressed) {
                            resample(mrLevel0, mrData.width, mrData.height, targetDim, !mrData.isTopDown, key.usage)
                        } else {
                            null
                        }
                    }
                    if (key.id != null && mrRgba == null) {
                        null
                    } else {
                        val occData = fetch(key.companionOccId)
                        val occLevel0 = occData?.levels?.firstOrNull()
                        if (occData != null && occLevel0 != null && !occData.pixelFormat.isCompressed) {
                            val occRgba = resample(
                                occLevel0,
                                occData.width,
                                occData.height,
                                targetDim,
                                !occData.isTopDown,
                                TextureUsage.LINEAR_DATA,
                            )
                            compositeMrOcclusionRgba(mrRgba, occRgba, targetDim)
                        } else {
                            null
                        }
                    }
                } else {
                    val primaryId = key.id
                    val data = primaryId?.let { fetch(it) }
                    val level0 = data?.levels?.firstOrNull()
                    if (data != null && level0 != null && !data.pixelFormat.isCompressed) {
                        resample(level0, data.width, data.height, targetDim, !data.isTopDown, key.usage)
                    } else {
                        null
                    }
                }
                if (generation.get() != requestGen) return@launch
                if (resampledRgba != null) {
                    val preparedLevels = if (isPreparedNormal) {
                        buildTerrainNormalMipChain(resampledRgba, targetDim, compressor)
                    } else {
                        compressor?.compressMipChain(
                            rgbaTopDown = resampledRgba,
                            width = targetDim,
                            height = targetDim,
                            format = key.format,
                            usage = key.usage,
                        )
                    }
                    if (generation.get() != requestGen) return@launch
                    val expectedLevels = resolveTerrainPbrArrayMipLevels(targetDim)
                    if (preparedLevels != null && preparedLevels.size == expectedLevels) {
                        builtSlice = stageCompressedMipLevels(targetDim, key.format, preparedLevels, pool)
                        var published = false
                        synchronized(stateLock) {
                            if (generation.get() == requestGen) {
                                val cap = maxEntries.coerceAtLeast(1)
                                while (readyPrepared.size >= cap) {
                                    val oldest = readyPrepared.keys.firstOrNull { it != key } ?: break
                                    readyPrepared.remove(oldest)?.releaseAll()
                                }
                                readyPrepared.put(key, builtSlice)?.releaseAll()
                                val _ = retryAfterPrepared.remove(key)
                                published = true
                            }
                        }
                        if (!published) {
                            builtSlice.releaseAll()
                        }
                        builtSlice = null
                    } else {
                        synchronized(stateLock) {
                            if (generation.get() == requestGen) {
                                recordPreparedFailure(key)
                            }
                        }
                    }
                } else {
                    synchronized(stateLock) {
                        if (generation.get() == requestGen) {
                            recordPreparedFailure(key)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                builtSlice?.releaseAll()
                throw ce
            } catch (_: Throwable) {
                builtSlice?.releaseAll()
                synchronized(stateLock) {
                    if (generation.get() == requestGen) {
                        recordPreparedFailure(key)
                    }
                }
            } finally {
                val _ = inFlightPrepared.remove(key, requestGen)
                if (settleId != null) {
                    onJobSettled(settleId)
                }
            }
        }
        return null
    }

    private fun stageCompressedMipLevels(
        targetDim: Int,
        format: TexturePixelFormat,
        levels: List<ByteArray>,
        pool: NativeBufferPool,
    ): CompressedTerrainSlice {
        val staged = ArrayList<PooledMipBuffer>(levels.size)
        var size = targetDim
        try {
            for (levelIdx in levels.indices) {
                val bytes = levels[levelIdx]
                val buf = pool.acquire(bytes.size)
                try {
                    val _ = buf.put(bytes)
                    val _ = buf.flip()
                } catch (err: Throwable) {
                    pool.release(buf)
                    throw err
                }
                val _ = staged.add(
                    PooledMipBuffer(
                        level = levelIdx,
                        width = size,
                        height = size,
                        sizeInBytes = bytes.size,
                        buffer = buf,
                        pool = pool,
                    ),
                )
                size = (size shr 1).coerceAtLeast(1)
            }
            return CompressedTerrainSlice(dim = targetDim, format = format, mipLevels = staged)
        } catch (err: Throwable) {
            for (mip in staged) {
                mip.release()
            }
            throw err
        }
    }

    internal suspend fun awaitIdle() {
        scope.coroutineContext.job.children.toList().forEach { it.join() }
    }

    /**
     * Non-destructive runtime trim: clears cached slices and retry backoff markers and cancels
     * in-flight child downloads while keeping the parent [CoroutineScope] active for future requests.
     */
    fun trim() {
        synchronized(stateLock) {
            val _ = generation.incrementAndGet()
            ready.clear()
            inFlight.clear()
            retryAfter.clear()
            releaseAndClearPreparedLocked()
        }
        scope.coroutineContext.cancelChildren()
    }

    fun reset() {
        trim()
    }

    /** Evict specific cached slices (e.g. immediately after uploading them into GPU texture arrays). */
    fun evictAll(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        synchronized(stateLock) {
            for (id in ids) {
                val _ = ready.remove(id)
            }
        }
    }

    /** Evict specific cached compressed slices and release their cache-held staging buffer references. */
    internal fun evictPrepared(keys: Collection<PreparedTerrainSliceKey>) {
        if (keys.isEmpty()) return
        synchronized(stateLock) {
            for (key in keys) {
                readyPrepared.remove(key)?.releaseAll()
            }
        }
    }

    /**
     * Update target slice dimension and entry cap. Returns true when [newDim] changed (in which
     * case existing cached slices and in-flight downloads are trimmed so callers re-upload at the
     * new resolution).
     */
    fun updateConfig(newDim: Int, newMaxEntries: Int): Boolean {
        val dimChanged = newDim != dim
        val cap = newMaxEntries.coerceAtLeast(1)
        dim = newDim
        maxEntries = cap
        if (dimChanged) {
            trim()
        } else {
            synchronized(stateLock) {
                while (ready.size > cap) {
                    val oldest = ready.keys.firstOrNull() ?: break
                    val _ = ready.remove(oldest)
                }
                while (readyPrepared.size > cap) {
                    val oldest = readyPrepared.keys.firstOrNull() ?: break
                    readyPrepared.remove(oldest)?.releaseAll()
                }
            }
        }
        return dimChanged
    }

    private fun recordFailure(id: UUID) {
        recordBackoff(retryAfter, id)
    }

    private fun recordPreparedFailure(key: PreparedTerrainSliceKey) {
        recordBackoff(retryAfterPrepared, key)
    }

    private fun <K : Any> recordBackoff(map: ConcurrentHashMap<K, FailureBackoff>, key: K) {
        val safeInitial = initialBackoffNanos.coerceAtLeast(1L)
        val safeMax = maxBackoffNanos.coerceAtLeast(safeInitial)
        val now = clockNanos()
        val _ = map.compute(key) { _, prev ->
            val attempts = (prev?.attempts ?: 0) + 1
            val shift = (attempts - 1).coerceAtMost(30)
            val delay = try {
                Math.multiplyExact(safeInitial, 1L shl shift).coerceAtMost(safeMax)
            } catch (_: ArithmeticException) {
                safeMax
            }
            FailureBackoff(attempts = attempts, retryAtNanos = now + delay)
        }
    }

    private fun releaseAndClearPreparedLocked() {
        for (slice in readyPrepared.values) {
            slice.releaseAll()
        }
        readyPrepared.clear()
        inFlightPrepared.clear()
        retryAfterPrepared.clear()
    }

    /** Clear pending retry cooldowns (e.g. when texture capability becomes ready or changes). */
    fun clearRetryBackoffs() {
        retryAfter.clear()
        retryAfterPrepared.clear()
    }

    /** Permanently cancel the coroutine scope and drop all cached and in-flight state. */
    fun clear() {
        synchronized(stateLock) {
            val _ = generation.incrementAndGet()
            ready.clear()
            inFlight.clear()
            retryAfter.clear()
            releaseAndClearPreparedLocked()
        }
        scope.cancel()
    }

    companion object {
        const val INITIAL_RETRY_BACKOFF_NANOS: Long = 1_000_000_000L
        const val MAX_RETRY_BACKOFF_NANOS: Long = 60_000_000_000L
    }
}

/**
 * Unbind terrain detail and PBR array samplers to default textures, reset applied flags and shader
 * use uniforms, and retire the old array textures in strict unbind-before-retire order.
 */
inline fun <T : Any> releaseTerrainPbrArrays(
    state: TerrainPbrLayerState,
    normalArray: T?,
    mrArray: T?,
    rebindNormalDefault: () -> Unit,
    rebindMrDefault: () -> Unit,
    resetNormalUse: () -> Unit,
    resetMrUse: () -> Unit,
    retireTexture: (T) -> Unit,
    detailArray: T? = null,
    rebindDetailDefault: () -> Unit = {},
    resetDetailUse: () -> Unit = {},
    emissiveArray: T? = null,
    rebindEmissiveDefault: () -> Unit = {},
    resetEmissiveUse: () -> Unit = {},
    occlusionArray: T? = null,
    rebindOcclusionDefault: () -> Unit = {},
    resetOcclusionUse: () -> Unit = {},
) {
    var detailChanged = false
    var normalChanged = false
    var mrChanged = false
    var occlusionChanged = false
    var emissiveChanged = false
    for (i in 0..3) {
        if (state.detailApplied[i]) {
            state.detailApplied[i] = false
            detailChanged = true
        }
        if (state.normalApplied[i]) {
            state.normalApplied[i] = false
            normalChanged = true
        }
        if (state.mrApplied[i]) {
            state.mrApplied[i] = false
            mrChanged = true
        }
        if (state.occlusionApplied[i] || state.appliedOcclusionUse[i] != 0f) {
            state.occlusionApplied[i] = false
            state.appliedOcclusionUse[i] = 0f
            occlusionChanged = true
        }
        if (state.emissiveApplied[i]) {
            state.emissiveApplied[i] = false
            emissiveChanged = true
        }
    }
    if (detailArray != null) {
        rebindDetailDefault()
    }
    if (normalArray != null) {
        rebindNormalDefault()
    }
    if (mrArray != null) {
        rebindMrDefault()
    }
    if (occlusionArray != null) {
        rebindOcclusionDefault()
    }
    if (emissiveArray != null) {
        rebindEmissiveDefault()
    }
    if (detailChanged || detailArray != null) {
        resetDetailUse()
    }
    if (normalChanged || normalArray != null) {
        resetNormalUse()
    }
    if (mrChanged || mrArray != null) {
        resetMrUse()
    }
    if (occlusionChanged || occlusionArray != null) {
        resetOcclusionUse()
    }
    if (emissiveChanged || emissiveArray != null) {
        resetEmissiveUse()
    }
    if (detailArray != null) {
        retireTexture(detailArray)
    }
    if (normalArray != null) {
        retireTexture(normalArray)
    }
    if (mrArray != null) {
        retireTexture(mrArray)
    }
    if (occlusionArray != null) {
        retireTexture(occlusionArray)
    }
    if (emissiveArray != null) {
        retireTexture(emissiveArray)
    }
}

/**
 * Detach, rebind to defaults, and retire any secondary PBR array textures (`normalArrayTex`,
 * `mrArrayTex`, `emissiveArrayTex`) that are no longer needed because [pbrEnabled] is `false` or
 * all four terrain slots for that channel are cleared. Keeps `detailArrayTex` bound and intact.
 */
internal inline fun <T : Any> releaseUnusedSecondaryTerrainPbrArrays(
    state: TerrainPbrLayerState,
    uploader: TerrainPbrArrayUploader<T>,
    pbrEnabled: Boolean,
    rebindNormalDefault: () -> Unit,
    rebindMrDefault: () -> Unit,
    rebindEmissiveDefault: () -> Unit,
    resetNormalUse: () -> Unit,
    resetMrUse: () -> Unit,
    resetOcclusionUse: () -> Unit,
    resetEmissiveUse: () -> Unit,
    retireTexture: (T) -> Unit,
) {
    val releaseNormal = (!pbrEnabled || state.normalApplied.none { it }) && uploader.normalArrayTex != null
    val releaseMr = (
        !pbrEnabled ||
            (state.mrApplied.none { it } && state.occlusionApplied.none { it })
        ) && uploader.mrArrayTex != null
    val releaseEmissive = (!pbrEnabled || state.emissiveApplied.none { it }) && uploader.emissiveArrayTex != null
    if (!releaseNormal && !releaseMr && !releaseEmissive) return

    val detached = uploader.detachSecondaryArrays(
        detachNormal = releaseNormal,
        detachMr = releaseMr,
        detachEmissive = releaseEmissive,
    )
    if (releaseNormal) {
        for (i in 0..3) {
            state.normalApplied[i] = false
        }
    }
    if (releaseMr) {
        for (i in 0..3) {
            state.mrApplied[i] = false
            state.occlusionApplied[i] = false
            state.appliedOcclusionUse[i] = 0f
        }
    }
    if (releaseEmissive) {
        for (i in 0..3) {
            state.emissiveApplied[i] = false
        }
    }
    if (detached.normal != null) {
        rebindNormalDefault()
    }
    if (detached.mr != null) {
        rebindMrDefault()
    }
    if (detached.emissive != null) {
        rebindEmissiveDefault()
    }
    if (detached.normal != null) {
        resetNormalUse()
    }
    if (detached.mr != null) {
        resetMrUse()
        resetOcclusionUse()
    }
    if (detached.emissive != null) {
        resetEmissiveUse()
    }
    detached.normal?.let(retireTexture)
    detached.mr?.let(retireTexture)
    detached.emissive?.let(retireTexture)
}
