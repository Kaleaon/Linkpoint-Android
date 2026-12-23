package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic zero-sleep JVM benchmark for [EventQueue.run] polling, LLSD XML request/response
 * encoding and parsing, ack tracking, and [app.linkpoint.core.net.SimEvent] dispatch.
 */
class EventQueueBenchmarkTest {

    private fun buildPollResponseBodies(batchCount: Int): List<ByteArray> = List(batchCount) { batchIdx ->
        val events = List(8) { evIdx ->
            val seq = batchIdx * 8 + evIdx
            when (evIdx % 4) {
                0 -> mapOf(
                    "message" to "ChatterBoxSessionEventReply",
                    "body" to mapOf(
                        "session_id" to UUID(0x1000L + seq, 0x2000L + seq),
                        "success" to true,
                        "updates" to mapOf(
                            "agent_id" to UUID(0x3000L + seq, 0x4000L + seq),
                            "can_voice_chat" to true,
                            "is_moderator" to (evIdx == 0),
                        ),
                    ),
                )

                1 -> mapOf(
                    "message" to "EnableSimulator",
                    "body" to mapOf(
                        "SimulatorInfo" to listOf(
                            mapOf(
                                "Handle" to ByteArray(8) { b -> ((seq + b) and 0xFF).toByte() },
                                "IP" to byteArrayOf(10, 0, (batchIdx and 0xFF).toByte(), (evIdx + 1).toByte()),
                                "Port" to (12035 + evIdx),
                            ),
                        ),
                    ),
                )

                2 -> mapOf(
                    "message" to "ObjectPhysicsProperties",
                    "body" to mapOf(
                        "object_id" to UUID(0x5000L + seq, 0x6000L + seq),
                        "physics_shape_type" to 2,
                        "density" to 1000.0,
                        "friction" to 0.6,
                        "restitution" to 0.5,
                        "gravity_multiplier" to 1.0,
                    ),
                )

                else -> mapOf(
                    "message" to "ParcelProperties",
                    "body" to mapOf(
                        "ParcelData" to listOf(
                            mapOf(
                                "LocalID" to (seq + 1),
                                "Name" to "Benchmark Parcel #$seq",
                                "Area" to 4096,
                                "Status" to 0,
                            ),
                        ),
                    ),
                )
            }
        }
        Llsd.toXml(
            mapOf(
                "id" to (batchIdx + 1),
                "events" to events,
            ),
        ).toByteArray(Charsets.UTF_8)
    }

    @Test
    fun benchmarkEventQueuePollingLoop() = runBlocking {
        val batchesPerSample = 50
        val eventsPerBatch = 8
        val responses = buildPollResponseBodies(batchesPerSample)
        val warmupRounds = 8
        val sampleCount = 30

        suspend fun runPollPass(): Pair<Long, Long> {
            val pollIdx = AtomicInteger(0)
            val virtualClockMs = AtomicInteger(1_000)
            val dispatched = AtomicInteger(0)
            var lastAck = 0
            var bodyKeyChecksum = 0L

            val fakeHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    val idx = pollIdx.getAndIncrement()
                    val _ = virtualClockMs.addAndGet(15)
                    return if (idx < responses.size) {
                        HttpResponse(200, responses[idx])
                    } else {
                        HttpResponse(404, ByteArray(0))
                    }
                }
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val eq = EventQueue(
                http = fakeHttp,
                url = "https://bench.sim.invalid:12043/cap/event-queue",
                baseBackoffMs = 0L,
                clock = { virtualClockMs.get().toLong() },
            )
            try {
                val t0 = System.nanoTime()
                val exit = eq.run(
                    scope = scope,
                    onEvent = { ev ->
                        val _ = dispatched.incrementAndGet()
                        bodyKeyChecksum += ev.message.length + ev.body.size
                    },
                    onAck = { ack -> lastAck = ack },
                )
                val elapsed = System.nanoTime() - t0
                assertEquals(EventQueueExit.GONE_404, exit)
                assertEquals(batchesPerSample * eventsPerBatch, dispatched.get())
                assertEquals(batchesPerSample, lastAck)
                assertEquals(batchesPerSample.toLong(), eq.pollLatencySnapshot().pollCount)
                return elapsed to bodyKeyChecksum
            } finally {
                scope.cancel()
            }
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        repeat(warmupRounds) {
            val (_, passChecksum) = runPollPass()
            blackhole.consume(passChecksum)
        }

        val samplesNs = LongArray(sampleCount)
        var checksum = 0L
        for (s in 0 until sampleCount) {
            val (elapsed, passChecksum) = runPollPass()
            samplesNs[s] = elapsed
            checksum += passChecksum
            blackhole.consume(passChecksum)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive checksum", checksum > 0L)
        assertTrue("Expected blackhole to consume event queue results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "EventQueueBenchmarkTest",
            metric = "event_queue_poll_50_batches",
            samplesNanos = samplesNs,
            unit = "ms",
        )
    }
}
