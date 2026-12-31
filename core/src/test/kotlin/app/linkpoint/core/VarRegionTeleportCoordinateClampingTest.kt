package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class VarRegionTeleportCoordinateClampingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class DecodedTeleportRequest(
        val regionHandle: Long,
        val x: Float,
        val y: Float,
        val z: Float,
    )

    private class VarRegionTeleportFakeSim(
        val regionName: String = "VarHome",
        val gridX: Int = 1000,
        val gridY: Int = 1000,
        val agent: UUID = UUID.randomUUID(),
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val regionX: Int = gridX * 256
        val regionY: Int = gridY * 256
        val regionHandle: Long = MapTiles.regionHandle(gridX, gridY)
        val teleportRequests = CopyOnWriteArrayList<DecodedTeleportRequest>()
        val knownRegions = CopyOnWriteArrayList<Triple<String, Int, Int>>()
        val agentSitCount = AtomicInteger(0)
        val mapNameRequestCount = AtomicInteger(0)
        val activitySignal = TestSignal()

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
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.RegionHandshake,
                                WireWriter()
                                    .u32(0) // regionFlags
                                    .u8(13) // simAccess
                                    .str1(regionName)
                                    .uuid(UUID.randomUUID()) // simOwner
                                    .bool(false) // isEstateManager
                                    .f32(20f) // waterHeight
                                    .f32(1f) // billableFactor
                                    .uuid(UUID.randomUUID()) // cacheId
                                    .uuid(UUID(0, 0)).uuid(UUID(0, 0)).uuid(UUID(0, 0)).uuid(UUID(0, 0))
                                    .f32(0f).f32(0f).f32(0f).f32(0f)
                                    .f32(0f).f32(0f).f32(0f).f32(0f)
                                    .uuid(UUID.randomUUID()) // regionId
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64(regionHandle)
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.AgentRequestSit -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val targetId = r.uuid()
                        send(
                            Outgoing(
                                Msg.AvatarSitResponse,
                                WireWriter()
                                    .uuid(targetId)
                                    .bool(false)
                                    .vec3(0f, 0f, 0.5f)
                                    .quat(0f, 0f, 0f)
                                    .vec3(0f, 0f, 0f)
                                    .vec3(0f, 0f, 0f)
                                    .bool(false)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.AgentSit -> {
                        val _ = agentSitCount.incrementAndGet()
                        activitySignal.signal()
                    }

                    Msg.MapNameRequest -> {
                        val _ = mapNameRequestCount.incrementAndGet()
                        val r = WireReader(p.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val _ = r.u32()
                        val _ = r.u32()
                        val _ = r.u8()
                        val wanted = r.str1()
                        val hits = knownRegions.filter { it.first.equals(wanted, ignoreCase = true) }
                        val w = WireWriter().uuid(agent).u32(0).u8(hits.size)
                        hits.forEach {
                            w.u16(it.second).u16(it.third).str1(it.first).u8(13).u32(0).u8(20).u8(0).uuid(UUID(0, 0))
                        }
                        send(Outgoing(Msg.MapBlockReply, w.toByteArray(), true))
                    }

                    Msg.TeleportLocationRequest -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val handle = r.u64()
                        val pos = r.vec3()
                        teleportRequests += DecodedTeleportRequest(handle, pos[0], pos[1], pos[2])
                        if (handle == regionHandle) {
                            send(
                                Outgoing(
                                    Msg.TeleportLocal,
                                    WireWriter()
                                        .uuid(agent)
                                        .u32(0)
                                        .vec3(pos[0], pos[1], pos[2])
                                        .vec3(1f, 0f, 0f)
                                        .u32(0)
                                        .toByteArray(),
                                    true,
                                ),
                            )
                        } else {
                            send(
                                Outgoing(
                                    Msg.TeleportFailed,
                                    WireWriter()
                                        .uuid(agent)
                                        .str1("Test ack")
                                        .u8(0)
                                        .toByteArray(),
                                    true,
                                ),
                            )
                        }
                        activitySignal.signal()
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

        fun sendOwnerSay(sourceId: UUID, fromName: String, message: String) {
            val body = WireWriter()
                .str1(fromName)
                .uuid(sourceId)
                .uuid(agent)
                .u8(2) // CHAT_SOURCE_OBJECT
                .u8(8) // CHAT_TYPE_OWNER
                .u8(1) // audible fully
                .vec3(128f, 128f, 25f)
                .str2(message)
                .toByteArray()
            send(Outgoing(Msg.ChatFromSimulator, body, true))
        }

        private fun send(m: Outgoing, zero: Boolean = false) {
            val c = client ?: return
            val s = ++seq
            val flags = if (m.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) PacketCodec.encodeZeroCoded(s, flags, m.id, m.body) else PacketCodec.encode(s, flags, m.id, m.body)
            socket.send(DatagramPacket(bytes, bytes.size, c))
        }

        override fun close() {
            running = false
            socket.close()
        }
    }

    private fun noopHttp(): Http = object : Http {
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

    private fun buildLogin(
        sim: VarRegionTeleportFakeSim,
        regionSizeX: Float = RegionInfo.DEFAULT_REGION_SIZE_METERS,
        regionSizeY: Float = RegionInfo.DEFAULT_REGION_SIZE_METERS,
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "VarTp",
        lastName = "Tester",
        regionX = sim.regionX,
        regionY = sim.regionY,
        message = "",
        buddies = emptyList(),
        inventoryRootId = UUID.randomUUID().toString(),
        mfaHash = null,
        regionSizeX = regionSizeX,
        regionSizeY = regionSizeY,
        raw = emptyMap(),
    )

    private suspend fun connectVarRegionSession(
        sim: VarRegionTeleportFakeSim,
        regionSizeX: Float,
        regionSizeY: Float,
    ): Pair<ViewerSession, kotlinx.coroutines.CoroutineScope> {
        val scope = liveIoTestScope()
        val session = createTestViewerSession(
            http = noopHttp(),
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            settleDelay = {},
        )
        session.connect(buildLogin(sim, regionSizeX = regionSizeX, regionSizeY = regionSizeY))
        assertEquals(ConnectionState.CONNECTED, session.state.value)
        val _ = session.region.awaitStateValue(what = "region handle and name") { reg ->
            reg?.takeIf { it.handle == sim.regionHandle && !it.name.isNullOrBlank() }
        }
        return session to scope
    }

    private suspend fun awaitTeleportCount(sim: VarRegionTeleportFakeSim, count: Int) {
        sim.activitySignal.awaitCondition(what = "receive $count TeleportLocationRequest packet(s)") {
            sim.teleportRequests.size >= count
        }
    }

    @Test
    fun teleportLocalPreservesVarRegionCoordinatesAndClampsToActiveBounds() = runBlocking {
        VarRegionTeleportFakeSim().use { sim ->
            val (session, scope) = connectVarRegionSession(sim, regionSizeX = 512f, regionSizeY = 1024f)
            try {
                // Double-tap local teleport beyond 256m preserves exact coordinates inside VarRegion.
                assertTrue(session.teleportLocal(400f, 600f, 25f))
                awaitTeleportCount(sim, 1)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 400f, 600f, 25f), sim.teleportRequests[0])

                // Oversized / negative values clamp to rectangular activeRegionBounds() and 0f..4096f for Z.
                assertTrue(session.teleportLocal(750f, 1500f, 5000f))
                awaitTeleportCount(sim, 2)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 512f, 1024f, 4096f), sim.teleportRequests[1])

                assertTrue(session.teleportLocal(-20f, -5f, -12f))
                awaitTeleportCount(sim, 3)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 0f, 0f, 0f), sim.teleportRequests[2])

                // Non-finite inputs are rejected before sending any packet.
                assertFalse(session.teleportLocal(Float.NaN, 128f, 25f))
                assertFalse(session.teleportLocal(128f, Float.POSITIVE_INFINITY, 25f))
                assertFalse(session.teleportLocal(128f, 128f, Float.NEGATIVE_INFINITY))
                assertEquals(3, sim.teleportRequests.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun teleportLocalClampsTo256mOnStandardRegion() = runBlocking {
        VarRegionTeleportFakeSim().use { sim ->
            val (session, scope) = connectVarRegionSession(
                sim,
                regionSizeX = RegionInfo.DEFAULT_REGION_SIZE_METERS,
                regionSizeY = RegionInfo.DEFAULT_REGION_SIZE_METERS,
            )
            try {
                assertTrue(session.teleportLocal(400f, 600f, 25f))
                awaitTeleportCount(sim, 1)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 256f, 256f, 25f), sim.teleportRequests[0])
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun teleportByRegionHandleClampsSameRegionToActiveBoundsAndRemoteToMaxRegionSize() = runBlocking {
        VarRegionTeleportFakeSim().use { sim ->
            val (session, scope) = connectVarRegionSession(sim, regionSizeX = 512f, regionSizeY = 512f)
            try {
                // Same-region VarRegion teleport preserves coordinates up to 512m and clamps above 512m.
                assertTrue(session.teleportByRegionHandle(sim.regionHandle, 420f, 480f, 35f))
                awaitTeleportCount(sim, 1)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 420f, 480f, 35f), sim.teleportRequests[0])

                assertTrue(session.teleportByRegionHandle(sim.regionHandle, 900f, 900f, 4500f))
                awaitTeleportCount(sim, 2)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 512f, 512f, 4096f), sim.teleportRequests[1])

                // Remote region teleport preserves coordinates up to RegionInfo.MAX_SIZE_METERS (8192m).
                val remoteHandle = MapTiles.regionHandle(1020, 1024)
                assertTrue(session.teleportByRegionHandle(remoteHandle, 3000f, 6000f, 120f, "RemoteVar"))
                awaitTeleportCount(sim, 3)
                assertEquals(DecodedTeleportRequest(remoteHandle, 3000f, 6000f, 120f), sim.teleportRequests[2])

                // Negative and oversized remote coordinates clamp safely to 0f..8192f and 0f..4096f.
                assertTrue(session.teleportByRegionHandle(remoteHandle, -25f, 12000f, 5000f, "RemoteVarClamp"))
                awaitTeleportCount(sim, 4)
                assertEquals(
                    DecodedTeleportRequest(remoteHandle, 0f, RegionInfo.MAX_SIZE_METERS, 4096f),
                    sim.teleportRequests[3],
                )

                // Non-finite inputs are rejected before sending any packet.
                assertFalse(session.teleportByRegionHandle(remoteHandle, Float.NaN, 100f, 25f))
                assertFalse(session.teleportByRegionHandle(sim.regionHandle, 100f, Float.POSITIVE_INFINITY, 25f))
                assertEquals(4, sim.teleportRequests.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun forceTeleportByRegionHandleClampsSameRegionToActiveBoundsAndRemoteToMaxRegionSize() = runBlocking {
        VarRegionTeleportFakeSim().use { sim ->
            val (session, scope) = connectVarRegionSession(sim, regionSizeX = 1024f, regionSizeY = 1024f)
            try {
                // Same-region forced teleport preserves coordinates within 1024m.
                assertTrue(session.forceTeleportByRegionHandle(sim.regionHandle, 750f, 920f, 40f))
                awaitTeleportCount(sim, 1)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 750f, 920f, 40f), sim.teleportRequests[0])

                // Same-region forced teleport clamps oversized/negative coordinates to 0f..1024f and Z to 0f..4096f.
                assertTrue(session.forceTeleportByRegionHandle(sim.regionHandle, 2000f, -5f, 4200f))
                awaitTeleportCount(sim, 2)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 1024f, 0f, 4096f), sim.teleportRequests[1])

                // Remote forced teleport preserves coordinates up to 8192m and clamps beyond 8192m.
                val remoteHandle = MapTiles.regionHandle(1030, 1040)
                assertTrue(session.forceTeleportByRegionHandle(remoteHandle, 4096f, 8192f, 50f))
                awaitTeleportCount(sim, 3)
                assertEquals(DecodedTeleportRequest(remoteHandle, 4096f, 8192f, 50f), sim.teleportRequests[2])

                assertTrue(session.forceTeleportByRegionHandle(remoteHandle, 9500f, -10f, -2f))
                awaitTeleportCount(sim, 4)
                assertEquals(
                    DecodedTeleportRequest(remoteHandle, RegionInfo.MAX_SIZE_METERS, 0f, 0f),
                    sim.teleportRequests[3],
                )

                // Non-finite inputs are rejected.
                assertFalse(session.forceTeleportByRegionHandle(sim.regionHandle, Float.NaN, 10f, 10f))
                assertFalse(session.forceTeleportByRegionHandle(remoteHandle, 10f, 10f, Float.POSITIVE_INFINITY))
                assertEquals(4, sim.teleportRequests.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun forceTeleportByNameClampsSameRegionAndRemoteVarRegionCoordinates() = runBlocking {
        VarRegionTeleportFakeSim(regionName = "VarHome", gridX = 1000, gridY = 1000).use { sim ->
            sim.knownRegions += Triple("RemoteVar", 1050, 1060)
            val remoteHandle = MapTiles.regionHandle(1050, 1060)
            val (session, scope) = connectVarRegionSession(sim, regionSizeX = 1024f, regionSizeY = 1024f)
            try {
                // Same-region name teleport preserves coordinates beyond 256m and clamps above 1024m.
                assertTrue(session.forceTeleportByName("VarHome", 640f, 880f, 45f))
                awaitTeleportCount(sim, 1)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 640f, 880f, 45f), sim.teleportRequests[0])

                assertTrue(session.forceTeleportByName("VarHome", 1500f, 1200f, 30f))
                awaitTeleportCount(sim, 2)
                assertEquals(DecodedTeleportRequest(sim.regionHandle, 1024f, 1024f, 30f), sim.teleportRequests[1])

                // Remote region name teleport preserves coordinates beyond 256m up to 8192m.
                assertTrue(session.forceTeleportByName("RemoteVar", 2048f, 4096f, 80f))
                awaitTeleportCount(sim, 3)
                assertEquals(DecodedTeleportRequest(remoteHandle, 2048f, 4096f, 80f), sim.teleportRequests[2])

                assertTrue(session.forceTeleportByName("RemoteVar", -5f, 9999f, 5000f))
                awaitTeleportCount(sim, 4)
                assertEquals(
                    DecodedTeleportRequest(remoteHandle, 0f, RegionInfo.MAX_SIZE_METERS, 4096f),
                    sim.teleportRequests[3],
                )

                // Non-finite inputs fail before issuing MapNameRequest or TeleportLocationRequest.
                val mapRequestsBefore = sim.mapNameRequestCount.get()
                assertFalse(session.forceTeleportByName("RemoteVar", Float.NaN, 500f, 25f))
                assertEquals(mapRequestsBefore, sim.mapNameRequestCount.get())
                assertEquals(4, sim.teleportRequests.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaStandTpReturnPreservesPreSitCoordinatesBeyond256mOnVarRegion() = runBlocking {
        VarRegionTeleportFakeSim().use { sim ->
            val (session, scope) = connectVarRegionSession(sim, regionSizeX = 1024f, regionSizeY = 1024f)
            try {
                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                val seatId = UUID.randomUUID()
                val preSitPos = Vec3(420f, 780f, 32f)

                session.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                        position = preSitPos,
                        rotation = Quat.IDENTITY,
                        parentId = 0L,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 900L,
                        fullId = seatId,
                        position = Vec3(600f, 900f, 35f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                session.followOwnAvatar()

                sim.sendOwnerSay(collarId, "Collar", "@standtp=n")
                val _ = session.rlvaRestrictions.awaitState(what = "@standtp=n active") {
                    session.rlva.requiresStandTeleport()
                }

                assertTrue(session.sitOn(seatId))
                sim.activitySignal.awaitCondition(what = "AgentSit sent") { sim.agentSitCount.get() == 1 }

                session.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                        position = Vec3(0f, 0f, 0.5f),
                        rotation = Quat.IDENTITY,
                        parentId = 900L,
                    ),
                )
                session.followOwnAvatar()
                assertTrue(session.isSeated.value)

                session.standUp()
                awaitTeleportCount(sim, 1)
                assertEquals(
                    DecodedTeleportRequest(sim.regionHandle, preSitPos.x, preSitPos.y, preSitPos.z),
                    sim.teleportRequests[0],
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
