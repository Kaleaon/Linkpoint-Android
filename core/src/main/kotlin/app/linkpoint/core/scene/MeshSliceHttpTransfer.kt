package app.linkpoint.core.scene

import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.net.PriorityToken
import app.linkpoint.core.net.capabilityAssetUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal suspend fun MeshSliceDownloader.fetchHeader(
    id: UUID,
    priority: MeshRequestPriority,
    reqGen: Long,
    bypassDisk: Boolean,
    allowOpaqueBody: Boolean,
    onActiveHttpChanged: ((Boolean) -> Unit)? = null,
): Result<MeshSliceDownloader.HeaderFetchResult> {
    if (!bypassDisk) {
        if (allowOpaqueBody) {
            ramOpaque[id]?.let { raw ->
                touchRamKey(MeshSliceDownloader.opaqueRamKey(id))
                return Result.success(MeshSliceDownloader.HeaderFetchResult.Opaque(raw))
            }
        }
        ramHeaders[id]?.let { cached ->
            touchRamKey(MeshSliceDownloader.headerRamKey(id))
            return Result.success(
                MeshSliceDownloader.HeaderFetchResult.Parsed(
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
    lateinit var job: Deferred<Result<MeshSliceDownloader.HeaderFetchResult>>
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
                    val diskHeaderBytes = withContext(ioDispatcher) { dc.get(MeshSliceDownloader.headerDiskKey(id)) }
                    if (diskHeaderBytes != null) {
                        val parsed = runCatching { LlMesh.parseHeader(diskHeaderBytes) }.getOrNull()
                        if (parsed != null) {
                            telemetry.recordDiskHit()
                            putRamHeader(id, parsed, diskHeaderBytes, reqGen)
                            return@runCatching MeshSliceDownloader.HeaderFetchResult.Parsed(
                                header = parsed,
                                rawBytes = diskHeaderBytes,
                                fromDisk = true,
                                expectedDirGen = null,
                            )
                        } else {
                            // Corrupted disk header: evict immediately and refetch from network.
                            withContext(ioDispatcher) {
                                dc.removeKeys(listOf(MeshSliceDownloader.headerDiskKey(id)), expectedDirGeneration = probeDirGen)
                            }
                        }
                    } else if (allowOpaqueBody) {
                        val legacyBytes = withContext(ioDispatcher) { dc.get(MeshSliceDownloader.legacyDiskKey(id)) }
                        if (legacyBytes != null) {
                            telemetry.recordDiskHit()
                            putRamOpaque(id, legacyBytes, reqGen)
                            return@runCatching MeshSliceDownloader.HeaderFetchResult.Opaque(legacyBytes)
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
            if (parsedOutcome is MeshSliceDownloader.HeaderFetchResult.Parsed && shouldPersistHeader) {
                diskCache?.takeIf { it.enabled }?.let { dc ->
                    withContext(ioDispatcher) {
                        dc.put(
                            MeshSliceDownloader.headerDiskKey(id),
                            parsedOutcome.rawBytes,
                            expectedDirGeneration = parsedOutcome.expectedDirGen,
                        )
                    }
                }
            }
            parsedOutcome
        }.onFailure { err ->
            if (err is CancellationException) throw err
            val unwrapped = if (err is MeshSliceDownloader.RetryAfterFailureException) err.causeError else err
            val retryDelay = (err as? MeshSliceDownloader.RetryAfterFailureException)?.retryAfterDelayMs
            recordFailure(id, unwrapped, retryAfterDelayMs = retryDelay, reqGen = reqGen)
        }
    }

    val entry = MeshSliceDownloader.InFlightEntry(job, entryToken, activeHttpCount)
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

internal suspend fun MeshSliceDownloader.downloadHeaderFromNetwork(
    id: UUID,
    priorityToken: PriorityToken<MeshRequestPriority>,
    reqGen: Long,
    allowOpaqueBody: Boolean,
    activeHttpCounter: AtomicInteger,
    onActiveHttpChanged: ((Boolean) -> Unit)?,
): Pair<MeshSliceDownloader.HeaderFetchResult, Boolean> {
    val activeCap = capability() ?: throw NoCapabilityException("No capability for Mesh $id")
    val url = capabilityAssetUrl(activeCap, MeshSliceDownloader.QUERY_PARAM, id)
    val expectedDirGen = diskCache?.dirGeneration()
    val responseLimit = maxResponseBytes

    telemetry.recordMiss()
    val initialRangeEnd = minOf(MeshSliceDownloader.INITIAL_HEADER_RANGE_BYTES - 1, responseLimit - 1).coerceAtLeast(0)
    var response = executeHttpGet(
        id = id,
        url = url,
        headers = mapOf(
            "Accept" to MeshSliceDownloader.MESH_ACCEPT_HEADER,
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
            headers = mapOf("Accept" to MeshSliceDownloader.MESH_ACCEPT_HEADER),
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
        MeshSliceDownloader.parseContentRange(response.header("Content-Range"))?.total ?: -1L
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
                return MeshSliceDownloader.HeaderFetchResult.Opaque(accumulated) to false
            }
            throw e
        }

        when (parseAttempt) {
            is LlMesh.HeaderParseResult.Complete -> {
                val header = parseAttempt.header
                val rawHeaderBytes = accumulated.copyOfRange(0, header.headerEnd)
                putRamHeader(id, header, rawHeaderBytes, reqGen)
                piggybackCompleteSlices(id, header, accumulated, reqGen)
                return MeshSliceDownloader.HeaderFetchResult.Parsed(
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
                        return MeshSliceDownloader.HeaderFetchResult.Opaque(accumulated) to false
                    }
                    throw IllegalArgumentException("Truncated mesh header for $id (${accumulated.size} bytes)")
                }
                // Header exceeds 4096 bytes: fetch next chunk up to responseLimit.
                val nextStart = accumulated.size
                val chunkSize = minOf(accumulated.size.coerceAtLeast(MeshSliceDownloader.INITIAL_HEADER_RANGE_BYTES), responseLimit - nextStart)
                val nextEnd = nextStart + chunkSize - 1
                var nextResp = executeHttpGet(
                    id = id,
                    url = url,
                    headers = mapOf(
                        "Accept" to MeshSliceDownloader.MESH_ACCEPT_HEADER,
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
                        headers = mapOf("Accept" to MeshSliceDownloader.MESH_ACCEPT_HEADER),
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
                    val cr = MeshSliceDownloader.parseContentRange(nextResp.header("Content-Range"))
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

internal suspend fun MeshSliceDownloader.handleRangeNotSatisfiableFallback(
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
): MeshSliceDownloader.ContiguousFetchOutcome {
    // Evict stale header from RAM and disk before issuing a full GET without Range.
    removeRamKey(MeshSliceDownloader.headerRamKey(id))
    ramHeaders.remove(id)
    diskCache?.takeIf { it.enabled }?.let { dc ->
        withContext(ioDispatcher) { dc.removeKeys(listOf(MeshSliceDownloader.headerDiskKey(id))) }
    }
    val fullResp = executeHttpGet(
        id = id,
        url = url,
        headers = mapOf("Accept" to MeshSliceDownloader.MESH_ACCEPT_HEADER),
        priorityToken = priorityToken,
        reqGen = reqGen,
        responseLimit = responseLimit,
        activeHttpCounter = activeHttpCounter,
        onActiveHttpChanged = onActiveHttpChanged,
    )
    ensureOkOrThrow(id, fullResp)
    return extractFromFullBody200(id, fullResp.body, reqGen, expectedDirGen, lod, includeSkin)
}

internal suspend fun MeshSliceDownloader.extractFromFullBody200(
    id: UUID,
    body: ByteArray,
    reqGen: Long,
    expectedDirGen: Long?,
    lod: String,
    includeSkin: Boolean,
): MeshSliceDownloader.ContiguousFetchOutcome {
    val freshHeader = LlMesh.parseHeader(body)
    val freshRawHeader = body.copyOfRange(0, freshHeader.headerEnd)
    putRamHeader(id, freshHeader, freshRawHeader, reqGen)
    piggybackCompleteSlices(id, freshHeader, body, reqGen)
    diskCache?.takeIf { it.enabled }?.let { dc ->
        withContext(ioDispatcher) {
            dc.put(MeshSliceDownloader.headerDiskKey(id), freshRawHeader, expectedDirGeneration = expectedDirGen)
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
    return MeshSliceDownloader.ContiguousFetchOutcome(freshHeader, freshRawHeader, lodBytes, skinBytes, expectedDirGen)
}

internal suspend fun MeshSliceDownloader.executeHttpGet(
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

internal suspend fun MeshSliceDownloader.performHttpGet(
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
            timeoutMs = MeshSliceDownloader.HTTP_TIMEOUT_MS,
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
        throw CancellationException("MeshSliceDownloader reset for grid switch")
    }
    if (r.body.size > responseLimit) {
        telemetry.recordHttpError()
        throw IOException("Mesh $id exceeds $responseLimit byte limit (${r.body.size} bytes)")
    }
    return r
}

internal fun MeshSliceDownloader.ensureOkOrThrow(id: UUID, response: HttpResponse) {
    if (response.ok) return
    telemetry.recordHttpStatusError(response.status)
    val statusEx = HttpStatusException(response.status, "Mesh $id: HTTP ${response.status}")
    if (response.status == 503 || response.status == 429) {
        val retryDelay = MeshSliceDownloader.parseRetryAfterMs(response.header("Retry-After"), clock())
        if (retryDelay != null) {
            throw MeshSliceDownloader.RetryAfterFailureException(statusEx, retryDelay)
        }
    }
    throw statusEx
}

internal fun MeshSliceDownloader.extractRangePayload(
    response: HttpResponse,
    requestedStart: Int,
    requestedSize: Int,
    id: UUID,
): ByteArray {
    val body = response.body
    val cr = MeshSliceDownloader.parseContentRange(response.header("Content-Range"))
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
internal fun MeshSliceDownloader.piggybackCompleteSlices(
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
            putRamSlice(id, MeshSliceDownloader.SKIN_SLICE_NAME, prefixFromZero.copyOfRange(start, end), reqGen)
        }
    }
}
