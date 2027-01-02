package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelGroupPowers
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.canTerraformParcel
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.UUID

class TerrainSculptPermissionsAndProtocolTest {
    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val groupId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null
    private var activeSocket: DatagramSocket? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        activeSocket?.close()
        activeSocket = null
        testScope.cancel()
    }

    private fun sampleParcel(
        localId: Int = 7,
        ownerId: UUID? = selfId,
        parcelFlags: Long = 0L,
    ): ParcelInfo = ParcelInfo(
        localId = localId,
        name = "Sculpt Lot",
        description = "",
        areaSqm = 1024,
        ownerId = ownerId,
        maxPrims = 234,
        totalPrims = 12,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = parcelFlags,
    )

    private fun sampleRegion(
        blockTerraform: Boolean = false,
        sizeX: Int = 256,
        sizeY: Int = 256,
    ): RegionInfo = RegionInfo(
        name = "SculptSim",
        access = 13,
        handle = 1L,
        regionFlags = if (blockTerraform) RegionFlags.BLOCK_TERRAFORM else 0L,
        regionSizeX = sizeX.toFloat(),
        regionSizeY = sizeY.toFloat(),
    )

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        parcel: ParcelInfo?,
        region: RegionInfo?,
        selfId: UUID = this.selfId,
        agentPos: Vec3 = Vec3(128f, 128f, 22f),
    ): Pair<ViewerSession, DatagramSocket> {
        val receiver = DatagramSocket(0).apply { soTimeout = 1_500 }
        activeSocket = receiver
        val session = createTestViewerSession(UrlConnectionHttp(), testScope)

        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }.set(session, selfId)
        ViewerSession::class.java.getDeclaredField("sessionIdBacking").apply { isAccessible = true }.set(session, UUID.randomUUID())

        val parcelField = ViewerSession::class.java.getDeclaredField("_parcel").apply { isAccessible = true }
        (parcelField.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel

        val regionField = ViewerSession::class.java.getDeclaredField("_region").apply { isAccessible = true }
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = region

        val posField = ViewerSession::class.java.getDeclaredField("_agentPosition").apply { isAccessible = true }
        (posField.get(session) as MutableStateFlow<Vec3>).value = agentPos

        val circuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", receiver.localPort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        ).also { it.start() }
        activeCircuit = circuit
        ViewerSession::class.java.getDeclaredField("circuit").apply { isAccessible = true }.set(session, circuit)

        return session to receiver
    }

    private data class DecodedModifyLand(
        val action: Int,
        val brushSize: Int,
        val seconds: Float,
        val height: Float,
        val localId: Int,
        val west: Float,
        val south: Float,
        val east: Float,
        val north: Float,
    )

    private fun receiveModifyLand(socket: DatagramSocket): DecodedModifyLand {
        val buf = ByteArray(2048)
        val packet = DatagramPacket(buf, buf.size)
        socket.receive(packet)
        val decoded = PacketCodec.decode(buf.copyOf(packet.length))
        assertNotNull("Expected valid UDP packet", decoded)
        assertEquals(Msg.ModifyLand, decoded.messageId)
        val r = WireReader(decoded.body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val action = r.u8()
        val brushSize = r.u8()
        val seconds = r.f32()
        val height = r.f32()
        val parcelCount = r.u8()
        assertEquals(1, parcelCount)
        val localId = r.s32()
        val west = r.f32()
        val south = r.f32()
        val east = r.f32()
        val north = r.f32()
        return DecodedModifyLand(action, brushSize, seconds, height, localId, west, south, east, north)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setRegion(
        session: ViewerSession,
        region: RegionInfo?,
    ) {
        val regionField = ViewerSession::class.java.getDeclaredField("_region").apply { isAccessible = true }
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = region
    }

    @Test
    fun canTerraformParcelEnforcesRegionBlockAndParcelPermissions() {
        val ownedParcel = sampleParcel(ownerId = selfId)
        val visitorParcel = sampleParcel(ownerId = otherId, parcelFlags = 0L)
        val openTerraformParcel = sampleParcel(ownerId = otherId, parcelFlags = ParcelFlags.ALLOW_TERRAFORM)
        val groupParcel = sampleParcel(ownerId = groupId)
        val groupOfficer = GroupInfo(id = groupId, name = "Land Ops", acceptNotices = true, powers = ParcelGroupPowers.LAND_EDIT)

        val openRegion = sampleRegion(blockTerraform = false)
        val blockedRegion = sampleRegion(blockTerraform = true)

        assertTrue(canTerraformParcel(openRegion, ownedParcel, selfId, emptyList()))
        assertFalse(canTerraformParcel(openRegion, visitorParcel, selfId, emptyList()))
        assertTrue(canTerraformParcel(openRegion, openTerraformParcel, selfId, emptyList()))
        assertTrue(canTerraformParcel(openRegion, groupParcel, selfId, listOf(groupOfficer)))

        // Region blockTerraform overrides owner, ALLOW_TERRAFORM, and godlike flags.
        assertFalse(canTerraformParcel(blockedRegion, ownedParcel, selfId, emptyList()))
        assertFalse(canTerraformParcel(blockedRegion, openTerraformParcel, selfId, emptyList()))
        assertFalse(canTerraformParcel(blockedRegion, ownedParcel, selfId, emptyList(), isGodlike = true))

        // Invalid parcel is always blocked.
        assertFalse(canTerraformParcel(openRegion, null, selfId, emptyList()))
        assertFalse(canTerraformParcel(openRegion, sampleParcel(localId = -1), selfId, emptyList()))
    }

    @Test
    fun terraformLandTargetsExplicitPointAndClampsToStandardAndVarregionBounds() {
        val (session, socket) = configureConnectedSession(
            parcel = sampleParcel(localId = 19, ownerId = selfId),
            region = sampleRegion(blockTerraform = false, sizeX = 256, sizeY = 256),
            agentPos = Vec3(40f, 50f, 21f),
        )

        // Explicit target near region corner with explicit flatten height and clamped brush/seconds.
        val sent = session.terraformLand(
            action = TerraformAction.FLATTEN,
            brushSize = 5, // clamps to 2
            seconds = 9.0f, // clamps to 2.0f
            radiusMeters = 8f,
            target = Vec3(254f, 3f, 27.5f),
            height = 24.25f,
        )
        assertTrue(sent)

        val msg = receiveModifyLand(socket)
        assertEquals(TerraformAction.FLATTEN.code, msg.action)
        assertEquals(2, msg.brushSize)
        assertEquals(2.0f, msg.seconds, 1e-4f)
        assertEquals(24.25f, msg.height, 1e-4f)
        assertEquals(19, msg.localId)
        assertEquals(246f, msg.west, 1e-4f)
        assertEquals(0f, msg.south, 1e-4f)
        assertEquals(256f, msg.east, 1e-4f)
        assertEquals(11f, msg.north, 1e-4f)

        // OpenSim 512x512 varregion allows coordinates above 256m up to 512m.
        setRegion(session, sampleRegion(blockTerraform = false, sizeX = 512, sizeY = 512))

        val varregionSent = session.terraformLand(
            action = TerraformAction.RAISE,
            brushSize = 1,
            seconds = 0.01f, // clamps to 0.05f
            radiusMeters = 6f,
            target = Vec3(400f, 510f, 31f),
        )
        assertTrue(varregionSent)

        val varMsg = receiveModifyLand(socket)
        assertEquals(TerraformAction.RAISE.code, varMsg.action)
        assertEquals(1, varMsg.brushSize)
        assertEquals(0.05f, varMsg.seconds, 1e-4f)
        assertEquals(31f, varMsg.height, 1e-4f)
        assertEquals(394f, varMsg.west, 1e-4f)
        assertEquals(504f, varMsg.south, 1e-4f)
        assertEquals(406f, varMsg.east, 1e-4f)
        assertEquals(512f, varMsg.north, 1e-4f)
    }

    @Test
    fun terraformLandDefaultsToAvatarPositionAndBlocksUnauthorizedOrBlockedRegion() {
        val (session, socket) = configureConnectedSession(
            parcel = sampleParcel(localId = 8, ownerId = selfId),
            region = sampleRegion(blockTerraform = false),
            agentPos = Vec3(100f, 120f, 23.5f),
        )
        assertTrue(session.canTerraformCurrentParcel())
        assertTrue(session.terraformLand(TerraformAction.SMOOTH, brushSize = 0, seconds = 0.25f, radiusMeters = 4f))

        val msg = receiveModifyLand(socket)
        assertEquals(96f, msg.west, 1e-4f)
        assertEquals(116f, msg.south, 1e-4f)
        assertEquals(104f, msg.east, 1e-4f)
        assertEquals(124f, msg.north, 1e-4f)
        assertEquals(23.5f, msg.height, 1e-4f)

        // Flip region to blockTerraform = true -> must return false and not send a packet.
        setRegion(session, sampleRegion(blockTerraform = true))

        assertFalse(session.canTerraformCurrentParcel())
        assertFalse(session.terraformLand(TerraformAction.RAISE, target = Vec3(100f, 120f, 23.5f)))
    }

    @Test
    fun terraformLandSelectionSendsExactSelectedBoundsClampedToActiveRegionBounds() {
        val (session, socket) = configureConnectedSession(
            parcel = sampleParcel(localId = 19, ownerId = selfId),
            region = sampleRegion(blockTerraform = false, sizeX = 256, sizeY = 256),
            agentPos = Vec3(40f, 50f, 21f),
        )

        // Exact 4m-aligned rectangle inside standard 256m region with explicit parcel override.
        val inspectedParcel = sampleParcel(localId = 42, ownerId = selfId)
        val sent = session.terraformLandSelection(
            action = TerraformAction.FLATTEN,
            bounds = ParcelSelectionBounds(west = 64f, south = 96f, east = 96f, north = 128f),
            brushSize = 2,
            seconds = 0.5f,
            height = 24.5f,
            parcel = inspectedParcel,
        )
        assertTrue(sent)

        val msg = receiveModifyLand(socket)
        assertEquals(TerraformAction.FLATTEN.code, msg.action)
        assertEquals(2, msg.brushSize)
        assertEquals(0.5f, msg.seconds, 1e-4f)
        assertEquals(24.5f, msg.height, 1e-4f)
        assertEquals(42, msg.localId)
        assertEquals(64f, msg.west, 1e-4f)
        assertEquals(96f, msg.south, 1e-4f)
        assertEquals(96f, msg.east, 1e-4f)
        assertEquals(128f, msg.north, 1e-4f)

        // Bounds extending past standard 256m region clamp to [0, 256].
        val clampedSent = session.terraformLandSelection(
            action = TerraformAction.REVERT,
            bounds = ParcelSelectionBounds(west = -12f, south = 200f, east = 300f, north = 320f),
            brushSize = 5, // clamps to 2
            seconds = 9.0f, // clamps to 2.0f
        )
        assertTrue(clampedSent)

        val clampedMsg = receiveModifyLand(socket)
        assertEquals(TerraformAction.REVERT.code, clampedMsg.action)
        assertEquals(2, clampedMsg.brushSize)
        assertEquals(2.0f, clampedMsg.seconds, 1e-4f)
        assertEquals(21f, clampedMsg.height, 1e-4f)
        assertEquals(19, clampedMsg.localId)
        assertEquals(0f, clampedMsg.west, 1e-4f)
        assertEquals(200f, clampedMsg.south, 1e-4f)
        assertEquals(256f, clampedMsg.east, 1e-4f)
        assertEquals(256f, clampedMsg.north, 1e-4f)

        // OpenSim 512x512 varregion preserves coordinates above 256m up to 512m.
        setRegion(session, sampleRegion(blockTerraform = false, sizeX = 512, sizeY = 512))
        val varregionSent = session.terraformLandSelection(
            action = TerraformAction.RAISE,
            bounds = ParcelSelectionBounds(west = 300f, south = 400f, east = 420f, north = 560f),
            brushSize = 0,
            seconds = 0.01f, // clamps to 0.05f
        )
        assertTrue(varregionSent)

        val varMsg = receiveModifyLand(socket)
        assertEquals(TerraformAction.RAISE.code, varMsg.action)
        assertEquals(0, varMsg.brushSize)
        assertEquals(0.05f, varMsg.seconds, 1e-4f)
        assertEquals(300f, varMsg.west, 1e-4f)
        assertEquals(400f, varMsg.south, 1e-4f)
        assertEquals(420f, varMsg.east, 1e-4f)
        assertEquals(512f, varMsg.north, 1e-4f)
    }

    @Test
    fun terraformLandSelectionRejectsInvalidBoundsBlockedRegionUnauthorizedParcelAndDisconnected() {
        val (session, _) = configureConnectedSession(
            parcel = sampleParcel(localId = 8, ownerId = selfId),
            region = sampleRegion(blockTerraform = false, sizeX = 256, sizeY = 256),
            agentPos = Vec3(100f, 120f, 23.5f),
        )

        // Inverted, degenerate, non-finite, and completely out-of-region bounds are rejected.
        assertFalse(session.terraformLandSelection(TerraformAction.FLATTEN, ParcelSelectionBounds(64f, 32f, 32f, 64f)))
        assertFalse(session.terraformLandSelection(TerraformAction.FLATTEN, ParcelSelectionBounds(32f, 64f, 64f, 64f)))
        assertFalse(session.terraformLandSelection(TerraformAction.FLATTEN, ParcelSelectionBounds(Float.NaN, 0f, 32f, 32f)))
        assertFalse(session.terraformLandSelection(TerraformAction.FLATTEN, ParcelSelectionBounds(0f, 0f, Float.POSITIVE_INFINITY, 32f)))
        assertFalse(session.terraformLandSelection(TerraformAction.FLATTEN, ParcelSelectionBounds(300f, 0f, 320f, 32f)))

        // Parcel without permission is rejected.
        val unauthorizedParcel = sampleParcel(localId = 9, ownerId = otherId, parcelFlags = 0L)
        assertFalse(
            session.terraformLandSelection(
                action = TerraformAction.LOWER,
                bounds = ParcelSelectionBounds(16f, 16f, 32f, 32f),
                parcel = unauthorizedParcel,
            ),
        )

        // Region blockTerraform = true is rejected.
        setRegion(session, sampleRegion(blockTerraform = true))
        assertFalse(
            session.terraformLandSelection(
                action = TerraformAction.RAISE,
                bounds = ParcelSelectionBounds(16f, 16f, 32f, 32f),
            ),
        )

        // Disconnected session is rejected without throwing.
        setRegion(session, sampleRegion(blockTerraform = false))
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.DISCONNECTED
        assertFalse(
            session.terraformLandSelection(
                action = TerraformAction.SMOOTH,
                bounds = ParcelSelectionBounds(16f, 16f, 32f, 32f),
            ),
        )
    }

    @Test
    fun heightmapSampleBilinearInterpolatesCornersAndReturnsNullForUnloadedPatches() {
        val hm = Heightmap()
        assertNull(hm.sampleBilinear(2f, 2f))

        // Populate patch (0, 0) with linear ramp z = 10 + x + 2*y.
        val patchHeights = FloatArray(16 * 16)
        for (j in 0 until 16) {
            for (i in 0 until 16) {
                patchHeights[j * 16 + i] = 10f + i + 2f * j
            }
        }
        hm.put(TerrainPatch(x = 0, y = 0, heights = patchHeights))

        assertEquals(10f, hm.sampleBilinear(0f, 0f)!!, 1e-4f)
        assertEquals(10f + 3.5f + 2f * 4.25f, hm.sampleBilinear(3.5f, 4.25f)!!, 1e-4f)
        // Unloaded neighbor patch returns null.
        assertNull(hm.sampleBilinear(40f, 40f))
    }
}
