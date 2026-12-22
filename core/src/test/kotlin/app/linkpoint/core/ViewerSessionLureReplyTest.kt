package app.linkpoint.core

import app.linkpoint.core.model.LureReplyEvent
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ViewerSessionLureReplyTest {

    private val noopHttp = object : Http {
        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0))

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0))
    }

    @Test
    fun `incoming ACCEPT_LURE and DENY_LURE emit structured LureReplyEvent`() = runTest {
        val session = createTestViewerSession(
            http = noopHttp,
            scope = backgroundScope,
            clock = { 123_456L },
        )
        val handler = ViewerSessionChatHandler(session)
        val aliceId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val bobId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val lureSessionId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")

        val acceptDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.lureReplyEvents.first() }
        handler.onInstantMessage(
            Incoming.InstantMessage(
                fromGroup = false,
                fromAgentId = aliceId,
                toAgentId = UUID.randomUUID(),
                regionId = Messages.NULL_UUID,
                position = FloatArray(3),
                offline = 0,
                dialog = ImDialog.ACCEPT_LURE,
                sessionId = lureSessionId,
                timestamp = 0L,
                fromName = "Alice Resident",
                message = "",
                binaryBucket = ByteArray(0),
            ),
        )
        val acceptEvent: LureReplyEvent = acceptDeferred.await()
        assertEquals(aliceId, acceptEvent.fromAgentId)
        assertEquals("Alice Resident", acceptEvent.fromName)
        assertTrue(acceptEvent.accepted)
        assertNull(acceptEvent.message)
        assertEquals(lureSessionId, acceptEvent.sessionId)
        assertEquals(123_456L, acceptEvent.timestampMs)

        val denyDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.lureReplyEvents.first() }
        handler.onInstantMessage(
            Incoming.InstantMessage(
                fromGroup = false,
                fromAgentId = bobId,
                toAgentId = UUID.randomUUID(),
                regionId = Messages.NULL_UUID,
                position = FloatArray(3),
                offline = 0,
                dialog = ImDialog.DENY_LURE,
                sessionId = lureSessionId,
                timestamp = 0L,
                fromName = "Bob Resident",
                message = "Busy right now",
                binaryBucket = ByteArray(0),
            ),
        )
        val denyEvent: LureReplyEvent = denyDeferred.await()
        assertEquals(bobId, denyEvent.fromAgentId)
        assertEquals("Bob Resident", denyEvent.fromName)
        assertFalse(denyEvent.accepted)
        assertEquals("Busy right now", denyEvent.message)
        assertEquals(lureSessionId, denyEvent.sessionId)
        assertEquals(123_456L, denyEvent.timestampMs)
    }
}
