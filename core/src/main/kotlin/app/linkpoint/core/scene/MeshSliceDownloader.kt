package app.linkpoint.core.scene

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.net.AssetTelemetryCounters
import app.linkpoint.core.net.BoundedFailureCache
import app.linkpoint.core.net.DynamicConcurrencyGate
import app.linkpoint.core.net.FailureTombstone
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.net.PriorityConcurrencyGate
import app.linkpoint.core.net.PriorityToken
import app.linkpoint.core.net.capabilityAssetUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Payload returned by [MeshSliceDownloader] for a single mesh LOD decode.
 */
internal sealed class MeshSlicePayload {
    data class Sliced(
        val header: LlMesh.Header,
        val rawHeaderBytes: ByteArray,
        val resolvedLod: String,
        val lodBytes: ByteArray,
        val skinBytes: ByteArray?,
        val headerFromDisk: Boolean,
        val lodFromDisk: Boolean,
        val skinFromDisk: Boolean,
        val expectedDirGen: Long?,
    ) : MeshSlicePayload() {
        val anyFromDisk: Boolean get() = headerFromDisk || lodFromDisk || skinFromDisk
    }

    /**
     * Fallback container used only when a custom test `meshDecoder` is installed and the server
     * returns an HTTP 200 body that is not an LLSD mesh archive.
     */
    data class OpaqueFullBody(
        val bytes: ByteArray,
    ) : MeshSlicePayload()
}

/**
 * Range-aware mesh downloader for [MeshFetcher].
 *
 * Fetches the LLSD header first (`Range: bytes=0-4095`, `Accept: application/vnd.ll.mesh`),
 * then requests only the needed LOD byte range and optional `skin` byte range (combining
 * adjacent ranges when contiguous), never requesting `physics_convex` or `physics_mesh`.
 *
 * Persists validated headers and slices in [DiskByteCache] under separate composite keys:
 * - `mesh_hdr_<uuid>` (written only after successful [LlMesh.parseHeader])
 * - `mesh_slice_<uuid>_<lod>` (written only after successful [LlMesh.decodeSlice])
 * - `mesh_slice_<uuid>_skin` (written only after successful [LlMesh.decodeSlice] with valid skin)
 *
 * Preserves all Linkpoint capability URL, redirect, temporary failure-tombstone, and
 * no-cache-poisoning invariants.
 */
internal class MeshSliceDownloader(
    internal val http: Http,
    internal val scope: CoroutineScope,
    internal val capability: () -> String?,
    maxConcurrent: Int = MeshFetcher.DEFAULT_MAX_CONCURRENT,
    internal val diskCache: DiskByteCache? = null,
    maxCachedBytes: Long = MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
    maxPriorityConcurrent: Int = (maxConcurrent / 2).coerceAtLeast(2),
    maxResponseBytes: Int = MeshFetcher.MAX_MESH_RESPONSE_BYTES,
    maxFailureEntries: Int = BoundedFailureCache.DEFAULT_MAX_ENTRIES,
    internal val retryAfterMs: Long = DEFAULT_RETRY_AFTER_MS,
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    internal data class CachedHeader(
        val header: LlMesh.Header,
        val rawBytes: ByteArray,
    )

    internal sealed class HeaderFetchResult {
        data class Parsed(
            val header: LlMesh.Header,
            val rawBytes: ByteArray,
            val fromDisk: Boolean,
            val expectedDirGen: Long?,
        ) : HeaderFetchResult()

        data class Opaque(
            val bytes: ByteArray,
        ) : HeaderFetchResult()
    }

    internal data class SliceFetchResult(
        val bytes: ByteArray,
        val fromDisk: Boolean,
        val expectedDirGen: Long?,
    )

    internal data class ParsedContentRange(
        val start: Long,
        val end: Long,
        val total: Long,
    )

    internal data class ExplicitCooldown(
        val tombstone: FailureTombstone,
        val untilMs: Long,
    )

    internal class RetryAfterFailureException(
        val causeError: HttpStatusException,
        val retryAfterDelayMs: Long?,
    ) : IOException(causeError.message, causeError)

    internal class InFlightEntry<T>(
        val deferred: Deferred<Result<T>>,
        val priorityToken: PriorityToken<MeshRequestPriority>,
        val activeHttpCount: AtomicInteger = AtomicInteger(0),
        val waitersCount: AtomicInteger = AtomicInteger(0),
    ) {
        val isInActiveHttp: Boolean get() = activeHttpCount.get() > 0
    }

    internal val downloadGate = PriorityConcurrencyGate<MeshRequestPriority>(
        initialLimit = maxConcurrent.coerceAtLeast(1),
        initialReservedHighPriorityPermits = maxPriorityConcurrent.coerceAtLeast(1),
        isHighPriority = { it.isHighPriority },
        clockMs = clock,
    )
    internal val physicsGate = DynamicConcurrencyGate(DEFAULT_MAX_PHYSICS_CONCURRENT)

    @Volatile
    internal var _physicsOverlayEnabled: Boolean = false

    /** True only while the Physics Shapes overlay is enabled; gates all physics_convex/physics_mesh fetches. */
    val physicsOverlayEnabled: Boolean
        get() = _physicsOverlayEnabled

    /**
     * Enables or disables on-demand `physics_convex` / `physics_mesh` slice downloads.
     * Turning this off immediately cancels in-flight physics slice jobs and evicts RAM physics slices.
     */
    fun setPhysicsOverlayEnabled(enabled: Boolean) {
        if (_physicsOverlayEnabled == enabled) return
        _physicsOverlayEnabled = enabled
        if (!enabled) {
            cancelAndEvictPhysicsSlices()
        }
    }

    @Volatile
    internal var _maxResponseBytes: Int = maxResponseBytes.coerceAtLeast(1)

    @Volatile
    internal var _downloadsPaused: Boolean = false

    val downloadsPaused: Boolean
        get() = _downloadsPaused

    /** Pauses new HTTP requests without discarding already-cached mesh slices. */
    fun setDownloadsPaused(paused: Boolean) {
        _downloadsPaused = paused
    }

    @Volatile
    var maxCachedBytes: Long = maxCachedBytes.coerceAtLeast(0L)
        internal set

    val maxConcurrent: Int get() = downloadGate.maxPermits
    val maxPriorityConcurrent: Int get() = downloadGate.reservedHighPriorityPermits
    val maxResponseBytes: Int get() = _maxResponseBytes

    internal val ramHeaders = ConcurrentHashMap<UUID, CachedHeader>()
    internal val ramSlices = ConcurrentHashMap<Pair<UUID, String>, ByteArray>()
    internal val ramOpaque = ConcurrentHashMap<UUID, ByteArray>()
    internal val ramLruLock = Any()
    internal val ramLru = LinkedHashMap<String, Long>(64, 0.75f, true)
    internal var ramLruBytes = 0L

    internal val inFlightHeaders = ConcurrentHashMap<UUID, InFlightEntry<HeaderFetchResult>>()
    internal val inFlightSlices = ConcurrentHashMap<Pair<UUID, String>, InFlightEntry<SliceFetchResult>>()
    internal val inFlightPhysicsSlices = ConcurrentHashMap<Pair<UUID, String>, Deferred<Result<PhysicsSlicePayload>>>()

    /** Payload returned by [fetchPhysicsSlice] when Physics Shapes overlay is active. */
    internal data class PhysicsSlicePayload(
        val sliceName: String,
        val bytes: ByteArray,
        val fromDisk: Boolean,
        val expectedDirGen: Long?,
    )

    private val failureCeiling = maxFailureEntries.coerceAtLeast(1)
    internal val failures = BoundedFailureCache<UUID>(
        maxEntries = failureCeiling,
        clock = clock,
        retryAfterMs = retryAfterMs,
    )
    internal val explicitCooldowns = object : LinkedHashMap<UUID, ExplicitCooldown>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, ExplicitCooldown>?): Boolean = size > failureCeiling
    }
    internal val failureLock = Any()

    internal val generation = AtomicLong(0L)
    internal val telemetry = AssetTelemetryCounters()

    val pending: Int
        get() = inFlightHeaders.values.count { !it.deferred.isCompleted } +
            inFlightSlices.values.count { !it.deferred.isCompleted }

    /**
     * Promotes any currently queued header, LOD slice, or skin slice HTTP request for [id] at
     * [preferredLod] to [priority] without blocking the caller.
     */
    fun promoteInFlight(id: UUID, preferredLod: String, priority: MeshRequestPriority) {
        inFlightHeaders[id]?.priorityToken?.promote(priority)
        inFlightSlices[id to preferredLod]?.priorityToken?.promote(priority)
        inFlightSlices[id to SKIN_SLICE_NAME]?.priorityToken?.promote(priority)
    }

    /**
     * Synchronously cancels unstarted, unshared header or LOD slice waiters for [id] at
     * [preferredLod] so a cancelled mesh request releases its [downloadGate] waiter before
     * returning to the caller.
     */
    fun cancelQueuedIfUnshared(id: UUID, preferredLod: String) {
        inFlightHeaders[id]?.let { entry ->
            if (entry.waitersCount.get() <= 1 && !entry.isInActiveHttp && !entry.deferred.isCompleted) {
                val _ = inFlightHeaders.remove(id, entry)
                entry.deferred.cancel()
            }
        }
        val lodKey = id to preferredLod
        inFlightSlices[lodKey]?.let { entry ->
            if (entry.waitersCount.get() <= 1 && !entry.isInActiveHttp && !entry.deferred.isCompleted) {
                val _ = inFlightSlices.remove(lodKey, entry)
                entry.deferred.cancel()
            }
        }
    }

    internal suspend fun <K : Any, T> awaitInFlight(
        map: ConcurrentHashMap<K, InFlightEntry<T>>,
        key: K,
        entry: InFlightEntry<T>,
        priority: MeshRequestPriority,
    ): Result<T> {
        entry.priorityToken.promote(priority)
        entry.waitersCount.incrementAndGet()
        return try {
            entry.deferred.start()
            entry.deferred.await()
        } finally {
            if (entry.waitersCount.decrementAndGet() == 0 && !entry.isInActiveHttp && !entry.deferred.isCompleted) {
                val _ = map.remove(key, entry)
                entry.deferred.cancel()
            }
        }
    }

    fun telemetrySnapshotWithDecode(decodeCounters: AssetTelemetryCounters): AssetFetcherTelemetry = telemetry.snapshotMergedWithDecode(pending, decodeCounters)

    fun hasCapabilityOrDisk(): Boolean = capability() != null || diskCache?.enabled == true

    fun failure(id: UUID): Throwable? = failureHelper(id)

    fun activeFailureForRequest(id: UUID, forceRetry: Boolean): Throwable? = activeFailureForRequestHelper(id, forceRetry)

    fun peekReadyPayload(id: UUID, preferredLod: String): MeshSlicePayload? = peekReadyPayloadHelper(id, preferredLod)

    fun completedRamIds(): Set<UUID> = completedRamIdsHelper()

    internal fun currentGeneration(): Long = generation.get()

    suspend fun fetchPhysicsSlice(
        id: UUID,
        sliceName: String,
        expectedGen: Long = generation.get(),
    ): Result<PhysicsSlicePayload> = fetchPhysicsSliceHelper(id = id, sliceName = sliceName, expectedGen = expectedGen)

    suspend fun persistValidatedPhysicsSlice(
        id: UUID,
        payload: PhysicsSlicePayload,
    ) = persistValidatedPhysicsSliceHelper(id = id, payload = payload)

    suspend fun evictCorruptedPhysicsSlice(
        id: UUID,
        sliceName: String,
        expectedDirGeneration: Long? = null,
    ) = evictCorruptedPhysicsSliceHelper(id = id, sliceName = sliceName, expectedDirGeneration = expectedDirGeneration)

    fun cancelAndEvictPhysicsSlices() = cancelAndEvictPhysicsSlicesHelper()

    /**
     * Fetches the LLSD header, target LOD slice, and optional `skin` slice for [id] at [preferredLod].
     * Uses RAM cache, then [DiskByteCache], then HTTP Range GETs. Coalesces concurrent requests per
     * `(uuid, header)` and per `(uuid, slice)`.
     */
    suspend fun fetchForLod(
        id: UUID,
        preferredLod: String,
        highPriority: Boolean = false,
        forceRetry: Boolean,
        bypassDisk: Boolean = false,
        allowOpaqueBody: Boolean = false,
        expectedGen: Long = generation.get(),
        priority: MeshRequestPriority = MeshRequestPriority.fromHighPriority(highPriority),
        priorityToken: PriorityToken<MeshRequestPriority>? = null,
        onActiveHttpChanged: ((Boolean) -> Unit)? = null,
    ): Result<MeshSlicePayload> {
        val reqGen = expectedGen
        if (generation.get() != reqGen) {
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }
        if (!forceRetry) {
            activeFailureForRequest(id, forceRetry = false)?.let { err ->
                return Result.failure(err)
            }
        } else {
            clearFailure(id)
        }
        if (generation.get() != reqGen) {
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }

        val currentPriority = priorityToken?.priority ?: priority
        val headerResult = fetchHeader(
            id = id,
            priority = currentPriority,
            reqGen = reqGen,
            bypassDisk = bypassDisk,
            allowOpaqueBody = allowOpaqueBody,
            onActiveHttpChanged = onActiveHttpChanged,
        )
        val headerOutcome = headerResult.getOrElse { err ->
            if (err is CancellationException) throw err
            return Result.failure(if (err is RetryAfterFailureException) err.causeError else err)
        }
        if (generation.get() != reqGen) {
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }

        when (headerOutcome) {
            is HeaderFetchResult.Opaque -> {
                clearFailure(id)
                return Result.success(MeshSlicePayload.OpaqueFullBody(headerOutcome.bytes))
            }

            is HeaderFetchResult.Parsed -> {
                val header = headerOutcome.header
                val order = header.lodFallbackOrder(preferredLod)
                if (order.isEmpty()) {
                    val err = IllegalArgumentException("Mesh has no geometry")
                    recordFailure(id, err, retryAfterDelayMs = null, reqGen = reqGen)
                    return Result.failure(err)
                }
                val targetLod = order.first()
                val lodRange = header.lodRanges.getValue(targetLod)
                val skinRange = header.skinRange

                val slicesResult = fetchLodAndOptionalSkin(
                    id = id,
                    header = header,
                    rawHeaderBytes = headerOutcome.rawBytes,
                    headerFromDisk = headerOutcome.fromDisk,
                    headerDirGen = headerOutcome.expectedDirGen,
                    lod = targetLod,
                    lodRange = lodRange,
                    skinRange = skinRange,
                    priority = priorityToken?.priority ?: currentPriority,
                    reqGen = reqGen,
                    bypassDisk = bypassDisk,
                    onActiveHttpChanged = onActiveHttpChanged,
                )
                return slicesResult.fold(
                    onSuccess = { payload ->
                        if (generation.get() != reqGen) {
                            throw CancellationException("MeshSliceDownloader reset for grid switch")
                        }
                        clearFailure(id)
                        Result.success(payload)
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        val unwrapped = if (err is RetryAfterFailureException) err.causeError else err
                        val retryDelay = (err as? RetryAfterFailureException)?.retryAfterDelayMs
                        recordFailure(id, unwrapped, retryAfterDelayMs = retryDelay, reqGen = reqGen)
                        Result.failure(unwrapped)
                    },
                )
            }
        }
    }

    private suspend fun fetchLodAndOptionalSkin(
        id: UUID,
        header: LlMesh.Header,
        rawHeaderBytes: ByteArray,
        headerFromDisk: Boolean,
        headerDirGen: Long?,
        lod: String,
        lodRange: LlMesh.BlockRange,
        skinRange: LlMesh.BlockRange?,
        priority: MeshRequestPriority,
        reqGen: Long,
        bypassDisk: Boolean,
        onActiveHttpChanged: ((Boolean) -> Unit)? = null,
    ): Result<MeshSlicePayload.Sliced> {
        var lodBytes: ByteArray? = if (!bypassDisk) ramSlices[id to lod]?.also { touchRamKey(sliceRamKey(id, lod)) } else null
        var lodFromDisk = false
        var lodDirGen: Long? = headerDirGen

        var skinBytes: ByteArray? = if (skinRange != null && !bypassDisk) {
            ramSlices[id to SKIN_SLICE_NAME]?.also { touchRamKey(sliceRamKey(id, SKIN_SLICE_NAME)) }
        } else {
            null
        }
        var skinFromDisk = false

        // Probe DiskByteCache for any missing slices before going to the network.
        if (!bypassDisk) {
            val dc = diskCache?.takeIf { it.enabled }
            if (dc != null) {
                if (lodBytes == null) {
                    val diskLod = withContext(ioDispatcher) { dc.get(lodSliceDiskKey(id, lod)) }
                    if (diskLod != null) {
                        telemetry.recordDiskHit()
                        putRamSlice(id, lod, diskLod, reqGen)
                        lodBytes = diskLod
                        lodFromDisk = true
                    }
                }
                if (skinRange != null && skinBytes == null) {
                    val diskSkin = withContext(ioDispatcher) { dc.get(skinSliceDiskKey(id)) }
                    if (diskSkin != null) {
                        telemetry.recordDiskHit()
                        putRamSlice(id, SKIN_SLICE_NAME, diskSkin, reqGen)
                        skinBytes = diskSkin
                        skinFromDisk = true
                    }
                }
            }
        }

        val needLod = lodBytes == null
        val needSkin = skinRange != null && skinBytes == null

        // If both LOD and skin are missing and contiguous in file byte order, fetch both in a single Range GET.
        if (needLod && needSkin && areContiguous(lodRange, skinRange)) {
            val lodAlreadyInFlight = inFlightSlices[id to lod]?.let { !it.deferred.isCancelled } == true
            val skinAlreadyInFlight = inFlightSlices[id to SKIN_SLICE_NAME]?.let { !it.deferred.isCancelled } == true
            if (!lodAlreadyInFlight && !skinAlreadyInFlight) {
                val combined = fetchContiguousLodAndSkin(
                    id = id,
                    header = header,
                    lod = lod,
                    lodRange = lodRange,
                    skinRange = skinRange,
                    priority = priority,
                    reqGen = reqGen,
                    onActiveHttpChanged = onActiveHttpChanged,
                )
                return combined.map { (fetchedHeader, fetchedRawHeader, fetchedLod, fetchedSkin, dirGen) ->
                    MeshSlicePayload.Sliced(
                        header = fetchedHeader,
                        rawHeaderBytes = fetchedRawHeader,
                        resolvedLod = lod,
                        lodBytes = fetchedLod,
                        skinBytes = fetchedSkin,
                        headerFromDisk = headerFromDisk && fetchedHeader == header,
                        lodFromDisk = false,
                        skinFromDisk = false,
                        expectedDirGen = dirGen ?: lodDirGen,
                    )
                }
            }
        }

        var effectiveHeader = header
        var effectiveRawHeader = rawHeaderBytes
        var effectiveHeaderFromDisk = headerFromDisk

        if (needLod) {
            val fetched = fetchSingleSlice(
                id = id,
                header = effectiveHeader,
                sliceName = lod,
                range = lodRange,
                priority = priority,
                reqGen = reqGen,
                onActiveHttpChanged = onActiveHttpChanged,
            ).getOrElse { err ->
                return Result.failure(err)
            }
            lodBytes = fetched.bytes
            lodFromDisk = fetched.fromDisk
            lodDirGen = fetched.expectedDirGen ?: lodDirGen
            // A 416 fallback may have refreshed the header in RAM.
            ramHeaders[id]?.let { refreshed ->
                if (refreshed.header != effectiveHeader) {
                    effectiveHeader = refreshed.header
                    effectiveRawHeader = refreshed.rawBytes
                    effectiveHeaderFromDisk = false
                }
            }
            // A 200 or 416 fallback during LOD fetch may also have piggybacked the skin slice into RAM!
            if (needSkin) {
                ramSlices[id to SKIN_SLICE_NAME]?.let { piggybackedSkin ->
                    touchRamKey(sliceRamKey(id, SKIN_SLICE_NAME))
                    skinBytes = piggybackedSkin
                    skinFromDisk = false
                }
            }
        }

        val activeSkinRange = effectiveHeader.skinRange
        if (activeSkinRange != null && skinBytes == null) {
            val fetchedSkin = fetchSingleSlice(
                id = id,
                header = effectiveHeader,
                sliceName = SKIN_SLICE_NAME,
                range = activeSkinRange,
                priority = priority,
                reqGen = reqGen,
                onActiveHttpChanged = onActiveHttpChanged,
            ).getOrElse { err ->
                return Result.failure(err)
            }
            skinBytes = fetchedSkin.bytes
            skinFromDisk = fetchedSkin.fromDisk
            lodDirGen = fetchedSkin.expectedDirGen ?: lodDirGen
        }

        return Result.success(
            MeshSlicePayload.Sliced(
                header = effectiveHeader,
                rawHeaderBytes = effectiveRawHeader,
                resolvedLod = lod,
                lodBytes = lodBytes,
                skinBytes = skinBytes,
                headerFromDisk = effectiveHeaderFromDisk,
                lodFromDisk = lodFromDisk,
                skinFromDisk = skinFromDisk,
                expectedDirGen = lodDirGen,
            ),
        )
    }

    internal data class ContiguousFetchOutcome(
        val header: LlMesh.Header,
        val rawHeaderBytes: ByteArray,
        val lodBytes: ByteArray,
        val skinBytes: ByteArray,
        val expectedDirGen: Long?,
    )

    private suspend fun fetchContiguousLodAndSkin(
        id: UUID,
        header: LlMesh.Header,
        lod: String,
        lodRange: LlMesh.BlockRange,
        skinRange: LlMesh.BlockRange,
        priority: MeshRequestPriority,
        reqGen: Long,
        onActiveHttpChanged: ((Boolean) -> Unit)? = null,
    ): Result<ContiguousFetchOutcome> {
        val lodKey = id to lod
        val skinKey = id to SKIN_SLICE_NAME
        val sharedToken = PriorityToken(priority)
        val activeHttpCount = AtomicInteger(0)
        val lodDeferred = CompletableDeferred<Result<SliceFetchResult>>()
        val skinDeferred = CompletableDeferred<Result<SliceFetchResult>>()
        val lodEntry = InFlightEntry(lodDeferred, sharedToken, activeHttpCount, waitersCount = AtomicInteger(1))
        val skinEntry = InFlightEntry(skinDeferred, sharedToken, activeHttpCount, waitersCount = AtomicInteger(1))

        val priorLod = inFlightSlices.putIfAbsent(lodKey, lodEntry)
        if (priorLod != null) {
            // Another coroutine started fetching LOD; promote and fall back to individual coalesced waits.
            val lRes = awaitInFlight(inFlightSlices, lodKey, priorLod, priority).getOrElse { return Result.failure(it) }
            val sRes = fetchSingleSlice(id, header, SKIN_SLICE_NAME, skinRange, priority, reqGen, onActiveHttpChanged)
                .getOrElse { return Result.failure(it) }
            return Result.success(
                ContiguousFetchOutcome(header, ramHeaders[id]?.rawBytes ?: ByteArray(0), lRes.bytes, sRes.bytes, lRes.expectedDirGen ?: sRes.expectedDirGen),
            )
        }
        val priorSkin = inFlightSlices.putIfAbsent(skinKey, skinEntry)
        if (priorSkin != null) {
            val _ = inFlightSlices.remove(lodKey, lodEntry)
            val lRes = fetchSingleSlice(id, header, lod, lodRange, priority, reqGen, onActiveHttpChanged)
                .getOrElse {
                    val _ = lodDeferred.complete(Result.failure(it))
                    return Result.failure(it)
                }
            val _ = lodDeferred.complete(Result.success(lRes))
            val sRes = awaitInFlight(inFlightSlices, skinKey, priorSkin, priority).getOrElse { return Result.failure(it) }
            return Result.success(
                ContiguousFetchOutcome(header, ramHeaders[id]?.rawBytes ?: ByteArray(0), lRes.bytes, sRes.bytes, lRes.expectedDirGen ?: sRes.expectedDirGen),
            )
        }

        return try {
            val activeCap = capability() ?: throw NoCapabilityException("No capability for Mesh $id")
            val url = capabilityAssetUrl(activeCap, QUERY_PARAM, id)
            val expectedDirGen = diskCache?.dirGeneration()
            val responseLimit = maxResponseBytes

            val lodStart = lodRange.fileStart(header.headerEnd)
            val skinStart = skinRange.fileStart(header.headerEnd)
            val combinedStart = minOf(lodStart, skinStart)
            val combinedEndInclusive = maxOf(
                lodRange.fileEndInclusive(header.headerEnd),
                skinRange.fileEndInclusive(header.headerEnd),
            )
            val expectedCombinedSize = combinedEndInclusive - combinedStart + 1

            telemetry.recordMiss()
            val resp = executeHttpGet(
                id = id,
                url = url,
                headers = mapOf(
                    "Accept" to MESH_ACCEPT_HEADER,
                    "Range" to "bytes=$combinedStart-$combinedEndInclusive",
                ),
                priorityToken = sharedToken,
                reqGen = reqGen,
                responseLimit = responseLimit,
                activeHttpCounter = activeHttpCount,
                onActiveHttpChanged = onActiveHttpChanged,
            )

            val outcome = if (resp.status == 416) {
                handleRangeNotSatisfiableFallback(
                    id = id,
                    url = url,
                    priorityToken = sharedToken,
                    reqGen = reqGen,
                    responseLimit = responseLimit,
                    expectedDirGen = expectedDirGen,
                    lod = lod,
                    includeSkin = true,
                    activeHttpCounter = activeHttpCount,
                    onActiveHttpChanged = onActiveHttpChanged,
                )
            } else {
                ensureOkOrThrow(id, resp)
                if (resp.status == 200) {
                    extractFromFullBody200(id, resp.body, reqGen, expectedDirGen, lod, includeSkin = true)
                } else {
                    val sliceBytes = extractRangePayload(resp, combinedStart, expectedCombinedSize, id)
                    val lodRelStart = lodStart - combinedStart
                    val skinRelStart = skinStart - combinedStart
                    val lodSlice = sliceBytes.copyOfRange(lodRelStart, lodRelStart + lodRange.size)
                    val skinSlice = sliceBytes.copyOfRange(skinRelStart, skinRelStart + skinRange.size)
                    putRamSlice(id, lod, lodSlice, reqGen)
                    putRamSlice(id, SKIN_SLICE_NAME, skinSlice, reqGen)
                    ContiguousFetchOutcome(
                        header = header,
                        rawHeaderBytes = ramHeaders[id]?.rawBytes ?: ByteArray(0),
                        lodBytes = lodSlice,
                        skinBytes = skinSlice,
                        expectedDirGen = expectedDirGen,
                    )
                }
            }

            val _ = lodDeferred.complete(Result.success(SliceFetchResult(outcome.lodBytes, fromDisk = false, expectedDirGen = outcome.expectedDirGen)))
            val _ = skinDeferred.complete(Result.success(SliceFetchResult(outcome.skinBytes, fromDisk = false, expectedDirGen = outcome.expectedDirGen)))
            Result.success(outcome)
        } catch (e: CancellationException) {
            lodDeferred.cancel(e)
            skinDeferred.cancel(e)
            throw e
        } catch (t: Throwable) {
            val _ = lodDeferred.complete(Result.failure(t))
            val _ = skinDeferred.complete(Result.failure(t))
            Result.failure(t)
        } finally {
            val _ = inFlightSlices.remove(lodKey, lodEntry)
            val _ = inFlightSlices.remove(skinKey, skinEntry)
        }
    }

    private suspend fun fetchSingleSlice(
        id: UUID,
        header: LlMesh.Header,
        sliceName: String,
        range: LlMesh.BlockRange,
        priority: MeshRequestPriority,
        reqGen: Long,
        onActiveHttpChanged: ((Boolean) -> Unit)? = null,
    ): Result<SliceFetchResult> {
        val sliceKey = id to sliceName
        inFlightSlices[sliceKey]?.let { existing ->
            if (!existing.deferred.isCancelled) {
                return awaitInFlight(inFlightSlices, sliceKey, existing, priority)
            } else {
                val _ = inFlightSlices.remove(sliceKey, existing)
            }
        }

        val entryToken = PriorityToken(priority)
        val activeHttpCount = AtomicInteger(0)
        lateinit var job: Deferred<Result<SliceFetchResult>>
        job = scope.async(start = CoroutineStart.LAZY) {
            if (generation.get() != reqGen) {
                throw CancellationException("MeshSliceDownloader reset for grid switch")
            }
            runCatching {
                val activeCap = capability() ?: throw NoCapabilityException("No capability for Mesh $id")
                val url = capabilityAssetUrl(activeCap, QUERY_PARAM, id)
                val expectedDirGen = diskCache?.dirGeneration()
                val responseLimit = maxResponseBytes
                val reqStart = range.fileStart(header.headerEnd)
                val reqEndInclusive = range.fileEndInclusive(header.headerEnd)

                telemetry.recordMiss()
                val resp = executeHttpGet(
                    id = id,
                    url = url,
                    headers = mapOf(
                        "Accept" to MESH_ACCEPT_HEADER,
                        "Range" to "bytes=$reqStart-$reqEndInclusive",
                    ),
                    priorityToken = entryToken,
                    reqGen = reqGen,
                    responseLimit = responseLimit,
                    activeHttpCounter = activeHttpCount,
                    onActiveHttpChanged = onActiveHttpChanged,
                )

                if (resp.status == 416) {
                    val full = handleRangeNotSatisfiableFallback(
                        id = id,
                        url = url,
                        priorityToken = entryToken,
                        reqGen = reqGen,
                        responseLimit = responseLimit,
                        expectedDirGen = expectedDirGen,
                        lod = if (sliceName == SKIN_SLICE_NAME) header.lodFallbackOrder().first() else sliceName,
                        includeSkin = sliceName == SKIN_SLICE_NAME,
                        activeHttpCounter = activeHttpCount,
                        onActiveHttpChanged = onActiveHttpChanged,
                    )
                    val bytes = if (sliceName == SKIN_SLICE_NAME) full.skinBytes else full.lodBytes
                    return@runCatching SliceFetchResult(bytes, fromDisk = false, expectedDirGen = expectedDirGen)
                }

                ensureOkOrThrow(id, resp)

                val sliceBytes = if (resp.status == 200) {
                    val fullHeader = LlMesh.parseHeader(resp.body)
                    val freshRawHeader = resp.body.copyOfRange(0, fullHeader.headerEnd)
                    putRamHeader(id, fullHeader, freshRawHeader, reqGen)
                    piggybackCompleteSlices(id, fullHeader, resp.body, reqGen)
                    val targetRange = if (sliceName == SKIN_SLICE_NAME) {
                        fullHeader.skinRange
                    } else {
                        fullHeader.lodRanges[sliceName]
                    } ?: throw IllegalArgumentException("Mesh $id missing slice $sliceName in 200 response")
                    val from = targetRange.fileStart(fullHeader.headerEnd)
                    val to = targetRange.fileEndExclusive(fullHeader.headerEnd)
                    if (to > resp.body.size) {
                        throw IOException("Mesh $id slice $sliceName out of bounds in 200 response")
                    }
                    resp.body.copyOfRange(from, to)
                } else {
                    extractRangePayload(resp, reqStart, range.size, id)
                }
                putRamSlice(id, sliceName, sliceBytes, reqGen)
                SliceFetchResult(sliceBytes, fromDisk = false, expectedDirGen = expectedDirGen)
            }
        }

        val entry = InFlightEntry(job, entryToken, activeHttpCount)
        val prior = inFlightSlices.putIfAbsent(sliceKey, entry)
        if (prior != null) {
            job.cancel()
            return awaitInFlight(inFlightSlices, sliceKey, prior, priority)
        }
        if (generation.get() != reqGen) {
            val _ = inFlightSlices.remove(sliceKey, entry)
            job.cancel()
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }
        job.invokeOnCompletion {
            val _ = inFlightSlices.remove(sliceKey, entry)
        }
        return awaitInFlight(inFlightSlices, sliceKey, entry, priority)
    }

    suspend fun persistValidatedSlices(
        id: UUID,
        payload: MeshSlicePayload.Sliced,
        persistSkin: Boolean,
    ) = persistValidatedSlicesHelper(id = id, payload = payload, persistSkin = persistSkin)

    suspend fun evictCorruptedSlices(
        id: UUID,
        lod: String,
        evictHeader: Boolean,
        evictSkin: Boolean,
        expectedDirGeneration: Long? = null,
    ) = evictCorruptedSlicesHelper(
        id = id,
        lod = lod,
        evictHeader = evictHeader,
        evictSkin = evictSkin,
        expectedDirGeneration = expectedDirGeneration,
    )

    fun evictAsync(
        id: UUID,
        lod: String? = null,
        expectedDirGeneration: Long? = null,
    ) = evictAsyncHelper(
        id = id,
        lod = lod,
        expectedDirGeneration = expectedDirGeneration,
    )

    fun updateLimits(
        maxConcurrent: Int = this.maxConcurrent,
        maxPriorityConcurrent: Int = this.maxPriorityConcurrent,
        maxResponseBytes: Int = this.maxResponseBytes,
    ) = updateLimitsHelper(
        maxConcurrent = maxConcurrent,
        maxPriorityConcurrent = maxPriorityConcurrent,
        maxResponseBytes = maxResponseBytes,
    )

    fun updateMaxCachedBytes(newMaxCachedBytes: Long) = updateMaxCachedBytesHelper(newMaxCachedBytes)

    fun trimMemory() = trimMemory(MemoryTrimTier.AGGRESSIVE)

    fun trimMemory(tier: MemoryTrimTier) = trimMemoryHelper(tier)

    fun clear() = clearHelper()

    companion object {
        const val INITIAL_HEADER_RANGE_BYTES: Int = 4096
        const val MESH_ACCEPT_HEADER: String = "application/vnd.ll.mesh"
        const val QUERY_PARAM: String = "mesh_id"
        const val SKIN_SLICE_NAME: String = "skin"
        const val PHYSICS_CONVEX_SLICE_NAME: String = "physics_convex"
        const val PHYSICS_MESH_SLICE_NAME: String = "physics_mesh"
        const val DEFAULT_MAX_PHYSICS_CONCURRENT: Int = 2
        const val HTTP_TIMEOUT_MS: Int = 60_000
        const val DEFAULT_RETRY_AFTER_MS: Long = BoundedFailureCache.DEFAULT_RETRY_AFTER_MS
        const val MAX_RETRY_AFTER_MS: Long = BoundedFailureCache.MAX_RETRY_AFTER_MS

        internal fun headerDiskKey(id: UUID): String = "mesh_hdr_$id"
        internal fun lodSliceDiskKey(id: UUID, lod: String): String = "mesh_slice_${id}_$lod"
        internal fun skinSliceDiskKey(id: UUID): String = "mesh_slice_${id}_skin"
        internal fun physicsConvexSliceDiskKey(id: UUID): String = "mesh_slice_${id}_physics_convex"
        internal fun physicsMeshSliceDiskKey(id: UUID): String = "mesh_slice_${id}_physics_mesh"
        internal fun physicsSliceDiskKey(id: UUID, sliceName: String): String = when (sliceName) {
            PHYSICS_CONVEX_SLICE_NAME -> physicsConvexSliceDiskKey(id)
            PHYSICS_MESH_SLICE_NAME -> physicsMeshSliceDiskKey(id)
            else -> "mesh_slice_${id}_$sliceName"
        }
        internal fun legacyDiskKey(id: UUID): String = "mesh_$id"

        internal fun headerRamKey(id: UUID): String = "hdr:$id"
        internal fun sliceRamKey(id: UUID, sliceName: String): String = "slice:$id:$sliceName"
        internal fun opaqueRamKey(id: UUID): String = "opaque:$id"

        internal fun areContiguous(a: LlMesh.BlockRange, b: LlMesh.BlockRange): Boolean {
            val aEnd = a.offset.toLong() + a.size.toLong()
            val bEnd = b.offset.toLong() + b.size.toLong()
            return aEnd == b.offset.toLong() || bEnd == a.offset.toLong()
        }

        internal fun parseContentRange(headerValue: String?): ParsedContentRange? {
            val raw = headerValue?.trim() ?: return null
            if (!raw.startsWith("bytes ", ignoreCase = true)) return null
            val spec = raw.substring(6).trim()
            val slash = spec.indexOf('/')
            if (slash <= 0) return null
            val rangePart = spec.substring(0, slash).trim()
            val totalPart = spec.substring(slash + 1).trim()
            val dash = rangePart.indexOf('-')
            if (dash <= 0) return null
            val start = rangePart.substring(0, dash).trim().toLongOrNull() ?: return null
            val end = rangePart.substring(dash + 1).trim().toLongOrNull() ?: return null
            if (start < 0L || end < start) return null
            val total = if (totalPart == "*") {
                -1L
            } else {
                totalPart.toLongOrNull()?.takeIf { it > end } ?: return null
            }
            return ParsedContentRange(start = start, end = end, total = total)
        }

        internal fun parseRetryAfterMs(headerValue: String?, nowMs: Long): Long? {
            val raw = headerValue?.trim() ?: return null
            if (raw.isEmpty()) return null
            raw.toLongOrNull()?.let { seconds ->
                if (seconds < 0L) return null
                return (seconds * 1_000L).coerceIn(0L, MAX_RETRY_AFTER_MS)
            }
            val dateMs = runCatching {
                ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }.getOrNull() ?: return null
            return (dateMs - nowMs).coerceIn(0L, MAX_RETRY_AFTER_MS)
        }
    }
}
