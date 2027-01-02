package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.login.WebProfileCredentials
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class RlvaLocationGateTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeLocationSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val sentMessageIds = CopyOnWriteArrayList<Int>()
        val signal = TestSignal()

        @Volatile var running = true
        private var seq = 0
        private var client: java.net.SocketAddress? = null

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
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                val _ = sentMessageIds.add(p.messageId)
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        val handle = (256000L shl 32) or 256000L
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64(handle)
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.SetStartLocationRequest,
                    Msg.CreateInventoryItem,
                    Msg.PickInfoUpdate,
                    Msg.ClassifiedInfoUpdate,
                    -> {
                        signal.signal()
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun send(out: Outgoing, zero: Boolean = false) {
            val target = client ?: return
            val s = ++seq
            val flags = if (out.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, out.id, out.body)
            } else {
                PacketCodec.encode(s, flags, out.id, out.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, target))
        }

        fun loginResult(): LoginResult = LoginResult(
            agentId = agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 42,
            simIp = "127.0.0.1",
            simPort = socket.localPort,
            seedCapability = "",
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )

        fun count(messageId: Int): Int = sentMessageIds.count { it == messageId }

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    private data class RecordedHttpRequest(
        val method: String,
        val url: String,
        val body: ByteArray?,
    )

    private class RecordingHttp(
        private val handler: (RecordedHttpRequest) -> HttpResponse,
    ) : Http {
        val requests = CopyOnWriteArrayList<RecordedHttpRequest>()

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = record("GET", url, null)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = record("POST", url, body)

        override suspend fun requestNoRedirect(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = record(method, url, body)

        private fun record(method: String, url: String, body: ByteArray?): HttpResponse {
            val req = RecordedHttpRequest(method, url, body)
            val _ = requests.add(req)
            return handler(req)
        }
    }

    private suspend inline fun <reified T : Throwable> assertFailsWith(block: suspend () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw AssertionError("Expected ${T::class.java.simpleName} but caught ${t::class.java.simpleName}: ${t.message}", t)
        }
        fail("Expected ${T::class.java.simpleName} to be thrown")
        error("Unreachable")
    }

    @Test
    fun gateHelpersHonorOptInAndShowlocState() {
        val rlva = RlvaEngine()
        val source = UUID.randomUUID()

        assertTrue(RlvaLocationGate.canShowLocation(rlva))
        assertTrue(RlvaLocationGate.canSaveLocationRecord(rlva, hasExplicitSavedPosition = false))
        assertTrue(RlvaLocationGate.effectiveIncludeSnapshotLocation(rlva, requestedIncludeLocation = true))
        assertFalse(RlvaLocationGate.effectiveIncludeSnapshotLocation(rlva, requestedIncludeLocation = false))

        // Opt-in guarantee: disabled engine always allows.
        rlva.enabled = false
        val _ = rlva.processCommand(source, "Collar", "@showloc=n")
        assertTrue(RlvaLocationGate.canShowLocation(rlva))
        assertTrue(RlvaLocationGate.effectiveIncludeSnapshotLocation(rlva, requestedIncludeLocation = true))

        // Enabled + @showloc=n blocks live location capture, allows explicit saved position.
        rlva.enabled = true
        val _ = rlva.processCommand(source, "Collar", "@showloc=n")
        assertFalse(RlvaLocationGate.canShowLocation(rlva))
        assertFalse(RlvaLocationGate.canSaveLocationRecord(rlva, hasExplicitSavedPosition = false))
        assertTrue(RlvaLocationGate.canSaveLocationRecord(rlva, hasExplicitSavedPosition = true))
        assertFalse(RlvaLocationGate.effectiveIncludeSnapshotLocation(rlva, requestedIncludeLocation = true))

        // Clearing @showloc=y restores access.
        val _ = rlva.processCommand(source, "Collar", "@showloc=y")
        assertTrue(RlvaLocationGate.canShowLocation(rlva))
        assertTrue(RlvaLocationGate.canSaveLocationRecord(rlva, hasExplicitSavedPosition = false))
        assertTrue(RlvaLocationGate.effectiveIncludeSnapshotLocation(rlva, requestedIncludeLocation = true))
    }

    @Test
    fun setHomeHereAndCreateLandmarkHereBlockedUnderShowlocAndAllowedWhenCleared() = runBlocking<Unit> {
        FakeLocationSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session._region.value = RegionInfo(
                    name = "Test Region",
                    access = 13,
                    handle = (256000L shl 32) or 256000L,
                )
                val source = UUID.randomUUID()
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(source, "Collar", "@showloc=n")

                val setHomeNotice = async(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.first { it is ViewerNotice.Error }
                }
                assertFalse(session.setHomeHere())
                val errHome = setHomeNotice.await() as ViewerNotice.Error
                assertEquals(SessionNoticeReason.RlvaLocationRestricted, errHome.typedReason)
                assertEquals(0, sim.count(Msg.SetStartLocationRequest))
                assertTrue(session.chat.value.none { it.systemReason is SystemChatReason.HomeLocationSet })

                val initialItemCount = session.inventory.value.items.values.sumOf { it.size }
                val landmarkNotice = async(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.first { it is ViewerNotice.Error }
                }
                assertNull(session.createLandmarkHere(customName = "Secret Spot"))
                val errLandmark = landmarkNotice.await() as ViewerNotice.Error
                assertEquals(SessionNoticeReason.RlvaLocationRestricted, errLandmark.typedReason)
                assertEquals(0, sim.count(Msg.CreateInventoryItem))
                assertEquals(initialItemCount, session.inventory.value.items.values.sumOf { it.size })

                // Clearing @showloc=y allows both actions and sends packets.
                val _ = session.rlva.processCommand(source, "Collar", "@showloc=y")
                assertTrue(session.setHomeHere())
                sim.signal.awaitCondition(2_000L, "SetStartLocationRequest after clearing @showloc") {
                    sim.count(Msg.SetStartLocationRequest) == 1
                }
                assertTrue(session.chat.value.any { it.systemReason is SystemChatReason.HomeLocationSet })

                val createdId = session.createLandmarkHere(customName = "Allowed Spot")
                assertNotNull(createdId)
                sim.signal.awaitCondition(2_000L, "CreateInventoryItem after clearing @showloc") {
                    sim.count(Msg.CreateInventoryItem) == 1
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun savePickAndSaveClassifiedBlockLivePositionUnderShowlocButAllowExplicitSavedPosition() = runBlocking<Unit> {
        FakeLocationSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                val source = UUID.randomUUID()
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(source, "Collar", "@showloc=n")

                // New pick without explicit posGlobal is blocked.
                val pickNotice = async(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.first { it is ViewerNotice.Error }
                }
                val pickErr = assertFailsWith<RlvaLocationRestrictedException> {
                    val _ = session.savePick(name = "Hidden", description = "Desc", posGlobal = null)
                }
                assertEquals(SessionNoticeReason.RlvaLocationRestricted, pickErr.reason)
                assertEquals(
                    SessionNoticeReason.RlvaLocationRestricted,
                    (pickNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(0, sim.count(Msg.PickInfoUpdate))

                // New classified without explicit posGlobal is blocked.
                val classifiedNotice = async(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.first { it is ViewerNotice.Error }
                }
                val classifiedErr = assertFailsWith<RlvaLocationRestrictedException> {
                    val _ = session.saveClassified(name = "Hidden Ad", description = "Desc", posGlobal = null)
                }
                assertEquals(SessionNoticeReason.RlvaLocationRestricted, classifiedErr.reason)
                assertEquals(
                    SessionNoticeReason.RlvaLocationRestricted,
                    (classifiedNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(0, sim.count(Msg.ClassifiedInfoUpdate))

                // Editing an existing pick or classified with explicit posGlobal remains allowed under @showloc=n.
                val savedPos = Triple(256100.0, 256200.0, 30.0)
                val _ = session.savePick(name = "Edited Pick", description = "Updated text", posGlobal = savedPos)
                sim.signal.awaitCondition(2_000L, "PickInfoUpdate with explicit posGlobal") {
                    sim.count(Msg.PickInfoUpdate) == 1
                }

                val _ = session.saveClassified(
                    name = "Edited Ad",
                    description = "Updated text",
                    posGlobal = savedPos,
                )
                sim.signal.awaitCondition(2_000L, "ClassifiedInfoUpdate with explicit posGlobal") {
                    sim.count(Msg.ClassifiedInfoUpdate) == 1
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun profileFeedUploadForcesAddLocFalseUnderShowlocAndRestoresWhenCleared() = runTest {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val baseUrl = "https://my.secondlife.com"
        val creds = WebProfileCredentials(
            openIdUrl = "https://id.secondlife.com/openid/loginsubmit",
            openIdToken = "test-openid-token",
            webProfileUrl = baseUrl,
        )
        val http = RecordingHttp { req ->
            when {
                req.url == creds.openIdUrl -> HttpResponse(
                    status = 200,
                    body = ByteArray(0),
                    headers = mapOf("set-cookie" to "_sl_session=cookie-val; Path=/; HttpOnly"),
                )

                req.url.startsWith("$baseUrl/snapshots/s3_upload_config") -> HttpResponse(
                    status = 200,
                    body = """{"url":"https://s3.amazonaws.com/sl","form_elements":{"key":"k"}}""".toByteArray(),
                )

                req.url == "https://s3.amazonaws.com/sl" -> HttpResponse(
                    status = 204,
                    body = ByteArray(0),
                )

                else -> error("Unexpected request: ${req.url}")
            }
        }
        val session = createTestViewerSession(http, backgroundScope)
        session._state.value = ConnectionState.CONNECTED
        session.webProfileCredentials = creds

        val source = UUID.randomUUID()
        session.rlva.enabled = true
        val _ = session.rlva.processCommand(source, "Collar", "@showloc=n")

        val _ = session.uploadSnapshotToProfileFeed(
            pngBytes = pngBytes,
            caption = "Under showloc",
            includeLocation = true,
        )
        val restrictedConfigReq = http.requests.first { it.url.contains("s3_upload_config") }
        assertTrue(
            "Expected add_loc=false under @showloc=n, got ${restrictedConfigReq.url}",
            restrictedConfigReq.url.contains("add_loc=false"),
        )

        http.requests.clear()
        val _ = session.rlva.processCommand(source, "Collar", "@showloc=y")
        val _ = session.uploadSnapshotToProfileFeed(
            pngBytes = pngBytes,
            caption = "After showloc cleared",
            includeLocation = true,
        )
        val allowedConfigReq = http.requests.first { it.url.contains("s3_upload_config") }
        assertTrue(
            "Expected add_loc=true when @showloc=y, got ${allowedConfigReq.url}",
            allowedConfigReq.url.contains("add_loc=true"),
        )
    }

    @Test
    fun sendSnapshotPostcardBlockedUnderShowlocBeforeAnyHttpCall() = runTest {
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val http = RecordingHttp { req ->
            when (req.url) {
                "https://sim.agni.secondlife.io/cap/send-postcard" -> HttpResponse(
                    status = 200,
                    body = Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to "https://sim.agni.secondlife.io/cap/postcard-uploader",
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                "https://sim.agni.secondlife.io/cap/postcard-uploader" -> HttpResponse(
                    status = 200,
                    body = Llsd.toXml(mapOf("state" to "complete")).toByteArray(Charsets.UTF_8),
                )

                else -> error("Unexpected request: ${req.url}")
            }
        }
        val session = createTestViewerSession(http, backgroundScope)
        session._state.value = ConnectionState.CONNECTED
        session._capabilities.value = mapOf("SendPostcard" to "https://sim.agni.secondlife.io/cap/send-postcard")
        val regionHandle = (256_000L shl 32) or 512_000L
        session._region.value = RegionInfo(name = "Test Region", access = 13, handle = regionHandle)

        val source = UUID.randomUUID()
        session.rlva.enabled = true
        val _ = session.rlva.processCommand(source, "Collar", "@showloc=n")

        val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            session.notices.first { it is ViewerNotice.Error }
        }
        val err = assertFailsWith<RlvaLocationRestrictedException> {
            session.sendSnapshotPostcard(
                jpegBytes = jpegBytes,
                recipientEmail = "friend@example.com",
                senderName = "Test Resident",
                subject = "Secret",
                message = "Hello",
                globalPosition = Triple(256128.0, 512064.0, 32.5),
            )
        }
        assertEquals(SessionNoticeReason.RlvaLocationRestricted, err.reason)
        assertEquals(
            SessionNoticeReason.RlvaLocationRestricted,
            (noticeDeferred.await() as ViewerNotice.Error).typedReason,
        )
        assertEquals("Postcard must send zero HTTP requests under @showloc=n", 0, http.requests.size)

        // Clearing @showloc=y restores postcard delivery.
        val _ = session.rlva.processCommand(source, "Collar", "@showloc=y")
        session.sendSnapshotPostcard(
            jpegBytes = jpegBytes,
            recipientEmail = "friend@example.com",
            senderName = "Test Resident",
            subject = "Allowed",
            message = "Hello",
            globalPosition = Triple(256128.0, 512064.0, 32.5),
        )
        assertEquals(2, http.requests.size)
    }
}
