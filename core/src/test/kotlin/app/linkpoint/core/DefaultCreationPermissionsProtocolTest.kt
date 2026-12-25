package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class DefaultCreationPermissionsProtocolTest {

    private class CapturingUdpSim : Closeable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 50 }
        val packets = CopyOnWriteArrayList<Pair<Int, ByteArray>>()
        private val packetLock = ReentrantLock()
        private val packetArrived = packetLock.newCondition()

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
                packetLock.withLock {
                    val _ = packets.add(p.messageId to p.body)
                    packetArrived.signalAll()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val port: Int get() = socket.localPort

        fun awaitPacket(messageId: Int, minCount: Int = 1, timeoutMs: Long = 2_000L): List<ByteArray> =
            packetLock.withLock {
                var remainingNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
                var matches = packets.filter { it.first == messageId }.map { it.second }
                while (matches.size < minCount && remainingNanos > 0L) {
                    remainingNanos = packetArrived.awaitNanos(remainingNanos)
                    matches = packets.filter { it.first == messageId }.map { it.second }
                }
                matches
            }

        override fun close() {
            running = false
            socket.close()
            thread.join(500)
        }
    }

    private fun attachConnectedCircuit(
        session: ViewerSession,
        scope: CoroutineScope,
        simPort: Int,
        agentId: UUID = UUID.randomUUID(),
        sessionId: UUID = UUID.randomUUID(),
        capabilities: Map<String, String> = emptyMap(),
    ): Circuit {
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", simPort),
            resendIntervalMs = 60_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        session.circuit = circuit
        session.agentIdBacking = agentId
        session.sessionIdBacking = sessionId
        session._state.value = ConnectionState.CONNECTED
        session._capabilities.value = capabilities
        session._agentPosition.value = Vec3(128f, 128f, 30f)
        return circuit
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedSceneObject(scene: SceneStore, obj: SimObject) {
        val field = SceneStore::class.java.getDeclaredField("objects")
        field.isAccessible = true
        val map = field.get(scene) as MutableMap<Long, SimObject>
        map[obj.localId] = obj
    }

    private open class StubHttp : Http {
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

    @Test
    fun newFileAgentInventorySerializesCategoryDefaultsAndHonorsExplicitOverride() = runBlocking {
        val postedBodies = CopyOnWriteArrayList<Map<String, Any?>>()
        val fakeHttp = object : StubHttp() {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val parsed = Llsd.parseXml(body).asLlsdMap()
                if (parsed != null) {
                    val _ = postedBodies.add(parsed)
                }
                val resp = Llsd.toXml(
                    mapOf(
                        "state" to "upload",
                        "uploader" to "https://sim.example.test/upload/1",
                        "upload_price" to 10,
                    ),
                )
                return HttpResponse(200, resp.toByteArray())
            }
        }

        val customPerms = DefaultCreationPermissions(
            uploads = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = true,
                allowEveryoneCopy = true,
            ),
            notecards = CategoryDefaultPermissions(
                nextOwnerModify = true,
                nextOwnerCopy = false,
                nextOwnerTransfer = true,
                shareWithGroup = false,
                allowEveryoneCopy = false,
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sim = CapturingUdpSim()
        val session = ViewerSession(
            http = fakeHttp,
            scope = scope,
            defaultCreationPermissions = { customPerms },
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val circuit = attachConnectedCircuit(
            session = session,
            scope = scope,
            simPort = sim.port,
            capabilities = mapOf("NewFileAgentInventory" to "https://sim.example.test/cap/newfile"),
        )
        try {
            // 1. Texture upload quote uses Uploads category defaults.
            val texQuote = session.requestTextureUploadQuote(name = "BrickAlbedo")
            assertEquals(customPerms.uploads.nextOwnerMask.toInt(), texQuote.nextOwnerMask)
            val texReq = postedBodies[0]
            assertEquals(customPerms.uploads.nextOwnerMask.toInt(), (texReq["next_owner_mask"] as Number).toInt())
            assertEquals(customPerms.uploads.groupMask.toInt(), (texReq["group_mask"] as Number).toInt())
            assertEquals(customPerms.uploads.everyoneMask.toInt(), (texReq["everyone_mask"] as Number).toInt())

            // 2. Explicit nextOwnerMask override is honored while sharing masks still follow defaults.
            val explicitMask = (ObjectPermissionsLogic.PERM_MOVE or ObjectPermissionsLogic.PERM_TRANSFER).toInt()
            val overrideQuote = session.requestTextureUploadQuote(name = "OverrideTex", nextOwnerMask = explicitMask)
            assertEquals(explicitMask, overrideQuote.nextOwnerMask)
            val overrideReq = postedBodies[1]
            assertEquals(explicitMask, (overrideReq["next_owner_mask"] as Number).toInt())
            assertEquals(customPerms.uploads.groupMask.toInt(), (overrideReq["group_mask"] as Number).toInt())
            assertEquals(customPerms.uploads.everyoneMask.toInt(), (overrideReq["everyone_mask"] as Number).toInt())

            // 3. Notecard upload quote uses Notecards category defaults.
            val noteQuote = session.requestNotecardUploadQuote(name = "Readme")
            assertEquals(customPerms.notecards.nextOwnerMask.toInt(), noteQuote.nextOwnerMask)
            val noteReq = postedBodies[2]
            assertEquals(customPerms.notecards.nextOwnerMask.toInt(), (noteReq["next_owner_mask"] as Number).toInt())
            assertEquals(0, (noteReq["group_mask"] as Number).toInt())
            assertEquals(0, (noteReq["everyone_mask"] as Number).toInt())
        } finally {
            circuit.close()
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun createInventoryItemAndRezScriptSendCategoryDefaultMasks() = runBlocking {
        val customPerms = DefaultCreationPermissions(
            scripts = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = true,
                allowEveryoneCopy = false,
            ),
            notecards = CategoryDefaultPermissions(
                nextOwnerModify = true,
                nextOwnerCopy = false,
                nextOwnerTransfer = true,
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sim = CapturingUdpSim()
        val session = ViewerSession(
            http = StubHttp(),
            scope = scope,
            defaultCreationPermissions = { customPerms },
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        session.udpInventoryCreateTimeoutMs = 40L
        session.udpInventoryFallbackPollAttempts = 0
        val circuit = attachConnectedCircuit(session = session, scope = scope, simPort = sim.port)
        try {
            val folderId = UUID.randomUUID()

            // CreateInventoryItem for Script (assetType = 10)
            val _ = session.createInventoryItemViaUdp(
                circuit = circuit,
                folderId = folderId,
                assetType = 10,
                invType = 10,
                name = "TestScript",
                description = "",
                recordSyntheticItemId = false,
                rejectNullItemId = false,
            )

            // CreateInventoryItem for Notecard (assetType = 7)
            val _ = session.createInventoryItemViaUdp(
                circuit = circuit,
                folderId = folderId,
                assetType = 7,
                invType = 7,
                name = "TestNote",
                description = "",
                recordSyntheticItemId = false,
                rejectNullItemId = false,
            )

            val createPackets = sim.awaitPacket(Msg.CreateInventoryItem, minCount = 2)
            assertEquals(2, createPackets.size)

            fun readCreateItemNextOwnerMask(body: ByteArray): Long {
                val r = WireReader(body)
                val _ = r.uuid() // AgentID
                val _ = r.uuid() // SessionID
                val _ = r.u32() // CallbackID
                val _ = r.uuid() // FolderID
                val _ = r.uuid() // TransactionID
                return r.u32() // NextOwnerMask
            }

            assertEquals(customPerms.scripts.nextOwnerMask, readCreateItemNextOwnerMask(createPackets[0]))
            assertEquals(customPerms.notecards.nextOwnerMask, readCreateItemNextOwnerMask(createPackets[1]))

            // RezScript inside prim
            session.createTaskScript(localId = 42L, name = "TaskScript", enabled = true)
            val rezPackets = sim.awaitPacket(Msg.RezScript, minCount = 1)
            assertEquals(1, rezPackets.size)
            val r = WireReader(rezPackets[0])
            val _ = r.uuid() // AgentID
            val _ = r.uuid() // SessionID
            val _ = r.uuid() // GroupID
            val _ = r.u32() // LocalID
            val _ = r.bool() // Enabled
            val _ = r.uuid() // ItemID
            val _ = r.uuid() // FolderID
            val _ = r.uuid() // CreatorID
            val _ = r.uuid() // OwnerID
            val _ = r.uuid() // GroupID (inv)
            val _ = r.u32() // BaseMask
            val _ = r.u32() // OwnerMask
            val groupMask = r.u32()
            val everyoneMask = r.u32()
            val nextOwnerMask = r.u32()

            assertEquals(customPerms.scripts.groupMask, groupMask)
            assertEquals(customPerms.scripts.everyoneMask, everyoneMask)
            assertEquals(customPerms.scripts.nextOwnerMask, nextOwnerMask)
        } finally {
            circuit.close()
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun postRezObjectPermissionsDispatchesOnArrivalAndExpiresCleanlyOnTimeout() {
        val clockMs = AtomicLong(1_000L)
        val objectsPerms = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = true,
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sim = CapturingUdpSim()
        val session = ViewerSession(
            http = StubHttp(),
            scope = scope,
            monotonicClock = { clockMs.get() },
            defaultCreationPermissions = { DefaultCreationPermissions(objects = objectsPerms) },
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val circuit = attachConnectedCircuit(session = session, scope = scope, simPort = sim.port)
        try {
            // 1. Rez a box and simulate simulator announcing the newly created root prim.
            val rezTarget = session.rezPrim(PrimPreset.BOX, SimObject.FLAGS_CREATE_SELECTED)
            assertNotNull(rezTarget)

            val newPrim = SimObject(
                localId = 777L,
                fullId = UUID.randomUUID(),
                parentId = 0L,
                pcode = PCode.PRIM,
                position = rezTarget!!,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                params = PrimParams(
                    pathCurve = PrimPreset.BOX.pathCurve,
                    profileCurve = PrimPreset.BOX.profileCurve,
                ),
            )
            seedSceneObject(session.scene, newPrim)
            session.onSceneObjectsUpdatedForPostRezPermissions()

            val permPackets = sim.awaitPacket(Msg.ObjectPermissions, minCount = 4)
            assertEquals(4, permPackets.size)

            data class DecodedPerm(val localId: Long, val field: Int, val set: Boolean, val mask: Long)
            val decoded = permPackets.map { body ->
                val r = WireReader(body)
                val _ = r.uuid() // AgentID
                val _ = r.uuid() // SessionID
                val _ = r.bool() // Override
                val count = r.u8()
                assertEquals(1, count)
                DecodedPerm(
                    localId = r.u32(),
                    field = r.u8(),
                    set = r.u8() != 0,
                    mask = r.u32(),
                )
            }
            assertTrue(decoded.all { it.localId == 777L })
            assertTrue(
                decoded.any {
                    it.field == ObjectPermissionsLogic.FIELD_NEXT_OWNER &&
                        it.set &&
                        it.mask == ObjectPermissionsLogic.PERM_COPY
                },
            )
            assertTrue(
                decoded.any {
                    it.field == ObjectPermissionsLogic.FIELD_NEXT_OWNER &&
                        !it.set &&
                        it.mask == (ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_TRANSFER)
                },
            )
            assertTrue(
                decoded.any {
                    it.field == ObjectPermissionsLogic.FIELD_GROUP &&
                        it.set &&
                        it.mask == ObjectPermissionsLogic.GROUP_SHARE_MASK
                },
            )
            assertTrue(
                decoded.any {
                    it.field == ObjectPermissionsLogic.FIELD_EVERYONE &&
                        it.set &&
                        it.mask == ObjectPermissionsLogic.PERM_COPY
                },
            )

            // 2. Rez another prim, advance clock past timeout, then announce an unrelated prim.
            sim.packets.clear()
            val secondTarget = session.rezPrim(PrimPreset.SPHERE, SimObject.FLAGS_CREATE_SELECTED)
            assertNotNull(secondTarget)
            clockMs.addAndGet(ViewerSessionBuildStudioHandler.POST_REZ_PERMISSIONS_TIMEOUT_MS + 1_000L)

            val unrelatedPrim = SimObject(
                localId = 888L,
                fullId = UUID.randomUUID(),
                parentId = 0L,
                pcode = PCode.PRIM,
                position = secondTarget!!,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                params = PrimParams(
                    pathCurve = PrimPreset.SPHERE.pathCurve,
                    profileCurve = PrimPreset.SPHERE.profileCurve,
                ),
            )
            seedSceneObject(session.scene, unrelatedPrim)
            session.onSceneObjectsUpdatedForPostRezPermissions()
            // Fence the synchronous handler's enqueued sends with a distinct loopback datagram.
            // Circuit's FIFO send queue and this sim's single receiver place any permission
            // datagrams from the expired match before the marker, rather than relying on a delay.
            val markerId = 0x7A
            circuit.send(Messages.completePingCheck(markerId))
            val markers = sim.awaitPacket(Msg.CompletePingCheck)
            assertEquals(1, markers.size)
            assertTrue(markers.single().contentEquals(byteArrayOf(markerId.toByte())))
            assertTrue(sim.packets.none { it.first == Msg.ObjectPermissions })
        } finally {
            circuit.close()
            sim.close()
            scope.cancel()
        }
    }
}
