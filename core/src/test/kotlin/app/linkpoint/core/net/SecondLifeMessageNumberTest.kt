package app.linkpoint.core.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SecondLifeMessageNumberTest {
    @Test
    fun lowFrequencyHeadersMatchViewerMessageTemplate() {
        // secondlife/viewer cf58687, scripts/messages/message_template.msg.
        // Round trips alone cannot catch a wrong ID shared by the viewer and mock grid.
        val messages = listOf(
            Msg.ParcelOverlay to 196,
            Msg.ParcelDwellRequest to 218,
            Msg.ParcelDwellReply to 219,
            Msg.ScriptRunningReply to 244,
            Msg.SetScriptRunning to 245,
            Msg.LeaveGroupRequest to 347,
            Msg.LeaveGroupReply to 348,
            Msg.LinkInventoryItem to 426,
        )
        for ((id, number) in messages) {
            val expected = byteArrayOf(-1, -1, (number ushr 8).toByte(), number.toByte())
            val packet = PacketCodec.encode(1, PacketFlags.RELIABLE, id, byteArrayOf(1))
            assertArrayEquals("Low $number", expected, packet.copyOfRange(6, 10))
            assertEquals(id, PacketCodec.decode(packet, packet.size).messageId)
        }
    }

    @Test
    fun parcelDwellRequestAndReplyEncodeDecodeRoundTrip() {
        val agentId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val sessionId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val parcelId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val localId = 42

        val req = Messages.parcelDwellRequest(agentId, sessionId, localId, parcelId)
        assertEquals(Msg.ParcelDwellRequest, req.id)
        assertTrue(req.reliable)
        assertFalse(req.zeroCoded)
        val r = WireReader(req.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(localId, r.s32())
        assertEquals(parcelId, r.uuid())
        assertEquals(0, r.remaining)

        val replyBody = WireWriter()
            .uuid(agentId)
            .s32(localId)
            .uuid(parcelId)
            .f32(1482.5f)
            .toByteArray()
        val parsed = Messages.parse(Msg.ParcelDwellReply, replyBody)
        assertEquals(Incoming.ParcelDwellReply(localId, parcelId, 1482.5f), parsed)
    }
}
