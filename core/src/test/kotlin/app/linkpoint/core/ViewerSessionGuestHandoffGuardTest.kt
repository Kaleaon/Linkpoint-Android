package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.PaymentSubmissionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ViewerSessionGuestHandoffGuardTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    @Test
    fun guestHandoffBlocksPaymentsChatTeleportsInventoryAndSocialBeforeNetworkTx() = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 99,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "",
                        firstName = "Test",
                        lastName = "Resident",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )

                // Report a positive balance so payment validation would otherwise succeed.
                sim.inject(
                    Outgoing(
                        Msg.MoneyBalanceReply,
                        WireWriter().uuid(sim.agent).uuid(UUID(0, 0)).bool(true).s32(500).s32(0).s32(0).str1("").toByteArray(),
                        true,
                    ),
                )
                val _ = session.balance.awaitState(what = "balance 500") { it == 500 }

                assertFalse(session.guestHandoffActive.value)
                session.setGuestHandoffActive(true)
                assertTrue(session.guestHandoffActive.value)

                val emittedErrors = mutableListOf<ViewerNotice.Error>()
                val noticeCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.collect { notice ->
                        if (notice is ViewerNotice.Error) emittedErrors += notice
                    }
                }

                val targetId = UUID.randomUUID()

                // Payments must be blocked fail-closed regardless of balance or recipient type.
                val payObjectResult = session.submitConfirmedPayment(targetId, "Vendor", amount = 10, isResident = false)
                assertTrue(payObjectResult is PaymentSubmissionResult.BlockedByGuestHandoff)

                val payResidentResult = session.submitConfirmedPayment(targetId, "Alice Resident", amount = 25, isResident = true)
                assertTrue(payResidentResult is PaymentSubmissionResult.BlockedByGuestHandoff)

                // Outgoing chat/IM/group/conference mutations are blocked.
                session.sendChat("Hello world")
                session.sendInstantMessage(targetId, "Private message", "Alice")
                session.sendGroupChat(targetId, "Group message")
                session.sendConferenceChat(targetId, "Conference message")

                // Teleports are blocked.
                assertFalse(session.teleportLocal(128f, 128f, 25f))
                assertFalse(session.teleportToAvatar(targetId))
                assertFalse(session.teleportBack())
                assertFalse(session.teleportForward())
                session.teleportHome()
                session.teleportToLandmark(targetId, "Home")

                // Inventory, build, and social mutations are blocked.
                session.removeInventoryItem(targetId)
                session.removeInventoryFolder(targetId)
                assertFalse(session.trashObject(42L))
                session.removeFriend(targetId)
                assertFalse(session.joinGroup(targetId))
                session.leaveGroup(targetId)

                yield()
                noticeCollector.cancel()
                assertTrue("Expected ViewerNotice.Error emissions for blocked mutations", emittedErrors.isNotEmpty())
                assertTrue(emittedErrors.all { it.expectedUserError })
                assertTrue(
                    "Expected typed SessionNoticeReason.GuestHandoffBlocked for all blocked notices",
                    emittedErrors.all { it.typedReason is SessionNoticeReason.GuestHandoffBlocked },
                )

                session.setGuestHandoffActive(false)
                assertFalse(session.guestHandoffActive.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
