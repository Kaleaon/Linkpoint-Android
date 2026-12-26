package app.linkpoint.viewer.ui

import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.UUID

class ProfileTestPacketsTest {

    @Test
    fun drainsActualQueuedDatagramsInOrder() {
        val scope = CoroutineScope(SupervisorJob())
        val circuit = Circuit(scope, InetSocketAddress("127.0.0.1", 9000), endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val agent = UUID.randomUUID()
            val session = UUID.randomUUID()
            circuit.send(Messages.pickDelete(agent, session, UUID.randomUUID()))
            circuit.send(Messages.classifiedDelete(agent, session, UUID.randomUUID()))

            assertEquals(
                listOf(Msg.PickDelete, Msg.ClassifiedDelete),
                drainProfileTestPackets(circuit).map { it.messageId },
            )
            assertTrue(drainProfileTestPackets(circuit).isEmpty())
        } finally {
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun unexpectedFlushBarrierCannotFalselyAcknowledgeSocketSend() {
        val scope = CoroutineScope(SupervisorJob())
        val circuit = Circuit(scope, InetSocketAddress("127.0.0.1", 9000), endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val queueField = Circuit::class.java.getDeclaredField("sendQueue")
            queueField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val queue = queueField.get(circuit) as Channel<Any>
            val ack = CompletableDeferred<Unit>()
            val barrierClass = Class.forName("${Circuit::class.java.name}\$SendItem\$FlushBarrier")
            val constructor = barrierClass.getDeclaredConstructor(CompletableDeferred::class.java)
            constructor.isAccessible = true
            assertTrue(queue.trySend(constructor.newInstance(ack)).isSuccess)

            val error = assertThrows(IllegalStateException::class.java) { drainProfileTestPackets(circuit) }
            assertTrue(error.message.orEmpty().contains("FlushBarrier"))
            assertFalse("Unstarted test circuit cannot attest to a socket flush", ack.isCompleted)
        } finally {
            circuit.close()
            scope.cancel()
        }
    }
}
