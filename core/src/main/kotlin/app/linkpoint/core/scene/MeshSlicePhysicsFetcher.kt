package app.linkpoint.core.scene

import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.net.capabilityAssetUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * On-demand fetch for `physics_convex` or `physics_mesh` slices.
 *
 * Strictly gated by [physicsOverlayEnabled]: returns `Result.failure` immediately with zero
 * HTTP requests or disk I/O while the Physics Shapes overlay is disabled.
 * Uses the dedicated bounded [physicsGate] and caches validated slices under
 * `mesh_slice_<uuid>_physics_convex` / `mesh_slice_<uuid>_physics_mesh`.
 */
internal suspend fun MeshSliceDownloader.fetchPhysicsSliceHelper(
    id: UUID,
    sliceName: String,
    expectedGen: Long = generation.get(),
): Result<MeshSliceDownloader.PhysicsSlicePayload> {
    require(sliceName == MeshSliceDownloader.PHYSICS_CONVEX_SLICE_NAME || sliceName == MeshSliceDownloader.PHYSICS_MESH_SLICE_NAME) {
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
        touchRamKey(MeshSliceDownloader.sliceRamKey(id, sliceName))
        return Result.success(
            MeshSliceDownloader.PhysicsSlicePayload(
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

    lateinit var job: Deferred<Result<MeshSliceDownloader.PhysicsSlicePayload>>
    job = scope.async(start = CoroutineStart.LAZY) {
        if (generation.get() != reqGen || !_physicsOverlayEnabled) {
            throw CancellationException("Physics slice fetch cancelled")
        }
        runCatching {
            val dc = diskCache?.takeIf { it.enabled }
            val diskKey = MeshSliceDownloader.physicsSliceDiskKey(id, sliceName)
            if (dc != null) {
                val diskBytes = withContext(ioDispatcher) { dc.get(diskKey) }
                if (diskBytes != null && diskBytes.isNotEmpty()) {
                    telemetry.recordDiskHit()
                    putRamSlice(id, sliceName, diskBytes, reqGen)
                    return@runCatching MeshSliceDownloader.PhysicsSlicePayload(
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
                throw if (err is MeshSliceDownloader.RetryAfterFailureException) err.causeError else err
            }
            if (generation.get() != reqGen || !_physicsOverlayEnabled) {
                throw CancellationException("Physics slice fetch cancelled")
            }
            val parsedHeader = (headerOutcome as? MeshSliceDownloader.HeaderFetchResult.Parsed)?.header
                ?: throw IllegalArgumentException("Mesh $id header unavailable for physics slice $sliceName")
            val range = when (sliceName) {
                MeshSliceDownloader.PHYSICS_MESH_SLICE_NAME -> parsedHeader.physicsMeshRange
                MeshSliceDownloader.PHYSICS_CONVEX_SLICE_NAME -> parsedHeader.physicsConvexRange
                else -> null
            } ?: throw NoSuchElementException("Mesh $id has no $sliceName block")

            val activeCap = capability() ?: throw NoCapabilityException("No capability for Mesh $id")
            val url = capabilityAssetUrl(activeCap, MeshSliceDownloader.QUERY_PARAM, id)
            val expectedDirGen = diskCache?.dirGeneration()
            val responseLimit = maxResponseBytes
            val reqStart = range.fileStart(parsedHeader.headerEnd)
            val reqEndInclusive = range.fileEndInclusive(parsedHeader.headerEnd)

            telemetry.recordMiss()
            val resp = executePhysicsHttpGet(
                id = id,
                url = url,
                headers = mapOf(
                    "Accept" to MeshSliceDownloader.MESH_ACCEPT_HEADER,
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
                val targetRange = if (sliceName == MeshSliceDownloader.PHYSICS_MESH_SLICE_NAME) {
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
            MeshSliceDownloader.PhysicsSlicePayload(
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
internal suspend fun MeshSliceDownloader.persistValidatedPhysicsSliceHelper(
    id: UUID,
    payload: MeshSliceDownloader.PhysicsSlicePayload,
) {
    if (payload.fromDisk || payload.bytes.isEmpty()) return
    val dc = diskCache?.takeIf { it.enabled } ?: return
    withContext(ioDispatcher) {
        dc.put(
            MeshSliceDownloader.physicsSliceDiskKey(id, payload.sliceName),
            payload.bytes,
            expectedDirGeneration = payload.expectedDirGen,
        )
    }
}

/** Evicts a corrupted physics slice from RAM and disk cache so future attempts retry cleanly. */
internal suspend fun MeshSliceDownloader.evictCorruptedPhysicsSliceHelper(
    id: UUID,
    sliceName: String,
    expectedDirGeneration: Long? = null,
) {
    removeRamSlice(id, sliceName)
    val dc = diskCache?.takeIf { it.enabled } ?: return
    val dirGen = expectedDirGeneration ?: dc.dirGeneration()
    withContext(ioDispatcher) {
        val _ = runCatching { dc.removeKeys(listOf(MeshSliceDownloader.physicsSliceDiskKey(id, sliceName)), expectedDirGeneration = dirGen) }
    }
}

/** Cancels all in-flight physics slice downloads and evicts RAM-cached physics slices. */
internal fun MeshSliceDownloader.cancelAndEvictPhysicsSlicesHelper() {
    val jobs = ArrayList(inFlightPhysicsSlices.values)
    inFlightPhysicsSlices.clear()
    for (d in jobs) {
        if (!d.isCompleted) d.cancel()
    }
    val toRemove = ArrayList<Pair<UUID, String>>()
    for (key in ramSlices.keys) {
        if (key.second == MeshSliceDownloader.PHYSICS_CONVEX_SLICE_NAME || key.second == MeshSliceDownloader.PHYSICS_MESH_SLICE_NAME) {
            toRemove += key
        }
    }
    for ((id, name) in toRemove) {
        removeRamSlice(id, name)
    }
}

internal suspend fun MeshSliceDownloader.executePhysicsHttpGet(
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
