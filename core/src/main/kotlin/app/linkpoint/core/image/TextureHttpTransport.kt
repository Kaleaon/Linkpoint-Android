package app.linkpoint.core.image

import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.net.capabilityAssetUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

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
    synchronized(rawMemLock) { val _ = rawMemLru.remove(id) }
    val cache = diskCache?.takeIf { it.enabled } ?: return
    val targetDirGen = expectedDirGeneration ?: cache.dirGeneration()
    val keys = listOfNotNull(cacheKey, compCacheKey)
    scope.launch(Dispatchers.IO) {
        val _ = runCatching {
            cache.removeKeys(keys, expectedDirGeneration = targetDirGen)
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
    if (inFlightRaw.containsKey(id)) return true
    return synchronized(rawMemLock) { rawMemLru.containsKey(id) }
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

private suspend fun TextureFetcher.fetchFromHttpWithRetry(id: UUID, url: String, isPreload: Boolean): ByteArray {
    val missTracker = TextureHttpMissTracker(telemetry::recordMiss)
    var lastError: Throwable? = null
    for (attempt in 0 until TextureFetcher.MAX_HTTP_ATTEMPTS) {
        try {
            val r = withContext(Dispatchers.IO) {
                if (isPreload) {
                    preloadHttpGate.withPermit {
                        missTracker.withPermit(httpGate) {
                            telemetry.beginHttpRequest()
                            val httpStartNs = System.nanoTime()
                            try {
                                http.get(url, TextureFetcher.HEADERS, TextureFetcher.TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes).also { response ->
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
                    }
                } else {
                    missTracker.withPermit(httpGate) {
                        telemetry.beginHttpRequest()
                        val httpStartNs = System.nanoTime()
                        try {
                            http.get(url, TextureFetcher.HEADERS, TextureFetcher.TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes).also { response ->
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
                }
            }
            if (r.ok) return r.body
            telemetry.recordHttpStatusError(r.status)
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
            delay(TextureFetcher.HTTP_RETRY_DELAY_MS)
        }
    }
    throw lastError ?: IOException("Texture $id: HTTP download failed")
}

internal suspend fun TextureFetcher.fetchRawBytes(
    id: UUID,
    cacheKey: String,
    capturedCap: String?,
    reqGen: Long,
    isPreload: Boolean = false,
): ByteArray {
    if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
    synchronized(rawMemLock) { rawMemLru[id] }?.let {
        telemetry.recordRawRamHit()
        return it
    }
    readDiskCachedRaw(cacheKey)?.let {
        telemetry.recordRawDiskHit()
        return it
    }

    val existing = inFlightRaw[id]
    if (existing != null && !existing.isCancelled) {
        telemetry.recordCoalescedJoin()
        existing.start()
        val bytes = existing.await().getOrThrow()
        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
        return bytes
    }

    val downloadJob = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        runCatching {
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            synchronized(rawMemLock) { rawMemLru[id] }?.let {
                telemetry.recordRawRamHit()
                return@runCatching it
            }
            readDiskCachedRaw(cacheKey)?.let {
                telemetry.recordRawDiskHit()
                return@runCatching it
            }
            if (_sceneFetchPaused) {
                throw CancellationException("Scene texture fetch paused")
            }
            val activeCap = capturedCap ?: capability()
                ?: throw NoCapabilityException("No capability for Texture $id")
            val expectedDirGen = diskCache?.dirGeneration()
            val url = capabilityAssetUrl(activeCap, "texture_id", id)
            val body = fetchFromHttpWithRetry(id, url, isPreload)
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            if (diskCache != null && diskCache.enabled) {
                writeDiskCachedRaw(cacheKey, body, expectedDirGeneration = expectedDirGen)
            } else {
                // Retain the raw bytes before this job completes and
                // leaves inFlightRaw, so a decode path arriving after
                // the download finishes -- but before the first decode
                // stores or drops its copy -- joins this download
                // instead of issuing a duplicate HTTP fetch (CI #7951
                // TextureFetcherConcurrencyTest coalescing failure).
                // Bounded by the rawMemLru promotion ring; a completed
                // full decode drops the entry again.
                synchronized(rawMemLock) {
                    if (generation.get() == reqGen) {
                        rawMemLru[id] = body
                    }
                }
            }
            body
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }
    val winner = inFlightRaw.putIfAbsent(id, downloadJob) ?: downloadJob
    if (winner === downloadJob) {
        if (generation.get() != reqGen) {
            val _ = inFlightRaw.remove(id, downloadJob)
            downloadJob.cancel()
            throw CancellationException("TextureFetcher reset for grid switch")
        }
        downloadJob.invokeOnCompletion { val _ = inFlightRaw.remove(id, downloadJob) }
    } else {
        downloadJob.cancel()
        telemetry.recordCoalescedJoin()
    }
    winner.start()
    val bytes = winner.await().getOrThrow()
    if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
    return bytes
}
