package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

/**
 * Fetches an object's physics shape type and physical properties via the optional
 * `GetObjectPhysicsData` capability. Returns `null` gracefully when disconnected,
 * when the grid/region does not expose `GetObjectPhysicsData` (e.g. OpenSim/LocalGrid),
 * or when the request fails.
 */
internal suspend fun ViewerSession.requestObjectPhysicsDataImpl(objectId: UUID): ObjectPhysicsData? {
    val capUrl = _capabilities.value["GetObjectPhysicsData"]?.takeIf { it.isNotBlank() }
        ?: return null
    val payload = Llsd.toXml(mapOf("object_ids" to listOf(objectId))).toByteArray(Charsets.UTF_8)
    val resp = try {
        http.post(
            url = capUrl,
            body = payload,
            contentType = "application/llsd+xml",
            headers = mapOf("Accept" to "application/llsd+xml"),
            timeoutMs = 15_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    }
    if (resp.status !in 200..299 || resp.body.isEmpty()) return null
    val parsed = runCatching {
        ObjectPhysicsData.parseFromLlsdResponse(Llsd.parseXml(resp.body), objectId)
    }.getOrNull() ?: return null
    scene.findByFullId(objectId)?.let { existing ->
        scene.updateObjectLocal(existing.localId) { it.copy(physicsData = parsed) }
    }
    return parsed
}

/**
 * Fetches physics shape types and properties for a batch of objects via the optional
 * `GetObjectPhysicsData` capability (verbatim URL, preserving `http://` and `https://`
 * schemes). Updates matching [SimObject]s in [scene] and returns all parsed entries.
 */
internal suspend fun ViewerSession.requestObjectPhysicsDataBatchImpl(objectIds: List<UUID>): Map<UUID, ObjectPhysicsData> {
    if (objectIds.isEmpty()) return emptyMap()
    val capUrl = _capabilities.value["GetObjectPhysicsData"]?.takeIf { it.isNotBlank() }
        ?: return emptyMap()
    val uniqueIds = objectIds.distinct()
    val payload = Llsd.toXml(mapOf("object_ids" to uniqueIds)).toByteArray(Charsets.UTF_8)
    val resp = try {
        http.post(
            url = capUrl,
            body = payload,
            contentType = "application/llsd+xml",
            headers = mapOf("Accept" to "application/llsd+xml"),
            timeoutMs = 15_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        return emptyMap()
    }
    if (resp.status !in 200..299 || resp.body.isEmpty()) return emptyMap()
    val parsedMap = runCatching {
        ObjectPhysicsData.parseBatchFromLlsdResponse(Llsd.parseXml(resp.body), uniqueIds)
    }.getOrDefault(emptyMap())
    for ((objectId, parsed) in parsedMap) {
        scene.findByFullId(objectId)?.let { existing ->
            scene.updateObjectLocal(existing.localId) { it.copy(physicsData = parsed) }
        }
    }
    return parsedMap
}

/**
 * Fetches Land Impact and component weights (Download, Physics, Server) for a single in-world
 * object via the optional `GetObjectCost` capability and caches parsed [ObjectCostData] on the
 * matching [SimObject] in [scene]. Returns [CapabilityResourceResult.CapabilityUnavailable]
 * when `GetObjectCost` is not exposed by the current simulator.
 */
internal suspend fun ViewerSession.requestObjectCostResultImpl(objectId: UUID): CapabilityResourceResult<ObjectCostData> {
    val capUrl = _capabilities.value["GetObjectCost"]?.takeIf { it.isNotBlank() }
        ?: return CapabilityResourceResult.CapabilityUnavailable
    val requestIdentity = snapshotSessionIdentity()
    val requestCircuit = circuit
    fun requestStillCurrent(): Boolean = snapshotSessionIdentity() == requestIdentity &&
        circuit === requestCircuit && _capabilities.value["GetObjectCost"] == capUrl
    val payload = Llsd.toXml(mapOf("object_ids" to listOf(objectId))).toByteArray(Charsets.UTF_8)
    val resp = try {
        val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
        http.post(
            url = capUrl,
            body = payload,
            contentType = "application/llsd+xml",
            headers = mapOf("Accept" to "application/llsd+xml"),
            timeoutMs = 15_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return CapabilityResourceResult.Error(e.message ?: "Request failed")
    }
    if (resp.status !in 200..299) {
        return CapabilityResourceResult.Error("HTTP ${resp.status}")
    }
    if (resp.body.isEmpty()) {
        return CapabilityResourceResult.Error("Empty response")
    }
    val parsed = runCatching {
        ObjectCostData.parseFromLlsdResponse(Llsd.parseXml(resp.body), objectId)
    }.getOrNull() ?: return CapabilityResourceResult.Error("Unrecognized object cost response")
    if (!requestStillCurrent()) return CapabilityResourceResult.Error("Object cost request is no longer current")
    scene.findByFullId(objectId)?.let { existing ->
        scene.updateObjectLocal(existing.localId) {
            if (it.fullId == objectId && requestStillCurrent()) it.copy(costData = parsed) else it
        }
    }
    if (!requestStillCurrent()) return CapabilityResourceResult.Error("Object cost request is no longer current")
    return CapabilityResourceResult.Available(parsed)
}

/**
 * Fetches Land Impact and component weights for multiple in-world objects via chunked,
 * concurrency-throttled `GetObjectCost` requests, parsing responses with
 * [ObjectCostData.parseAllFromLlsdResponse] and caching every entry on [SceneStore].
 *
 * Capability URLs are used verbatim with their original scheme (never blocking or rewriting
 * `http://` capability URLs used by OpenSim or custom grids).
 */
internal suspend fun ViewerSession.requestObjectCostsBatchImpl(
    objectIds: Collection<UUID>,
    chunkSize: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CHUNK_SIZE,
    maxConcurrency: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CONCURRENCY,
    interChunkDelayMs: Long = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_DELAY_MS,
    forceRefresh: Boolean = false,
    onProgress: (app.linkpoint.core.scene.BatchObjectCostProgress) -> Unit = {},
): CapabilityResourceResult<Map<UUID, ObjectCostData>> {
    val capUrl = _capabilities.value["GetObjectCost"]?.takeIf { it.isNotBlank() }
        ?: return CapabilityResourceResult.CapabilityUnavailable

    val zeroUuid = UUID(0L, 0L)
    val deduplicatedIds = LinkedHashSet<UUID>()
    for (id in objectIds) {
        if (id != zeroUuid) {
            val _ = deduplicatedIds.add(id)
        }
    }
    if (deduplicatedIds.isEmpty()) {
        onProgress(
            app.linkpoint.core.scene.BatchObjectCostProgress(
                completedCount = 0,
                totalCount = 0,
                cachedCount = 0,
                fetchedCount = 0,
            ),
        )
        return CapabilityResourceResult.Available(emptyMap())
    }

    val results = java.util.concurrent.ConcurrentHashMap<UUID, ObjectCostData>()
    val pendingFetch = ArrayList<UUID>(deduplicatedIds.size)
    for (id in deduplicatedIds) {
        val cached = if (!forceRefresh) scene.findByFullId(id)?.costData else null
        if (cached != null) {
            results[id] = cached
        } else {
            pendingFetch += id
        }
    }

    val totalCount = deduplicatedIds.size
    val cachedCount = results.size
    val completedCounter = java.util.concurrent.atomic.AtomicInteger(cachedCount)
    val fetchedCounter = java.util.concurrent.atomic.AtomicInteger(0)
    onProgress(
        app.linkpoint.core.scene.BatchObjectCostProgress(
            completedCount = cachedCount,
            totalCount = totalCount,
            cachedCount = cachedCount,
            fetchedCount = 0,
        ),
    )

    if (pendingFetch.isEmpty()) {
        return CapabilityResourceResult.Available(LinkedHashMap(results))
    }

    val safeChunkSize = chunkSize.coerceIn(1, ViewerSessionBuildStudioHandler.MAX_OBJECT_COST_BATCH_CHUNK_SIZE)
    val safeConcurrency = maxConcurrency.coerceIn(1, ViewerSessionBuildStudioHandler.MAX_OBJECT_COST_BATCH_CONCURRENCY)
    val safeDelayMs = interChunkDelayMs.coerceAtLeast(0L)
    val chunks = pendingFetch.chunked(safeChunkSize)
    val semaphore = kotlinx.coroutines.sync.Semaphore(safeConcurrency)
    val lastError = java.util.concurrent.atomic.AtomicReference<String?>(null)
    val anyChunkSucceeded = java.util.concurrent.atomic.AtomicBoolean(false)

    coroutineScope {
        val jobs = chunks.mapIndexed { index, chunk ->
            async {
                semaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    if (index > 0 && safeDelayMs > 0L) {
                        delay(safeDelayMs)
                    }
                    currentCoroutineContext().ensureActive()
                    val payload = Llsd.toXml(mapOf("object_ids" to chunk)).toByteArray(Charsets.UTF_8)
                    val resp = try {
                        // Capability URLs are opaque and used verbatim with their original scheme.
                        http.post(
                            url = capUrl,
                            body = payload,
                            contentType = "application/llsd+xml",
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastError.set(e.message ?: "Request failed")
                        null
                    }

                    if (resp != null) {
                        if (resp.status in 200..299 && resp.body.isNotEmpty()) {
                            val parsedMap = runCatching {
                                ObjectCostData.parseAllFromLlsdResponse(Llsd.parseXml(resp.body))
                            }.getOrNull()
                            if (parsedMap != null) {
                                anyChunkSucceeded.set(true)
                                for ((id, cost) in parsedMap) {
                                    results[id] = cost
                                    scene.findByFullId(id)?.let { existing ->
                                        scene.updateObjectLocal(existing.localId) { it.copy(costData = cost) }
                                    }
                                }
                                val _ = fetchedCounter.addAndGet(parsedMap.size)
                            } else {
                                lastError.set("Unrecognized object cost response")
                            }
                        } else {
                            lastError.set(
                                if (resp.status !in 200..299) "HTTP ${resp.status}" else "Empty response",
                            )
                        }
                    }

                    val completed = completedCounter.addAndGet(chunk.size).coerceAtMost(totalCount)
                    onProgress(
                        app.linkpoint.core.scene.BatchObjectCostProgress(
                            completedCount = completed,
                            totalCount = totalCount,
                            cachedCount = cachedCount,
                            fetchedCount = fetchedCounter.get(),
                        ),
                    )
                }
            }
        }
        val _ = jobs.awaitAll()
    }

    if (!anyChunkSucceeded.get() && results.isEmpty()) {
        return CapabilityResourceResult.Error(lastError.get() ?: "Batch object cost request failed")
    }
    return CapabilityResourceResult.Available(LinkedHashMap(results))
}

/**
 * Fetches worn attachment script memory (KB) and script URL counts via the optional
 * `AttachmentResources` capability.
 */
internal suspend fun ViewerSession.requestAttachmentResourcesImpl(): CapabilityResourceResult<AttachmentResourcesReport> {
    val capUrl = _capabilities.value["AttachmentResources"]?.takeIf { it.isNotBlank() }
        ?: return CapabilityResourceResult.CapabilityUnavailable
    val resp = try {
        val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
        http.get(
            url = capUrl,
            headers = mapOf("Accept" to "application/llsd+xml"),
            timeoutMs = 15_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return CapabilityResourceResult.Error(e.message ?: "Request failed")
    }
    if (resp.status !in 200..299) {
        return CapabilityResourceResult.Error("HTTP ${resp.status}")
    }
    if (resp.body.isEmpty()) {
        return CapabilityResourceResult.Error("Empty response")
    }
    val parsed = runCatching {
        AttachmentResourcesReport.parseFromLlsdResponse(Llsd.parseXml(resp.body))
    }.getOrNull() ?: return CapabilityResourceResult.Error("Unrecognized attachment resources response")
    return CapabilityResourceResult.Available(parsed)
}

private fun regionHandleToLlsdBinary(regionHandle: Long): ByteArray = ByteArray(8) { index ->
    ((regionHandle ushr (56 - index * 8)) and 0xFFL).toByte()
}

/**
 * Resolves a global parcel UUID via the `RemoteParcelRequest` capability using region-local
 * coordinates (`location`) and `region_id` and/or `region_handle` (encoded as 8-byte big-endian
 * LLSD binary per Second Life's `ll_sd_from_U64` wire format).
 *
 * Capability URLs are used verbatim (including `http://` on custom or OpenSim grids).
 */
internal suspend fun ViewerSession.resolveRemoteParcelIdImpl(
    localX: Float,
    localY: Float,
    localZ: Float,
    regionId: UUID? = null,
    regionHandle: Long? = null,
): UUID? {
    val remoteCapUrl = _capabilities.value["RemoteParcelRequest"]?.takeIf { it.isNotBlank() }
        ?: return null
    val validRegionId = regionId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
    val validRegionHandle = regionHandle?.takeIf { it != 0L }
    if (validRegionId == null && validRegionHandle == null) return null

    val bodyMap = LinkedHashMap<String, Any>(3)
    bodyMap["location"] = listOf(localX.toDouble(), localY.toDouble(), localZ.toDouble())
    if (validRegionId != null) {
        bodyMap["region_id"] = validRegionId
    }
    if (validRegionHandle != null) {
        bodyMap["region_handle"] = regionHandleToLlsdBinary(validRegionHandle)
    }
    val payload = Llsd.toXml(bodyMap).toByteArray(Charsets.UTF_8)
    val resp = try {
        val _ = endpointPolicy.validateUrl(remoteCapUrl, allowUnresolvedHost = true)
        http.post(
            url = remoteCapUrl,
            body = payload,
            contentType = "application/llsd+xml",
            headers = mapOf("Accept" to "application/llsd+xml"),
            timeoutMs = 15_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    }
    if (resp.status !in 200..299 || resp.body.isEmpty()) return null
    val map = runCatching { Llsd.parseXml(resp.body).asLlsdMap() }.getOrNull() ?: return null
    return when (val raw = map["parcel_id"]) {
        is UUID -> raw
        is String -> runCatching { UUID.fromString(raw.trim()) }.getOrNull()
        else -> null
    }?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
}

/**
 * Resolves a global parcel UUID for [parcel] using `parcel.parcelId` when available,
 * or by querying `RemoteParcelRequest` with the current region ID and agent position.
 */
internal suspend fun ViewerSession.resolveParcelIdForLandResourcesImpl(parcel: ParcelInfo? = this@resolveParcelIdForLandResourcesImpl._parcel.value): UUID? {
    val direct = parcel?.parcelId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
    if (direct != null) return direct
    val currentRegion = _region.value
    val regionId = currentRegion?.regionId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
        ?: return null
    val pos = _agentPosition.value ?: Vec3.ZERO
    val resolved = resolveRemoteParcelIdImpl(
        localX = pos.x,
        localY = pos.y,
        localZ = pos.z,
        regionId = regionId,
        regionHandle = currentRegion.handle.takeIf { it != 0L },
    )
    if (resolved != null) {
        _parcel.value?.let { current ->
            if (current.localId == parcel?.localId && current.parcelId == null) {
                _parcel.value = current.copy(parcelId = resolved)
            }
        }
    }
    return resolved
}

/**
 * Executes the two-step `LandResources` capability flow for [parcelId]:
 * 1. POST `{"parcel_id": parcelId}` to `LandResources` to obtain `ScriptResourceSummary`
 *    and `ScriptResourceDetails` URLs.
 * 2. GET both returned URLs (validating each against [endpointPolicy] with 15-second timeouts
 *    and [Caps.MAX_CAPABILITY_RESPONSE_BYTES]) and merge into a [LandResourcesReport].
 */
internal suspend fun ViewerSession.requestLandResourcesImpl(parcelId: UUID): CapabilityResourceResult<LandResourcesReport> {
    val capUrl = _capabilities.value["LandResources"]?.takeIf { it.isNotBlank() }
        ?: return CapabilityResourceResult.CapabilityUnavailable
    val step1Payload = Llsd.toXml(mapOf("parcel_id" to parcelId)).toByteArray(Charsets.UTF_8)
    val step1Resp = try {
        val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
        http.post(
            url = capUrl,
            body = step1Payload,
            contentType = "application/llsd+xml",
            headers = mapOf("Accept" to "application/llsd+xml"),
            timeoutMs = 15_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return CapabilityResourceResult.Error(e.message ?: "Request failed")
    }
    if (step1Resp.status !in 200..299) {
        return CapabilityResourceResult.Error("HTTP ${step1Resp.status}")
    }
    if (step1Resp.body.isEmpty()) {
        return CapabilityResourceResult.Error("Empty response")
    }
    val endpoints = runCatching {
        LandResourcesEndpoints.parseFromLlsdResponse(Llsd.parseXml(step1Resp.body))
    }.getOrNull() ?: return CapabilityResourceResult.Error("Missing ScriptResourceSummary/Details URLs")

    var summaryRoot: Any? = null
    var detailsRoot: Any? = null
    var lastError: String? = null

    endpoints.summaryUrl?.let { url ->
        val r = try {
            val _ = endpointPolicy.validateUrl(url, allowUnresolvedHost = true)
            http.get(
                url = url,
                headers = mapOf("Accept" to "application/llsd+xml"),
                timeoutMs = 15_000,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e.message ?: "Summary fetch failed"
            null
        }
        if (r != null) {
            if (r.status in 200..299 && r.body.isNotEmpty()) {
                summaryRoot = runCatching { Llsd.parseXml(r.body) }.getOrNull()
            } else {
                lastError = "HTTP ${r.status}"
            }
        }
    }

    endpoints.detailsUrl?.let { url ->
        val r = try {
            val _ = endpointPolicy.validateUrl(url, allowUnresolvedHost = true)
            http.get(
                url = url,
                headers = mapOf("Accept" to "application/llsd+xml"),
                timeoutMs = 15_000,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e.message ?: "Details fetch failed"
            null
        }
        if (r != null) {
            if (r.status in 200..299 && r.body.isNotEmpty()) {
                detailsRoot = runCatching { Llsd.parseXml(r.body) }.getOrNull()
            } else {
                lastError = "HTTP ${r.status}"
            }
        }
    }

    if (summaryRoot == null && detailsRoot == null) {
        return CapabilityResourceResult.Error(lastError ?: "Failed to load parcel script resources")
    }

    return CapabilityResourceResult.Available(
        LandResourcesReport.parseSummaryAndDetails(summaryRoot, detailsRoot),
    )
}

/**
 * Convenience helper that resolves the current parcel's UUID and fetches its [LandResourcesReport].
 */
internal suspend fun ViewerSession.requestCurrentParcelLandResourcesImpl(): CapabilityResourceResult<LandResourcesReport> {
    if (_capabilities.value["LandResources"].isNullOrBlank()) {
        return CapabilityResourceResult.CapabilityUnavailable
    }
    val parcelId = resolveParcelIdForLandResources(_parcel.value)
        ?: return CapabilityResourceResult.Error("Parcel ID unavailable")
    return requestLandResources(parcelId)
}

/**
 * Updates an object's physics shape type and extra physics properties via `ObjectFlagUpdate`
 * (`Low 94`) with an `ExtraPhysics` block while preserving the object's existing
 * `Physical`, `Temporary`, `Phantom`, and `Shadows` flags.
 */
internal fun ViewerSession.updateObjectPhysicsImpl(localId: Long, physics: ObjectPhysicsData) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    val clamped = physics.clamped()
    val flags = scene.get(localId)?.updateFlags ?: 0L
    val usePhysics = (flags and 0x00000001L) != 0L
    val isTemporary = (flags and 0x00000010L) != 0L
    val isPhantom = (flags and 0x00000400L) != 0L
    val castShadows = (flags and 0x00800000L) != 0L
    circuit!!.send(
        Messages.objectFlagUpdate(
            agentId = agentId,
            sessionId = sessionId,
            localId = localId,
            usePhysics = usePhysics,
            isTemporary = isTemporary,
            isPhantom = isPhantom,
            castShadows = castShadows,
            extraPhysics = clamped,
        ),
    )
    scene.updateObjectLocal(localId) { it.copy(physicsData = clamped) }
}
