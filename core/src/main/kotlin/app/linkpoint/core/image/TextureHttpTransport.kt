package app.linkpoint.core.image

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.cache.PartialCacheEntry
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.net.PriorityToken
import app.linkpoint.core.net.capabilityAssetUrl
import app.linkpoint.core.scene.MeshSliceDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

internal const val TEXTURE_PARTIAL_CACHE_TYPE: String = "texture"

/** Result of a raw texture fetch (either a complete codestream or a progressive prefix). */
internal data class TextureRawFetchResult(
    val bytes: ByteArray,
    val isComplete: Boolean,
    val totalBytes: Long,
    val fromPartialCache: Boolean,
)

internal data class RangeFetchPlan(
    val rangeHeader: String?,
    val existingPrefix: ByteArray?,
    val overlapStart: Int,
    val expectedOverlapSize: Int?,
    val isOpenEnded: Boolean,
    val isContinuation: Boolean,
    val knownTotalBytes: Long,
)

/**
 * Evict raw/compressed disk entries (and the in-memory raw ring) after a
 * decode failure so the next post-cooldown request refetches from the
 * network instead of re-decoding poisoned bytes. Fire-and-forget on IO:
 * decode failure paths must not stall on disk deletes.
 */
internal fun TextureFetcher.evictRawAfterDecodeFailure(
    id: UUID,
    cacheKey: String,
    compCacheKey: String?,
    expectedDirGeneration: Long? = null,
) {
    synchronized(rawMemLock) {
        val _ = rawMemLru.remove(id)
        val _ = rawPartialMemLru.remove(id)
    }
    val cache = diskCache?.takeIf { it.enabled } ?: return
    val targetDirGen = expectedDirGeneration ?: cache.dirGeneration()
    val keys = listOfNotNull(
        cacheKey,
        DiskByteCache.partialKey(id, TEXTURE_PARTIAL_CACHE_TYPE),
        compCacheKey,
    )
    scope.launch(Dispatchers.IO) {
        val _ = runCatching {
            cache.removeKeys(keys, expectedDirGeneration = targetDirGen)
        }
    }
}

/** Synchronously evicts any partial prefix for [id] from RAM and disk before a full-download fallback. */
internal suspend fun TextureFetcher.evictPartialRaw(
    id: UUID,
    expectedDirGeneration: Long? = null,
) {
    synchronized(rawMemLock) {
        val _ = rawPartialMemLru.remove(id)
    }
    val cache = diskCache?.takeIf { it.enabled } ?: return
    val targetDirGen = expectedDirGeneration ?: cache.dirGeneration()
    withContext(Dispatchers.IO) {
        diskGate.withPermit {
            val _ = runCatching {
                cache.removePartial(id, TEXTURE_PARTIAL_CACHE_TYPE, expectedDirGeneration = targetDirGen)
            }
        }
    }
}

internal suspend fun TextureFetcher.readCompressedDiskCache(
    compCacheKey: String,
    targetMaxDimension: Int,
    profile: TextureCompressionProfile,
    usage: TextureUsage,
    highPriority: Boolean = false,
    distantOrPressured: Boolean = false,
    expectedDirGeneration: Long? = null,
): TextureData? {
    val readDirGen = expectedDirGeneration ?: diskCache?.dirGeneration()
    val blob = readDiskCachedRaw(compCacheKey) ?: return null
    val decoded = CompressedTextureCacheCodec.decode(blob, targetMaxDimension)
    if (decoded == null) {
        // Undecodable compressed entry: evict instead of re-reading it
        // on every request.
        diskCache?.takeIf { it.enabled }?.let { cache ->
            withContext(Dispatchers.IO) {
                val _ = runCatching {
                    cache.removeKeys(
                        listOf(compCacheKey),
                        expectedDirGeneration = readDirGen,
                    )
                }
            }
        }
        return null
    }
    if (decoded.usage != usage) return null
    if (decoded.pixelFormat != expectedPixelFormatFor(decoded.hasAlpha, usage, profile, highPriority, distantOrPressured)) {
        return null
    }
    if (decoded.width > targetMaxDimension || decoded.height > targetMaxDimension) return null
    return decoded
}

internal suspend fun TextureFetcher.writeCompressedDiskCache(
    compCacheKey: String,
    data: TextureData,
    expectedDirGeneration: Long? = null,
) {
    val blob = CompressedTextureCacheCodec.encode(data) ?: return
    writeDiskCachedRaw(compCacheKey, blob, expectedDirGeneration = expectedDirGeneration)
}

internal fun TextureFetcher.hasLocalRaw(id: UUID, cacheKey: String): Boolean {
    if (diskCache?.contains(cacheKey) == true) return true
    if (diskCache?.containsPartial(id, TEXTURE_PARTIAL_CACHE_TYPE) == true) return true
    if (inFlightRaw.containsKey(id)) return true
    return synchronized(rawMemLock) { rawMemLru.containsKey(id) || rawPartialMemLru.containsKey(id) }
}

internal fun TextureFetcher.tryReserveStagedBytes(bytes: Long): Boolean {
    if (bytes <= 0L) return true
    while (true) {
        val current = stagedRawBytes.get()
        if (current + bytes > maxStagedRawBytesLimit) return false
        if (stagedRawBytes.compareAndSet(current, current + bytes)) return true
    }
}

internal suspend fun TextureFetcher.readDiskCachedRaw(cacheKey: String): ByteArray? {
    val cache = diskCache ?: return null
    if (!cache.enabled) return null
    return withContext(Dispatchers.IO) {
        diskGate.withPermit {
            cache.get(cacheKey)
        }
    }
}

internal suspend fun TextureFetcher.readPartialRaw(id: UUID): PartialCacheEntry? {
    synchronized(rawMemLock) { rawPartialMemLru[id] }?.let { return it }
    val cache = diskCache ?: return null
    if (!cache.enabled) return null
    return withContext(Dispatchers.IO) {
        diskGate.withPermit {
            cache.getPartial(id, TEXTURE_PARTIAL_CACHE_TYPE)
        }
    }
}

internal suspend fun TextureFetcher.writeDiskCachedRaw(
    cacheKey: String,
    data: ByteArray,
    expectedDirGeneration: Long? = null,
) {
    val cache = diskCache ?: return
    if (!cache.enabled || data.isEmpty()) return
    withContext(Dispatchers.IO) {
        diskGate.withPermit {
            cache.put(cacheKey, data, expectedDirGeneration = expectedDirGeneration)
        }
    }
}

internal suspend fun TextureFetcher.writePartialDiskCachedRaw(
    id: UUID,
    entry: PartialCacheEntry,
    expectedDirGeneration: Long? = null,
) {
    val cache = diskCache ?: return
    if (!cache.enabled || entry.data.isEmpty()) return
    withContext(Dispatchers.IO) {
        diskGate.withPermit {
            cache.putPartial(id, TEXTURE_PARTIAL_CACHE_TYPE, entry, expectedDirGeneration = expectedDirGeneration)
        }
    }
}

private fun TextureFetcher.partialSatisfiesTarget(
    entry: PartialCacheEntry,
    targetMaxDimension: Int,
    isPreload: Boolean,
): Boolean {
    if (entry.isComplete) return true
    if (entry.totalBytes >= 0L && entry.data.size.toLong() >= entry.totalBytes) return true
    val effectiveMax = maxDimension.coerceAtLeast(1)
    if (!isPreload && targetMaxDimension >= effectiveMax) return false
    val budget = J2kHeader.discardByteBudget(entry.data, targetMaxDimension) ?: return false
    return !budget.isFullResolution && entry.data.size >= budget.estimatedBytes
}

internal fun TextureFetcher.buildRangeFetchPlan(
    existingPartial: PartialCacheEntry?,
    targetMaxDimension: Int,
    isPreload: Boolean,
    forceFull: Boolean,
): RangeFetchPlan {
    if (forceFull) {
        return RangeFetchPlan(
            rangeHeader = null,
            existingPrefix = null,
            overlapStart = 0,
            expectedOverlapSize = null,
            isOpenEnded = false,
            isContinuation = false,
            knownTotalBytes = -1L,
        )
    }

    val effectiveMax = maxDimension.coerceAtLeast(1)
    if (existingPartial != null && existingPartial.data.isNotEmpty()) {
        val existingBytes = existingPartial.data
        val existingOffset = existingBytes.size
        // Official Second Life offset-overlap rule: request starting at (requestedOffset - 1)
        // with (size + 1) so services omitting Content-Range on 206 still identify EOF without 416.
        val overlapStart = existingOffset - 1
        val headerBudget = J2kHeader.discardByteBudget(existingBytes, targetMaxDimension)
        val wantComplete = (!isPreload && targetMaxDimension >= effectiveMax) ||
            headerBudget == null ||
            headerBudget.isFullResolution

        val knownTotal = existingPartial.totalBytes
        if (wantComplete) {
            if (knownTotal > existingOffset.toLong() && knownTotal < J2kHeader.OPEN_ENDED_RANGE_THRESHOLD_BYTES.toLong()) {
                val rangeEnd = knownTotal - 1L
                val expectedOverlap = (rangeEnd - overlapStart.toLong() + 1L).toInt()
                return RangeFetchPlan(
                    rangeHeader = "bytes=$overlapStart-$rangeEnd",
                    existingPrefix = existingBytes,
                    overlapStart = overlapStart,
                    expectedOverlapSize = expectedOverlap,
                    isOpenEnded = false,
                    isContinuation = true,
                    knownTotalBytes = knownTotal,
                )
            }
            return RangeFetchPlan(
                rangeHeader = "bytes=$overlapStart-",
                existingPrefix = existingBytes,
                overlapStart = overlapStart,
                expectedOverlapSize = null,
                isOpenEnded = true,
                isContinuation = true,
                knownTotalBytes = knownTotal,
            )
        }

        val targetTotal = maxOf(
            headerBudget.estimatedBytes,
            existingOffset + J2kHeader.MIN_DISCARD_PREFIX_BYTES,
        )
        if (targetTotal >= J2kHeader.OPEN_ENDED_RANGE_THRESHOLD_BYTES) {
            return RangeFetchPlan(
                rangeHeader = "bytes=$overlapStart-",
                existingPrefix = existingBytes,
                overlapStart = overlapStart,
                expectedOverlapSize = null,
                isOpenEnded = true,
                isContinuation = true,
                knownTotalBytes = knownTotal,
            )
        }
        val cappedTotal = if (knownTotal > existingOffset.toLong()) {
            minOf(targetTotal.toLong(), knownTotal).toInt()
        } else {
            targetTotal
        }
        val additionalSize = (cappedTotal - existingOffset).coerceAtLeast(1)
        val overlapSize = additionalSize + 1
        val rangeEnd = overlapStart + overlapSize - 1
        return RangeFetchPlan(
            rangeHeader = "bytes=$overlapStart-$rangeEnd",
            existingPrefix = existingBytes,
            overlapStart = overlapStart,
            expectedOverlapSize = overlapSize,
            isOpenEnded = false,
            isContinuation = true,
            knownTotalBytes = knownTotal,
        )
    }

    val initialBudget = J2kHeader.initialPrefixByteBudget(
        targetMaxDimension = targetMaxDimension,
        maxDimension = effectiveMax,
        isPreviewMip = isPreload,
    )
    if (initialBudget != null) {
        val header = if (initialBudget >= J2kHeader.OPEN_ENDED_RANGE_THRESHOLD_BYTES) {
            "bytes=0-"
        } else {
            "bytes=0-${initialBudget - 1}"
        }
        return RangeFetchPlan(
            rangeHeader = header,
            existingPrefix = null,
            overlapStart = 0,
            expectedOverlapSize = if (initialBudget >= J2kHeader.OPEN_ENDED_RANGE_THRESHOLD_BYTES) null else initialBudget,
            isOpenEnded = initialBudget >= J2kHeader.OPEN_ENDED_RANGE_THRESHOLD_BYTES,
            isContinuation = false,
            knownTotalBytes = -1L,
        )
    }

    return RangeFetchPlan(
        rangeHeader = null,
        existingPrefix = null,
        overlapStart = 0,
        expectedOverlapSize = null,
        isOpenEnded = false,
        isContinuation = false,
        knownTotalBytes = -1L,
    )
}

private suspend fun TextureFetcher.executeHttpGet(
    url: String,
    headers: Map<String, String>,
    isPreload: Boolean,
    priorityToken: PriorityToken<TextureHttpPriority>,
    missTracker: TextureHttpMissTracker,
): HttpResponse = withContext(Dispatchers.IO) {
    val usePreloadGate = isPreload && priorityToken.priority == TextureHttpPriority.PRELOAD
    if (usePreloadGate) {
        preloadHttpGate.withPermit {
            missTracker.withPermit(
                gate = httpGate,
                token = priorityToken,
                onWaitRecorded = rangeTelemetry::recordTierWaitNanos,
            ) {
                performTimedHttpGet(url, headers)
            }
        }
    } else {
        missTracker.withPermit(
            gate = httpGate,
            token = priorityToken,
            onWaitRecorded = rangeTelemetry::recordTierWaitNanos,
        ) {
            performTimedHttpGet(url, headers)
        }
    }
}

private suspend fun TextureFetcher.performTimedHttpGet(
    url: String,
    headers: Map<String, String>,
): HttpResponse {
    telemetry.beginHttpRequest()
    val httpStartNs = System.nanoTime()
    return try {
        http.get(
            url = url,
            headers = headers,
            timeoutMs = TextureFetcher.TIMEOUT_MS,
            maxResponseBytes = effectiveMaxResponseBytes,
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
        throw e
    } finally {
        telemetry.endHttpRequest()
    }
}

private suspend fun TextureFetcher.fetchFullFallbackAfterRangeFailure(
    id: UUID,
    url: String,
    isPreload: Boolean,
    priorityToken: PriorityToken<TextureHttpPriority>,
    missTracker: TextureHttpMissTracker,
    expectedDirGen: Long?,
): TextureRawFetchResult {
    evictPartialRaw(id, expectedDirGeneration = expectedDirGen)
    rangeTelemetry.recordFullBodyFallback()
    telemetry.recordFullBodyFallback()
    val fullPlan = RangeFetchPlan(
        rangeHeader = null,
        existingPrefix = null,
        overlapStart = 0,
        expectedOverlapSize = null,
        isOpenEnded = false,
        isContinuation = false,
        knownTotalBytes = -1L,
    )
    return fetchFromHttpWithRetry(
        id = id,
        url = url,
        isPreload = isPreload,
        priorityToken = priorityToken,
        plan = fullPlan,
        missTracker = missTracker,
        expectedDirGen = expectedDirGen,
    )
}

private suspend fun TextureFetcher.fetchFromHttpWithRetry(
    id: UUID,
    url: String,
    isPreload: Boolean,
    priorityToken: PriorityToken<TextureHttpPriority>,
    plan: RangeFetchPlan,
    missTracker: TextureHttpMissTracker = TextureHttpMissTracker(telemetry::recordMiss),
    expectedDirGen: Long? = null,
): TextureRawFetchResult {
    val headers = if (plan.rangeHeader != null) {
        mapOf(
            "Accept" to "image/x-j2c",
            "Range" to plan.rangeHeader,
        )
    } else {
        TextureFetcher.HEADERS
    }
    if (plan.rangeHeader != null) {
        rangeTelemetry.recordRangeRequest()
        telemetry.recordRangeRequest()
        if (plan.isContinuation) {
            rangeTelemetry.recordContinuationFetch()
            telemetry.recordContinuationFetch()
        }
    }

    var lastError: Throwable? = null
    for (attempt in 0 until TextureFetcher.MAX_HTTP_ATTEMPTS) {
        var retryDelayMs = TextureFetcher.HTTP_RETRY_DELAY_MS
        try {
            val r = executeHttpGet(
                url = url,
                headers = headers,
                isPreload = isPreload,
                priorityToken = priorityToken,
                missTracker = missTracker,
            )
            if (r.status == 416 && plan.rangeHeader != null) {
                telemetry.recordHttpStatusError(r.status)
                return fetchFullFallbackAfterRangeFailure(
                    id = id,
                    url = url,
                    isPreload = isPreload,
                    priorityToken = priorityToken,
                    missTracker = missTracker,
                    expectedDirGen = expectedDirGen,
                )
            }
            if (r.ok) {
                val parsed = interpretRangeResponse(id, r, plan)
                if (parsed != null) return parsed
                // Overlap mismatch or inconsistent Content-Range: evict stale partial and fall back to full GET.
                return fetchFullFallbackAfterRangeFailure(
                    id = id,
                    url = url,
                    isPreload = isPreload,
                    priorityToken = priorityToken,
                    missTracker = missTracker,
                    expectedDirGen = expectedDirGen,
                )
            }
            telemetry.recordHttpStatusError(r.status)
            if (r.status == 503 || r.status == 429) {
                MeshSliceDownloader.parseRetryAfterMs(r.header("Retry-After"), httpClock())?.let { parsedDelay ->
                    retryDelayMs = parsedDelay
                }
            }
            val err = HttpStatusException(r.status, "Texture $id: HTTP ${r.status}")
            if (err.isPermanentClientError) throw err
            lastError = err
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.isPermanentClientError) throw e
            lastError = e
        } catch (e: IOException) {
            telemetry.recordHttpTransportError(e)
            lastError = e
        }
        if (attempt + 1 < TextureFetcher.MAX_HTTP_ATTEMPTS) {
            telemetry.recordHttpRetry()
            httpRetryDelay(retryDelayMs)
        }
    }
    throw lastError ?: IOException("Texture $id: HTTP download failed")
}

private fun TextureFetcher.interpretRangeResponse(
    id: UUID,
    response: HttpResponse,
    plan: RangeFetchPlan,
): TextureRawFetchResult? {
    val body = response.body
    if (plan.rangeHeader == null) {
        return TextureRawFetchResult(
            bytes = body,
            isComplete = true,
            totalBytes = body.size.toLong(),
            fromPartialCache = false,
        )
    }

    if (response.status == 200) {
        rangeTelemetry.recordFullBodyFallback()
        telemetry.recordFullBodyFallback()
        return TextureRawFetchResult(
            bytes = body,
            isComplete = true,
            totalBytes = body.size.toLong(),
            fromPartialCache = false,
        )
    }

    // 206 Partial Content (or 2xx partial response)
    val contentRange = MeshSliceDownloader.parseContentRange(response.header("Content-Range"))
    val existing = plan.existingPrefix
    if (existing == null) {
        // Initial prefix fetch starting at byte 0.
        val knownTotal = contentRange?.total?.takeIf { it >= 0L } ?: -1L
        val isComplete = when {
            knownTotal >= 0L && body.size.toLong() >= knownTotal -> true
            plan.isOpenEnded -> true
            knownTotal < 0L && plan.expectedOverlapSize != null && body.size < plan.expectedOverlapSize -> true
            else -> false
        }
        val effectiveTotal = if (isComplete && knownTotal < 0L) body.size.toLong() else knownTotal
        return TextureRawFetchResult(
            bytes = body,
            isComplete = isComplete,
            totalBytes = effectiveTotal,
            fromPartialCache = false,
        )
    }

    // Continuation range fetch using the official offset-overlap rule (overlapStart = existing.size - 1).
    val existingLen = existing.size
    val overlapByte = existing[existingLen - 1]
    val knownTotal = contentRange?.total?.takeIf { it >= 0L } ?: plan.knownTotalBytes

    if (contentRange != null) {
        if (contentRange.start == 0L) {
            val isComplete = (knownTotal >= 0L && body.size.toLong() >= knownTotal) || plan.isOpenEnded
            val effectiveTotal = if (isComplete && knownTotal < 0L) body.size.toLong() else knownTotal
            return TextureRawFetchResult(
                bytes = body,
                isComplete = isComplete,
                totalBytes = effectiveTotal,
                fromPartialCache = false,
            )
        }
        if (contentRange.start == plan.overlapStart.toLong()) {
            if (body.isEmpty() || body[0] != overlapByte) {
                return null
            }
            val appendedLen = body.size - 1
            val combinedLen = existingLen.toLong() + appendedLen.toLong()
            if (combinedLen > effectiveMaxResponseBytes.toLong()) {
                throw IOException("Texture $id exceeds $effectiveMaxResponseBytes byte limit ($combinedLen bytes)")
            }
            val stitched = if (appendedLen == 0) {
                existing
            } else {
                ByteArray(combinedLen.toInt()).also { out ->
                    existing.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = existingLen)
                    body.copyInto(out, destinationOffset = existingLen, startIndex = 1, endIndex = body.size)
                }
            }
            val isComplete = when {
                knownTotal >= 0L && stitched.size.toLong() >= knownTotal -> true
                appendedLen == 0 -> true
                plan.isOpenEnded -> true
                knownTotal < 0L && plan.expectedOverlapSize != null && body.size < plan.expectedOverlapSize -> true
                else -> false
            }
            val effectiveTotal = if (isComplete && knownTotal < 0L) stitched.size.toLong() else knownTotal
            return TextureRawFetchResult(
                bytes = stitched,
                isComplete = isComplete,
                totalBytes = effectiveTotal,
                fromPartialCache = false,
            )
        }
        if (contentRange.start == existingLen.toLong()) {
            val combinedLen = existingLen.toLong() + body.size.toLong()
            if (combinedLen > effectiveMaxResponseBytes.toLong()) {
                throw IOException("Texture $id exceeds $effectiveMaxResponseBytes byte limit ($combinedLen bytes)")
            }
            val stitched = existing + body
            val isComplete = when {
                knownTotal >= 0L && stitched.size.toLong() >= knownTotal -> true
                body.isEmpty() -> true
                plan.isOpenEnded -> true
                else -> false
            }
            val effectiveTotal = if (isComplete && knownTotal < 0L) stitched.size.toLong() else knownTotal
            return TextureRawFetchResult(
                bytes = stitched,
                isComplete = isComplete,
                totalBytes = effectiveTotal,
                fromPartialCache = false,
            )
        }
        return null
    }

    // Missing Content-Range on 206: use the overlap byte at index 0 to validate continuity & detect EOF.
    if (body.isEmpty()) {
        return TextureRawFetchResult(
            bytes = existing,
            isComplete = true,
            totalBytes = existingLen.toLong(),
            fromPartialCache = false,
        )
    }
    if (body[0] == overlapByte) {
        val appendedLen = body.size - 1
        val combinedLen = existingLen.toLong() + appendedLen.toLong()
        if (combinedLen > effectiveMaxResponseBytes.toLong()) {
            throw IOException("Texture $id exceeds $effectiveMaxResponseBytes byte limit ($combinedLen bytes)")
        }
        val stitched = if (appendedLen == 0) {
            existing
        } else {
            ByteArray(combinedLen.toInt()).also { out ->
                existing.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = existingLen)
                body.copyInto(out, destinationOffset = existingLen, startIndex = 1, endIndex = body.size)
            }
        }
        val isComplete = when {
            appendedLen == 0 -> true
            knownTotal >= 0L && stitched.size.toLong() >= knownTotal -> true
            plan.isOpenEnded -> true
            plan.expectedOverlapSize != null && body.size < plan.expectedOverlapSize -> true
            else -> false
        }
        val effectiveTotal = if (isComplete && knownTotal < 0L) stitched.size.toLong() else knownTotal
        return TextureRawFetchResult(
            bytes = stitched,
            isComplete = isComplete,
            totalBytes = effectiveTotal,
            fromPartialCache = false,
        )
    }
    // Some non-compliant servers return the entire file from offset 0 with status 206 and no Content-Range.
    if (body.size >= existingLen && existingPrefixMatches(body, existing)) {
        rangeTelemetry.recordFullBodyFallback()
        telemetry.recordFullBodyFallback()
        return TextureRawFetchResult(
            bytes = body,
            isComplete = true,
            totalBytes = body.size.toLong(),
            fromPartialCache = false,
        )
    }
    return null
}

private fun existingPrefixMatches(candidate: ByteArray, prefix: ByteArray): Boolean {
    if (candidate.size < prefix.size) return false
    for (i in prefix.indices) {
        if (candidate[i] != prefix[i]) return false
    }
    return true
}

private fun TextureFetcher.isExpectedDirGeneration(expectedDirGen: Long?): Boolean = expectedDirGen == null || diskCache?.dirGeneration() == expectedDirGen

internal suspend fun TextureFetcher.fetchRawBytes(
    id: UUID,
    cacheKey: String,
    capturedCap: String?,
    reqGen: Long,
    expectedDirGen: Long? = diskCache?.dirGeneration(),
    isPreload: Boolean = false,
    priority: TextureHttpPriority = if (isPreload) TextureHttpPriority.PRELOAD else TextureHttpPriority.NEAR_WORLD,
    targetMaxDimension: Int = maxDimension,
    forceFull: Boolean = false,
): TextureRawFetchResult {
    if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
    synchronized(rawMemLock) { rawMemLru[id] }?.let {
        telemetry.recordRawRamHit()
        return TextureRawFetchResult(bytes = it, isComplete = true, totalBytes = it.size.toLong(), fromPartialCache = false)
    }
    if (isExpectedDirGeneration(expectedDirGen)) {
        readDiskCachedRaw(cacheKey)?.let {
            telemetry.recordRawDiskHit()
            return TextureRawFetchResult(bytes = it, isComplete = true, totalBytes = it.size.toLong(), fromPartialCache = false)
        }
    }

    if (!forceFull && isExpectedDirGeneration(expectedDirGen)) {
        readPartialRaw(id)?.let { partial ->
            if (isExpectedDirGeneration(expectedDirGen) && partialSatisfiesTarget(partial, targetMaxDimension, isPreload)) {
                rangeTelemetry.recordPartialCacheHit()
                telemetry.recordPartialCacheHit()
                telemetry.recordRawDiskHit()
                return TextureRawFetchResult(
                    bytes = partial.data,
                    isComplete = partial.isComplete,
                    totalBytes = partial.totalBytes,
                    fromPartialCache = true,
                )
            }
        }
    }

    val existing = inFlightRaw[id]
    if (existing != null && !existing.deferred.isCancelled) {
        val _ = existing.priorityToken.promote(priority)
        telemetry.recordCoalescedJoin()
        existing.deferred.start()
        val joined = existing.deferred.await().getOrThrow()
        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
        val joinedSatisfies = joined.isComplete || (
            !forceFull && partialSatisfiesTarget(
                PartialCacheEntry(
                    data = joined.bytes,
                    storedBytes = joined.bytes.size,
                    totalBytes = joined.totalBytes,
                    isComplete = joined.isComplete,
                ),
                targetMaxDimension = targetMaxDimension,
                isPreload = isPreload,
            )
            )
        if (joinedSatisfies) {
            return joined
        }
        // The joined job only downloaded a smaller prefix; fall through to issue a continuation fetch.
    }

    val priorityToken = PriorityToken(priority)
    val initialBudget = if (forceFull) {
        null
    } else {
        J2kHeader.initialPrefixByteBudget(targetMaxDimension, maxDimension, isPreload)
    }
    val isFullRequest = forceFull || initialBudget == null

    val downloadJob = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        runCatching {
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            synchronized(rawMemLock) { rawMemLru[id] }?.let {
                telemetry.recordRawRamHit()
                return@runCatching TextureRawFetchResult(bytes = it, isComplete = true, totalBytes = it.size.toLong(), fromPartialCache = false)
            }
            if (isExpectedDirGeneration(expectedDirGen)) {
                readDiskCachedRaw(cacheKey)?.let {
                    telemetry.recordRawDiskHit()
                    return@runCatching TextureRawFetchResult(bytes = it, isComplete = true, totalBytes = it.size.toLong(), fromPartialCache = false)
                }
            }
            val existingPartial = if (forceFull || !isExpectedDirGeneration(expectedDirGen)) {
                null
            } else {
                readPartialRaw(id)
            }
            if (existingPartial != null && isExpectedDirGeneration(expectedDirGen) && partialSatisfiesTarget(existingPartial, targetMaxDimension, isPreload)) {
                rangeTelemetry.recordPartialCacheHit()
                telemetry.recordPartialCacheHit()
                telemetry.recordRawDiskHit()
                return@runCatching TextureRawFetchResult(
                    bytes = existingPartial.data,
                    isComplete = existingPartial.isComplete,
                    totalBytes = existingPartial.totalBytes,
                    fromPartialCache = true,
                )
            }
            if (_sceneFetchPaused) {
                throw CancellationException("Scene texture fetch paused")
            }
            val activeCap = capturedCap ?: capability()
                ?: throw NoCapabilityException("No capability for Texture $id")
            val url = capabilityAssetUrl(activeCap, "texture_id", id)
            val safeExistingPartial = if (isExpectedDirGeneration(expectedDirGen)) existingPartial else null
            val plan = buildRangeFetchPlan(
                existingPartial = safeExistingPartial,
                targetMaxDimension = targetMaxDimension,
                isPreload = isPreload,
                forceFull = forceFull,
            )
            if (plan.isContinuation) {
                rangeTelemetry.recordPartialCacheHit()
                telemetry.recordPartialCacheHit()
            }
            val fetched = fetchFromHttpWithRetry(
                id = id,
                url = url,
                isPreload = isPreload,
                priorityToken = priorityToken,
                plan = plan,
                expectedDirGen = expectedDirGen,
            )
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            if (isExpectedDirGeneration(expectedDirGen)) {
                persistFetchedRaw(
                    id = id,
                    cacheKey = cacheKey,
                    fetched = fetched,
                    reqGen = reqGen,
                    expectedDirGen = expectedDirGen,
                )
            }
            fetched
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }
    val inFlightEntry = TextureFetcher.InFlightRawFetch(
        deferred = downloadJob,
        priorityToken = priorityToken,
        targetBytes = initialBudget,
        isFullRequest = isFullRequest,
    )
    val winner = inFlightRaw.putIfAbsent(id, inFlightEntry) ?: inFlightEntry
    if (winner === inFlightEntry) {
        if (generation.get() != reqGen) {
            val _ = inFlightRaw.remove(id, inFlightEntry)
            downloadJob.cancel()
            throw CancellationException("TextureFetcher reset for grid switch")
        }
        downloadJob.invokeOnCompletion { val _ = inFlightRaw.remove(id, inFlightEntry) }
    } else {
        downloadJob.cancel()
        val _ = winner.priorityToken.promote(priority)
        telemetry.recordCoalescedJoin()
    }
    winner.deferred.start()
    val result = winner.deferred.await().getOrThrow()
    if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
    if (winner !== inFlightEntry && !result.isComplete) {
        val satisfies = !forceFull && partialSatisfiesTarget(
            PartialCacheEntry(
                data = result.bytes,
                storedBytes = result.bytes.size,
                totalBytes = result.totalBytes,
                isComplete = result.isComplete,
            ),
            targetMaxDimension = targetMaxDimension,
            isPreload = isPreload,
        )
        if (!satisfies) {
            return fetchRawBytes(
                id = id,
                cacheKey = cacheKey,
                capturedCap = capturedCap,
                reqGen = reqGen,
                expectedDirGen = expectedDirGen,
                isPreload = isPreload,
                priority = priority,
                targetMaxDimension = targetMaxDimension,
                forceFull = forceFull,
            )
        }
    }
    return result
}

private suspend fun TextureFetcher.persistFetchedRaw(
    id: UUID,
    cacheKey: String,
    fetched: TextureRawFetchResult,
    reqGen: Long,
    expectedDirGen: Long?,
) {
    if (fetched.isComplete) {
        if (diskCache != null && diskCache.enabled) {
            writeDiskCachedRaw(cacheKey, fetched.bytes, expectedDirGeneration = expectedDirGen)
            evictPartialRaw(id, expectedDirGeneration = expectedDirGen)
        } else {
            synchronized(rawMemLock) {
                if (generation.get() == reqGen) {
                    rawMemLru[id] = fetched.bytes
                    val _ = rawPartialMemLru.remove(id)
                }
            }
        }
    } else {
        val entry = PartialCacheEntry(
            data = fetched.bytes,
            storedBytes = fetched.bytes.size,
            totalBytes = fetched.totalBytes,
            isComplete = false,
        )
        if (diskCache != null && diskCache.enabled) {
            writePartialDiskCachedRaw(id, entry, expectedDirGeneration = expectedDirGen)
        } else {
            synchronized(rawMemLock) {
                if (generation.get() == reqGen) {
                    rawPartialMemLru[id] = entry
                }
            }
        }
    }
}

/**
 * Decodes [initial] at [discardLevels], allowing truncated codestream parsing when [initial] is a
 * partial prefix. If a truncated prefix fails to decode (for example, a non-progressive file),
 * evicts the partial prefix, fetches the complete file once, and decodes the full codestream.
 */
internal suspend fun TextureFetcher.decodeWithPartialFallback(
    id: UUID,
    cacheKey: String,
    capturedCap: String?,
    reqGen: Long,
    priority: TextureHttpPriority,
    initial: TextureRawFetchResult,
    discardLevels: Int,
    targetMaxDimension: Int,
    isPreload: Boolean,
    expectedDirGen: Long? = null,
): J2kImage {
    if (initial.isComplete) {
        return J2kDecoder.decode(
            initial.bytes,
            discardLevels = discardLevels,
            maxSourcePixels = maxSourcePixels,
            allowTruncated = false,
        )
    }
    return try {
        J2kDecoder.decode(
            initial.bytes,
            discardLevels = discardLevels,
            maxSourcePixels = maxSourcePixels,
            allowTruncated = true,
        )
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        // Truncated prefix could not decode (e.g., non-progressive CPRL/PCRL or missing header/LL).
        // Evict the partial entry and fall back to a full download once.
        rangeTelemetry.recordFullBodyFallback()
        telemetry.recordFullBodyFallback()
        evictPartialRaw(id, expectedDirGeneration = expectedDirGen)
        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
        val full = fetchRawBytes(
            id = id,
            cacheKey = cacheKey,
            capturedCap = capturedCap,
            reqGen = reqGen,
            expectedDirGen = expectedDirGen,
            isPreload = isPreload,
            priority = priority,
            targetMaxDimension = targetMaxDimension,
            forceFull = true,
        )
        val fullDiscard = J2kHeader.discardLevelsFor(full.bytes, targetMaxDimension)
        J2kDecoder.decode(
            full.bytes,
            discardLevels = fullDiscard,
            maxSourcePixels = maxSourcePixels,
            allowTruncated = false,
        )
    }
}
