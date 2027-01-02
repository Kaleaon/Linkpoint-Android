package app.linkpoint.core.image

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.cache.PartialCacheEntry
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.DiagnosticsTrace
import app.linkpoint.core.net.AssetTelemetryCounters
import app.linkpoint.core.net.BoundedFailureCache
import app.linkpoint.core.net.DynamicConcurrencyGate
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.PriorityConcurrencyGate
import app.linkpoint.core.net.PriorityToken
import app.linkpoint.core.net.completedFailureOrNull
import app.linkpoint.core.net.completedValueOrNull
import app.linkpoint.core.net.isCompletedSuccess
import app.linkpoint.core.scene.AvatarTextureSlots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads textures from the region's GetTexture capability and decodes them (JPEG 2000).
 *
 * Supports two-tier progressive decoding:
 *  1. **Predictive low-res mipmaps ([requestMip] / [peekMip]):** Quickly decodes only the
 *     coarse JPEG 2000 wavelet levels (e.g., 32–128 px) for objects in the player's immediate
 *     outer frustum before they enter the viewport, keeping CPU decode and RAM tiny.
 *  2. **Full-resolution viewport textures ([request] / [peek]):** Decodes up to [maxDimension]
 *     reusing the already-downloaded/disk-cached J2K codestream with zero duplicate HTTP fetches.
 */
class TextureFetcher(
    internal val http: Http,
    internal val scope: CoroutineScope,
    internal val capability: () -> String?,
    maxDimension: Int = DEFAULT_MAX_DIMENSION,
    maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    internal val diskCache: DiskByteCache? = null,
    maxPreloadConcurrent: Int = DEFAULT_MAX_PRELOAD_CONCURRENT,
    maxDecodedCacheBytes: Long = DEFAULT_MAX_DECODED_CACHE_BYTES,
    maxMipCacheBytes: Long = DEFAULT_MAX_MIP_CACHE_BYTES,
    maxAvatarConcurrent: Int = DEFAULT_MAX_AVATAR_CONCURRENT,
    internal val generateCpuMipChain: Boolean = true,
    blockCompressor: TextureBlockCompressor? = null,
    initialCompressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
    maxStagedRawBytes: Long = DEFAULT_MAX_STAGED_RAW_BYTES,
    maxHttpConcurrent: Int = DEFAULT_HTTP_CONCURRENCY,
    maxResponseBytes: Int = MAX_TEXTURE_RESPONSE_BYTES,
    maxSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
    tierMaxDimension: Int = MAX_SUPPORTED_DIMENSION,
    internal val localTextureResolver: ((UUID) -> TextureData?)? = null,
    internal val bakedTextureResolver: ((UUID) -> TextureData?)? = null,
    maxFailureEntries: Int = DEFAULT_MAX_FAILURE_ENTRIES,
    maxRequestedTargets: Int = DEFAULT_MAX_REQUESTED_TARGETS,
    maxLocalPreparedEntries: Int = LocalTextureRegistry.DEFAULT_MAX_ENTRIES,
    maxLocalPreparedBytes: Long = LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES,
    failureRetryAfterMs: Long = DEFAULT_FAILURE_RETRY_AFTER_MS,
    failureClock: () -> Long = System::currentTimeMillis,
    maxPreloadDecodeConcurrent: Int = DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT,
) {
    private val capLock = Any()
    private val concurrencyLock = Any()

    @Volatile
    private var _tierMaxDimension: Int = tierMaxDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)

    /** Active memory-tier texture dimension ceiling (clamped to 1..1024px). */
    val tierMaxDimension: Int get() = _tierMaxDimension

    @Volatile
    private var _maxDecodedCacheBytes: Long = maxDecodedCacheBytes.coerceAtLeast(0L)

    /** Active decoded full-texture RAM cache budget in bytes. */
    val maxDecodedCacheBytes: Long get() = _maxDecodedCacheBytes

    @Volatile
    private var _maxMipCacheBytes: Long = maxMipCacheBytes.coerceAtLeast(0L)

    /** Active decoded preview-mip RAM cache budget in bytes. */
    val maxMipCacheBytes: Long get() = _maxMipCacheBytes

    @Volatile
    internal var _maxLocalPreparedEntries: Int = maxLocalPreparedEntries.coerceAtLeast(1)

    /** Active entry-count ceiling for prepared local textures retained across GPU release. */
    val maxLocalPreparedEntries: Int get() = _maxLocalPreparedEntries

    @Volatile
    internal var _maxLocalPreparedBytes: Long = maxLocalPreparedBytes.coerceAtLeast(1L)

    /** Active JVM heap byte ceiling for prepared local textures retained across GPU release. */
    val maxLocalPreparedBytes: Long get() = _maxLocalPreparedBytes

    @Volatile
    private var _maxResponseBytes: Int = maxResponseBytes.coerceAtLeast(1)

    /** Active HTTP texture response size ceiling in bytes. */
    val maxResponseBytes: Int get() = _maxResponseBytes

    @Volatile
    private var _maxSourcePixels: Long = maxSourcePixels.coerceAtLeast(1L)

    /** Active JPEG 2000 source pixel ceiling. */
    val maxSourcePixels: Long get() = _maxSourcePixels

    @Volatile
    private var requestedMaxDimension: Int = maxDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)

    @Volatile
    private var _hardwareMaxDimension: Int = MAX_SUPPORTED_DIMENSION

    @Volatile
    private var _maxDimension: Int = computeEffectiveMaxDimensionLocked()

    @Volatile
    internal var _sceneFetchPaused: Boolean = false

    /** True while 3D scene texture HTTP downloads are paused (e.g. Pocket 3D-Off mode). */
    val sceneFetchPaused: Boolean get() = _sceneFetchPaused

    /**
     * Pause or resume new 3D scene texture HTTP downloads at runtime without altering capability
     * URLs or recording negative-cache failures. Cached RAM entries remain readable while paused.
     */
    fun setSceneFetchPaused(paused: Boolean) {
        _sceneFetchPaused = paused
    }

    /** Currently active effective texture decode dimension ceiling (clamped to tier, hardware, and 1024px limits). */
    val maxDimension: Int get() = _maxDimension

    /** Active GPU hardware texture dimension ceiling (e.g. `GL_MAX_TEXTURE_SIZE`). */
    val hardwareMaxDimension: Int get() = _hardwareMaxDimension

    /** Total texture RAM/disk cache hits recorded by this fetcher. */
    val cacheHitCount: Long get() = telemetry.totalCacheHits

    /** Total texture cache misses requiring an HTTP fetch recorded by this fetcher. */
    val cacheMissCount: Long get() = telemetry.missCount

    /** Total in-flight texture requests coalesced onto an existing download or decode job. */
    val cacheCoalescedJoinCount: Long get() = telemetry.coalescedJoinCount

    /** Ratio of texture cache hits to total lookups in `[0f, 1f]`, or `null` when unmeasured. */
    val cacheHitRate: Float? get() = telemetry.overallCacheHitRate

    /** Resets texture cache hit, miss, coalesced join, and asset telemetry counters (primarily for tests). */
    fun resetCacheTelemetry() {
        telemetry.reset()
        rangeTelemetry.reset()
    }

    /**
     * Update the user/preset texture resolution cap safely across threads.
     *
     * Clamps the effective cap to `[MIN_PRELOAD_MIP_DIM, min(MAX_SUPPORTED_DIMENSION, hardwareMaxDimension)]`.
     * - When lowered, evicts in-memory `fullCache` and `mipCache` entries exceeding the new cap.
     * - When raised, clears `requestedTargets` for entries below the new cap so close surfaces
     *   re-decode from cached raw J2K bytes without extra HTTP fetches.
     */
    fun updateMaxDimension(dimension: Int) {
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            val clampedRequested = dimension.coerceIn(MIN_PRELOAD_MIP_DIM, MAX_SUPPORTED_DIMENSION)
            requestedMaxDimension = clampedRequested
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Apply the active GPU hardware texture size ceiling (such as `GL_MAX_TEXTURE_SIZE`).
     * Non-positive values are ignored. Effective [maxDimension] never exceeds `min(1024, hardwareMaxDimension)`.
     */
    fun updateHardwareMaxDimension(maxTextureSize: Int) {
        if (maxTextureSize <= 0) return
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            _hardwareMaxDimension = maxTextureSize.coerceAtLeast(MIN_PRELOAD_MIP_DIM)
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Update memory-tier decode dimension, HTTP response size, J2K source pixel, and HTTP/decode
     * concurrency ceilings safely across threads after runtime device-tier reclassification
     * without cancelling in-flight requests.
     *
     * Evicts oversized in-memory `fullCache` and `mipCache` entries when the effective
     * [maxDimension] drops without clearing on-disk raw J2K caches.
     */
    fun updateTierLimits(tier: TextureMemoryTier) {
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            _tierMaxDimension = tier.maxAllowedDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)
            _maxResponseBytes = tier.maxResponseBytes.coerceAtLeast(1)
            _maxSourcePixels = tier.maxSourcePixels.coerceAtLeast(1L)
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        updateBaselineConcurrencyLimits(TextureConcurrencyLimits.fromTier(tier))
        synchronized(localPreparedLock) {
            _maxLocalPreparedEntries = tier.maxLocalPreparedEntries.coerceAtLeast(1)
            _maxLocalPreparedBytes = tier.maxLocalPreparedBytes.coerceAtLeast(1L)
            evictLocalPreparedToLimitsLocked(protectedKey = null)
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Update in-memory decoded texture, mip, and staged raw byte budgets safely across threads,
     * immediately evicting excess oldest LRU entries from `fullCache` and `mipCache` without
     * touching on-disk caches.
     */
    fun updateCacheLimits(
        maxDecodedCacheBytes: Long = this.maxDecodedCacheBytes,
        maxMipCacheBytes: Long = this.maxMipCacheBytes,
        maxStagedRawBytes: Long = this.maxStagedRawBytesLimit,
    ) {
        val evictedFull = ArrayList<UsageCacheKey>()
        val evictedMip = ArrayList<UsageCacheKey>()
        synchronized(decodedLock) {
            val nextDecodedCap = maxDecodedCacheBytes.coerceAtLeast(0L)
            val nextMipCap = maxMipCacheBytes.coerceAtLeast(0L)
            _maxDecodedCacheBytes = nextDecodedCap
            _maxMipCacheBytes = nextMipCap
            _maxStagedRawBytesLimit = maxStagedRawBytes.coerceAtLeast(0L)
            if (nextDecodedCap > 0L && fullDecodedBytes > nextDecodedCap) {
                val it = fullDecodedLru.entries.iterator()
                while (fullDecodedBytes > nextDecodedCap && it.hasNext()) {
                    val entry = it.next()
                    fullDecodedBytes -= entry.value
                    evictedFull += entry.key
                    it.remove()
                }
            }
            if (nextMipCap > 0L && mipDecodedBytes > nextMipCap) {
                val it = mipDecodedLru.entries.iterator()
                while (mipDecodedBytes > nextMipCap && it.hasNext()) {
                    val entry = it.next()
                    mipDecodedBytes -= entry.value
                    evictedMip += entry.key
                    it.remove()
                }
            }
            fullFailures.clear()
            mipFailures.clear()
        }
        for (victim in evictedFull) {
            val d = fullCache[victim]
            if (d != null && d.isCompletedSuccess()) {
                val _ = fullCache.remove(victim, d)
            }
            removeRequestedTarget(victim)
        }
        for (victim in evictedMip) {
            val m = mipCache[victim]
            if (m != null && m.isCompletedSuccess()) {
                val _ = mipCache.remove(victim, m)
            }
        }
        pruneRequestedTargets { key, _ -> !fullCache.containsKey(key) }
    }

    private fun computeEffectiveMaxDimensionLocked(): Int {
        val ceiling = minOf(MAX_SUPPORTED_DIMENSION, _tierMaxDimension, _hardwareMaxDimension)
        return requestedMaxDimension.coerceAtMost(ceiling).coerceAtLeast(1)
    }

    internal data class UsageCacheKey(
        val id: UUID,
        val usage: TextureUsage,
    )

    internal fun expectedPixelFormatFor(
        hasAlpha: Boolean,
        usage: TextureUsage,
        profile: TextureCompressionProfile,
        highPriority: Boolean = false,
        distantOrPressured: Boolean = false,
    ): TexturePixelFormat = if (usage.isTangentNormalMap) {
        if (hasAlpha && !usage.isLuminanceBump) TexturePixelFormat.RGBA8 else profile.normalMapFormat
    } else {
        profile.formatFor(
            hasAlpha = hasAlpha,
            usage = usage,
            highPriority = highPriority,
            distantOrPressured = distantOrPressured,
        )
    }

    internal fun isPixelFormatCompatibleWithProfile(
        format: TexturePixelFormat,
        hasAlpha: Boolean,
        usage: TextureUsage,
        profile: TextureCompressionProfile,
    ): Boolean {
        if (usage.isTangentNormalMap) {
            return format == expectedPixelFormatFor(hasAlpha, usage, profile)
        }
        if (!profile.isEnabled) {
            return format == TexturePixelFormat.RGBA8
        }
        if (!usage.isSrgbColor) {
            return format == profile.formatFor(hasAlpha)
        }
        return format == profile.formatFor(hasAlpha) ||
            format == (if (hasAlpha) profile.worldDiffuseAlphaFormat else profile.worldDiffuseOpaqueFormat) ||
            format == (if (hasAlpha) profile.pressureDiffuseAlphaFormat else profile.pressureDiffuseOpaqueFormat)
    }

    private fun reconcileCachesForCapChange(oldCap: Int, newCap: Int) {
        if (newCap == oldCap) return
        evictAllLocalPrepared()
        if (newCap < oldCap) {
            for ((key, deferred) in ArrayList(fullCache.entries)) {
                val data = deferred.completedValueOrNull() ?: continue
                if (maxOf(data.width, data.height) > newCap || data.targetMaxDimension > newCap) {
                    if (fullCache.remove(key, deferred)) {
                        untrackFullDecoded(key)
                        removeRequestedTarget(key)
                    }
                }
            }
            for ((key, deferred) in ArrayList(mipCache.entries)) {
                val data = deferred.completedValueOrNull() ?: continue
                if (maxOf(data.width, data.height) > newCap || data.targetMaxDimension > newCap) {
                    if (mipCache.remove(key, deferred)) {
                        untrackMipDecoded(key)
                    }
                }
            }
            pruneRequestedTargets { _, target -> target > newCap }
        } else {
            pruneRequestedTargets { _, target -> target < newCap }
        }
    }

    @Volatile
    private var _maxStagedRawBytesLimit: Long = maxStagedRawBytes.coerceAtLeast(0L)

    /** Active limit on in-flight staged raw J2K bytes held in memory. */
    val maxStagedRawBytesLimit: Long get() = _maxStagedRawBytesLimit

    /** Maximum cumulative in-flight raw J2K staging bytes retained in JVM memory. */
    val maxStagedRawBytes: Long get() = _maxStagedRawBytesLimit

    @Volatile
    internal var compressionProfile: TextureCompressionProfile = initialCompressionProfile

    @Volatile
    internal var activeBlockCompressor: TextureBlockCompressor? = blockCompressor

    /**
     * Driven by the active renderer when VRAM utilization or thermal pressure is elevated so new
     * world diffuse decodes automatically step down to higher-ratio compression (e.g. ASTC 8x8).
     */
    @Volatile
    var compressionPressureElevated: Boolean = false

    /** Currently active GPU block-compression target profile. */
    val activeCompressionProfile: TextureCompressionProfile get() = compressionProfile

    /**
     * Configure hardware block compression for subsequent background texture decodes.
     * Called once at Filament [GpuTextures] startup after probing `Texture.isTextureFormatSupported`.
     */
    fun configureCompression(
        profile: TextureCompressionProfile,
        compressor: TextureBlockCompressor?,
    ) {
        compressionProfile = profile
        activeBlockCompressor = compressor
        evictAllLocalPrepared()
        val effectiveProfile = if (compressor != null) profile else TextureCompressionProfile.UNCOMPRESSED
        for ((key, deferred) in ArrayList(fullCache.entries)) {
            val data = deferred.completedValueOrNull() ?: continue
            if (!isPixelFormatCompatibleWithProfile(data.pixelFormat, data.hasAlpha, data.usage, effectiveProfile)) {
                if (fullCache.remove(key, deferred)) {
                    untrackFullDecoded(key)
                    removeRequestedTarget(key)
                }
            }
        }
        for ((key, deferred) in ArrayList(mipCache.entries)) {
            val data = deferred.completedValueOrNull() ?: continue
            if (!isPixelFormatCompatibleWithProfile(data.pixelFormat, data.hasAlpha, data.usage, effectiveProfile)) {
                if (mipCache.remove(key, deferred)) {
                    untrackMipDecoded(key)
                }
            }
        }
    }
    internal fun computeHttpConcurrencyLimit(
        maxConcurrent: Int,
        maxPreloadConcurrent: Int,
        maxAvatarConcurrent: Int,
        maxHttpConcurrent: Int,
    ): Int = (maxConcurrent + maxPreloadConcurrent + maxAvatarConcurrent)
        .coerceAtLeast(maxHttpConcurrent)
        .coerceAtLeast(1)

    internal val httpClock: () -> Long = failureClock

    @Volatile
    internal var httpRetryDelay: suspend (Long) -> Unit = { delay(it) }

    internal val effectiveMaxResponseBytes: Int get() = _maxResponseBytes.coerceAtLeast(1)
    internal val diskGate = Semaphore(DISK_CONCURRENCY)
    internal val httpGate = PriorityConcurrencyGate<TextureHttpPriority>(
        initialLimit = computeHttpConcurrencyLimit(
            maxConcurrent = maxConcurrent,
            maxPreloadConcurrent = maxPreloadConcurrent,
            maxAvatarConcurrent = maxAvatarConcurrent,
            maxHttpConcurrent = maxHttpConcurrent,
        ),
        initialReservedHighPriorityPermits = 0,
        isHighPriority = { it.isHighPriority },
        clockMs = failureClock,
    )
    private var baselineConcurrencyLimits: TextureConcurrencyLimits = TextureConcurrencyLimits(
        maxConcurrent = maxConcurrent,
        maxAvatarConcurrent = maxAvatarConcurrent,
        maxPreloadConcurrent = maxPreloadConcurrent,
        maxHttpConcurrent = computeHttpConcurrencyLimit(
            maxConcurrent = maxConcurrent,
            maxPreloadConcurrent = maxPreloadConcurrent,
            maxAvatarConcurrent = maxAvatarConcurrent,
            maxHttpConcurrent = maxHttpConcurrent,
        ),
        maxPreloadDecodeConcurrent = maxPreloadDecodeConcurrent,
    ).normalized()

    private var thermalConcurrencyCeiling: TextureConcurrencyLimits? = null
    private var dataSaverConcurrencyCeiling: TextureConcurrencyLimits? = null

    internal val preloadHttpGate = DynamicConcurrencyGate(baselineConcurrencyLimits.maxPreloadConcurrent)
    internal val worldDecodeGate = DynamicConcurrencyGate(baselineConcurrencyLimits.maxConcurrent)
    internal val avatarDecodeGate = DynamicConcurrencyGate(baselineConcurrencyLimits.maxAvatarConcurrent)
    internal val preloadDecodeGate = DynamicConcurrencyGate(baselineConcurrencyLimits.maxPreloadDecodeConcurrent)

    val maxConcurrent: Int get() = worldDecodeGate.maxPermits
    val maxPreloadConcurrent: Int get() = preloadHttpGate.maxPermits
    val maxAvatarConcurrent: Int get() = avatarDecodeGate.maxPermits
    val maxPreloadDecodeConcurrent: Int get() = preloadDecodeGate.maxPermits
    val httpConcurrencyLimit: Int get() = httpGate.maxPermits

    /**
     * Update the independent thermal / Battery Saver concurrency ceiling (`null` clears this
     * constraint) and recompose active gate limits with baseline tier and Cellular Data Saver caps
     * without cancelling in-flight requests or decodes.
     */
    fun updateThermalConcurrencyCeiling(ceiling: TextureConcurrencyLimits?) {
        synchronized(concurrencyLock) {
            thermalConcurrencyCeiling = ceiling?.normalized()
            applyEffectiveConcurrencyLimitsLocked()
        }
    }

    /**
     * Update the independent Cellular Data Saver concurrency ceiling (`null` clears this
     * constraint) and recompose active gate limits with baseline tier and thermal / Battery Saver
     * caps without cancelling in-flight requests or decodes.
     */
    fun updateDataSaverConcurrencyCeiling(ceiling: TextureConcurrencyLimits?) {
        synchronized(concurrencyLock) {
            dataSaverConcurrencyCeiling = ceiling?.normalized()
            applyEffectiveConcurrencyLimitsLocked()
        }
    }

    internal fun updateBaselineConcurrencyLimits(limits: TextureConcurrencyLimits) {
        synchronized(concurrencyLock) {
            baselineConcurrencyLimits = limits.normalized()
            applyEffectiveConcurrencyLimitsLocked()
        }
    }

    private fun applyEffectiveConcurrencyLimitsLocked() {
        val effective = TextureConcurrencyPolicy.compose(
            baseline = baselineConcurrencyLimits,
            thermalCeiling = thermalConcurrencyCeiling,
            dataSaverCeiling = dataSaverConcurrencyCeiling,
        )
        httpGate.updateLimit(effective.maxHttpConcurrent)
        preloadHttpGate.updateLimit(effective.maxPreloadConcurrent)
        worldDecodeGate.updateLimit(effective.maxConcurrent)
        avatarDecodeGate.updateLimit(effective.maxAvatarConcurrent)
        preloadDecodeGate.updateLimit(effective.maxPreloadDecodeConcurrent)
    }
    internal val stagedRawBytes = AtomicLong(0L)

    internal val currentStagedRawBytes: Long get() = stagedRawBytes.get()

    internal val fullCache = ConcurrentHashMap<UsageCacheKey, Deferred<Result<TextureData>>>()
    internal val mipCache = ConcurrentHashMap<UsageCacheKey, Deferred<Result<TextureData>>>()
    internal val fullFailures = BoundedFailureCache<UsageCacheKey>(
        maxEntries = maxFailureEntries,
        clock = failureClock,
        retryAfterMs = failureRetryAfterMs,
    )
    internal val mipFailures = BoundedFailureCache<UsageCacheKey>(
        maxEntries = maxFailureEntries,
        clock = failureClock,
        retryAfterMs = failureRetryAfterMs,
    )
    internal val localPreparedLock = Any()
    internal val localPreparedCache = LinkedHashMap<UsageCacheKey, CachedLocalTexture>(16, 0.75f, true)
    internal var localPreparedBytes: Long = 0L
    internal val localPreparedEpoch = AtomicLong(0L)
    internal val localPrepInFlight = ConcurrentHashMap<UsageCacheKey, InFlightLocalPrep>()
    private val requestedTargetsCeiling: Int = maxRequestedTargets.coerceAtLeast(1)
    internal val requestedTargetsLock = Any()
    internal val requestedTargets = object : LinkedHashMap<UsageCacheKey, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UsageCacheKey, Int>?): Boolean = size > requestedTargetsCeiling
    }

    internal val fullCacheEntryCount: Int get() = fullCache.size
    internal val mipCacheEntryCount: Int get() = mipCache.size
    internal val fullFailureEntryCount: Int get() = fullFailures.size
    internal val mipFailureEntryCount: Int get() = mipFailures.size
    internal val requestedTargetsEntryCount: Int get() = synchronized(requestedTargetsLock) { requestedTargets.size }
    internal val localPreparedEntryCount: Int get() = synchronized(localPreparedLock) { localPreparedCache.size }
    internal val localPreparedCacheBytes: Long get() = synchronized(localPreparedLock) { localPreparedBytes }

    internal fun getRequestedTarget(key: UsageCacheKey): Int? = synchronized(requestedTargetsLock) {
        requestedTargets[key]
    }

    internal fun putRequestedTarget(key: UsageCacheKey, target: Int) {
        synchronized(requestedTargetsLock) {
            requestedTargets[key] = target
        }
    }

    internal fun removeRequestedTarget(key: UsageCacheKey) {
        synchronized(requestedTargetsLock) {
            val _ = requestedTargets.remove(key)
        }
    }

    internal fun removeRequestedTargetIfValue(key: UsageCacheKey, expected: Int) {
        synchronized(requestedTargetsLock) {
            if (requestedTargets[key] == expected) {
                val _ = requestedTargets.remove(key)
            }
        }
    }

    private fun pruneRequestedTargets(shouldRemove: (UsageCacheKey, Int) -> Boolean) {
        synchronized(requestedTargetsLock) {
            val it = requestedTargets.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (shouldRemove(entry.key, entry.value)) {
                    it.remove()
                }
            }
        }
    }

    private fun clearRequestedTargets() {
        synchronized(requestedTargetsLock) {
            requestedTargets.clear()
        }
    }

    /** Listener notified off-lock when a full-resolution decode, local preparation, or failure completes. */
    interface CompletionListener {
        fun onFullReady(id: UUID, usage: TextureUsage)
        fun onFailed(id: UUID, usage: TextureUsage)
    }

    private val completionListeners = CopyOnWriteArrayList<CompletionListener>()

    internal val completionListenerCount: Int get() = completionListeners.size

    fun addCompletionListener(listener: CompletionListener) {
        val _ = completionListeners.addIfAbsent(listener)
    }

    fun removeCompletionListener(listener: CompletionListener) {
        val _ = completionListeners.remove(listener)
    }

    internal fun notifyFullReady(id: UUID, usage: TextureUsage) {
        if (completionListeners.isEmpty()) return
        for (listener in completionListeners) {
            listener.onFullReady(id, usage)
        }
    }

    internal fun notifyFailed(id: UUID, usage: TextureUsage) {
        if (completionListeners.isEmpty()) return
        for (listener in completionListeners) {
            listener.onFailed(id, usage)
        }
    }

    /**
     * Evict prepared local texture entries (and cancel any in-flight preparation jobs) for [id].
     * Called on explicit local texture removal or format incompatibility, never on normal post-upload
     * [release].
     */
    fun evictLocalPrepared(id: UUID, usage: TextureUsage? = null) {
        evictLocalPreparedInternal(id, usage)
    }

    /**
     * Evict all prepared local texture entries and cancel all in-flight local preparation jobs.
     * Called on session reset, explicit local texture clear, memory trim, or compression/cap changes.
     */
    fun evictAllLocalPrepared() {
        evictAllLocalPreparedInternal()
    }
    internal class InFlightRawFetch(
        val deferred: Deferred<Result<TextureRawFetchResult>>,
        val priorityToken: PriorityToken<TextureHttpPriority>,
        val targetBytes: Int?,
        val isFullRequest: Boolean,
    )

    internal val inFlightRaw = ConcurrentHashMap<UUID, InFlightRawFetch>()
    internal val generation = AtomicLong(0L)

    /** Bounded LRU accounting for completed decoded pixels still awaiting GPU upload. */
    internal val decodedLock = Any()
    private val fullDecodedLru = LinkedHashMap<UsageCacheKey, Long>(32, 0.75f, true)
    private var fullDecodedBytes = 0L
    private val mipDecodedLru = LinkedHashMap<UsageCacheKey, Long>(32, 0.75f, true)
    private var mipDecodedBytes = 0L

    /** Small bounded in-memory raw J2K ring for preview->full promotion when [diskCache] is null. */
    internal val rawMemLock = Any()
    internal val rawMemLru = object : LinkedHashMap<UUID, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, ByteArray>?): Boolean = size > MAX_IN_MEMORY_RAW_PROMOTION
    }
    internal val rawPartialMemLru = object : LinkedHashMap<UUID, PartialCacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, PartialCacheEntry>?): Boolean = size > MAX_IN_MEMORY_RAW_PROMOTION
    }
    internal val compressedDiskKeysByTexture = ConcurrentHashMap<UUID, MutableSet<String>>()

    internal val _preloadedMipCount = AtomicLong(0L)
    internal val _upgradedToFullCount = AtomicLong(0L)
    internal val telemetry = AssetTelemetryCounters()
    internal val rangeTelemetry = TextureRangeTelemetryCounters()

    /** Snapshot of texture cache hits, misses, HTTP errors, active HTTP requests, and decode latency. */
    fun telemetrySnapshot(): AssetFetcherTelemetry = telemetry.snapshot(pending)

    /** Snapshot of progressive Range requests, partial cache hits, continuations, fallbacks, and per-tier HTTP waits. */
    fun rangeTelemetrySnapshot(): TextureRangeTelemetry = rangeTelemetry.snapshot()

    /** Total number of predictive low-res preview mipmaps decoded since session start. */
    val preloadedMipCount: Long get() = _preloadedMipCount.get()

    /** Total number of textures promoted from a predictive preview mipmap to full resolution. */
    val upgradedToFullCount: Long get() = _upgradedToFullCount.get()

    /** Current JVM heap bytes held by completed full-res decoded textures awaiting GPU upload. */
    val decodedFullBytes: Long get() = synchronized(decodedLock) { fullDecodedBytes }

    /** Current JVM heap bytes held by completed preview mipmaps awaiting GPU upload. */
    val decodedMipBytes: Long get() = synchronized(decodedLock) { mipDecodedBytes }

    /** Full-resolution decoded texture, or null while downloading/decoding or failed. */
    internal fun isNullUuid(id: UUID): Boolean = id.mostSignificantBits == 0L && id.leastSignificantBits == 0L

    fun peek(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): TextureData? {
        if (isNullUuid(id) || AvatarTextureSlots.isBomSentinel(id)) return null
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            if (usage.isLuminanceBump) return null
            return peekLocalTexture(id, usage)
        }
        val key = UsageCacheKey(id, usage)
        val value = fullCache[key]?.completedValueOrNull()
        if (value != null) {
            synchronized(decodedLock) { val _ = fullDecodedLru[key] }
            return value
        }
        if (bakedTextureResolver != null) {
            return peekBakedTexture(id)
        }
        return null
    }

    /** Predictive low-resolution preview mipmap if decoded (and not yet released). */
    fun peekMip(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): TextureData? {
        if (isNullUuid(id) || AvatarTextureSlots.isBomSentinel(id)) return null
        if (LocalTextureRegistry.isLocalTextureId(id)) return null
        val key = UsageCacheKey(id, usage)
        val value = mipCache[key]?.completedValueOrNull() ?: return null
        synchronized(decodedLock) { val _ = mipDecodedLru[key] }
        return value
    }

    /** Returns full-resolution [TextureData] if ready, otherwise the predictive preview mipmap if ready. */
    fun peekBest(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): TextureData? = peek(id, usage) ?: peekMip(id, usage)

    /** True when either a full-resolution fetch or a predictive preview mip fetch is active or decoded. */
    fun hasAny(id: UUID, usage: TextureUsage? = null): Boolean {
        if (isNullUuid(id) || AvatarTextureSlots.isBomSentinel(id)) return false
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            return localTextureResolver?.invoke(id) != null
        }
        if (bakedTextureResolver?.invoke(id) != null) {
            return true
        }
        if (usage != null) {
            val key = UsageCacheKey(id, usage)
            return fullCache.containsKey(key) || mipCache.containsKey(key)
        }
        return TextureUsage.entries.any { u ->
            val key = UsageCacheKey(id, u)
            fullCache.containsKey(key) || mipCache.containsKey(key)
        }
    }

    fun failure(id: UUID, usage: TextureUsage? = null): Throwable? {
        if (isNullUuid(id) || AvatarTextureSlots.isBomSentinel(id)) return null
        if (usage != null) {
            val key = UsageCacheKey(id, usage)
            return fullCache[key]?.completedFailureOrNull()
                ?: mipCache[key]?.completedFailureOrNull()
                ?: fullFailures.get(key)
                ?: mipFailures.get(key)
        }
        for (u in TextureUsage.entries) {
            val key = UsageCacheKey(id, u)
            fullCache[key]?.completedFailureOrNull()?.let { return it }
            mipCache[key]?.completedFailureOrNull()?.let { return it }
            fullFailures.get(key)?.let { return it }
            mipFailures.get(key)?.let { return it }
        }
        return null
    }

    /**
     * Drop the decoded pixels of a finished full-resolution texture once uploaded to the GPU, so
     * they do not pile up on the heap. Failures are kept in bounded tombstones so bad textures are
     * not immediately re-requested.
     */
    fun release(id: UUID, usage: TextureUsage? = null) {
        val usages = if (usage != null) listOf(usage) else TextureUsage.entries
        for (u in usages) {
            val key = UsageCacheKey(id, u)
            val d = fullCache[key]
            if (d == null) {
                removeRequestedTarget(key)
            } else if (d.isCompletedSuccess()) {
                if (fullCache.remove(key, d)) {
                    untrackFullDecoded(key)
                }
                removeRequestedTarget(key)
            }
            releaseMip(id, u)
        }
        if (usage == null || !hasAny(id)) {
            synchronized(rawMemLock) {
                val _ = rawMemLru.remove(id)
                val _ = rawPartialMemLru.remove(id)
            }
        }
    }

    /** Drop decoded pixels of a completed predictive preview mipmap (e.g., after GPU upload). */
    fun releaseMip(id: UUID, usage: TextureUsage? = null) {
        val usages = if (usage != null) listOf(usage) else TextureUsage.entries
        for (u in usages) {
            val key = UsageCacheKey(id, u)
            val m = mipCache[key]
            if (m != null && m.isCompletedSuccess()) {
                mipCache.remove(key, m)
                untrackMipDecoded(key)
            }
        }
    }

    /**
     * Evict completed decoded pixel buffers under OS memory pressure. Raw J2K codestreams remain
     * in [diskCache], so any visible texture still needed can re-decode without hitting the network.
     */
    fun trimMemory() {
        val fullKeys: List<UsageCacheKey>
        val mipKeys: List<UsageCacheKey>
        synchronized(decodedLock) {
            fullKeys = fullDecodedLru.keys.toList()
            mipKeys = mipDecodedLru.keys.toList()
            fullDecodedLru.clear()
            fullDecodedBytes = 0L
            mipDecodedLru.clear()
            mipDecodedBytes = 0L
            fullFailures.clear()
            mipFailures.clear()
        }
        for (key in fullKeys) {
            val d = fullCache[key]
            if (d != null && d.isCompletedSuccess()) fullCache.remove(key, d)
        }
        for (key in mipKeys) {
            val m = mipCache[key]
            if (m != null && m.isCompletedSuccess()) mipCache.remove(key, m)
        }
        pruneRequestedTargets { key, _ -> fullCache[key]?.let { !it.isCompleted } != true }
        synchronized(rawMemLock) {
            rawMemLru.clear()
            rawPartialMemLru.clear()
        }
        evictAllLocalPrepared()
    }

    /** Number of full-resolution texture jobs currently in flight. */
    val pending: Int get() = fullCache.values.count { !it.isCompleted } + localPrepInFlight.values.count { !it.job.isCompleted }

    /** Number of predictive low-res mipmap preload jobs currently in flight. */
    val preloadPending: Int get() = mipCache.values.count { !it.isCompleted }

    /**
     * Start a full-resolution texture download/decode if not already started.
     * Reuses cached/in-flight raw J2K bytes if a predictive mip preload already downloaded them.
     * When [highPriority] is true (self/nearby avatars, BoM layers, worn attachments), decodes on
     * the dedicated [avatarDecodeGate] so avatars never stall behind distant scenery textures.
     * Returns false while no capability is known yet and nothing is cached.
     */
    fun request(
        id: UUID,
        highPriority: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean = requestForDistance(id, targetMaxDimension = maxDimension, highPriority = highPriority, usage = usage)

    /**
     * Lumiya-inspired distance/screen-size targeted JPEG 2000 decode: decodes up to
     * [targetMaxDimension] (clamped to `[MIN_PRELOAD_MIP_DIM, maxDimension]`). If the camera
     * later approaches close enough that [targetMaxDimension] is at least 2x higher than the
     * currently queued/decoded target, upgrades seamlessly from the cached raw J2K codestream.
     */
    fun requestForDistance(
        id: UUID,
        targetMaxDimension: Int,
        highPriority: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        isDistant: Boolean = false,
    ): Boolean {
        if (isNullUuid(id)) return false
        if (AvatarTextureSlots.isBomSentinel(id)) return false
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            if (usage.isLuminanceBump) return false
            return requestLocalTexturePreparation(id, highPriority = highPriority, usage = usage)
        }
        return requestForDistanceDeferred(
            id = id,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            usage = usage,
            isDistant = isDistant,
        ) != null
    }

    /**
     * Progressive avatar texture request coalesced onto the dedicated high-priority avatar decode
     * lane. Avoids launching a redundant low-resolution preview decode alongside an immediate
     * full-resolution request for the same texture UUID.
     */
    fun requestAvatarProgressive(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean = requestForDistance(id, targetMaxDimension = targetMaxDimension, highPriority = true, usage = usage)

    /**
     * Suspends until the texture for [id] is downloaded and decoded as uncompressed RGBA8
     * (or returns `null` if no capability is available or decoding fails). Intended for
     * lightweight 2D UI previews such as resident profile portraits and pick/classified snapshots.
     */
    suspend fun awaitTexture(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
    ): TextureData? {
        if (isNullUuid(id)) return null
        if (AvatarTextureSlots.isBomSentinel(id)) return null
        val activeMax = targetMaxDimension.coerceIn(1, maxDimension.coerceAtLeast(1))
        peek(id)?.takeUnless { it.pixelFormat.isCompressed || it.pixelFormat == TexturePixelFormat.RG8 }?.let {
            telemetry.recordRamHit()
            return it
        }
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            return localTextureResolver?.invoke(id)
        }
        bakedTextureResolver?.invoke(id)?.let { baked ->
            telemetry.recordRamHit()
            return baked
        }
        if (compressionProfile.isEnabled && activeBlockCompressor != null) {
            val cacheKey = cacheKeyFor(id)
            val cap = capability()
            if (cap == null && !hasLocalRaw(id, cacheKey)) return null
            val reqGen = generation.get()
            val expectedDirGen = diskCache?.dirGeneration()
            return runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val priority = classifyTextureHttpPriority(
                    highPriority = false,
                    isPreload = false,
                    targetMaxDimension = activeMax,
                    effectiveMaxDimension = maxDimension.coerceAtLeast(1),
                )
                var rawResult: TextureRawFetchResult? = fetchRawBytes(
                    id = id,
                    cacheKey = cacheKey,
                    capturedCap = cap,
                    reqGen = reqGen,
                    expectedDirGen = expectedDirGen,
                    isPreload = false,
                    priority = priority,
                    targetMaxDimension = activeMax,
                )
                var rawBytes: ByteArray? = rawResult!!.bytes
                var stagedBytes = 0L
                val rawSize = rawBytes!!.size.toLong()
                if (tryReserveStagedBytes(rawSize)) {
                    stagedBytes = rawSize
                } else if (diskCache != null && diskCache.enabled) {
                    rawBytes = null
                }
                try {
                    worldDecodeGate.withPermit {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        val fetched = if (rawBytes != null) {
                            rawResult!!
                        } else {
                            (if (expectedDirGen == null || diskCache?.dirGeneration() == expectedDirGen) readDiskCachedRaw(cacheKey) else null)?.let {
                                TextureRawFetchResult(bytes = it, isComplete = true, totalBytes = it.size.toLong(), fromPartialCache = false)
                            } ?: fetchRawBytes(
                                id = id,
                                cacheKey = cacheKey,
                                capturedCap = cap,
                                reqGen = reqGen,
                                expectedDirGen = expectedDirGen,
                                isPreload = false,
                                priority = priority,
                                targetMaxDimension = activeMax,
                            )
                        }
                        rawBytes = null
                        rawResult = null
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        withContext(Dispatchers.Default) {
                            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                            val decodeStartNs = System.nanoTime()
                            DiagnosticsTrace.section("Linkpoint.TextureDecode") {
                                val bytesToDecode = fetched.bytes
                                val discard = J2kHeader.discardLevelsFor(bytesToDecode, activeMax)
                                val img = decodeWithPartialFallback(
                                    id = id,
                                    cacheKey = cacheKey,
                                    capturedCap = cap,
                                    reqGen = reqGen,
                                    priority = priority,
                                    initial = fetched,
                                    discardLevels = discard,
                                    targetMaxDimension = activeMax,
                                    isPreload = false,
                                    expectedDirGen = expectedDirGen,
                                )
                                TextureOps.fromImage(
                                    img = img,
                                    isPreviewMip = false,
                                    generateCpuMipChain = false,
                                    targetMaxDimension = activeMax,
                                )
                            }.also {
                                telemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                            }
                        }
                    }
                } finally {
                    if (stagedBytes > 0L) {
                        stagedRawBytes.addAndGet(-stagedBytes)
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }.getOrNull()
        }
        val deferred = requestForDistanceDeferred(id, targetMaxDimension = activeMax) ?: return null
        return runCatching {
            deferred.await().getOrNull()
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrNull()
    }

    /** Currently requested target max dimension for [id], or null if not yet requested. */
    fun requestedTargetDimension(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): Int? = if (isNullUuid(id) || AvatarTextureSlots.isBomSentinel(id)) {
        null
    } else {
        getRequestedTarget(UsageCacheKey(id, usage))
    }

    /**
     * Start (or join) a distance-targeted full-resolution async stream for [id] and invoke
     * [onReady] or [onFailed] once decoded. Invokes immediately when already completed.
     * Returns `false` if no capability or local cached codestream is currently available.
     */
    fun observeFullAsync(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
        highPriority: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        isDistant: Boolean = false,
        onReady: (TextureData) -> Unit,
        onFailed: (Throwable) -> Unit = {},
    ): Boolean {
        val deferred = requestForDistanceDeferred(
            id = id,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            usage = usage,
            isDistant = isDistant,
        ) ?: return false
        deferred.invokeOnCompletion { cause ->
            if (cause != null) {
                onFailed(cause)
            } else {
                val value = deferred.completedValueOrNull()
                if (value != null) {
                    onReady(value)
                } else {
                    deferred.completedFailureOrNull()?.let(onFailed)
                }
            }
        }
        return true
    }

    /**
     * Start (or join) a low-resolution preview mipmap async stream for [id] and invoke
     * [onReady] or [onFailed] once decoded. Returns `false` if already present/queued or
     * when no capability/local cache is available.
     */
    fun observeMipAsync(
        id: UUID,
        targetMaxDimension: Int = DEFAULT_PRELOAD_MIP_DIM,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        onReady: (TextureData) -> Unit,
        onFailed: (Throwable) -> Unit = {},
    ): Boolean {
        val deferred = requestMipDeferred(id, targetMaxDimension, usage = usage).deferred ?: return false
        deferred.invokeOnCompletion { cause ->
            if (cause != null) {
                onFailed(cause)
            } else {
                val value = deferred.completedValueOrNull()
                if (value != null) {
                    onReady(value)
                } else {
                    deferred.completedFailureOrNull()?.let(onFailed)
                }
            }
        }
        return true
    }

    /**
     * Predictively preload a lower-resolution JPEG 2000 mipmap (bounded by [targetMaxDimension])
     * for an object approaching the player's viewport.
     *
     * Never duplicates an active full-resolution fetch or an already-queued preview mip, and runs
     * on its own preload concurrency gate so active viewport textures are never starved.
     *
     * Returns `true` if a new predictive mip preload was queued, or `false` if already present,
     * failed, or no capability is available.
     */
    fun requestMip(
        id: UUID,
        targetMaxDimension: Int = DEFAULT_PRELOAD_MIP_DIM,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean = requestMipDeferred(id, targetMaxDimension, usage = usage).newlyQueued

    fun clear() {
        synchronized(decodedLock) {
            val _ = generation.incrementAndGet()
            fullDecodedLru.clear()
            fullDecodedBytes = 0L
            mipDecodedLru.clear()
            mipDecodedBytes = 0L
            fullFailures.clear()
            mipFailures.clear()
            clearRequestedTargets()
        }
        synchronized(rawMemLock) {
            rawMemLru.clear()
            rawPartialMemLru.clear()
        }
        compressedDiskKeysByTexture.clear()
        evictAllLocalPrepared()
        val fullSnapshot = ArrayList(fullCache.values)
        val mipSnapshot = ArrayList(mipCache.values)
        val rawSnapshot = ArrayList(inFlightRaw.values)
        fullCache.clear()
        mipCache.clear()
        inFlightRaw.clear()
        for (d in fullSnapshot) if (!d.isCompleted) d.cancel()
        for (d in mipSnapshot) if (!d.isCompleted) d.cancel()
        for (entry in rawSnapshot) if (!entry.deferred.isCompleted) entry.deferred.cancel()
    }

    internal fun trackFullDecoded(key: UsageCacheKey, byteCount: Long, reqGen: Long): Boolean {
        val evicted = ArrayList<UsageCacheKey>()
        synchronized(decodedLock) {
            if (generation.get() != reqGen) return false
            fullDecodedLru.remove(key)?.let { fullDecodedBytes -= it }
            fullDecodedLru[key] = byteCount
            fullDecodedBytes += byteCount
            if (maxDecodedCacheBytes > 0L && fullDecodedBytes > maxDecodedCacheBytes) {
                val it = fullDecodedLru.entries.iterator()
                while (fullDecodedBytes > maxDecodedCacheBytes && it.hasNext()) {
                    val entry = it.next()
                    if (entry.key == key) continue
                    fullDecodedBytes -= entry.value
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        if (generation.get() != reqGen) return false
        for (victim in evicted) {
            val d = fullCache[victim]
            if (d != null && d.isCompletedSuccess() && fullCache.remove(victim, d)) {
                removeRequestedTarget(victim)
            }
        }
        return true
    }

    internal fun trackMipDecoded(key: UsageCacheKey, byteCount: Long, reqGen: Long): Boolean {
        val evicted = ArrayList<UsageCacheKey>()
        synchronized(decodedLock) {
            if (generation.get() != reqGen) return false
            mipDecodedLru.remove(key)?.let { mipDecodedBytes -= it }
            mipDecodedLru[key] = byteCount
            mipDecodedBytes += byteCount
            if (maxMipCacheBytes > 0L && mipDecodedBytes > maxMipCacheBytes) {
                val it = mipDecodedLru.entries.iterator()
                while (mipDecodedBytes > maxMipCacheBytes && it.hasNext()) {
                    val entry = it.next()
                    if (entry.key == key) continue
                    mipDecodedBytes -= entry.value
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        if (generation.get() != reqGen) return false
        for (victim in evicted) {
            val m = mipCache[victim]
            if (m != null && m.isCompletedSuccess()) {
                val _ = mipCache.remove(victim, m)
            }
        }
        return true
    }

    internal fun untrackFullDecoded(key: UsageCacheKey) {
        synchronized(decodedLock) {
            fullDecodedLru.remove(key)?.let { fullDecodedBytes = (fullDecodedBytes - it).coerceAtLeast(0L) }
        }
    }

    internal fun untrackMipDecoded(key: UsageCacheKey) {
        synchronized(decodedLock) {
            mipDecodedLru.remove(key)?.let { mipDecodedBytes = (mipDecodedBytes - it).coerceAtLeast(0L) }
        }
    }

    internal fun cacheKeyFor(id: UUID): String = "tex_$id"

    internal fun compressedCacheKeyFor(
        id: UUID,
        targetMaxDimension: Int,
        isPreview: Boolean,
        profile: TextureCompressionProfile,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        tierTag: String = "",
    ): String = formatAndTrackCompressedCacheKey(id, targetMaxDimension, isPreview, profile, usage, tierTag)

    companion object {
        const val MIN_PRELOAD_MIP_DIM: Int = 32
        const val DEFAULT_PRELOAD_MIP_DIM: Int = 64
        const val AVATAR_PRELOAD_MIP_DIM: Int = 128
        const val DISTANT_COMPRESSION_MAX_DIM: Int = 256
        const val DEFAULT_MAX_DIMENSION: Int = 512
        const val MAX_SUPPORTED_DIMENSION: Int = 1024
        const val DEFAULT_MAX_CONCURRENT: Int = 3
        const val DEFAULT_MAX_PRELOAD_CONCURRENT: Int = 2
        const val DEFAULT_MAX_AVATAR_CONCURRENT: Int = 3
        const val DEFAULT_MAX_DECODED_CACHE_BYTES: Long = 24L * 1024 * 1024
        const val MAX_TEXTURE_RESPONSE_BYTES: Int = 32 * 1024 * 1024
        const val DEFAULT_MAX_MIP_CACHE_BYTES: Long = 6L * 1024 * 1024
        private const val DISK_CONCURRENCY: Int = 4
        const val DEFAULT_HTTP_CONCURRENCY: Int = 8
        const val DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT: Int = 1
        const val DEFAULT_MAX_STAGED_RAW_BYTES: Long = 8L * 1024 * 1024
        const val DEFAULT_MAX_FAILURE_ENTRIES: Int = BoundedFailureCache.DEFAULT_MAX_ENTRIES
        const val DEFAULT_FAILURE_RETRY_AFTER_MS: Long = BoundedFailureCache.DEFAULT_RETRY_AFTER_MS
        const val DEFAULT_MAX_REQUESTED_TARGETS: Int = 1024
        private const val MAX_IN_MEMORY_RAW_PROMOTION: Int = 32
        internal const val TIMEOUT_MS: Int = 15_000
        internal const val MAX_HTTP_ATTEMPTS: Int = 2
        internal const val HTTP_RETRY_DELAY_MS: Long = 100L
        internal val HEADERS = mapOf("Accept" to "image/x-j2c")

        /** Construct a [TextureFetcher] configured with the limits of [tier]. */
        fun forMemoryTier(
            tier: TextureMemoryTier,
            http: Http,
            scope: CoroutineScope,
            capability: () -> String?,
            diskCache: DiskByteCache? = null,
            maxDecodedCacheBytes: Long = tier.maxDecodedCacheBytes,
            maxMipCacheBytes: Long = tier.maxMipCacheBytes,
            generateCpuMipChain: Boolean = true,
            blockCompressor: TextureBlockCompressor? = null,
            initialCompressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
            maxDimension: Int = tier.maxDimension,
            maxStagedRawBytes: Long = DEFAULT_MAX_STAGED_RAW_BYTES,
            localTextureResolver: ((UUID) -> TextureData?)? = null,
            bakedTextureResolver: ((UUID) -> TextureData?)? = null,
        ): TextureFetcher = TextureFetcher(
            http = http,
            scope = scope,
            capability = capability,
            maxDimension = maxDimension,
            maxConcurrent = tier.maxConcurrent,
            diskCache = diskCache,
            maxPreloadConcurrent = tier.maxPreloadConcurrent,
            maxDecodedCacheBytes = maxDecodedCacheBytes,
            maxMipCacheBytes = maxMipCacheBytes,
            maxAvatarConcurrent = tier.maxAvatarConcurrent,
            generateCpuMipChain = generateCpuMipChain,
            blockCompressor = blockCompressor,
            initialCompressionProfile = initialCompressionProfile,
            maxStagedRawBytes = maxStagedRawBytes,
            maxHttpConcurrent = tier.maxHttpConcurrent,
            maxResponseBytes = tier.maxResponseBytes,
            maxSourcePixels = tier.maxSourcePixels,
            tierMaxDimension = tier.maxAllowedDimension,
            localTextureResolver = localTextureResolver,
            bakedTextureResolver = bakedTextureResolver,
            maxLocalPreparedEntries = tier.maxLocalPreparedEntries,
            maxLocalPreparedBytes = tier.maxLocalPreparedBytes,
        )
    }
}
