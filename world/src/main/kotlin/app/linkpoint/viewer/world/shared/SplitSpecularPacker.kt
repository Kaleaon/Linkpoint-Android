package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpecularChannelMode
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
 * Cache key for a CPU-composited RGBA8 split `KHR_materials_specular` texture pair.
 */
data class SplitSpecularKey(
    val specularTextureId: UUID,
    val specularTextureTransform: TextureTransform,
    val specularColorTextureId: UUID,
    val specularColorTextureTransform: TextureTransform,
    val targetMaxDimension: Int,
)

/**
 * True for texture ids that must never be fetched or packed as a split-specular source: the null
 * UUID, a Bakes on Mesh sentinel, or a built-in invisible texture. A `SPLIT` key carrying one of
 * these in either slot has no real source texture for that channel, so packing is refused and
 * callers keep the progressive single-channel fallback instead of fetching a sentinel.
 */
fun isDisallowedSplitSpecularTextureId(id: UUID): Boolean = (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) ||
    AvatarTextureSlots.isBomSentinel(id) ||
    AvatarTextureSlots.isInvisibleTexture(id)

/** True when either source id in this key is disallowed; see [isDisallowedSplitSpecularTextureId]. */
fun SplitSpecularKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(specularTextureId) ||
    isDisallowedSplitSpecularTextureId(specularColorTextureId)

/**
 * Output of [packSplitSpecularRgba]: a bottom-up `RGBA8` [TextureData] whose RGB channels come from
 * `specularColorTexture` (sRGB byte space) and whose alpha channel comes from `specularTexture`
 * (linear byte space).
 */
data class PackedSpecularResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active specular texture, UV transform, and shader channel mask for a face.
 *
 * - For single-channel (`ALPHA_ONLY`, `RGB_ONLY`) and `PACKED_RGBA` materials, selects the source
 *   texture directly on a zero-copy fast path with no CPU compositing.
 * - For `SPLIT` materials, selects the packed RGBA texture when ready (`mask = 3f`), or falls back
 *   progressively to whichever source texture is already resident (`RGB_ONLY` `2f` or `ALPHA_ONLY`
 *   `1f`), and signals [needsPacking] so callers can enqueue background compositing.
 */
data class ProgressiveSpecularSelection<T>(
    val texture: T?,
    val transform: TextureTransform,
    val channelMask: Float,
    val usingPackedRgba: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive specular selection shared by Filament (`WorldRenderer`) and OpenGL ES
 * (`GlesWorldRenderer`).
 */
fun <T> resolveProgressiveSpecular(
    mode: SpecularChannelMode,
    specularTexture: T?,
    specularTransform: TextureTransform,
    specularColorTexture: T?,
    specularColorTransform: TextureTransform,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveSpecularSelection<T> = when (mode) {
    SpecularChannelMode.NONE -> ProgressiveSpecularSelection(
        texture = null,
        transform = TextureTransform(),
        channelMask = SpecularChannelMode.MASK_NONE,
        usingPackedRgba = false,
        needsPacking = false,
    )

    SpecularChannelMode.ALPHA_ONLY -> ProgressiveSpecularSelection(
        texture = specularTexture,
        transform = specularTransform,
        channelMask = if (specularTexture != null) SpecularChannelMode.MASK_ALPHA else SpecularChannelMode.MASK_NONE,
        usingPackedRgba = false,
        needsPacking = false,
    )

    SpecularChannelMode.RGB_ONLY -> ProgressiveSpecularSelection(
        texture = specularColorTexture,
        transform = specularColorTransform,
        channelMask = if (specularColorTexture != null) SpecularChannelMode.MASK_RGB else SpecularChannelMode.MASK_NONE,
        usingPackedRgba = false,
        needsPacking = false,
    )

    SpecularChannelMode.PACKED_RGBA -> {
        val tex = specularColorTexture ?: specularTexture
        ProgressiveSpecularSelection(
            texture = tex,
            transform = specularColorTransform,
            channelMask = if (tex != null) SpecularChannelMode.MASK_RGBA else SpecularChannelMode.MASK_NONE,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }

    SpecularChannelMode.SPLIT -> when {
        packedTexture != null -> ProgressiveSpecularSelection(
            texture = packedTexture,
            transform = packedTransform ?: TextureTransform(),
            channelMask = SpecularChannelMode.MASK_RGBA,
            usingPackedRgba = true,
            needsPacking = false,
        )

        specularColorTexture != null -> ProgressiveSpecularSelection(
            texture = specularColorTexture,
            transform = specularColorTransform,
            channelMask = SpecularChannelMode.MASK_RGB,
            usingPackedRgba = false,
            needsPacking = true,
        )

        specularTexture != null -> ProgressiveSpecularSelection(
            texture = specularTexture,
            transform = specularTransform,
            channelMask = SpecularChannelMode.MASK_ALPHA,
            usingPackedRgba = false,
            needsPacking = true,
        )

        else -> ProgressiveSpecularSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SpecularChannelMode.MASK_NONE,
            usingPackedRgba = false,
            needsPacking = true,
        )
    }
}

/**
 * Convenience overload deriving [SpecularChannelMode] and transforms directly from [ResolvedPbr].
 */
fun <T> resolveProgressiveSpecular(
    pbr: ResolvedPbr?,
    specularTexture: T?,
    specularColorTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveSpecularSelection<T> {
    if (pbr == null) {
        return ProgressiveSpecularSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SpecularChannelMode.MASK_NONE,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    return resolveProgressiveSpecular(
        mode = pbr.specularChannelMode,
        specularTexture = specularTexture,
        specularTransform = pbr.specularTextureTransform,
        specularColorTexture = specularColorTexture,
        specularColorTransform = pbr.specularColorTextureTransform,
        packedTexture = packedTexture,
        packedTransform = packedTransform,
    )
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_specular` textures.
 *
 * Packs sRGB RGB from [colorData] (`specularColorTexture`) and linear alpha from [alphaData]
 * (`specularTexture`) into a single bottom-up `RGBA8` [TextureData] (suitable for `SRGB8_A8`
 * GPU upload).
 *
 * - Output dimensions are `(max(w1, w2), max(h1, h2))` proportionally clamped to [maxDimension].
 * - When [colorTransform] == [alphaTransform], transforms are not baked into pixels and
 *   [PackedSpecularResult.outputTransform] preserves the shared transform (taking a zero-resample
 *   byte-copy fast path when dimensions and row orientation also match).
 * - When [colorTransform] != [alphaTransform], each texture's `KHR_texture_transform` (matching
 *   `khrUv()` in both Filament and OpenGL ES shaders) is baked into the output texels and
 *   [PackedSpecularResult.outputTransform] is identity [TextureTransform].
 */
fun packSplitSpecularRgba(
    colorData: TextureData,
    alphaData: TextureData,
    colorTransform: TextureTransform = TextureTransform(),
    alphaTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
): PackedSpecularResult? {
    if (colorData.pixelFormat != TexturePixelFormat.RGBA8 || alphaData.pixelFormat != TexturePixelFormat.RGBA8) {
        return null
    }
    val cw = colorData.width
    val ch = colorData.height
    val aw = alphaData.width
    val ah = alphaData.height
    if (cw <= 0 || ch <= 0 || aw <= 0 || ah <= 0) return null
    val colorSrc = colorData.levels.firstOrNull() ?: return null
    val alphaSrc = alphaData.levels.firstOrNull() ?: return null
    if (colorSrc.size < cw * ch * 4 || alphaSrc.size < aw * ah * 4) return null

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = max(cw, aw)
    val rawH = max(ch, ah)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val bakeTransforms = colorTransform != alphaTransform
    val outRgba = ByteArray(outW * outH * 4)

    if (!bakeTransforms && cw == outW && ch == outH && aw == outW && ah == outH &&
        !colorData.isTopDown && !alphaData.isTopDown
    ) {
        var i = 0
        val totalBytes = outRgba.size
        while (i < totalBytes) {
            outRgba[i] = colorSrc[i]
            outRgba[i + 1] = colorSrc[i + 1]
            outRgba[i + 2] = colorSrc[i + 2]
            outRgba[i + 3] = alphaSrc[i + 3]
            i += 4
        }
    } else {
        val colorCos = cos(colorTransform.rotation.toDouble()).toFloat()
        val colorSin = sin(colorTransform.rotation.toDouble()).toFloat()
        val alphaCos = cos(alphaTransform.rotation.toDouble()).toFloat()
        val alphaSin = sin(alphaTransform.rotation.toDouble()).toFloat()
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()

        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val cu: Float
                val cv: Float
                val au: Float
                val av: Float
                if (bakeTransforms) {
                    val cKuvX = u * colorTransform.scaleU
                    val cKuvY = v * colorTransform.scaleV
                    cu = cKuvX * colorCos + cKuvY * colorSin + colorTransform.offsetU
                    cv = -cKuvX * colorSin + cKuvY * colorCos + colorTransform.offsetV

                    val aKuvX = u * alphaTransform.scaleU
                    val aKuvY = v * alphaTransform.scaleV
                    au = aKuvX * alphaCos + aKuvY * alphaSin + alphaTransform.offsetU
                    av = -aKuvX * alphaSin + aKuvY * alphaCos + alphaTransform.offsetV
                } else {
                    cu = u
                    cv = v
                    au = u
                    av = v
                }

                val dst = (y * outW + x) * 4
                sampleBilinearRgb(
                    src = colorSrc,
                    width = cw,
                    height = ch,
                    isTopDown = colorData.isTopDown,
                    u = cu,
                    v = cv,
                    dst = outRgba,
                    dstOffset = dst,
                )
                outRgba[dst + 3] = sampleBilinearAlpha(
                    src = alphaSrc,
                    width = aw,
                    height = ah,
                    isTopDown = alphaData.isTopDown,
                    u = au,
                    v = av,
                )
            }
        }
    }

    val levels = if (generateMipChain) {
        TextureOps.buildSrgbMipChain(outRgba, outW, outH)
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
        hasAlpha = true,
        levels = levels,
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(outW, outH),
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = TextureUsage.SRGB_COLOR,
        isTopDown = false,
    )
    return PackedSpecularResult(
        data = packedData,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else colorTransform,
        estimatedBytes = totalBytes,
    )
}

private fun wrapUnit(coord: Float): Float {
    val wrapped = coord - floor(coord.toDouble()).toFloat()
    return if (wrapped < 0f) {
        wrapped + 1f
    } else if (wrapped >= 1f) {
        0f
    } else {
        wrapped
    }
}

private fun sampleBilinearRgb(
    src: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
    dst: ByteArray,
    dstOffset: Int,
) {
    val wu = wrapUnit(u)
    val wv = wrapUnit(v)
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

    val i00 = (y0 * width + x0) * 4
    val i10 = (y0 * width + x1) * 4
    val i01 = (y1 * width + x0) * 4
    val i11 = (y1 * width + x1) * 4

    val w00 = (1f - tx) * (1f - ty)
    val w10 = tx * (1f - ty)
    val w01 = (1f - tx) * ty
    val w11 = tx * ty

    for (c in 0..2) {
        val v00 = src[i00 + c].toInt() and 0xFF
        val v10 = src[i10 + c].toInt() and 0xFF
        val v01 = src[i01 + c].toInt() and 0xFF
        val v11 = src[i11 + c].toInt() and 0xFF
        val blended = v00 * w00 + v10 * w10 + v01 * w01 + v11 * w11
        dst[dstOffset + c] = blended.roundToInt().coerceIn(0, 255).toByte()
    }
}

private fun sampleBilinearAlpha(
    src: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
): Byte {
    val wu = wrapUnit(u)
    val wv = wrapUnit(v)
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

    val a00 = src[(y0 * width + x0) * 4 + 3].toInt() and 0xFF
    val a10 = src[(y0 * width + x1) * 4 + 3].toInt() and 0xFF
    val a01 = src[(y1 * width + x0) * 4 + 3].toInt() and 0xFF
    val a11 = src[(y1 * width + x1) * 4 + 3].toInt() and 0xFF

    val w00 = (1f - tx) * (1f - ty)
    val w10 = tx * (1f - ty)
    val w01 = (1f - tx) * ty
    val w11 = tx * ty

    val blended = a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11
    return blended.roundToInt().coerceIn(0, 255).toByte()
}

/**
 * Thread-safe bounded LRU background cache for CPU-packed split `KHR_materials_specular` RGBA8
 * textures, shared across Filament (`WorldRenderer`) and OpenGL ES 3.0 (`GlesWorldRenderer`).
 */
class SplitSpecularPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    private val workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
) {
    private val lock = Any()
    private val lru = LinkedHashMap<SplitSpecularKey, PackedSpecularResult>(16, 0.75f, true)
    private val inFlight = HashSet<SplitSpecularKey>()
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
    fun get(key: SplitSpecularKey): PackedSpecularResult? =
        if (key.hasDisallowedTextureId()) null else synchronized(lock) { lru[key] }

    /** Directly insert a pre-packed result (used by tests and synchronous helpers). */
    fun put(key: SplitSpecularKey, result: PackedSpecularResult): List<SplitSpecularKey> {
        if (key.hasDisallowedTextureId()) return emptyList()
        return synchronized(lock) { putLocked(key, result) }
    }

    /**
     * Returns the cached [PackedSpecularResult] for [key] if resident, or enqueues a single
     * deduplicated background worker job that fetches both uncompressed RGBA8 source textures via
     * [fetchUncompressed], composites them with [packSplitSpecularRgba], and stores the result.
     */
    fun getOrEnqueue(
        key: SplitSpecularKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((SplitSpecularKey) -> Unit)? = null,
    ): PackedSpecularResult? {
        if (key.hasDisallowedTextureId()) return null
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
                    val colorData = fetchUncompressed(key.specularColorTextureId, key.targetMaxDimension)
                    val alphaData = fetchUncompressed(key.specularTextureId, key.targetMaxDimension)
                    if (colorData != null && alphaData != null) {
                        val packed = packSplitSpecularRgba(
                            colorData = colorData,
                            alphaData = alphaData,
                            colorTransform = key.specularColorTextureTransform,
                            alphaTransform = key.specularTextureTransform,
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

    /** Adjusts the maximum concurrent packing jobs for [deviceTier] (1 worker on [DeviceTier.CONSTRAINED]). */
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

    private fun putLocked(key: SplitSpecularKey, result: PackedSpecularResult): List<SplitSpecularKey> {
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
    ): List<SplitSpecularKey> {
        val evicted = ArrayList<SplitSpecularKey>()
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
