package app.linkpoint.core.scene

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.net.AssetTelemetryCounters
import app.linkpoint.core.net.BoundedFailureCache
import app.linkpoint.core.net.DynamicConcurrencyGate
import app.linkpoint.core.net.FailureTombstone
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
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
import kotlinx.coroutines.launch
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
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    maxConcurrent: Int = MeshFetcher.DEFAULT_MAX_CONCURRENT,
    private val diskCache: DiskByteCache? = null,
    maxCachedBytes: Long = MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
    maxPriorityConcurrent: Int = (maxConcurrent / 2).coerceAtLeast(2),
    maxResponseBytes: Int = MeshFetcher.MAX_MESH_RESPONSE_BYTES,
    maxFailureEntries: Int = BoundedFailureCache.DEFAULT_MAX_ENTRIES,
    private val retryAfterMs: Long = DEFAULT_RETRY_AFTER_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class CachedHeader(
        val header: LlMesh.Header,
        val rawBytes: ByteArray,
    )

    private sealed class HeaderFetchResult {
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

    private data class SliceFetchResult(
        val bytes: ByteArray,
        val fromDisk: Boolean,
        val expectedDirGen: Long?,
    )

    internal data class ParsedContentRange(
        val start: Long,
        val end: Long,
        val total: Long,
    )

    private data class ExplicitCooldown(
        val tombstone: FailureTombstone,
        val untilMs: Long,
    )

    private class RetryAfterFailureException(
        val causeError: HttpStatusException,
        val retryAfterDelayMs: Long?,
    ) : IOException(causeError.message, causeError)

    private class InFlightEntry<T>(
        val deferred: Deferred<Result<T>>,
        val priorityToken: PriorityToken<MeshRequestPriority>,
        val activeHttpCount: AtomicInteger = AtomicInteger(0),
        val waitersCount: AtomicInteger = AtomicInteger(0),
    ) {
        val isInActiveHttp: Boolean get() = activeHttpCount.get() > 0
    }

    private val downloadGate = PriorityConcurrencyGate<MeshRequestPriority>(
        initialLimit = maxConcurrent.coerceAtLeast(1),
        initialReservedHighPriorityPermits = maxPriorityConcurrent.coerceAtLeast(1),
        isHighPriority = { it.isHighPriority },
        clockMs = clock,
    )
    private val physicsGate = DynamicConcurrencyGate(DEFAULT_MAX_PHYSICS_CONCURRENT)

    @Volatile
    private var _physicsOverlayEnabled: Boolean = false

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
    private var _maxResponseBytes: Int = maxResponseBytes.coerceAtLeast(1)

    @Volatile
    private var _downloadsPaused: Boolean = false

    val downloadsPaused: Boolean
        get() = _downloadsPaused

    /** Pauses new HTTP requests without discarding already-cached mesh slices. */
    fun setDownloadsPaused(paused: Boolean) {
        _downloadsPaused = paused
    }

    @Volatile
    var maxCachedBytes: Long = maxCachedBytes.coerceAtLeast(0L)
        private set

    val maxConcurrent: Int get() = downloadGate.maxPermits
    val maxPriorityConcurrent: Int get() = downloadGate.reservedHighPriorityPermits
    val maxResponseBytes: Int get() = _maxResponseBytes

    private val ramHeaders = ConcurrentHashMap<UUID, CachedHeader>()
    private val ramSlices = ConcurrentHashMap<Pair<UUID, String>, ByteArray>()
    private val ramOpaque = ConcurrentHashMap<UUID, ByteArray>()
    private val ramLruLock = Any()
    private val ramLru = LinkedHashMap<String, Long>(64, 0.75f, true)
    private var ramLruBytes = 0L

    private val inFlightHeaders = ConcurrentHashMap<UUID, InFlightEntry<HeaderFetchResult>>()
    private val inFlightSlices = ConcurrentHashMap<Pair<UUID, String>, InFlightEntry<SliceFetchResult>>()
    private val inFlightPhysicsSlices = ConcurrentHashMap<Pair<UUID, String>, Deferred<Result<PhysicsSlicePayload>>>()

    /** Payload returned by [fetchPhysicsSlice] when Physics Shapes overlay is active. */
    internal data class PhysicsSlicePayload(
        val sliceName: String,
        val bytes: ByteArray,
        val fromDisk: Boolean,
        val expectedDirGen: Long?,
    )

    private val failureCeiling = maxFailureEntries.coerceAtLeast(1)
    private val failures = BoundedFailureCache<UUID>(
        maxEntries = failureCeiling,
        clock = clock,
        retryAfterMs = retryAfterMs,
    )
    private val explicitCooldowns = object : LinkedHashMap<UUID, ExplicitCooldown>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, ExplicitCooldown>?): Boolean = size > failureCeiling
    }
    private val failureLock = Any()

    private val generation = AtomicLong(0L)
    private val telemetry = AssetTelemetryCounters()

    internal val cacheEntryCount: Int get() = ramHeaders.size + ramOpaque.size
    internal val failureEntryCount: Int get() = failures.size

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

    private suspend fun <K : Any, T> awaitInFlight(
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

    fun failure(id: UUID): Throwable? {
        val now = clock()
        synchronized(failureLock) {
            explicitCooldowns[id]?.let { cd ->
                return if (now < cd.untilMs) cd.tombstone.toThrowable() else null
            }
        }
        return failures.get(id)
    }

    /** Returns an active cooling-down failure for [id] unless [forceRetry] is true. */
    fun activeFailureForRequest(id: UUID, forceRetry: Boolean): Throwable? {
        if (forceRetry) {
            clearFailure(id)
            return null
        }
        val now = clock()
        synchronized(failureLock) {
            explicitCooldowns[id]?.let { cd ->
                if (now < cd.untilMs) {
                    return cd.tombstone.toThrowable()
                }
                val _ = explicitCooldowns.remove(id)
                failures.remove(id)
                return null
            }
        }
        return failures.get(id)
    }

    private fun clearFailure(id: UUID) {
        synchronized(failureLock) {
            val _ = explicitCooldowns.remove(id)
            failures.remove(id)
        }
    }

    private fun recordFailure(id: UUID, err: Throwable, retryAfterDelayMs: Long?, reqGen: Long) {
        if (generation.get() != reqGen) return
        val unwrapped = if (err is RetryAfterFailureException) err.causeError else err
        if (!FailureTombstone.isCacheable(unwrapped)) return
        val tombstone = FailureTombstone.from(unwrapped) ?: return
        synchronized(failureLock) {
            if (generation.get() != reqGen) return
            val _ = failures.record(id, unwrapped)
            if (retryAfterDelayMs != null) {
                explicitCooldowns[id] = ExplicitCooldown(
                    tombstone = tombstone,
                    untilMs = clock() + retryAfterDelayMs,
                )
            } else {
                val _ = explicitCooldowns.remove(id)
            }
        }
    }

    /**
     * Pure RAM-only check for [MeshFetcher.peek] and [MeshFetcher.peekNonBlocking].
     * Never performs disk I/O or network requests.
     */
    fun peekReadyPayload(id: UUID, preferredLod: String): MeshSlicePayload? {
        ramOpaque[id]?.let { raw ->
            touchRamKey(opaqueRamKey(id))
            return MeshSlicePayload.OpaqueFullBody(raw)
        }
        val cachedHeader = ramHeaders[id] ?: return null
        val order = cachedHeader.header.lodFallbackOrder(preferredLod)
        for (lod in order) {
            val lodBytes = ramSlices[id to lod] ?: continue
            val skinBytes = if (cachedHeader.header.skinRange != null) {
                ramSlices[id to SKIN_SLICE_NAME] ?: continue
            } else {
                null
            }
            touchRamKey(headerRamKey(id))
            touchRamKey(sliceRamKey(id, lod))
            if (skinBytes != null) touchRamKey(sliceRamKey(id, SKIN_SLICE_NAME))
            return MeshSlicePayload.Sliced(
                header = cachedHeader.header,
                rawHeaderBytes = cachedHeader.rawBytes,
                resolvedLod = lod,
                lodBytes = lodBytes,
                skinBytes = skinBytes,
                headerFromDisk = false,
                lodFromDisk = false,
                skinFromDisk = false,
                expectedDirGen = null,
            )
        }
        return null
    }

    /** Returns UUIDs currently having a complete RAM header (or opaque body) for [MeshFetcher.loadedMeshes]. */
    fun completedRamIds(): Set<UUID> {
        val ids = LinkedHashSet<UUID>(ramHeaders.size + ramOpaque.size)
        ids.addAll(ramHeaders.keys)
        ids.addAll(ramOpaque.keys)
        // The null UUID names no mesh; never surface a poisoned RAM
        // entry for it to snapshot consumers.
        ids.removeIf { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        return ids
    }

    internal fun currentGeneration(): Long = generation.get()

    /**
     * On-demand fetch for `physics_convex` or `physics_mesh` slices.
     *
     * Strictly gated by [physicsOverlayEnabled]: returns `Result.failure` immediately with zero
     * HTTP requests or disk I/O while the Physics Shapes overlay is disabled.
     * Uses the dedicated bounded [physicsGate] and caches validated slices under
     * `mesh_slice_<uuid>_physics_convex` / `mesh_slice_<uuid>_physics_mesh`.
     */
    suspend fun fetchPhysicsSlice(
        id: UUID,
        sliceName: String,
        expectedGen: Long = generation.get(),
    ): Result<PhysicsSlicePayload> {
        require(sliceName == PHYSICS_CONVEX_SLICE_NAME || sliceName == PHYSICS_MESH_SLICE_NAME) {
            "Unsupported physics slice name: $sliceName"
        }
        if (!_physicsOverlayEnabled) {
            return Result.failure(IllegalStateException("Physics shapes overlay is disabled"))
        }
        val reqGen = expectedGen
        if (generation.get() != reqGen) {
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }

        ramSlices[id to sliceName]?.let { cached ->
            touchRamKey(sliceRamKey(id, sliceName))
            return Result.success(
                PhysicsSlicePayload(
                    sliceName = sliceName,
                    bytes = cached,
                    fromDisk = false,
                    expectedDirGen = null,
                ),
            )
        }

        val sliceKey = id to sliceName
        inFlightPhysicsSlices[sliceKey]?.let { existing ->
            if (!existing.isCancelled) {
                existing.start()
                return existing.await()
            } else {
                val _ = inFlightPhysicsSlices.remove(sliceKey, existing)
            }
        }

        lateinit var job: Deferred<Result<PhysicsSlicePayload>>
        job = scope.async(start = CoroutineStart.LAZY) {
            if (generation.get() != reqGen || !_physicsOverlayEnabled) {
                throw CancellationException("Physics slice fetch cancelled")
            }
            runCatching {
                val dc = diskCache?.takeIf { it.enabled }
                val diskKey = physicsSliceDiskKey(id, sliceName)
                if (dc != null) {
                    val diskBytes = withContext(ioDispatcher) { dc.get(diskKey) }
                    if (diskBytes != null && diskBytes.isNotEmpty()) {
                        telemetry.recordDiskHit()
                        putRamSlice(id, sliceName, diskBytes, reqGen)
                        return@runCatching PhysicsSlicePayload(
                            sliceName = sliceName,
                            bytes = diskBytes,
                            fromDisk = true,
                            expectedDirGen = null,
                        )
                    }
                }

                if (!_physicsOverlayEnabled) {
                    throw CancellationException("Physics shapes overlay disabled before network fetch")
                }

                val headerOutcome = fetchHeader(
                    id = id,
                    priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT,
                    reqGen = reqGen,
                    bypassDisk = false,
                    allowOpaqueBody = false,
                ).getOrElse { err ->
                    if (err is CancellationException) throw err
                    throw if (err is RetryAfterFailureException) err.causeError else err
                }
                if (generation.get() != reqGen || !_physicsOverlayEnabled) {
                    throw CancellationException("Physics slice fetch cancelled")
                }
                val parsedHeader = (headerOutcome as? HeaderFetchResult.Parsed)?.header
                    ?: throw IllegalArgumentException("Mesh $id header unavailable for physics slice $sliceName")
                val range = when (sliceName) {
                    PHYSICS_MESH_SLICE_NAME -> parsedHeader.physicsMeshRange
                    PHYSICS_CONVEX_SLICE_NAME -> parsedHeader.physicsConvexRange
                    else -> null
                } ?: throw NoSuchElementException("Mesh $id has no $sliceName block")

                val activeCap = capability() ?: throw NoCapabilityException("No capability for Mesh $id")
                val url = capabilityAssetUrl(activeCap, QUERY_PARAM, id)
                val expectedDirGen = diskCache?.dirGeneration()
                val responseLimit = maxResponseBytes
                val reqStart = range.fileStart(parsedHeader.headerEnd)
                val reqEndInclusive = range.fileEndInclusive(parsedHeader.headerEnd)

                telemetry.recordMiss()
                val resp = executePhysicsHttpGet(
                    id = id,
                    url = url,
                    headers = mapOf(
                        "Accept" to MESH_ACCEPT_HEADER,
                        "Range" to "bytes=$reqStart-$reqEndInclusive",
                    ),
                    reqGen = reqGen,
                    responseLimit = responseLimit,
                )
                if (!_physicsOverlayEnabled) {
                    throw CancellationException("Physics shapes overlay disabled after fetch")
                }
                ensureOkOrThrow(id, resp)
                val bytes = if (resp.status == 200) {
                    val fullHeader = LlMesh.parseHeader(resp.body)
                    val targetRange = if (sliceName == PHYSICS_MESH_SLICE_NAME) {
                        fullHeader.physicsMeshRange
                    } else {
                        fullHeader.physicsConvexRange
                    } ?: throw NoSuchElementException("Mesh $id missing $sliceName in 200 response")
                    val from = targetRange.fileStart(fullHeader.headerEnd)
                    val to = targetRange.fileEndExclusive(fullHeader.headerEnd)
                    if (to > resp.body.size) {
                        throw IOException("Mesh $id $sliceName out of bounds in 200 response")
                    }
                    resp.body.copyOfRange(from, to)
                } else {
                    extractRangePayload(resp, reqStart, range.size, id)
                }
                putRamSlice(id, sliceName, bytes, reqGen)
                PhysicsSlicePayload(
                    sliceName = sliceName,
                    bytes = bytes,
                    fromDisk = false,
                    expectedDirGen = expectedDirGen,
                )
            }
        }

        val prior = inFlightPhysicsSlices.putIfAbsent(sliceKey, job)
        if (prior != null) {
            job.cancel()
            prior.start()
            return prior.await()
        }
        if (generation.get() != reqGen || !_physicsOverlayEnabled) {
            val _ = inFlightPhysicsSlices.remove(sliceKey, job)
            job.cancel()
            throw CancellationException("Physics slice fetch cancelled")
        }
        job.invokeOnCompletion {
            val _ = inFlightPhysicsSlices.remove(sliceKey, job)
        }
        job.start()
        return job.await()
    }

    /** Persists a validated physics slice to [DiskByteCache] under its dedicated key. */
    suspend fun persistValidatedPhysicsSlice(
        id: UUID,
        payload: PhysicsSlicePayload,
    ) {
        if (payload.fromDisk || payload.bytes.isEmpty()) return
        val dc = diskCache?.takeIf { it.enabled } ?: return
        withContext(ioDispatcher) {
            dc.put(
                physicsSliceDiskKey(id, payload.sliceName),
                payload.bytes,
                expectedDirGeneration = payload.expectedDirGen,
            )
        }
    }

    /** Evicts a corrupted physics slice from RAM and disk cache so future attempts retry cleanly. */
    suspend fun evictCorruptedPhysicsSlice(
        id: UUID,
        sliceName: String,
        expectedDirGeneration: Long? = null,
    ) {
        removeRamSlice(id, sliceName)
        val dc = diskCache?.takeIf { it.enabled } ?: return
        val dirGen = expectedDirGeneration ?: dc.dirGeneration()
        withContext(ioDispatcher) {
            val _ = runCatching { dc.removeKeys(listOf(physicsSliceDiskKey(id, sliceName)), expectedDirGeneration = dirGen) }
        }
    }

    /** Cancels all in-flight physics slice downloads and evicts RAM-cached physics slices. */
    fun cancelAndEvictPhysicsSlices() {
        val jobs = ArrayList(inFlightPhysicsSlices.values)
        inFlightPhysicsSlices.clear()
        for (d in jobs) {
            if (!d.isCompleted) d.cancel()
        }
        val toRemove = ArrayList<Pair<UUID, String>>()
        for (key in ramSlices.keys) {
            if (key.second == PHYSICS_CONVEX_SLICE_NAME || key.second == PHYSICS_MESH_SLICE_NAME) {
                toRemove += key
            }
        }
        for ((id, name) in toRemove) {
            removeRamSlice(id, name)
        }
    }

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

    private suspend fun fetchHeader(
        id: UUID,
        priority: MeshRequestPriority,
        reqGen: Long,
        bypassDisk: Boolean,
        allowOpaqueBody: Boolean,
        onActiveHttpChanged: ((Boolean) -> Unit)? = null,
    ): Result<HeaderFetchResult> {
        if (!bypassDisk) {
            if (allowOpaqueBody) {
                ramOpaque[id]?.let { raw ->
                    touchRamKey(opaqueRamKey(id))
                    return Result.success(HeaderFetchResult.Opaque(raw))
                }
            }
            ramHeaders[id]?.let { cached ->
                touchRamKey(headerRamKey(id))
                return Result.success(
                    HeaderFetchResult.Parsed(
                        header = cached.header,
                        rawBytes = cached.rawBytes,
                        fromDisk = false,
                        expectedDirGen = null,
                    ),
                )
            }
        }

        // Coalesce concurrent header fetches for the same UUID and promote queued priority.
        inFlightHeaders[id]?.let { existing ->
            if (!existing.deferred.isCancelled) {
                return awaitInFlight(inFlightHeaders, id, existing, priority)
            } else {
                val _ = inFlightHeaders.remove(id, existing)
            }
        }

        val entryToken = PriorityToken(priority)
        val activeHttpCount = AtomicInteger(0)
        lateinit var job: Deferred<Result<HeaderFetchResult>>
        job = scope.async(start = CoroutineStart.LAZY) {
            if (generation.get() != reqGen) {
                throw CancellationException("MeshSliceDownloader reset for grid switch")
            }
            runCatching {
                // 1. Probe DiskByteCache for mesh_hdr_<uuid> before acquiring a network permit.
                if (!bypassDisk) {
                    val dc = diskCache?.takeIf { it.enabled }
                    if (dc != null) {
                        val probeDirGen = dc.dirGeneration()
                        val diskHeaderBytes = withContext(ioDispatcher) { dc.get(headerDiskKey(id)) }
                        if (diskHeaderBytes != null) {
                            val parsed = runCatching { LlMesh.parseHeader(diskHeaderBytes) }.getOrNull()
                            if (parsed != null) {
                                telemetry.recordDiskHit()
                                putRamHeader(id, parsed, diskHeaderBytes, reqGen)
                                return@runCatching HeaderFetchResult.Parsed(
                                    header = parsed,
                                    rawBytes = diskHeaderBytes,
                                    fromDisk = true,
                                    expectedDirGen = null,
                                )
                            } else {
                                // Corrupted disk header: evict immediately and refetch from network.
                                withContext(ioDispatcher) {
                                    dc.removeKeys(listOf(headerDiskKey(id)), expectedDirGeneration = probeDirGen)
                                }
                            }
                        } else if (allowOpaqueBody) {
                            val legacyBytes = withContext(ioDispatcher) { dc.get(legacyDiskKey(id)) }
                            if (legacyBytes != null) {
                                telemetry.recordDiskHit()
                                putRamOpaque(id, legacyBytes, reqGen)
                                return@runCatching HeaderFetchResult.Opaque(legacyBytes)
                            }
                        }
                    }
                }

                // 2. Fetch header over HTTP Range: bytes=0-4095.
                val (parsedOutcome, shouldPersistHeader) = downloadHeaderFromNetwork(
                    id = id,
                    priorityToken = entryToken,
                    reqGen = reqGen,
                    allowOpaqueBody = allowOpaqueBody,
                    activeHttpCounter = activeHttpCount,
                    onActiveHttpChanged = onActiveHttpChanged,
                )
                if (generation.get() != reqGen) {
                    throw CancellationException("MeshSliceDownloader reset for grid switch")
                }
                if (parsedOutcome is HeaderFetchResult.Parsed && shouldPersistHeader) {
                    diskCache?.takeIf { it.enabled }?.let { dc ->
                        withContext(ioDispatcher) {
                            dc.put(
                                headerDiskKey(id),
                                parsedOutcome.rawBytes,
                                expectedDirGeneration = parsedOutcome.expectedDirGen,
                            )
                        }
                    }
                }
                parsedOutcome
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val unwrapped = if (err is RetryAfterFailureException) err.causeError else err
                val retryDelay = (err as? RetryAfterFailureException)?.retryAfterDelayMs
                recordFailure(id, unwrapped, retryAfterDelayMs = retryDelay, reqGen = reqGen)
            }
        }

        val entry = InFlightEntry(job, entryToken, activeHttpCount)
        val prior = inFlightHeaders.putIfAbsent(id, entry)
        if (prior != null) {
            job.cancel()
            return awaitInFlight(inFlightHeaders, id, prior, priority)
        }
        if (generation.get() != reqGen) {
            val _ = inFlightHeaders.remove(id, entry)
            job.cancel()
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }
        job.invokeOnCompletion {
            val _ = inFlightHeaders.remove(id, entry)
        }
        return awaitInFlight(inFlightHeaders, id, entry, priority)
    }

    private suspend fun downloadHeaderFromNetwork(
        id: UUID,
        priorityToken: PriorityToken<MeshRequestPriority>,
        reqGen: Long,
        allowOpaqueBody: Boolean,
        activeHttpCounter: AtomicInteger,
        onActiveHttpChanged: ((Boolean) -> Unit)?,
    ): Pair<HeaderFetchResult, Boolean> {
        val activeCap = capability() ?: throw NoCapabilityException("No capability for Mesh $id")
        val url = capabilityAssetUrl(activeCap, QUERY_PARAM, id)
        val expectedDirGen = diskCache?.dirGeneration()
        val responseLimit = maxResponseBytes

        telemetry.recordMiss()
        val initialRangeEnd = minOf(INITIAL_HEADER_RANGE_BYTES - 1, responseLimit - 1).coerceAtLeast(0)
        var response = executeHttpGet(
            id = id,
            url = url,
            headers = mapOf(
                "Accept" to MESH_ACCEPT_HEADER,
                "Range" to "bytes=0-$initialRangeEnd",
            ),
            priorityToken = priorityToken,
            reqGen = reqGen,
            responseLimit = responseLimit,
            activeHttpCounter = activeHttpCounter,
            onActiveHttpChanged = onActiveHttpChanged,
        )

        if (response.status == 416) {
            // Range rejected on initial probe; fall back to a full GET without Range.
            response = executeHttpGet(
                id = id,
                url = url,
                headers = mapOf("Accept" to MESH_ACCEPT_HEADER),
                priorityToken = priorityToken,
                reqGen = reqGen,
                responseLimit = responseLimit,
                activeHttpCounter = activeHttpCounter,
                onActiveHttpChanged = onActiveHttpChanged,
            )
        }

        ensureOkOrThrow(id, response)

        var accumulated = response.body
        var isFullBody = response.status == 200
        var knownTotal = if (isFullBody) {
            accumulated.size.toLong()
        } else {
            parseContentRange(response.header("Content-Range"))?.total ?: -1L
        }

        while (true) {
            if (generation.get() != reqGen) {
                throw CancellationException("MeshSliceDownloader reset for grid switch")
            }
            val parseAttempt = try {
                LlMesh.tryParseHeader(accumulated)
            } catch (e: IllegalArgumentException) {
                if (allowOpaqueBody && isFullBody) {
                    putRamOpaque(id, accumulated, reqGen)
                    return HeaderFetchResult.Opaque(accumulated) to false
                }
                throw e
            }

            when (parseAttempt) {
                is LlMesh.HeaderParseResult.Complete -> {
                    val header = parseAttempt.header
                    val rawHeaderBytes = accumulated.copyOfRange(0, header.headerEnd)
                    putRamHeader(id, header, rawHeaderBytes, reqGen)
                    piggybackCompleteSlices(id, header, accumulated, reqGen)
                    return HeaderFetchResult.Parsed(
                        header = header,
                        rawBytes = rawHeaderBytes,
                        fromDisk = false,
                        expectedDirGen = expectedDirGen,
                    ) to true
                }

                LlMesh.HeaderParseResult.Truncated -> {
                    val reachedEnd = isFullBody ||
                        (knownTotal >= 0L && accumulated.size.toLong() >= knownTotal) ||
                        accumulated.size >= responseLimit
                    if (reachedEnd) {
                        if (allowOpaqueBody && isFullBody) {
                            putRamOpaque(id, accumulated, reqGen)
                            return HeaderFetchResult.Opaque(accumulated) to false
                        }
                        throw IllegalArgumentException("Truncated mesh header for $id (${accumulated.size} bytes)")
                    }
                    // Header exceeds 4096 bytes: fetch next chunk up to responseLimit.
                    val nextStart = accumulated.size
                    val chunkSize = minOf(accumulated.size.coerceAtLeast(INITIAL_HEADER_RANGE_BYTES), responseLimit - nextStart)
                    val nextEnd = nextStart + chunkSize - 1
                    var nextResp = executeHttpGet(
                        id = id,
                        url = url,
                        headers = mapOf(
                            "Accept" to MESH_ACCEPT_HEADER,
                            "Range" to "bytes=$nextStart-$nextEnd",
                        ),
                        priorityToken = priorityToken,
                        reqGen = reqGen,
                        responseLimit = responseLimit,
                        activeHttpCounter = activeHttpCounter,
                        onActiveHttpChanged = onActiveHttpChanged,
                    )
                    if (nextResp.status == 416) {
                        nextResp = executeHttpGet(
                            id = id,
                            url = url,
                            headers = mapOf("Accept" to MESH_ACCEPT_HEADER),
                            priorityToken = priorityToken,
                            reqGen = reqGen,
                            responseLimit = responseLimit,
                            activeHttpCounter = activeHttpCounter,
                            onActiveHttpChanged = onActiveHttpChanged,
                        )
                    }
                    ensureOkOrThrow(id, nextResp)
                    if (nextResp.status == 200) {
                        accumulated = nextResp.body
                        isFullBody = true
                        knownTotal = accumulated.size.toLong()
                    } else {
                        if (nextResp.body.isEmpty()) {
                            throw IllegalArgumentException("Truncated mesh header for $id (empty 206 continuation)")
                        }
                        val cr = parseContentRange(nextResp.header("Content-Range"))
                        if (cr != null && cr.total >= 0L) knownTotal = cr.total
                        val combinedSize = accumulated.size.toLong() + nextResp.body.size.toLong()
                        if (combinedSize > responseLimit.toLong()) {
                            telemetry.recordHttpError()
                            throw IOException("Mesh $id exceeds $responseLimit byte limit ($combinedSize bytes)")
                        }
                        accumulated = if (cr != null && cr.start == 0L) {
                            nextResp.body
                        } else {
                            accumulated + nextResp.body
                        }
                    }
                }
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

    private data class ContiguousFetchOutcome(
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

    private suspend fun handleRangeNotSatisfiableFallback(
        id: UUID,
        url: String,
        priorityToken: PriorityToken<MeshRequestPriority>,
        reqGen: Long,
        responseLimit: Int,
        expectedDirGen: Long?,
        lod: String,
        includeSkin: Boolean,
        activeHttpCounter: AtomicInteger,
        onActiveHttpChanged: ((Boolean) -> Unit)?,
    ): ContiguousFetchOutcome {
        // Evict stale header from RAM and disk before issuing a full GET without Range.
        removeRamKey(headerRamKey(id))
        ramHeaders.remove(id)
        diskCache?.takeIf { it.enabled }?.let { dc ->
            withContext(ioDispatcher) { dc.removeKeys(listOf(headerDiskKey(id))) }
        }
        val fullResp = executeHttpGet(
            id = id,
            url = url,
            headers = mapOf("Accept" to MESH_ACCEPT_HEADER),
            priorityToken = priorityToken,
            reqGen = reqGen,
            responseLimit = responseLimit,
            activeHttpCounter = activeHttpCounter,
            onActiveHttpChanged = onActiveHttpChanged,
        )
        ensureOkOrThrow(id, fullResp)
        return extractFromFullBody200(id, fullResp.body, reqGen, expectedDirGen, lod, includeSkin)
    }

    private suspend fun extractFromFullBody200(
        id: UUID,
        body: ByteArray,
        reqGen: Long,
        expectedDirGen: Long?,
        lod: String,
        includeSkin: Boolean,
    ): ContiguousFetchOutcome {
        val freshHeader = LlMesh.parseHeader(body)
        val freshRawHeader = body.copyOfRange(0, freshHeader.headerEnd)
        putRamHeader(id, freshHeader, freshRawHeader, reqGen)
        piggybackCompleteSlices(id, freshHeader, body, reqGen)
        diskCache?.takeIf { it.enabled }?.let { dc ->
            withContext(ioDispatcher) {
                dc.put(headerDiskKey(id), freshRawHeader, expectedDirGeneration = expectedDirGen)
            }
        }
        val lodRange = freshHeader.lodRanges[lod]
            ?: throw IllegalArgumentException("Mesh $id missing LOD $lod in full response")
        val lodEnd = lodRange.fileEndExclusive(freshHeader.headerEnd)
        if (lodEnd > body.size) {
            throw IOException("Mesh $id LOD $lod truncated in full response")
        }
        val lodBytes = body.copyOfRange(lodRange.fileStart(freshHeader.headerEnd), lodEnd)
        val skinBytes = if (includeSkin && freshHeader.skinRange != null) {
            val sr = freshHeader.skinRange
            val sEnd = sr.fileEndExclusive(freshHeader.headerEnd)
            if (sEnd > body.size) {
                throw IOException("Mesh $id skin truncated in full response")
            }
            body.copyOfRange(sr.fileStart(freshHeader.headerEnd), sEnd)
        } else {
            ByteArray(0)
        }
        return ContiguousFetchOutcome(freshHeader, freshRawHeader, lodBytes, skinBytes, expectedDirGen)
    }

    private suspend fun executeHttpGet(
        id: UUID,
        url: String,
        headers: Map<String, String>,
        priorityToken: PriorityToken<MeshRequestPriority>,
        reqGen: Long,
        responseLimit: Int,
        activeHttpCounter: AtomicInteger,
        onActiveHttpChanged: ((Boolean) -> Unit)?,
    ): HttpResponse = downloadGate.withPermit(priorityToken) {
        activeHttpCounter.incrementAndGet()
        onActiveHttpChanged?.invoke(true)
        try {
            performHttpGet(
                id = id,
                url = url,
                headers = headers,
                reqGen = reqGen,
                responseLimit = responseLimit,
            )
        } finally {
            onActiveHttpChanged?.invoke(false)
            activeHttpCounter.decrementAndGet()
        }
    }

    private suspend fun executePhysicsHttpGet(
        id: UUID,
        url: String,
        headers: Map<String, String>,
        reqGen: Long,
        responseLimit: Int,
    ): HttpResponse = physicsGate.withPermit {
        performHttpGet(
            id = id,
            url = url,
            headers = headers,
            reqGen = reqGen,
            responseLimit = responseLimit,
        )
    }

    private suspend fun performHttpGet(
        id: UUID,
        url: String,
        headers: Map<String, String>,
        reqGen: Long,
        responseLimit: Int,
    ): HttpResponse {
        if (generation.get() != reqGen) {
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }
        // Check after acquiring the permit, so a queued header, LOD, skin or
        // fallback request cannot start while Pocket Mode is active.
        if (_downloadsPaused) {
            throw CancellationException("Mesh download paused")
        }
        telemetry.beginHttpRequest()
        val httpStartNs = System.nanoTime()
        val r = try {
            http.get(
                url = url,
                headers = headers,
                timeoutMs = HTTP_TIMEOUT_MS,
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
            telemetry.recordHttpError()
            throw e
        } finally {
            telemetry.endHttpRequest()
        }
        if (generation.get() != reqGen) {
            throw CancellationException("MeshSliceDownloader reset for grid switch")
        }
        if (r.body.size > responseLimit) {
            telemetry.recordHttpError()
            throw IOException("Mesh $id exceeds $responseLimit byte limit (${r.body.size} bytes)")
        }
        return r
    }

    private fun ensureOkOrThrow(id: UUID, response: HttpResponse) {
        if (response.ok) return
        telemetry.recordHttpError()
        val statusEx = HttpStatusException(response.status, "Mesh $id: HTTP ${response.status}")
        if (response.status == 503 || response.status == 429) {
            val retryDelay = parseRetryAfterMs(response.header("Retry-After"), clock())
            if (retryDelay != null) {
                throw RetryAfterFailureException(statusEx, retryDelay)
            }
        }
        throw statusEx
    }

    private fun extractRangePayload(
        response: HttpResponse,
        requestedStart: Int,
        requestedSize: Int,
        id: UUID,
    ): ByteArray {
        val body = response.body
        val cr = parseContentRange(response.header("Content-Range"))
        if (cr != null) {
            if (cr.start == requestedStart.toLong()) {
                if (body.size < requestedSize) {
                    throw IOException("Mesh $id truncated 206 range response (${body.size} < $requestedSize)")
                }
                return if (body.size == requestedSize) body else body.copyOfRange(0, requestedSize)
            }
            if (cr.start == 0L && body.size >= requestedStart + requestedSize) {
                return body.copyOfRange(requestedStart, requestedStart + requestedSize)
            }
            throw IOException("Mesh $id unexpected Content-Range start ${cr.start} (expected $requestedStart)")
        }
        // Missing Content-Range on HTTP 206: tolerate per HTTPS-CAPS-PIPELINE.md.
        if (body.size < requestedSize) {
            throw IOException("Mesh $id truncated 206 response without Content-Range (${body.size} < $requestedSize)")
        }
        return if (body.size == requestedSize) body else body.copyOfRange(0, requestedSize)
    }

    /**
     * Extracts any complete LOD or `skin` slices already present inside [prefixFromZero] (which starts
     * at byte 0 of the `.llmesh` asset) into the bounded RAM slice cache. Never extracts physics blocks
     * and never writes unvalidated slices to [DiskByteCache].
     */
    private fun piggybackCompleteSlices(
        id: UUID,
        header: LlMesh.Header,
        prefixFromZero: ByteArray,
        reqGen: Long,
    ) {
        for ((lod, range) in header.lodRanges) {
            val start = range.fileStart(header.headerEnd)
            val end = range.fileEndExclusive(header.headerEnd)
            if (start >= header.headerEnd && end <= prefixFromZero.size) {
                putRamSlice(id, lod, prefixFromZero.copyOfRange(start, end), reqGen)
            }
        }
        header.skinRange?.let { sr ->
            val start = sr.fileStart(header.headerEnd)
            val end = sr.fileEndExclusive(header.headerEnd)
            if (start >= header.headerEnd && end <= prefixFromZero.size) {
                putRamSlice(id, SKIN_SLICE_NAME, prefixFromZero.copyOfRange(start, end), reqGen)
            }
        }
    }

    /**
     * Persists validated LOD (and optional valid skin) slices to [DiskByteCache] AFTER [LlMesh.decodeSlice]
     * succeeds so corrupted bytes can never poison the disk cache.
     */
    suspend fun persistValidatedSlices(
        id: UUID,
        payload: MeshSlicePayload.Sliced,
        persistSkin: Boolean,
    ) {
        val dc = diskCache?.takeIf { it.enabled } ?: return
        val dirGen = payload.expectedDirGen
        withContext(ioDispatcher) {
            if (!payload.lodFromDisk && payload.lodBytes.isNotEmpty()) {
                dc.put(lodSliceDiskKey(id, payload.resolvedLod), payload.lodBytes, expectedDirGeneration = dirGen)
            }
            if (persistSkin && !payload.skinFromDisk && payload.skinBytes != null && payload.skinBytes.isNotEmpty()) {
                dc.put(skinSliceDiskKey(id), payload.skinBytes, expectedDirGeneration = dirGen)
            }
        }
    }

    /**
     * Evicts corrupted RAM and disk slice (and optionally header) entries synchronously before a
     * single network recovery refetch.
     */
    suspend fun evictCorruptedSlices(
        id: UUID,
        lod: String,
        evictHeader: Boolean,
        evictSkin: Boolean,
        expectedDirGeneration: Long? = null,
    ) {
        removeRamSlice(id, lod)
        if (evictSkin) removeRamSlice(id, SKIN_SLICE_NAME)
        if (evictHeader) {
            removeRamKey(headerRamKey(id))
            ramHeaders.remove(id)
        }
        removeRamKey(opaqueRamKey(id))
        ramOpaque.remove(id)

        val dc = diskCache?.takeIf { it.enabled } ?: return
        val dirGen = expectedDirGeneration ?: dc.dirGeneration()
        val keys = ArrayList<String>(3)
        keys += lodSliceDiskKey(id, lod)
        if (evictSkin) keys += skinSliceDiskKey(id)
        if (evictHeader) keys += headerDiskKey(id)
        withContext(ioDispatcher) {
            val _ = runCatching { dc.removeKeys(keys, expectedDirGeneration = dirGen) }
        }
    }

    /** Non-suspending eviction used after a non-recoverable decode failure. */
    fun evictAsync(
        id: UUID,
        lod: String? = null,
        expectedDirGeneration: Long? = null,
    ) {
        if (lod != null) {
            removeRamSlice(id, lod)
        } else {
            for (l in LlMesh.LODS) removeRamSlice(id, l)
            removeRamSlice(id, SKIN_SLICE_NAME)
            removeRamKey(headerRamKey(id))
            ramHeaders.remove(id)
        }
        removeRamKey(opaqueRamKey(id))
        ramOpaque.remove(id)

        val dc = diskCache?.takeIf { it.enabled } ?: return
        val dirGen = expectedDirGeneration ?: dc.dirGeneration()
        val keys = if (lod != null) {
            listOf(lodSliceDiskKey(id, lod), legacyDiskKey(id))
        } else {
            buildList {
                add(headerDiskKey(id))
                for (l in LlMesh.LODS) add(lodSliceDiskKey(id, l))
                add(skinSliceDiskKey(id))
                add(legacyDiskKey(id))
            }
        }
        scope.launch(ioDispatcher) {
            val _ = runCatching { dc.removeKeys(keys, expectedDirGeneration = dirGen) }
        }
    }

    fun updateLimits(
        maxConcurrent: Int = this.maxConcurrent,
        maxPriorityConcurrent: Int = this.maxPriorityConcurrent,
        maxResponseBytes: Int = this.maxResponseBytes,
    ) {
        downloadGate.updateLimit(
            newLimit = maxConcurrent.coerceAtLeast(1),
            newReservedHighPriorityPermits = maxPriorityConcurrent.coerceAtLeast(1),
        )
        _maxResponseBytes = maxResponseBytes.coerceAtLeast(1)
    }

    fun updateMaxCachedBytes(newMaxCachedBytes: Long) {
        val clamped = newMaxCachedBytes.coerceAtLeast(0L)
        maxCachedBytes = clamped
        synchronized(failureLock) {
            failures.clear()
            explicitCooldowns.clear()
        }
        if (clamped >= Long.MAX_VALUE) return
        val evicted = ArrayList<String>()
        synchronized(ramLruLock) {
            if (ramLruBytes > clamped) {
                val it = ramLru.entries.iterator()
                while (ramLruBytes > clamped && it.hasNext()) {
                    val entry = it.next()
                    ramLruBytes = (ramLruBytes - entry.value).coerceAtLeast(0L)
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        evictRamKeys(evicted)
    }

    fun trimMemory() = trimMemory(MemoryTrimTier.AGGRESSIVE)

    fun trimMemory(tier: MemoryTrimTier) {
        when (tier) {
            MemoryTrimTier.MODERATE -> return

            MemoryTrimTier.NORMAL -> {
                val limit = maxCachedBytes
                if (limit >= Long.MAX_VALUE) return
                val targetBytes = limit / 2L
                val evicted = ArrayList<String>()
                synchronized(ramLruLock) {
                    if (ramLruBytes > targetBytes) {
                        val it = ramLru.entries.iterator()
                        while (ramLruBytes > targetBytes && it.hasNext()) {
                            val entry = it.next()
                            ramLruBytes = (ramLruBytes - entry.value).coerceAtLeast(0L)
                            evicted += entry.key
                            it.remove()
                        }
                    }
                }
                evictRamKeys(evicted)
            }

            MemoryTrimTier.AGGRESSIVE -> {
                val allKeys = ArrayList<String>()
                synchronized(ramLruLock) {
                    allKeys.addAll(ramLru.keys)
                    ramLru.clear()
                    ramLruBytes = 0L
                }
                evictRamKeys(allKeys)
                ramHeaders.clear()
                ramSlices.clear()
                ramOpaque.clear()
                synchronized(failureLock) {
                    failures.clear()
                    explicitCooldowns.clear()
                }
            }
        }
    }

    fun clear() {
        synchronized(ramLruLock) {
            val _ = generation.incrementAndGet()
            ramLru.clear()
            ramLruBytes = 0L
            ramHeaders.clear()
            ramSlices.clear()
            ramOpaque.clear()
        }
        synchronized(failureLock) {
            failures.clear()
            explicitCooldowns.clear()
        }
        val headerJobs = ArrayList(inFlightHeaders.values)
        inFlightHeaders.clear()
        val sliceJobs = ArrayList(inFlightSlices.values)
        inFlightSlices.clear()
        val physicsJobs = ArrayList(inFlightPhysicsSlices.values)
        inFlightPhysicsSlices.clear()
        for (entry in headerJobs) {
            if (!entry.deferred.isCompleted) entry.deferred.cancel()
        }
        for (entry in sliceJobs) {
            if (!entry.deferred.isCompleted) entry.deferred.cancel()
        }
        for (d in physicsJobs) {
            if (!d.isCompleted) d.cancel()
        }
    }

    private fun putRamHeader(id: UUID, header: LlMesh.Header, rawBytes: ByteArray, reqGen: Long) {
        val key = headerRamKey(id)
        val evicted = synchronized(ramLruLock) {
            if (generation.get() != reqGen) return
            ramHeaders[id] = CachedHeader(header, rawBytes)
            trackRamBytesLocked(key, rawBytes.size.toLong())
        }
        evictRamKeys(evicted)
    }

    private fun putRamSlice(id: UUID, sliceName: String, bytes: ByteArray, reqGen: Long) {
        val key = sliceRamKey(id, sliceName)
        val evicted = synchronized(ramLruLock) {
            if (generation.get() != reqGen) return
            ramSlices[id to sliceName] = bytes
            trackRamBytesLocked(key, bytes.size.toLong())
        }
        evictRamKeys(evicted)
    }

    private fun putRamOpaque(id: UUID, bytes: ByteArray, reqGen: Long) {
        val key = opaqueRamKey(id)
        val evicted = synchronized(ramLruLock) {
            if (generation.get() != reqGen) return
            ramOpaque[id] = bytes
            trackRamBytesLocked(key, bytes.size.toLong())
        }
        evictRamKeys(evicted)
    }

    private fun touchRamKey(key: String) {
        if (maxCachedBytes >= Long.MAX_VALUE) return
        synchronized(ramLruLock) {
            val _ = ramLru[key]
        }
    }

    private fun removeRamKey(key: String) {
        synchronized(ramLruLock) {
            ramLru.remove(key)?.let { prev ->
                ramLruBytes = (ramLruBytes - prev).coerceAtLeast(0L)
            }
        }
    }

    private fun removeRamSlice(id: UUID, sliceName: String) {
        synchronized(ramLruLock) {
            ramLru.remove(sliceRamKey(id, sliceName))?.let { prev ->
                ramLruBytes = (ramLruBytes - prev).coerceAtLeast(0L)
            }
            ramSlices.remove(id to sliceName)
        }
    }

    private fun trackRamBytesLocked(key: String, bytes: Long): List<String> {
        val limit = maxCachedBytes
        if (limit >= Long.MAX_VALUE) return emptyList()
        val clamped = bytes.coerceAtLeast(0L)
        val evicted = ArrayList<String>()
        ramLru.remove(key)?.let { prev ->
            ramLruBytes = (ramLruBytes - prev).coerceAtLeast(0L)
        }
        ramLru[key] = clamped
        ramLruBytes += clamped
        if (ramLruBytes > limit) {
            val it = ramLru.entries.iterator()
            while (ramLruBytes > limit && it.hasNext()) {
                val entry = it.next()
                if (entry.key == key) continue
                ramLruBytes = (ramLruBytes - entry.value).coerceAtLeast(0L)
                evicted += entry.key
                it.remove()
            }
        }
        return evicted
    }

    private fun evictRamKeys(keys: List<String>) {
        for (k in keys) {
            when {
                k.startsWith("hdr:") -> {
                    val id = runCatching { UUID.fromString(k.removePrefix("hdr:")) }.getOrNull()
                    if (id != null) ramHeaders.remove(id)
                }

                k.startsWith("slice:") -> {
                    val rest = k.removePrefix("slice:")
                    val sep = rest.indexOf(':')
                    if (sep > 0) {
                        val id = runCatching { UUID.fromString(rest.substring(0, sep)) }.getOrNull()
                        val sliceName = rest.substring(sep + 1)
                        if (id != null) ramSlices.remove(id to sliceName)
                    }
                }

                k.startsWith("opaque:") -> {
                    val id = runCatching { UUID.fromString(k.removePrefix("opaque:")) }.getOrNull()
                    if (id != null) ramOpaque.remove(id)
                }
            }
        }
    }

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

        private fun headerRamKey(id: UUID): String = "hdr:$id"
        private fun sliceRamKey(id: UUID, sliceName: String): String = "slice:$id:$sliceName"
        private fun opaqueRamKey(id: UUID): String = "opaque:$id"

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
