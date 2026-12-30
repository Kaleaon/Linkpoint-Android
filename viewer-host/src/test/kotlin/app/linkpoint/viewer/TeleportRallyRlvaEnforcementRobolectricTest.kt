package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class TeleportRallyRlvaEnforcementRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class PacketSink : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 100 }
        val messageIds = CopyOnWriteArrayList<Int>()
        val instantMessages = CopyOnWriteArrayList<Incoming.InstantMessage>()

        @Volatile var running = true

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
                val decoded = PacketCodec.decode(buf, dp.length)
                val _ = messageIds.add(decoded.messageId)
                if (decoded.messageId == Msg.ImprovedInstantMessage) {
                    val parsed = Messages.parse(decoded.messageId, decoded.body) as? Incoming.InstantMessage
                    if (parsed != null) {
                        val _ = instantMessages.add(parsed)
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun startLureCount(): Int = messageIds.count { it == Msg.StartLure }

        fun imCount(): Int = instantMessages.size

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun prepareConnectedHost(host: ViewerHost, sink: PacketSink): UUID {
        val accountId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val agentIdField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentIdField.isAccessible = true
        agentIdField.set(host.session, accountId)
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(host.session, sessionId)
        val loginField = ViewerSession::class.java.getDeclaredField("login")
        loginField.isAccessible = true
        loginField.set(
            host.session,
            LoginResult(
                agentId = accountId.toString(),
                sessionId = sessionId.toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 1,
                simIp = "127.0.0.1",
                simPort = sink.socket.localPort,
                seedCapability = "",
                firstName = "Test",
                lastName = "Host",
                regionX = 256000,
                regionY = 256000,
                message = "",
                buddies = emptyList(),
                inventoryRootId = UUID.randomUUID().toString(),
                mfaHash = null,
                raw = emptyMap(),
            ),
        )
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(
            host.session,
            Circuit(
                host.scope,
                InetSocketAddress("127.0.0.1", sink.socket.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ),
        )
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "Secret Club", access = 0, waterHeight = 20f, handle = 0L),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(111f, 222f, 33f))
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        return accountId
    }

    @Test
    fun currentHostSlurlReturnsEmptyUnderShowlocAndRestoresWhenUnlockedOrDisabled() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        PacketSink().use { sink ->
            try {
                val _ = prepareConnectedHost(host, sink)
                host.setRlvaEnabled(true)

                val unrestricted = host.currentHostSlurl()
                assertTrue("Expected formatted SLURL when unrestricted, got '$unrestricted'", unrestricted.contains("Secret"))

                val collarId = UUID.randomUUID()
                val _ = host.session.rlva.processCommand(collarId, "Collar", "@showloc=n")
                assertEquals("", host.currentHostSlurl())

                host.setRlvaEnabled(false)
                assertTrue("Disabling RLVa should restore SLURL", host.currentHostSlurl().contains("Secret"))

                host.setRlvaEnabled(true)
                val _ = host.session.rlva.processCommand(collarId, "Collar", "@clear")
                assertTrue("Clearing @showloc=n should restore SLURL", host.currentHostSlurl().contains("Secret"))
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun canStartImToEnforcesStartImDirectionalExceptionsAndLindenExemption() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        PacketSink().use { sink ->
            try {
                val _ = prepareConnectedHost(host, sink)
                host.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val blockedPeer = UUID.randomUUID()
                val exemptPeer = UUID.randomUUID()
                val deniedPeer = UUID.randomUUID()
                val lindenPeer = UUID.randomUUID()

                val _ = host.session.rlva.processCommand(collarId, "Collar", "@startim=n,startim:$exemptPeer=add")
                assertFalse(host.canStartImTo(blockedPeer, "Blocked Resident"))
                assertTrue(host.canStartImTo(exemptPeer, "Exempt Resident"))
                assertTrue(host.canStartImTo(lindenPeer, "Governor Linden"))

                val _ = host.session.rlva.processCommand(collarId, "Collar", "@clear,startimto:$deniedPeer=n")
                assertFalse(host.canStartImTo(deniedPeer, "Denied Resident"))
                assertTrue(host.canStartImTo(blockedPeer, "Blocked Resident"))

                host.setRlvaEnabled(false)
                assertTrue(host.canStartImTo(deniedPeer, "Denied Resident"))
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun startTeleportRallyRedactsLocationAndSkipsBlockedOnlineAndOfflineTargetsUnderShowloc() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        PacketSink().use { sink ->
            try {
                val _ = prepareConnectedHost(host, sink)
                host.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                val _ = host.session.rlva.processCommand(collarId, "Collar", "@showloc=n")

                val onlineFriend = UUID.randomUUID()
                val offlineFriend = UUID.randomUUID()
                val done = CompletableDeferred<Int>()

                host.startTeleportRally(
                    title = "Secret Gathering",
                    onlineTargets = listOf(onlineFriend to "Alice Resident"),
                    offlineTargets = listOf(offlineFriend to "Bob Resident"),
                    message = "Come over",
                    sendOfflineSlurl = true,
                    onComplete = { done.complete(it) },
                )

                val sentCount = withTimeout(5_000L) { done.await() }
                assertEquals(0, sentCount)

                val rally = host.activeTeleportRally.value
                assertNotNull(rally)
                assertEquals("", rally!!.hostRegionName)
                assertEquals("", rally.hostSlurl)
                assertTrue("Offline targets must be skipped under @showloc=n", rally.offlineMembers.isEmpty())
                assertEquals(
                    TeleportRallyMemberStatus.QUEUED,
                    rally.members.single { it.agentId == onlineFriend }.status,
                )
                assertEquals(0, sink.startLureCount())
                assertEquals(0, sink.imCount())
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun startTeleportRallyEnforcesStartImAndSendImWithAccurateSentCountsAndExemptions() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        PacketSink().use { sink ->
            try {
                val _ = prepareConnectedHost(host, sink)
                host.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val blockedOnline = UUID.randomUUID()
                val exemptOnline = UUID.randomUUID()
                val blockedOffline = UUID.randomUUID()
                val lindenOffline = UUID.randomUUID()

                // @startim=n blocks everyone except exemptOnline and Linden Lab staff.
                val _ = host.session.rlva.processCommand(collarId, "Collar", "@startim=n,startim:$exemptOnline=add")

                val done = CompletableDeferred<Int>()
                host.startTeleportRally(
                    title = "Club Night",
                    onlineTargets = listOf(
                        blockedOnline to "Blocked Online",
                        exemptOnline to "Exempt Online",
                    ),
                    offlineTargets = listOf(
                        blockedOffline to "Blocked Offline",
                        lindenOffline to "Governor Linden",
                    ),
                    message = "Join us",
                    sendOfflineSlurl = true,
                    onComplete = { done.complete(it) },
                )

                val sentCount = withTimeout(10_000L) { done.await() }
                assertEquals(2, sentCount)

                val rally = host.activeTeleportRally.value!!
                assertEquals(
                    TeleportRallyMemberStatus.QUEUED,
                    rally.members.single { it.agentId == blockedOnline }.status,
                )
                assertEquals(
                    TeleportRallyMemberStatus.INVITED,
                    rally.members.single { it.agentId == exemptOnline }.status,
                )
                assertEquals(
                    TeleportRallyMemberStatus.QUEUED,
                    rally.members.single { it.agentId == blockedOffline }.status,
                )
                assertEquals(
                    TeleportRallyMemberStatus.OFFLINE_SLURL_SENT,
                    rally.members.single { it.agentId == lindenOffline }.status,
                )
                assertEquals(1, rally.offlineSlurlSentCount)
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun resendTeleportRallyToPendingRespectsNewlyActivatedLocksAndAccurateSentCounts() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        PacketSink().use { sink ->
            try {
                val _ = prepareConnectedHost(host, sink)
                host.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val regularFriend = UUID.randomUUID()
                val lindenFriend = UUID.randomUUID()

                // Start rally while unrestricted -> both online friends are invited.
                val initialDone = CompletableDeferred<Int>()
                host.startTeleportRally(
                    title = "Hangout",
                    onlineTargets = listOf(
                        regularFriend to "Alice Resident",
                        lindenFriend to "Support Linden",
                    ),
                    offlineTargets = emptyList(),
                    message = "Join me",
                    sendOfflineSlurl = false,
                    onComplete = { initialDone.complete(it) },
                )
                assertEquals(2, withTimeout(5_000L) { initialDone.await() })

                // Now activate @showloc=n and @sendim=n before resending pending invites.
                val _ = host.session.rlva.processCommand(collarId, "Collar", "@showloc=n,sendim=n")

                val resendDone = CompletableDeferred<Int>()
                host.resendTeleportRallyToPending { resendDone.complete(it) }
                val resendCount = withTimeout(5_000L) { resendDone.await() }
                assertEquals(1, resendCount)

                val rally = host.activeTeleportRally.value!!
                assertEquals(
                    "Blocked member must not be marked INVITED on resend",
                    TeleportRallyMemberStatus.QUEUED,
                    rally.members.single { it.agentId == regularFriend }.status,
                )
                assertEquals(
                    "Linden member remains exempt on resend",
                    TeleportRallyMemberStatus.INVITED,
                    rally.members.single { it.agentId == lindenFriend }.status,
                )
            } finally {
                host.close()
            }
        }
    }
}
