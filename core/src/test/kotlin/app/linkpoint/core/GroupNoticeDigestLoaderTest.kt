package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class GroupNoticeDigestLoaderTest {

    private val noHttp = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))
    }

    private class CapturingUdpReceiver : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 100 }
        val requestedGroups = LinkedBlockingQueue<UUID>()

        fun awaitGroup(): UUID = checkNotNull(requestedGroups.poll(3L, TimeUnit.SECONDS)) {
            "No group notice request received"
        }

        // The circuit's send queue is FIFO. Receiving a marker proves no prior unexpected
        // notice request remains queued, without a wall-clock sleep or a racy empty check.
        fun assertNoFurtherRequests(circuit: Circuit) {
            val marker = UUID.randomUUID()
            circuit.send(Messages.groupNoticesListRequest(UUID(0L, 1L), UUID(0L, 2L), marker))
            assertEquals(marker, awaitGroup())
        }

        @Volatile
        private var running = true

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                val pkt = PacketCodec.decode(buf, dp.length)
                if (pkt.messageId == Msg.GroupNoticesListRequest) {
                    val r = WireReader(pkt.body)
                    val _ = r.uuid() // AgentID
                    val _ = r.uuid() // SessionID
                    val groupId = r.uuid() // GroupID
                    val _ = requestedGroups.offer(groupId)
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val address: InetSocketAddress get() = InetSocketAddress("127.0.0.1", socket.localPort)

        override fun close() {
            running = false
            socket.close()
            thread.join(500)
        }
    }

    private fun configureConnectedSession(
        session: ViewerSession,
        scope: CoroutineScope,
        remote: InetSocketAddress,
        groups: List<GroupInfo>,
    ): Circuit {
        val circuit = Circuit(
            scope = scope,
            remote = remote,
            resendIntervalMs = 60_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        session.agentIdBacking = UUID.fromString("11111111-1111-1111-1111-111111111111")
        session.sessionIdBacking = UUID.fromString("22222222-2222-2222-2222-222222222222")
        session.circuit = circuit
        session._state.value = ConnectionState.CONNECTED
        session._groups.value = groups
        return circuit
    }

    @Test
    fun refreshReturnsFalseWhenDisconnected() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val session = createTestViewerSession(http = noHttp, scope = scope)
            assertFalse(session.refreshGroupNoticeDigest())
            assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
            assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun refreshSkipsMutedGroupsAndPacesRequestsWithUdpBulkThrottle() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val clockNow = AtomicLong(1_700_000_000_000L)
        CapturingUdpReceiver().use { receiver ->
            val session = createTestViewerSession(http = noHttp, scope = scope, clock = { clockNow.get() })
            val g1 = UUID.fromString("00000000-0000-0000-0000-000000000001")
            val gMuted = UUID.fromString("00000000-0000-0000-0000-000000000002")
            val g2 = UUID.fromString("00000000-0000-0000-0000-000000000003")
            val g3 = UUID.fromString("00000000-0000-0000-0000-000000000004")
            val circuit = configureConnectedSession(
                session = session,
                scope = scope,
                remote = receiver.address,
                groups = listOf(
                    GroupInfo(id = g1, name = "Alpha", acceptNotices = true),
                    GroupInfo(id = gMuted, name = "Muted", acceptNotices = false),
                    GroupInfo(id = g2, name = "Beta", acceptNotices = true),
                    GroupInfo(id = g3, name = "Gamma", acceptNotices = true),
                ),
            )
            try {
                assertTrue(session.refreshGroupNoticeDigest())
                val throttle = ViewerSession.UDP_BULK_THROTTLE_MS
                runCurrent()
                val firstGroup = receiver.awaitGroup()
                assertEquals(1, session.groupNoticeDigestRefresh.value.completedGroups)
                advanceTimeBy(throttle - 1)
                runCurrent()
                assertEquals(1, session.groupNoticeDigestRefresh.value.completedGroups)
                advanceTimeBy(1L)
                runCurrent()
                val secondGroup = receiver.awaitGroup()
                assertEquals(2, session.groupNoticeDigestRefresh.value.completedGroups)
                advanceTimeBy(throttle - 1)
                runCurrent()
                assertEquals(2, session.groupNoticeDigestRefresh.value.completedGroups)
                advanceTimeBy(1L)
                runCurrent()
                val thirdGroup = receiver.awaitGroup()

                val state = session.groupNoticeDigestRefresh.value
                assertFalse(state.isRefreshing)
                assertEquals(3, state.totalGroups)
                assertEquals(3, state.completedGroups)
                assertEquals(clockNow.get(), state.lastRefreshedAtMs)

                val sentIds = listOf(firstGroup, secondGroup, thirdGroup)
                assertEquals(listOf(g1, g2, g3), sentIds)
                assertFalse("Muted group must not be requested", gMuted in sentIds)
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }

    @Test
    fun refreshCancelsCleanlyMidFetchOnCancelOrDisconnect() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        CapturingUdpReceiver().use { receiver ->
            val session = createTestViewerSession(http = noHttp, scope = scope)
            val groups = (1..12).map { idx ->
                GroupInfo(
                    id = UUID(0L, idx.toLong()),
                    name = "Group $idx",
                    acceptNotices = true,
                )
            }
            val circuit = configureConnectedSession(
                session = session,
                scope = scope,
                remote = receiver.address,
                groups = groups,
            )
            try {
                assertTrue(session.refreshGroupNoticeDigest(throttleMs = 80L))
                runCurrent()
                assertEquals(groups.first().id, receiver.awaitGroup())
                assertEquals(1, session.groupNoticeDigestRefresh.value.completedGroups)

                session.cancelGroupNoticeDigestRefresh()
                advanceTimeBy(80L * groups.size)
                runCurrent()

                assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
                assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
                assertEquals(1, session.groupNoticeDigestRefresh.value.completedGroups)
                receiver.assertNoFurtherRequests(circuit)
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }

    @Test
    fun retriggerCancelsPreviousRefreshAndCompletesLatest() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val clockNow = AtomicLong(1_700_000_555_000L)
        CapturingUdpReceiver().use { receiver ->
            val session = createTestViewerSession(http = noHttp, scope = scope, clock = { clockNow.get() })
            val g1 = UUID.fromString("00000000-0000-0000-0000-000000000011")
            val g2 = UUID.fromString("00000000-0000-0000-0000-000000000012")
            val g3 = UUID.fromString("00000000-0000-0000-0000-000000000013")
            val circuit = configureConnectedSession(
                session = session,
                scope = scope,
                remote = receiver.address,
                groups = listOf(
                    GroupInfo(id = g1, name = "One", acceptNotices = true),
                    GroupInfo(id = g2, name = "Two", acceptNotices = true),
                    GroupInfo(id = g3, name = "Three", acceptNotices = true),
                ),
            )
            try {
                assertTrue(session.refreshGroupNoticeDigest(throttleMs = 150L))
                runCurrent()
                assertEquals(g1, receiver.awaitGroup())
                // Re-trigger before the first refresh can send its second request.
                assertTrue(session.refreshGroupNoticeDigest(throttleMs = ViewerSession.UDP_BULK_THROTTLE_MS))
                runCurrent()
                assertEquals(g1, receiver.awaitGroup())
                advanceTimeBy(ViewerSession.UDP_BULK_THROTTLE_MS)
                runCurrent()
                assertEquals(g2, receiver.awaitGroup())
                advanceTimeBy(ViewerSession.UDP_BULK_THROTTLE_MS)
                runCurrent()
                assertEquals(g3, receiver.awaitGroup())
                // The canceled original refresh must not resume later.
                advanceTimeBy(450L)
                runCurrent()
                receiver.assertNoFurtherRequests(circuit)

                val state = session.groupNoticeDigestRefresh.value
                assertFalse(state.isRefreshing)
                assertEquals(3, state.completedGroups)
                assertEquals(3, state.totalGroups)
                assertNotNull(state.lastRefreshedAtMs)
                assertEquals(clockNow.get(), state.lastRefreshedAtMs)
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }

    @Test
    fun refreshDoesNotRequestDepartedGroupAfterPacingDelay() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        CapturingUdpReceiver().use { receiver ->
            val session = createTestViewerSession(http = noHttp, scope = scope)
            val first = GroupInfo(id = UUID.randomUUID(), name = "First", acceptNotices = true)
            val departed = GroupInfo(id = UUID.randomUUID(), name = "Departed", acceptNotices = true)
            val circuit = configureConnectedSession(session, scope, receiver.address, listOf(first, departed))
            try {
                assertTrue(session.refreshGroupNoticeDigest(throttleMs = 1_000L))
                runCurrent()
                assertEquals(first.id, receiver.awaitGroup())
                assertEquals(1, session.groupNoticeDigestRefresh.value.completedGroups)
                session._groups.value = listOf(first)
                advanceTimeBy(1_000L)
                runCurrent()
                assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
                assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
                receiver.assertNoFurtherRequests(circuit)
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }

    @Test
    fun refreshNeverSendsOldGroupRequestsOnReplacementCircuit() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        CapturingUdpReceiver().use { original ->
            CapturingUdpReceiver().use { replacement ->
                val session = createTestViewerSession(http = noHttp, scope = scope)
                val first = GroupInfo(id = UUID.randomUUID(), name = "First", acceptNotices = true)
                val second = GroupInfo(id = UUID.randomUUID(), name = "Second", acceptNotices = true)
                val oldCircuit = configureConnectedSession(session, scope, original.address, listOf(first, second))
                var newCircuit: Circuit? = null
                try {
                    assertTrue(session.refreshGroupNoticeDigest(throttleMs = 1_000L))
                    runCurrent()
                    assertEquals(first.id, original.awaitGroup())
                    assertEquals(1, session.groupNoticeDigestRefresh.value.completedGroups)
                    // Replace the connected circuit without an observable disconnected state.
                    newCircuit = configureConnectedSession(session, scope, replacement.address, listOf(first, second))
                    advanceTimeBy(1_000L)
                    runCurrent()
                    assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
                    assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
                    original.assertNoFurtherRequests(oldCircuit)
                    replacement.assertNoFurtherRequests(newCircuit)
                } finally {
                    oldCircuit.close(sendCloseCircuit = false)
                    newCircuit?.close(sendCloseCircuit = false)
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun refreshWithZeroEligibleGroupsCompletesImmediately() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val clockNow = AtomicLong(1_700_000_999_000L)
        CapturingUdpReceiver().use { receiver ->
            val session = createTestViewerSession(http = noHttp, scope = scope, clock = { clockNow.get() })
            val circuit = configureConnectedSession(
                session = session,
                scope = scope,
                remote = receiver.address,
                groups = listOf(
                    GroupInfo(id = UUID.randomUUID(), name = "Muted Only", acceptNotices = false),
                ),
            )
            try {
                assertTrue(session.refreshGroupNoticeDigest())
                val state = session.groupNoticeDigestRefresh.value
                assertFalse(state.isRefreshing)
                assertEquals(0, state.totalGroups)
                assertEquals(0, state.completedGroups)
                assertEquals(clockNow.get(), state.lastRefreshedAtMs)
                receiver.assertNoFurtherRequests(circuit)
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }
}
