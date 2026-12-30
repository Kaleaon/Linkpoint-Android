package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class ProtocolAndLlsdFixesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    // ---- 1. Canonical Low UDP message IDs (no collision on Low 48) ----

    @Test
    fun canonicalDirectoryAndClassifiedLowMessageIdsMatchTemplate() {
        fun low(n: Int) = (0xFFFF0000L or n.toLong()).toInt()

        assertEquals(low(31), Msg.DirFindQuery)
        assertEquals(low(33), Msg.DirPlacesQuery)
        assertEquals(low(35), Msg.DirPlacesReply)
        assertEquals(low(36), Msg.DirPeopleReply)
        assertEquals(low(37), Msg.DirEventsReply)
        assertEquals(low(38), Msg.DirGroupsReply)
        assertEquals(low(39), Msg.DirClassifiedQuery)
        assertEquals(low(41), Msg.DirClassifiedReply)
        assertEquals(low(42), Msg.AvatarClassifiedReply)
        assertEquals(low(43), Msg.ClassifiedInfoRequest)
        assertEquals(low(44), Msg.ClassifiedInfoReply)
        assertEquals(low(45), Msg.ClassifiedInfoUpdate)
        assertEquals(low(46), Msg.ClassifiedDelete)
        assertEquals(low(47), Msg.ClassifiedGodDelete)
        assertEquals(low(48), Msg.DirLandQuery)
        assertEquals(low(50), Msg.DirLandReply)
        assertNotEquals("ClassifiedDelete must not collide with DirLandQuery", Msg.ClassifiedDelete, Msg.DirLandQuery)

        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val queryId = UUID.randomUUID()
        assertEquals(Msg.DirFindQuery, Messages.dirPeopleQuery(agentId, sessionId, queryId, "alice").id)
        assertEquals(Msg.DirFindQuery, Messages.dirEventsQuery(agentId, sessionId, queryId, "music").id)
        assertEquals(Msg.DirFindQuery, Messages.dirGroupsQuery(agentId, sessionId, queryId, "builders").id)
    }

    // ---- 2. Caps.fetchWithFeatures preserves http:// capability URLs verbatim ----

    @Test
    fun capsFetchWithFeaturesPreservesAgniAndAditiHttpCapabilityUrlsWhileBlockingPrivateIps() = runBlocking {
        val policy = EndpointPolicy.withResolver(allowsLocal = false) { host ->
            when (host.lowercase()) {
                "simhost.agni.secondlife.io",
                "asset-cdn.glb.agni.lindenlab.com",
                "asset-cdn.glb.aditi.lindenlab.com",
                -> listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))

                "internal.metadata.local" -> listOf(InetAddress.getByAddress(host, byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte())))

                else -> listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            }
        }
        val seedReply = Llsd.toXml(
            mapOf(
                "EventQueueGet" to "https://simhost.agni.secondlife.io:12043/cap/eq",
                "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/cap/viewer-asset",
                "GetTexture" to "http://asset-cdn.glb.agni.lindenlab.com/cap/get-texture",
                "GetMesh" to "http://asset-cdn.glb.aditi.lindenlab.com/cap/get-mesh",
                "GetMesh2" to "http://asset-cdn.glb.aditi.lindenlab.com/cap/get-mesh2",
                "BlockedSsrf" to "http://internal.metadata.local/latest/meta-data/",
            ),
        ).toByteArray(Charsets.UTF_8)
        val http = FakeHttp { _, _ -> HttpResponse(200, seedReply) }

        val result = Caps.fetchWithFeatures(
            http = http,
            seedUrl = "https://simhost.agni.secondlife.io:12043/cap/seed",
            endpointPolicy = policy,
        )

        assertEquals("https://simhost.agni.secondlife.io:12043/cap/eq", result.caps["EventQueueGet"])
        assertEquals("http://asset-cdn.glb.agni.lindenlab.com/cap/viewer-asset", result.caps["ViewerAsset"])
        assertEquals("http://asset-cdn.glb.agni.lindenlab.com/cap/get-texture", result.caps["GetTexture"])
        assertEquals("http://asset-cdn.glb.aditi.lindenlab.com/cap/get-mesh", result.caps["GetMesh"])
        assertEquals("http://asset-cdn.glb.aditi.lindenlab.com/cap/get-mesh2", result.caps["GetMesh2"])
        assertNull("SSRF/link-local cap URL must still be blocked by EndpointPolicy", result.caps["BlockedSsrf"])
        assertEquals(0, result.droppedCleartextCount)
    }

    // ---- 3. TextureFetcher / SculptFetcher / MeshFetcher ViewerAsset fallback ----

    @Test
    fun textureSculptAndMeshCapabilityResolversFallBackToViewerAsset() {
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/get-texture",
            Caps.resolveTextureCapability(
                mapOf(
                    "GetTexture" to "http://asset-cdn.glb.agni.lindenlab.com/get-texture",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
            Caps.resolveTextureCapability(
                mapOf("ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset"),
            ),
        )
        assertNull(Caps.resolveTextureCapability(emptyMap()))

        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/get-mesh2",
            Caps.resolveMeshCapability(
                mapOf(
                    "GetMesh2" to "http://asset-cdn.glb.agni.lindenlab.com/get-mesh2",
                    "GetMesh" to "http://asset-cdn.glb.agni.lindenlab.com/get-mesh",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/get-mesh",
            Caps.resolveMeshCapability(
                mapOf(
                    "GetMesh" to "http://asset-cdn.glb.agni.lindenlab.com/get-mesh",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
            Caps.resolveMeshCapability(
                mapOf("ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset"),
            ),
        )
        assertNull(Caps.resolveMeshCapability(emptyMap()))
    }

    // ---- 4. EventQueue held HTTP 504 idle timeout ----

    @Test
    fun eventQueueTreatsHeld504AsIdleTimeoutAndFast504AsTransientFailure() = runBlocking {
        val nowMs = AtomicLong(1_000L)
        val callCount = AtomicInteger(0)
        val idleStatuses = CopyOnWriteArrayList<Int>()
        val transientFailures = CopyOnWriteArrayList<Int>()
        val http = FakeHttp { _, _ ->
            when (callCount.incrementAndGet()) {
                1 -> {
                    nowMs.addAndGet(25_000L) // held >= minHeldPollMs -> idle timeout
                    HttpResponse(504, ByteArray(0))
                }

                2 -> {
                    nowMs.addAndGet(50L) // fast < minHeldPollMs -> transient failure
                    HttpResponse(504, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val eq = EventQueue(
                http = http,
                url = "https://caps.test/eq",
                maxTransientFailures = 5,
                baseBackoffMs = 5L,
                clock = { nowMs.get() },
                minHeldPollMs = 5_000L,
            )
            val exit = withTimeout(5_000L) {
                eq.run(
                    scope = scope,
                    onEvent = {},
                    onIdleTimeout = { _, status -> idleStatuses += status },
                    onTransientFailure = { count, _ -> transientFailures += count },
                )
            }
            assertEquals(EventQueueExit.GONE_404, exit)
            assertEquals(listOf(504), idleStatuses.toList())
            assertEquals(listOf(1), transientFailures.toList())
            assertEquals(1L, eq.pollLatencySnapshot().idleTimeoutCount)
            // Fast 504 transient failure + terminating HTTP 404 exit are both counted as error polls.
            assertEquals(2L, eq.pollLatencySnapshot().errorPollCount)
        } finally {
            scope.cancel()
        }
    }

    // ---- 5. CloseCircuit (Fixed 0xFFFFFFFD) encoding and delivery on logout & region handoff ----

    @Test
    fun closeCircuitWireIdAndPacketEncodingMatchTemplate() {
        assertEquals(0xFFFFFFFD.toInt(), Msg.CloseCircuit)
        val out = Messages.closeCircuit()
        assertEquals(Msg.CloseCircuit, out.id)
        assertEquals(0, out.body.size)
        assertEquals(false, out.reliable)

        val encoded = PacketCodec.encode(1, 0, out.id, out.body)
        assertArrayEquals(byteArrayOf(-1, -1, -1, -3), encoded.copyOfRange(6, 10))
        val decoded = PacketCodec.decode(encoded)
        assertEquals(Msg.CloseCircuit, decoded.messageId)
        assertEquals(0, decoded.body.size)
    }

    private class CloseCircuitRecordingSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val agentId: UUID = UUID.randomUUID()
        val sessionId: UUID = UUID.randomUUID()
        val receivedMessageIds = CopyOnWriteArrayList<Int>()
        val messageSignal = TestSignal()

        @Volatile private var running = true

        @Volatile private var client: SocketAddress? = null
        private var seq = 0

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                client = pkt.socketAddress
                val decoded = try {
                    PacketCodec.decode(pkt.data.copyOf(pkt.length))
                } catch (_: Exception) {
                    continue
                }
                receivedMessageIds += decoded.messageId
                messageSignal.signal()
                when (decoded.messageId) {
                    Msg.CompleteAgentMovement -> send(
                        Outgoing(
                            Msg.AgentMovementComplete,
                            WireWriter()
                                .uuid(agentId).uuid(sessionId)
                                .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                .u64((1000L * 256L shl 32) or (1000L * 256L))
                                .u32(0).u16(0)
                                .toByteArray(),
                            true,
                        ),
                        zero = true,
                    )

                    Msg.LogoutRequest -> send(
                        Outgoing(
                            Msg.LogoutReply,
                            WireWriter().uuid(agentId).uuid(sessionId).u8(1).uuid(UUID(0, 0)).toByteArray(),
                            true,
                        ),
                    )
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun send(out: Outgoing, zero: Boolean = false) {
            val dest = client ?: return
            val flags = (if (out.reliable) PacketFlags.RELIABLE else 0) or (if (zero) PacketFlags.ZEROCODE else 0)
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(++seq, flags, out.id, out.body)
            } else {
                PacketCodec.encode(++seq, flags, out.id, out.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, dest))
        }

        fun loginResult(): LoginResult = LoginResult(
            agentId = agentId.toString(),
            sessionId = sessionId.toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 424242,
            simIp = "127.0.0.1",
            simPort = socket.localPort,
            seedCapability = "",
            regionX = 1000 * 256,
            regionY = 1000 * 256,
            firstName = "Test",
            lastName = "Resident",
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    @Test
    fun viewerSessionSendsCloseCircuitOnLogoutAndRegionHandoff() = runBlocking {
        CloseCircuitRecordingSim().use { sim1 ->
            CloseCircuitRecordingSim().use { sim2 ->
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                try {
                    val session = createTestViewerSession(
                        UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
                        scope,
                    )
                    session.connect(sim1.loginResult())

                    // Completed region handoff from sim1 -> sim2 must send CloseCircuit to sim1.
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "",
                        startCapabilities = false,
                    )
                    sim1.messageSignal.awaitCondition(timeoutMs = 2_000L, what = "CloseCircuit to sim1") {
                        Msg.CloseCircuit in sim1.receivedMessageIds
                    }
                    assertTrue("Departed simulator must receive CloseCircuit", Msg.CloseCircuit in sim1.receivedMessageIds)

                    // Logout must send CloseCircuit to active simulator sim2.
                    session.logout()
                    sim2.messageSignal.awaitCondition(timeoutMs = 2_000L, what = "CloseCircuit to sim2") {
                        Msg.CloseCircuit in sim2.receivedMessageIds
                    }
                    assertTrue("Active simulator must receive CloseCircuit on logout", Msg.CloseCircuit in sim2.receivedMessageIds)
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    // ---- 6. LLSD XML <real> non-finite values ----

    @Test
    fun llsdXmlParsesCaseInsensitiveNanAndInfReals() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <llsd><array>
                <real>nan</real>
                <real>NaN</real>
                <real>-NaN</real>
                <real>inf</real>
                <real>+inf</real>
                <real>INF</real>
                <real>infinity</real>
                <real>+Infinity</real>
                <real>-inf</real>
                <real>-INFINITY</real>
                <real></real>
                <real>3.25</real>
            </array></llsd>
        """.trimIndent()

        val values = Llsd.parseXml(xml).asLlsdList()!!
        assertEquals(12, values.size)
        assertTrue((values[0] as Double).isNaN())
        assertTrue((values[1] as Double).isNaN())
        assertTrue((values[2] as Double).isNaN())
        assertEquals(Double.POSITIVE_INFINITY, values[3] as Double, 0.0)
        assertEquals(Double.POSITIVE_INFINITY, values[4] as Double, 0.0)
        assertEquals(Double.POSITIVE_INFINITY, values[5] as Double, 0.0)
        assertEquals(Double.POSITIVE_INFINITY, values[6] as Double, 0.0)
        assertEquals(Double.POSITIVE_INFINITY, values[7] as Double, 0.0)
        assertEquals(Double.NEGATIVE_INFINITY, values[8] as Double, 0.0)
        assertEquals(Double.NEGATIVE_INFINITY, values[9] as Double, 0.0)
        assertEquals(0.0, values[10] as Double, 0.0)
        assertEquals(3.25, values[11] as Double, 0.0)
    }

    // ---- 7. LLSD Binary LlsdDate encoding & LLSD Notation sentinel / arrays / literals ----

    @Test
    fun llsdBinaryEncodesAndRoundTripsLlsdDate() {
        val isoDate = LlsdDate("2026-01-01T00:00:00.500Z")
        val encoded = LlsdBinary.encode(mapOf("created" to isoDate, "empty" to LlsdDate("")))
        val decoded = LlsdBinary.parse(encoded).value.asLlsdMap()!!

        val decodedCreated = decoded["created"] as LlsdDate
        assertEquals(1767225600.5, decodedCreated.iso.toDouble(), 1e-6)
        assertEquals(0.0, (decoded["empty"] as LlsdDate).iso.toDouble(), 0.0)

        // Round-tripping the numeric epoch-seconds LlsdDate produced by LlsdBinary.parse preserves the timestamp.
        val reEncoded = LlsdBinary.encode(decodedCreated)
        val reDecoded = LlsdBinary.parse(reEncoded).value as LlsdDate
        assertEquals(1767225600.5, reDecoded.iso.toDouble(), 1e-6)
    }

    @Test
    fun llsdNotationSupportsSentinelHeaderTopLevelArraysAndAllLiteralTypes() {
        // 1. <? llsd/notation ?> sentinel with top-level map & all new literals
        val payloadWithSentinel = """
            <? llsd/notation ?>
            {
                s(3)"raw": s(11)"hello"world",
                'when': d"2026-12-23T16:00:00Z",
                'link': l"https://example.org/resource?a=1",
                'b64': b64"SGVsbG8=",
                'b16': b16"4865 6c6c 6f",
                'rawbin': b(3)"abc"
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val map = LlsdBinary.parse(payloadWithSentinel).value.asLlsdMap()!!
        assertEquals("hello\"world", map["raw"])
        assertEquals(LlsdDate("2026-12-23T16:00:00Z"), map["when"])
        assertEquals("https://example.org/resource?a=1", map["link"])
        assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), map["b64"] as ByteArray)
        assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), map["b16"] as ByteArray)
        assertArrayEquals("abc".toByteArray(Charsets.UTF_8), map["rawbin"] as ByteArray)

        // 2. Headerless top-level notation array [...]
        val topArrayBytes = """[i42, s(4)"test", d"2026-01-01T00:00:00Z", l"http://example.org/", b16"deadbeef"]"""
            .toByteArray(Charsets.UTF_8)
        val arr = LlsdBinary.parse(topArrayBytes).value.asLlsdList()!!
        assertEquals(5, arr.size)
        assertEquals(42, arr[0])
        assertEquals("test", arr[1])
        assertEquals(LlsdDate("2026-01-01T00:00:00Z"), arr[2])
        assertEquals("http://example.org/", arr[3])
        assertArrayEquals(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()), arr[4] as ByteArray)

        // 3. Binary top-level array still routes to binary decoder (not misdetected as notation)
        val binaryArray = LlsdBinary.encode(listOf(1, "two", true))
        val decodedBinaryArray = LlsdBinary.parse(binaryArray).value.asLlsdList()!!
        assertEquals(listOf(1, "two", true), decodedBinaryArray)
    }
}
