package app.linkpoint.core.image

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.cache.PartialCacheEntry
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Deterministic offline JVM benchmarks for progressive HTTP range texture fetching across:
 * - [J2kHeader] (`probe`, `discardByteBudget`, `initialPrefixByteBudget`, `recommendedTargetDimension`)
 * - [TextureHttpPriority] (`classifyTextureHttpPriority`, [TextureRangeTelemetryCounters])
 * - [TextureFetcher.buildRangeFetchPlan] and [TextureFetcher.fetchRawBytes] progressive prefix +
 *   overlap continuation fetching using an offline stub [Http] transport that preserves opaque
 *   `http://` capability URLs verbatim.
 */
class TextureHttpRangeTransportBenchmarkTest {

    private companion object {
        // Official ViewerAsset-style cleartext CDN capability URL preserved verbatim with http:// scheme.
        const val VERBATIM_HTTP_CAP_URL = "http://asset-cdn.glb.agni.lindenlab.com/cap/textures"
    }

    private fun buildSyntheticJ2k(
        size: Int,
        components: Int,
        levels: Int,
        seed: Int,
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

    private fun offlineRangeStubHttp(
        payloadByTextureId: Map<UUID, ByteArray>,
        expectedCapPrefix: String,
        omitContentRangeOnOddStart: Boolean = false,
        observedHttpSchemeCount: AtomicInteger,
    ): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            if (url.startsWith(expectedCapPrefix)) {
                val _ = observedHttpSchemeCount.incrementAndGet()
            }
            val idStr = url.substringAfter("texture_id=").substringBefore("&")
            val id = UUID.fromString(idStr)
            val full = payloadByTextureId[id] ?: return HttpResponse(404, ByteArray(0))
            val rangeHeader = headers["Range"]
                ?: headers.entries.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
                ?: return HttpResponse(200, full)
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
            val responseHeaders = if (omitContentRangeOnOddStart && start > 0L && (start and 1L) == 1L) {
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
        ): HttpResponse = HttpResponse(501, ByteArray(0))
    }

    @Test
    fun benchmarkJ2kHeaderPriorityAndProgressiveRangeTransport() = runBlocking {
        val j2kPayloads = Array(4) { idx ->
            buildSyntheticJ2k(
                size = if ((idx and 1) == 0) 256 else 512,
                components = if ((idx and 2) == 0) 3 else 4,
                levels = 5,
                seed = 101 + idx * 37,
            )
        }
        for (payload in j2kPayloads) {
            val meta = J2kHeader.probe(payload)
            assertNotNull("Expected valid J2K SIZ metadata", meta)
            assertNotNull("Expected valid J2K discard byte budget", J2kHeader.discardByteBudget(payload, 128))
        }

        val targetDims = intArrayOf(64, 128, 256, 512)
        val distances = floatArrayOf(4f, 18f, 45f, 110f)
        val telemetryCounters = TextureRangeTelemetryCounters()

        val tempDir = File(System.getProperty("java.io.tmpdir"), "tex-range-bench-${UUID.randomUUID()}")
        val _ = tempDir.mkdirs()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val observedHttpSchemeCount = AtomicInteger(0)

        val textureIds = Array(8) { idx -> UUID(0x7000L + idx.toLong(), 0x8000L + idx.toLong()) }
        val payloadMap = LinkedHashMap<UUID, ByteArray>(textureIds.size)
        for (i in textureIds.indices) {
            payloadMap[textureIds[i]] = j2kPayloads[i % j2kPayloads.size]
        }

        val stubHttp = offlineRangeStubHttp(
            payloadByTextureId = payloadMap,
            expectedCapPrefix = "$VERBATIM_HTTP_CAP_URL?texture_id=",
            omitContentRangeOnOddStart = true,
            observedHttpSchemeCount = observedHttpSchemeCount,
        )

        val diskCache = DiskByteCache(
            initialDir = tempDir,
            initialMaxBytes = 16L * 1024L * 1024L,
        )
        val fetcher = TextureFetcher(
            http = stubHttp,
            scope = scope,
            capability = { VERBATIM_HTTP_CAP_URL },
            diskCache = diskCache,
            maxDimension = 512,
            maxHttpConcurrent = 4,
            maxConcurrent = 8,
            maxPreloadConcurrent = 4,
        )

        val partialEntries = Array(j2kPayloads.size) { idx ->
            val full = j2kPayloads[idx]
            val prefixLen = minOf(J2kHeader.MIN_DISCARD_PREFIX_BYTES, full.size / 2).coerceAtLeast(128)
            PartialCacheEntry(
                data = full.copyOf(prefixLen),
                storedBytes = prefixLen,
                totalBytes = full.size.toLong(),
                isComplete = false,
            )
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runJ2kHeaderAndPriorityBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val payload = j2kPayloads[i % j2kPayloads.size]
                val targetDim = targetDims[i % targetDims.size]
                val recDim = J2kHeader.recommendedTargetDimension(
                    distanceMeters = distances[i % distances.size],
                    boundingRadiusMeters = 1.5f + (i and 3) * 0.75f,
                    maxDimension = 512,
                    discardBoost = i and 1,
                    isAvatarOrAttachment = (i and 7) == 0,
                )
                val meta = J2kHeader.probe(payload)
                val budget = J2kHeader.discardByteBudget(payload, targetDim)
                val initialBudget = J2kHeader.initialPrefixByteBudget(
                    targetMaxDimension = targetDim,
                    maxDimension = 512,
                    isPreviewMip = (i and 3) == 0,
                )
                val priority = classifyTextureHttpPriority(
                    highPriority = (i and 7) == 0,
                    isPreload = (i and 3) == 1,
                    targetMaxDimension = targetDim,
                    effectiveMaxDimension = 512,
                )
                telemetryCounters.recordRangeRequest()
                telemetryCounters.recordTierWaitNanos(priority, (i and 63).toLong() * 1_000L)
                val plan = fetcher.buildRangeFetchPlan(
                    existingPartial = if ((i and 1) == 0) partialEntries[i % partialEntries.size] else null,
                    targetMaxDimension = targetDim,
                    isPreload = (i and 3) == 1,
                    forceFull = false,
                )
                acc += recDim.toLong() +
                    (meta?.width?.toLong() ?: 0L) +
                    (budget?.estimatedBytes?.toLong() ?: 0L) +
                    (initialBudget?.toLong() ?: 0L) +
                    priority.ordinal.toLong() +
                    plan.overlapStart.toLong() +
                    (plan.rangeHeader?.length?.toLong() ?: 0L)
            }
            val snap = telemetryCounters.snapshot()
            return acc + snap.rangeRequests + snap.avatarWait.count
        }

        suspend fun runProgressiveRangeFetchBatch(iterations: Int): Long {
            var acc = 0L
            val reqGen = fetcher.generation.get()
            for (i in 0 until iterations) {
                val id = textureIds[i % textureIds.size]
                val cacheKey = "bench_tex_$i"
                fetcher.evictPartialRaw(id)
                // Step 1: Preview/distance-capped initial Range GET (206 Partial Content).
                val preview = fetcher.fetchRawBytes(
                    id = id,
                    cacheKey = cacheKey,
                    capturedCap = VERBATIM_HTTP_CAP_URL,
                    reqGen = reqGen,
                    isPreload = true,
                    priority = TextureHttpPriority.PRELOAD,
                    targetMaxDimension = 64,
                    forceFull = false,
                )
                // Step 2: Continuation Range GET using overlap byte to reach full resolution.
                val full = fetcher.fetchRawBytes(
                    id = id,
                    cacheKey = cacheKey,
                    capturedCap = VERBATIM_HTTP_CAP_URL,
                    reqGen = reqGen,
                    isPreload = false,
                    priority = TextureHttpPriority.AVATAR,
                    targetMaxDimension = 512,
                    forceFull = false,
                )
                acc += preview.bytes.size.toLong() + full.bytes.size.toLong() + (if (full.isComplete) 1L else 0L)
            }
            return acc
        }

        try {
            // Sanity check progressive fetch preserves verbatim http:// capability URL and completes codestream.
            val sanityHeaderAcc = runJ2kHeaderAndPriorityBatch(iterations = 16)
            assertNotEquals("Expected non-zero J2K header/priority checksum", 0L, sanityHeaderAcc)
            val sanityFetchAcc = runProgressiveRangeFetchBatch(iterations = 2)
            assertTrue("Expected positive progressive fetch checksum", sanityFetchAcc > 0L)
            assertTrue(
                "Expected offline HTTP transport to observe verbatim http:// capability URLs",
                observedHttpSchemeCount.get() >= 2,
            )
            val refId = textureIds[0]
            val refExpected = payloadMap.getValue(refId)
            fetcher.evictPartialRaw(refId)
            val verifiedFull = fetcher.fetchRawBytes(
                id = refId,
                cacheKey = "verify_full",
                capturedCap = VERBATIM_HTTP_CAP_URL,
                reqGen = fetcher.generation.get(),
                isPreload = false,
                priority = TextureHttpPriority.NEAR_WORLD,
                targetMaxDimension = 512,
                forceFull = false,
            )
            assertTrue("Expected verified full fetch to be complete", verifiedFull.isComplete)
            assertEquals("Expected stitched codestream size to match source", refExpected.size, verifiedFull.bytes.size)

            // Warmup JIT
            repeat(24) {
                blackhole.consume(runJ2kHeaderAndPriorityBatch(iterations = 256))
            }
            repeat(12) {
                blackhole.consume(runProgressiveRangeFetchBatch(iterations = 4))
            }

            val samples = 35
            val headerPlanSamplesNs = LongArray(samples)
            val progressiveFetchSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val hAcc = runJ2kHeaderAndPriorityBatch(iterations = 1_000)
                headerPlanSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(hAcc)
            }

            for (s in 0 until samples) {
                val t1 = System.nanoTime()
                val fAcc = runProgressiveRangeFetchBatch(iterations = 8)
                progressiveFetchSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(fAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= (samples * 2).toLong())
            assertNotEquals("Expected blackhole accumulator to advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordAllocations(
                suite = "TextureHttpRangeTransportBenchmarkTest",
                metric = "j2k_header_and_range_plan_100_ops_alloc_bytes",
                sampleCount = samples,
                warmupPasses = 6,
                maxAllowedBytes = 64_000L,
            ) {
                blackhole.consume(runJ2kHeaderAndPriorityBatch(iterations = 100))
            }

            BenchmarkReporter.recordNanos(
                suite = "TextureHttpRangeTransportBenchmarkTest",
                metric = "j2k_header_priority_and_range_plan_1000_ops",
                samplesNanos = headerPlanSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "TextureHttpRangeTransportBenchmarkTest",
                metric = "progressive_range_fetch_prefix_and_continuation_8_textures",
                samplesNanos = progressiveFetchSamplesNs,
                unit = "ms",
            )
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }
}
