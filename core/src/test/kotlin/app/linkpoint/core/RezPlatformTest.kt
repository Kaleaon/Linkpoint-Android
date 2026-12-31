package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RezPlatformTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 91,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Sky",
        lastName = "Builder",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = when {
            url.endsWith("/seed") -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private data class DecodedObjectAdd(
        val groupId: UUID,
        val pcode: Int,
        val pathCurve: Int,
        val profileCurve: Int,
        val bypassRaycast: Int,
        val rayStart: Vec3,
        val rayEnd: Vec3,
        val scaleX: Float,
        val scaleY: Float,
        val scaleZ: Float,
    )

    private fun decodeObjectAdd(body: ByteArray): DecodedObjectAdd {
        val r = WireReader(body)
        val _ = r.uuid() // agentId
        val _ = r.uuid() // sessionId
        val groupId = r.uuid()
        val pcode = r.u8()
        val _ = r.u8() // material
        val _ = r.u32() // addFlags
        val pathCurve = r.u8()
        val profileCurve = r.u8()
        val _ = r.u16() // pathBegin
        val _ = r.u16() // pathEnd
        val _ = r.u8() // pathScaleX
        val _ = r.u8() // pathScaleY
        val _ = r.u8() // pathShearX
        val _ = r.u8() // pathShearY
        val _ = r.u8() // pathTwist
        val _ = r.u8() // pathTwistBegin
        val _ = r.u8() // pathRadiusOffset
        val _ = r.u8() // pathTaperX
        val _ = r.u8() // pathTaperY
        val _ = r.u8() // pathRevolutions
        val _ = r.u8() // pathSkew
        val _ = r.u16() // profileBegin
        val _ = r.u16() // profileEnd
        val _ = r.u16() // profileHollow
        val bypassRaycast = r.u8()
        val rawStart = r.vec3()
        val rawEnd = r.vec3()
        val _ = r.uuid() // rayTargetId
        val _ = r.u8() // rayEndIsIntersection
        val scaleX = r.f32()
        val scaleY = r.f32()
        val scaleZ = r.f32()
        return DecodedObjectAdd(
            groupId = groupId,
            pcode = pcode,
            pathCurve = pathCurve,
            profileCurve = profileCurve,
            bypassRaycast = bypassRaycast,
            rayStart = Vec3(rawStart[0], rawStart[1], rawStart[2]),
            rayEnd = Vec3(rawEnd[0], rawEnd[1], rawEnd[2]),
            scaleX = scaleX,
            scaleY = scaleY,
            scaleZ = scaleZ,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setAgentPosition(session: ViewerSession, pos: Vec3) {
        val field = ViewerSession::class.java.getDeclaredField("_agentPosition")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Vec3?>).value = pos
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedSceneObject(scene: SceneStore, obj: SimObject) {
        val field = SceneStore::class.java.getDeclaredField("objects")
        field.isAccessible = true
        val map = field.get(scene) as MutableMap<Long, SimObject>
        map[obj.localId] = obj
    }

    @Test
    fun rezPlatformThrowsWhenDisconnected() = runBlocking {
        val scope = liveIoTestScope()
        val session = ViewerSession(stubHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            try {
                val _ = session.rezPlatform(10f)
                fail("Expected IllegalStateException when disconnected")
            } catch (_: IllegalStateException) {
                // expected
            }
        } finally {
            session.logout()
        }
    }

    @Test
    fun rezPlatformSendsScaledBoxDirectlyBeneathAvatarFeetAndClampsBounds() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val session = ViewerSession(stubHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val avatarPos = Vec3(140f, 88f, 3000f)
            setAgentPosition(session, avatarPos)

            val expectedHeight = VisualParams.DEFAULT_AVATAR_SIZE.z
            val expectedZ = 3000f - expectedHeight * 0.5f - 0.25f

            sim.packets.clear()
            val target = session.rezPlatform(12f)
            assertNotNull(target)
            assertEquals(140f, target!!.x, 1e-4f)
            assertEquals(88f, target.y, 1e-4f)
            assertEquals(expectedZ, target.z, 1e-4f)

            val packet = decodeObjectAdd(sim.awaitPacket(Msg.ObjectAdd))
            assertEquals(PCode.PRIM, packet.pcode)
            assertEquals(PrimPreset.BOX.pathCurve, packet.pathCurve)
            assertEquals(PrimPreset.BOX.profileCurve, packet.profileCurve)
            assertEquals(1, packet.bypassRaycast)
            assertEquals(140f, packet.rayEnd.x, 1e-4f)
            assertEquals(88f, packet.rayEnd.y, 1e-4f)
            assertEquals(expectedZ, packet.rayEnd.z, 1e-4f)
            assertEquals(12f, packet.scaleX, 1e-4f)
            assertEquals(12f, packet.scaleY, 1e-4f)
            assertEquals(0.5f, packet.scaleZ, 1e-4f)

            // Clamp width to SL prim limits (0.01..64m) and clamp out-of-bounds region coordinates
            setAgentPosition(session, Vec3(-10f, 300f, 0.2f))
            sim.packets.clear()
            val clampedLow = session.rezPlatform(0.001f)
            assertNotNull(clampedLow)
            assertEquals(0f, clampedLow!!.x, 1e-4f)
            assertEquals(256f, clampedLow.y, 1e-4f)
            assertEquals(0f, clampedLow.z, 1e-4f)
            val lowPacket = decodeObjectAdd(sim.awaitPacket(Msg.ObjectAdd))
            assertEquals(0.01f, lowPacket.scaleX, 1e-4f)
            assertEquals(0.01f, lowPacket.scaleY, 1e-4f)
            assertEquals(0.5f, lowPacket.scaleZ, 1e-4f)

            setAgentPosition(session, Vec3(128f, 128f, 5000f))
            sim.packets.clear()
            val clampedHigh = session.rezPlatform(100f)
            assertNotNull(clampedHigh)
            assertEquals(4096f, clampedHigh!!.z, 1e-4f)
            val highPacket = decodeObjectAdd(sim.awaitPacket(Msg.ObjectAdd))
            assertEquals(64f, highPacket.scaleX, 1e-4f)
            assertEquals(64f, highPacket.scaleY, 1e-4f)
            assertEquals(0.5f, highPacket.scaleZ, 1e-4f)

            // Non-finite width falls back to default 5m
            sim.packets.clear()
            assertNotNull(session.rezPlatform(Float.NaN))
            val nanPacket = decodeObjectAdd(sim.awaitPacket(Msg.ObjectAdd))
            assertEquals(5f, nanPacket.scaleX, 1e-4f)
            assertEquals(5f, nanPacket.scaleY, 1e-4f)
        } finally {
            session.logout()
            sim.close()
        }
    }

    @Test
    fun rezPlatformBlockedByRlvaEmitsNoticeAndSendsNoPacket() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val session = ViewerSession(stubHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            session.rlva.enabled = true
            val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@rez=n")
            sim.packets.clear()

            val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                session.notices.filterIsInstance<ViewerNotice.Error>().first()
            }
            val result = session.rezPlatform(10f)
            assertNull("Expected null when RLVa @rez=n is active", result)

            val notice = withTimeout(2_000L) { noticeDeferred.await() }
            assertEquals(SessionNoticeReason.RlvaRezRestricted, notice.typedReason)
            assertTrue(
                "No ObjectAdd packet should be sent under @rez=n",
                sim.packets.none { it.first == Msg.ObjectAdd },
            )
        } finally {
            session.logout()
            sim.close()
        }
    }

    @Test
    fun rezPlatformAppliesDefaultCreationPermissionsAfterObjectUpdate() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val objectsPerms = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = true,
        )
        val session = createTestViewerSession(
            http = stubHttp(),
            scope = scope,
            defaultCreationPermissions = { DefaultCreationPermissions(objects = objectsPerms) },
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            setAgentPosition(session, Vec3(128f, 128f, 2000f))
            sim.packets.clear()

            val target = session.rezPlatform(8f)
            assertNotNull(target)
            val _ = sim.awaitPacket(Msg.ObjectAdd)

            seedSceneObject(
                session.scene,
                SimObject(
                    localId = 7777L,
                    fullId = UUID.randomUUID(),
                    parentId = 0L,
                    pcode = PCode.PRIM,
                    position = target!!,
                    updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                    params = PrimParams(
                        pathCurve = PrimPreset.BOX.pathCurve,
                        profileCurve = PrimPreset.BOX.profileCurve,
                    ),
                ),
            )
            session.onSceneObjectsUpdated()

            val _ = sim.awaitPacket(Msg.ObjectPermissions)
            assertTrue(
                "Expected ObjectPermissions packet for newly rezzed platform",
                sim.packets.any { it.first == Msg.ObjectPermissions },
            )
        } finally {
            session.logout()
            sim.close()
        }
    }
}
