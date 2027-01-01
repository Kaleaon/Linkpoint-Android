package app.linkpoint.core.net

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.DiagnosticsTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Arrays
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.ceil

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Deferred<Result<T>>.completedValueOrNull(): T? = if (isCompleted && !isCancelled) getCompleted().getOrNull() else null

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Deferred<Result<T>>.completedFailureOrNull(): Throwable? = if (isCompleted && !isCancelled) getCompleted().exceptionOrNull() else null

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Deferred<Result<T>>.isCompletedSuccess(): Boolean = isCompleted && !isCancelled && getCompleted().isSuccess

internal class NoCapabilityException(message: String) : IOException(message)

/**
 * Build a capability asset URL for [queryParam]=[id], replacing any stale
 * same-name query parameter already present in the capability URL instead of
 * appending a duplicate the simulator might resolve to the stale value.
 * Other query parameters and any fragment are preserved.
 */
internal fun capabilityAssetUrl(capabilityUrl: String, queryParam: String, id: UUID): String {
    val fragment = capabilityUrl.substringAfter('#', "")
    val base = capabilityUrl.substringBefore('#')
    val path = base.substringBefore('?')
    val kept = base.substringAfter('?', "")
        .split('&')
        .filter { it.isNotEmpty() && it.substringBefore('=') != queryParam }
    val query = (kept + "$queryParam=$id").joinToString("&")
    return if (fragment.isEmpty()) "$path?$query" else "$path?$query#$fragment"
}

/**
 * Zero-allocation primitive atomic counters for asset fetcher cache, HTTP, and decode telemetry.
 * Derived averages and immutable [AssetFetcherTelemetry] snapshots are computed only on demand.
 */
internal class AssetTelemetryCounters(
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val ramHits = AtomicLong(0L)
    private val diskHits = AtomicLong(0L)
    private val rawRamHits = AtomicLong(0L)
    private val rawDiskHits = AtomicLong(0L)
    private val misses = AtomicLong(0L)
    private val coalescedJoins = AtomicLong(0L)
    private val httpErrors = AtomicLong(0L)
    private val httpErrors429 = AtomicLong(0L)
    private val httpErrors5xx = AtomicLong(0L)
    private val httpErrors4xx = AtomicLong(0L)
    private val httpTimeouts = AtomicLong(0L)
    private val httpRetries = AtomicLong(0L)
    private val activeHttpRequests = AtomicInteger(0)
    private val decodeCount = AtomicLong(0L)
    private val decodeTotalMicros = AtomicLong(0L)
    private val decodeMaxMicros = AtomicLong(0L)
    private val decodeLastMicros = AtomicLong(0L)
    private val httpFetchCount = AtomicLong(0L)
    private val httpFetchTotalMicros = AtomicLong(0L)
    private val httpFetchMaxMicros = AtomicLong(0L)
    private val httpFetchLastMicros = AtomicLong(0L)
    private val httpBytesIn = AtomicLong(0L)
    private val rangeRequests = AtomicLong(0L)
    private val partialCacheHits = AtomicLong(0L)
    private val continuationFetches = AtomicLong(0L)
    private val fullBodyFallbacks = AtomicLong(0L)

    /** Fixed-size circular latency sample rings and scratch buffer (zero per-request allocations) for rolling p50/p95 percentiles. */
    private val latencyLock = Any()
    private val decodeSamplesMicros = LongArray(LATENCY_WINDOW_SIZE)
    private var decodeSampleHead: Int = 0
    private var decodeSampleCount: Int = 0
    private val httpFetchSamplesMicros = LongArray(LATENCY_WINDOW_SIZE)
    private var httpFetchSampleHead: Int = 0
    private var httpFetchSampleCount: Int = 0
    private val sortScratchMicros = LongArray(LATENCY_WINDOW_SIZE)

    /** Fixed-size circular bucket ring buffer (zero per-request allocations) for sliding-window HTTP error rate and bandwidth. */
    private val windowLock = Any()
    private val bucketEpochSec = LongArray(HTTP_ERROR_WINDOW_BUCKETS) { Long.MIN_VALUE }
    private val bucketHttpAttempts = LongArray(HTTP_ERROR_WINDOW_BUCKETS)
    private val bucketHttpErrors = LongArray(HTTP_ERROR_WINDOW_BUCKETS)
    private val bucketHttpBytesIn = LongArray(HTTP_ERROR_WINDOW_BUCKETS)
    private var firstHttpBytesAtMs: Long = Long.MIN_VALUE

    val ramHitCount: Long get() = ramHits.get()
    val diskHitCount: Long get() = diskHits.get()
    val rawRamHitCount: Long get() = rawRamHits.get()
    val rawDiskHitCount: Long get() = rawDiskHits.get()
    val totalCacheHits: Long get() = ramHits.get() + diskHits.get() + rawRamHits.get() + rawDiskHits.get()
    val missCount: Long get() = misses.get()
    val coalescedJoinCount: Long get() = coalescedJoins.get()
    val httpBytesInCount: Long get() = httpBytesIn.get()

    val overallCacheHitRate: Float?
        get() {
            val hits = totalCacheHits
            val total = hits + misses.get()
            return if (total > 0L) (hits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }

    fun recordRamHit() {
        val _ = ramHits.incrementAndGet()
    }

    fun recordDiskHit() {
        val _ = diskHits.incrementAndGet()
    }

    fun recordRawRamHit() {
        val _ = rawRamHits.incrementAndGet()
    }

    fun recordRawDiskHit() {
        val _ = rawDiskHits.incrementAndGet()
    }

    fun recordMiss() {
        val _ = misses.incrementAndGet()
    }

    fun recordCoalescedJoin() {
        val _ = coalescedJoins.incrementAndGet()
    }

    fun recordRangeRequest() {
        val _ = rangeRequests.incrementAndGet()
    }

    fun recordPartialCacheHit() {
        val _ = partialCacheHits.incrementAndGet()
    }

    fun recordContinuationFetch() {
        val _ = continuationFetches.incrementAndGet()
    }

    fun recordFullBodyFallback() {
        val _ = fullBodyFallbacks.incrementAndGet()
    }

    fun recordHttpError(nowMs: Long = clockMs()) {
        val _ = httpErrors.incrementAndGet()
        recordWindowSample(nowMs, errors = 1L)
    }

    fun recordHttpStatusError(status: Int, nowMs: Long = clockMs()) {
        recordHttpError(nowMs)
        when {
            status == 429 -> {
                val _ = httpErrors429.incrementAndGet()
            }

            status == 408 -> {
                val _ = httpTimeouts.incrementAndGet()
            }

            status in 400..499 -> {
                val _ = httpErrors4xx.incrementAndGet()
            }

            status in 500..599 -> {
                val _ = httpErrors5xx.incrementAndGet()
            }
        }
    }

    fun recordHttpTransportError(error: Throwable, nowMs: Long = clockMs()) {
        recordHttpError(nowMs)
        if (isTimeoutThrowable(error)) {
            val _ = httpTimeouts.incrementAndGet()
        }
    }

    fun recordHttpRetry() {
        val _ = httpRetries.incrementAndGet()
    }

    fun beginHttpRequest() {
        val _ = activeHttpRequests.incrementAndGet()
    }

    fun endHttpRequest() {
        val _ = activeHttpRequests.decrementAndGet()
    }

    fun recordDecodeNanos(elapsedNanos: Long) {
        val micros = (elapsedNanos.coerceAtLeast(0L) / 1_000L)
        val _ = decodeCount.incrementAndGet()
        val _ = decodeTotalMicros.addAndGet(micros)
        decodeLastMicros.set(micros)
        var prev = decodeMaxMicros.get()
        while (micros > prev && !decodeMaxMicros.compareAndSet(prev, micros)) {
            prev = decodeMaxMicros.get()
        }
        synchronized(latencyLock) {
            decodeSamplesMicros[decodeSampleHead] = micros
            decodeSampleHead = (decodeSampleHead + 1) % LATENCY_WINDOW_SIZE
            if (decodeSampleCount < LATENCY_WINDOW_SIZE) decodeSampleCount++
        }
    }

    fun recordHttpFetchNanos(
        elapsedNanos: Long,
        responseBytes: Long = 0L,
        nowMs: Long = clockMs(),
    ) {
        val micros = (elapsedNanos.coerceAtLeast(0L) / 1_000L)
        val clampedBytes = responseBytes.coerceAtLeast(0L)
        val _ = httpFetchCount.incrementAndGet()
        val _ = httpFetchTotalMicros.addAndGet(micros)
        httpFetchLastMicros.set(micros)
        var prev = httpFetchMaxMicros.get()
        while (micros > prev && !httpFetchMaxMicros.compareAndSet(prev, micros)) {
            prev = httpFetchMaxMicros.get()
        }
        if (clampedBytes > 0L) {
            val _ = httpBytesIn.addAndGet(clampedBytes)
        }
        synchronized(latencyLock) {
            httpFetchSamplesMicros[httpFetchSampleHead] = micros
            httpFetchSampleHead = (httpFetchSampleHead + 1) % LATENCY_WINDOW_SIZE
            if (httpFetchSampleCount < LATENCY_WINDOW_SIZE) httpFetchSampleCount++
        }
        recordWindowSample(nowMs, attempts = 1L, bytesIn = clampedBytes)
    }

    fun reset() {
        ramHits.set(0L)
        diskHits.set(0L)
        rawRamHits.set(0L)
        rawDiskHits.set(0L)
        misses.set(0L)
        coalescedJoins.set(0L)
        httpErrors.set(0L)
        httpErrors429.set(0L)
        httpErrors5xx.set(0L)
        httpErrors4xx.set(0L)
        httpTimeouts.set(0L)
        httpRetries.set(0L)
        activeHttpRequests.set(0)
        decodeCount.set(0L)
        decodeTotalMicros.set(0L)
        decodeMaxMicros.set(0L)
        decodeLastMicros.set(0L)
        httpFetchCount.set(0L)
        httpFetchTotalMicros.set(0L)
        httpFetchMaxMicros.set(0L)
        httpFetchLastMicros.set(0L)
        httpBytesIn.set(0L)
        rangeRequests.set(0L)
        partialCacheHits.set(0L)
        continuationFetches.set(0L)
        fullBodyFallbacks.set(0L)
        synchronized(latencyLock) {
            decodeSampleHead = 0
            decodeSampleCount = 0
            httpFetchSampleHead = 0
            httpFetchSampleCount = 0
            Arrays.fill(decodeSamplesMicros, 0L)
            Arrays.fill(httpFetchSamplesMicros, 0L)
            Arrays.fill(sortScratchMicros, 0L)
        }
        synchronized(windowLock) {
            firstHttpBytesAtMs = Long.MIN_VALUE
            for (i in 0 until HTTP_ERROR_WINDOW_BUCKETS) {
                bucketEpochSec[i] = Long.MIN_VALUE
                bucketHttpAttempts[i] = 0L
                bucketHttpErrors[i] = 0L
                bucketHttpBytesIn[i] = 0L
            }
        }
    }

    private fun recordWindowSample(
        nowMs: Long,
        attempts: Long = 0L,
        errors: Long = 0L,
        bytesIn: Long = 0L,
    ) {
        val sec = Math.floorDiv(nowMs, HTTP_ERROR_BUCKET_MS)
        val idx = Math.floorMod(sec, HTTP_ERROR_WINDOW_BUCKETS)
        synchronized(windowLock) {
            if (bytesIn > 0L && firstHttpBytesAtMs == Long.MIN_VALUE) {
                firstHttpBytesAtMs = nowMs
            }
            if (bucketEpochSec[idx] != sec) {
                bucketEpochSec[idx] = sec
                bucketHttpAttempts[idx] = 0L
                bucketHttpErrors[idx] = 0L
                bucketHttpBytesIn[idx] = 0L
            }
            if (attempts > 0L) bucketHttpAttempts[idx] += attempts
            if (errors > 0L) bucketHttpErrors[idx] += errors
            if (bytesIn > 0L) bucketHttpBytesIn[idx] += bytesIn
        }
    }

    fun snapshot(pending: Int, nowMs: Long = clockMs()): AssetFetcherTelemetry {
        val count = decodeCount.get()
        val avgMs = if (count > 0L) (decodeTotalMicros.get().toDouble() / count.toDouble() / 1_000.0).toFloat() else 0f
        val fetchCount = httpFetchCount.get()
        val fetchAvgMs = if (fetchCount > 0L) (httpFetchTotalMicros.get().toDouble() / fetchCount.toDouble() / 1_000.0).toFloat() else 0f
        val currentSec = Math.floorDiv(nowMs, HTTP_ERROR_BUCKET_MS)
        var winAttempts = 0L
        var winErrors = 0L
        var winBytesIn = 0L
        val windowDurationSec: Float
        synchronized(windowLock) {
            for (i in 0 until HTTP_ERROR_WINDOW_BUCKETS) {
                val epoch = bucketEpochSec[i]
                if (epoch != Long.MIN_VALUE) {
                    val age = currentSec - epoch
                    if (age in 0L until HTTP_ERROR_WINDOW_BUCKETS.toLong()) {
                        winAttempts += bucketHttpAttempts[i]
                        winErrors += bucketHttpErrors[i]
                        winBytesIn += bucketHttpBytesIn[i]
                    }
                }
            }
            windowDurationSec = if (firstHttpBytesAtMs == Long.MIN_VALUE) {
                0f
            } else {
                val elapsedMs = (nowMs - firstHttpBytesAtMs)
                    .coerceAtLeast(HTTP_ERROR_BUCKET_MS)
                    .coerceAtMost(HTTP_ERROR_WINDOW_BUCKETS.toLong() * HTTP_ERROR_BUCKET_MS)
                elapsedMs / 1_000f
            }
        }
        val winErrRate = when {
            winAttempts > 0L -> (winErrors.toFloat() / winAttempts.toFloat()).coerceIn(0f, 1f)
            winErrors > 0L -> 1f
            else -> 0f
        }
        val httpInKbps = if (windowDurationSec > 0f && winBytesIn > 0L) {
            ((winBytesIn * 8.0) / 1_000.0 / windowDurationSec.toDouble()).toFloat()
        } else {
            0f
        }
        val decodeP50Ms: Float
        val decodeP95Ms: Float
        val httpFetchP50Ms: Float
        val httpFetchP95Ms: Float
        synchronized(latencyLock) {
            val decodeN = decodeSampleCount
            if (decodeN > 0) {
                System.arraycopy(decodeSamplesMicros, 0, sortScratchMicros, 0, decodeN)
                Arrays.sort(sortScratchMicros, 0, decodeN)
                decodeP50Ms = percentileMicrosToMs(sortScratchMicros, decodeN, 0.50)
                decodeP95Ms = percentileMicrosToMs(sortScratchMicros, decodeN, 0.95)
            } else {
                decodeP50Ms = 0f
                decodeP95Ms = 0f
            }
            val fetchN = httpFetchSampleCount
            if (fetchN > 0) {
                System.arraycopy(httpFetchSamplesMicros, 0, sortScratchMicros, 0, fetchN)
                Arrays.sort(sortScratchMicros, 0, fetchN)
                httpFetchP50Ms = percentileMicrosToMs(sortScratchMicros, fetchN, 0.50)
                httpFetchP95Ms = percentileMicrosToMs(sortScratchMicros, fetchN, 0.95)
            } else {
                httpFetchP50Ms = 0f
                httpFetchP95Ms = 0f
            }
        }
        return AssetFetcherTelemetry(
            ramHits = ramHits.get(),
            diskHits = diskHits.get(),
            rawRamHits = rawRamHits.get(),
            rawDiskHits = rawDiskHits.get(),
            misses = misses.get(),
            coalescedJoins = coalescedJoins.get(),
            httpErrors = httpErrors.get(),
            httpErrors429 = httpErrors429.get(),
            httpErrors5xx = httpErrors5xx.get(),
            httpErrors4xx = httpErrors4xx.get(),
            httpTimeouts = httpTimeouts.get(),
            httpRetries = httpRetries.get(),
            windowHttpErrorRate = winErrRate,
            windowHttpRequests = winAttempts,
            windowHttpErrors = winErrors,
            activeHttpRequests = activeHttpRequests.get().coerceAtLeast(0),
            pending = pending,
            decodeCount = count,
            decodeAvgMs = avgMs,
            decodeP50Ms = decodeP50Ms,
            decodeP95Ms = decodeP95Ms,
            decodeMaxMs = decodeMaxMicros.get() / 1_000f,
            decodeLastMs = decodeLastMicros.get() / 1_000f,
            httpFetchCount = fetchCount,
            httpFetchAvgMs = fetchAvgMs,
            httpFetchP50Ms = httpFetchP50Ms,
            httpFetchP95Ms = httpFetchP95Ms,
            httpFetchMaxMs = httpFetchMaxMicros.get() / 1_000f,
            httpFetchLastMs = httpFetchLastMicros.get() / 1_000f,
            httpBytesIn = httpBytesIn.get(),
            httpInKbps = httpInKbps,
            rangeRequests = rangeRequests.get(),
            partialCacheHits = partialCacheHits.get(),
            continuationFetches = continuationFetches.get(),
            fullBodyFallbacks = fullBodyFallbacks.get(),
        )
    }

    fun snapshotMergedWithDecode(pending: Int, decodeSource: AssetTelemetryCounters): AssetFetcherTelemetry {
        val base = snapshot(pending)
        val count = decodeSource.decodeCount.get()
        val avgMs = if (count > 0L) {
            (decodeSource.decodeTotalMicros.get().toDouble() / count.toDouble() / 1_000.0).toFloat()
        } else {
            0f
        }
        val mergedDecodeP50Ms: Float
        val mergedDecodeP95Ms: Float
        synchronized(decodeSource.latencyLock) {
            val decodeN = decodeSource.decodeSampleCount
            if (decodeN > 0) {
                System.arraycopy(decodeSource.decodeSamplesMicros, 0, decodeSource.sortScratchMicros, 0, decodeN)
                Arrays.sort(decodeSource.sortScratchMicros, 0, decodeN)
                mergedDecodeP50Ms = percentileMicrosToMs(decodeSource.sortScratchMicros, decodeN, 0.50)
                mergedDecodeP95Ms = percentileMicrosToMs(decodeSource.sortScratchMicros, decodeN, 0.95)
            } else {
                mergedDecodeP50Ms = 0f
                mergedDecodeP95Ms = 0f
            }
        }
        return base.copy(
            ramHits = base.ramHits + decodeSource.ramHits.get(),
            coalescedJoins = base.coalescedJoins + decodeSource.coalescedJoins.get(),
            decodeCount = count,
            decodeAvgMs = avgMs,
            decodeP50Ms = mergedDecodeP50Ms,
            decodeP95Ms = mergedDecodeP95Ms,
            decodeMaxMs = decodeSource.decodeMaxMicros.get() / 1_000f,
            decodeLastMs = decodeSource.decodeLastMicros.get() / 1_000f,
        )
    }

    companion object {
        internal const val HTTP_ERROR_WINDOW_BUCKETS: Int = 10
        internal const val HTTP_ERROR_BUCKET_MS: Long = 1_000L
        internal const val LATENCY_WINDOW_SIZE: Int = 128

        private fun percentileMicrosToMs(sortedMicros: LongArray, count: Int, quantile: Double): Float {
            if (count <= 0) return 0f
            val rank = ceil(quantile * count).toInt().coerceIn(1, count) - 1
            return (sortedMicros[rank] / 1_000.0).toFloat().coerceAtLeast(0f)
        }

        private fun isTimeoutThrowable(error: Throwable): Boolean {
            var cur: Throwable? = error
            var depth = 0
            while (cur != null && depth < 16) {
                if (cur is SocketTimeoutException || cur is TimeoutException) return true
                val next = cur.cause
                if (next === cur) break
                cur = next
                depth++
            }
            return false
        }
    }
}

/**
 * Session-scoped capability download gate and cache shared by `:core` asset fetchers.
 *
 * Each unique [UUID] is downloaded at most once per session (or loaded from [diskCache] when
 * present), with losing `putIfAbsent` race jobs cancelled before starting. Local [diskCache]
 * lookups run before acquiring a network permit from the bounded concurrency gate, and the
 * network permit is released before disk persistence and synchronous [decode] so warm disk hits
 * and CPU decodes do not block concurrent network downloads.
 */
internal class CapabilityAssetCache<T>(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    private val queryParam: String,
    private val label: String,
    maxConcurrent: Int = 4,
    private val headers: Map<String, String> = emptyMap(),
    private val timeoutMs: Int = 60_000,
    maxResponseBytes: Int = Http.DEFAULT_MAX_RESPONSE_BYTES,
    private val dispatcher: CoroutineContext = EmptyCoroutineContext,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val diskCache: DiskByteCache? = null,
    private val cacheKeyPrefix: String = queryParam,
    maxCachedBytes: Long = Long.MAX_VALUE,
    private val sizeOf: (T) -> Long = { 0L },
    maxPriorityConcurrent: Int = (maxConcurrent / 2).coerceAtLeast(2),
    maxFailureEntries: Int = BoundedFailureCache.DEFAULT_MAX_ENTRIES,
    private val retryAfterMs: Long = DEFAULT_RETRY_AFTER_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val decode: (ByteArray) -> T,
) {
    private data class TransientFailureState(
        val failedAtMs: Long,
        val attempts: Int,
    )

    private val gate = DynamicConcurrencyGate(maxConcurrent)
    private val priorityGate = DynamicConcurrencyGate(maxPriorityConcurrent)

    @Volatile
    private var _maxResponseBytes: Int = maxResponseBytes.coerceAtLeast(1)

    @Volatile
    private var _downloadsPaused: Boolean = false

    /** True while new HTTP downloads are paused (e.g. Pocket 3D-Off mode). */
    val downloadsPaused: Boolean
        get() = _downloadsPaused

    /**
     * Pause or resume new HTTP downloads without modifying capability URLs or writing failure
     * tombstones. Already-cached RAM entries remain accessible while paused.
     */
    fun setDownloadsPaused(paused: Boolean) {
        _downloadsPaused = paused
    }

    val maxConcurrent: Int
        get() = gate.maxPermits

    val maxPriorityConcurrent: Int
        get() = priorityGate.maxPermits

    val maxResponseBytes: Int
        get() = _maxResponseBytes

    @Volatile
    var maxCachedBytes: Long = maxCachedBytes.coerceAtLeast(0L)
        private set
    private val cache = ConcurrentHashMap<UUID, Deferred<Result<T>>>()
    private val requestLock = Any()
    private var refreshEpoch = 0L
    private val refreshBarriers = HashMap<UUID, CompletableDeferred<Unit>>()
    private val failureStateCeiling: Int = maxFailureEntries.coerceAtLeast(1)
    private val failures = BoundedFailureCache<UUID>(failureStateCeiling)
    private val transientFailures = object : LinkedHashMap<UUID, TransientFailureState>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, TransientFailureState>?): Boolean = size > failureStateCeiling
    }
    private val completionCounter = AtomicLong(0L)
    private val _completionRevision = MutableStateFlow(0L)
    private val lruLock = Any()
    private val lruBytes = LinkedHashMap<UUID, Long>(64, 0.75f, true)
    private var totalCachedBytes = 0L
    private val generation = AtomicLong(0L)
    private val telemetry = AssetTelemetryCounters()

    /** Snapshot of RAM/disk cache hits, misses, HTTP errors, active HTTP requests, and decode latency. */
    fun telemetrySnapshot(): AssetFetcherTelemetry = telemetry.snapshot(pending)

    /** Snapshot combining this cache's download/disk counters with an external decode counter (e.g. [MeshFetcher]). */
    fun telemetrySnapshotWithDecode(decodeCounters: AssetTelemetryCounters, pendingOverride: Int = pending): AssetFetcherTelemetry = telemetry.snapshotMergedWithDecode(pendingOverride, decodeCounters)

    internal val cacheEntryCount: Int get() = cache.size
    internal val failureEntryCount: Int get() = failures.size

    /** Monotonic counter incremented after each asset completes or is evicted/cleared. */
    val completionVersion: Long get() = completionCounter.get()

    /** Reactive stream of [completionVersion] for UI observers. */
    val completionRevision: StateFlow<Long> = _completionRevision.asStateFlow()

    private fun bumpCompletionVersion() {
        _completionRevision.value = completionCounter.incrementAndGet()
    }

    fun peek(id: UUID): T? {
        // The null UUID names no asset; never serve a poisoned entry for it.
        if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) return null
        val value = cache[id]?.completedValueOrNull() ?: return null
        if (maxCachedBytes < Long.MAX_VALUE) {
            synchronized(lruLock) { val _ = lruBytes[id] }
        }
        return value
    }

    fun failure(id: UUID): Throwable? = if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
        null
    } else {
        cache[id]?.completedFailureOrNull() ?: failures.get(id)
    }

    fun completedEntries(): Map<UUID, T> {
        val result = LinkedHashMap<UUID, T>()
        for ((id, deferred) in cache.entries) {
            // The null UUID names no asset; never serve a poisoned
            // entry for it in the bulk snapshot either.
            if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) continue
            val value = deferred.completedValueOrNull()
            if (value != null) result[id] = value
        }
        return result
    }

    /**
     * Drop the RAM entry, failure/cooldown state, and any disk-cached raw bytes for [id].
     * Called when decoding cached/downloaded bytes fails or when refreshing an entity's materials.
     */
    fun evict(id: UUID, expectedDirGeneration: Long? = null) {
        val _ = evict(listOf(id), expectedDirGeneration = expectedDirGeneration)
    }

    /**
     * Drop RAM entries, in-flight downloads, failure/cooldown tombstones, and any disk-cached
     * raw bytes for [ids] so subsequent requests re-fetch fresh bytes from the network.
     *
     * Bumps [completionVersion] once when any RAM or failure state was removed.
     * Returns the number of unique IDs that had RAM, in-flight, or failure state evicted.
     */
    fun evict(ids: Collection<UUID>, expectedDirGeneration: Long? = null): Int {
        if (ids.isEmpty()) return 0
        val unique = ids.toSet()
        val barrier = CompletableDeferred<Unit>()
        val previousBarriers = ArrayList<CompletableDeferred<Unit>>()
        val jobsToCancel = ArrayList<Deferred<*>>()
        val dc = diskCache?.takeIf { it.enabled }
        val targetDirGen = expectedDirGeneration ?: dc?.dirGeneration()
        val refreshGeneration = generation.get()
        var evictedCount = 0
        fun clearMetadata(id: UUID, expectedGeneration: Long? = null): Boolean = synchronized(lruLock) {
            if (expectedGeneration != null && generation.get() != expectedGeneration) return@synchronized false
            val bytes = lruBytes.remove(id)
            if (bytes != null) totalCachedBytes = (totalCachedBytes - bytes).coerceAtLeast(0L)
            val hadFailure = failures.contains(id)
            failures.remove(id)
            val hadTransient = transientFailures.remove(id) != null
            bytes != null || hadFailure || hadTransient
        }

        // Publish the barrier before making the entry absent. Requests can be
        // created immediately but must not inspect raw disk data until it settles.
        synchronized(requestLock) {
            refreshEpoch++
            for (id in unique) {
                refreshBarriers.put(id, barrier)?.let { previous ->
                    val _ = previousBarriers.add(previous)
                }
                val d = cache.remove(id)
                if (d != null && !d.isCompleted) {
                    val _ = jobsToCancel.add(d)
                }
                val removedMetadata = clearMetadata(id)
                if (d != null || removedMetadata) evictedCount++
            }
        }
        for (job in jobsToCancel) job.cancel()
        if (evictedCount > 0) bumpCompletionVersion()
        val refresh = scope.launch(ioDispatcher) {
            for (previous in previousBarriers) previous.await()
            for (job in jobsToCancel) job.join()
            // Cancelled requests may already have reached their non-suspending
            // metadata updates. Clear again, but never clear the next grid's data.
            for (id in unique) {
                val _ = clearMetadata(id, expectedGeneration = refreshGeneration)
            }
            if (dc != null) {
                val _ = dc.removeKeys(
                    unique.map { "${cacheKeyPrefix}_$it" },
                    expectedDirGeneration = targetDirGen,
                )
            }
        }
        refresh.invokeOnCompletion { cause ->
            synchronized(requestLock) {
                for (id in unique) {
                    val _ = refreshBarriers.remove(id, barrier)
                }
            }
            if (cause == null) {
                val _ = barrier.complete(Unit)
            } else {
                val _ = barrier.completeExceptionally(cause)
            }
        }
        return evictedCount
    }

    /**
     * Invalidate any cached entry, in-flight request, failure tombstone, or disk cache entry for [id]
     * so subsequent fetches reload fresh bytes from the simulator.
     */
    fun invalidate(id: UUID, expectedDirGeneration: Long? = null) {
        val existing = cache.remove(id)
        if (existing != null) {
            if (!existing.isCompleted) existing.cancel()
            bumpCompletionVersion()
        }
        synchronized(lruLock) {
            lruBytes.remove(id)?.let { totalCachedBytes = (totalCachedBytes - it).coerceAtLeast(0L) }
            failures.remove(id)
            val _ = transientFailures.remove(id)
        }
        val dc = diskCache?.takeIf { it.enabled } ?: return
        val targetDirGen = expectedDirGeneration ?: dc.dirGeneration()
        val _ = runCatching {
            dc.removeKeys(
                listOf("${cacheKeyPrefix}_$id"),
                expectedDirGeneration = targetDirGen,
            )
        }
    }

    fun release(id: UUID) {
        val d = cache[id] ?: return
        if (d.isCompletedSuccess()) {
            if (cache.remove(id, d)) {
                bumpCompletionVersion()
            }
            synchronized(lruLock) {
                lruBytes.remove(id)?.let { totalCachedBytes = (totalCachedBytes - it).coerceAtLeast(0L) }
            }
        }
    }

    /**
     * Update normal and priority concurrency ceilings and the HTTP response size cap at runtime
     * without cancelling or failing in-flight downloads.
     */
    fun updateLimits(
        maxConcurrent: Int = this.maxConcurrent,
        maxPriorityConcurrent: Int = this.maxPriorityConcurrent,
        maxResponseBytes: Int = this.maxResponseBytes,
    ) {
        gate.updateLimit(maxConcurrent)
        priorityGate.updateLimit(maxPriorityConcurrent)
        _maxResponseBytes = maxResponseBytes.coerceAtLeast(1)
    }

    /**
     * Update the in-memory byte ceiling and immediately evict oldest completed entries down to
     * [newMaxCachedBytes]. In-flight requests are preserved; disk cache retains raw payloads.
     */
    fun updateMaxCachedBytes(newMaxCachedBytes: Long) {
        val clamped = newMaxCachedBytes.coerceAtLeast(0L)
        val previous = maxCachedBytes
        maxCachedBytes = clamped
        synchronized(lruLock) {
            failures.clear()
            transientFailures.clear()
        }
        if (clamped >= Long.MAX_VALUE) return
        val evicted = ArrayList<UUID>()
        synchronized(lruLock) {
            if (previous >= Long.MAX_VALUE && lruBytes.isEmpty()) {
                for ((id, deferred) in cache.entries) {
                    val value = deferred.completedValueOrNull() ?: continue
                    val bytes = sizeOf(value).coerceAtLeast(0L)
                    lruBytes[id] = bytes
                    totalCachedBytes += bytes
                }
            }
            if (totalCachedBytes > clamped) {
                val it = lruBytes.entries.iterator()
                while (totalCachedBytes > clamped && it.hasNext()) {
                    val entry = it.next()
                    totalCachedBytes = (totalCachedBytes - entry.value).coerceAtLeast(0L)
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        var removedAny = false
        for (victim in evicted) {
            val d = cache[victim]
            if (d != null && d.isCompletedSuccess() && cache.remove(victim, d)) {
                removedAny = true
            }
        }
        if (removedAny) bumpCompletionVersion()
    }

    /**
     * Drop completed in-memory entries under OS memory pressure (disk cache retains raw payloads).
     *
     * Delegates to [MemoryTrimTier.AGGRESSIVE] for backward compatibility.
     */
    fun trimMemory() = trimMemory(MemoryTrimTier.AGGRESSIVE)

    /**
     * Tier-aware in-memory trim (in-flight requests and disk cache payloads are always preserved).
     *
     * - [MemoryTrimTier.MODERATE]: no-op.
     * - [MemoryTrimTier.NORMAL]: evict oldest completed RAM entries down to 50% of [maxCachedBytes]
     *   while preserving failure cooldown state.
     * - [MemoryTrimTier.AGGRESSIVE]: evict all completed RAM entries and clear failure cooldowns.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        when (tier) {
            MemoryTrimTier.MODERATE -> return

            MemoryTrimTier.NORMAL -> {
                val limit = maxCachedBytes
                var removedAny = false
                if (limit >= Long.MAX_VALUE) {
                    val completed = ArrayList<Map.Entry<UUID, Deferred<Result<T>>>>()
                    for (entry in ArrayList(cache.entries)) {
                        if (entry.value.isCompletedSuccess()) {
                            completed += entry
                        }
                    }
                    val toEvict = completed.size / 2
                    for (i in 0 until toEvict) {
                        val (id, d) = completed[i]
                        if (cache.remove(id, d)) {
                            removedAny = true
                        }
                    }
                } else {
                    val targetBytes = limit / 2L
                    val evicted = ArrayList<UUID>()
                    synchronized(lruLock) {
                        if (totalCachedBytes > targetBytes) {
                            val it = lruBytes.entries.iterator()
                            while (totalCachedBytes > targetBytes && it.hasNext()) {
                                val entry = it.next()
                                totalCachedBytes = (totalCachedBytes - entry.value).coerceAtLeast(0L)
                                evicted += entry.key
                                it.remove()
                            }
                        }
                    }
                    for (victim in evicted) {
                        val d = cache[victim]
                        if (d != null && d.isCompletedSuccess() && cache.remove(victim, d)) {
                            removedAny = true
                        }
                    }
                }
                if (removedAny) bumpCompletionVersion()
            }

            MemoryTrimTier.AGGRESSIVE -> {
                // ArrayList(Collection) iterates via hasNext/next; Kotlin toList() on a
                // size-1 ConcurrentHashMap view calls iterator.next() unchecked and throws
                // NoSuchElementException when a concurrent clear() removes the sole entry.
                val snapshot = ArrayList(cache.entries)
                var removedAny = false
                for ((id, d) in snapshot) {
                    if (d.isCompletedSuccess() && cache.remove(id, d)) {
                        removedAny = true
                    }
                }
                if (removedAny) bumpCompletionVersion()
                synchronized(lruLock) {
                    lruBytes.clear()
                    totalCachedBytes = 0L
                    failures.clear()
                    transientFailures.clear()
                }
            }
        }
    }

    val pending: Int get() = cache.values.count { !it.isCompleted }

    internal fun computeRetryDelayMs(attempts: Int): Long {
        val base = retryAfterMs.coerceAtLeast(0L)
        if (base == 0L) return 0L
        val cap = maxOf(MAX_RETRY_AFTER_MS, base)
        val shift = (attempts - 1).coerceIn(0, 30)
        val factor = 1L shl shift
        return if (base > cap / factor) cap else (base * factor).coerceAtMost(cap)
    }

    private fun canRetryFailure(id: UUID, err: Throwable, forceRetry: Boolean): Boolean {
        // 404/410 used to be permanent even under forceRetry, so an asset the
        // grid later created (or a region re-entry with a fresh cap) stayed
        // missing for the session. It now cools down like other failures and
        // forceRetry always wins.
        if (forceRetry) return true
        val state = synchronized(lruLock) { transientFailures[id] } ?: return true
        val elapsed = clock() - state.failedAtMs
        return elapsed >= computeRetryDelayMs(state.attempts)
    }

    internal data class RequestOutcome<T>(
        val deferred: Deferred<Result<T>>,
        val recordedRamHit: Boolean = false,
        val recordedCoalescedJoin: Boolean = false,
    )

    fun request(id: UUID, highPriority: Boolean = false, forceRetry: Boolean = false): Deferred<Result<T>>? = requestWithOutcome(id, highPriority = highPriority, forceRetry = forceRetry)?.deferred

    internal fun requestWithOutcome(
        id: UUID,
        highPriority: Boolean = false,
        forceRetry: Boolean = false,
    ): RequestOutcome<T>? {
        // The null UUID names no asset (fetchAssetText already fails closed
        // on it): never fetch, cache, or record a failure for it, so a
        // poisoned null-id entry can neither be created nor served.
        if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) return null
        val (requestRefreshEpoch, refreshBarrier) = synchronized(requestLock) {
            refreshEpoch to refreshBarriers[id]
        }
        cache[id]?.let { existing ->
            if (existing.isCancelled) {
                val _ = cache.remove(id, existing)
            } else {
                val failedErr = existing.completedFailureOrNull()
                if (failedErr != null) {
                    if (canRetryFailure(id, failedErr, forceRetry)) {
                        val _ = cache.remove(id, existing)
                    } else {
                        return RequestOutcome(existing)
                    }
                } else {
                    existing.start()
                    return if (existing.isCompletedSuccess()) {
                        telemetry.recordRamHit()
                        if (maxCachedBytes < Long.MAX_VALUE) {
                            synchronized(lruLock) { val _ = lruBytes[id] }
                        }
                        RequestOutcome(existing, recordedRamHit = true)
                    } else {
                        telemetry.recordCoalescedJoin()
                        RequestOutcome(existing, recordedCoalescedJoin = true)
                    }
                }
            }
        }
        if (refreshBarrier == null) {
            failures.get(id)?.let { err ->
                if (!canRetryFailure(id, err, forceRetry)) {
                    return RequestOutcome(CompletableDeferred(Result.failure(err)))
                }
            }
        }
        if (_downloadsPaused) return null
        val cacheKey = "${cacheKeyPrefix}_$id"
        val cap = capability()?.takeIf { it.isNotBlank() }
        if (cap == null && diskCache?.enabled != true) return null
        val reqGen = generation.get()
        val expectedDirGen = diskCache?.dirGeneration()
        val activeGate = if (highPriority) priorityGate else gate
        lateinit var job: Deferred<Result<T>>
        job = scope.async(dispatcher, start = CoroutineStart.LAZY) {
            if (generation.get() != reqGen) {
                throw CancellationException("CapabilityAssetCache reset for grid switch")
            }
            runCatching {
                refreshBarrier?.await()
                suspend fun downloadBody(): ByteArray {
                    telemetry.recordMiss()
                    if (generation.get() != reqGen) {
                        throw CancellationException("CapabilityAssetCache reset for grid switch")
                    }
                    if (_downloadsPaused) {
                        val _ = cache.remove(id, job)
                        throw CancellationException("Asset download paused")
                    }
                    val activeCap = cap ?: capability()?.takeIf { it.isNotBlank() }
                    if (activeCap == null) {
                        val _ = cache.remove(id, job)
                        throw NoCapabilityException("No capability for $label $id")
                    }
                    val downloaded = activeGate.withPermit {
                        if (generation.get() != reqGen) {
                            throw CancellationException("CapabilityAssetCache reset for grid switch")
                        }
                        val responseLimit = maxResponseBytes
                        telemetry.beginHttpRequest()
                        val httpStartNs = System.nanoTime()
                        val r = try {
                            http.get(
                                capabilityAssetUrl(activeCap, queryParam, id),
                                headers,
                                timeoutMs,
                                maxResponseBytes = responseLimit,
                            ).also { response ->
                                telemetry.recordHttpFetchNanos(
                                    elapsedNanos = System.nanoTime() - httpStartNs,
                                    responseBytes = response.body.size.toLong(),
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            telemetry.recordHttpFetchNanos(System.nanoTime() - httpStartNs)
                            telemetry.recordHttpTransportError(e)
                            throw e
                        } finally {
                            telemetry.endHttpRequest()
                        }
                        if (generation.get() != reqGen) {
                            throw CancellationException("CapabilityAssetCache reset for grid switch")
                        }
                        if (!r.ok) {
                            telemetry.recordHttpStatusError(r.status)
                            throw HttpStatusException(r.status, "$label $id: HTTP ${r.status}")
                        }
                        if (r.body.size > responseLimit) {
                            telemetry.recordHttpError()
                            throw IOException("$label $id exceeds $responseLimit byte limit (${r.body.size} bytes)")
                        }
                        r.body
                    }
                    if (generation.get() != reqGen) {
                        throw CancellationException("CapabilityAssetCache reset for grid switch")
                    }
                    return downloaded
                }

                fun decodeBody(body: ByteArray): T {
                    val decodeStartNs = System.nanoTime()
                    val decoded = DiagnosticsTrace.section("Linkpoint.AssetDecode.$label") {
                        decode(body)
                    }
                    telemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                    return decoded
                }

                val diskBytes = diskCache?.takeIf { it.enabled && refreshBarrier == null }?.let { dc ->
                    if (expectedDirGen == null || dc.dirGeneration() == expectedDirGen) {
                        withContext(ioDispatcher) { dc.get(cacheKey) }
                    } else {
                        null
                    }
                }
                val decoded = if (diskBytes != null) {
                    telemetry.recordDiskHit()
                    try {
                        decodeBody(diskBytes)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (decodeError: Throwable) {
                        // Poisoned disk entry: evict it and retry the network
                        // once (official viewer deletes the cache entry on
                        // decode failure instead of serving it forever).
                        if (generation.get() == reqGen) {
                            diskCache.takeIf { it.enabled }?.let { dc ->
                                withContext(ioDispatcher) {
                                    val _ = dc.removeKeys(
                                        listOf(cacheKey),
                                        expectedDirGeneration = expectedDirGen,
                                    )
                                }
                            }
                        }
                        if (generation.get() != reqGen) {
                            throw CancellationException("CapabilityAssetCache reset for grid switch")
                        }
                        if (cap == null && capability().isNullOrBlank()) throw decodeError
                        val downloaded = downloadBody()
                        val fresh = decodeBody(downloaded)
                        if (generation.get() != reqGen) {
                            throw CancellationException("CapabilityAssetCache reset for grid switch")
                        }
                        diskCache.takeIf { it.enabled }?.let { dc ->
                            if (expectedDirGen == null || dc.dirGeneration() == expectedDirGen) {
                                withContext(ioDispatcher) {
                                    dc.put(cacheKey, downloaded, expectedDirGeneration = expectedDirGen)
                                }
                            }
                        }
                        fresh
                    }
                } else {
                    val downloaded = downloadBody()
                    // Decode BEFORE persisting: raw bytes that fail to decode
                    // must never reach the disk cache (cache poisoning).
                    val fresh = decodeBody(downloaded)
                    if (generation.get() != reqGen) {
                        throw CancellationException("CapabilityAssetCache reset for grid switch")
                    }
                    diskCache?.takeIf { it.enabled }?.let { dc ->
                        if (expectedDirGen == null || dc.dirGeneration() == expectedDirGen) {
                            withContext(ioDispatcher) {
                                dc.put(cacheKey, downloaded, expectedDirGeneration = expectedDirGen)
                            }
                        }
                    }
                    fresh
                }
                if (generation.get() != reqGen) {
                    throw CancellationException("CapabilityAssetCache reset for grid switch")
                }
                trackCached(id, decoded, reqGen)
                synchronized(lruLock) {
                    if (generation.get() == reqGen) {
                        failures.remove(id)
                        val _ = transientFailures.remove(id)
                    }
                }
                decoded
            }.onFailure { err ->
                if (err is CancellationException) throw err
                synchronized(lruLock) {
                    if (generation.get() == reqGen && FailureTombstone.isCacheable(err)) {
                        val _ = failures.record(id, err)
                        val prevAttempts = transientFailures[id]?.attempts ?: 0
                        transientFailures[id] = TransientFailureState(
                            failedAtMs = clock(),
                            attempts = prevAttempts + 1,
                        )
                    }
                }
                val _ = cache.remove(id, job)
            }
        }
        val (superseded, prior) = synchronized(requestLock) {
            if (refreshEpoch != requestRefreshEpoch) {
                true to null
            } else {
                false to cache.putIfAbsent(id, job)
            }
        }
        if (superseded) {
            job.cancel()
            return requestWithOutcome(id, highPriority = highPriority, forceRetry = forceRetry)
        }
        if (prior != null) {
            job.cancel()
            prior.start()
            telemetry.recordCoalescedJoin()
            return RequestOutcome(prior, recordedCoalescedJoin = true)
        }
        if (generation.get() != reqGen) {
            val _ = cache.remove(id, job)
            job.cancel()
            return RequestOutcome(job)
        }
        job.invokeOnCompletion { cause ->
            if (cause != null) {
                val _ = cache.remove(id, job)
            } else if (generation.get() == reqGen) {
                bumpCompletionVersion()
            }
        }
        job.start()
        return RequestOutcome(job)
    }

    private fun trackCached(id: UUID, value: T, reqGen: Long) {
        val limit = maxCachedBytes
        if (limit >= Long.MAX_VALUE) return
        val bytes = sizeOf(value).coerceAtLeast(0L)
        val evicted = ArrayList<UUID>()
        synchronized(lruLock) {
            if (generation.get() != reqGen) {
                throw CancellationException("CapabilityAssetCache reset for grid switch")
            }
            lruBytes.remove(id)?.let { totalCachedBytes = (totalCachedBytes - it).coerceAtLeast(0L) }
            lruBytes[id] = bytes
            totalCachedBytes += bytes
            if (totalCachedBytes > limit) {
                val it = lruBytes.entries.iterator()
                while (totalCachedBytes > limit && it.hasNext()) {
                    val entry = it.next()
                    if (entry.key == id) continue
                    totalCachedBytes = (totalCachedBytes - entry.value).coerceAtLeast(0L)
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        if (generation.get() != reqGen) {
            throw CancellationException("CapabilityAssetCache reset for grid switch")
        }
        for (victim in evicted) {
            val d = cache[victim]
            if (d != null && d.isCompletedSuccess()) {
                val _ = cache.remove(victim, d)
            }
        }
    }

    fun clear() {
        synchronized(lruLock) {
            val _ = generation.incrementAndGet()
            lruBytes.clear()
            totalCachedBytes = 0L
            failures.clear()
            transientFailures.clear()
        }
        val snapshot = ArrayList(cache.values)
        cache.clear()
        if (snapshot.isNotEmpty()) bumpCompletionVersion()
        for (deferred in snapshot) {
            if (!deferred.isCompleted) deferred.cancel()
        }
    }

    companion object {
        const val DEFAULT_RETRY_AFTER_MS: Long = 30_000L
        const val MAX_RETRY_AFTER_MS: Long = 300_000L
    }
}
