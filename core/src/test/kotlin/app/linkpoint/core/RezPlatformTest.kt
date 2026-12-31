package app.linkpoint.core

import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class RezPlatformTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class DecodedObjectAdd(
        val pathCurve: Int,
        val profileCurve: Int,
        val bypassRaycast: Boolean,
        val rayStart: Vec3,
        val rayEnd: Vec3,
        val scale: Vec3,
    )

    private class CapturingUdpSim : Closeable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 50 }
        val packets = CopyOnWriteArrayList<Pair<Int, ByteArray>>()
        private val queue = LinkedBlockingQueue<Pair<Int, ByteArray>>()

        @Volatile
        private var running = true

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                val p = PacketCodec.decode(buf, dp.length)
                val _ = packets.add(p.messageId to p.body)
                val _ = queue.offer(p.messageId to p.body)
            }
        }.apply {
            isDaemon = true
            start()
        }

        val port: Int get() = socket.localPort

        fun awaitPacket(messageId: Int, timeoutMs: Long = 2_000L): ByteArray {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
                val next = queue.poll(remaining, TimeUnit.MILLISECONDS) ?: break
                if (next.first == messageId) return next.second
            }
            fail("Timed out waiting for UDP packet $messageId")
            error("unreachable")
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(500)
        }
    }

    private class StubHttp : Http {
        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun decodeObjectAdd(body: ByteArray): DecodedObjectAdd {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val _ = r.uuid() // GroupID
        val _ = r.u8() // PCode
        val _ = r.u8() // Material
        val _ = r.u32() // AddFlags
        val pathCurve = r.u8()
        val profileCurve = r.u8()
        val _ = r.u16() // PathBegin
        val _ = r.u16() // PathEnd
        val _ = r.u8() // PathScaleX
        val _ = r.u8() // PathScaleY
        val _ = r.u8() // PathShearX
        val _ = r.u8() // PathShearY
        val _ = r.u8() // PathTwist
        val _ = r.u8() // PathTwistBegin
        val _ = r.u8() // PathRadiusOffset
        val _ = r.u8() // PathTaperX
        val _ = r.u8() // PathTaperY
        val _ = r.u8() // PathRevolutions
        val _ = r.u8() // PathSkew
        val _ = r.u16() // ProfileBegin
        val _ = r.u16() // ProfileEnd
        val _ = r.u16() // ProfileHollow
        val bypassRaycast = r.u8() != 0
        val rayStart = r.vec3().let { Vec3(it[0], it[1], it[2]) }
        val rayEnd = r.vec3().let { Vec3(it[0], it[1], it[2]) }
        val _ = r.uuid() // RayTargetID
        val _ = r.u8() // RayEndIsIntersection
        val scale = r.vec3().let { Vec3(it[0], it[1], it[2]) }
        return DecodedObjectAdd(
            pathCurve = pathCurve,
            profileCurve = profileCurve,
            bypassRaycast = bypassRaycast,
            rayStart = rayStart,
            rayEnd = rayEnd,
            scale = scale,
        )
    }

    private fun attachConnectedSession(
        simPort: Int,
        agentPos: Vec3 = Vec3(128f, 128f, 3000f),
        defaultPermissions: DefaultCreationPermissions = DefaultCreationPermissions(),
    ): Pair<ViewerSession, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val session = ViewerSession(
            scope = scope,
            http = StubHttp(),
            defaultCreationPermissions = { defaultPermissions },
        )
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", simPort),
            resendIntervalMs = 60_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        session.circuit = circuit
        session.agentIdBacking = UUID.randomUUID()
        session.sessionIdBacking = UUID.randomUUID()
        session._state.value = ConnectionState.CONNECTED
        session._agentPosition.value = agentPos
        return session to scope
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedSceneObject(scene: SceneStore, obj: SimObject) {
        val field = SceneStore::class.java.getDeclaredField("objects")
        field.isAccessible = true
        val map = field.get(scene) as MutableMap<Long, SimObject>
        map[obj.localId] = obj
    }

    @Test
    fun rezPlatformSendsScaledBoxBeneathAvatarFeet() {
        CapturingUdpSim().use { sim ->
            val (session, scope) = attachConnectedSession(sim.port, agentPos = Vec3(100f, 150f, 3000f))
            try {
                val target = session.rezPlatform(12f)
                assertNotNull(target)
                val expectedZ = 3000f - (VisualParams.DEFAULT_AVATAR_SIZE.z * 0.5f) - (REZ_PLATFORM_THICKNESS_METERS * 0.5f)
                assertEquals(100f, target!!.x, 0.001f)
                assertEquals(150f, target.y, 0.001f)
                assertEquals(expectedZ, target.z, 0.001f)

                val decoded = decodeObjectAdd(sim.awaitPacket(Msg.ObjectAdd))
                assertEquals(PrimPreset.BOX.pathCurve, decoded.pathCurve)
                assertEquals(PrimPreset.BOX.profileCurve, decoded.profileCurve)
                assertTrue(decoded.bypassRaycast)
                assertEquals(12f, decoded.scale.x, 0.001f)
                assertEquals(12f, decoded.scale.y, 0.001f)
                assertEquals(0.5f, decoded.scale.z, 0.001f)
                assertEquals(100f, decoded.rayEnd.x, 0.001f)
                assertEquals(150f, decoded.rayEnd.y, 0.001f)
                assertEquals(expectedZ, decoded.rayEnd.z, 0.001f)
            } finally {
                session.circuit?.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun rezPlatformClampsWidthAndRegionBounds() {
        CapturingUdpSim().use { sim ->
            val (session, scope) = attachConnectedSession(sim.port, agentPos = Vec3(-10f, 300f, 0.1f))
            try {
                val targetSmall = session.rezPlatform(0.001f)
                assertNotNull(targetSmall)
                assertEquals(0f, targetSmall!!.x, 0.001f)
                assertEquals(256f, targetSmall.y, 0.001f)
                assertEquals(0f, targetSmall.z, 0.001f)

                val decodedSmall = decodeObjectAdd(sim.awaitPacket(Msg.ObjectAdd))
                assertEquals(0.01f, decodedSmall.scale.x, 0.0001f)
                assertEquals(0.01f, decodedSmall.scale.y, 0.0001f)
                assertEquals(0.5f, decodedSmall.scale.z, 0.0001f)

                session._agentPosition.value = Vec3(50f, 60f, 5000f)
                val targetLarge = session.rezPlatform(200f)
                assertNotNull(targetLarge)
                assertEquals(4096f, targetLarge!!.z, 0.001f)

                val decodedLarge = decodeObjectAdd(sim.awaitPacket(Msg.ObjectAdd))
                assertEquals(64f, decodedLarge.scale.x, 0.0001f)
                assertEquals(64f, decodedLarge.scale.y, 0.0001f)
                assertEquals(0.5f, decodedLarge.scale.z, 0.0001f)
            } finally {
                session.circuit?.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun rezPlatformBlockedByRlvaEmitsNoticeAndSendsNoPacket() {
        CapturingUdpSim().use { sim ->
            val (session, scope) = attachConnectedSession(sim.port)
            try {
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@rez=n")
                val notices = CopyOnWriteArrayList<ViewerNotice>()
                val collectJob = scope.launch(Dispatchers.Unconfined) {
                    session.notices.collect { notice ->
                        val _ = notices.add(notice)
                    }
                }
                try {
                    val result = session.rezPlatform(10f)
                    assertNull(result)
                    assertTrue(
                        notices.any {
                            it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaRezRestricted
                        },
                    )
                    assertTrue(sim.packets.none { it.first == Msg.ObjectAdd })
                } finally {
                    collectJob.cancel()
                }
            } finally {
                session.circuit?.close()
                scope.cancel()
            }
        }
    }

    @Test(expected = IllegalStateException::class)
    fun rezPlatformThrowsWhenDisconnected() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val session = ViewerSession(scope = scope, http = StubHttp())
        try {
            val _ = session.rezPlatform(10f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rezPlatformAppliesDefaultCreationPermissionsOnObjectArrival() {
        CapturingUdpSim().use { sim ->
            val customDefaults = DefaultCreationPermissions(
                objects = CategoryDefaultPermissions(
                    nextOwnerModify = true,
                    nextOwnerCopy = true,
                    nextOwnerTransfer = false,
                    shareWithGroup = true,
                    allowEveryoneCopy = false,
                ),
            )
            val (session, scope) = attachConnectedSession(
                simPort = sim.port,
                agentPos = Vec3(128f, 128f, 500f),
                defaultPermissions = customDefaults,
            )
            try {
                val target = session.rezPlatform(8f)
                assertNotNull(target)
                val _ = sim.awaitPacket(Msg.ObjectAdd)

                // Simulate simulator announcing the newly rezzed platform root prim.
                val newObj = SimObject(
                    localId = 4242L,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = target!!,
                    scale = Vec3(8f, 8f, 0.5f),
                    params = PrimParams(
                        pathCurve = PrimPreset.BOX.pathCurve,
                        profileCurve = PrimPreset.BOX.profileCurve,
                    ),
                    updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                )
                seedSceneObject(session.scene, newObj)
                session.onSceneObjectsUpdated()

                val permPacket = sim.awaitPacket(Msg.ObjectPermissions)
                assertNotNull(permPacket)
            } finally {
                session.circuit?.close()
                scope.cancel()
            }
        }
    }
}
