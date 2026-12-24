package app.linkpoint.viewer.ui

import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.Packet
import app.linkpoint.core.net.PacketCodec
import kotlinx.coroutines.channels.Channel

/**
 * Profile tests enqueue real packets on an unstarted circuit. The queue now wraps
 * datagrams in SendItem.Packet, so decode its bytes rather than casting the entry
 * to ByteArray. A flush barrier is unexpected in this fixture and must not be
 * acknowledged as if a socket actually flushed it.
 */
@Suppress("UNCHECKED_CAST")
internal fun drainProfileTestPackets(circuit: Circuit): List<Packet> {
    val queueField = Circuit::class.java.getDeclaredField("sendQueue")
    queueField.isAccessible = true
    val queue = queueField.get(circuit) as Channel<Any>
    val packets = mutableListOf<Packet>()
    while (true) {
        val item = queue.tryReceive().getOrNull() ?: break
        check(item.javaClass.name == "${Circuit::class.java.name}\$SendItem\$Packet") {
            "Unexpected circuit send queue item: ${item.javaClass.name}"
        }
        val bytesField = item.javaClass.getDeclaredField("bytes")
        bytesField.isAccessible = true
        val raw = bytesField.get(item) as ByteArray
        packets += PacketCodec.decode(raw, raw.size)
    }
    return packets
}
