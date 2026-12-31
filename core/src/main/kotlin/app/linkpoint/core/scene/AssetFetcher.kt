package app.linkpoint.core.scene

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.AssetTelemetryCounters
import app.linkpoint.core.net.BoundedFailureCache
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.FailureTombstone
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.PriorityConcurrencyGate
import app.linkpoint.core.net.PriorityToken
import app.linkpoint.core.net.completedFailureOrNull
import app.linkpoint.core.net.completedValueOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads mesh assets from the region's GetMesh2/GetMesh capability and decodes them.
 *
 * Uses header-first HTTP Range streaming via [MeshSliceDownloader] so distant objects download only
 * the LLSD header, requested LOD slice, and optional `skin` slice—persisted under separate
 * `DiskByteCache` keys (`mesh_hdr_<uuid>`, `mesh_slice_<uuid>_<lod>`, `mesh_slice_<uuid>_skin`)
 * only after validation.
 */
class MeshFetcher(
    http: Http,
    private val scope: CoroutineScope,
    capability: () -> String?,
    maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    private val diskCache: DiskByteCache? = null,
    maxRawCacheBytes: Long = DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
    maxDecodedEntries: Int = DEFAULT_MAX_DECODED_MESH_ENTRIES,
    maxDecodedCacheBytes: Long = DEFAULT_MAX_DECODED_MESH_CACHE_BYTES,
    maxPhysicsEntries: Int = DEFAULT_MAX_PHYSICS_MESH_ENTRIES,
    maxPhysicsCacheBytes: Long = DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES,
    maxPriorityConcurrent: Int = (maxConcurrent / 2).coerceAtLeast(2),
    maxDecodeConcurrent: Int = DEFAULT_MAX_DECODE_CONCURRENT,
    maxPriorityDecodeConcurrent: Int = DEFAULT_MAX_PRIORITY_DECODE_CONCURRENT,
    maxResponseBytes: Int = MAX_MESH_RESPONSE_BYTES,
    maxInflatedBytes: Int = LlMesh.DEFAULT_MAX_INFLATED_BYTES,
    maxFailureEntries: Int = DEFAULT_MAX_FAILURE_ENTRIES,
    maxMetadataEntries: Int = DEFAULT_MAX_METADATA_ENTRIES,
    retryAfterMs: Long = 30_000L,
    clock: () -> Long = System::currentTimeMillis,
    private val localMeshResolver: (UUID, String) -> LlMesh.Decoded? = { _, _ -> null },
) {
    private val decodeGate = PriorityConcurrencyGate<MeshRequestPriority>(
        initialLimit = maxDecodeConcurrent.coerceAtLeast(1),
        initialReservedHighPriorityPermits = maxPriorityDecodeConcurrent.coerceAtLeast(1),
        isHighPriority = { it.isHighPriority },
        clockMs = clock,
    )

    @Volatile
    private var _maxInflatedBytes: Int = maxInflatedBytes.coerceAtLeast(1)

    @Volatile
    var maxDecodedEntries: Int = maxDecodedEntries.coerceAtLeast(1)
        private set

    @Volatile
    var maxDecodedCacheBytes: Long = maxDecodedCacheBytes.coerceAtLeast(0L)
        private set

    @Volatile
    var maxPhysicsEntries: Int = maxPhysicsEntries.coerceAtLeast(1)
        private set

    @Volatile
    var maxPhysicsCacheBytes: Long = maxPhysicsCacheBytes.coerceAtLeast(0L)
        private set

    private val defaultMeshDecoder: (ByteArray, String?, Int) -> LlMesh.Decoded = LlMesh::decode

    @Volatile
    internal var meshDecoder: (ByteArray, String?, Int) -> LlMesh.Decoded = defaultMeshDecoder

    /** Range-aware mesh header and LOD/skin slice downloader with per-slice DiskByteCache keys. */
    private val downloads = MeshSliceDownloader(
        http = http,
        scope = scope,
        capability = capability,
        maxConcurrent = maxConcurrent.coerceAtLeast(1),
        diskCache = diskCache,
        maxCachedBytes = maxRawCacheBytes,
        maxPriorityConcurrent = maxPriorityConcurrent.coerceAtLeast(1),
        maxResponseBytes = maxResponseBytes.coerceAtLeast(1),
        maxFailureEntries = maxFailureEntries,
        retryAfterMs = retryAfterMs,
        clock = clock,
    )

    val maxConcurrent: Int
        get() = downloads.maxConcurrent

    val maxPriorityConcurrent: Int
        get() = downloads.maxPriorityConcurrent

    val maxDecodeConcurrent: Int
        get() = decodeGate.maxPermits

    val maxPriorityDecodeConcurrent: Int
        get() = decodeGate.reservedHighPriorityPermits

    /** Decodes currently queued on the decode gate, for event-driven tests/diagnostics. */
    internal val decodeGateWaitingCount: StateFlow<Int>
        get() = decodeGate.waitingCountFlow

    val maxResponseBytes: Int
        get() = downloads.maxResponseBytes

    val maxInflatedBytes: Int
        get() = _maxInflatedBytes

    val maxRawCacheBytes: Long
        get() = downloads.maxCachedBytes

    /** True while the Physics Shapes overlay is active and on-demand physics slices may be fetched. */
    val physicsShapesOverlayEnabled: Boolean
        get() = downloads.physicsOverlayEnabled

    /**
     * Enables or disables on-demand `physics_convex` / `physics_mesh` downloads.
     * Turning this off immediately cancels in-flight physics jobs and evicts cached physics meshes.
     */
    fun setPhysicsShapesOverlayEnabled(enabled: Boolean) {
        downloads.setPhysicsOverlayEnabled(enabled)
        if (!enabled) {
            clearPhysicsGeometryCache()
        }
    }

    /** Decoded physics shapes keyed by `(meshUuid, sliceName)` while Physics Shapes overlay is active. */
    private val decodedPhysics = ConcurrentHashMap<Pair<UUID, String>, Deferred<Result<List<MeshFace>>>>()
    private val physicsDecodeFailures = BoundedFailureCache<Pair<UUID, String>>(
        maxEntries = maxFailureEntries,
        clock = clock,
        retryAfterMs = retryAfterMs,
    )
    private val decodedPhysicsLruLock = Any()

    private data class TrackedPhysicsDecode(
        val owner: Deferred<Result<List<MeshFace>>>,
        val bytes: Long,
    )

    private val decodedPhysicsLru = LinkedHashMap<Pair<UUID, String>, TrackedPhysicsDecode>(32, 0.75f, true)
    private var decodedPhysicsLruBytes: Long = 0L

    internal val decodedPhysicsCacheBytes: Long get() = synchronized(decodedPhysicsLruLock) { decodedPhysicsLruBytes }
    internal val decodedPhysicsCacheEntryCount: Int get() = synchronized(decodedPhysicsLruLock) { decodedPhysicsLru.size }
    internal val decodedPhysicsMapEntryCount: Int get() = decodedPhysics.size
    internal val physicsDecodeFailureEntryCount: Int get() = physicsDecodeFailures.size

    /**
     * Non-blocking lookup of already-decoded physics geometry for [id].
     * Returns `null` when Physics Shapes is disabled, pending, failed, or unavailable.
     */
    fun peekPhysicsGeometry(id: UUID, preferMesh: Boolean): List<MeshFace>? {
        if (!downloads.physicsOverlayEnabled || isNullUuid(id)) return null
        val sliceName = if (preferMesh) {
            MeshSliceDownloader.PHYSICS_MESH_SLICE_NAME
        } else {
            MeshSliceDownloader.PHYSICS_CONVEX_SLICE_NAME
        }
        val key = id to sliceName
        val existing = decodedPhysics[key] ?: return null
        if (existing.isCancelled) {
            val _ = decodedPhysics.remove(key, existing)
            return null
        }
        val value = existing.completedValueOrNull()
        if (value != null) {
            synchronized(decodedPhysicsLruLock) { val _ = decodedPhysicsLru[key] }
        } else if (existing.completedFailureOrNull() != null) {
            val _ = decodedPhysics.remove(key, existing)
        }
        return value
    }

    /**
     * Requests on-demand download and decode of `physics_mesh` (when [preferMesh] is true) or
     * `physics_convex` (when [preferMesh] is false) for [id].
     *
     * Strictly gated by [physicsShapesOverlayEnabled]: returns `null` with zero HTTP requests
     * whenever the Physics Shapes overlay is disabled.
     */
    fun requestPhysicsGeometry(id: UUID, preferMesh: Boolean): Deferred<Result<List<MeshFace>>>? {
        if (!downloads.physicsOverlayEnabled || isNullUuid(id)) return null
        val sliceName = if (preferMesh) {
            MeshSliceDownloader.PHYSICS_MESH_SLICE_NAME
        } else {
            MeshSliceDownloader.PHYSICS_CONVEX_SLICE_NAME
        }
        val key = id to sliceName
        decodedPhysics[key]?.let { existing ->
            if (existing.isCancelled) {
                val _ = decodedPhysics.remove(key, existing)
            } else if (existing.completedValueOrNull() != null) {
                existing.start()
                synchronized(decodedPhysicsLruLock) { val _ = decodedPhysicsLru[key] }
                return existing
            } else if (existing.completedFailureOrNull() == null) {
                existing.start()
                return existing
            } else {
                val _ = decodedPhysics.remove(key, existing)
            }
        }
        physicsDecodeFailures.get(key)?.let { err ->
            return CompletableDeferred(Result.failure(err))
        }
        val reqGen = generation.get()
        val downloadGen = downloads.currentGeneration()
        lateinit var job: Deferred<Result<List<MeshFace>>>
        job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            if (generation.get() != reqGen || !downloads.physicsOverlayEnabled) {
                throw CancellationException("Physics geometry request cancelled")
            }
            val sliceResult = downloads.fetchPhysicsSlice(
                id = id,
                sliceName = sliceName,
                expectedGen = downloadGen,
            )
            val payload = sliceResult.getOrElse { err ->
                if (err is CancellationException) throw err
                recordPhysicsDecodeFailure(key, err, reqGen)
                val _ = decodedPhysics.remove(key, job)
                return@async Result.failure(err)
            }
            if (generation.get() != reqGen || !downloads.physicsOverlayEnabled) {
                throw CancellationException("Physics geometry request cancelled")
            }
            val decodedResult = decodeGate.withPermit(PriorityToken(MeshRequestPriority.WORLD_DISTANT_DEFAULT)) {
                if (generation.get() != reqGen || !downloads.physicsOverlayEnabled) {
                    throw CancellationException("Physics geometry request cancelled")
                }
                runCatching {
                    if (sliceName == MeshSliceDownloader.PHYSICS_MESH_SLICE_NAME) {
                        LlMesh.decodePhysicsMeshSlice(payload.bytes, maxInflatedBytes)
                    } else {
                        LlMesh.decodePhysicsConvexSlice(payload.bytes, maxInflatedBytes)
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                }
            }
            if (generation.get() != reqGen || !downloads.physicsOverlayEnabled) {
                throw CancellationException("Physics geometry request cancelled")
            }
            val faces = decodedResult.getOrNull()
            if (faces != null) {
                downloads.persistValidatedPhysicsSlice(id, payload)
                if (generation.get() != reqGen || !downloads.physicsOverlayEnabled) {
                    throw CancellationException("Physics geometry request cancelled")
                }
                if (!trackPhysicsDecodedKey(key, job, faces, reqGen)) {
                    throw CancellationException("Physics geometry request cancelled")
                }
            } else {
                decodedResult.exceptionOrNull()?.let { err ->
                    downloads.evictCorruptedPhysicsSlice(id, sliceName, payload.expectedDirGen)
                    recordPhysicsDecodeFailure(key, err, reqGen)
                }
                val _ = decodedPhysics.remove(key, job)
            }
            decodedResult
        }
        val prior = decodedPhysics.putIfAbsent(key, job)
        if (prior != null) {
            job.cancel()
            prior.start()
            return prior
        }
        if (generation.get() != reqGen || !downloads.physicsOverlayEnabled) {
            val _ = decodedPhysics.remove(key, job)
            job.cancel()
            return null
        }
        job.invokeOnCompletion { cause ->
            if (cause != null) {
                synchronized(decodedPhysicsLruLock) {
                    val _ = decodedPhysics.remove(key, job)
                    val tracked = decodedPhysicsLru[key]
                    if (tracked?.owner === job) {
                        val _ = decodedPhysicsLru.remove(key)
                        decodedPhysicsLruBytes = (decodedPhysicsLruBytes - tracked.bytes).coerceAtLeast(0L)
                    }
                }
            }
        }
        job.start()
        return job
    }

    /** Cancels in-flight physics geometry decodes and evicts all decoded physics meshes from RAM. */
    fun clearPhysicsGeometryCache() {
        val jobs: List<Deferred<Result<List<MeshFace>>>>
        synchronized(decodedPhysicsLruLock) {
            jobs = ArrayList(decodedPhysics.values)
            decodedPhysics.clear()
            decodedPhysicsLru.clear()
            decodedPhysicsLruBytes = 0L
            physicsDecodeFailures.clear()
        }
        for (d in jobs) {
            if (!d.isCompleted) d.cancel()
        }
    }

    private fun trackPhysicsDecodedKey(
        key: Pair<UUID, String>,
        owner: Deferred<Result<List<MeshFace>>>,
        faces: List<MeshFace>,
        reqGen: Long,
    ): Boolean {
        if (maxPhysicsEntries <= 0 && maxPhysicsCacheBytes <= 0L) {
            return generation.get() == reqGen && downloads.physicsOverlayEnabled
        }
        val estimatedBytes = estimateMeshFacesBytes(faces)
        synchronized(decodedPhysicsLruLock) {
            if (generation.get() != reqGen || !downloads.physicsOverlayEnabled) return false
            if (decodedPhysics[key] !== owner) return true
            decodedPhysicsLru.remove(key)?.let { previous ->
                decodedPhysicsLruBytes = (decodedPhysicsLruBytes - previous.bytes).coerceAtLeast(0L)
            }
            decodedPhysicsLru[key] = TrackedPhysicsDecode(owner, estimatedBytes)
            decodedPhysicsLruBytes += estimatedBytes
            evictPhysicsToLimitsLocked(protectedKey = key)
        }
        return generation.get() == reqGen && downloads.physicsOverlayEnabled
    }

    private fun evictPhysicsToLimitsLocked(protectedKey: Pair<UUID, String>? = null) {
        val it = decodedPhysicsLru.entries.iterator()
        while (it.hasNext() && (
                (maxPhysicsEntries > 0 && decodedPhysicsLru.size > maxPhysicsEntries) ||
                    (maxPhysicsCacheBytes > 0L && decodedPhysicsLru.size > 1 && decodedPhysicsLruBytes > maxPhysicsCacheBytes)
                )
        ) {
            val entry = it.next()
            if (entry.key == protectedKey) continue
            decodedPhysicsLruBytes = (decodedPhysicsLruBytes - entry.value.bytes).coerceAtLeast(0L)
            val _ = decodedPhysics.remove(entry.key, entry.value.owner)
            it.remove()
        }
    }

    private fun recordPhysicsDecodeFailure(
        key: Pair<UUID, String>,
        err: Throwable,
        reqGen: Long,
    ) {
        if (!FailureTombstone.isCacheable(err)) return
        synchronized(decodedPhysicsLruLock) {
            if (generation.get() == reqGen && downloads.physicsOverlayEnabled) {
                val _ = physicsDecodeFailures.record(key, err)
            }
        }
    }

    /** True while 3D mesh HTTP downloads are paused (e.g. Pocket 3D-Off mode). */
    val sceneFetchPaused: Boolean
        get() = downloads.downloadsPaused

    /**
     * Pause or resume new 3D mesh HTTP downloads at runtime without altering capability URLs or
     * recording negative-cache failures.
     */
    fun setSceneFetchPaused(paused: Boolean) {
        downloads.setDownloadsPaused(paused)
    }

    private class MeshMetadata(
        val triangleCount: Int,
        val faceCount: Int,
        val isHeadRigged: Boolean,
        val isRigged: Boolean,
        val occluderProxyBox: MeshOccluderProxyBox?,
    )

    private val metadataCeiling: Int = maxMetadataEntries.coerceAtLeast(1)

    private class InFlightDecode(
        val deferred: Deferred<Result<LlMesh.Decoded>>,
        val priorityToken: PriorityToken<MeshRequestPriority>,
    ) {
        val activeExecutionCount = AtomicInteger(0)
        private val demandLock = Any()
        private val ownerIds = HashSet<Long>(2)
        private var anonymousCallers = 0

        val isInActiveExecution: Boolean
            get() = activeExecutionCount.get() > 0

        fun recordDemand(ownerId: Long?) {
            synchronized(demandLock) {
                if (ownerId != null) {
                    val _ = ownerIds.add(ownerId)
                } else {
                    anonymousCallers++
                }
            }
        }

        /** Removes one caller's demand; returns true when no live callers or owners remain. */
        fun releaseDemand(ownerId: Long?): Boolean = synchronized(demandLock) {
            if (ownerId != null) {
                val _ = ownerIds.remove(ownerId)
            } else if (anonymousCallers > 0) {
                anonymousCallers--
            }
            ownerIds.isEmpty() && anonymousCallers == 0
        }
    }

    /** Decoded meshes, one job per (id, normalized LOD); null LOD resolves to [DEFAULT_LOD]. */
    private val decoded = ConcurrentHashMap<Pair<UUID, String>, Deferred<Result<LlMesh.Decoded>>>()
    private val inFlightDecodes = ConcurrentHashMap<Pair<UUID, String>, InFlightDecode>()
    private val decodeFailures = BoundedFailureCache<Pair<UUID, String>>(
        maxEntries = maxFailureEntries,
        clock = clock,
        retryAfterMs = retryAfterMs,
    )
    private val metadata = ConcurrentHashMap<UUID, MeshMetadata>()
    private val decodedLruLock = Any()
    private data class TrackedDecode(
        val owner: Deferred<Result<LlMesh.Decoded>>,
        val bytes: Long,
    )

    private val decodedLru = LinkedHashMap<Pair<UUID, String>, TrackedDecode>(64, 0.75f, true)
    private val metadataLru = LinkedHashMap<UUID, MeshMetadata>(64, 0.75f, true)
    private var decodedLruBytes: Long = 0L
    private val generation = AtomicLong(0L)
    private val decodeCompletionCounter = AtomicLong(0L)
    private val _decodeCompletionRevision = MutableStateFlow(0L)
    private val decodeTelemetry = AssetTelemetryCounters()

    /** Snapshot of mesh cache hits, misses, HTTP errors, active HTTP requests, and decode latency. */
    fun telemetrySnapshot(): AssetFetcherTelemetry = downloads.telemetrySnapshotWithDecode(decodeTelemetry)

    /** Monotonic version incremented whenever a mesh asset's cached triangle count, face count, or head-rigged metadata is populated, updated, or cleared. */
    val decodeCompletionVersion: Long get() = decodeCompletionCounter.get()

    /** Observable revision incremented alongside [decodeCompletionVersion] for Compose UI consumers. */
    val decodeCompletionRevision: StateFlow<Long> = _decodeCompletionRevision.asStateFlow()

    /**
     * Non-blocking, allocation-free lookup of the cached decoded triangle count for mesh asset [id],
     * or `null` while no LOD of the asset has finished decoding. Never triggers synchronous decoding.
     */
    fun peekTriangleCount(id: UUID): Int? = if (isNullUuid(id)) null else metadata[id]?.triangleCount

    /**
     * Non-blocking, allocation-free lookup of the cached decoded face count for mesh asset [id],
     * or `null` while no LOD of the asset has finished decoding. Never triggers synchronous decoding.
     */
    fun peekFaceCount(id: UUID): Int? = if (isNullUuid(id)) null else metadata[id]?.faceCount

    /**
     * Non-blocking, allocation-free lookup of whether decoded mesh asset [id] is a rigged
     * head-region mesh (`LlMesh.Decoded.isRiggedHeadRegion`), or `false` while undecoded.
     * Never triggers synchronous decoding.
     */
    fun peekIsHeadRigged(id: UUID): Boolean = !isNullUuid(id) && metadata[id]?.isHeadRigged == true

    /**
     * Non-blocking, allocation-free lookup of whether decoded mesh asset [id] carries skin weights
     * (`skin != null && faces.any { it.isRigged }`), or `false` while undecoded.
     * Never triggers synchronous decoding.
     */
    fun peekIsRigged(id: UUID): Boolean = !isNullUuid(id) && metadata[id]?.isRigged == true

    /**
     * Non-blocking, allocation-free lookup of the conservative inscribed occluder proxy box for
     * closed, solid, non-rigged mesh asset [id], or `null` if undecoded, rigged, or non-solid.
     * Never triggers synchronous decoding or network fetches.
     */
    fun peekOccluderProxyBox(id: UUID): MeshOccluderProxyBox? = if (isNullUuid(id)) null else metadata[id]?.occluderProxyBox

    fun recordDecodedMeshForTest(id: UUID, mesh: LlMesh.Decoded) {
        if (isNullUuid(id)) return
        recordDecodedMesh(id, mesh, generation.get())
    }

    internal val decodedCacheBytes: Long get() = synchronized(decodedLruLock) { decodedLruBytes }
    internal val decodedCacheEntryCount: Int get() = synchronized(decodedLruLock) { decodedLru.size }
    internal val decodedMapEntryCount: Int get() = decoded.size
    internal val decodeFailureEntryCount: Int get() = decodeFailures.size
    internal val metadataEntryCount: Int get() = metadata.size

    private fun normalizeLod(preferredLod: String?): String = preferredLod ?: DEFAULT_LOD

    // The null UUID names no mesh (CapabilityAssetCache and SoundFetcher
    // already fail closed on it), and neither do the blank/invisible/
    // default-avatar/BoM texture sentinels MaterialFetcher refuses: a
    // mesh slot carrying one
    // (corrupt or hand-edited prim data) has no mesh asset to fetch. Never
    // fetch ?mesh_id=<sentinel>, cache a decode/failure/metadata entry for
    // it, or serve a poisoned one.
    private fun isNullUuid(id: UUID): Boolean = (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) ||
        id == FaceAppearance.BLANK_ID ||
        AvatarTextureSlots.isInvisibleTexture(id) ||
        id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
        AvatarTextureSlots.isBomSentinel(id)

    private fun isCustomDecoder(): Boolean = meshDecoder !== defaultMeshDecoder

    private fun decodePayload(
        payload: MeshSlicePayload,
        requestedLod: String?,
        maxInflated: Int,
    ): LlMesh.Decoded = when (payload) {
        is MeshSlicePayload.OpaqueFullBody -> meshDecoder(payload.bytes, requestedLod, maxInflated)

        is MeshSlicePayload.Sliced -> {
            val decoder = meshDecoder
            if (decoder === defaultMeshDecoder) {
                LlMesh.decodeSlice(
                    lod = payload.resolvedLod,
                    lodSliceBytes = payload.lodBytes,
                    skinSliceBytes = payload.skinBytes,
                    declaredSkin = payload.header.hasSkin,
                    maxInflatedBytes = maxInflated,
                )
            } else {
                val synthetic = assembleSyntheticLlMesh(
                    lod = payload.resolvedLod,
                    lodBytes = payload.lodBytes,
                    skinBytes = payload.skinBytes,
                )
                decoder(synthetic, requestedLod, maxInflated)
            }
        }
    }

    /**
     * Pure cache-only probe: returns an already-decoded mesh at [preferredLod] (defaulting `null`
     * to [DEFAULT_LOD]) without triggering decoding or mutating [decodedLru].
     */
    fun peekCached(id: UUID, preferredLod: String? = null): LlMesh.Decoded? {
        if (isNullUuid(id)) return null
        val reqGen = generation.get()
        val key = id to normalizeLod(preferredLod)
        val done = decoded[key] ?: return null
        if (done.isCancelled) {
            val _ = decoded.remove(key, done)
            return null
        }
        val value = done.completedValueOrNull() ?: return null
        return if (generation.get() == reqGen) value else null
    }

    /**
     * The decoded mesh at the requested LOD if it has arrived, null while pending, failed or unavailable.
     * Note: decodes synchronously on a cache miss when raw bytes are already downloaded; production
     * render, UI, picking, and diagnostics paths should use [peekNonBlocking] or [peekCached].
     */
    fun peek(id: UUID, preferredLod: String? = null): LlMesh.Decoded? {
        if (isNullUuid(id)) return null
        val normalizedLod = normalizeLod(preferredLod)
        val key = id to normalizedLod
        val done = decoded[key]
        if (done != null) {
            if (done.isCancelled) {
                val _ = decoded.remove(key, done)
            } else {
                val value = done.completedValueOrNull()
                if (value != null) {
                    synchronized(decodedLruLock) { val _ = decodedLru[key] }
                }
                return value
            }
        }
        if (decodeFailures.contains(key)) return null
        // No decode job yet: if the slice bytes already landed in RAM, decode them synchronously.
        val reqGen = generation.get()
        val expectedDirGen = diskCache?.dirGeneration()
        val payload = downloads.peekReadyPayload(id, normalizedLod) ?: return null
        if (generation.get() != reqGen) return null
        val decodeStartNs = System.nanoTime()
        val result = runCatching {
            app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.MeshDecode") {
                decodePayload(payload, normalizedLod, maxInflatedBytes)
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
        if (result.isSuccess) decodeTelemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
        if (generation.get() != reqGen) return null
        val decodedMesh = result.getOrNull()
        if (decodedMesh == null) {
            result.exceptionOrNull()?.let { err ->
                recordDecodeFailure(key, err, reqGen, expectedDirGen)
            }
            return null
        }
        val entry = CompletableDeferred(result)
        if (decoded.putIfAbsent(key, entry) == null) {
            if (generation.get() != reqGen) {
                val _ = decoded.remove(key, entry)
                return null
            }
            if (!trackDecodedKey(key, entry, decodedMesh, reqGen)) {
                val _ = decoded.remove(key, entry)
                return null
            }
        }
        if (generation.get() != reqGen) return null
        recordDecodedMesh(id, decodedMesh, reqGen)
        return if (generation.get() == reqGen) decodedMesh else null
    }

    private class DecodeJobRegistration(
        val deferred: Deferred<Result<LlMesh.Decoded>>,
        val reusedPrior: Boolean,
    )

    private fun launchLazyDecodeJob(
        id: UUID,
        normalizedLod: String,
        key: Pair<UUID, String>,
        reqGen: Long,
        expectedDirGen: Long?,
        priority: MeshRequestPriority,
        ownerId: Long?,
        allowDiskRecovery: Boolean,
        loadPayload: suspend (
            bypassDisk: Boolean,
            priorityToken: PriorityToken<MeshRequestPriority>,
            onActiveHttpChanged: (Boolean) -> Unit,
        ) -> Result<MeshSlicePayload>,
    ): DecodeJobRegistration {
        val priorityToken = PriorityToken(priority)
        lateinit var job: Deferred<Result<LlMesh.Decoded>>
        lateinit var inFlight: InFlightDecode
        val onActiveHttpChanged: (Boolean) -> Unit = { active ->
            if (active) {
                inFlight.activeExecutionCount.incrementAndGet()
            } else {
                inFlight.activeExecutionCount.decrementAndGet()
            }
        }
        job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            if (generation.get() != reqGen) throw CancellationException("MeshFetcher reset for grid switch")
            var currentPayload = loadPayload(false, priorityToken, onActiveHttpChanged).getOrElse { err ->
                if (err is CancellationException) throw err
                val _ = decoded.remove(key, job)
                return@async Result.failure(err)
            }
            if (generation.get() != reqGen) throw CancellationException("MeshFetcher reset for grid switch")

            suspend fun decodeOnce(payload: MeshSlicePayload): Result<LlMesh.Decoded> = decodeGate.withPermit(priorityToken) {
                if (generation.get() != reqGen) throw CancellationException("MeshFetcher reset for grid switch")
                inFlight.activeExecutionCount.incrementAndGet()
                try {
                    val decodeStartNs = System.nanoTime()
                    val res = runCatching {
                        app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.MeshDecode") {
                            decodePayload(payload, normalizedLod, maxInflatedBytes)
                        }
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                    }
                    if (res.isSuccess) decodeTelemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                    res
                } finally {
                    inFlight.activeExecutionCount.decrementAndGet()
                }
            }

            var result = decodeOnce(currentPayload)

            // Disk-sourced decode failure: evict corrupted RAM + disk slice keys and refetch once from network.
            if (result.isFailure && allowDiskRecovery) {
                val sliced = currentPayload as? MeshSlicePayload.Sliced
                if (sliced != null && sliced.anyFromDisk) {
                    downloads.evictCorruptedSlices(
                        id = id,
                        lod = sliced.resolvedLod,
                        evictHeader = sliced.headerFromDisk,
                        evictSkin = sliced.skinFromDisk,
                        expectedDirGeneration = expectedDirGen,
                    )
                    if (generation.get() != reqGen) throw CancellationException("MeshFetcher reset for grid switch")
                    val refetched = loadPayload(true, priorityToken, onActiveHttpChanged)
                    val freshPayload = refetched.getOrNull()
                    if (freshPayload != null) {
                        currentPayload = freshPayload
                        result = decodeOnce(freshPayload)
                    } else {
                        refetched.exceptionOrNull()?.let { err ->
                            if (err is CancellationException) throw err
                            if (err !is app.linkpoint.core.net.NoCapabilityException) {
                                result = Result.failure(err)
                            }
                        }
                    }
                }
            }

            if (generation.get() != reqGen) throw CancellationException("MeshFetcher reset for grid switch")
            val mesh = result.getOrNull()
            if (mesh != null) {
                val sliced = currentPayload as? MeshSlicePayload.Sliced
                if (sliced != null) {
                    downloads.persistValidatedSlices(
                        id = id,
                        payload = sliced,
                        persistSkin = mesh.skin != null,
                    )
                }
                if (generation.get() != reqGen) throw CancellationException("MeshFetcher reset for grid switch")
                if (!trackDecodedKey(key, job, mesh, reqGen)) {
                    throw CancellationException("MeshFetcher reset for grid switch")
                }
                recordDecodedMesh(id, mesh, reqGen)
            } else {
                result.exceptionOrNull()?.let { err ->
                    recordDecodeFailure(key, err, reqGen, expectedDirGen)
                }
                val _ = decoded.remove(key, job)
            }
            result
        }
        inFlight = InFlightDecode(job, priorityToken).apply { recordDemand(ownerId) }
        val prior = decoded.putIfAbsent(key, job)
        if (prior != null) {
            job.cancel()
            promoteExistingInFlight(key, prior, id, normalizedLod, priority, ownerId)
            prior.start()
            return DecodeJobRegistration(deferred = prior, reusedPrior = true)
        }
        inFlightDecodes[key] = inFlight
        if (generation.get() != reqGen) {
            val _ = inFlightDecodes.remove(key, inFlight)
            val _ = decoded.remove(key, job)
            job.cancel()
            return DecodeJobRegistration(deferred = job, reusedPrior = false)
        }
        job.invokeOnCompletion { cause ->
            val _ = inFlightDecodes.remove(key, inFlight)
            if (cause != null) {
                synchronized(decodedLruLock) {
                    val _ = decoded.remove(key, job)
                    val tracked = decodedLru[key]
                    if (tracked?.owner === job) {
                        val _ = decodedLru.remove(key)
                        decodedLruBytes = (decodedLruBytes - tracked.bytes).coerceAtLeast(0L)
                    }
                }
            }
        }
        job.start()
        return DecodeJobRegistration(deferred = job, reusedPrior = false)
    }

    private fun promoteExistingInFlight(
        key: Pair<UUID, String>,
        existing: Deferred<Result<LlMesh.Decoded>>,
        id: UUID,
        normalizedLod: String,
        priority: MeshRequestPriority,
        ownerId: Long?,
    ) {
        inFlightDecodes[key]?.let { entry ->
            if (entry.deferred === existing) {
                entry.recordDemand(ownerId)
                entry.priorityToken.promote(priority)
            }
        }
        downloads.promoteInFlight(id, normalizedLod, priority)
    }

    /**
     * Non-blocking render-thread peek (Aurora-Viewer streaming): returns an already-decoded LOD
     * immediately, or kicks off an asynchronous `Dispatchers.Default` decode gated by the tier
     * decode semaphore when raw slice bytes have already landed in RAM without ever stalling the
     * UI/GL frame thread.
     */
    fun peekNonBlocking(
        id: UUID,
        preferredLod: String? = null,
        highPriority: Boolean = false,
    ): LlMesh.Decoded? = peekNonBlocking(
        id = id,
        preferredLod = preferredLod,
        priority = MeshRequestPriority.fromHighPriority(highPriority),
    )

    /**
     * Priority-aware non-blocking render-thread peek.
     */
    fun peekNonBlocking(
        id: UUID,
        preferredLod: String? = null,
        priority: MeshRequestPriority,
        ownerId: Long? = null,
    ): LlMesh.Decoded? {
        if (isNullUuid(id)) return null
        val normalizedLod = normalizeLod(preferredLod)
        if (LocalMeshRegistry.isLocalMeshId(id)) {
            return localMeshResolver(id, normalizedLod)
        }
        val key = id to normalizedLod
        val done = decoded[key]
        if (done != null) {
            if (done.isCancelled) {
                val _ = decoded.remove(key, done)
            } else {
                val value = done.completedValueOrNull()
                if (value != null) {
                    synchronized(decodedLruLock) { val _ = decodedLru[key] }
                } else if (done.completedFailureOrNull() == null) {
                    promoteExistingInFlight(key, done, id, normalizedLod, priority, ownerId)
                }
                return value
            }
        }
        if (decodeFailures.contains(key)) return null
        val reqGen = generation.get()
        val expectedDirGen = diskCache?.dirGeneration()
        val payload = downloads.peekReadyPayload(id, normalizedLod) ?: return null
        if (generation.get() != reqGen) return null
        val registration = launchLazyDecodeJob(
            id = id,
            normalizedLod = normalizedLod,
            key = key,
            reqGen = reqGen,
            expectedDirGen = expectedDirGen,
            priority = priority,
            ownerId = ownerId,
            allowDiskRecovery = false,
            loadPayload = { _, _, _ -> Result.success(payload) },
        )
        return if (registration.reusedPrior) registration.deferred.completedValueOrNull() else null
    }

    /**
     * Start (or join) the download and background LOD decode.
     * Set [highPriority] = true for self/nearby avatars and worn attachments so they stream ahead
     * of distant scenery.
     */
    fun request(
        id: UUID,
        preferredLod: String? = null,
        highPriority: Boolean = false,
        forceRetry: Boolean = false,
    ): Deferred<Result<LlMesh.Decoded>>? = request(
        id = id,
        preferredLod = preferredLod,
        priority = MeshRequestPriority.fromHighPriority(highPriority),
        forceRetry = forceRetry,
        ownerId = null,
    )

    /**
     * Start (or join) the download and background LOD decode with a continuous [priority] key.
     * Coalesced joins immediately promote queued download and decode gate tokens.
     */
    fun request(
        id: UUID,
        preferredLod: String? = null,
        priority: MeshRequestPriority,
        forceRetry: Boolean = false,
        ownerId: Long? = null,
    ): Deferred<Result<LlMesh.Decoded>>? {
        if (isNullUuid(id)) return null
        val normalizedLod = normalizeLod(preferredLod)
        if (LocalMeshRegistry.isLocalMeshId(id)) {
            val localDecoded = localMeshResolver(id, normalizedLod) ?: return null
            return CompletableDeferred(Result.success(localDecoded))
        }
        val reqGen = generation.get()
        val downloadGen = downloads.currentGeneration()
        val expectedDirGen = diskCache?.dirGeneration()
        val key = id to normalizedLod
        decoded[key]?.let { existing ->
            if (existing.isCancelled) {
                val _ = decoded.remove(key, existing)
            } else if (existing.completedValueOrNull() != null) {
                existing.start()
                decodeTelemetry.recordRamHit()
                synchronized(decodedLruLock) { val _ = decodedLru[key] }
                return existing
            } else if (existing.completedFailureOrNull() == null) {
                promoteExistingInFlight(key, existing, id, normalizedLod, priority, ownerId)
                existing.start()
                decodeTelemetry.recordCoalescedJoin()
                return existing
            } else {
                val _ = decoded.remove(key, existing)
            }
        }
        decodeFailures.get(key)?.let { err ->
            if (!forceRetry) {
                return CompletableDeferred(Result.failure(err))
            }
            decodeFailures.remove(key)
        }
        downloads.activeFailureForRequest(id, forceRetry = forceRetry)?.let { err ->
            return CompletableDeferred(Result.failure(err))
        }
        if ((downloads.downloadsPaused || !downloads.hasCapabilityOrDisk()) && downloads.peekReadyPayload(id, normalizedLod) == null) {
            return null
        }
        if (generation.get() != reqGen) {
            return CompletableDeferred<Result<LlMesh.Decoded>>().apply {
                cancel(CancellationException("MeshFetcher reset for grid switch"))
            }
        }
        val registration = launchLazyDecodeJob(
            id = id,
            normalizedLod = normalizedLod,
            key = key,
            reqGen = reqGen,
            expectedDirGen = expectedDirGen,
            priority = priority,
            ownerId = ownerId,
            allowDiskRecovery = true,
            loadPayload = { bypassDisk, token, onActiveHttpChanged ->
                downloads.fetchForLod(
                    id = id,
                    preferredLod = normalizedLod,
                    forceRetry = forceRetry || bypassDisk,
                    bypassDisk = bypassDisk,
                    allowOpaqueBody = isCustomDecoder(),
                    expectedGen = downloadGen,
                    priority = token.priority,
                    priorityToken = token,
                    onActiveHttpChanged = onActiveHttpChanged,
                )
            },
        )
        if (registration.reusedPrior) {
            decodeTelemetry.recordCoalescedJoin()
        }
        return registration.deferred
    }

    /**
     * Cancels queued, not-yet-started download or decode work for `(id, preferredLod)` when no
     * other live caller or [ownerId] still needs it.
     *
     * Never blocks the caller, never fails other live callers sharing `(id, preferredLod)`, and
     * never cancels HTTP I/O or decode work that has already acquired a permit and begun executing.
     */
    fun cancelQueued(
        id: UUID,
        preferredLod: String? = null,
        ownerId: Long? = null,
    ): Boolean {
        if (isNullUuid(id) || LocalMeshRegistry.isLocalMeshId(id)) return false
        val key = id to normalizeLod(preferredLod)
        val inFlight = inFlightDecodes[key] ?: return false
        if (inFlight.deferred.isCompleted) return false
        if (!inFlight.releaseDemand(ownerId)) return false
        if (inFlight.isInActiveExecution || inFlight.deferred.isCompleted) return false
        val _ = inFlightDecodes.remove(key, inFlight)
        val _ = decoded.remove(key, inFlight.deferred)
        downloads.cancelQueuedIfUnshared(id, key.second)
        inFlight.deferred.cancel(CancellationException("Queued mesh request cancelled"))
        return true
    }

    fun failure(id: UUID): Throwable? {
        if (isNullUuid(id) || LocalMeshRegistry.isLocalMeshId(id)) return null
        return decoded.entries.firstNotNullOfOrNull { if (it.key.first == id) it.value.completedFailureOrNull() else null }
            ?: decodeFailures.firstMatching { it.first == id }
            ?: downloads.failure(id)
    }

    /** Snapshot of all currently decoded LLMesh assets in memory, keyed by mesh asset UUID. */
    fun loadedMeshes(): Map<UUID, LlMesh.Decoded> {
        val reqGen = generation.get()
        val result = LinkedHashMap<UUID, LlMesh.Decoded>()
        for ((key, deferred) in decoded.entries) {
            // Legacy poisoned entry: a sentinel id never names a mesh,
            // so never serve it in the snapshot either.
            if (isNullUuid(key.first)) continue
            val value = deferred.completedValueOrNull()
            if (value != null && !result.containsKey(key.first)) {
                result[key.first] = value
            }
        }
        for (id in downloads.completedRamIds()) {
            if (isNullUuid(id)) continue
            if (generation.get() != reqGen) break
            if (!result.containsKey(id)) {
                val payload = downloads.peekReadyPayload(id, DEFAULT_LOD) ?: continue
                val decodeStartNs = System.nanoTime()
                val decodeResult = runCatching {
                    app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.MeshDecode") {
                        decodePayload(payload, null, maxInflatedBytes)
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                }
                val dec = decodeResult.getOrNull() ?: continue
                decodeTelemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                if (generation.get() != reqGen) break
                val key = id to normalizeLod(null)
                val entry = CompletableDeferred(Result.success(dec))
                if (decoded.putIfAbsent(key, entry) == null) {
                    if (generation.get() != reqGen) {
                        val _ = decoded.remove(key, entry)
                        break
                    }
                    if (!trackDecodedKey(key, entry, dec, reqGen)) {
                        val _ = decoded.remove(key, entry)
                        break
                    }
                }
                if (generation.get() != reqGen) break
                recordDecodedMesh(id, dec, reqGen)
                result[id] = dec
            }
        }
        return if (generation.get() == reqGen) result else emptyMap()
    }

    /**
     * Update download/decode concurrency, HTTP payload size, and inflated mesh block limits live
     * after runtime device-tier reclassification without cancelling in-flight requests.
     */
    fun updateTierLimits(tier: AssetStreamingTier) {
        downloads.updateLimits(
            maxConcurrent = tier.meshMaxConcurrent,
            maxPriorityConcurrent = tier.meshMaxPriorityConcurrent,
            maxResponseBytes = tier.meshMaxResponseBytes,
        )
        decodeGate.updateLimit(
            newLimit = tier.meshMaxDecodeConcurrent,
            newReservedHighPriorityPermits = tier.meshMaxPriorityDecodeConcurrent,
        )
        _maxInflatedBytes = tier.meshMaxInflatedBytes.coerceAtLeast(1)
    }

    /**
     * Applies a runtime download/decode concurrency ceiling (e.g. under Cellular Data Saver or
     * thermal step-down) without mutating cached budgets or cancelling in-flight requests.
     */
    fun updateRuntimeConcurrencyLimits(
        maxConcurrent: Int,
        maxDecodeConcurrent: Int,
        maxPriorityConcurrent: Int = (maxConcurrent / 2).coerceAtLeast(1),
        maxPriorityDecodeConcurrent: Int = minOf(maxDecodeConcurrent, this.maxPriorityDecodeConcurrent).coerceAtLeast(1),
    ) {
        val safeMaxConcurrent = maxConcurrent.coerceAtLeast(1)
        val safeMaxDecode = maxDecodeConcurrent.coerceAtLeast(1)
        downloads.updateLimits(
            maxConcurrent = safeMaxConcurrent,
            maxPriorityConcurrent = maxPriorityConcurrent.coerceIn(1, safeMaxConcurrent),
            maxResponseBytes = this.maxResponseBytes,
        )
        decodeGate.updateLimit(
            newLimit = safeMaxDecode,
            newReservedHighPriorityPermits = maxPriorityDecodeConcurrent.coerceIn(1, safeMaxDecode),
        )
    }

    /** Update raw byte, decoded entry/byte, and physics entry/byte ceilings and immediately evict excess completed meshes. */
    fun updateCacheLimits(
        maxRawCacheBytes: Long,
        maxDecodedEntries: Int,
        maxDecodedCacheBytes: Long = this.maxDecodedCacheBytes,
        maxPhysicsEntries: Int = this.maxPhysicsEntries,
        maxPhysicsCacheBytes: Long = this.maxPhysicsCacheBytes,
    ) {
        downloads.updateMaxCachedBytes(maxRawCacheBytes)
        val clampedDecoded = maxDecodedEntries.coerceAtLeast(1)
        val clampedDecodedBytes = maxDecodedCacheBytes.coerceAtLeast(0L)
        val clampedPhysics = maxPhysicsEntries.coerceAtLeast(1)
        val clampedPhysicsBytes = maxPhysicsCacheBytes.coerceAtLeast(0L)
        this.maxDecodedEntries = clampedDecoded
        this.maxDecodedCacheBytes = clampedDecodedBytes
        this.maxPhysicsEntries = clampedPhysics
        this.maxPhysicsCacheBytes = clampedPhysicsBytes
        synchronized(decodedLruLock) {
            evictDecodedToLimitsLocked()
            decodeFailures.clear()
            pruneInactiveMetadataLocked()
        }
        synchronized(decodedPhysicsLruLock) {
            evictPhysicsToLimitsLocked()
            physicsDecodeFailures.clear()
        }
    }

    /** Drop completed raw and decoded meshes from RAM under OS memory pressure. */
    fun trimMemory() = trimMemory(MemoryTrimTier.AGGRESSIVE)

    /**
     * Tier-aware mesh RAM trim (in-flight downloads/decodes and disk cache payloads are preserved).
     *
     * - [MemoryTrimTier.MODERATE]: no-op.
     * - [MemoryTrimTier.NORMAL]: evict oldest completed raw, decoded, and physics entries down to
     *   50% of their configured ceilings while retaining hot entries and failure cooldowns.
     * - [MemoryTrimTier.AGGRESSIVE]: evict all completed raw, decoded, and physics entries as today.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        when (tier) {
            MemoryTrimTier.MODERATE -> return

            MemoryTrimTier.NORMAL -> {
                downloads.trimMemory(MemoryTrimTier.NORMAL)
                val targetPhysicsEntries = maxPhysicsEntries / 2
                val targetPhysicsBytes = maxPhysicsCacheBytes / 2L
                synchronized(decodedPhysicsLruLock) {
                    val it = decodedPhysicsLru.entries.iterator()
                    while (it.hasNext() && (
                            (maxPhysicsEntries > 0 && decodedPhysicsLru.size > targetPhysicsEntries) ||
                                (maxPhysicsCacheBytes > 0L && decodedPhysicsLruBytes > targetPhysicsBytes)
                            )
                    ) {
                        val entry = it.next()
                        decodedPhysicsLruBytes = (decodedPhysicsLruBytes - entry.value.bytes).coerceAtLeast(0L)
                        val _ = decodedPhysics.remove(entry.key, entry.value.owner)
                        it.remove()
                    }
                }
                val targetDecodedEntries = maxDecodedEntries / 2
                val targetDecodedBytes = maxDecodedCacheBytes / 2L
                synchronized(decodedLruLock) {
                    val it = decodedLru.entries.iterator()
                    while (it.hasNext() && (
                            (maxDecodedEntries > 0 && decodedLru.size > targetDecodedEntries) ||
                                (maxDecodedCacheBytes > 0L && decodedLruBytes > targetDecodedBytes)
                            )
                    ) {
                        val entry = it.next()
                        decodedLruBytes = (decodedLruBytes - entry.value.bytes).coerceAtLeast(0L)
                        val _ = decoded.remove(entry.key, entry.value.owner)
                        it.remove()
                    }
                    pruneInactiveMetadataLocked()
                }
            }

            MemoryTrimTier.AGGRESSIVE -> {
                downloads.trimMemory(MemoryTrimTier.AGGRESSIVE)
                clearPhysicsGeometryCache()
                var clearedMetadata = false
                synchronized(decodedLruLock) {
                    // A job has already allocated its mesh when tracked, but its Deferred may not be
                    // complete until metadata publication returns. Detach that exact cache owner
                    // without cancelling the caller's request or genuinely in-flight untracked decodes.
                    for ((key, tracked) in decodedLru) {
                        val _ = decoded.remove(key, tracked.owner)
                    }
                    decodedLru.clear()
                    decodedLruBytes = 0L
                    for ((key, deferred) in decoded.entries) {
                        if (deferred.completedValueOrNull() != null) {
                            val _ = decoded.remove(key, deferred)
                        }
                    }
                    decodeFailures.clear()
                    if (metadataLru.isNotEmpty() || metadata.isNotEmpty()) {
                        clearedMetadata = true
                        metadataLru.clear()
                        metadata.clear()
                    }
                }
                if (clearedMetadata) {
                    _decodeCompletionRevision.value = decodeCompletionCounter.incrementAndGet()
                }
            }
        }
    }

    private fun trackDecodedKey(
        key: Pair<UUID, String>,
        owner: Deferred<Result<LlMesh.Decoded>>,
        mesh: LlMesh.Decoded,
        reqGen: Long,
    ): Boolean {
        if (maxDecodedEntries <= 0 && maxDecodedCacheBytes <= 0L) return generation.get() == reqGen
        val estimatedBytes = estimateDecodedMeshBytes(mesh)
        synchronized(decodedLruLock) {
            if (generation.get() != reqGen) return false
            // A completed synchronous decode can be detached by trim before tracking.
            // It still supplies valid data to its caller, but must not create phantom accounting.
            if (decoded[key] !== owner) return true
            decodedLru.remove(key)?.let { previous ->
                decodedLruBytes = (decodedLruBytes - previous.bytes).coerceAtLeast(0L)
            }
            decodedLru[key] = TrackedDecode(owner, estimatedBytes)
            decodedLruBytes += estimatedBytes
            evictDecodedToLimitsLocked(protectedKey = key)
        }
        return generation.get() == reqGen
    }

    private fun evictDecodedToLimitsLocked(protectedKey: Pair<UUID, String>? = null) {
        val it = decodedLru.entries.iterator()
        while (it.hasNext() && (
                (maxDecodedEntries > 0 && decodedLru.size > maxDecodedEntries) ||
                    (maxDecodedCacheBytes > 0L && decodedLru.size > 1 && decodedLruBytes > maxDecodedCacheBytes)
                )
        ) {
            val entry = it.next()
            if (entry.key == protectedKey) continue
            decodedLruBytes = (decodedLruBytes - entry.value.bytes).coerceAtLeast(0L)
            val _ = decoded.remove(entry.key, entry.value.owner)
            it.remove()
        }
    }

    private fun recordDecodeFailure(
        key: Pair<UUID, String>,
        err: Throwable,
        reqGen: Long,
        expectedDirGeneration: Long? = null,
    ) {
        if (!FailureTombstone.isCacheable(err)) return
        synchronized(decodedLruLock) {
            if (generation.get() == reqGen) {
                val _ = decodeFailures.record(key, err)
            }
        }
        // Bytes that fail mesh decode must not stay in the RAM/disk raw cache
        // to poison every later request; the tombstone cooldown above keeps
        // the refetch from looping. (Other LODs re-download on demand.)
        if (generation.get() == reqGen) {
            downloads.evictAsync(
                key.first,
                key.second,
                expectedDirGeneration = expectedDirGeneration ?: diskCache?.dirGeneration(),
            )
        }
    }

    private fun assembleSyntheticLlMesh(
        lod: String,
        lodBytes: ByteArray,
        skinBytes: ByteArray?,
    ): ByteArray {
        val headerMap = LinkedHashMap<String, Any?>(2)
        headerMap[lod] = mapOf("offset" to 0, "size" to lodBytes.size)
        if (skinBytes != null && skinBytes.isNotEmpty()) {
            headerMap["skin"] = mapOf("offset" to lodBytes.size, "size" to skinBytes.size)
        }
        val headerBytes = app.linkpoint.core.llsd.LlsdBinary.encode(headerMap)
        return if (skinBytes != null && skinBytes.isNotEmpty()) {
            headerBytes + lodBytes + skinBytes
        } else {
            headerBytes + lodBytes
        }
    }

    private fun pruneInactiveMetadataLocked() {
        if (metadataLru.isEmpty()) return
        val activeIds = HashSet<UUID>(decodedLru.size)
        for (key in decodedLru.keys) {
            val _ = activeIds.add(key.first)
        }
        var removedAny = false
        val it = metadataLru.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.key !in activeIds) {
                it.remove()
                val _ = metadata.remove(entry.key)
                removedAny = true
            }
        }
        if (removedAny) {
            _decodeCompletionRevision.value = decodeCompletionCounter.incrementAndGet()
        }
    }

    private fun recordDecodedMesh(id: UUID, mesh: LlMesh.Decoded, reqGen: Long) {
        if (generation.get() != reqGen) return
        var tris = 0
        val faces = mesh.faces
        for (i in faces.indices) {
            tris += faces[i].indices.size / 3
        }
        val faceCount = LlMesh.faceSlotCount(faces)
        val isHeadRigged = mesh.isRiggedHeadRegion
        val isRigged = mesh.skin != null && faces.any { it.isRigged }
        val computedProxy = if (!isRigged) MeshOccluderProxyBuilder.buildConservativeInscribedBox(mesh) else null
        var updated = false
        synchronized(decodedLruLock) {
            if (generation.get() != reqGen) return
            val prev = metadataLru[id]
            val nextTris = if (prev != null) maxOf(prev.triangleCount, tris) else tris
            val nextFaces = if (prev != null) maxOf(prev.faceCount, faceCount) else faceCount
            val nextHead = (prev?.isHeadRigged == true) || isHeadRigged
            val nextRigged = (prev?.isRigged == true) || isRigged
            val nextProxy = when {
                nextRigged -> null
                prev == null -> computedProxy
                tris >= prev.triangleCount -> computedProxy
                else -> prev.occluderProxyBox
            }
            if (
                prev == null ||
                prev.triangleCount != nextTris ||
                prev.faceCount != nextFaces ||
                prev.isHeadRigged != nextHead ||
                prev.isRigged != nextRigged ||
                prev.occluderProxyBox != nextProxy
            ) {
                val next = MeshMetadata(
                    triangleCount = nextTris,
                    faceCount = nextFaces,
                    isHeadRigged = nextHead,
                    isRigged = nextRigged,
                    occluderProxyBox = nextProxy,
                )
                metadataLru[id] = next
                metadata[id] = next
                updated = true
                while (metadataLru.size > metadataCeiling) {
                    val it = metadataLru.entries.iterator()
                    if (!it.hasNext()) break
                    val eldest = it.next()
                    it.remove()
                    val _ = metadata.remove(eldest.key)
                }
            }
        }
        if (updated && generation.get() == reqGen) {
            _decodeCompletionRevision.value = decodeCompletionCounter.incrementAndGet()
        }
    }

    fun clear() {
        synchronized(decodedLruLock) {
            val _ = generation.incrementAndGet()
            decodedLru.clear()
            decodedLruBytes = 0L
            decodeFailures.clear()
            metadataLru.clear()
            metadata.clear()
        }
        downloads.clear()
        clearPhysicsGeometryCache()
        inFlightDecodes.clear()
        val snapshot = ArrayList(decoded.values)
        decoded.clear()
        _decodeCompletionRevision.value = decodeCompletionCounter.incrementAndGet()
        for (deferred in snapshot) {
            if (!deferred.isCompleted) deferred.cancel()
        }
    }

    companion object {
        const val DEFAULT_LOD: String = "high_lod"
        const val DEFAULT_MAX_CONCURRENT: Int = 6
        const val DEFAULT_MAX_PRIORITY_CONCURRENT: Int = 3
        const val DEFAULT_MAX_DECODE_CONCURRENT: Int = 4
        const val DEFAULT_MAX_PRIORITY_DECODE_CONCURRENT: Int = 2
        const val DEFAULT_MAX_RAW_MESH_CACHE_BYTES: Long = 12L * 1024 * 1024
        const val DEFAULT_MAX_DECODED_MESH_ENTRIES: Int = 192
        const val DEFAULT_MAX_DECODED_MESH_CACHE_BYTES: Long = 32L * 1024 * 1024
        const val DEFAULT_MAX_PHYSICS_MESH_ENTRIES: Int = 64
        const val DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES: Long = 8L * 1024 * 1024
        const val DEFAULT_MAX_FAILURE_ENTRIES: Int = BoundedFailureCache.DEFAULT_MAX_ENTRIES
        const val DEFAULT_MAX_METADATA_ENTRIES: Int = 1024
        const val MAX_MESH_RESPONSE_BYTES: Int = 32 * 1024 * 1024

        /** Construct a [MeshFetcher] configured with the limits of [tier]. */
        fun forStreamingTier(
            tier: AssetStreamingTier,
            http: Http,
            scope: CoroutineScope,
            capability: () -> String?,
            diskCache: DiskByteCache? = null,
            maxRawCacheBytes: Long = DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
            maxDecodedEntries: Int = DEFAULT_MAX_DECODED_MESH_ENTRIES,
            maxDecodedCacheBytes: Long = DEFAULT_MAX_DECODED_MESH_CACHE_BYTES,
            maxPhysicsEntries: Int = DEFAULT_MAX_PHYSICS_MESH_ENTRIES,
            maxPhysicsCacheBytes: Long = DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES,
            localMeshResolver: (UUID, String) -> LlMesh.Decoded? = { _, _ -> null },
        ): MeshFetcher = MeshFetcher(
            http = http,
            scope = scope,
            capability = capability,
            maxConcurrent = tier.meshMaxConcurrent,
            diskCache = diskCache,
            maxRawCacheBytes = maxRawCacheBytes,
            maxDecodedEntries = maxDecodedEntries,
            maxDecodedCacheBytes = maxDecodedCacheBytes,
            maxPhysicsEntries = maxPhysicsEntries,
            maxPhysicsCacheBytes = maxPhysicsCacheBytes,
            maxPriorityConcurrent = tier.meshMaxPriorityConcurrent,
            maxDecodeConcurrent = tier.meshMaxDecodeConcurrent,
            maxPriorityDecodeConcurrent = tier.meshMaxPriorityDecodeConcurrent,
            maxResponseBytes = tier.meshMaxResponseBytes,
            maxInflatedBytes = tier.meshMaxInflatedBytes,
            localMeshResolver = localMeshResolver,
        )

        /** Estimate JVM heap footprint of a list of decoded [MeshFace] geometry buffers. */
        fun estimateMeshFacesBytes(faces: List<MeshFace>): Long {
            var sum = 48L
            for (face in faces) {
                sum += 64L
                sum += face.positions.size.toLong() * 4L
                sum += face.normals.size.toLong() * 4L
                sum += face.uvs.size.toLong() * 4L
                sum += face.indices.size.toLong() * 4L
                sum += (face.skinJoints?.size?.toLong() ?: 0L) * 4L
                sum += (face.skinWeights?.size?.toLong() ?: 0L) * 4L
            }
            return sum
        }

        /** Estimate JVM heap footprint of a decoded LLMesh (faces + optional rig skin arrays). */
        fun estimateDecodedMeshBytes(decoded: LlMesh.Decoded): Long {
            var sum = 48L + estimateMeshFacesBytes(decoded.faces)
            val skin = decoded.skin
            if (skin != null) {
                sum += 64L
                sum += skin.bindShape.size.toLong() * 4L
                for (name in skin.jointNames) {
                    sum += 40L + name.length.toLong() * 2L
                }
                for (matrix in skin.inverseBind) {
                    sum += 16L + matrix.size.toLong() * 4L
                }
                skin.altInverseBind?.forEach { matrix ->
                    sum += 16L + matrix.size.toLong() * 4L
                }
            }
            return sum
        }
    }
}

/**
 * Downloads PBR material assets (AT_MATERIAL = 57) from the region's ViewerAsset
 * capability (`/?material_id=<uuid>`) and parses the LLSD envelope + glTF JSON
 * (design §6; spec-capture session 42: RenderMaterials is requested but never
 * consumed, so it is not the fetch route). Same shape as [MeshFetcher]; results
 * (including failures) are remembered so an asset is requested once.
 */
class MaterialFetcher(
    http: Http,
    scope: CoroutineScope,
    capability: () -> String?,
    maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    diskCache: DiskByteCache? = null,
    maxCachedBytes: Long = DEFAULT_MAX_MATERIAL_CACHE_BYTES,
    maxPriorityConcurrent: Int = (maxConcurrent / 2).coerceAtLeast(2),
    maxResponseBytes: Int = Http.DEFAULT_MAX_RESPONSE_BYTES,
    retryAfterMs: Long = 30_000L,
    clock: () -> Long = System::currentTimeMillis,
    private val localMaterialResolver: ((UUID) -> GltfMaterial?)? = null,
) {
    private val cache = CapabilityAssetCache(
        http = http,
        scope = scope,
        capability = capability,
        queryParam = "material_id",
        label = "Material",
        maxConcurrent = maxConcurrent.coerceAtLeast(1),
        headers = emptyMap(),
        timeoutMs = 60_000,
        maxResponseBytes = maxResponseBytes.coerceAtLeast(1),
        diskCache = diskCache,
        cacheKeyPrefix = "mat",
        maxCachedBytes = maxCachedBytes,
        sizeOf = ::estimateMaterialBytes,
        maxPriorityConcurrent = maxPriorityConcurrent.coerceAtLeast(1),
        retryAfterMs = retryAfterMs,
        clock = clock,
        decode = GltfMaterial::parseAsset,
    )

    val maxConcurrent: Int
        get() = cache.maxConcurrent

    val maxPriorityConcurrent: Int
        get() = cache.maxPriorityConcurrent

    val maxResponseBytes: Int
        get() = cache.maxResponseBytes

    /** Monotonic version incremented whenever a material finishes downloading or is cleared. */
    val completionVersion: Long get() = cache.completionVersion

    /** Reactive stream of [completionVersion] for UI observers (e.g. BoM hidden classic slots). */
    val completionRevision: kotlinx.coroutines.flow.StateFlow<Long> get() = cache.completionRevision

    /** Number of material downloads currently in flight. */
    val pending: Int get() = cache.pending

    /** Snapshot of material cache hits, misses, HTTP errors, active HTTP requests, and decode latency. */
    fun telemetrySnapshot(): AssetFetcherTelemetry = cache.telemetrySnapshot()

    /**
     * True for ids that can never name a glTF material asset: the null/blank
     * UUIDs, built-in invisible/default-avatar textures, and Bakes on Mesh
     * sentinels. A face
     * or terrain layer carrying one in its material slot has no material to
     * fetch; requesting it would enqueue a doomed capability download (and a
     * failure tombstone) for a sentinel. Extended-PBR and transmission/
     * thickness texture ids ride the same material, so refusing the sentinel
     * material id here covers every slot at once.
     */
    private fun isSentinelMaterialId(id: UUID): Boolean = Companion.isSentinelMaterialId(id)

    /** The parsed material if it has arrived, null while pending, failed or unavailable. */
    fun peek(id: UUID): GltfMaterial? {
        if (isSentinelMaterialId(id)) return null
        if (app.linkpoint.core.image.LocalTextureRegistry.isLocalTextureId(id)) {
            return localMaterialResolver?.invoke(id)
        }
        return cache.peek(id)
    }

    /** Start (or join) the download. Call every frame for visible material faces; it is cheap once started. */
    fun request(id: UUID, forceRetry: Boolean = false): Deferred<Result<GltfMaterial>>? {
        if (isSentinelMaterialId(id)) return null
        if (app.linkpoint.core.image.LocalTextureRegistry.isLocalTextureId(id)) {
            return null
        }
        return cache.request(id, forceRetry = forceRetry)
    }

    fun failure(id: UUID): Throwable? = if (isSentinelMaterialId(id)) null else cache.failure(id)

    /** Current in-memory material cache ceiling in bytes. */
    val maxCachedBytes: Long get() = cache.maxCachedBytes

    /**
     * Update download concurrency and HTTP response byte limits live after runtime device-tier
     * reclassification without cancelling in-flight material downloads.
     */
    fun updateTierLimits(tier: AssetStreamingTier) {
        cache.updateLimits(
            maxConcurrent = tier.materialMaxConcurrent,
            maxPriorityConcurrent = tier.materialMaxPriorityConcurrent,
            maxResponseBytes = tier.materialMaxResponseBytes,
        )
    }

    /** Update the in-memory material cache ceiling and immediately evict oldest completed entries. */
    fun updateCacheLimits(maxCachedBytes: Long) = cache.updateMaxCachedBytes(maxCachedBytes)

    /** Evict any cached material or failure tombstone for [id] so the next fetch reloads from ViewerAsset. */
    fun invalidate(id: UUID) {
        if (isSentinelMaterialId(id)) return
        cache.invalidate(id)
    }

    /**
     * Evict a single server PBR material [id] from RAM, failure caches, and glTF disk cache.
     * Skips sentinel IDs ([FaceAppearance.NULL_ID], [FaceAppearance.BLANK_ID], invisible textures,
     * BoM sentinels) and synthetic local preview IDs.
     */
    fun evict(id: UUID): Boolean = evict(listOf(id)) > 0

    /**
     * Evict targeted server PBR material [ids] from RAM, failure caches, and glTF disk cache
     * so subsequent frames re-fetch fresh material assets.
     *
     * Skips sentinel IDs ([FaceAppearance.NULL_ID], [FaceAppearance.BLANK_ID], invisible textures,
     * BoM sentinels) and synthetic [app.linkpoint.core.image.LocalTextureRegistry] UUIDs. Returns the
     * number of unique material entries evicted from RAM or failure caches.
     */
    fun evict(ids: Collection<UUID>): Int {
        if (ids.isEmpty()) return 0
        val sanitized = ArrayList<UUID>(ids.size)
        for (id in ids) {
            if (isSentinelMaterialId(id)) continue
            if (app.linkpoint.core.image.LocalTextureRegistry.isLocalTextureId(id)) continue
            val _ = sanitized.add(id)
        }
        if (sanitized.isEmpty()) return 0
        return cache.evict(sanitized)
    }

    fun trimMemory() = trimMemory(MemoryTrimTier.AGGRESSIVE)

    fun trimMemory(tier: MemoryTrimTier) = cache.trimMemory(tier)

    fun clear() = cache.clear()

    companion object {
        const val DEFAULT_MAX_CONCURRENT: Int = 4
        const val DEFAULT_MAX_PRIORITY_CONCURRENT: Int = 2
        const val DEFAULT_MAX_MATERIAL_CACHE_BYTES: Long = 4L * 1024 * 1024

        internal fun isSentinelMaterialId(id: UUID): Boolean = id == FaceAppearance.NULL_ID ||
            id == FaceAppearance.BLANK_ID ||
            AvatarTextureSlots.isInvisibleTexture(id) ||
            id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
            AvatarTextureSlots.isBomSentinel(id)

        /** Construct a [MaterialFetcher] configured with the limits of [tier]. */
        fun forStreamingTier(
            tier: AssetStreamingTier,
            http: Http,
            scope: CoroutineScope,
            capability: () -> String?,
            diskCache: DiskByteCache? = null,
            maxCachedBytes: Long = DEFAULT_MAX_MATERIAL_CACHE_BYTES,
            localMaterialResolver: ((UUID) -> GltfMaterial?)? = null,
        ): MaterialFetcher = MaterialFetcher(
            http = http,
            scope = scope,
            capability = capability,
            maxConcurrent = tier.materialMaxConcurrent,
            diskCache = diskCache,
            maxCachedBytes = maxCachedBytes,
            maxPriorityConcurrent = tier.materialMaxPriorityConcurrent,
            maxResponseBytes = tier.materialMaxResponseBytes,
            localMaterialResolver = localMaterialResolver,
        )

        internal fun estimateMaterialBytes(material: GltfMaterial): Long {
            val baseOverhead = 192L
            val textureEntries = material.textures.size * 64L
            val transformEntries = material.transforms.size * 80L
            return baseOverhead + textureEntries + transformEntries
        }
    }
}

/**
 * Downloads sculpt maps (JPEG 2000 textures) and decodes them at the small size sculpt geometry
 * needs. The decoded image is kept so the same map can be turned into geometry for any sculpt type.
 */
class SculptFetcher(
    http: Http,
    scope: CoroutineScope,
    capability: () -> String?,
    private val maxDimension: Int = 64,
    diskCache: DiskByteCache? = null,
    maxCachedBytes: Long = DEFAULT_MAX_SCULPT_CACHE_BYTES,
    maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    maxSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
    maxPriorityConcurrent: Int = (maxConcurrent / 2).coerceAtLeast(2),
    retryAfterMs: Long = 30_000L,
    clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var _maxSourcePixels: Long = maxSourcePixels.coerceAtLeast(1L)

    private val cache = CapabilityAssetCache(
        http = http,
        scope = scope,
        capability = capability,
        queryParam = "texture_id",
        label = "Sculpt map",
        maxConcurrent = maxConcurrent.coerceAtLeast(1),
        headers = mapOf("Accept" to "image/x-j2c"),
        timeoutMs = 60_000,
        maxResponseBytes = maxResponseBytes.coerceAtLeast(1),
        dispatcher = Dispatchers.Default,
        diskCache = diskCache,
        cacheKeyPrefix = "sculpt",
        maxCachedBytes = maxCachedBytes,
        sizeOf = { it.data.size.toLong() },
        maxPriorityConcurrent = maxPriorityConcurrent.coerceAtLeast(1),
        retryAfterMs = retryAfterMs,
        clock = clock,
    ) { body ->
        app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.SculptDecode") {
            val decoded = J2kDecoder.decode(
                bytes = body,
                discardLevels = J2kHeader.discardLevelsFor(body, maxDimension),
                maxSourcePixels = this.maxSourcePixels,
            )
            TextureOps.downsampleToMaxDimension(decoded, maxDimension, TextureUsage.LINEAR_DATA)
        }
    }

    val maxConcurrent: Int
        get() = cache.maxConcurrent

    val maxPriorityConcurrent: Int
        get() = cache.maxPriorityConcurrent

    val maxResponseBytes: Int
        get() = cache.maxResponseBytes

    val maxSourcePixels: Long
        get() = _maxSourcePixels

    /** Monotonic counter incremented each time a sculpt map finishes decoding. */
    val completionVersion: Long get() = cache.completionVersion

    /** Snapshot of sculpt cache hits, misses, HTTP errors, active HTTP requests, and decode latency. */
    fun telemetrySnapshot(): AssetFetcherTelemetry = cache.telemetrySnapshot()

    // Built-in invisible/default-avatar textures and Bakes on Mesh
    // sentinels can never be a sculpt map: fetching one would decode an
    // alpha/bake/placeholder texture into garbage geometry and tombstone
    // the failure. The null UUID is already refused by
    // CapabilityAssetCache; the blank texture stays fetchable because it
    // is a real texture asset.
    private fun isSentinelSculptId(id: UUID): Boolean = AvatarTextureSlots.isInvisibleTexture(id) ||
        id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
        AvatarTextureSlots.isBomSentinel(id)

    fun peek(id: UUID): J2kImage? = if (isSentinelSculptId(id)) null else cache.peek(id)

    fun failure(id: UUID): Throwable? = if (isSentinelSculptId(id)) null else cache.failure(id)

    fun request(id: UUID, forceRetry: Boolean = false): Boolean = !isSentinelSculptId(id) && cache.request(id, forceRetry = forceRetry) != null

    /** Snapshot of all currently decoded sculpt map images in memory, keyed by sculpt texture UUID. */
    fun loadedSculpts(): Map<UUID, J2kImage> = // Never serve a legacy poisoned sentinel entry the per-id
        // peek/request/failure paths would refuse.
        cache.completedEntries().filterKeys { it != FaceAppearance.NULL_ID && !isSentinelSculptId(it) }

    /** Current in-memory sculpt map cache ceiling in bytes. */
    val maxCachedBytes: Long get() = cache.maxCachedBytes

    /**
     * Update download concurrency, HTTP response byte cap, and J2K source pixel ceiling live
     * after runtime device-tier reclassification without cancelling in-flight sculpt downloads.
     */
    fun updateTierLimits(tier: AssetStreamingTier) {
        cache.updateLimits(
            maxConcurrent = tier.sculptMaxConcurrent,
            maxPriorityConcurrent = tier.sculptMaxPriorityConcurrent,
            maxResponseBytes = tier.sculptMaxResponseBytes,
        )
        _maxSourcePixels = tier.sculptMaxSourcePixels.coerceAtLeast(1L)
    }

    /** Update the in-memory sculpt cache ceiling and immediately evict oldest completed entries. */
    fun updateCacheLimits(maxCachedBytes: Long) = cache.updateMaxCachedBytes(maxCachedBytes)

    fun trimMemory() = cache.trimMemory()

    fun clear() = cache.clear()

    companion object {
        const val DEFAULT_MAX_CONCURRENT: Int = 2
        const val DEFAULT_MAX_PRIORITY_CONCURRENT: Int = 2
        const val DEFAULT_MAX_RESPONSE_BYTES: Int = 32 * 1024 * 1024
        const val DEFAULT_MAX_SCULPT_CACHE_BYTES: Long = 4L * 1024 * 1024

        /** Construct a [SculptFetcher] configured with the limits of [tier]. */
        fun forStreamingTier(
            tier: AssetStreamingTier,
            http: Http,
            scope: CoroutineScope,
            capability: () -> String?,
            maxDimension: Int = 64,
            diskCache: DiskByteCache? = null,
            maxCachedBytes: Long = DEFAULT_MAX_SCULPT_CACHE_BYTES,
        ): SculptFetcher = SculptFetcher(
            http = http,
            scope = scope,
            capability = capability,
            maxDimension = maxDimension,
            diskCache = diskCache,
            maxCachedBytes = maxCachedBytes,
            maxConcurrent = tier.sculptMaxConcurrent,
            maxResponseBytes = tier.sculptMaxResponseBytes,
            maxSourcePixels = tier.sculptMaxSourcePixels,
            maxPriorityConcurrent = tier.sculptMaxPriorityConcurrent,
        )
    }
}
