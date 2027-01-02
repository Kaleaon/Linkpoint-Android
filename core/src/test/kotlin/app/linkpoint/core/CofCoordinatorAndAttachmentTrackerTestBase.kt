package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

abstract class CofCoordinatorAndAttachmentTrackerTestBase {
    protected inner class FakeGridSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val events = CopyOnWriteArrayList<String>()
        val detachedAttachments = CopyOnWriteArrayList<UUID>()
        val rezzedAttachments = CopyOnWriteArrayList<UUID>()
        val appearanceCount = CopyOnWriteArrayList<Long>()
        val transferAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()
        val activitySignal = TestSignal()

        @Volatile var running = true
        private var seq = 0

        @Volatile private var client: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(8192)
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
                        // Real simulators publish populated self appearance after movement;
                        // empty-wearables legacy sync waits for persisted visual params.
                        val visualParams = VisualParams.defaultParams()
                        val appearanceWriter = WireWriter()
                            .uuid(agent)
                            .bool(false)
                            .bin2(ByteArray(0))
                            .u8(visualParams.size)
                        for (param in visualParams) {
                            appearanceWriter.u8(param.toInt() and 0xFF)
                        }
                        send(
                            Outgoing(
                                Msg.AvatarAppearance,
                                appearanceWriter
                                    .u8(1)
                                    .u8(1)
                                    .s32(1)
                                    .u32(0L)
                                    .u8(1)
                                    .vec3(0f, 0f, 0f)
                                    .toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.AgentWearablesRequest -> {
                        val r = WireReader(p.body)
                        val reqAgent = r.uuid()
                        val reqSession = r.uuid()
                        send(simAgentWearablesUpdate(reqAgent, reqSession, serialNum = 0L, wearables = emptyList()))
                    }

                    Msg.DetachAttachmentIntoInv -> {
                        val r = WireReader(p.body)
                        r.uuid() // AgentID
                        val itemId = r.uuid()
                        detachedAttachments += itemId
                        events += "UDP:DETACH:$itemId"
                    }

                    Msg.RezSingleAttachmentFromInv -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val itemId = r.uuid()
                        rezzedAttachments += itemId
                        events += "UDP:ATTACH:$itemId"
                    }

                    Msg.AgentSetAppearance -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val serial = r.u32()
                        appearanceCount += serial
                        events += "UDP:APPEARANCE:$serial"
                    }

                    Msg.TransferRequest -> {
                        val r = WireReader(p.body)
                        val transferId = r.uuid()
                        val channelType = r.s32()
                        val targetType = r.s32()
                        val _ = r.f32() // priority
                        val params = r.bin2()
                        val assetId = if (params.size >= 16) WireReader(params).uuid() else null
                        val payload = assetId?.let { transferAssets[it] }
                        if (payload != null) {
                            send(
                                Messages.transferInfo(
                                    transferId = transferId,
                                    channelType = channelType,
                                    targetType = targetType,
                                    status = Messages.TRANSFER_STATUS_OK,
                                    size = payload.size,
                                ),
                            )
                            send(
                                Messages.transferPacket(
                                    transferId = transferId,
                                    packet = 0,
                                    status = Messages.TRANSFER_STATUS_DONE,
                                    data = payload,
                                ),
                            )
                        } else {
                            send(
                                Messages.transferInfo(
                                    transferId = transferId,
                                    channelType = channelType,
                                    targetType = targetType,
                                    status = Messages.TRANSFER_STATUS_UNKNOWN_SOURCE,
                                    size = 0,
                                ),
                            )
                        }
                    }

                    Msg.RequestImage -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val count = r.u8()
                        repeat(count) {
                            val imageId = r.uuid()
                            r.s8()
                            r.u8()
                            r.f32()
                            r.u32()
                            r.u8()
                            send(Messages.imageNotInDatabase(imageId))
                        }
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

        fun inject(m: Outgoing) = send(m)

        @Synchronized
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

    protected fun buildLogin(
        sim: FakeGridSim,
        rootId: UUID,
        cofId: UUID,
        myOutfitsId: UUID,
        outfitFolderId: UUID,
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Ava",
        lastName = "Tester",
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
            InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            InventoryFolder(outfitFolderId, myOutfitsId, "New Outfit", -1, 1),
        ),
    )

    protected fun llsdFolderResponse(
        folderId: UUID,
        items: List<InventoryItem>,
    ): ByteArray {
        val itemMaps = items.map { item ->
            mapOf(
                "item_id" to item.id,
                "parent_id" to folderId,
                "name" to item.name,
                "desc" to item.description,
                "type" to item.assetType,
                "inv_type" to item.invType,
                "flags" to item.flags,
                "asset_id" to (item.assetId ?: Messages.NULL_UUID),
            )
        }
        val payload = mapOf(
            "folders" to listOf(
                mapOf(
                    "folder_id" to folderId,
                    "categories" to emptyList<Any>(),
                    "items" to itemMaps,
                ),
            ),
        )
        return Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
    }

    protected fun stateByteForPoint(pointId: Int): Int {
        val p = pointId and 0xFF
        return ((p and 0x0F) shl 4) or ((p and 0xF0) shr 4)
    }

    protected fun buildFullObjectUpdate(
        localId: Long,
        fullId: UUID,
        parentId: Long,
        attachmentPoint: Int,
        pcode: Int = PCode.PRIM,
        nameValues: String = "",
    ): ByteArray {
        val motion = if (pcode == PCode.AVATAR) {
            WireWriter()
                .f32(0f).f32(0f).f32(1f).f32(0f)
                .vec3(128f, 128f, 25f).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .toByteArray()
        } else {
            WireWriter()
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .toByteArray()
        }
        val w = WireWriter().u64(0).u16(0).u8(1)
        w.u32(localId).u8(stateByteForPoint(attachmentPoint)).uuid(fullId).u32(0)
            .u8(pcode).u8(0).u8(0)
            .vec3(0.5f, 0.5f, 0.5f)
            .bin1(motion)
            .u32(parentId).u32(0)
            .u8(0x10).u8(1).u16(0).u16(0).u8(100).u8(100)
        repeat(9) { w.u8(0) }
        w.u16(0).u16(0).u16(0)
        w.bin2(ByteArray(0)).bin1(ByteArray(0))
        val nvBytes = if (nameValues.isEmpty()) ByteArray(0) else (nameValues + "\u0000").toByteArray(Charsets.UTF_8)
        w.bin2(nvBytes).bin2(ByteArray(0))
        w.str1("").bytes(ByteArray(4)).str1("").bin1(ByteArray(0)).bin1(byteArrayOf(0))
        w.uuid(UUID(0, 0)).uuid(UUID(0, 0)).f32(0f).u8(0).f32(0f).u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
        return w.toByteArray()
    }

    protected fun buildCompressedObjectUpdate(
        localId: Long,
        fullId: UUID,
        parentId: Long,
        attachmentPoint: Int,
        nameValues: String,
    ): ByteArray {
        var flags = 0x100L // HasNameValues
        if (parentId != 0L) flags = flags or 0x20L
        val d = WireWriter()
            .uuid(fullId)
            .u32(localId)
            .u8(PCode.PRIM)
            .u8(stateByteForPoint(attachmentPoint))
            .u32(0).u8(0).u8(0)
            .vec3(0.5f, 0.5f, 0.5f)
            .vec3(0f, 0f, 0f)
            .vec3(0f, 0f, 0f)
            .u32(flags)
            .uuid(UUID(0, 0))
        if (parentId != 0L) d.u32(parentId)
        d.u8(0) // extra params count = 0
        d.bytes((nameValues + "\u0000").toByteArray(Charsets.UTF_8))
        d.u8(0x10).u16(0).u16(0).u8(100).u8(100)
        repeat(9) { d.u8(0) }
        d.u8(1).u16(0).u16(0).u16(0)
        d.u32(0) // teLen = 0
        return WireWriter().u64(0).u16(0).u8(1).u32(0).bin2(d.toByteArray()).toByteArray()
    }

    protected fun markFolderUnloaded(session: ViewerSession, folderId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val cur = flow.value
        flow.value = cur.copy(
            items = cur.items - folderId,
            loaded = cur.loaded - folderId,
        )
    }

    protected fun seedFolderItems(session: ViewerSession, folderId: UUID, items: List<InventoryItem>, markLoaded: Boolean = true) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val cur = flow.value
        flow.value = cur.copy(
            items = cur.items + (folderId to items),
            loaded = if (markLoaded) cur.loaded + folderId else cur.loaded - folderId,
        )
    }

    protected fun simAgentWearablesUpdate(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        wearables: List<WornWearable>,
    ): Outgoing {
        val w = WireWriter()
            .uuid(agentId)
            .uuid(sessionId)
            .u32(serialNum)
            .u8(wearables.size)
        for (wearable in wearables) {
            w.uuid(wearable.itemId)
            w.uuid(wearable.assetId)
            w.u8(wearable.wearableType.code)
        }
        return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true)
    }
}
