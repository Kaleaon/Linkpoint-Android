package app.linkpoint.core.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SecondLifeMessageNumberTest {
    @Test
    fun lowFrequencyHeadersMatchViewerMessageTemplate() {
        // secondlife/viewer cf58687, scripts/messages/message_template.msg.
        // Round trips alone cannot catch a wrong ID shared by the viewer and mock grid.
        val messages = listOf(
            Msg.ParcelOverlay to 196,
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
}
