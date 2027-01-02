package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

abstract class LibraryAutoCopyBeforeWearTestBase {
    protected val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

    protected class FakeSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val rezzedAttachments = CopyOnWriteArrayList<UUID>()
        val rezzedAttachmentsSignal = TestSignal()
        val activatedGestures = CopyOnWriteArrayList<UUID>()
        val activatedGesturesSignal = TestSignal()
        val receivedMessageIds = CopyOnWriteArrayList<Int>()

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
                val _ = receivedMessageIds.add(p.messageId)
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
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val itemId = r.uuid()
                        val _ = rezzedAttachments.add(itemId)
                        rezzedAttachmentsSignal.signal()
                    }

                    Msg.RezMultipleAttachmentsFromInv -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val _ = r.uuid() // CompoundMsgID
                        val _ = r.u8() // TotalObjects
                        val _ = r.u8() // FirstDetachAll
                        val count = r.u8()
                        repeat(count) {
                            val itemId = r.uuid()
                            val _ = r.uuid() // OwnerID
                            val _ = r.u8() // AttachmentPt
                            val _ = r.u32() // ItemFlags
                            val _ = r.u32() // GroupMask
                            val _ = r.u32() // EveryoneMask
                            val _ = r.u32() // NextOwnerMask
                            val _ = r.str1() // Name
                            val _ = r.str1() // Description
                            val _ = rezzedAttachments.add(itemId)
                        }
                        if (count > 0) rezzedAttachmentsSignal.signal()
                    }

                    Msg.ActivateGestures -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val _ = r.u32() // Flags
                        val count = r.u8()
                        repeat(count) {
                            val itemId = r.uuid()
                            val _ = r.uuid() // AssetID
                            val _ = r.u32() // GestureFlags
                            val _ = activatedGestures.add(itemId)
                        }
                        if (count > 0) activatedGesturesSignal.signal()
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

        fun send(msg: Outgoing, zero: Boolean = false) {
            val dst = client ?: return
            val s = ++seq
            val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
            val raw = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, msg.id, msg.body)
            } else {
                PacketCodec.encode(s, flags, msg.id, msg.body)
            }
            socket.send(DatagramPacket(raw, raw.size, dst))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(1000)
        }
    }

    protected class RecordingAis(
        private val onCreateFolder: suspend (parentId: String, name: String, folderType: Int) -> String = { _, _, _ ->
            UUID.randomUUID().toString()
        },
        private val onCopyItem: suspend (itemId: String, targetFolderId: String, newName: String) -> String = { _, _, _ ->
            UUID.randomUUID().toString()
        },
        private val onCreateLink: suspend (
            folderId: String,
            targetId: String,
            assetType: Int,
            invType: Int,
            name: String,
            description: String,
        ) -> String = { _, _, _, _, _, _ -> UUID.randomUUID().toString() },
        private val onPurgeFolder: suspend (folderId: String) -> Boolean = { true },
        private val onDeleteFolder: suspend (folderId: String) -> Boolean = { true },
    ) : AisOperations {
        val createdFolders = CopyOnWriteArrayList<Triple<String, String, Int>>()
        val purgedFolders = CopyOnWriteArrayList<String>()
        val deletedFolders = CopyOnWriteArrayList<String>()
        val copiedItems = CopyOnWriteArrayList<Triple<String, String, String>>()
        val copiedOldAgentIds = CopyOnWriteArrayList<UUID?>()
        val createdLinks = CopyOnWriteArrayList<CreatedLink>()

        data class CreatedLink(
            val folderId: String,
            val targetId: String,
            val assetType: Int,
            val invType: Int,
            val name: String,
            val description: String,
        )

        override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
            val _ = createdFolders.add(Triple(parentId, name, folderType))
            return onCreateFolder(parentId, name, folderType)
        }
        override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
        override suspend fun deleteFolder(folderId: String): Boolean {
            val _ = deletedFolders.add(folderId)
            return onDeleteFolder(folderId)
        }
        override suspend fun purgeFolder(folderId: String): Boolean {
            val _ = purgedFolders.add(folderId)
            return onPurgeFolder(folderId)
        }
        override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
        override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
            val _ = copiedItems.add(Triple(itemId, targetFolderId, newName))
            return onCopyItem(itemId, targetFolderId, newName)
        }
        override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
        override suspend fun deleteItem(itemId: String): Boolean = true
        override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
        override suspend fun createLink(
            folderId: String,
            targetId: String,
            assetType: Int,
            invType: Int,
            name: String,
            description: String,
        ): String {
            val _ = createdLinks.add(CreatedLink(folderId, targetId, assetType, invType, name, description))
            return onCreateLink(folderId, targetId, assetType, invType, name, description)
        }

        override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { link ->
            createLink(folderId, link.targetId, link.assetType, link.invType, link.name, link.description)
        }
    }

    protected fun stubHttp(): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            if (url.endsWith("/seed")) {
                val xml = Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais"))
                return HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
            }
            return HttpResponse(404, ByteArray(0))
        }
    }

    protected fun injectRepository(session: ViewerSession, ais: RecordingAis) {
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun copyItem(
                itemId: UUID,
                targetFolderId: UUID,
                newName: String,
                oldAgentId: UUID?,
            ): String {
                val _ = ais.copiedOldAgentIds.add(oldAgentId)
                return ais.copyItem(itemId.toString(), targetFolderId.toString(), newName)
            }
        }
        val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource(packetSender = udpSender))
        val repoField = ViewerSession::class.java.getDeclaredField("cachedInventoryRepo").apply { isAccessible = true }
        val urlField = ViewerSession::class.java.getDeclaredField("cachedInventoryAisUrl").apply { isAccessible = true }
        repoField.set(session, repo)
        urlField.set(session, "https://sim.test/ais")
    }

    protected fun markWearablesSynced(session: ViewerSession, initialWearables: Map<WearableType, List<WornWearable>> = emptyMap()) {
        session.wornWearablesStore.seedForTest(initialWearables, syncedFromServer = true)
    }

    @Suppress("UNCHECKED_CAST")
    protected fun setInventory(session: ViewerSession, state: InventoryState) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    protected suspend fun connectSession(
        sim: FakeSim,
        scope: CoroutineScope,
        rootId: UUID,
        cofId: UUID,
        clothingId: UUID,
        objectsId: UUID,
        myOutfitsId: UUID,
        libRootId: UUID,
        libOutfitId: UUID,
        http: Http = stubHttp(),
        extraInventoryFolders: List<InventoryFolder> = emptyList(),
        activeGestures: List<Pair<UUID, UUID>> = emptyList(),
    ): ViewerSession {
        val session = createTestViewerSession(http, scope)
        val login = LoginResult(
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
            libraryRootId = libRootId.toString(),
            libraryOwnerId = libOwnerId.toString(),
            mfaHash = null,
            raw = emptyMap(),
            activeGestures = activeGestures,
            inventorySkeleton = listOf(
                InventoryFolder(rootId, null, "My Inventory", 8, 1),
                InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            ) + extraInventoryFolders,
            librarySkeleton = listOf(
                InventoryFolder(libRootId, null, "Library", 8, 1),
                InventoryFolder(libOutfitId, libRootId, "Starter Outfit", 5, 1),
            ),
        )
        session.connect(login)
        withTimeout(5_000L) {
            session.state.first { it == ConnectionState.CONNECTED }
            session.capabilities.first { "InventoryAPIv3" in it }
        }
        return session
    }

    protected fun parseRequestedFolderIds(body: ByteArray): List<UUID> {
        val parsed = Llsd.parseXml(body) as? Map<*, *> ?: return emptyList()
        val folders = parsed["folders"] as? List<*> ?: return emptyList()
        return folders.mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            when (val raw = map["folder_id"]) {
                is UUID -> raw
                is String -> runCatching { UUID.fromString(raw) }.getOrNull()
                else -> null
            }
        }
    }

    protected fun llsdFolderEntry(folderId: UUID, items: List<InventoryItem>): Map<String, Any> = mapOf(
        "folder_id" to folderId,
        "version" to 2,
        "descendents" to items.size,
        "categories" to emptyList<Any>(),
        "items" to items.map { item ->
            mapOf(
                "item_id" to item.id,
                "parent_id" to item.parentId,
                "name" to item.name,
                "type" to item.assetType,
                "inv_type" to item.invType,
                "desc" to item.description,
                "asset_id" to (item.assetId ?: Messages.NULL_UUID),
                "flags" to item.flags,
                "permissions" to mapOf(
                    "owner_id" to item.ownerId,
                    "base_mask" to 0x7fffffffL,
                    "owner_mask" to 0x7fffffffL,
                    "next_owner_mask" to 0x7fffffffL,
                ),
            )
        },
    )
}
