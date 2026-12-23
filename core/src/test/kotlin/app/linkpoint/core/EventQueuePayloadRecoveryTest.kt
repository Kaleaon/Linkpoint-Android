package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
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
import org.junit.Test

class EventQueuePayloadRecoveryTest {
    @Test
    fun invalidHttp200EnvelopesDoNotResetFailuresOrAcknowledgeEvents(): Unit = runBlocking {
        val invalidBodies = listOf(
            "<html>Gateway error</html>",
            Llsd.toXml(listOf("not a map")),
            Llsd.toXml(mapOf("id" to 999, "events" to "not an array")),
        )
        val acknowledgements = mutableListOf<Any?>()
        val failures = mutableListOf<Int>()
        val pollSuccesses = mutableListOf<Unit>()
        val http = FakeHttp { _, request ->
            val index = acknowledgements.size
            acknowledgements += Llsd.parseXml(request).asLlsdMap()?.get("ack")
            // A finite sequence also catches the old code without hanging the test.
            if (index < invalidBodies.size) {
                HttpResponse(200, invalidBodies[index].toByteArray())
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val queue = EventQueue(
                http = http,
                url = "https://caps.test/eq",
                initialAck = 17,
                maxTransientFailures = invalidBodies.size,
                baseBackoffMs = 0L,
            )
            val exit = withTimeout(5_000L) {
                queue.run(
                    scope = scope,
                    onEvent = { error("Malformed payload must not dispatch an event") },
                    onPollSuccess = { pollSuccesses += Unit },
                    onTransientFailure = { count, _ -> failures += count },
                )
            }
            assertEquals(EventQueueExit.MAX_FAILURES, exit)
            assertEquals(listOf(1, 2, 3), failures)
            assertEquals(listOf(17, 17, 17), acknowledgements)
            assertEquals(0, pollSuccesses.size)
            val telemetry = queue.pollLatencySnapshot()
            assertEquals(0L, telemetry.pollCount)
            assertEquals(3L, telemetry.errorPollCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun validEventQueuePayloadResetsBackoffAndAdvancesAck(): Unit = runBlocking {
        val invalid = HttpResponse(200, "<html>Gateway error</html>".toByteArray())
        val valid = HttpResponse(200, Llsd.toXml(mapOf("id" to 23, "events" to emptyList<Any>())).toByteArray())
        val responses = listOf(invalid, valid, invalid, invalid)
        val acknowledgements = mutableListOf<Any?>()
        val failures = mutableListOf<Int>()
        var pollSuccesses = 0
        val http = FakeHttp { _, request ->
            val index = acknowledgements.size
            acknowledgements += Llsd.parseXml(request).asLlsdMap()?.get("ack")
            responses.getOrElse(index) { HttpResponse(404, ByteArray(0)) }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val queue = EventQueue(
                http = http,
                url = "https://caps.test/eq",
                initialAck = 17,
                maxTransientFailures = 2,
                baseBackoffMs = 0L,
            )
            val exit = withTimeout(5_000L) {
                queue.run(
                    scope = scope,
                    onEvent = {},
                    onPollSuccess = { pollSuccesses++ },
                    onTransientFailure = { count, _ -> failures += count },
                )
            }
            assertEquals(EventQueueExit.MAX_FAILURES, exit)
            assertEquals(listOf(1, 1, 2), failures)
            assertEquals(listOf(17, 17, 23, 23), acknowledgements)
            assertEquals(1, pollSuccesses)
            assertEquals(1L, queue.pollLatencySnapshot().pollCount)
        } finally {
            scope.cancel()
        }
    }
}
