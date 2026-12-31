package app.linkpoint.core.image

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.cache.PartialCacheEntry
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

class TextureProgressiveRangeFetcherTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun noisyJ2k(
        size: Int,
        components: Int = 3,
        levels: Int = 4,
        seed: Int = 42,
    ): ByteArray {
        val rng = Random(seed)
        val pixels = ByteArray(size * size * components)
        rng.nextBytes(pixels)
        return J2kEncoder.encodeCodestream(
            pixels = pixels,
            width = size,
            height = size,
            components = components,
            levels = levels,
        )
    }

    private fun tempCacheDir(prefix: String): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "$prefix-${UUID.randomUUID()}")
        val _ = dir.mkdirs()
        return dir
    }

    private data class RecordedRequest(
        val url: String,
        val headers: Map<String, String>,
    )

    private fun parseRangeHeader(rangeHeader: String): Pair<Long, Long?>? {
        val trimmed = rangeHeader.trim()
        if (!trimmed.startsWith("bytes=")) return null
        val spec = trimmed.removePrefix("bytes=")
        val dash = spec.indexOf('-')
        if (dash <= 0) return null
        val start = spec.substring(0, dash).toLongOrNull() ?: return null
        val endStr = spec.substring(dash + 1)
        val end = if (endStr.isEmpty()) null else endStr.toLongOrNull()
        return start to end
    }

    private fun rangeServingHttp(
        payloadByTextureId: Map<UUID, ByteArray>,
        recorded: CopyOnWriteArrayList<RecordedRequest> = CopyOnWriteArrayList(),
        omitContentRangeOnContinuation: Boolean = false,
        ignoreRangeReturn200: Boolean = false,
        onBeforeResponse: (suspend (UUID, Map<String, String>) -> HttpResponse?)? = null,
    ): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val _ = recorded.add(RecordedRequest(url, headers))
            val idStr = url.substringAfter("texture_id=").substringBefore("&")
            val id = UUID.fromString(idStr)
            if (onBeforeResponse != null) {
                val override = onBeforeResponse(id, headers)
                if (override != null) return override
            }
            val full = payloadByTextureId[id] ?: return HttpResponse(404, ByteArray(0))
            val rangeHeader = headers.entries.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
            if (rangeHeader == null || ignoreRangeReturn200) {
                return HttpResponse(200, full)
            }
            val (start, requestedEnd) = parseRangeHeader(rangeHeader)
                ?: return HttpResponse(416, ByteArray(0))
            if (start < 0L || start >= full.size.toLong()) {
                return HttpResponse(416, ByteArray(0), mapOf("Content-Range" to "bytes */${full.size}"))
            }
            val end = minOf(requestedEnd ?: (full.size - 1).toLong(), (full.size - 1).toLong())
            if (end < start) {
                return HttpResponse(416, ByteArray(0), mapOf("Content-Range" to "bytes */${full.size}"))
            }
            val slice = full.copyOfRange(start.toInt(), end.toInt() + 1)
            val responseHeaders = if (omitContentRangeOnContinuation && start > 0L) {
                emptyMap()
            } else {
                mapOf("Content-Range" to "bytes $start-$end/${full.size}")
            }
            return HttpResponse(206, slice, responseHeaders)
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun prioritySchedulingGrantsAvatarBeforeNearWorldFarWorldAndPreloadUnderSaturation() = runBlocking {
        val scope = liveIoTestScope()
        try {
            val j2k = noisyJ2k(64, components = 3, levels = 2, seed = 1)
            val blockerId = UUID.randomUUID()
            val preloadId = UUID.randomUUID()
            val farId = UUID.randomUUID()
            val nearId = UUID.randomUUID()
            val avatarId = UUID.randomUUID()
            val payloads = mapOf(
                blockerId to j2k,
                preloadId to j2k,
                farId to j2k,
                nearId to j2k,
                avatarId to j2k,
            )

            val blockerEntered = CompletableDeferred<Unit>()
            val releaseBlocker = CompletableDeferred<Unit>()
            val dispatchOrder = CopyOnWriteArrayList<UUID>()

            val http = rangeServingHttp(
                payloadByTextureId = payloads,
                onBeforeResponse = { id, _ ->
                    val _ = dispatchOrder.add(id)
                    if (id == blockerId) {
                        val _ = blockerEntered.complete(Unit)
                        releaseBlocker.await()
                    }
                    null
                },
            )

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 512,
                maxHttpConcurrent = 1,
                maxConcurrent = 8,
                maxPreloadConcurrent = 4,
            )
            fetcher.httpGate.updateLimit(1)

            // 1. Occupy the single HTTP permit with blockerId.
            val blockerDeferred = fetcher.requestForDistanceDeferred(blockerId, targetMaxDimension = 512)!!
            blockerEntered.await()

            // 2. Queue PRELOAD, FAR_WORLD (64px cap), NEAR_WORLD (512px cap), and AVATAR (highPriority=true)
            // while the HTTP gate is saturated.
            val preloadDeferred = fetcher.requestMipDeferred(preloadId, targetMaxDimension = 64).deferred!!
            delay(15)
            val farDeferred = fetcher.requestForDistanceDeferred(farId, targetMaxDimension = 64)!!
            delay(15)
            val nearDeferred = fetcher.requestForDistanceDeferred(nearId, targetMaxDimension = 512)!!
            delay(15)
            val avatarDeferred = fetcher.requestForDistanceDeferred(avatarId, targetMaxDimension = 512, highPriority = true)!!
            delay(30)

            // 3. Release blocker so queued waiters are granted permits in strict priority order.
            val _ = releaseBlocker.complete(Unit)
            val results = listOf(blockerDeferred, preloadDeferred, farDeferred, nearDeferred, avatarDeferred).awaitAll()
            for (res in results) {
                assertNotNull("Expected every texture to decode", res.getOrNull())
            }

            // Blocker ran first, then AVATAR -> NEAR_WORLD -> FAR_WORLD -> PRELOAD.
            assertEquals(
                listOf(blockerId, avatarId, nearId, farId, preloadId),
                dispatchOrder.distinct(),
            )

            val rangeTelemetry = fetcher.rangeTelemetrySnapshot()
            assertTrue("AVATAR tier wait should be recorded", rangeTelemetry.waitFor(TextureHttpPriority.AVATAR).count >= 1)
            assertTrue("NEAR_WORLD tier wait should be recorded", rangeTelemetry.waitFor(TextureHttpPriority.NEAR_WORLD).count >= 1)
            assertTrue("FAR_WORLD tier wait should be recorded", rangeTelemetry.waitFor(TextureHttpPriority.FAR_WORLD).count >= 1)
            assertTrue("PRELOAD tier wait should be recorded", rangeTelemetry.waitFor(TextureHttpPriority.PRELOAD).count >= 1)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun inFlightPriorityPromotionBoostsQueuedPreloadRequestToAvatar() = runBlocking {
        val scope = liveIoTestScope()
        try {
            val j2k = noisyJ2k(64, components = 3, levels = 2, seed = 2)
            val blockerId = UUID.randomUUID()
            val promotedId = UUID.randomUUID()
            val farWorldId = UUID.randomUUID()
            val payloads = mapOf(
                blockerId to j2k,
                promotedId to j2k,
                farWorldId to j2k,
            )

            val blockerEntered = CompletableDeferred<Unit>()
            val releaseBlocker = CompletableDeferred<Unit>()
            val dispatchOrder = CopyOnWriteArrayList<UUID>()

            val http = rangeServingHttp(
                payloadByTextureId = payloads,
                onBeforeResponse = { id, _ ->
                    val _ = dispatchOrder.add(id)
                    if (id == blockerId) {
                        val _ = blockerEntered.complete(Unit)
                        releaseBlocker.await()
                    }
                    null
                },
            )

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 512,
                maxHttpConcurrent = 1,
                maxConcurrent = 8,
                maxPreloadConcurrent = 4,
            )
            fetcher.httpGate.updateLimit(1)

            val blockerDeferred = fetcher.requestForDistanceDeferred(blockerId, targetMaxDimension = 512)!!
            blockerEntered.await()

            // Queue promotedId at PRELOAD, then farWorldId at FAR_WORLD.
            val preloadDeferred = fetcher.requestMipDeferred(promotedId, targetMaxDimension = 64).deferred!!
            delay(20)
            val farDeferred = fetcher.requestForDistanceDeferred(farWorldId, targetMaxDimension = 64)!!
            delay(20)

            // Promote promotedId to AVATAR while it is still queued in httpGate.
            val avatarDeferred = fetcher.requestForDistanceDeferred(promotedId, targetMaxDimension = 512, highPriority = true)!!
            delay(20)

            val _ = releaseBlocker.complete(Unit)
            val _ = avatarDeferred.await()
            val _ = farDeferred.await()
            val _ = blockerDeferred.await()
            val _ = runCatching { preloadDeferred.await() }

            val orderedAfterBlocker = dispatchOrder.distinct().drop(1)
            assertEquals(
                "Promoted texture must be dispatched ahead of queued FAR_WORLD texture",
                promotedId,
                orderedAfterBlocker.firstOrNull(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun j2kHeaderDiscardByteBudgetAndOpenEndedRangeThreshold() = runBlocking {
        val scope = liveIoTestScope()
        try {
            val j2k = noisyJ2k(512, components = 3, levels = 4, seed = 3)
            val b64 = J2kHeader.discardByteBudget(j2k, targetMaxDimension = 64)
            val b128 = J2kHeader.discardByteBudget(j2k, targetMaxDimension = 128)
            val b256 = J2kHeader.discardByteBudget(j2k, targetMaxDimension = 256)
            val b512 = J2kHeader.discardByteBudget(j2k, targetMaxDimension = 512)

            assertNotNull(b64)
            assertNotNull(b128)
            assertNotNull(b256)
            assertNotNull(b512)
            assertTrue("discardLevels for 64px should be > 0", b64!!.discardLevels > 0)
            assertTrue("64px budget (${b64.estimatedBytes}) <= 128px budget (${b128!!.estimatedBytes})", b64.estimatedBytes <= b128.estimatedBytes)
            assertTrue("128px budget (${b128.estimatedBytes}) <= 256px budget (${b256!!.estimatedBytes})", b128.estimatedBytes <= b256.estimatedBytes)
            assertTrue("256px budget (${b256.estimatedBytes}) <= 512px budget (${b512!!.estimatedBytes})", b256.estimatedBytes <= b512.estimatedBytes)
            assertEquals(0, b512.discardLevels)

            // Initial prefix budget returns bounded values for previews/caps and null for uncapped full requests.
            val previewBudget = J2kHeader.initialPrefixByteBudget(targetMaxDimension = 64, maxDimension = 512, isPreviewMip = true)
            val cappedBudget = J2kHeader.initialPrefixByteBudget(targetMaxDimension = 128, maxDimension = 512, isPreviewMip = false)
            val fullBudget = J2kHeader.initialPrefixByteBudget(targetMaxDimension = 512, maxDimension = 512, isPreviewMip = false)
            assertNotNull(previewBudget)
            assertNotNull(cappedBudget)
            assertNull(fullBudget)
            assertTrue(previewBudget!! >= J2kHeader.MIN_DISCARD_PREFIX_BYTES)

            val fetcher = TextureFetcher(
                http = rangeServingHttp(emptyMap()),
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 512,
            )

            // Verify continuation offset-overlap rule (requestedOffset - 1) and open-ended full-res continuation.
            val partialEntry = PartialCacheEntry(
                data = j2k.copyOf(1024),
                storedBytes = 1024,
                totalBytes = 100_000L,
                isComplete = false,
            )
            val cappedContinuation = fetcher.buildRangeFetchPlan(
                existingPartial = partialEntry,
                targetMaxDimension = 128,
                isPreload = false,
                forceFull = false,
            )
            assertEquals(1023, cappedContinuation.overlapStart)
            assertTrue(cappedContinuation.isContinuation)
            assertNotNull(cappedContinuation.rangeHeader)
            assertTrue(
                "Continuation Range must start at 1023, got ${cappedContinuation.rangeHeader}",
                cappedContinuation.rangeHeader!!.startsWith("bytes=1023-"),
            )

            val fullContinuation = fetcher.buildRangeFetchPlan(
                existingPartial = partialEntry,
                targetMaxDimension = 512,
                isPreload = false,
                forceFull = false,
            )
            assertEquals("bytes=1023-99999", fullContinuation.rangeHeader)
            assertFalse(fullContinuation.isOpenEnded)
            assertTrue(fullContinuation.isContinuation)

            val unknownTotalPartial = PartialCacheEntry(
                data = j2k.copyOf(1024),
                storedBytes = 1024,
                totalBytes = -1L,
                isComplete = false,
            )
            val unknownTotalContinuation = fetcher.buildRangeFetchPlan(
                existingPartial = unknownTotalPartial,
                targetMaxDimension = 512,
                isPreload = false,
                forceFull = false,
            )
            assertEquals("bytes=1023-", unknownTotalContinuation.rangeHeader)
            assertTrue(unknownTotalContinuation.isOpenEnded)

            // Verify 32 MB open-ended Range heuristic when totalBytes exceeds threshold.
            val hugePartial = PartialCacheEntry(
                data = j2k.copyOf(1024),
                storedBytes = 1024,
                totalBytes = J2kHeader.OPEN_ENDED_RANGE_THRESHOLD_BYTES + 4096L,
                isComplete = false,
            )
            val hugeFull = fetcher.buildRangeFetchPlan(
                existingPartial = hugePartial,
                targetMaxDimension = 512,
                isPreload = false,
                forceFull = false,
            )
            assertEquals("bytes=1023-", hugeFull.rangeHeader)
            assertTrue(hugeFull.isOpenEnded)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun range206PreviewMipAndContinuationUpgradeUseOffsetOverlapAndPartialDiskCache() = runBlocking {
        val scope = liveIoTestScope()
        val cacheDir = tempCacheDir("lp-partial-range")
        try {
            // 256x256 noisy 3-channel J2K with 4 DWT levels produces a substantial codestream (> 40 KB)
            // so the 64px preview Range request fetches only a prefix and the 256px upgrade sends a continuation.
            val j2k = noisyJ2k(256, components = 3, levels = 4, seed = 7)
            assertTrue("Expected test J2K to exceed initial 64px prefix budget", j2k.size > 20_000)

            val id = UUID.randomUUID()
            val recorded = CopyOnWriteArrayList<RecordedRequest>()
            val http = rangeServingHttp(mapOf(id to j2k), recorded = recorded)
            val diskCache = DiskByteCache(cacheDir, initialMaxBytes = 10L * 1024L * 1024L)

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 256,
                diskCache = diskCache,
            )

            // Step 1: Request 64px preview mip -> should send Range: bytes=0-... with Accept: image/x-j2c.
            val mip = fetcher.requestMipDeferred(id, targetMaxDimension = 64).deferred!!.await().getOrNull()
            assertNotNull("Expected preview mip to decode from partial 206 prefix", mip)
            assertTrue("Preview mip dimensions should be <= 64", maxOf(mip!!.width, mip.height) <= 64)
            assertEquals("Expected exactly 1 HTTP request for preview mip", 1, recorded.size)
            val firstReq = recorded[0]
            assertEquals("image/x-j2c", firstReq.headers["Accept"])
            val firstRange = firstReq.headers["Range"]
            assertNotNull("Preview mip must send a Range header", firstRange)
            assertTrue("First range must start at 0: $firstRange", firstRange!!.startsWith("bytes=0-"))

            val storedPartial = diskCache.getPartial(id, "texture")
            assertNotNull("Partial prefix must be persisted to DiskByteCache", storedPartial)
            assertFalse("Partial prefix should not be marked complete yet", storedPartial!!.isComplete)
            assertEquals(j2k.size.toLong(), storedPartial.totalBytes)
            assertTrue("Stored partial bytes must be strictly less than total size", storedPartial.storedBytes < j2k.size.toLong())
            val firstStoredBytes = storedPartial.storedBytes

            // Step 2: Upgrade to full 256px -> should reuse partial prefix and send continuation Range with offset - 1 overlap.
            val full = fetcher.requestForDistanceDeferred(id, targetMaxDimension = 256)!!.await().getOrNull()
            assertNotNull("Expected upgraded full texture to decode", full)
            assertEquals(256, full!!.width)
            assertEquals(256, full.height)
            assertEquals("Expected a single continuation HTTP request on upgrade", 2, recorded.size)

            val secondRange = recorded[1].headers["Range"]
            assertNotNull("Continuation must send a Range header", secondRange)
            val expectedStart = firstStoredBytes - 1L
            assertTrue(
                "Continuation Range must start at storedBytes - 1 ($expectedStart), got $secondRange",
                secondRange!!.startsWith("bytes=$expectedStart-"),
            )

            // Full raw bytes should now be promoted to the complete disk cache.
            val fullCached = diskCache.get(fetcher.cacheKeyFor(id))
            assertNotNull("Complete texture should be promoted to full DiskByteCache", fullCached)
            assertArrayEquals("Reassembled bytes must match original codestream byte-for-byte", j2k, fullCached)

            val telemetry = fetcher.telemetrySnapshot()
            assertEquals(2L, telemetry.rangeRequests)
            assertTrue("Expected at least 1 partial cache hit", telemetry.partialCacheHits >= 1L)
            assertEquals(1L, telemetry.continuationFetches)
            assertEquals(0L, telemetry.fullBodyFallbacks)
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun continuationHandlesMissingContentRangeAndOneByteOverlapEof() = runBlocking {
        val scope = liveIoTestScope()
        val cacheDir = tempCacheDir("lp-partial-no-cr")
        try {
            val j2k = noisyJ2k(256, components = 3, levels = 4, seed = 9)
            val id = UUID.randomUUID()
            val diskCache = DiskByteCache(cacheDir, initialMaxBytes = 10L * 1024L * 1024L)

            // Pre-seed a partial cache entry that actually already has all bytes except we don't know totalBytes yet,
            // so the continuation Range: bytes=(len-1)-... receives just the 1-byte overlap without Content-Range.
            val _ = diskCache.putPartialImmediate(
                id = id,
                type = "texture",
                entry = PartialCacheEntry(
                    data = j2k,
                    storedBytes = j2k.size,
                    totalBytes = -1L,
                    isComplete = false,
                ),
            )

            val recorded = CopyOnWriteArrayList<RecordedRequest>()
            val http = rangeServingHttp(
                payloadByTextureId = mapOf(id to j2k),
                recorded = recorded,
                omitContentRangeOnContinuation = true,
            )

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 256,
                diskCache = diskCache,
            )

            val tex = fetcher.requestForDistanceDeferred(id, targetMaxDimension = 256)!!.await().getOrNull()
            assertNotNull("Texture should decode cleanly when 1-byte overlap signals EOF without Content-Range", tex)
            assertEquals(256, tex!!.width)
            assertEquals(1, recorded.size)
            assertEquals("bytes=${j2k.size - 1}-", recorded[0].headers["Range"])
            assertArrayEquals(j2k, diskCache.get(fetcher.cacheKeyFor(id)))
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun serverReturning200OkFullBodyFallbackStoresCompleteAndCountsFallback() = runBlocking {
        val scope = liveIoTestScope()
        val cacheDir = tempCacheDir("lp-200-fallback")
        try {
            val j2k = noisyJ2k(256, components = 3, levels = 4, seed = 11)
            val id = UUID.randomUUID()
            val recorded = CopyOnWriteArrayList<RecordedRequest>()
            val http = rangeServingHttp(
                payloadByTextureId = mapOf(id to j2k),
                recorded = recorded,
                ignoreRangeReturn200 = true,
            )
            val diskCache = DiskByteCache(cacheDir, initialMaxBytes = 10L * 1024L * 1024L)

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 256,
                diskCache = diskCache,
            )

            val mip = fetcher.requestMipDeferred(id, targetMaxDimension = 64).deferred!!.await().getOrNull()
            assertNotNull("Preview mip should succeed on 200 OK fallback", mip)
            assertEquals(1, recorded.size)
            assertNotNull("Request should still have attempted Range", recorded[0].headers["Range"])
            assertArrayEquals(j2k, diskCache.get(fetcher.cacheKeyFor(id)))

            val telemetry = fetcher.telemetrySnapshot()
            assertEquals(1L, telemetry.rangeRequests)
            assertEquals(1L, telemetry.fullBodyFallbacks)
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun http416RangeNotSatisfiableEvictsPartialAndFallsBackToFullGet() = runBlocking {
        val scope = liveIoTestScope()
        val cacheDir = tempCacheDir("lp-416-fallback")
        try {
            val j2k = noisyJ2k(128, components = 3, levels = 3, seed = 13)
            val id = UUID.randomUUID()
            val diskCache = DiskByteCache(cacheDir, initialMaxBytes = 10L * 1024L * 1024L)

            // Seed a stale partial entry larger than the actual server asset so continuation Range triggers 416.
            val stalePartial = ByteArray(j2k.size + 4096) { 0x55 }
            val _ = diskCache.putPartialImmediate(
                id = id,
                type = "texture",
                entry = PartialCacheEntry(
                    data = stalePartial,
                    storedBytes = stalePartial.size,
                    totalBytes = stalePartial.size.toLong() + 8192L,
                    isComplete = false,
                ),
            )

            val recorded = CopyOnWriteArrayList<RecordedRequest>()
            val http = rangeServingHttp(mapOf(id to j2k), recorded = recorded)

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 128,
                diskCache = diskCache,
            )

            val tex = fetcher.requestForDistanceDeferred(id, targetMaxDimension = 128)!!.await().getOrNull()
            assertNotNull("Texture should recover from 416 via full GET fallback", tex)
            assertEquals(128, tex!!.width)
            assertEquals("Expected Range attempt (416) followed by full GET (200)", 2, recorded.size)
            assertNotNull("First request should have Range header", recorded[0].headers["Range"])
            assertNull("Fallback GET after 416 must omit Range header", recorded[1].headers["Range"])
            assertNull("Stale partial entry must be evicted after 416", diskCache.getPartial(id, "texture"))
            assertArrayEquals(j2k, diskCache.get(fetcher.cacheKeyFor(id)))
            assertEquals(1L, fetcher.telemetrySnapshot().fullBodyFallbacks)
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun http404IsTemporaryCooldownAnd503HonorsRetryAfter() = runBlocking {
        val scope = liveIoTestScope()
        try {
            val j2k = noisyJ2k(64, components = 3, levels = 2, seed = 15)
            val id404 = UUID.randomUUID()
            val id503 = UUID.randomUUID()
            val nowMs = AtomicLong(1_000L)
            val attempts404 = AtomicInteger(0)
            val attempts503 = AtomicInteger(0)
            val recordedDelays = CopyOnWriteArrayList<Long>()

            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    val id = UUID.fromString(url.substringAfter("texture_id=").substringBefore("&"))
                    return when (id) {
                        id404 -> {
                            val attempt = attempts404.incrementAndGet()
                            if (attempt == 1) HttpResponse(404, ByteArray(0)) else HttpResponse(200, j2k)
                        }

                        id503 -> {
                            val attempt = attempts503.incrementAndGet()
                            if (attempt == 1) {
                                HttpResponse(503, ByteArray(0), mapOf("Retry-After" to "2"))
                            } else {
                                HttpResponse(200, j2k)
                            }
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 64,
                failureRetryAfterMs = 5_000L,
                failureClock = { nowMs.get() },
            )
            fetcher.httpRetryDelay = { delayMs ->
                val _ = recordedDelays.add(delayMs)
            }

            // 1. 404 records an expiring failure tombstone (not permanent).
            assertNull(fetcher.requestForDistanceDeferred(id404, targetMaxDimension = 64)!!.await().getOrNull())
            assertEquals(1, attempts404.get())

            // Within cooldown, repeated request hits tombstone without network call.
            assertNull(fetcher.requestForDistanceDeferred(id404, targetMaxDimension = 64)!!.await().getOrNull())
            assertEquals(1, attempts404.get())

            // After cooldown expires, retry succeeds.
            nowMs.addAndGet(6_000L)
            assertNotNull(fetcher.requestForDistanceDeferred(id404, targetMaxDimension = 64)!!.await().getOrNull())
            assertEquals(2, attempts404.get())

            // 2. 503 with Retry-After: 2 delays 2000ms and succeeds on retry.
            assertNotNull(fetcher.requestForDistanceDeferred(id503, targetMaxDimension = 64)!!.await().getOrNull())
            assertEquals(2, attempts503.get())
            assertEquals(listOf(2_000L), recordedDelays.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun diskByteCachePartialEntriesUseAtomicWriteAndPersistMetadata() {
        val cacheDir = tempCacheDir("lp-disk-partial-atomic")
        try {
            val cache = DiskByteCache(cacheDir, initialMaxBytes = 1024L * 1024L)
            val id = UUID.randomUUID()
            val prefix = ByteArray(1234) { idx -> (idx * 7).toByte() }
            val entry = PartialCacheEntry(
                data = prefix,
                storedBytes = prefix.size,
                totalBytes = 98_765L,
                isComplete = false,
            )

            assertTrue(cache.putPartialImmediate(id, "texture", entry))
            assertTrue(cache.containsPartial(id, "texture"))
            assertFalse("Different asset type must not collide", cache.containsPartial(id, "mesh"))

            // No leftover .tmp files in cache directory (atomic write-temp-then-rename).
            val tmpFiles = cacheDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue("Expected no leftover .tmp files, found $tmpFiles", tmpFiles.isEmpty())

            val loaded = cache.getPartial(id, "texture")
            assertNotNull(loaded)
            assertEquals(1234, loaded!!.storedBytes)
            assertEquals(98_765L, loaded.totalBytes)
            assertFalse(loaded.isComplete)
            assertArrayEquals(prefix, loaded.data)

            // Eviction removes only the partial key.
            assertTrue(cache.removePartial(id, "texture"))
            assertNull(cache.getPartial(id, "texture"))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun truncatedUnparseablePrefixFallsBackToFullDownloadAndEvictsPartial() = runBlocking {
        val scope = liveIoTestScope()
        val cacheDir = tempCacheDir("lp-truncated-fallback")
        try {
            val j2k = noisyJ2k(256, components = 3, levels = 4, seed = 21)
            val id = UUID.randomUUID()
            val diskCache = DiskByteCache(cacheDir, initialMaxBytes = 10L * 1024L * 1024L)
            val recorded = CopyOnWriteArrayList<RecordedRequest>()

            // Return a truncated 206 prefix containing only the header (no tile-part packets) on Range requests,
            // and the full valid J2K on non-Range fallback requests.
            val headerOnlyPrefix = j2k.copyOf(128)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    val _ = recorded.add(RecordedRequest(url, headers))
                    val rangeHeader = headers.entries.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
                    return if (rangeHeader != null) {
                        HttpResponse(
                            206,
                            headerOnlyPrefix,
                            mapOf("Content-Range" to "bytes 0-${headerOnlyPrefix.size - 1}/${j2k.size}"),
                        )
                    } else {
                        HttpResponse(200, j2k)
                    }
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://asset.example.test/cap/textures" },
                maxDimension = 256,
                diskCache = diskCache,
            )

            val mip = fetcher.requestMipDeferred(id, targetMaxDimension = 64).deferred!!.await().getOrNull()
            assertNotNull("Expected fallback full download to succeed after truncated prefix fails to decode", mip)
            assertEquals("Expected Range request followed by full fallback GET", 2, recorded.size)
            assertNotNull("First request should be a Range request", recorded[0].headers["Range"])
            assertNull("Second request should be a full GET fallback", recorded[1].headers["Range"])
            assertNull("Corrupt/unusable partial entry must be evicted", diskCache.getPartial(id, "texture"))
            assertArrayEquals(j2k, diskCache.get(fetcher.cacheKeyFor(id)))
            assertEquals(1L, fetcher.telemetrySnapshot().fullBodyFallbacks)
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }
}
