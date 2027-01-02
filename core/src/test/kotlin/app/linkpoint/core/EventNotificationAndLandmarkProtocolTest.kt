package app.linkpoint.core

import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginEventNotification
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class EventNotificationAndLandmarkProtocolTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val agentId = UUID.fromString("11111111-2222-4333-8444-555555555555")
    private val sessionId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
    private val landmarksFolderId = UUID.fromString("33333333-4444-4555-8666-777777777777")

    @Test
    fun parseResultExtractsEventNotificationsFieldsAndDeduplicates() {
        val raw: Map<String, Any?> = mapOf(
            "agent_id" to agentId.toString(),
            "session_id" to sessionId.toString(),
            "secure_session_id" to UUID.randomUUID().toString(),
            "circuit_code" to 12345,
            "sim_ip" to "127.0.0.1",
            "sim_port" to 9000,
            "seed_capability" to "https://sim.example/caps/seed",
            "first_name" to "Aria",
            "last_name" to "Linden",
            "event_notifications" to listOf(
                mapOf(
                    "event_id" to 98765,
                    "event_date_ut" to 1796932800L,
                    "event_date" to "12/10 08:00 PM",
                    "event_name" to "Sunset Jazz at Caledon",
                ),
                mapOf(
                    "event_id" to "98765",
                    "event_date_ut" to "1796939999",
                    "event_date" to "duplicate",
                    "event_name" to "Duplicate Should Be Ignored",
                ),
                mapOf(
                    "event_id" to "424242",
                    "event_date_ut" to "1796940000",
                    "event_date" to "12/10 10:00 PM",
                    "event_name" to "  Blender Mesh Workshop  ",
                ),
                mapOf(
                    "event_id" to 0,
                    "event_date_ut" to 1796940000L,
                    "event_date" to "invalid",
                    "event_name" to "Zero Id",
                ),
                "not-a-map",
            ),
        )

        val result = LoginClient.parseResult(raw)

        assertTrue(result.hasEventNotifications)
        assertEquals(
            listOf(
                LoginEventNotification(
                    eventId = 98765L,
                    eventDateUtc = 1796932800L,
                    eventDate = "12/10 08:00 PM",
                    eventName = "Sunset Jazz at Caledon",
                ),
                LoginEventNotification(
                    eventId = 424242L,
                    eventDateUtc = 1796940000L,
                    eventDate = "12/10 10:00 PM",
                    eventName = "Blender Mesh Workshop",
                ),
            ),
            result.eventNotifications,
        )
    }

    @Test
    fun parseResultDistinguishesOmittedEventNotificationsFromEmptyList() {
        val base: Map<String, Any?> = mapOf(
            "agent_id" to agentId.toString(),
            "session_id" to sessionId.toString(),
            "secure_session_id" to UUID.randomUUID().toString(),
            "circuit_code" to 12345,
            "sim_ip" to "127.0.0.1",
            "sim_port" to 9000,
            "seed_capability" to "https://sim.example/caps/seed",
            "first_name" to "Aria",
            "last_name" to "Linden",
        )

        val omitted = LoginClient.parseResult(base)
        assertFalse(omitted.hasEventNotifications)
        assertTrue(omitted.eventNotifications.isEmpty())

        val empty = LoginClient.parseResult(base + ("event_notifications" to emptyList<Any>()))
        assertTrue(empty.hasEventNotifications)
        assertTrue(empty.eventNotifications.isEmpty())
    }

    @Test
    fun eventNotificationAddRequestMatchesWireTemplate() {
        val msg = Messages.eventNotificationAddRequest(agentId, sessionId, 98765L)

        assertEquals(Msg.EventNotificationAddRequest, msg.id)
        assertEquals(0xFFFF00B5.toInt(), msg.id)
        assertTrue(msg.reliable)
        assertFalse(msg.zeroCoded)
        val r = WireReader(msg.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(98765L, r.u32())
        assertEquals(0, r.remaining)
    }

    @Test
    fun eventNotificationRemoveRequestMatchesWireTemplate() {
        val msg = Messages.eventNotificationRemoveRequest(agentId, sessionId, 98765L)

        assertEquals(Msg.EventNotificationRemoveRequest, msg.id)
        assertEquals(0xFFFF00B6.toInt(), msg.id)
        assertTrue(msg.reliable)
        assertFalse(msg.zeroCoded)
        val r = WireReader(msg.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(98765L, r.u32())
        assertEquals(0, r.remaining)
    }

    @Test
    fun createLandmarkForEventMatchesWireTemplateAndTruncatesLongUtf8Names() {
        val msg = Messages.createLandmarkForEvent(
            agentId = agentId,
            sessionId = sessionId,
            eventId = 98765L,
            folderId = landmarksFolderId,
            name = "Sunset Jazz at Caledon",
        )

        assertEquals(Msg.CreateLandmarkForEvent, msg.id)
        assertEquals(0xFFFF0132.toInt(), msg.id)
        assertTrue(msg.reliable)
        assertTrue(msg.zeroCoded)
        val r = WireReader(msg.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(98765L, r.u32())
        assertEquals(landmarksFolderId, r.uuid())
        assertEquals("Sunset Jazz at Caledon", r.str1())
        assertEquals(0, r.remaining)

        val longUnicodeName = "🎵".repeat(80) // 320 UTF-8 bytes
        val truncated = Messages.createLandmarkForEvent(
            agentId = agentId,
            sessionId = sessionId,
            eventId = 42L,
            folderId = landmarksFolderId,
            name = longUnicodeName,
        )
        val tr = WireReader(truncated.body)
        assertEquals(agentId, tr.uuid())
        assertEquals(sessionId, tr.uuid())
        assertEquals(42L, tr.u32())
        assertEquals(landmarksFolderId, tr.uuid())
        val decodedName = tr.str1()
        assertTrue(decodedName.toByteArray(Charsets.UTF_8).size <= 254)
        assertEquals(0, tr.remaining)
    }

    @Test
    fun disconnectedSessionReturnsFalseForEventNotificationAndLandmarkActions() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val session = createTestViewerSession(UrlConnectionHttp(), scope)
            assertTrue(session.subscribedEventNotifications.value.isEmpty())
            assertFalse(session.eventNotificationsSupported.value)
            assertFalse(session.subscribeEventNotification(98765L, "Sunset Jazz", 1796932800L))
            assertFalse(session.unsubscribeEventNotification(98765L))
            assertFalse(session.createLandmarkForEvent(98765L, "Sunset Jazz"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun connectedSessionSeedsSubscriptionsSendsWireMessagesAndClearsOnDisconnect() = runBlocking {
        val scope = liveIoTestScope()
        FakeSim().use { sim ->
            val session = createTestViewerSession(
                FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
                scope,
            )
            val loginSessionId = UUID.randomUUID()
            val initialNotification = LoginEventNotification(
                eventId = 1001L,
                eventDateUtc = 1796932800L,
                eventDate = "12/10 08:00 PM",
                eventName = "Opening Gala",
            )
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = loginSessionId.toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 202,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "",
                firstName = "Event",
                lastName = "Tester",
                regionX = 256_000,
                regionY = 256_256,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
                inventorySkeleton = emptyList(),
                eventNotifications = listOf(initialNotification),
                hasEventNotifications = true,
            )

            try {
                session.connect(login)

                assertTrue(session.eventNotificationsSupported.value)
                assertEquals(listOf(initialNotification), session.subscribedEventNotifications.value)

                // Subscribe to a new event
                assertTrue(session.subscribeEventNotification(555L, "Sunset Jazz", 1796950000L))
                val addPacket = sim.awaitPacket(Msg.EventNotificationAddRequest)
                val addReader = WireReader(addPacket)
                assertEquals(sim.agent, addReader.uuid())
                assertEquals(loginSessionId, addReader.uuid())
                assertEquals(555L, addReader.u32())
                assertTrue(session.subscribedEventNotifications.value.any { it.eventId == 555L })

                // Unsubscribe from the event
                assertTrue(session.unsubscribeEventNotification(555L))
                val removePacket = sim.awaitPacket(Msg.EventNotificationRemoveRequest)
                val removeReader = WireReader(removePacket)
                assertEquals(sim.agent, removeReader.uuid())
                assertEquals(loginSessionId, removeReader.uuid())
                assertEquals(555L, removeReader.u32())
                assertFalse(session.subscribedEventNotifications.value.any { it.eventId == 555L })

                // Create landmark for an event
                assertTrue(session.createLandmarkForEvent(1001L, "Opening Gala", landmarksFolderId))
                val landmarkPacket = sim.awaitPacket(Msg.CreateLandmarkForEvent)
                val lmReader = WireReader(landmarkPacket)
                assertEquals(sim.agent, lmReader.uuid())
                assertEquals(loginSessionId, lmReader.uuid())
                assertEquals(1001L, lmReader.u32())
                assertEquals(landmarksFolderId, lmReader.uuid())
                assertEquals("Opening Gala", lmReader.str1())

                session.logout()
                assertTrue(session.subscribedEventNotifications.value.isEmpty())
                assertFalse(session.eventNotificationsSupported.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
