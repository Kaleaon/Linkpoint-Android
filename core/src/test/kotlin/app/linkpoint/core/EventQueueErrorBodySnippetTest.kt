package app.linkpoint.core

import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Issue #32 (Dec 20, 2026 recurrence): held HTTP 500s from the event queue could not
 * be told apart from a long-poll expiry because the response body was never read, and
 * watchdog telemetry hid the real failure/recovery counts. These socket-free tests pin
 * the sanitized body snippet, its presence in transient-failure messages, and the
 * consumed-seed watchdog budget (Joe's call: escalate to fresh-seed relogin after the
 * first failed restart; seed-not-consumed paths keep the second restart).
 */
class EventQueueErrorBodySnippetTest {
    @Test
    fun consumedSeedWithEventQueueCapGetsOneWatchdogRestart() {
        assertEquals(1, ViewerSession.effectiveEventQueueWatchdogRecoveries(2, seedConsumed = true, hasEventQueueCap = true))
        // A configured budget below 1 is never raised.
        assertEquals(0, ViewerSession.effectiveEventQueueWatchdogRecoveries(0, seedConsumed = true, hasEventQueueCap = true))
    }

    @Test
    fun seedNotConsumedKeepsFullWatchdogBudget() {
        assertEquals(2, ViewerSession.effectiveEventQueueWatchdogRecoveries(2, seedConsumed = false, hasEventQueueCap = true))
        assertEquals(2, ViewerSession.effectiveEventQueueWatchdogRecoveries(2, seedConsumed = false, hasEventQueueCap = false))
        // Consumed seed but no EventQueueGet cap: initial-seed path keeps the budget.
        assertEquals(2, ViewerSession.effectiveEventQueueWatchdogRecoveries(2, seedConsumed = true, hasEventQueueCap = false))
    }

    @Test
    fun snippetRedactsUrlsAndSecretsAndCapsLength() {
        val body = (
            "simulator error token=supersecretvalue seed https://sim.example:12043/cap/abc123def456 " +
                "x".repeat(400)
            ).toByteArray()
        val suffix = EventQueue.sanitizedErrorBodySuffix(body)
        assertTrue(suffix, suffix.startsWith(" body=\""))
        assertFalse(suffix, suffix.contains("supersecretvalue"))
        assertFalse(suffix, suffix.contains("sim.example"))
        assertFalse(suffix, suffix.contains("abc123def456"))
        val snippet = suffix.removePrefix(" body=\"").removeSuffix("\"")
        assertTrue("snippet capped at 200 chars, was ${snippet.length}", snippet.length <= 200)
    }

    @Test
    fun snippetEmptyForBlankBodyAndCollapsesWhitespace() {
        assertEquals("", EventQueue.sanitizedErrorBodySuffix(ByteArray(0)))
        assertEquals("", EventQueue.sanitizedErrorBodySuffix("  \n\t ".toByteArray()))
        assertEquals(
            " body=\"queue timeout no events\"",
            EventQueue.sanitizedErrorBodySuffix("queue\n  timeout\tno events".toByteArray()),
        )
    }

    @Test
    fun held500TransientFailureMessageCarriesSanitizedBody(): Unit = runBlocking {
        val nowMs = AtomicLong(1_000L)
        val messages = CopyOnWriteArrayList<String?>()
        val http = FakeHttp { _, _ ->
            // Held past minHeldPollMs like the Dec 20 recurrence (~30s), still a failure:
            // held-500-as-empty waits on seeing a real body first.
            nowMs.addAndGet(30_000L)
            HttpResponse(500, "event queue timeout token=do-not-log-me".toByteArray())
        }
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val exit = withTimeout(5_000L) {
                EventQueue(
                    http = http,
                    url = "https://caps.test/eq",
                    maxTransientFailures = 2,
                    baseBackoffMs = 5L,
                    clock = { nowMs.get() },
                    minHeldPollMs = 5_000L,
                ).run(
                    scope = sc,
                    onEvent = {},
                    onTransientFailure = { _, message -> messages += message },
                )
            }
            assertEquals(EventQueueExit.MAX_FAILURES, exit)
            assertEquals(2, messages.size)
            for (message in messages) {
                assertTrue(message, message!!.contains("HTTP 500"))
                assertTrue(message, message.contains("body=\"event queue timeout"))
                assertFalse(message, message.contains("do-not-log-me"))
            }
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun held200EmptyEventsPollCountsAsIdleTimeoutWithoutPollutingActivePollLatency(): Unit = runBlocking {
        val nowMs = AtomicLong(1_000L)
        val pollCount = AtomicLong(0L)
        val receivedAcks = CopyOnWriteArrayList<Any?>()
        val activeElapsed = CopyOnWriteArrayList<Long>()
        val idleTimeouts = CopyOnWriteArrayList<Pair<Long, Int>>()
        val pollSuccesses = AtomicLong(0L)
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val http = FakeHttp { _, body ->
            val req = app.linkpoint.core.llsd.Llsd.parseXml(body) as? Map<*, *>
            receivedAcks += req?.get("ack")
            when (pollCount.incrementAndGet()) {
                1L -> {
                    // Held 30s HTTP 200 with empty events list -> idle long-poll timeout.
                    nowMs.addAndGet(30_000L)
                    val llsd = app.linkpoint.core.llsd.Llsd.toXml(
                        mapOf("id" to 42, "events" to emptyList<Any>()),
                    )
                    HttpResponse(200, llsd.toByteArray())
                }

                2L -> {
                    // Fast 80ms HTTP 200 with real event -> active poll latency sample.
                    nowMs.addAndGet(80L)
                    val llsd = app.linkpoint.core.llsd.Llsd.toXml(
                        mapOf(
                            "id" to 43,
                            "events" to listOf(
                                mapOf("message" to "ChatterBoxSessionEventReply", "body" to emptyMap<String, Any>()),
                            ),
                        ),
                    )
                    HttpResponse(200, llsd.toByteArray())
                }

                else -> {
                    // Fast 120ms HTTP 200 with empty events (< minHeldPollMs) -> still active poll, then exit via 404 on next.
                    if (pollCount.get() == 3L) {
                        nowMs.addAndGet(120L)
                        val llsd = app.linkpoint.core.llsd.Llsd.toXml(
                            mapOf("id" to 44, "events" to emptyList<Any>()),
                        )
                        HttpResponse(200, llsd.toByteArray())
                    } else {
                        HttpResponse(404, ByteArray(0))
                    }
                }
            }
        }
        try {
            val eq = EventQueue(
                http = http,
                url = "https://caps.test/eq",
                maxTransientFailures = 2,
                baseBackoffMs = 5L,
                clock = { nowMs.get() },
                minHeldPollMs = 5_000L,
            )
            val exit = withTimeout(5_000L) {
                eq.run(
                    scope = sc,
                    onEvent = {},
                    onPollSuccess = { val _ = pollSuccesses.incrementAndGet() },
                    onPollElapsed = { elapsed, _ -> activeElapsed += elapsed },
                    onIdleTimeout = { elapsed, status -> idleTimeouts += elapsed to status },
                )
            }
            assertEquals(EventQueueExit.GONE_404, exit)
            // Poll 1 acked id=42 and advanced ack for poll 2; all 3 HTTP 200 responses invoked onPollSuccess.
            assertEquals(3L, pollSuccesses.get())
            assertEquals(42, receivedAcks[1])
            assertEquals(43, receivedAcks[2])

            // Only poll 1 was a held empty-event 200 idle timeout.
            assertEquals(listOf(30_000L to 200), idleTimeouts.toList())
            // Active poll latency samples only include the 80ms and 120ms polls (never the 30,000ms idle hold).
            assertEquals(listOf(80L, 120L), activeElapsed.toList())

            val telemetry = eq.pollLatencySnapshot()
            assertEquals(1L, telemetry.idleTimeoutCount)
            assertEquals(2L, telemetry.pollCount)
            assertEquals(120L, telemetry.lastPollMs)
            assertEquals(120L, telemetry.maxPollMs)
            assertEquals(100.0f, telemetry.avgPollMs!!, 0.01f)
        } finally {
            sc.cancel()
        }
    }
}
