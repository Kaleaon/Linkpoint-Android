package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.Geometry
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

/**
 * Immutable build specification captured on the render thread so [BackgroundGeometryWorker] never
 * reads mutable [app.linkpoint.core.scene.SimObject], [app.linkpoint.core.scene.SceneStore], or
 * [app.linkpoint.core.terrain.Heightmap] state off-thread.
 */
sealed interface GeometryBuildSpec {
    data class Prim(
        val params: PrimParams,
        val mirrorMask: Int,
        val detail: Int,
        val scale: Vec3,
        val textures: TextureEntry?,
    ) : GeometryBuildSpec

    data class Sculpt(
        val image: J2kImage,
        val sculptType: Int,
        val mirrorMask: Int,
        val gridSize: Int,
        val scale: Vec3 = Vec3(1f, 1f, 1f),
        val textures: TextureEntry? = null,
    ) : GeometryBuildSpec

    data class FoliageTree(
        val speciesId: Int?,
        val detailTier: Int,
        val mirrorMask: Int,
    ) : GeometryBuildSpec

    data class FoliageGrass(
        val speciesId: Int?,
        val detailTier: Int,
        val mirrorMask: Int,
        val position: Vec3,
        val rotation: Quat,
        val scale: Vec3,
        val heightmapSnapshot: HeightmapSnapshot?,
    ) : GeometryBuildSpec

    data class Mesh(
        val rawFaces: List<MeshFace>,
        val mirrorMask: Int,
        val scale: Vec3 = Vec3(1f, 1f, 1f),
        val textures: TextureEntry? = null,
    ) : GeometryBuildSpec

    /** Pack already-built CPU [MeshFace]s into Filament direct buffers off the UI thread. */
    data class PackOnly(
        val faces: List<MeshFace>,
    ) : GeometryBuildSpec

    /**
     * Compact joints, optimize vertex cache, and pack bind-pose GPU-skinned rigged [MeshFace]s
     * off the UI thread from immutable decoded snapshots.
     */
    data class RiggedMesh(
        val rawFaces: List<MeshFace>,
        val skinJointCount: Int,
        val maxBones: Int,
        val compactJoints: Boolean = true,
        val jointBounds: MeshSkinner.JointBounds? = null,
    ) : GeometryBuildSpec
}

/**
 * Completed off-thread geometry build carrying pre-packed Filament direct buffers, optional
 * CPU [MeshFace]s (retained when flexible prims require `baseFlexMesh` or backend-swap pinning is active),
 * and optional compacted rigged mesh metadata for [SharedGeometryKey.RiggedMesh] entries.
 */
class ReadyPackedGeometry(
    val key: SharedGeometryKey,
    val packedFaces: List<PackedFilamentMeshFace>,
    val cpuFaces: List<MeshFace>? = null,
    val distanceSq: Float = 0f,
    val epoch: Long = 0L,
    val activeJointIndices: IntArray? = null,
    val jointBounds: MeshSkinner.JointBounds? = null,
    val boneCount: Int = 0,
    val meshLevelCompacted: Boolean = false,
    val estimatedBytes: Long = estimateBytes(packedFaces, cpuFaces, activeJointIndices),
) {
    internal fun withDistanceSq(newDistanceSq: Float): ReadyPackedGeometry = ReadyPackedGeometry(
        key = key,
        packedFaces = packedFaces,
        cpuFaces = cpuFaces,
        distanceSq = newDistanceSq,
        epoch = epoch,
        activeJointIndices = activeJointIndices,
        jointBounds = jointBounds,
        boneCount = boneCount,
        meshLevelCompacted = meshLevelCompacted,
        estimatedBytes = estimatedBytes,
    )

    companion object {
        fun estimateBytes(
            packedFaces: List<PackedFilamentMeshFace>,
            cpuFaces: List<MeshFace>?,
            activeJointIndices: IntArray? = null,
        ): Long {
            var total = 64L
            for (face in packedFaces) {
                total += face.byteSize
            }
            if (cpuFaces != null) {
                total += SharedRenderResourcePool.estimateGeometryBytes(cpuFaces)
            }
            if (activeJointIndices != null) {
                total += activeJointIndices.size.toLong() * 4L + 16L
            }
            return total
        }
    }
}

/**
 * Dedicated background geometry tessellation and pure-Kotlin vertex-packing worker pool with a
 * bounded priority queue keyed by [SharedGeometryKey] and a bounded [ReadyPackedGeometry] output
 * queue.
 *
 * Runs on bounded daemon worker threads so heavy prim/sculpt/foliage/rigged-mesh builds never stall
 * [BackgroundFramePrepWorker] octree culling or the Android UI render loop.
 */
class BackgroundGeometryWorker(
    threadName: String = "linkpoint-geom-worker",
    private val maxQueuedRequests: Int = DEFAULT_MAX_QUEUED_REQUESTS,
    private val maxReadyEntries: Int = DEFAULT_MAX_READY_ENTRIES,
    maxReadyBytes: Long = DEFAULT_MAX_READY_BYTES,
    private val maxScratchFloats: Int = DEFAULT_MAX_SCRATCH_FLOATS,
    private val tidProvider: () -> Int = { 0 },
    private val onWorkerThreadStarted: ((Int) -> Unit)? = null,
    executorOverride: ExecutorService? = null,
    private val facePacker: (MeshFace, FloatArray?, FloatArray?) -> PackedFilamentMeshFace = DEFAULT_FACE_PACKER,
    private val riggedFacePacker: (MeshFace, Int, FloatArray?, FloatArray?, FilamentVertexLayout?) -> PackedFilamentMeshFace =
        DEFAULT_RIGGED_FACE_PACKER,
    workerCount: Int = DEFAULT_WORKER_THREADS,
    private val maxFailedRiggedMeshKeys: Int = DEFAULT_MAX_FAILED_RIGGED_MESH_KEYS,
) {
    data class DrainResult(
        val uploadedCount: Int,
        val uploadedBytes: Long,
        val elapsedNanos: Long,
        val hasMoreReady: Boolean,
    )

    data class WorkerStats(
        val queuedCount: Int,
        val inFlight: Boolean,
        val readyCount: Int,
        val readyBytes: Long,
        val maxReadyBytes: Long,
        val completedCount: Long,
        val evictedQueuedCount: Long,
        val evictedReadyCount: Long,
        val cancelledStaleCount: Long,
        val inFlightCount: Int = if (inFlight) 1 else 0,
        val workerCount: Int = DEFAULT_WORKER_THREADS,
    )

    private class QueuedRequest(
        val key: SharedGeometryKey,
        val spec: GeometryBuildSpec,
        var distanceSq: Float,
        val sequence: Long,
        var includeCpuFaces: Boolean,
        val requesterLocalIds: MutableSet<Long>,
    )

    private class InFlightJob(
        val key: SharedGeometryKey,
        var distanceSq: Float,
        var includeCpuFaces: Boolean,
        val epoch: Long,
    )

    private class WorkerScratch {
        var tangent: FloatArray? = null
        var bitangent: FloatArray? = null
        var releaseGeneration: Long = 0L

        fun acquireTangent(floatCount: Int): FloatArray {
            val existing = tangent
            if (existing != null && existing.size >= floatCount) return existing
            return FloatArray(floatCount).also { tangent = it }
        }

        fun acquireBitangent(floatCount: Int): FloatArray {
            val existing = bitangent
            if (existing != null && existing.size >= floatCount) return existing
            return FloatArray(floatCount).also { bitangent = it }
        }

        fun release(generation: Long) {
            tangent = null
            bitangent = null
            releaseGeneration = generation
        }
    }

    private var maxWorkerCount: Int = workerCount.coerceIn(MIN_WORKER_THREADS, MAX_WORKER_THREADS)
    private val ownsExecutor = executorOverride == null
    private val executor: ExecutorService = executorOverride
        ?: createWorkerExecutor(
            threadName = threadName,
            workerCount = maxWorkerCount,
            tidProvider = tidProvider,
            onWorkerThreadStarted = onWorkerThreadStarted,
        )

    private val lock = Any()
    private val queuedByKey = LinkedHashMap<SharedGeometryKey, QueuedRequest>()
    private val readyByKey = LinkedHashMap<SharedGeometryKey, ReadyPackedGeometry>()
    private val inFlightByKey = HashMap<SharedGeometryKey, InFlightJob>()
    private val failedRiggedMeshKeys = LinkedHashSet<SharedGeometryKey.RiggedMesh>()
    private val unnotifiedFailedRiggedMeshKeys = LinkedHashSet<SharedGeometryKey.RiggedMesh>()
    private var activeWorkers: Int = 0
    private var nextSequence: Long = 0L
    private var epoch: Long = 0L
    private var closed: Boolean = false
    private var readyBytes: Long = 0L
    private var maxReadyBytesLimit: Long = maxReadyBytes.coerceAtLeast(MIN_READY_BYTES)
    private var scratchReleaseGeneration: Long = 0L

    private var completedCount: Long = 0L
    private var evictedQueuedCount: Long = 0L
    private var evictedReadyCount: Long = 0L
    private var cancelledStaleCount: Long = 0L

    // Per-worker-thread reusable tangent/bitangent scratch buffers bounded by [maxScratchFloats].
    private val workerScratch: ThreadLocal<WorkerScratch> = ThreadLocal.withInitial { WorkerScratch() }

    /**
     * Enqueue a deduplicated async geometry build for [key].
     *
     * Returns `true` if a new request was added to the queue, or `false` if deduplicated,
     * dropped due to lower priority than a full queue, or already shut down.
     */
    fun enqueue(
        key: SharedGeometryKey,
        spec: GeometryBuildSpec,
        distanceSq: Float,
        localId: Long = 0L,
        includeCpuFaces: Boolean = false,
    ): Boolean {
        val safeDistSq = sanitizeDistanceSq(distanceSq)
        synchronized(lock) {
            if (closed || maxQueuedRequests <= 0) return false
            if (key is SharedGeometryKey.RiggedMesh && key in failedRiggedMeshKeys) return false

            val existingReady = readyByKey[key]
            if (existingReady != null) {
                if (!includeCpuFaces || existingReady.cpuFaces != null) {
                    if (safeDistSq < existingReady.distanceSq) {
                        readyByKey[key] = existingReady.withDistanceSq(safeDistSq)
                    }
                    return false
                }
                // Upgrade existing static-only ready entry to include CPU faces for flexible prims.
                readyByKey.remove(key)
                readyBytes = (readyBytes - existingReady.estimatedBytes).coerceAtLeast(0L)
            }

            val existingInFlight = inFlightByKey[key]
            if (existingInFlight != null && existingInFlight.epoch == epoch) {
                if (safeDistSq < existingInFlight.distanceSq) {
                    existingInFlight.distanceSq = safeDistSq
                }
                if (includeCpuFaces && !existingInFlight.includeCpuFaces) {
                    existingInFlight.includeCpuFaces = true
                }
                return false
            }

            val existingQueued = queuedByKey[key]
            if (existingQueued != null) {
                if (safeDistSq < existingQueued.distanceSq) {
                    existingQueued.distanceSq = safeDistSq
                }
                if (includeCpuFaces) {
                    existingQueued.includeCpuFaces = true
                }
                if (localId != 0L) {
                    val _ = existingQueued.requesterLocalIds.add(localId)
                }
                return false
            }

            if (queuedByKey.size >= maxQueuedRequests) {
                val farthest = findFarthestQueuedLocked()
                if (farthest == null || safeDistSq >= farthest.distanceSq) {
                    evictedQueuedCount++
                    return false
                }
                queuedByKey.remove(farthest.key)
                evictedQueuedCount++
            }

            val requesters = if (localId != 0L) HashSet<Long>(4).apply { add(localId) } else HashSet(0)
            queuedByKey[key] = QueuedRequest(
                key = key,
                spec = spec,
                distanceSq = safeDistSq,
                sequence = nextSequence++,
                includeCpuFaces = includeCpuFaces,
                requesterLocalIds = requesters,
            )
            scheduleWorkersLocked()
            return true
        }
    }

    /** True when at least one [ReadyPackedGeometry] entry is waiting for render-thread upload. */
    fun hasReady(): Boolean = synchronized(lock) { readyByKey.isNotEmpty() }

    /** True when any request is queued, currently building, or ready to drain. */
    fun hasPendingWork(): Boolean = synchronized(lock) {
        queuedByKey.isNotEmpty() || inFlightByKey.isNotEmpty() || readyByKey.isNotEmpty()
    }

    /** True when GPU rigged-mesh preparation previously failed for [key] in the current epoch. */
    fun hasFailedRiggedMesh(key: SharedGeometryKey.RiggedMesh): Boolean = synchronized(lock) {
        key in failedRiggedMeshKeys
    }

    /** True when one or more newly failed rigged-mesh builds have not been drained yet. */
    fun hasPendingRiggedMeshFailures(): Boolean = synchronized(lock) {
        unnotifiedFailedRiggedMeshKeys.isNotEmpty()
    }

    /**
     * Drain newly failed [SharedGeometryKey.RiggedMesh] keys since the last drain so the render
     * thread can trigger a single follow-up sync onto CPU skinning. Drained keys remain recorded
     * in [hasFailedRiggedMesh] until [invalidate] or [shutdown].
     */
    fun drainFailedRiggedMeshes(): List<SharedGeometryKey.RiggedMesh> = synchronized(lock) {
        if (unnotifiedFailedRiggedMeshKeys.isEmpty()) return emptyList()
        val drained = ArrayList(unnotifiedFailedRiggedMeshKeys)
        unnotifiedFailedRiggedMeshKeys.clear()
        drained
    }

    /** Pop the closest [ReadyPackedGeometry] entry (lowest `distanceSq`), or `null` if empty. */
    fun pollReady(): ReadyPackedGeometry? = synchronized(lock) {
        if (readyByKey.isEmpty()) return null
        var best: ReadyPackedGeometry? = null
        for (entry in readyByKey.values) {
            if (best == null || entry.distanceSq < best.distanceSq) {
                best = entry
            }
        }
        val chosen = best ?: return null
        readyByKey.remove(chosen.key)
        readyBytes = (readyBytes - chosen.estimatedBytes).coerceAtLeast(0L)
        chosen
    }

    /**
     * Drain [ReadyPackedGeometry] entries in closest-first order on the render thread without
     * exceeding [uploadTimeBudgetNs] or [maxEntries].
     */
    fun drainReadyWithinBudget(
        uploadTimeBudgetNs: Long,
        maxEntries: Int,
        nanoTimeProvider: () -> Long = System::nanoTime,
        onUpload: (ReadyPackedGeometry) -> Unit,
    ): DrainResult {
        val safeBudgetNs = uploadTimeBudgetNs.coerceAtLeast(0L)
        val safeMaxEntries = maxEntries.coerceAtLeast(0)
        val startNs = nanoTimeProvider()
        var uploadedCount = 0
        var uploadedBytes = 0L
        while (uploadedCount < safeMaxEntries) {
            if (uploadedCount > 0 && (nanoTimeProvider() - startNs) >= safeBudgetNs) {
                break
            }
            val ready = pollReady() ?: break
            onUpload(ready)
            uploadedCount++
            uploadedBytes += ready.estimatedBytes
            if ((nanoTimeProvider() - startNs) >= safeBudgetNs) {
                break
            }
        }
        val elapsedNs = (nanoTimeProvider() - startNs).coerceAtLeast(0L)
        return DrainResult(
            uploadedCount = uploadedCount,
            uploadedBytes = uploadedBytes,
            elapsedNanos = elapsedNs,
            hasMoreReady = hasReady(),
        )
    }

    /**
     * Cancel queued requests whose requesting objects have all been removed from the scene.
     * Shared keys requested by at least one live object (or anonymous requests with no `localId`)
     * remain queued.
     */
    fun cancelStaleForRemovedObjects(isObjectAlive: (Long) -> Boolean): Int = synchronized(lock) {
        if (queuedByKey.isEmpty()) return 0
        var cancelled = 0
        val it = queuedByKey.entries.iterator()
        while (it.hasNext()) {
            val req = it.next().value
            if (req.requesterLocalIds.isEmpty()) continue
            val idIt = req.requesterLocalIds.iterator()
            while (idIt.hasNext()) {
                if (!isObjectAlive(idIt.next())) {
                    idIt.remove()
                }
            }
            if (req.requesterLocalIds.isEmpty()) {
                it.remove()
                cancelled++
                cancelledStaleCount++
            }
        }
        cancelled
    }

    /** Update the maximum retained direct-buffer bytes for ready geometry and evict excess entries. */
    fun updateMaxReadyBytes(maxBytes: Long) {
        synchronized(lock) {
            maxReadyBytesLimit = maxBytes.coerceAtLeast(MIN_READY_BYTES)
            evictReadyToBudgetLocked(maxReadyEntries, maxReadyBytesLimit)
        }
    }

    /**
     * Dynamically resize the background geometry worker concurrency limit to [targetWorkers]
     * (clamped to [MIN_WORKER_THREADS]..[MAX_WORKER_THREADS]).
     *
     * No-op when an external [executorOverride] was injected (`ownsExecutor == false`) so test
     * executors are never resized. In-flight jobs finish cleanly without interruption; excess
     * workers exit in [runWorkerLoop] and idle threads expire via `allowCoreThreadTimeOut(true)`.
     * When the limit rises, queued work is scheduled immediately.
     */
    fun updateWorkerCount(targetWorkers: Int) {
        if (!ownsExecutor) return
        val clampedTarget = targetWorkers.coerceIn(MIN_WORKER_THREADS, MAX_WORKER_THREADS)
        synchronized(lock) {
            if (closed) return
            maxWorkerCount = clampedTarget
            val poolExecutor = executor as? ThreadPoolExecutor
            if (poolExecutor != null && !poolExecutor.isShutdown) {
                if (clampedTarget > poolExecutor.maximumPoolSize) {
                    poolExecutor.maximumPoolSize = clampedTarget
                    poolExecutor.corePoolSize = clampedTarget
                } else {
                    poolExecutor.corePoolSize = clampedTarget
                    poolExecutor.maximumPoolSize = clampedTarget
                }
            }
            scheduleWorkersLocked()
        }
    }

    internal fun currentWorkerPoolCoreSize(): Int = (executor as? ThreadPoolExecutor)?.corePoolSize ?: 0

    internal fun currentWorkerPoolMaxSize(): Int = (executor as? ThreadPoolExecutor)?.maximumPoolSize ?: 0

    internal fun activeWorkerCountForTest(): Int = synchronized(lock) { activeWorkers }

    /** Release ready buffers and scratch memory under OS memory pressure. */
    fun trimMemory(aggressive: Boolean) {
        synchronized(lock) {
            scratchReleaseGeneration++
            if (aggressive) {
                readyByKey.clear()
                readyBytes = 0L
            } else {
                evictReadyToBudgetLocked(
                    maxEntries = (maxReadyEntries / 2).coerceAtLeast(1),
                    maxBytes = (maxReadyBytesLimit / 2L).coerceAtLeast(MIN_READY_BYTES),
                )
            }
        }
    }

    /**
     * Invalidate queued and ready geometry (e.g., on region change or geometry cache flush).
     * Any in-flight worker job whose generation epoch no longer matches drops its result.
     */
    fun invalidate() {
        synchronized(lock) {
            epoch++
            queuedByKey.clear()
            readyByKey.clear()
            readyBytes = 0L
            failedRiggedMeshKeys.clear()
            unnotifiedFailedRiggedMeshKeys.clear()
            scratchReleaseGeneration++
        }
    }

    /** Permanently stop the worker, drop all queued/ready buffers, and cancel pending tasks. */
    fun shutdown() {
        synchronized(lock) {
            closed = true
            epoch++
            queuedByKey.clear()
            readyByKey.clear()
            readyBytes = 0L
            inFlightByKey.clear()
            failedRiggedMeshKeys.clear()
            unnotifiedFailedRiggedMeshKeys.clear()
            scratchReleaseGeneration++
        }
        if (ownsExecutor) {
            val _ = executor.shutdownNow()
        }
    }

    fun stats(): WorkerStats = synchronized(lock) {
        val activeInFlight = inFlightByKey.size
        WorkerStats(
            queuedCount = queuedByKey.size,
            inFlight = activeInFlight > 0,
            readyCount = readyByKey.size,
            readyBytes = readyBytes,
            maxReadyBytes = maxReadyBytesLimit,
            completedCount = completedCount,
            evictedQueuedCount = evictedQueuedCount,
            evictedReadyCount = evictedReadyCount,
            cancelledStaleCount = cancelledStaleCount,
            inFlightCount = activeInFlight,
            workerCount = maxWorkerCount,
        )
    }

    internal fun awaitIdleForTest(timeoutMs: Long): Boolean {
        val deadlineNs = System.nanoTime() + timeoutMs.coerceAtLeast(1L) * 1_000_000L
        while (System.nanoTime() < deadlineNs) {
            val idle = synchronized(lock) {
                queuedByKey.isEmpty() && inFlightByKey.isEmpty() && activeWorkers == 0
            }
            if (idle) return true
            LockSupport.parkNanos(100_000L)
        }
        return synchronized(lock) {
            queuedByKey.isEmpty() && inFlightByKey.isEmpty() && activeWorkers == 0
        }
    }

    internal fun seedReadyForTest(entries: List<ReadyPackedGeometry>) {
        synchronized(lock) {
            for (i in entries.indices) {
                publishReadyLocked(entries[i])
            }
        }
    }

    internal fun awaitTerminationForTest(timeoutMs: Long): Boolean = executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)

    private fun scheduleWorkersLocked() {
        if (closed) return
        while (!closed && activeWorkers < maxWorkerCount && activeWorkers < queuedByKey.size + inFlightByKey.size) {
            activeWorkers++
            val submitted = runCatching {
                executor.execute(::runWorkerLoop)
                true
            }.getOrDefault(false)
            if (!submitted) {
                activeWorkers = (activeWorkers - 1).coerceAtLeast(0)
                return
            }
        }
    }

    private fun runWorkerLoop() {
        val scratch = workerScratch.get() ?: WorkerScratch().also { workerScratch.set(it) }
        var decremented = false
        var currentInFlight: InFlightJob? = null
        try {
            while (true) {
                val job: QueuedRequest
                val inFlightJob: InFlightJob
                val jobEpoch: Long
                val currentScratchGen: Long
                synchronized(lock) {
                    currentScratchGen = scratchReleaseGeneration
                    val excessWorker = activeWorkers > maxWorkerCount
                    if (closed || excessWorker || queuedByKey.isEmpty()) {
                        activeWorkers = (activeWorkers - 1).coerceAtLeast(0)
                        decremented = true
                        if (closed || excessWorker || scratch.releaseGeneration != currentScratchGen) {
                            scratch.release(currentScratchGen)
                        }
                        return
                    }
                    val next = findClosestQueuedLocked()
                    if (next == null) {
                        activeWorkers = (activeWorkers - 1).coerceAtLeast(0)
                        decremented = true
                        if (scratch.releaseGeneration != currentScratchGen) {
                            scratch.release(currentScratchGen)
                        }
                        return
                    }
                    queuedByKey.remove(next.key)
                    jobEpoch = epoch
                    inFlightJob = InFlightJob(
                        key = next.key,
                        distanceSq = next.distanceSq,
                        includeCpuFaces = next.includeCpuFaces,
                        epoch = jobEpoch,
                    )
                    inFlightByKey[next.key] = inFlightJob
                    currentInFlight = inFlightJob
                    job = next
                }
                if (scratch.releaseGeneration != currentScratchGen) {
                    scratch.release(currentScratchGen)
                }

                val spec = job.spec
                if (spec is GeometryBuildSpec.RiggedMesh) {
                    val prepared = runCatching { prepareRiggedMesh(spec) }.getOrNull()
                    val stillValidBeforePack = synchronized(lock) { !closed && epoch == jobEpoch }
                    val optimizedFaces = if (stillValidBeforePack && prepared != null) {
                        runCatching {
                            prepared.faces.map { face ->
                                VertexCacheOptimizer.optimizeFace(face, remapVertexFetch = true)
                            }
                        }.getOrNull() ?: prepared.faces
                    } else {
                        null
                    }
                    val packedFaces = if (stillValidBeforePack && prepared != null && !optimizedFaces.isNullOrEmpty()) {
                        val maxBoneIdx = (prepared.boneCount - 1).coerceIn(0, spec.maxBones)
                        runCatching { packRiggedFacesOnWorker(optimizedFaces, maxBoneIdx, scratch) }.getOrNull()
                    } else {
                        null
                    }

                    synchronized(lock) {
                        val keepCpuFaces = inFlightJob.includeCpuFaces
                        val finalDistanceSq = inFlightJob.distanceSq
                        if (inFlightByKey[job.key] === inFlightJob) {
                            val _ = inFlightByKey.remove(job.key)
                        }
                        currentInFlight = null
                        if (!closed && epoch == jobEpoch) {
                            if (prepared != null && !packedFaces.isNullOrEmpty()) {
                                val ready = ReadyPackedGeometry(
                                    key = job.key,
                                    packedFaces = packedFaces,
                                    cpuFaces = if (keepCpuFaces) optimizedFaces else null,
                                    distanceSq = finalDistanceSq,
                                    epoch = jobEpoch,
                                    activeJointIndices = prepared.activeJointIndices,
                                    jointBounds = prepared.jointBounds,
                                    boneCount = prepared.boneCount,
                                    meshLevelCompacted = prepared.meshLevelCompacted,
                                )
                                publishReadyLocked(ready)
                                completedCount++
                            } else if (job.key is SharedGeometryKey.RiggedMesh) {
                                recordFailedRiggedMeshLocked(job.key)
                            }
                        }
                    }
                    continue
                }

                val cpuFaces = runCatching { buildCpuFaces(spec) }.getOrNull()
                val stillValidBeforePack = synchronized(lock) { !closed && epoch == jobEpoch }
                val allowVertexFetchRemap = !job.includeCpuFaces && spec !is GeometryBuildSpec.PackOnly
                val optimizedFaces = if (stillValidBeforePack && !cpuFaces.isNullOrEmpty()) {
                    runCatching {
                        cpuFaces.map { face ->
                            VertexCacheOptimizer.optimizeFace(face, remapVertexFetch = allowVertexFetchRemap)
                        }
                    }.getOrNull() ?: cpuFaces
                } else {
                    cpuFaces
                }
                val packedFaces = if (stillValidBeforePack && !optimizedFaces.isNullOrEmpty()) {
                    runCatching { packFacesOnWorker(optimizedFaces, scratch) }.getOrNull()
                } else {
                    null
                }

                synchronized(lock) {
                    val keepCpuFaces = inFlightJob.includeCpuFaces
                    val finalDistanceSq = inFlightJob.distanceSq
                    if (inFlightByKey[job.key] === inFlightJob) {
                        val _ = inFlightByKey.remove(job.key)
                    }
                    currentInFlight = null
                    if (!closed && epoch == jobEpoch && !packedFaces.isNullOrEmpty()) {
                        val ready = ReadyPackedGeometry(
                            key = job.key,
                            packedFaces = packedFaces,
                            cpuFaces = if (keepCpuFaces) optimizedFaces else null,
                            distanceSq = finalDistanceSq,
                            epoch = jobEpoch,
                        )
                        publishReadyLocked(ready)
                        completedCount++
                    }
                }
            }
        } finally {
            var isClosed = false
            var currentScratchGen = 0L
            synchronized(lock) {
                currentInFlight?.let { jobRef ->
                    if (inFlightByKey[jobRef.key] === jobRef) {
                        val _ = inFlightByKey.remove(jobRef.key)
                    }
                }
                if (!decremented) {
                    activeWorkers = (activeWorkers - 1).coerceAtLeast(0)
                }
                isClosed = closed
                currentScratchGen = scratchReleaseGeneration
            }
            if (isClosed || scratch.releaseGeneration != currentScratchGen) {
                scratch.release(currentScratchGen)
            }
            if (isClosed) {
                workerScratch.remove()
            }
        }
    }

    private fun packFacesOnWorker(
        faces: List<MeshFace>,
        scratch: WorkerScratch,
    ): List<PackedFilamentMeshFace> {
        val useDefaultPacker = facePacker === DEFAULT_FACE_PACKER
        val consolidatedLayout = if (useDefaultPacker) {
            Geometry.selectConsolidatedVertexLayout(faces)
        } else {
            null
        }
        val out = ArrayList<PackedFilamentMeshFace>(faces.size)
        for (face in faces) {
            val floatCount = face.vertexCount * 3
            val tScratch: FloatArray?
            val bScratch: FloatArray?
            if (floatCount in 1..maxScratchFloats) {
                tScratch = scratch.acquireTangent(floatCount)
                bScratch = scratch.acquireBitangent(floatCount)
            } else {
                tScratch = null
                bScratch = null
            }
            out += if (useDefaultPacker) {
                Geometry.packStaticFace(
                    f = face,
                    tangentScratch = tScratch,
                    bitangentScratch = bScratch,
                    vertexLayout = consolidatedLayout,
                )
            } else {
                facePacker(face, tScratch, bScratch)
            }
        }
        return out
    }

    private fun packRiggedFacesOnWorker(
        faces: List<MeshFace>,
        maxBoneIndex: Int,
        scratch: WorkerScratch,
    ): List<PackedFilamentMeshFace> {
        val consolidatedLayout = Geometry.selectConsolidatedVertexLayout(faces)
        val out = ArrayList<PackedFilamentMeshFace>(faces.size)
        for (face in faces) {
            val floatCount = face.vertexCount * 3
            val tScratch: FloatArray?
            val bScratch: FloatArray?
            if (floatCount in 1..maxScratchFloats) {
                tScratch = scratch.acquireTangent(floatCount)
                bScratch = scratch.acquireBitangent(floatCount)
            } else {
                tScratch = null
                bScratch = null
            }
            out += riggedFacePacker(face, maxBoneIndex, tScratch, bScratch, consolidatedLayout)
        }
        return out
    }

    private fun recordFailedRiggedMeshLocked(key: SharedGeometryKey.RiggedMesh) {
        if (maxFailedRiggedMeshKeys <= 0) return
        val _ = failedRiggedMeshKeys.remove(key)
        while (failedRiggedMeshKeys.size >= maxFailedRiggedMeshKeys) {
            val it = failedRiggedMeshKeys.iterator()
            if (!it.hasNext()) break
            val _ = it.next()
            it.remove()
        }
        val _ = failedRiggedMeshKeys.add(key)

        val _ = unnotifiedFailedRiggedMeshKeys.remove(key)
        while (unnotifiedFailedRiggedMeshKeys.size >= maxFailedRiggedMeshKeys) {
            val it = unnotifiedFailedRiggedMeshKeys.iterator()
            if (!it.hasNext()) break
            val _ = it.next()
            it.remove()
        }
        val _ = unnotifiedFailedRiggedMeshKeys.add(key)
    }

    private fun publishReadyLocked(ready: ReadyPackedGeometry) {
        if (maxReadyEntries <= 0 || ready.estimatedBytes > maxReadyBytesLimit) {
            evictedReadyCount++
            return
        }
        val existing = readyByKey.remove(ready.key)
        if (existing != null) {
            readyBytes = (readyBytes - existing.estimatedBytes).coerceAtLeast(0L)
        }
        evictReadyToBudgetLocked(
            maxEntries = maxReadyEntries - 1,
            maxBytes = (maxReadyBytesLimit - ready.estimatedBytes).coerceAtLeast(0L),
        )
        if (readyByKey.size < maxReadyEntries && readyBytes + ready.estimatedBytes <= maxReadyBytesLimit) {
            readyByKey[ready.key] = ready
            readyBytes += ready.estimatedBytes
        } else {
            evictedReadyCount++
        }
    }

    private fun evictReadyToBudgetLocked(maxEntries: Int, maxBytes: Long) {
        val targetEntries = maxEntries.coerceAtLeast(0)
        val targetBytes = maxBytes.coerceAtLeast(0L)
        while (readyByKey.size > targetEntries || readyBytes > targetBytes) {
            var farthest: ReadyPackedGeometry? = null
            for (entry in readyByKey.values) {
                if (farthest == null || entry.distanceSq > farthest.distanceSq) {
                    farthest = entry
                }
            }
            val victim = farthest ?: break
            readyByKey.remove(victim.key)
            readyBytes = (readyBytes - victim.estimatedBytes).coerceAtLeast(0L)
            evictedReadyCount++
        }
    }

    private fun findClosestQueuedLocked(): QueuedRequest? {
        var best: QueuedRequest? = null
        for (req in queuedByKey.values) {
            if (best == null ||
                req.distanceSq < best.distanceSq ||
                (req.distanceSq == best.distanceSq && req.sequence < best.sequence)
            ) {
                best = req
            }
        }
        return best
    }

    private fun findFarthestQueuedLocked(): QueuedRequest? {
        var worst: QueuedRequest? = null
        for (req in queuedByKey.values) {
            if (worst == null ||
                req.distanceSq > worst.distanceSq ||
                (req.distanceSq == worst.distanceSq && req.sequence > worst.sequence)
            ) {
                worst = req
            }
        }
        return worst
    }

    private class PreparedRiggedMesh(
        val faces: List<MeshFace>,
        val activeJointIndices: IntArray?,
        val jointBounds: MeshSkinner.JointBounds?,
        val boneCount: Int,
        val meshLevelCompacted: Boolean,
    )

    companion object {
        private val DEFAULT_FACE_PACKER: (MeshFace, FloatArray?, FloatArray?) -> PackedFilamentMeshFace =
            { face, tScratch, bScratch ->
                Geometry.packStaticFace(
                    f = face,
                    tangentScratch = tScratch,
                    bitangentScratch = bScratch,
                )
            }
        private val DEFAULT_RIGGED_FACE_PACKER: (MeshFace, Int, FloatArray?, FloatArray?, FilamentVertexLayout?) -> PackedFilamentMeshFace =
            { face, maxBoneIndex, tScratch, bScratch, layout ->
                Geometry.packRiggedFace(
                    f = face,
                    maxBoneIndex = maxBoneIndex,
                    tangentScratch = tScratch,
                    bitangentScratch = bScratch,
                    vertexLayout = layout,
                    optimizeCache = false,
                )
            }
        const val DEFAULT_MAX_QUEUED_REQUESTS: Int = 128
        const val DEFAULT_MAX_READY_ENTRIES: Int = 64
        const val DEFAULT_MAX_FAILED_RIGGED_MESH_KEYS: Int = 256
        const val DEFAULT_MAX_READY_BYTES: Long = 16L * 1024L * 1024L
        const val MIN_READY_BYTES: Long = 256L * 1024L
        const val DEFAULT_MAX_SCRATCH_FLOATS: Int = 262_144
        const val MIN_WORKER_THREADS: Int = 1
        const val MAX_WORKER_THREADS: Int = 4
        const val DEFAULT_WORKER_THREADS: Int = MIN_WORKER_THREADS
        private const val DEFAULT_WORKER_KEEP_ALIVE_SECONDS: Long = 30L

        /**
         * Compute bounded background geometry build worker concurrency for [deviceTier].
         *
         * - [DeviceTier.CONSTRAINED]: 1 thread
         * - [DeviceTier.STANDARD]: `minOf(2, maxOf(1, processors / 2))`
         * - [DeviceTier.HIGH_END]: `(processors / 2).coerceIn(2, 4)`
         */
        fun workerCountForDeviceTier(
            deviceTier: DeviceTier,
            availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
        ): Int = SharedFramePacingCoordinator.workerCountForDeviceTier(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        )

        internal fun createWorkerExecutor(
            threadName: String,
            workerCount: Int,
            tidProvider: () -> Int = { 0 },
            onWorkerThreadStarted: ((Int) -> Unit)? = null,
        ): ThreadPoolExecutor {
            val safeWorkers = workerCount.coerceIn(MIN_WORKER_THREADS, MAX_WORKER_THREADS)
            val threadCounter = AtomicInteger(1)
            return ThreadPoolExecutor(
                safeWorkers,
                safeWorkers,
                DEFAULT_WORKER_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(),
            ) { runnable ->
                val resolvedName = if (safeWorkers > 1) {
                    "$threadName-${threadCounter.getAndIncrement()}"
                } else {
                    threadName
                }
                Thread(
                    {
                        onWorkerThreadStarted?.let { callback ->
                            val _ = runCatching {
                                val tid = tidProvider()
                                if (tid > 0) {
                                    callback(tid)
                                }
                            }
                        }
                        runnable.run()
                    },
                    resolvedName,
                ).apply { isDaemon = true }
            }.apply {
                allowCoreThreadTimeOut(true)
            }
        }

        /** Compute a ready-queue direct-buffer ceiling bounded within [poolGeometryBudgetBytes]. */
        fun readyBytesCeilingForPool(poolGeometryBudgetBytes: Long): Long {
            val quarterPool = (poolGeometryBudgetBytes / 4L).coerceAtLeast(MIN_READY_BYTES)
            return minOf(DEFAULT_MAX_READY_BYTES, quarterPool)
        }

        internal fun buildCpuFaces(spec: GeometryBuildSpec): List<MeshFace>? = when (spec) {
            is GeometryBuildSpec.Prim -> {
                val built = PrimVolume.build(spec.params, detail = spec.detail).faces
                val mirrored = mirrorIfNeeded(built, spec.mirrorMask)
                PlanarUvProjector.applyIfNeeded(mirrored, spec.scale, spec.textures)
            }

            is GeometryBuildSpec.Sculpt -> {
                val built = Sculpt.build(spec.image, spec.sculptType, maxGrid = spec.gridSize)
                val mirrored = listOf(if (spec.mirrorMask != 0) Geometry.mirrorFace(built, spec.mirrorMask) else built)
                PlanarUvProjector.applyIfNeeded(mirrored, spec.scale, spec.textures)
            }

            is GeometryBuildSpec.FoliageTree -> {
                val raw = FoliageMeshGenerator.buildTree(spec.speciesId, detailTier = spec.detailTier)
                if (raw.isEmpty()) null else mirrorIfNeeded(raw, spec.mirrorMask)
            }

            is GeometryBuildSpec.FoliageGrass -> {
                val raw = FoliageMeshGenerator.buildGrassFromSnapshot(
                    speciesId = spec.speciesId,
                    position = spec.position,
                    rotation = spec.rotation,
                    scale = spec.scale,
                    detailTier = spec.detailTier,
                    heightmapSnapshot = spec.heightmapSnapshot,
                )
                if (raw.isEmpty()) null else mirrorIfNeeded(raw, spec.mirrorMask)
            }

            is GeometryBuildSpec.Mesh -> {
                if (spec.rawFaces.isEmpty()) {
                    null
                } else {
                    val mirrored = mirrorIfNeeded(spec.rawFaces, spec.mirrorMask)
                    PlanarUvProjector.applyIfNeeded(mirrored, spec.scale, spec.textures)
                }
            }

            is GeometryBuildSpec.PackOnly -> {
                if (spec.faces.isEmpty()) null else spec.faces
            }

            is GeometryBuildSpec.RiggedMesh -> {
                prepareRiggedMesh(spec)?.faces
            }
        }

        private fun prepareRiggedMesh(spec: GeometryBuildSpec.RiggedMesh): PreparedRiggedMesh? {
            if (spec.rawFaces.isEmpty() || spec.skinJointCount <= 0 || spec.maxBones <= 0) return null
            val compacted = if (spec.compactJoints) {
                MeshSkinner.compactMeshJoints(spec.rawFaces, spec.skinJointCount, spec.maxBones)
            } else {
                null
            }
            val effectiveBoneCount = compacted?.boneCount ?: spec.skinJointCount
            if (effectiveBoneCount !in 1..spec.maxBones) return null
            val meshLevelCompacted = compacted != null
            val activeJointIndices = compacted?.activeJointIndices
            val remappedJointBounds = if (compacted != null) {
                spec.jointBounds?.let { MeshSkinner.remapJointBounds(it, compacted.activeJointIndices) }
            } else {
                spec.jointBounds
            }
            return PreparedRiggedMesh(
                faces = compacted?.faces ?: spec.rawFaces,
                activeJointIndices = activeJointIndices,
                jointBounds = remappedJointBounds,
                boneCount = effectiveBoneCount,
                meshLevelCompacted = meshLevelCompacted,
            )
        }

        private fun mirrorIfNeeded(faces: List<MeshFace>, mask: Int): List<MeshFace> = if (mask == 0) faces else faces.map { Geometry.mirrorFace(it, mask) }

        private fun sanitizeDistanceSq(distanceSq: Float): Float = if (distanceSq.isFinite() && distanceSq >= 0f) distanceSq else Float.MAX_VALUE
    }
}
