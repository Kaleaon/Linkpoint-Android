package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JVM benchmark for [Llsd.toXml], [Llsd.parseXml], and [EventQueue] polling against
 * local [MockGrid] `/eq` responses.
 */
class LlsdXmlAndEventQueueBenchmarkTest {

    private fun buildRepresentativeXmlPayload(): Map<String, Any?> {
        val events = List(16) { idx ->
            mapOf(
                "message" to if (idx % 2 == 0) "ParcelProperties" else "AgentGroupDataUpdate",
                "body" to mapOf(
                    "ParcelData" to listOf(
                        mapOf(
                            "LocalID" to idx + 1,
                            "Name" to "Benchmark Parcel #$idx & <Test>",
                            "Desc" to "Deterministic LLSD XML payload for EventQueue / SeedCaps / AIS3",
                            "Area" to 4096 + idx * 16,
                            "OwnerID" to UUID(0x1111_0000L + idx, 0x2222_0000L + idx * 9L),
                            "MediaAutoScale" to (idx % 2 == 0),
                            "ClaimDate" to LlsdDate("2026-01-15T12:00:00Z"),
                            "Rating" to 1.5 + idx * 0.25,
                            "RawTag" to ByteArray(24) { b -> ((idx * 17 + b * 5) and 0xFF).toByte() },
                        ),
                    ),
                ),
            )
        }
        return mapOf(
            "id" to 42,
            "region" to "Linkpoint LLSD Bench Region",
            "events" to events,
        )
    }

    @Test
    fun benchmarkLlsdXmlCodecAndEventQueuePolling() = runBlocking {
        val payload = buildRepresentativeXmlPayload()
        val xmlString = Llsd.toXml(payload)
        val xmlBytes = xmlString.toByteArray(Charsets.UTF_8)

        // Verify round-trip correctness before timing.
        val parsed = Llsd.parseXml(xmlBytes).asLlsdMap()
        assertNotNull(parsed)
        assertEquals(42, parsed?.get("id"))
        assertEquals("Linkpoint LLSD Bench Region", parsed?.get("region"))

        val xmlWarmup = 5
        val xmlSamples = 25
        val opsPerSample = 20

        repeat(xmlWarmup) {
            repeat(opsPerSample) {
                val serialized = Llsd.toXml(payload)
                assertTrue(serialized.isNotEmpty())
                assertNotNull(Llsd.parseXml(xmlBytes))
            }
        }

        val toXmlSamplesNs = LongArray(xmlSamples)
        val parseXmlSamplesNs = LongArray(xmlSamples)
        var checksum = 0

        for (s in 0 until xmlSamples) {
            val t0 = System.nanoTime()
            repeat(opsPerSample) {
                checksum += Llsd.toXml(payload).length
            }
            toXmlSamplesNs[s] = System.nanoTime() - t0

            val t1 = System.nanoTime()
            repeat(opsPerSample) {
                val map = Llsd.parseXml(xmlBytes).asLlsdMap()
                checksum += map?.size ?: 0
            }
            parseXmlSamplesNs[s] = System.nanoTime() - t1
        }

        assertTrue("Expected positive XML checksum", checksum > 0)

        // Benchmark EventQueue polling against local MockGrid /eq responses.
        // Each poll targets a fresh MockGrid region index so poll #0 replies immediately
        // with AgentGroupDataUpdate + ParcelProperties and we cancel before the idle long-poll.
        val eqWarmup = 3
        val eqSamples = 25
        val totalRegions = eqWarmup + eqSamples + 2
        val eqSamplesNs = LongArray(eqSamples)

        MockGrid(regionCount = totalRegions).start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val baseUrl = grid.loginUrl.substringBefore("/login")

            suspend fun runSingleEqPoll(regionIndex: Int): Long {
                val seedCaps = Caps.fetchWithFeatures(
                    http = http,
                    seedUrl = "$baseUrl/seed?region=$regionIndex",
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                ).caps
                val eqUrl = requireNotNull(seedCaps["EventQueueGet"]) { "MockGrid /seed must return EventQueueGet" }
                val pollScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val deliveredEvents = AtomicInteger(0)
                val queue = EventQueue(
                    http = http,
                    url = eqUrl,
                    pollTimeoutMs = 5_000,
                )
                val startNs = System.nanoTime()
                val exit = try {
                    queue.run(
                        scope = pollScope,
                        onEvent = {
                            if (deliveredEvents.incrementAndGet() >= 2) {
                                pollScope.cancel()
                            }
                        },
                    )
                } finally {
                    pollScope.cancel()
                }
                val elapsedNs = System.nanoTime() - startNs
                assertEquals(EventQueueExit.CANCELLED, exit)
                assertTrue("Expected at least 2 MockGrid /eq events", deliveredEvents.get() >= 2)
                assertTrue("Expected EventQueue pollCount >= 1", queue.pollLatencySnapshot().pollCount >= 1L)
                return elapsedNs
            }

            repeat(eqWarmup) { idx ->
                val _ = runSingleEqPoll(idx)
            }
            for (s in 0 until eqSamples) {
                eqSamplesNs[s] = runSingleEqPoll(eqWarmup + s)
            }
        }

        BenchmarkReporter.recordNanos(
            suite = "LlsdXmlAndEventQueueBenchmarkTest",
            metric = "llsd_xml_serialize_20ops",
            samplesNanos = toXmlSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "LlsdXmlAndEventQueueBenchmarkTest",
            metric = "llsd_xml_parse_20ops",
            samplesNanos = parseXmlSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "LlsdXmlAndEventQueueBenchmarkTest",
            metric = "event_queue_poll_mockgrid",
            samplesNanos = eqSamplesNs,
            unit = "ms",
        )
    }
}
