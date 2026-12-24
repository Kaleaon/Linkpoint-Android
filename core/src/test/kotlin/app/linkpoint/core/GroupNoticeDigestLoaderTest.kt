package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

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
        val requestedGroups = CopyOnWriteArrayList<Pair<UUID, Long>>()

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
                    requestedGroups += groupId to System.nanoTime()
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
    fun refreshReturnsFalseWhenDisconnected() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = ViewerSession(http = noHttp, scope = scope)
            assertFalse(session.refreshGroupNoticeDigest())
            assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
            assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun refreshSkipsMutedGroupsAndPacesRequestsWithUdpBulkThrottle() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val clockNow = AtomicLong(1_700_000_000_000L)
        CapturingUdpReceiver().use { receiver ->
            val session = ViewerSession(http = noHttp, scope = scope, clock = { clockNow.get() })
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
                val deadline = System.currentTimeMillis() + 3_000L
                while (session.groupNoticeDigestRefresh.value.isRefreshing && System.currentTimeMillis() < deadline) {
                    delay(10L)
                }
                // Wait briefly for final UDP packet to arrive on loopback.
                val pktDeadline = System.currentTimeMillis() + 1_000L
                while (receiver.requestedGroups.size < 3 && System.currentTimeMillis() < pktDeadline) {
                    delay(10L)
                }

                val state = session.groupNoticeDigestRefresh.value
                assertFalse(state.isRefreshing)
                assertEquals(3, state.totalGroups)
                assertEquals(3, state.completedGroups)
                assertEquals(clockNow.get(), state.lastRefreshedAtMs)

                val sentIds = receiver.requestedGroups.map { it.first }
                assertEquals(listOf(g1, g2, g3), sentIds)
                assertFalse("Muted group must not be requested", gMuted in sentIds)

                // Verify pacing between first and last packet is at least 2 * UDP_BULK_THROTTLE_MS (allowing minor timer jitter).
                val elapsedMs = (receiver.requestedGroups.last().second - receiver.requestedGroups.first().second) / 1_000_000L
                val minExpectedMs = (ViewerSession.UDP_BULK_THROTTLE_MS * 2) - 15L
                assertTrue(
                    "Expected paced send span >= ${minExpectedMs}ms for 3 groups, was ${elapsedMs}ms",
                    elapsedMs >= minExpectedMs,
                )
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }

    @Test
    fun refreshCancelsCleanlyMidFetchOnCancelOrDisconnect() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        CapturingUdpReceiver().use { receiver ->
            val session = ViewerSession(http = noHttp, scope = scope)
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
                val waitFirst = System.currentTimeMillis() + 1_000L
                while (receiver.requestedGroups.isEmpty() && System.currentTimeMillis() < waitFirst) {
                    delay(10L)
                }
                assertTrue("Expected at least 1 packet before cancel", receiver.requestedGroups.isNotEmpty())

                session.cancelGroupNoticeDigestRefresh()
                delay(200L)

                assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
                assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
                assertTrue(
                    "Expected cancellation to stop remaining requests (< 12), got ${receiver.requestedGroups.size}",
                    receiver.requestedGroups.size < groups.size,
                )
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }

    @Test
    fun retriggerCancelsPreviousRefreshAndCompletesLatest() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val clockNow = AtomicLong(1_700_000_555_000L)
        CapturingUdpReceiver().use { receiver ->
            val session = ViewerSession(http = noHttp, scope = scope, clock = { clockNow.get() })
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
                delay(20L)
                // Re-trigger with faster throttle; first job must be cancelled cleanly.
                assertTrue(session.refreshGroupNoticeDigest(throttleMs = ViewerSession.UDP_BULK_THROTTLE_MS))

                val deadline = System.currentTimeMillis() + 3_000L
                while (session.groupNoticeDigestRefresh.value.isRefreshing && System.currentTimeMillis() < deadline) {
                    delay(10L)
                }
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
    fun refreshDoesNotRequestDepartedGroupAfterPacingDelay() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        CapturingUdpReceiver().use { receiver ->
            val session = ViewerSession(http = noHttp, scope = scope)
            val first = GroupInfo(id = UUID.randomUUID(), name = "First", acceptNotices = true)
            val departed = GroupInfo(id = UUID.randomUUID(), name = "Departed", acceptNotices = true)
            val circuit = configureConnectedSession(session, scope, receiver.address, listOf(first, departed))
            try {
                assertTrue(session.refreshGroupNoticeDigest(throttleMs = 1_000L))
                val deadline = System.currentTimeMillis() + 1_000L
                while (receiver.requestedGroups.isEmpty() && System.currentTimeMillis() < deadline) {
                    delay(10L)
                }
                assertEquals(listOf(first.id), receiver.requestedGroups.map { it.first })
                session._groups.value = listOf(first)
                val finishDeadline = System.currentTimeMillis() + 3_000L
                while (session.groupNoticeDigestRefresh.value.isRefreshing && System.currentTimeMillis() < finishDeadline) {
                    delay(10L)
                }
                assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
                assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
                assertEquals(listOf(first.id), receiver.requestedGroups.map { it.first })
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }

    @Test
    fun refreshNeverSendsOldGroupRequestsOnReplacementCircuit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        CapturingUdpReceiver().use { original ->
            CapturingUdpReceiver().use { replacement ->
                val session = ViewerSession(http = noHttp, scope = scope)
                val first = GroupInfo(id = UUID.randomUUID(), name = "First", acceptNotices = true)
                val second = GroupInfo(id = UUID.randomUUID(), name = "Second", acceptNotices = true)
                val oldCircuit = configureConnectedSession(session, scope, original.address, listOf(first, second))
                var newCircuit: Circuit? = null
                try {
                    assertTrue(session.refreshGroupNoticeDigest(throttleMs = 1_000L))
                    val deadline = System.currentTimeMillis() + 1_000L
                    while (original.requestedGroups.isEmpty() && System.currentTimeMillis() < deadline) {
                        delay(10L)
                    }
                    assertEquals(listOf(first.id), original.requestedGroups.map { it.first })
                    // Replace the connected circuit without an observable disconnected state.
                    newCircuit = configureConnectedSession(session, scope, replacement.address, listOf(first, second))
                    val finishDeadline = System.currentTimeMillis() + 3_000L
                    while (session.groupNoticeDigestRefresh.value.isRefreshing && System.currentTimeMillis() < finishDeadline) {
                        delay(10L)
                    }
                    assertFalse(session.groupNoticeDigestRefresh.value.isRefreshing)
                    assertNull(session.groupNoticeDigestRefresh.value.lastRefreshedAtMs)
                    assertTrue(replacement.requestedGroups.isEmpty())
                    assertEquals(listOf(first.id), original.requestedGroups.map { it.first })
                } finally {
                    oldCircuit.close(sendCloseCircuit = false)
                    newCircuit?.close(sendCloseCircuit = false)
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun refreshWithZeroEligibleGroupsCompletesImmediately() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val clockNow = AtomicLong(1_700_000_999_000L)
        CapturingUdpReceiver().use { receiver ->
            val session = ViewerSession(http = noHttp, scope = scope, clock = { clockNow.get() })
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
                assertTrue(receiver.requestedGroups.isEmpty())
            } finally {
                circuit.close(sendCloseCircuit = false)
                scope.cancel()
            }
        }
    }
}
