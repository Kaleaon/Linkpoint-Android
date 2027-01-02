package app.linkpoint.viewer.net

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Before-and-after JVM microbenchmark comparing redundant per-request/per-capability DNS
 * resolution against pinned OkHttp connection pooling and deduplicated capability host checks.
 */
class TransportDnsPinningBenchmarkTest {

    private data class LatencyStats(
        val calls: Int,
        val totalMs: Double,
        val medianMs: Double,
        val p95Ms: Double,
    )

    private fun computeStats(calls: Int, totalNs: Long, sampleNs: List<Long>): LatencyStats {
        val sorted = sampleNs.sorted()
        val median = sorted[sorted.size / 2] / 1_000_000.0
        val p95Index = ((sorted.size * 95) / 100).coerceAtMost(sorted.lastIndex)
        val p95 = sorted[p95Index] / 1_000_000.0
        return LatencyStats(
            calls = calls,
            totalMs = totalNs / 1_000_000.0,
            medianMs = median,
            p95Ms = p95,
        )
    }

    @Test
    fun benchmarkPooledHttpAndCapsFetchShowsOver80PercentReduction() = runBlocking {
        val pooledRequestCount = 50
        val okResponse = (
            "HTTP/1.1 200 OK\r\n" +
                "Content-Length: 11\r\n" +
                "Connection: keep-alive\r\n" +
                "\r\n" +
                "asset-bytes"
            ).toByteArray(Charsets.ISO_8859_1)

        val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val openSockets = CopyOnWriteArrayList<Socket>()
        val acceptThread = Thread {
            try {
                while (!serverSocket.isClosed) {
                    val socket = serverSocket.accept()
                    socket.tcpNoDelay = true
                    openSockets.add(socket)
                    Thread {
                        try {
                            socket.use { s ->
                                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                                val out = s.getOutputStream()
                                while (!s.isClosed) {
                                    val requestLine = reader.readLine() ?: break
                                    if (requestLine.isEmpty()) break
                                    while (true) {
                                        val headerLine = reader.readLine() ?: return@use
                                        if (headerLine.isEmpty()) break
                                    }
                                    out.write(okResponse)
                                    out.flush()
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }.apply {
                        isDaemon = true
                        start()
                    }
                }
            } catch (_: Throwable) {
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            val port = serverSocket.localPort
            val assetUrl = "http://bench-sim.example.invalid:$port/asset"
            val seedUrl = "https://bench-sim.example.invalid:12043/cap/seed"

            val capMap = LinkedHashMap<String, String>()
            val distinctNames = Caps.WANTED.distinct()
            for ((idx, name) in distinctNames.withIndex()) {
                val host = if (idx % 2 == 0) "bench-sim.example.invalid" else "bench-cdn.example.invalid"
                capMap[name] = "https://$host:12043/cap/$name"
            }
            while (capMap.size < 35) {
                val extra = "ExtraCap${capMap.size}"
                capMap[extra] = "https://bench-cdn.example.invalid:12043/cap/$extra"
            }
            val seedXmlBytes = Llsd.toXml(capMap).toByteArray(Charsets.UTF_8)
            val seedHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, seedXmlBytes)
            }

            // BEFORE baseline: simulates previous un-deduplicated pre-call resolveAndValidate + per-cap isUrlAllowed
            val beforeLookups = AtomicInteger(0)
            val beforePolicy = EndpointPolicy.withResolver(allowsLocal = true) { host ->
                val _ = beforeLookups.incrementAndGet()
                listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            }
            val beforeHttp = OkHttpViewerHttp(endpointPolicy = beforePolicy)
            val beforeSamples = ArrayList<Long>(pooledRequestCount + 1)
            val beforeStart = System.nanoTime()
            repeat(pooledRequestCount) {
                val t0 = System.nanoTime()
                val _ = beforePolicy.resolveAndValidate("bench-sim.example.invalid")
                val resp = beforeHttp.get(assetUrl)
                assertEquals(200, resp.status)
                beforeSamples.add(System.nanoTime() - t0)
            }
            val beforeCapsStart = System.nanoTime()
            val _ = beforePolicy.validateUrl(seedUrl, allowUnresolvedHost = true)
            for (capUrl in capMap.values) {
                assertTrue(beforePolicy.isUrlAllowed(capUrl))
            }
            beforeSamples.add(System.nanoTime() - beforeCapsStart)
            val beforeTotalNs = System.nanoTime() - beforeStart
            val beforeStats = computeStats(beforeLookups.get(), beforeTotalNs, beforeSamples)

            // AFTER implementation: pinned OkHttpViewerHttp + deduplicated Caps.fetchWithFeatures across 30 measured rounds
            val warmupRounds = 5
            val totalRounds = 30
            val afterHttpSamples = ArrayList<Long>(totalRounds * pooledRequestCount)
            val afterCapsSamples = LongArray(totalRounds)
            val afterTotalSamplesNs = LongArray(totalRounds)
            var lastAfterCalls = 0
            var responseByteChecksum = 0L
            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()
            for (round in 0 until (warmupRounds + totalRounds)) {
                val afterLookups = AtomicInteger(0)
                val afterPolicy = EndpointPolicy.withResolver(allowsLocal = true) { host ->
                    val _ = afterLookups.incrementAndGet()
                    listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
                }
                val afterCapsPolicy = EndpointPolicy.withResolver(allowsLocal = false) { host ->
                    val _ = afterLookups.incrementAndGet()
                    listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
                }
                val afterHttp = OkHttpViewerHttp(endpointPolicy = afterPolicy)
                // Prime the pooled keep-alive TCP connection + single host DNS resolution before timing steady-state GETs.
                val primeResp = afterHttp.get(assetUrl)
                assertEquals(200, primeResp.status)
                blackhole.consume(primeResp.body.size)

                val isMeasured = round >= warmupRounds
                val afterStart = System.nanoTime()
                repeat(pooledRequestCount) {
                    val t0 = System.nanoTime()
                    val resp = afterHttp.get(assetUrl)
                    blackhole.consume(resp.status)
                    blackhole.consume(resp.body.size)
                    assertEquals(200, resp.status)
                    responseByteChecksum += resp.body.size
                    if (isMeasured) {
                        afterHttpSamples.add(System.nanoTime() - t0)
                    }
                }
                val afterCapsStart = System.nanoTime()
                val seedResult = Caps.fetchWithFeatures(
                    http = seedHttp,
                    seedUrl = seedUrl,
                    endpointPolicy = afterCapsPolicy,
                )
                val capsElapsedNs = System.nanoTime() - afterCapsStart
                blackhole.consume(seedResult.caps.size)
                assertEquals(capMap.size, seedResult.caps.size)
                responseByteChecksum += seedResult.caps.size
                if (isMeasured) {
                    val measuredIdx = round - warmupRounds
                    afterCapsSamples[measuredIdx] = capsElapsedNs
                    afterTotalSamplesNs[measuredIdx] = System.nanoTime() - afterStart
                }
                lastAfterCalls = afterLookups.get()
                assertEquals("Expected 3 total DNS lookups after optimization (1 HTTP + 2 Caps)", 3, lastAfterCalls)
            }
            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected blackhole to consume HTTP/Caps results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
            val medianAfterTotalNs = afterTotalSamplesNs.sorted()[totalRounds / 2]
            val afterStats = computeStats(lastAfterCalls, medianAfterTotalNs, afterHttpSamples)

            val callReductionPct = (1.0 - afterStats.calls.toDouble() / beforeStats.calls.toDouble()) * 100.0

            BenchmarkReporter.recordNanos(
                suite = "TransportDnsPinningBenchmarkTest",
                metric = "pooled_http_request_latency",
                samplesNanos = afterHttpSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "TransportDnsPinningBenchmarkTest",
                metric = "caps_fetch_xml_latency",
                samplesNanos = afterCapsSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "TransportDnsPinningBenchmarkTest",
                metric = "pooled_http_and_caps_total_latency",
                samplesNanos = afterTotalSamplesNs,
                unit = "ms",
            )

            assertTrue("Expected positive response checksum", responseByteChecksum > 0L)
            assertTrue("Expected positive pure-CPU median latency", afterStats.totalMs > 0.0)
            assertTrue("Expected >= 80%% DNS call reduction, got %.1f%%".format(callReductionPct), callReductionPct >= 80.0)
        } finally {
            val _ = runCatching { serverSocket.close() }
            for (s in openSockets) {
                val _ = runCatching { s.close() }
            }
            acceptThread.join(500)
        }
    }
}
