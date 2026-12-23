package app.linkpoint.core.net

import kotlinx.coroutines.CompletableDeferred
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [DatagramSocket] test fixture that deterministically pauses outgoing datagrams when [gate] is
 * armed, signalling [sendBlocked] and waiting on [allowSend] before forwarding the packet.
 */
class GatedSendUdpSocket(
    private val gate: AtomicBoolean,
    private val sendBlocked: CompletableDeferred<Unit>,
    private val allowSend: CountDownLatch,
    private val maxBlockMs: Long = 5_000L,
) : DatagramSocket() {
    override fun send(p: DatagramPacket) {
        if (gate.get()) {
            val _ = sendBlocked.complete(Unit)
            val _ = allowSend.await(maxBlockMs, TimeUnit.MILLISECONDS)
        }
        super.send(p)
    }

    companion object {
        fun unblockedFactory(): () -> DatagramSocket = ::DatagramSocket
    }
}
