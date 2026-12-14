package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.ObjectChange
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class AttachmentProtocolAndNameValueTest {

    // ---- 1. ObjectDecoder NameValue parsing ----

    @Test
    fun fullObjectUpdateDecodesAttachItemIdFromNameValue() {
        val attachItemId = UUID.fromString("a1b2c3d4-1111-4222-8333-444455556666")
        val fullId = UUID.fromString("f1e2d3c4-5555-4666-8777-888899990000")
        val stateByte = stateByteForPoint(AttachmentPoint.HUD_TOP_RIGHT) // 32 -> 0x20 -> swapped 0x02
        val nv = "AttachPt U32 RW SV 32\nAttachItemID STRING RW SV $attachItemId\n"

        val body = buildFullObjectUpdateBody(
            localId = 4201L,
            state = stateByte,
            fullId = fullId,
            parentId = 99L,
            nameValues = nv,
        )

        val changes = ObjectDecoder.decode(Msg.ObjectUpdate, body)
        assertEquals(1, changes.size)
        val full = changes[0] as ObjectChange.Full
        assertEquals(4201L, full.obj.localId)
        assertEquals(AttachmentPoint.HUD_TOP_RIGHT, full.obj.attachmentPoint)
        assertEquals(attachItemId, full.obj.attachItemId)
    }

    @Test
    fun compressedObjectUpdateDecodesAttachItemIdFromNameValue() {
        val attachItemId = UUID.fromString("12345678-aaaa-4bbb-8ccc-111122223333")
        val fullId = UUID.fromString("87654321-dddd-4eee-8fff-444455556666")
        val stateByte = stateByteForPoint(1) // Chest (1) -> 0x01 -> swapped 0x10
        val nv = "AttachItemID STRING RW SV $attachItemId"

        val body = buildCompressedObjectUpdateBody(
            localId = 5301L,
            state = stateByte,
            fullId = fullId,
            parentId = 99L,
            nameValues = nv,
        )

        val changes = ObjectDecoder.decode(Msg.ObjectUpdateCompressed, body)
        assertEquals(1, changes.size)
        val full = changes[0] as ObjectChange.Full
        assertEquals(5301L, full.obj.localId)
        assertEquals(1, full.obj.attachmentPoint)
        assertEquals(attachItemId, full.obj.attachItemId)
    }

    @Test
    fun malformedOrMissingNameValuesNeverFailObjectDecoding() {
        val badPayloads = listOf(
            "",
            "   \n\r\n  ",
            "AttachItemID STRING RW SV not-a-uuid",
            "AttachItemID STRING RW",
            "AttachItemID STRING RW SV 00000000-0000-0000-0000-000000000000",
            "SomeOtherKey STRING RW SV 12345678-1234-4123-8123-123456789012",
            "AttachItemIDFake STRING RW SV 12345678-1234-4123-8123-123456789012",
        )
        for ((idx, nv) in badPayloads.withIndex()) {
            val fullBody = buildFullObjectUpdateBody(
                localId = 6000L + idx,
                state = stateByteForPoint(1),
                fullId = UUID.randomUUID(),
                parentId = 10L,
                nameValues = nv,
            )
            val fullChanges = ObjectDecoder.decode(Msg.ObjectUpdate, fullBody)
            assertEquals("Full update must decode safely for payload '$nv'", 1, fullChanges.size)
            assertNull((fullChanges[0] as ObjectChange.Full).obj.attachItemId)

            val compBody = buildCompressedObjectUpdateBody(
                localId = 7000L + idx,
                state = stateByteForPoint(1),
                fullId = UUID.randomUUID(),
                parentId = 10L,
                nameValues = nv,
            )
            val compChanges = ObjectDecoder.decode(Msg.ObjectUpdateCompressed, compBody)
            assertEquals("Compressed update must decode safely for payload '$nv'", 1, compChanges.size)
            assertNull((compChanges[0] as ObjectChange.Full).obj.attachItemId)
        }
    }

    // ---- 2. SceneStore attachItemId O(1) index ----

    @Test
    fun sceneStoreIndexesUpdatesAndClearsAttachItemIdOnFullAndKilled() {
        val store = SceneStore()
        val attachItemId1 = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val attachItemId2 = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        val fullId = UUID.randomUUID()

        // Insert via ObjectUpdate
        store.process(
            Received(
                Msg.ObjectUpdate,
                buildFullObjectUpdateBody(
                    localId = 801L,
                    state = stateByteForPoint(1), // Chest
                    fullId = fullId,
                    parentId = 10L,
                    nameValues = "AttachItemID STRING RW SV $attachItemId1",
                ),
            ),
        )
        val found = store.findByAttachItemId(attachItemId1)
        assertNotNull(found)
        assertEquals(801L, found!!.localId)
        assertEquals(1, found.attachmentPoint)

        // Replace with a new attachItemId on same localId -> old index cleared, new indexed
        store.process(
            Received(
                Msg.ObjectUpdateCompressed,
                buildCompressedObjectUpdateBody(
                    localId = 801L,
                    state = stateByteForPoint(AttachmentPoint.HUD_TOP_RIGHT),
                    fullId = fullId,
                    parentId = 10L,
                    nameValues = "AttachItemID STRING RW SV $attachItemId2",
                ),
            ),
        )
        assertNull("Old attachItemId must be removed on replacement", store.findByAttachItemId(attachItemId1))
        val updated = store.findByAttachItemId(attachItemId2)
        assertNotNull(updated)
        assertEquals(AttachmentPoint.HUD_TOP_RIGHT, updated!!.attachmentPoint)

        // KillObject -> index cleared
        val killBody = WireWriter().u8(1).u32(801L).toByteArray()
        store.process(Received(Msg.KillObject, killBody))
        assertNull("attachItemId must be cleared on KillObject", store.findByAttachItemId(attachItemId2))
    }

    // ---- 3. Messages.kt wire encoding ----

    @Test
    fun objectAttachAndObjectDetachEncodeExactMessageTemplateLayouts() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()

        val attachMsg = Messages.objectAttach(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(1001L, 1002L),
            attachmentPt = 2 or Messages.ATTACHMENT_ADD_FLAG, // Skull + 0x80 stack
            rotationX = 0.25f,
            rotationY = -0.5f,
            rotationZ = 0.125f,
        )
        assertEquals(Msg.ObjectAttach, attachMsg.id)
        assertEquals((0xFFFF0000L or 112L).toInt(), attachMsg.id)
        assertTrue(attachMsg.reliable)

        val ar = WireReader(attachMsg.body)
        assertEquals(agentId, ar.uuid())
        assertEquals(sessionId, ar.uuid())
        assertEquals(0x82, ar.u8())
        assertEquals(2, ar.u8())
        assertEquals(1001L, ar.u32())
        assertEquals(0.25f, ar.f32(), 1e-6f)
        assertEquals(-0.5f, ar.f32(), 1e-6f)
        assertEquals(0.125f, ar.f32(), 1e-6f)
        assertEquals(1002L, ar.u32())
        assertEquals(0.25f, ar.f32(), 1e-6f)
        assertEquals(-0.5f, ar.f32(), 1e-6f)
        assertEquals(0.125f, ar.f32(), 1e-6f)
        assertEquals(0, ar.remaining)

        val detachMsg = Messages.objectDetach(agentId, sessionId, listOf(2001L, 2002L, 2003L))
        assertEquals(Msg.ObjectDetach, detachMsg.id)
        assertEquals((0xFFFF0000L or 113L).toInt(), detachMsg.id)
        assertTrue(detachMsg.reliable)

        val dr = WireReader(detachMsg.body)
        assertEquals(agentId, dr.uuid())
        assertEquals(sessionId, dr.uuid())
        assertEquals(3, dr.u8())
        assertEquals(2001L, dr.u32())
        assertEquals(2002L, dr.u32())
        assertEquals(2003L, dr.u32())
        assertEquals(0, dr.remaining)
    }

    @Test
    fun rezMultipleAttachmentsFromInvEncodesAndChunksWithinMtu() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val items = (1..25).map { idx ->
            Messages.AttachmentRezItem(
                itemId = UUID.randomUUID(),
                ownerId = agentId,
                attachmentPt = (idx % 38) or Messages.ATTACHMENT_ADD_FLAG,
                itemFlags = idx.toLong(),
                groupMask = 0x10L,
                everyoneMask = 0x20L,
                nextOwnerMask = 0x30L,
                name = "Layered Mesh Attachment #$idx " + "x".repeat(40),
                description = "Description #$idx " + "y".repeat(40),
            )
        }

        val packets = Messages.rezMultipleAttachmentsFromInvChunked(
            agentId = agentId,
            sessionId = sessionId,
            items = items,
            firstDetachAll = true,
        )
        assertTrue("25 verbose attachments must split into multiple MTU-safe packets", packets.size >= 3)

        val decodedItems = mutableListOf<Triple<UUID, Int, String>>()
        var sharedCompoundId: UUID? = null
        for ((pIdx, pkt) in packets.withIndex()) {
            assertEquals(Msg.RezMultipleAttachmentsFromInv, pkt.id)
            assertEquals((0xFFFF0000L or 396L).toInt(), pkt.id)
            assertTrue(pkt.reliable)
            assertTrue(
                "Packet body ${pkt.body.size} must stay <= MAX_MULTI_ATTACH_BODY_BYTES (${Messages.MAX_MULTI_ATTACH_BODY_BYTES})",
                pkt.body.size <= Messages.MAX_MULTI_ATTACH_BODY_BYTES,
            )

            val r = WireReader(pkt.body)
            assertEquals(agentId, r.uuid())
            assertEquals(sessionId, r.uuid())
            val compoundId = r.uuid()
            if (sharedCompoundId == null) sharedCompoundId = compoundId
            assertEquals("All chunks in one batch must share CompoundMsgID", sharedCompoundId, compoundId)
            assertEquals(items.size, r.u8())
            assertEquals("Only first packet carries firstDetachAll=true", pIdx == 0, r.bool())
            val count = r.u8()
            repeat(count) {
                val itemId = r.uuid()
                assertEquals(agentId, r.uuid())
                val pt = r.u8()
                assertTrue("0x80 stacking bit must be preserved", (pt and Messages.ATTACHMENT_ADD_FLAG) != 0)
                r.u32()
                r.u32()
                r.u32()
                r.u32()
                val name = r.str1()
                r.str1()
                decodedItems += Triple(itemId, pt, name)
            }
            assertEquals(0, r.remaining)
        }
        assertEquals(items.size, decodedItems.size)
        assertEquals(items.map { it.itemId }, decodedItems.map { it.first })
    }

    // ---- 4. ViewerSession end-to-end stacking, batching, COF sync, and scene attach/detach ----

    @Test
    fun attachInventoryItemSetsStackingFlagAndSyncsCofLink() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val hud1 = InventoryItem(UUID.randomUUID(), rootId, "HUD One", 6, 6, "", UUID.randomUUID())
        val hud2 = InventoryItem(UUID.randomUUID(), rootId, "HUD Two", 6, 6, "", UUID.randomUUID())

        AttachmentFakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(loginResult(sim, rootId, cofId))
                setInventoryItems(session, mapOf(cofId to emptyList()))

                // Default add = true sets 0x80 on attachmentPt and creates COF link
                assertTrue(session.attachInventoryItem(hud1, attachmentPt = AttachmentPoint.HUD_TOP_RIGHT, add = true))
                // Explicit add = false clears 0x80 (replace mode)
                assertTrue(session.attachInventoryItem(hud2, attachmentPt = AttachmentPoint.HUD_TOP_RIGHT, add = false))

                sim.activitySignal.awaitCondition(what = "2 single rezzed and 2 COF links") {
                    sim.singleRezzed.size >= 2 && sim.linkedItems.size >= 2
                }

                assertEquals(hud1.id to (AttachmentPoint.HUD_TOP_RIGHT or 0x80), sim.singleRezzed[0])
                assertEquals(hud2.id to AttachmentPoint.HUD_TOP_RIGHT, sim.singleRezzed[1])
                assertTrue(sim.linkedItems.any { it.first == cofId && it.second == hud1.id && it.third == ViewerSession.AT_LINK })
                assertTrue(sim.linkedItems.any { it.first == cofId && it.second == hud2.id && it.third == ViewerSession.AT_LINK })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsBatchesAttachmentsWithStackingBit() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val att1 = InventoryItem(UUID.randomUUID(), folderId, "Mesh Hair", 6, 6, "", UUID.randomUUID())
        val att2 = InventoryItem(UUID.randomUUID(), folderId, "Mesh Glasses", 6, 6, "", UUID.randomUUID())
        val att3 = InventoryItem(UUID.randomUUID(), folderId, "AO HUD", 6, 6, "", UUID.randomUUID())

        AttachmentFakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(loginResult(sim, rootId, cofId))
                setInventoryItems(session, mapOf(cofId to emptyList(), folderId to listOf(att1, att2, att3)))

                val count = session.wearFolderOutfitItems(folderId)
                assertEquals(3, count)
                sim.activitySignal.awaitCondition(what = "multi-rez batch") {
                    sim.multiRezzedBatches.isNotEmpty()
                }

                assertTrue("Folder wear must batch via RezMultipleAttachmentsFromInv, not single", sim.singleRezzed.isEmpty())
                assertEquals(1, sim.multiRezzedBatches.size)
                val batch = sim.multiRezzedBatches[0]
                assertEquals(
                    listOf(att1.id to 0x80, att2.id to 0x80, att3.id to 0x80),
                    batch,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun attachWorldObjectAndDetachSceneObjectEnforceRlvaAndCleanUpCofLinks() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItemId = UUID.randomUUID()
        val cofLinkId = UUID.randomUUID()

        AttachmentFakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(loginResult(sim, rootId, cofId))
                val cofLink = InventoryItem(
                    id = cofLinkId,
                    parentId = cofId,
                    name = "Worn Watch",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    description = "",
                    assetId = wornItemId,
                )
                setInventoryItems(session, mapOf(cofId to listOf(cofLink)))

                // Populate local avatar and a worn attachment with AttachItemID in SceneStore
                val avatarLocalId = 100L
                val attachRootLocalId = 200L
                val attachChildLocalId = 201L
                session.scene.putForTest(SimObject(localId = avatarLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = attachRootLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = avatarLocalId,
                        attachmentPoint = 1, // Chest
                        attachItemId = wornItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = attachChildLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = attachRootLocalId,
                    ),
                )

                // Attach a rezzed world object -> sends ObjectAttach (Low 112) with 0x80
                assertTrue(session.attachWorldObject(localId = 9001L, attachmentPt = 5, add = true, rotation = Quat.IDENTITY))
                sim.activitySignal.awaitCondition(what = "ObjectAttach") {
                    sim.objectAttaches.isNotEmpty()
                }
                assertEquals(Pair(5 or 0x80, listOf(9001L)), sim.objectAttaches[0])

                // Enable RLVa @detach:chest=n -> blocks detaching the Chest attachment
                session.setRlvaEnabled(true)
                val collar = UUID.randomUUID()
                session.rlva.processCommand(collar, "Collar", "@detach:chest=n,addoutfit=n")
                assertFalse(session.attachWorldObject(localId = 9002L, attachmentPt = 0, add = true))
                assertFalse(session.detachSceneObject(attachChildLocalId))
                assertTrue(sim.objectDetaches.isEmpty())

                // Lift RLVa lock -> detaching child prim resolves to root localId (200L) and removes COF link
                session.rlva.processCommand(collar, "Collar", "@clear")
                assertTrue(session.detachSceneObject(attachChildLocalId))
                sim.activitySignal.awaitCondition(what = "ObjectDetach and RemoveInventoryItem") {
                    sim.objectDetaches.isNotEmpty() && sim.removedItems.isNotEmpty()
                }
                assertEquals(listOf(attachRootLocalId), sim.objectDetaches[0])
                assertTrue(cofLinkId in sim.removedItems)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    // ---- Helpers ----

    private fun stateByteForPoint(point: Int): Int {
        val p = point and 0xFF
        return ((p and 0x0F) shl 4) or ((p and 0xF0) shr 4)
    }

    private fun buildFullObjectUpdateBody(
        localId: Long,
        state: Int,
        fullId: UUID,
        parentId: Long,
        nameValues: String,
    ): ByteArray {
        val w = WireWriter()
            .u64(0L).u16(0) // RegionHandle, TimeDilation
            .u8(1) // 1 ObjectData block
            .u32(localId).u8(state)
            .uuid(fullId).u32(0L) // FullID, CRC
            .u8(PCode.PRIM).u8(3).u8(0) // PCode, Material, ClickAction
            .vec3(0.5f, 0.5f, 0.5f) // Scale
            .bin1(ByteArray(0)) // ObjectData (motion)
            .u32(parentId)
            .u32(0L) // UpdateFlags
            .u8(0x10).u8(1) // PathCurve, ProfileCurve
            .u16(0).u16(0) // PathBegin, PathEnd
            .u8(100).u8(100) // PathScaleX/Y
            .u8(0).u8(0) // PathShearX/Y
            .u8(0).u8(0).u8(0) // Twist, TwistBegin, RadiusOffset
            .u8(0).u8(0) // TaperX/Y
            .u8(0).u8(0) // Revolutions, Skew
            .u16(0).u16(0).u16(0) // ProfileBegin, ProfileEnd, Hollow
            .bin2(ByteArray(0)).bin1(ByteArray(0)) // TextureEntry, TextureAnim
            .str2(nameValues).bin2(ByteArray(0)) // NameValue, Data
            .str1("").bytes(ByteArray(4)).str1("") // Text, TextColor, MediaURL
            .bin1(ByteArray(0)) // PSBlock
            .bin1(ByteArray(0)) // ExtraParams
            .uuid(Messages.NULL_UUID).uuid(Messages.NULL_UUID).f32(0f).u8(0).f32(0f) // Sound
            .u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f) // Joint
        return w.toByteArray()
    }

    private fun buildCompressedObjectUpdateBody(
        localId: Long,
        state: Int,
        fullId: UUID,
        parentId: Long,
        nameValues: String,
    ): ByteArray {
        val data = WireWriter()
            .uuid(fullId)
            .u32(localId)
            .u8(PCode.PRIM)
            .u8(state)
            .u32(0L) // CRC
            .u8(3).u8(0) // Material, ClickAction
            .vec3(0.5f, 0.5f, 0.5f) // Scale
            .vec3(0f, 0f, 0f) // Position
            .vec3(0f, 0f, 0f) // Rotation (packed)
            .u32(0x20L or 0x100L) // CompressedFlags: HasParent | HasNameValues
            .uuid(Messages.NULL_UUID) // OwnerID
            .u32(parentId)
            .u8(0) // ExtraParams count = 0
            .bytes(nameValues.toByteArray(Charsets.UTF_8) + 0) // NameValue cstring
            .u8(0x10).u16(0).u16(0).u8(100).u8(100)
            .u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0).u8(0)
            .u8(1).u16(0).u16(0).u16(0)
            .u32(0L) // TextureEntry len = 0
            .toByteArray()
        return WireWriter()
            .u64(0L).u16(0)
            .u8(1)
            .u32(0L) // UpdateFlags
            .bin2(data)
            .toByteArray()
    }

    private class AttachmentFakeSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val singleRezzed = CopyOnWriteArrayList<Pair<UUID, Int>>()
        val multiRezzedBatches = CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val objectAttaches = CopyOnWriteArrayList<Pair<Int, List<Long>>>()
        val objectDetaches = CopyOnWriteArrayList<List<Long>>()
        val linkedItems = CopyOnWriteArrayList<Triple<UUID, UUID, Int>>()
        val removedItems = CopyOnWriteArrayList<UUID>()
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
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64((1000L * 256L shl 32) or (1000L * 256L))
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.RezSingleAttachmentFromInv -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val itemId = r.uuid()
                        r.uuid() // OwnerID
                        val pt = r.u8()
                        singleRezzed += itemId to pt
                    }

                    Msg.RezMultipleAttachmentsFromInv -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        r.uuid() // CompoundMsgID
                        r.u8() // TotalObjects
                        r.bool() // FirstDetachAll
                        val count = r.u8()
                        val batch = List(count) {
                            val itemId = r.uuid()
                            r.uuid() // OwnerID
                            val pt = r.u8()
                            r.u32()
                            r.u32()
                            r.u32()
                            r.u32()
                            r.str1()
                            r.str1()
                            itemId to pt
                        }
                        multiRezzedBatches += batch
                    }

                    Msg.ObjectAttach -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val pt = r.u8()
                        val count = r.u8()
                        val ids = List(count) {
                            val id = r.u32()
                            r.f32()
                            r.f32()
                            r.f32()
                            id
                        }
                        objectAttaches += pt to ids
                    }

                    Msg.ObjectDetach -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val count = r.u8()
                        objectDetaches += List(count) { r.u32() }
                    }

                    Msg.LinkInventoryItem -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val callbackId = r.u32()
                        val folderId = r.uuid()
                        val transactionId = r.uuid()
                        val oldItemId = r.uuid()
                        val assetType = r.u8()
                        val invType = r.u8()
                        val name = r.str1()
                        val description = r.str1()
                        linkedItems += Triple(folderId, oldItemId, assetType)
                        var linkId = UUID.randomUUID()
                        while (linkId == oldItemId || linkId == Messages.NULL_UUID) {
                            linkId = UUID.randomUUID()
                        }
                        send(
                            Outgoing(
                                Msg.UpdateCreateInventoryItem,
                                WireWriter()
                                    .uuid(agent)
                                    .bool(true)
                                    .uuid(transactionId)
                                    .u8(1)
                                    .uuid(linkId)
                                    .uuid(folderId)
                                    .u32(callbackId)
                                    .uuid(agent)
                                    .uuid(agent)
                                    .uuid(Messages.NULL_UUID)
                                    .u32(0x7FFFFFFFL)
                                    .u32(0x7FFFFFFFL)
                                    .u32(0L)
                                    .u32(0L)
                                    .u32(0x7FFFFFFFL)
                                    .bool(false)
                                    .uuid(oldItemId)
                                    .u8(assetType and 0xFF)
                                    .u8(invType and 0xFF)
                                    .u32(0L)
                                    .u8(0)
                                    .s32(0)
                                    .str1(name)
                                    .str1(description)
                                    .s32(0)
                                    .u32(0L)
                                    .toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.RemoveInventoryItem -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val count = r.u8()
                        repeat(count) { removedItems += r.uuid() }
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
                activitySignal.signal()
            }
        }.apply {
            isDaemon = true
            start()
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

    private fun loginResult(sim: AttachmentFakeSim, rootId: UUID, cofId: UUID) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        mfaHash = null,
        raw = emptyMap(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
        ),
    )

    private fun noopHttp(): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun setInventoryItems(session: ViewerSession, items: Map<UUID, List<InventoryItem>>) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
        val cur = flow.value
        flow.value = cur.copy(
            items = cur.items + items,
            loaded = cur.loaded + items.keys,
        )
    }
}
