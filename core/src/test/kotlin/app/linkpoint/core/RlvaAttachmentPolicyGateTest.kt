package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ShapeSaveResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaMutationOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.util.concurrent.Executors

/**
 * Unit and [ViewerSession] regression tests for the unified RLVa attachment policy and
 * [AttachmentRlvaGate].
 */
class RlvaAttachmentPolicyGateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class MiniSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val receivedIds = CopyOnWriteArrayList<Int>()
        val receivedPackets = CopyOnWriteArrayList<Pair<Int, ByteArray>>()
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
                receivedIds += p.messageId
                receivedPackets += p.messageId to p.body
                activitySignal.signal()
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

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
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
                        val linkId = UUID.randomUUID()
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
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun inject(m: Outgoing) = send(m)

        fun sendOwnerSay(sourceId: UUID, fromName: String, message: String) {
            val body = WireWriter()
                .str1(fromName)
                .uuid(sourceId)
                .uuid(agent)
                .u8(2) // CHAT_SOURCE_OBJECT
                .u8(8) // CHAT_TYPE_OWNER
                .u8(1) // audible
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
        sim: MiniSim,
        rootId: UUID,
        cofId: UUID,
        extraFolders: List<InventoryFolder> = emptyList(),
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 77,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Policy",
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
        ) + extraFolders,
    )

    private fun setInventory(session: ViewerSession, items: Map<UUID, List<InventoryItem>>, loaded: Set<UUID>) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + items,
            loaded = invFlow.value.loaded + loaded,
        )
    }

    private fun simAgentWearablesUpdate(agentId: UUID, serialNum: Long, wearables: List<WornWearable>): Outgoing {
        val w = WireWriter().uuid(agentId).uuid(UUID.randomUUID()).u32(serialNum).u8(wearables.size)
        for (entry in wearables) {
            w.uuid(entry.itemId).uuid(entry.assetId).u8(entry.wearableType.code and 0xFF)
        }
        return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true)
    }

    @Test
    fun `RlvaEngine separates bare detach self-lock from global remattach per-point locks and addattach locks`() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val hudId = UUID.randomUUID()

        // Bare @detach=n is a self-lock scoped ONLY to collarId.
        val _ = rlva.processCommand(collarId, "Collar", "@detach=n")
        assertTrue(rlva.isObjectDetachLocked(collarId))
        assertFalse(rlva.isObjectDetachLocked(hudId))
        assertFalse(rlva.canDetach(objectIds = listOf(collarId)))
        assertTrue("Bare @detach=n must not lock unrelated objects", rlva.canDetach(objectIds = listOf(hudId)))
        assertTrue("Bare @detach=n must not act as global detach lock", rlva.canDetach())
        assertTrue("Bare @detach=n must not lock unrelated attachment points", rlva.canDetach("chest"))

        // Per-point @remattach:chest=n and @detach:neck=n lock only those points.
        val _ = rlva.processCommand(collarId, "Collar", "@remattach:Chest=n,detach:Neck=n")
        assertFalse(rlva.canDetach("chest"))
        assertFalse(rlva.canDetach("neck"))
        assertTrue(rlva.canDetach("left hand"))
        assertFalse(rlva.canRemoveAttach("chest"))
        assertTrue(rlva.canRemoveAttach("left hand"))

        // Global @remattach=n blocks all manual detaches.
        val _ = rlva.processCommand(collarId, "Collar", "@remattach=n")
        assertFalse(rlva.canDetach())
        assertFalse(rlva.canDetach("left hand"))
        assertFalse(rlva.canRemoveAttach())

        // Attachment add/wear locks are independent of clothing locks.
        rlva.clearAll()
        val _ = rlva.processCommand(collarId, "Collar", "@addoutfit=n")
        assertFalse(rlva.canAddOutfit())
        assertTrue(rlva.canRemoveOutfit())
        assertTrue(rlva.canAddAttach())
        assertTrue(rlva.canDefaultWear())

        rlva.clearAll()
        val _ = rlva.processCommand(collarId, "Collar", "@addattach:Right Hand=n,attach:Chest=n,defaultwear=n")
        assertTrue(rlva.canAddOutfit())
        assertTrue(rlva.canRemoveOutfit())
        assertTrue(rlva.canAddAttach())
        assertFalse(rlva.canAddAttach("right hand"))
        assertFalse(rlva.canAddAttach("chest"))
        assertTrue(rlva.canAddAttach("left hand"))
        assertFalse(rlva.canDefaultWear())

        val _ = rlva.processCommand(collarId, "Collar", "@addattach=n")
        assertFalse(rlva.canAddAttach())
        assertFalse(rlva.canAddAttach("left hand"))
        assertTrue(rlva.canAddOutfit())

        // Disabled RLVa always permits everything (opt-in guarantee).
        rlva.enabled = false
        assertTrue(rlva.canDetach(objectIds = listOf(collarId)))
        assertTrue(rlva.canAddAttach("right hand"))
        assertTrue(rlva.canDefaultWear())
        assertFalse(rlva.isObjectDetachLocked(collarId))
    }

    @Test
    fun `self-locked collar blocks only its own detachment across inventory scene detachAll and outfit replace`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val collarChildFullId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudFullId = UUID.randomUUID()
        val watchItemId = UUID.randomUUID()
        val watchFullId = UUID.randomUUID()
        val newHatItemId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(InventoryFolder(outfitId, rootId, "Casual Outfit", -1, 1)),
                    ),
                )
                sim.inject(
                    simAgentWearablesUpdate(
                        sim.agent,
                        serialNum = 1L,
                        wearables = emptyList(),
                    ),
                )
                val collarItem = InventoryItem(collarItemId, rootId, "RLV Collar", 6, 6, "", UUID.randomUUID())
                val hudItem = InventoryItem(hudItemId, rootId, "Combat HUD", 6, 6, "", UUID.randomUUID())
                val watchItem = InventoryItem(watchItemId, rootId, "Wrist Watch", 6, 6, "", UUID.randomUUID())
                val newHatItem = InventoryItem(newHatItemId, outfitId, "Sun Hat", 6, 6, "", UUID.randomUUID())
                val collarLink = InventoryItem(UUID.randomUUID(), cofId, "RLV Collar", ViewerSession.AT_LINK, 6, "", collarItemId)
                val hudLink = InventoryItem(UUID.randomUUID(), cofId, "Combat HUD", ViewerSession.AT_LINK, 6, "", hudItemId)
                val watchLink = InventoryItem(UUID.randomUUID(), cofId, "Wrist Watch", ViewerSession.AT_LINK, 6, "", watchItemId)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(collarItem, hudItem, watchItem),
                        cofId to listOf(collarLink, hudLink, watchLink),
                        outfitId to listOf(newHatItem),
                    ),
                    loaded = setOf(rootId, cofId, outfitId),
                )

                val selfLocalId = 100L
                val collarLocalId = 200L
                val collarChildLocalId = 201L
                val hudLocalId = 300L
                val watchLocalId = 400L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = collarLocalId,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 39, // Neck
                        attachItemId = collarItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = collarChildLocalId,
                        fullId = collarChildFullId,
                        parentId = collarLocalId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = hudLocalId,
                        fullId = hudFullId,
                        parentId = selfLocalId,
                        attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        attachItemId = hudItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = watchLocalId,
                        fullId = watchFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 5, // Left Hand
                        attachItemId = watchItemId,
                    ),
                )

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(collarFullId, "RLV Collar", "@detach=n")

                // 1. Self-locked collar cannot be detached by inventory ID, scene root ID, or linkset child ID.
                assertTrue(session.detachInventoryItemResult(collarItemId) is OutfitActionResult.BlockedByRlva)
                assertTrue(session.detachWornObjectResult(collarLocalId) is OutfitActionResult.BlockedByRlva)
                assertTrue(session.detachWornObjectResult(collarChildLocalId) is OutfitActionResult.BlockedByRlva)

                // 2. Unrelated HUD can still be detached freely.
                val hudDetach = session.detachWornObjectResult(hudLocalId)
                assertTrue("Unrelated HUD must be detachable while collar has @detach=n, got $hudDetach", hudDetach.isSuccess)
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(hudLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "HUD killed") {
                    if (it.get(hudLocalId) == null) Unit else null
                }
                val _ = session.inventory.awaitState(what = "HUD link removed from COF") { inv ->
                    inv.items[cofId].orEmpty().none { it.assetId == hudItemId }
                }

                // 3. detachAllAttachmentsResult does NOT abort early; it detaches unlocked watch and skips only locked collar.
                val detachAllRes = session.detachAllAttachmentsResult(includeHuds = true)
                assertTrue("detachAllAttachmentsResult must detach unlocked watch, got $detachAllRes", detachAllRes is OutfitActionResult.Success)
                val ok = detachAllRes as OutfitActionResult.Success
                assertEquals(1, ok.itemCount)
                assertTrue("Expected 1 locked by RLVa in detail: ${ok.detail}", ok.detail?.contains("1 locked by RLVa") == true)

                // 4. wearOutfitFolderResult(replace = true) keeps self-locked collar while applying new outfit attachment.
                val outfitRes = session.wearOutfitFolderResult(outfitId, replace = true)
                assertTrue("Outfit replace must succeed while keeping locked collar, got $outfitRes", outfitRes is OutfitActionResult.Success)
                val detachedItemIds = sim.receivedPackets
                    .filter { it.first == Msg.DetachAttachmentIntoInv }
                    .map { (_, body) ->
                        val r = app.linkpoint.core.net.WireReader(body)
                        r.uuid() // agentId
                        r.uuid() // itemId
                    }
                    .toSet()
                assertFalse(
                    "Locked collar must not receive DetachAttachmentIntoInv during outfit replace",
                    collarItemId in detachedItemIds,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `clothing and attachment locks are enforced independently across removeAllClothes attach and outfit paths`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attOutfitId = UUID.randomUUID()
        val clothOutfitId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val newShirtId = UUID.randomUUID()
        val ringId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(
                            InventoryFolder(attOutfitId, rootId, "Attachments Only", -1, 1),
                            InventoryFolder(clothOutfitId, rootId, "Clothes Only", -1, 1),
                        ),
                    ),
                )
                sim.inject(
                    simAgentWearablesUpdate(
                        sim.agent,
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeId, UUID.randomUUID(), "Shape"),
                            WornWearable(WearableType.SHIRT, shirtId, UUID.randomUUID(), "Old Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "2 worn wearables") { it.size == 2 }

                val ringItem = InventoryItem(ringId, attOutfitId, "Ring", 6, 6, "", UUID.randomUUID())
                val newShirtItem = InventoryItem(
                    id = newShirtId,
                    parentId = clothOutfitId,
                    name = "New Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                )
                setInventory(
                    session,
                    items = mapOf(
                        cofId to emptyList(),
                        attOutfitId to listOf(ringItem),
                        clothOutfitId to listOf(newShirtItem),
                    ),
                    loaded = setOf(rootId, cofId, attOutfitId, clothOutfitId),
                )

                session.setRlvaEnabled(true)
                val controller = UUID.randomUUID()

                // 1. @addoutfit=n blocks adding clothing, allows removeAllClothesResult, allows attaching objects & attachment-only outfits.
                val _ = session.rlva.processCommand(controller, "Controller", "@addoutfit=n")
                assertFalse("Adding clothing must be blocked by @addoutfit=n", session.wearItem(newShirtItem))
                assertTrue("Attaching object must succeed under @addoutfit=n", session.attachInventoryItem(ringItem, attachmentPt = 6, add = true))
                assertTrue("World attach must succeed under @addoutfit=n", session.attachWorldObject(localId = 555L, attachmentPt = 6, add = true))
                val attFolderRes = session.wearFolderOutfitItemsResult(attOutfitId)
                assertTrue("Expected Success wearing attachment outfit folder, got $attFolderRes", attFolderRes is OutfitActionResult.Success)
                assertEquals(1, (attFolderRes as OutfitActionResult.Success).itemCount)
                assertTrue(session.wearOutfitFolderResult(attOutfitId, replace = false) is OutfitActionResult.Success)
                val stripRes = session.removeAllClothesResult()
                assertTrue("removeAllClothesResult must succeed under @addoutfit=n, got $stripRes", stripRes is OutfitActionResult.Success)
                assertFalse(WearableType.SHIRT in session.wornWearables.value)

                // 2. @addattach:right hand=n, @defaultwear=n, and @addattach=n block matching attachments without blocking clothing.
                val _ = session.rlva.processCommand(controller, "Controller", "@clear")
                val _ = session.rlva.processCommand(controller, "Controller", "@addattach:right hand=n,defaultwear=n")
                assertTrue(
                    "Right hand (pt 6) must be blocked by @addattach:right hand=n",
                    session.attachInventoryItemResult(ringItem, attachmentPt = 6, add = true) is OutfitActionResult.BlockedByRlva,
                )
                assertTrue(
                    "Default point (pt 0) must be blocked by @defaultwear=n",
                    session.attachInventoryItemResult(ringItem, attachmentPt = 0, add = true) is OutfitActionResult.BlockedByRlva,
                )
                assertFalse(
                    "World attach at pt 0 must be blocked by @defaultwear=n",
                    session.attachWorldObject(localId = 556L, attachmentPt = 0, add = true),
                )
                assertTrue(
                    "Left hand (pt 5) must still be allowed",
                    session.attachInventoryItemResult(ringItem, attachmentPt = 5, add = true).isSuccess,
                )
                assertTrue("Clothing wear must still succeed under attachment locks", session.wearItem(newShirtItem))
                val clothFolderRes = session.wearFolderOutfitItemsResult(clothOutfitId)
                assertTrue("Expected Success wearing clothing outfit folder, got $clothFolderRes", clothFolderRes is OutfitActionResult.Success)
                assertEquals(1, (clothFolderRes as OutfitActionResult.Success).itemCount)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `default point replace guards against defaultwear self-locks and point-locked worn attachments`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val hatItemId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val hatItem = InventoryItem(hatItemId, rootId, "New Hat", 6, 6, "", UUID.randomUUID())
                setInventory(session, items = mapOf(rootId to listOf(hatItem), cofId to emptyList()), loaded = setOf(rootId, cofId))

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 1, // Chest
                        attachItemId = collarItemId,
                    ),
                )

                session.setRlvaEnabled(true)

                // 1. Self-locked worn collar blocks default-point (0) replace in both inventory and world attach.
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@detach=n")
                assertTrue(
                    session.attachInventoryItemResult(hatItem, attachmentPt = 0, add = false) is OutfitActionResult.BlockedByRlva,
                )
                assertFalse(session.attachWorldObject(localId = 800L, attachmentPt = 0, add = false))
                // Add mode (add = true) at default point is still allowed when @defaultwear is not restricted.
                assertTrue(session.attachInventoryItemResult(hatItem, attachmentPt = 0, add = true).isSuccess)

                // 2. Point-locked worn attachment (@remattach:chest=n) blocks default-point (0) replace.
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@clear")
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@remattach:chest=n")
                assertTrue(
                    session.attachInventoryItemResult(hatItem, attachmentPt = 0, add = false) is OutfitActionResult.BlockedByRlva,
                )
                assertFalse(session.attachWorldObject(localId = 801L, attachmentPt = 0, add = false))

                // 3. Clearing locks allows default-point replace.
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@clear")
                assertTrue(session.attachInventoryItemResult(hatItem, attachmentPt = 0, add = false).isSuccess)
                assertTrue(session.attachWorldObject(localId = 802L, attachmentPt = 0, add = false))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `detaching renamed uncached attachment releases RLVa locks by attachItemId and shared detach enforces self-lock`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 50)
        val gearId = UUID(0, 51)
        val collarItemId = UUID(10, 1)
        val collarFullId = UUID(10, 100)
        val cuffItemId = UUID(10, 2)
        val cuffFullId = UUID(10, 200)

        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(gearId, rlvRootId, "Gear", typeDefault = -1),
            )
            extraFolderItems[gearId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = collarItemId,
                    parentId = gearId,
                    name = "Original Collar Name",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(20, 1),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = cuffItemId,
                    parentId = gearId,
                    name = "Uncached Cuff",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(20, 2),
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLV Gate", "pw", deviceId = "rlv-gate-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                session.setRlvaEnabled(true)

                val selfLocalId = 100L
                val collarLocalId = 500L
                val cuffLocalId = 501L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = session.selfId!!, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = collarLocalId,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 39, // Neck
                        attachItemId = collarItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = cuffLocalId,
                        fullId = cuffFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 5, // Left Hand
                        attachItemId = cuffItemId,
                    ),
                )

                // Self-lock collar via its in-world fullId; cuff owns @fly=n (no _objectProperties cached!).
                val _ = session.rlva.processCommand(collarFullId, "Renamed Collar In World", "@detach=n")
                val _ = session.rlva.processCommand(cuffFullId, "Renamed Cuff In World", "@fly=n")
                assertFalse(session.rlva.canFly())

                // 1. Scripted #RLV @detach:Gear=force must skip self-locked collar and detach unlocked cuff, releasing cuff's @fly=n!
                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@detach:Gear=force,getinvworn:Gear=301")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 301") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 301 }?.second
                }
                assertTrue("Detaching uncached cuff via #RLV must release its @fly=n lock by attachItemId", session.rlva.canFly())
                assertTrue("Self-locked collar must keep its @detach=n lock after #RLV detach", session.rlva.isObjectDetachLocked(collarFullId))

                // 2. Lift @detach=n on collar, add @sit=n, and detach by inventory itemId without cached ObjectProperties.
                val _ = session.rlva.processCommand(collarFullId, "Renamed Collar In World", "@detach=y,sit=n")
                assertFalse(session.rlva.canSit())
                assertTrue(session.detachInventoryItem(collarItemId))
                assertTrue("Detaching renamed/uncached collar by itemId must release @sit=n via attachItemId", session.rlva.canSit())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `attachable type allowlist accepts objects meshes and unloaded attachment links only`() {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val loadedObjId = UUID.randomUUID()
        val loadedMeshId = UUID.randomUUID()
        val loadedGestureId = UUID.randomUUID()
        val loadedShirtId = UUID.randomUUID()

        val loadedObj = InventoryItem(loadedObjId, rootId, "Loaded Object", 6, 6, "", UUID.randomUUID())
        val loadedMesh = InventoryItem(loadedMeshId, rootId, "Loaded Mesh", 49, 22, "", UUID.randomUUID())
        val loadedGesture = InventoryItem(loadedGestureId, rootId, "Wave Gesture", ViewerSession.AT_GESTURE, 20, "", UUID.randomUUID())
        val loadedShirt = InventoryItem(loadedShirtId, rootId, "Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)

        val loadedObjLink = InventoryItem(UUID.randomUUID(), cofId, "Loaded Object", ViewerSession.AT_LINK, 6, "", loadedObjId)
        val loadedMeshLink = InventoryItem(UUID.randomUUID(), cofId, "Loaded Mesh", ViewerSession.AT_LINK, 22, "", loadedMeshId)
        val unloadedObjLink = InventoryItem(UUID.randomUUID(), cofId, "Unloaded Object", ViewerSession.AT_LINK, 6, "", UUID.randomUUID())
        val unloadedAttachLink = InventoryItem(UUID.randomUUID(), cofId, "Unloaded Attachment", ViewerSession.AT_LINK, 17, "", UUID.randomUUID())
        val unloadedMeshLink = InventoryItem(UUID.randomUUID(), cofId, "Unloaded Mesh", ViewerSession.AT_LINK, 22, "", UUID.randomUUID())
        val loadedGestureLink = InventoryItem(UUID.randomUUID(), cofId, "Wave Gesture", ViewerSession.AT_LINK, 20, "", loadedGestureId)
        val unloadedGestureLink = InventoryItem(UUID.randomUUID(), cofId, "Dance Gesture", ViewerSession.AT_LINK, 20, "", UUID.randomUUID())
        val unresolvedUnknownLink = InventoryItem(UUID.randomUUID(), cofId, "Mystery Link", ViewerSession.AT_LINK, -1, "", UUID.randomUUID())
        val folderLink = InventoryItem(UUID.randomUUID(), cofId, "Base Outfit", ViewerSession.AT_LINK_FOLDER, 8, "", UUID.randomUUID())
        val shirtLink = InventoryItem(UUID.randomUUID(), cofId, "Shirt", ViewerSession.AT_LINK, 18, "", loadedShirtId)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = mapOf(
                rootId to listOf(loadedObj, loadedMesh, loadedGesture, loadedShirt),
                cofId to listOf(
                    loadedObjLink,
                    loadedMeshLink,
                    unloadedObjLink,
                    unloadedAttachLink,
                    unloadedMeshLink,
                    loadedGestureLink,
                    unloadedGestureLink,
                    unresolvedUnknownLink,
                    folderLink,
                    shirtLink,
                ),
            ),
            loaded = setOf(rootId, cofId),
        )

        assertTrue(InventoryState.isAttachableAssetType(6))
        assertTrue(InventoryState.isAttachableAssetType(49))
        assertFalse(InventoryState.isAttachableAssetType(ViewerSession.AT_GESTURE))
        assertFalse(InventoryState.isAttachableAssetType(ViewerSession.AT_LINK))
        assertFalse(InventoryState.isAttachableAssetType(ViewerSession.AT_LINK_FOLDER))
        assertFalse(InventoryState.isAttachableAssetType(5))
        assertFalse(InventoryState.isAttachableAssetType(13))

        assertTrue(inv.isAttachableItem(loadedObjLink))
        assertTrue(inv.isAttachableItem(loadedMeshLink))
        assertTrue(inv.isAttachableItem(unloadedObjLink))
        assertTrue(inv.isAttachableItem(unloadedAttachLink))
        assertTrue(inv.isAttachableItem(unloadedMeshLink))

        assertFalse(inv.isAttachableItem(loadedGestureLink))
        assertFalse(inv.isAttachableItem(unloadedGestureLink))
        assertFalse(inv.isAttachableItem(unresolvedUnknownLink))
        assertFalse(inv.isAttachableItem(folderLink))
        assertFalse(inv.isAttachableItem(shirtLink))
    }

    @Test
    fun `detachAllAttachmentsResult skips COF gestures and unresolved links while detaching attachables and scene objects`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()
        val loadedGestureId = UUID.randomUUID()
        val unloadedGestureId = UUID.randomUUID()
        val unresolvedLinkTargetId = UUID.randomUUID()
        val unloadedObjTargetId = UUID.randomUUID()
        val unloadedAttachTargetId = UUID.randomUUID()
        val unloadedMeshTargetId = UUID.randomUUID()
        val sceneOnlyAttachItemId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                sim.inject(
                    simAgentWearablesUpdate(
                        sim.agent,
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeId, UUID.randomUUID(), "Base Shape"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "1 worn wearable") { it.size == 1 }

                val loadedGestureItem = InventoryItem(loadedGestureId, rootId, "Wave", ViewerSession.AT_GESTURE, 20, "", UUID.randomUUID())
                val shapeLink = InventoryItem(UUID.randomUUID(), cofId, "Base Shape", ViewerSession.AT_LINK, 18, "", shapeId, flags = WearableType.SHAPE.code)
                val loadedGestureLink = InventoryItem(UUID.randomUUID(), cofId, "Wave", ViewerSession.AT_LINK, 20, "", loadedGestureId)
                val unloadedGestureLink = InventoryItem(UUID.randomUUID(), cofId, "Dance", ViewerSession.AT_LINK, 20, "", unloadedGestureId)
                val unresolvedUnknownLink = InventoryItem(UUID.randomUUID(), cofId, "Unknown Link", ViewerSession.AT_LINK, -1, "", unresolvedLinkTargetId)
                val unloadedObjLink = InventoryItem(UUID.randomUUID(), cofId, "Ring", ViewerSession.AT_LINK, 6, "", unloadedObjTargetId)
                val unloadedAttachLink = InventoryItem(UUID.randomUUID(), cofId, "Necklace", ViewerSession.AT_LINK, 17, "", unloadedAttachTargetId)
                val unloadedMeshLink = InventoryItem(UUID.randomUUID(), cofId, "Mesh Boots", ViewerSession.AT_LINK, 22, "", unloadedMeshTargetId)

                // Case 1: COF has only base wearable, active gestures, and unknown unresolved link -> NotWorn, zero packets.
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(loadedGestureItem),
                        cofId to listOf(shapeLink, loadedGestureLink, unloadedGestureLink, unresolvedUnknownLink),
                    ),
                    loaded = setOf(rootId, cofId),
                )

                val noAttachRes = session.detachAllAttachmentsResult(includeHuds = true)
                assertTrue("Expected NotWorn when only wearables and gestures are in COF, got $noAttachRes", noAttachRes is OutfitActionResult.NotWorn)
                assertTrue(
                    "No DetachAttachmentIntoInv packets should be sent for gestures or unresolved links",
                    sim.receivedPackets.none { it.first == Msg.DetachAttachmentIntoInv },
                )

                // Case 2: Direct detachInventoryItemResult on a known gesture (by COF link ID or target ID) returns UnsupportedItem and sends no packet.
                val detachByLink = session.detachInventoryItemResult(loadedGestureLink.id)
                assertTrue("Expected UnsupportedItem for gesture COF link, got $detachByLink", detachByLink is OutfitActionResult.UnsupportedItem)
                assertFalse(detachByLink.isSuccess)
                val detachByLoadedTarget = session.detachInventoryItemResult(loadedGestureId)
                assertTrue("Expected UnsupportedItem for loaded gesture target, got $detachByLoadedTarget", detachByLoadedTarget is OutfitActionResult.UnsupportedItem)
                val detachByUnloadedTarget = session.detachInventoryItemResult(unloadedGestureId)
                assertTrue("Expected UnsupportedItem for unloaded gesture target via COF link, got $detachByUnloadedTarget", detachByUnloadedTarget is OutfitActionResult.UnsupportedItem)
                assertTrue(
                    "No DetachAttachmentIntoInv packets should be sent when detaching gestures directly",
                    sim.receivedPackets.none { it.first == Msg.DetachAttachmentIntoInv },
                )
                assertTrue(
                    "Gesture COF links must remain intact after rejected detach",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == loadedGestureLink.id } &&
                        session.inventory.value.items[cofId].orEmpty().any { it.id == unloadedGestureLink.id },
                )

                // Case 3: COF has gestures + unknown link + unloaded object/attachment/mesh links + a live scene attachment with no COF link.
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(loadedGestureItem),
                        cofId to listOf(
                            shapeLink,
                            loadedGestureLink,
                            unloadedGestureLink,
                            unresolvedUnknownLink,
                            unloadedObjLink,
                            unloadedAttachLink,
                            unloadedMeshLink,
                        ),
                    ),
                    loaded = setOf(rootId, cofId),
                )
                val selfLocalId = 100L
                val sceneAttachLocalId = 505L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = sceneAttachLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 5,
                        attachItemId = sceneOnlyAttachItemId,
                    ),
                )

                val detachRes = session.detachAllAttachmentsResult(includeHuds = true)
                assertTrue("Expected Success detaching 3 COF attachables + 1 scene attachment, got $detachRes", detachRes is OutfitActionResult.Success)
                assertEquals(4, (detachRes as OutfitActionResult.Success).itemCount)

                sim.activitySignal.awaitCondition(what = "3 DetachAttachmentIntoInv and 1 ObjectDetach") {
                    sim.receivedPackets.count { it.first == Msg.DetachAttachmentIntoInv } == 3 &&
                        sim.receivedPackets.any { it.first == Msg.ObjectDetach }
                }
                val detachedInvIds = sim.receivedPackets
                    .filter { it.first == Msg.DetachAttachmentIntoInv }
                    .map { (_, body) ->
                        val r = app.linkpoint.core.net.WireReader(body)
                        val _ = r.uuid() // agentId
                        r.uuid() // itemId
                    }
                    .toSet()
                assertEquals(
                    setOf(unloadedObjTargetId, unloadedAttachTargetId, unloadedMeshTargetId),
                    detachedInvIds,
                )
                assertFalse("Loaded gesture must never be detached", loadedGestureId in detachedInvIds)
                assertFalse("Unloaded gesture must never be detached", unloadedGestureId in detachedInvIds)
                assertFalse("Unknown unresolved link must never be detached", unresolvedLinkTargetId in detachedInvIds)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `multi-prim HUD child prim RLVa detach lock is enforced across scene inventory replace detachAll and releases immediately on detach`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudRootFullId = UUID.randomUUID()
        val hudChildFullId = UUID.randomUUID()
        val hudGrandchildFullId = UUID.randomUUID()
        val replacementHudItemId = UUID.randomUUID()
        val watchItemId = UUID.randomUUID()
        val watchFullId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                sim.inject(
                    simAgentWearablesUpdate(
                        sim.agent,
                        serialNum = 1L,
                        wearables = emptyList(),
                    ),
                )
                val hudItem = InventoryItem(hudItemId, rootId, "Multi-Prim RLV HUD", 6, 6, "", UUID.randomUUID())
                val replacementHudItem = InventoryItem(replacementHudItemId, rootId, "Replacement HUD", 6, 6, "", UUID.randomUUID())
                val watchItem = InventoryItem(watchItemId, rootId, "Wrist Watch", 6, 6, "", UUID.randomUUID())
                val hudLink = InventoryItem(UUID.randomUUID(), cofId, "Multi-Prim RLV HUD", ViewerSession.AT_LINK, 6, "", hudItemId)
                val watchLink = InventoryItem(UUID.randomUUID(), cofId, "Wrist Watch", ViewerSession.AT_LINK, 6, "", watchItemId)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(hudItem, replacementHudItem, watchItem),
                        cofId to listOf(hudLink, watchLink),
                    ),
                    loaded = setOf(rootId, cofId),
                )

                val selfLocalId = 100L
                val hudRootLocalId = 300L
                val hudChildLocalId = 301L
                val hudGrandchildLocalId = 302L
                val watchLocalId = 400L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = hudRootLocalId,
                        fullId = hudRootFullId,
                        parentId = selfLocalId,
                        attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        attachItemId = hudItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = hudChildLocalId,
                        fullId = hudChildFullId,
                        parentId = hudRootLocalId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = hudGrandchildLocalId,
                        fullId = hudGrandchildFullId,
                        parentId = hudChildLocalId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = watchLocalId,
                        fullId = watchFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 5, // Left Hand
                        attachItemId = watchItemId,
                    ),
                )

                session.setRlvaEnabled(true)
                // HUD child prim (not root) owns @detach=n and @fly=n; grandchild owns @sit=n.
                val _ = session.rlva.processCommand(hudChildFullId, "HUD Child Script", "@detach=n,fly=n")
                val _ = session.rlva.processCommand(hudGrandchildFullId, "HUD Grandchild Script", "@sit=n")
                assertFalse(session.rlva.canFly())
                assertFalse(session.rlva.canSit())

                // 1. Scene detach by HUD root, child, or grandchild localId must be blocked.
                assertTrue(
                    "HUD root scene detach must be blocked by child prim @detach=n",
                    session.detachWornObjectResult(hudRootLocalId) is OutfitActionResult.BlockedByRlva,
                )
                assertTrue(
                    "HUD child scene detach must be blocked by child prim @detach=n",
                    session.detachWornObjectResult(hudChildLocalId) is OutfitActionResult.BlockedByRlva,
                )
                assertTrue(
                    "HUD grandchild scene detach must be blocked by sibling child prim @detach=n",
                    session.detachWornObjectResult(hudGrandchildLocalId) is OutfitActionResult.BlockedByRlva,
                )

                // 2. Inventory detach by itemId or COF link ID must be blocked.
                assertTrue(
                    "HUD inventory item detach must be blocked by child prim @detach=n",
                    session.detachInventoryItemResult(hudItemId) is OutfitActionResult.BlockedByRlva,
                )
                assertTrue(
                    "HUD COF link detach must be blocked by child prim @detach=n",
                    session.detachInventoryItemResult(hudLink.id) is OutfitActionResult.BlockedByRlva,
                )

                // 3. Replacing on the same HUD attachment point or default point (0) must be blocked.
                assertTrue(
                    "Replacing locked multi-prim HUD on HUD_TOP_RIGHT must be blocked",
                    session.attachInventoryItemResult(
                        replacementHudItem,
                        attachmentPt = AttachmentPoint.HUD_TOP_RIGHT,
                        add = false,
                    ) is OutfitActionResult.BlockedByRlva,
                )
                assertTrue(
                    "Default-point replace must be blocked while HUD child prim holds @detach=n",
                    session.attachInventoryItemResult(
                        replacementHudItem,
                        attachmentPt = 0,
                        add = false,
                    ) is OutfitActionResult.BlockedByRlva,
                )

                // 4. detachAllAttachmentsResult(includeHuds = true) skips the locked HUD and detaches unlocked watch.
                val detachAllRes = session.detachAllAttachmentsResult(includeHuds = true)
                assertTrue("detachAllAttachmentsResult must detach unlocked watch, got $detachAllRes", detachAllRes is OutfitActionResult.Success)
                val ok = detachAllRes as OutfitActionResult.Success
                assertEquals(1, ok.itemCount)
                assertTrue("Expected 1 locked by RLVa in detail: ${ok.detail}", ok.detail?.contains("1 locked by RLVa") == true)
                assertFalse("HUD child prim @fly=n must remain active while HUD is still worn", session.rlva.canFly())

                // Additive attach on HUD_TOP_RIGHT must still be allowed while the locked HUD is worn.
                assertTrue(
                    "Additive attach on HUD_TOP_RIGHT must still be allowed",
                    session.attachInventoryItemResult(
                        replacementHudItem,
                        attachmentPt = AttachmentPoint.HUD_TOP_RIGHT,
                        add = true,
                    ).isSuccess,
                )

                // 5. Lift @detach=n and detach by scene root: child and grandchild restrictions must release immediately.
                val _ = session.rlva.processCommand(hudChildFullId, "HUD Child Script", "@detach=y")
                val sceneDetachRes = session.detachWornObjectResult(hudRootLocalId)
                assertTrue("Unlocked multi-prim HUD must detach by scene root, got $sceneDetachRes", sceneDetachRes.isSuccess)
                assertTrue("HUD child prim @fly=n must release immediately on scene detach", session.rlva.canFly())
                assertTrue("HUD grandchild prim @sit=n must release immediately on scene detach", session.rlva.canSit())

                // 6. Re-apply child restrictions and detach via inventory itemId: child restrictions must release immediately.
                val _ = session.rlva.processCommand(hudChildFullId, "HUD Child Script", "@fly=n")
                val _ = session.rlva.processCommand(hudGrandchildFullId, "HUD Grandchild Script", "@sit=n")
                assertFalse(session.rlva.canFly())
                assertFalse(session.rlva.canSit())
                val invDetachRes = session.detachInventoryItemResult(hudItemId)
                assertTrue("Unlocked multi-prim HUD must detach by inventory itemId, got $invDetachRes", invDetachRes.isSuccess)
                assertTrue("HUD child prim @fly=n must release immediately on inventory detach", session.rlva.canFly())
                assertTrue("HUD grandchild prim @sit=n must release immediately on inventory detach", session.rlva.canSit())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun decodeSingleAttachPackets(sim: MiniSim): List<Pair<UUID, Int>> = sim.receivedPackets
        .filter { it.first == Msg.RezSingleAttachmentFromInv }
        .map { (_, body) ->
            val r = WireReader(body)
            val _ = r.uuid() // agentId
            val _ = r.uuid() // sessionId
            val itemId = r.uuid()
            val _ = r.uuid() // ownerId
            val attachmentPt = r.u8()
            itemId to attachmentPt
        }

    private fun decodeMultipleAttachPackets(sim: MiniSim): List<Pair<UUID, Int>> = sim.receivedPackets
        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
        .flatMap { (_, body) ->
            val r = WireReader(body)
            val _ = r.uuid() // agentId
            val _ = r.uuid() // sessionId
            val _ = r.uuid() // compoundMsgId
            val _ = r.u8() // totalObjects
            val _ = r.bool() // firstDetachAll
            val count = r.u8()
            buildList(count) {
                repeat(count) {
                    val itemId = r.uuid()
                    val _ = r.uuid() // ownerId
                    val attachmentPt = r.u8()
                    val _ = r.u32() // itemFlags
                    val _ = r.u32() // groupMask
                    val _ = r.u32() // everyoneMask
                    val _ = r.u32() // nextOwnerMask
                    val _ = r.str1() // name
                    val _ = r.str1() // description
                    add(itemId to attachmentPt)
                }
            }
        }

    @Test
    fun `AttachmentRlvaGate resolves known points internally and preserves opt-in guarantee`() {
        val rlva = RlvaEngine(enabled = false)
        val tracker = WornAttachmentTracker()
        val scene = app.linkpoint.core.scene.SceneStore()
        val selfId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val ringItemId = UUID.randomUUID()
        val watchItemId = UUID.randomUUID()
        val unknownItemId = UUID.randomUUID()
        val worldObjFullId = UUID.randomUUID()

        var selfProviderCalls = 0
        var invProviderCalls = 0
        var attachedProviderCalls = 0
        var expandCalls = 0

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = {
                selfProviderCalls++
                selfId
            },
            inventoryProvider = {
                invProviderCalls++
                InventoryState()
            },
            attachedItemIdsProvider = {
                attachedProviderCalls++
                setOf(collarItemId)
            },
            expandAttachmentItemIds = {
                expandCalls++
                it
            },
        )

        // Opt-in guarantee: disabled RLVa returns Allowed immediately with zero provider/scene traversal.
        assertTrue(
            gate.canAttachInventoryItem(
                ringItemId,
                ringItemId,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
            ).isAllowed,
        )
        assertTrue(
            gate.canAttachWorldObject(
                localId = 600L,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
            ).isAllowed,
        )
        assertTrue(gate.canAttachSharedItem("Gear", listOf(ringItemId), replaceExisting = true).isAllowed)
        assertEquals(0, selfProviderCalls)
        assertEquals(0, invProviderCalls)
        assertEquals(0, attachedProviderCalls)
        assertEquals(0, expandCalls)

        // Populate scene and tracker: locked collar on Neck (39), known ring on Right Hand (6), known watch on Left Hand (5).
        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = collarFullId,
                parentId = selfLocalId,
                attachmentPoint = 39, // Neck
                attachItemId = collarItemId,
            ),
        )
        val worldRing = SimObject(
            localId = 600L,
            fullId = worldObjFullId,
            attachmentPoint = 6, // Right Hand
        )
        scene.putForTest(worldRing)
        tracker.recordFallback(ringItemId, 6) // Right Hand
        tracker.recordFallback(watchItemId, 5) // Left Hand

        rlva.enabled = true
        val _ = rlva.processCommand(collarFullId, "Collar", "@detach=n,addattach:right hand=n,defaultwear=n")

        // Known-point items on locked Right Hand (6) are blocked even when requesting default point.
        assertFalse(
            gate.canAttachInventoryItem(
                ringItemId,
                ringItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertFalse(
            gate.canAttachWorldObject(
                localId = 600L,
                worldObj = worldRing,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertFalse(gate.canAttachSharedItem("Gear", listOf(ringItemId), replaceExisting = false).isAllowed)

        // Known-point item on unlocked Left Hand (5) is NOT blocked by @defaultwear=n or unrelated collar @detach=n.
        assertTrue(
            gate.canAttachInventoryItem(
                watchItemId,
                watchItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertTrue(
            gate.canAttachInventoryItem(
                watchItemId,
                watchItemId,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
            ).isAllowed,
        )
        assertTrue(gate.canAttachSharedItem("Gear", listOf(watchItemId), replaceExisting = true).isAllowed)

        // Re-attaching the self-locked collar itself with replaceExisting=true succeeds (own aliases excluded).
        assertTrue(gate.canAttachSharedItem("Gear", listOf(collarItemId), replaceExisting = true).isAllowed)

        // Truly unknown-point item still falls back to point 0: blocked by @defaultwear=n and hasUnresolvableReplaceLock.
        assertFalse(
            gate.canAttachInventoryItem(
                unknownItemId,
                unknownItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        val _ = rlva.processCommand(collarFullId, "Collar", "@defaultwear=y")
        assertTrue(
            gate.canAttachInventoryItem(
                unknownItemId,
                unknownItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertFalse(
            gate.canAttachInventoryItem(
                unknownItemId,
                unknownItemId,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
            ).isAllowed,
        )
        assertFalse(gate.canAttachSharedItem("Gear", listOf(unknownItemId), replaceExisting = true).isAllowed)
    }

    @Test
    fun `inventory and world object attach resolve known points before evaluating RLVa locks`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val rightRingItemId = UUID.randomUUID()
        val leftWatchItemId = UUID.randomUUID()
        val unknownHatItemId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val rightRing = InventoryItem(rightRingItemId, rootId, "Right Ring", 6, 6, "", UUID.randomUUID())
                val leftWatch = InventoryItem(leftWatchItemId, rootId, "Left Watch", 6, 6, "", UUID.randomUUID())
                val unknownHat = InventoryItem(unknownHatItemId, rootId, "Unknown Hat", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(rightRing, leftWatch, unknownHat), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                val selfLocalId = 100L
                val worldRightLocalId = 700L
                val worldLeftLocalId = 701L
                val worldUnknownLocalId = 702L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 39, // Neck
                        attachItemId = collarItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = worldRightLocalId,
                        fullId = UUID.randomUUID(),
                        attachmentPoint = 6, // Right Hand
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = worldLeftLocalId,
                        fullId = UUID.randomUUID(),
                        attachmentPoint = 1, // Chest (unlocked; separate from Left Hand so it doesn't displace leftWatch)
                    ),
                )

                // Record known points for rightRing (pt 6) and leftWatch (pt 5) before enabling RLVa.
                assertTrue(session.attachInventoryItemResult(rightRing, attachmentPt = 6, add = true).isSuccess)
                assertTrue(session.attachInventoryItemResult(leftWatch, attachmentPt = 5, add = true).isSuccess)

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@detach=n,addattach:right hand=n,defaultwear=n")

                // 1. Known-point item/world-object on locked Right Hand (pt 6) is blocked even when requested with pt 0.
                assertTrue(
                    "Known-point inventory item on locked Right Hand must be blocked at pt 0",
                    session.attachInventoryItemResult(rightRing, attachmentPt = 0, add = true) is OutfitActionResult.BlockedByRlva,
                )
                assertFalse(
                    "Known-point world object on locked Right Hand must be blocked at pt 0",
                    session.attachWorldObject(localId = worldRightLocalId, attachmentPt = 0, add = true),
                )

                // 2. Known-point item/world-object on unlocked Left Hand (pt 5) is allowed under @defaultwear=n and unrelated collar @detach=n.
                assertTrue(
                    "Known-point inventory replace on unlocked Left Hand must succeed while collar is self-locked",
                    session.attachInventoryItemResult(leftWatch, attachmentPt = 0, add = false).isSuccess,
                )
                assertTrue(
                    "Known-point world object replace on unlocked Left Hand must succeed while collar is self-locked",
                    session.attachWorldObject(localId = worldLeftLocalId, attachmentPt = 0, add = false),
                )

                // 3. Also verify with unrelated point lock (@remattach:neck=n) instead of self-lock.
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@clear")
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@remattach:neck=n,attach:right hand=n")
                assertTrue(
                    "Known-point inventory item on @attach:right hand=n slot must be blocked at pt 0",
                    session.attachInventoryItemResult(rightRing, attachmentPt = 0, add = true) is OutfitActionResult.BlockedByRlva,
                )
                assertFalse(
                    "Known-point world object on @attach:right hand=n slot must be blocked at pt 0",
                    session.attachWorldObject(localId = worldRightLocalId, attachmentPt = 0, add = true),
                )
                assertTrue(
                    "Known-point inventory replace on unlocked Left Hand must succeed while Neck is point-locked",
                    session.attachInventoryItemResult(leftWatch, attachmentPt = 0, add = false).isSuccess,
                )
                assertTrue(
                    "Known-point world object replace on unlocked Left Hand must succeed while Neck is point-locked",
                    session.attachWorldObject(localId = worldLeftLocalId, attachmentPt = 0, add = false),
                )

                // 4. Truly unknown-point item/world-object still enforces hasUnresolvableReplaceLock and @defaultwear=n.
                assertTrue(
                    "Unknown-point inventory replace must remain blocked when Neck is point-locked",
                    session.attachInventoryItemResult(unknownHat, attachmentPt = 0, add = false) is OutfitActionResult.BlockedByRlva,
                )
                assertFalse(
                    "Unknown-point world object replace must remain blocked when Neck is point-locked",
                    session.attachWorldObject(localId = worldUnknownLocalId, attachmentPt = 0, add = false),
                )
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@defaultwear=n")
                assertTrue(
                    "Unknown-point inventory add must remain blocked by @defaultwear=n",
                    session.attachInventoryItemResult(unknownHat, attachmentPt = 0, add = true) is OutfitActionResult.BlockedByRlva,
                )
                assertFalse(
                    "Unknown-point world object add must remain blocked by @defaultwear=n",
                    session.attachWorldObject(localId = worldUnknownLocalId, attachmentPt = 0, add = true),
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `wearOutfitFolderResult and wearFolderOutfitItemsResult evaluate per-item resolved attachment points`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val rightGloveId = UUID.randomUUID()
        val leftGloveId = UUID.randomUUID()
        val unknownBadgeId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(InventoryFolder(outfitId, rootId, "Mixed Outfit", -1, 1)),
                    ),
                )
                sim.inject(simAgentWearablesUpdate(sim.agent, serialNum = 1L, wearables = emptyList()))

                val rightGlove = InventoryItem(rightGloveId, outfitId, "Right Glove", 6, 6, "", UUID.randomUUID())
                val leftGlove = InventoryItem(leftGloveId, outfitId, "Left Glove", 6, 6, "", UUID.randomUUID())
                val unknownBadge = InventoryItem(unknownBadgeId, outfitId, "Mystery Badge", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(
                        cofId to emptyList(),
                        outfitId to listOf(rightGlove, leftGlove, unknownBadge),
                    ),
                    loaded = setOf(rootId, cofId, outfitId),
                )

                // Teach tracker known points for rightGlove (Right Hand = 6) and leftGlove (Left Hand = 5)
                // without leaving them currently worn so batch outfit/folder attach will rez unworn items.
                session.attachmentStateReconciler.tracker.recordFallback(rightGloveId, 6)
                session.attachmentStateReconciler.tracker.recordFallback(leftGloveId, 5)
                sim.receivedPackets.clear()

                session.setRlvaEnabled(true)
                val controller = UUID.randomUUID()
                val _ = session.rlva.processCommand(controller, "Controller", "@addattach:right hand=n")

                // 1. wearOutfitFolderResult blocks only rightGlove and still attaches leftGlove and unknownBadge.
                val outfitRes = session.wearOutfitFolderResult(outfitId, replace = false)
                assertTrue("Expected Success wearing allowed items in outfit, got $outfitRes", outfitRes is OutfitActionResult.Success)
                sim.activitySignal.awaitCondition(what = "RezMultipleAttachmentsFromInv for outfit") {
                    sim.receivedPackets.any { it.first == Msg.RezMultipleAttachmentsFromInv }
                }
                val outfitAttachedIds = decodeMultipleAttachPackets(sim).map { it.first }.toSet()
                assertEquals(setOf(leftGloveId, unknownBadgeId), outfitAttachedIds)
                assertFalse("Locked rightGlove must not be attached by wearOutfitFolderResult", rightGloveId in outfitAttachedIds)

                // 2. wearFolderOutfitItemsResult blocks only rightGlove and still attaches leftGlove and unknownBadge.
                session.attachmentStateReconciler.recordDetach(setOf(leftGloveId, unknownBadgeId), recordOptimisticCofRemoval = false)
                session.attachmentStateReconciler.tracker.recordFallback(leftGloveId, 5)
                sim.receivedPackets.clear()
                val folderRes = session.wearFolderOutfitItemsResult(outfitId)
                assertTrue("Expected Success wearing allowed folder items, got $folderRes", folderRes is OutfitActionResult.Success)
                assertEquals(2, (folderRes as OutfitActionResult.Success).itemCount)
                sim.activitySignal.awaitCondition(what = "RezMultipleAttachmentsFromInv for folder items") {
                    sim.receivedPackets.any { it.first == Msg.RezMultipleAttachmentsFromInv }
                }
                val folderAttachedIds = decodeMultipleAttachPackets(sim).map { it.first }.toSet()
                assertEquals(setOf(leftGloveId, unknownBadgeId), folderAttachedIds)
                assertFalse("Locked rightGlove must not be attached by wearFolderOutfitItemsResult", rightGloveId in folderAttachedIds)

                // 3. Under @defaultwear=n, only unknownBadge is blocked while known-point rightGlove and leftGlove are allowed.
                session.attachmentStateReconciler.recordDetach(setOf(leftGloveId, unknownBadgeId), recordOptimisticCofRemoval = false)
                session.attachmentStateReconciler.tracker.recordFallback(leftGloveId, 5)
                val _ = session.rlva.processCommand(controller, "Controller", "@clear")
                val _ = session.rlva.processCommand(controller, "Controller", "@defaultwear=n")
                sim.receivedPackets.clear()
                val defaultWearRes = session.wearOutfitFolderResult(outfitId, replace = false)
                assertTrue("Expected Success for known-point items under @defaultwear=n, got $defaultWearRes", defaultWearRes is OutfitActionResult.Success)
                sim.activitySignal.awaitCondition(what = "RezMultipleAttachmentsFromInv under @defaultwear=n") {
                    sim.receivedPackets.any { it.first == Msg.RezMultipleAttachmentsFromInv }
                }
                val knownAttachedIds = decodeMultipleAttachPackets(sim).map { it.first }.toSet()
                assertEquals(setOf(rightGloveId, leftGloveId), knownAttachedIds)
                assertFalse("Unknown-point badge must be blocked by @defaultwear=n", unknownBadgeId in knownAttachedIds)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `RLV shared attach resolves known points excludes self-lock aliases and honors replaceExisting for multi-item unknown-point batches`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val mixedFolderId = UUID.randomUUID()
        val collarFolderId = UUID.randomUUID()
        val unknownMultiFolderId = UUID.randomUUID()

        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val rightItemId = UUID.randomUUID()
        val leftItemId = UUID.randomUUID()
        val unknownOneId = UUID.randomUUID()
        val unknownTwoId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(
                            InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                            InventoryFolder(mixedFolderId, rlvRootId, "Mixed", -1, 1),
                            InventoryFolder(collarFolderId, rlvRootId, "Collar", -1, 1),
                            InventoryFolder(unknownMultiFolderId, rlvRootId, "UnknownMulti", -1, 1),
                        ),
                    ),
                )
                sim.inject(simAgentWearablesUpdate(sim.agent, serialNum = 1L, wearables = emptyList()))

                val collarItem = InventoryItem(collarItemId, collarFolderId, "Self-Locked Collar", 6, 6, "", UUID.randomUUID())
                val rightItem = InventoryItem(rightItemId, mixedFolderId, "Right Cuffs", 6, 6, "", UUID.randomUUID())
                val leftItem = InventoryItem(leftItemId, mixedFolderId, "Left Cuffs", 6, 6, "", UUID.randomUUID())
                val unknownOne = InventoryItem(unknownOneId, unknownMultiFolderId, "Unknown One", 6, 6, "", UUID.randomUUID())
                val unknownTwo = InventoryItem(unknownTwoId, unknownMultiFolderId, "Unknown Two", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(
                        cofId to emptyList(),
                        mixedFolderId to listOf(rightItem, leftItem),
                        collarFolderId to listOf(collarItem),
                        unknownMultiFolderId to listOf(unknownOne, unknownTwo),
                    ),
                    loaded = setOf(rootId, cofId, rlvRootId, mixedFolderId, collarFolderId, unknownMultiFolderId),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 39, // Neck
                        attachItemId = collarItemId,
                    ),
                )

                // Teach known points for rightItem (Right Hand = 6) and leftItem (Left Hand = 5).
                assertTrue(session.attachInventoryItemResult(rightItem, attachmentPt = 6, add = true).isSuccess)
                assertTrue(session.attachInventoryItemResult(leftItem, attachmentPt = 5, add = true).isSuccess)
                sim.activitySignal.awaitCondition(what = "initial teaching RezSingleAttachmentFromInv packets") {
                    val sent = decodeSingleAttachPackets(sim)
                    sent.any { it.first == rightItemId } && sent.any { it.first == leftItemId }
                }
                sim.receivedPackets.clear()

                session.setRlvaEnabled(true)
                val relayId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@detach=n,addattach:right hand=n")

                // 1. @attach:Mixed=force (replaceExisting = true) blocks rightItem (pt 6 locked) and attaches leftItem (pt 5 unlocked) despite self-locked collar on Neck.
                sim.sendOwnerSay(relayId, "Relay", "@attach:Mixed=force")
                sim.activitySignal.awaitCondition(what = "RezSingleAttachmentFromInv for leftItem") {
                    decodeSingleAttachPackets(sim).any { it.first == leftItemId }
                }
                val mixedSent = decodeSingleAttachPackets(sim)
                assertEquals(listOf(leftItemId to 5), mixedSent)

                // 2. Re-attaching self-locked collar via @attach:Collar=force (replaceExisting = true) succeeds because own aliases are excluded.
                sim.receivedPackets.clear()
                sim.sendOwnerSay(relayId, "Relay", "@attach:Collar=force")
                sim.activitySignal.awaitCondition(what = "RezSingleAttachmentFromInv for collarItem") {
                    decodeSingleAttachPackets(sim).any { it.first == collarItemId }
                }
                val collarSent = decodeSingleAttachPackets(sim)
                assertEquals(listOf(collarItemId to 39), collarSent)

                // 3. Clear collar lock and verify multi-item unknown-point @attach:UnknownMulti=force sends ATTACHMENT_ADD_FLAG so batch items do not displace each other.
                val _ = session.rlva.processCommand(collarFullId, "Collar", "@clear")
                sim.receivedPackets.clear()
                sim.sendOwnerSay(relayId, "Relay", "@attach:UnknownMulti=force")
                sim.activitySignal.awaitCondition(what = "RezMultipleAttachmentsFromInv for UnknownMulti replace") {
                    sim.receivedPackets.any { it.first == Msg.RezMultipleAttachmentsFromInv }
                }
                val replaceMulti = decodeMultipleAttachPackets(sim)
                assertEquals(
                    setOf(unknownOneId to Messages.ATTACHMENT_ADD_FLAG, unknownTwoId to Messages.ATTACHMENT_ADD_FLAG),
                    replaceMulti.toSet(),
                )

                // 4. Verify multi-item unknown-point @attachover:UnknownMulti=force still sends ATTACHMENT_ADD_FLAG.
                sim.receivedPackets.clear()
                sim.sendOwnerSay(relayId, "Relay", "@attachover:UnknownMulti=force")
                sim.activitySignal.awaitCondition(what = "RezMultipleAttachmentsFromInv for UnknownMulti add") {
                    sim.receivedPackets.any { it.first == Msg.RezMultipleAttachmentsFromInv }
                }
                val addMulti = decodeMultipleAttachPackets(sim)
                assertEquals(
                    setOf(unknownOneId to Messages.ATTACHMENT_ADD_FLAG, unknownTwoId to Messages.ATTACHMENT_ADD_FLAG),
                    addMulti.toSet(),
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `RlvaEngine per-target lock queries ignore global manual locks and preserve opt-in guarantee`() {
        val rlva = RlvaEngine()
        val collarId = UUID.randomUUID()

        // Opt-in guarantee: disabled engine always allows.
        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@addattach=n,defaultwear=n,addoutfit=n,remoutfit=n,addattach:chest=n,attach:spine=n,addoutfit:shirt=n,remoutfit:tattoo=n",
        )
        assertTrue(rlva.canAddAttachPoint("chest"))
        assertTrue(rlva.canAddAttachPoint("spine"))
        assertTrue(rlva.canAddOutfitLayer("shirt"))
        assertTrue(rlva.canRemoveOutfitLayer("tattoo"))

        rlva.enabled = true
        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@addattach=n,defaultwear=n,addoutfit=n,remoutfit=n",
        )
        // Global manual locks still block existing manual queries.
        assertFalse(rlva.canAddAttach())
        assertFalse(rlva.canAddAttach("chest"))
        assertFalse(rlva.canDefaultWear())
        assertFalse(rlva.canAddOutfit())
        assertFalse(rlva.canAddOutfit("shirt"))
        assertFalse(rlva.canRemoveOutfit())
        assertFalse(rlva.canRemoveOutfit("tattoo"))

        // Per-target queries ignore global manual locks when no per-target lock is set.
        assertTrue(rlva.canAddAttachPoint("chest"))
        assertTrue(rlva.canAddAttachPoint("spine"))
        assertTrue(rlva.canAddAttachPoint(""))
        assertTrue(rlva.canAddOutfitLayer("shirt"))
        assertTrue(rlva.canAddOutfitLayer(""))
        assertTrue(rlva.canRemoveOutfitLayer("tattoo"))
        assertTrue(rlva.canRemoveOutfitLayer(""))

        // Per-target locks block matching targets case-insensitively while leaving other targets unlocked.
        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@addattach:chest=n,attach:spine=n,addoutfit:shirt=n,remoutfit:tattoo=n",
        )
        assertFalse(rlva.canAddAttachPoint("chest"))
        assertFalse(rlva.canAddAttachPoint("Chest"))
        assertFalse(rlva.canAddAttachPoint("spine"))
        assertTrue(rlva.canAddAttachPoint("pelvis"))

        assertFalse(rlva.canAddOutfitLayer("shirt"))
        assertFalse(rlva.canAddOutfitLayer("Shirt"))
        assertTrue(rlva.canAddOutfitLayer("pants"))

        assertFalse(rlva.canRemoveOutfitLayer("tattoo"))
        assertFalse(rlva.canRemoveOutfitLayer("Tattoo"))
        assertTrue(rlva.canRemoveOutfitLayer("jacket"))
    }

    @Test
    fun `AttachmentRlvaGate canAttachSharedItem bypasses global attach locks while enforcing folder point and self locks`() {
        val rlva = RlvaEngine()
        val tracker = WornAttachmentTracker()
        val scene = app.linkpoint.core.scene.SceneStore()
        val selfId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val chestItemId = UUID.randomUUID()
        val spineItemId = UUID.randomUUID()
        val pelvisItemId = UUID.randomUUID()
        val unknownItemId = UUID.randomUUID()

        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = collarFullId,
                parentId = selfLocalId,
                attachmentPoint = 39, // Neck
                attachItemId = collarItemId,
            ),
        )
        tracker.recordFallback(chestItemId, 1) // Chest
        tracker.recordFallback(spineItemId, 9) // Spine
        tracker.recordFallback(pelvisItemId, 10) // Pelvis

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { InventoryState() },
            attachedItemIdsProvider = { setOf(collarItemId) },
        )

        rlva.enabled = true
        val _ = rlva.processCommand(collarFullId, "Collar", "@addattach=n,defaultwear=n,remattach=n")

        // Manual attach paths remain blocked by global @addattach=n and @defaultwear=n.
        assertFalse(gate.canAttach(attachmentPt = 1, add = true).isAllowed)
        assertFalse(gate.canAttach(attachmentPt = 0, add = true).isAllowed)
        assertFalse(
            gate.canAttachInventoryItem(
                pelvisItemId,
                pelvisItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertFalse(
            gate.canAttachInventoryItem(
                unknownItemId,
                unknownItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )

        // Scripted #RLV attach bypasses global @addattach=n, @defaultwear=n, and @remattach=n when unlocked.
        assertTrue(gate.canAttach(attachmentPt = 1, add = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canAttach(attachmentPt = 0, add = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(pelvisItemId), replaceExisting = true).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = false).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = true).isAllowed)

        // Per-point locks (@addattach:<point>=n, @attach:<point>=n, @detach:<point>=n) still block scripted #RLV attach.
        val _ = rlva.processCommand(collarFullId, "Collar", "@addattach:chest=n,attach:spine=n,detach:pelvis=n")
        assertFalse(gate.canAttachSharedItem("Outfits/Formal", listOf(chestItemId), replaceExisting = false).isAllowed)
        assertFalse(gate.canAttachSharedItem("Outfits/Formal", listOf(spineItemId), replaceExisting = false).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(pelvisItemId), replaceExisting = false).isAllowed)
        assertFalse(gate.canAttachSharedItem("Outfits/Formal", listOf(pelvisItemId), replaceExisting = true).isAllowed)

        // Explicit folder locks (@attach:<folder>=n) block both USER and SCRIPT origins,
        // while manual @sharedwear=n blocks USER origin and allows SCRIPT origin.
        val _ = rlva.processCommand(collarFullId, "Collar", "@attach:Outfits/Locked=n")
        assertFalse(gate.canAttachSharedItem("Outfits/Locked", listOf(unknownItemId), replaceExisting = false).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = false).isAllowed)
        val _ = rlva.processCommand(collarFullId, "Collar", "@sharedwear=n")
        assertFalse(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = false, origin = RlvaMutationOrigin.USER).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = false).isAllowed)
        val _ = rlva.processCommand(collarFullId, "Collar", "@sharedwear=y")

        // Per-object @detach=n self-lock blocks unresolvable default-point replace on unknownItemId.
        val _ = rlva.processCommand(collarFullId, "Collar", "@detach=n")
        assertFalse(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = true).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(unknownItemId), replaceExisting = false).isAllowed)
    }

    @Test
    fun `AttachmentRlvaGate canDetachSceneObject respects RlvaMutationOrigin under global self and per-point locks`() {
        val rlva = RlvaEngine()
        val tracker = WornAttachmentTracker()
        val scene = app.linkpoint.core.scene.SceneStore()
        val selfId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val collarChildFullId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val chestFullId = UUID.randomUUID()
        val chestItemId = UUID.randomUUID()
        val spineFullId = UUID.randomUUID()
        val spineItemId = UUID.randomUUID()
        val handFullId = UUID.randomUUID()
        val handItemId = UUID.randomUUID()

        val selfLocalId = 100L
        val collarLocalId = 200L
        val collarChildLocalId = 201L
        val chestLocalId = 202L
        val spineLocalId = 203L
        val handLocalId = 204L

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = collarLocalId,
                fullId = collarFullId,
                parentId = selfLocalId,
                attachmentPoint = 39, // Neck
                attachItemId = collarItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = collarChildLocalId,
                fullId = collarChildFullId,
                parentId = collarLocalId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = chestLocalId,
                fullId = chestFullId,
                parentId = selfLocalId,
                attachmentPoint = 1, // Chest
                attachItemId = chestItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = spineLocalId,
                fullId = spineFullId,
                parentId = selfLocalId,
                attachmentPoint = 9, // Spine
                attachItemId = spineItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = handLocalId,
                fullId = handFullId,
                parentId = selfLocalId,
                attachmentPoint = 6, // Right Hand
                attachItemId = handItemId,
            ),
        )

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { InventoryState() },
            attachedItemIdsProvider = { setOf(collarItemId, chestItemId, spineItemId, handItemId) },
        )

        // Opt-in guarantee: disabled engine always allows regardless of origin.
        assertTrue(gate.canDetachSceneObject(handLocalId).isAllowed)
        assertTrue(gate.canDetachSceneObject(handLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)

        rlva.enabled = true
        val _ = rlva.processCommand(collarFullId, "Collar", "@remattach=n")

        // Global @remattach=n blocks default (USER) calls and is bypassed for SCRIPT origin.
        assertFalse(gate.canDetachSceneObject(handLocalId).isAllowed)
        assertFalse(gate.canDetachSceneObject(handLocalId, origin = RlvaMutationOrigin.USER).isAllowed)
        assertTrue(gate.canDetachSceneObject(handLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canDetachSceneObject(chestLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canDetachSceneObject(spineLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)

        // Per-object @detach=n and per-point @remattach:<point>=n / @detach:<point>=n remain enforced
        // even for SCRIPT origin.
        val _ = rlva.processCommand(collarFullId, "Collar", "@detach=n,remattach:chest=n,detach:spine=n")
        assertFalse(gate.canDetachSceneObject(collarLocalId, origin = RlvaMutationOrigin.USER).isAllowed)
        assertFalse(gate.canDetachSceneObject(collarLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertFalse(gate.canDetachSceneObject(collarChildLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)

        assertFalse(gate.canDetachSceneObject(chestLocalId, origin = RlvaMutationOrigin.USER).isAllowed)
        assertFalse(gate.canDetachSceneObject(chestLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)

        assertFalse(gate.canDetachSceneObject(spineLocalId, origin = RlvaMutationOrigin.USER).isAllowed)
        assertFalse(gate.canDetachSceneObject(spineLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)

        // Unrelated unlocked attachment stays allowed for SCRIPT origin and blocked for USER.
        assertFalse(gate.canDetachSceneObject(handLocalId, origin = RlvaMutationOrigin.USER).isAllowed)
        assertTrue(gate.canDetachSceneObject(handLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)

        // Disabling RLVa restores immediate allow for all locks.
        rlva.enabled = false
        assertTrue(gate.canDetachSceneObject(collarLocalId, origin = RlvaMutationOrigin.USER).isAllowed)
        assertTrue(gate.canDetachSceneObject(chestLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
    }

    @Test
    fun `single-item #RLV attach sends resolved ownerId flags and permission masks for known and unknown points`() = runBlocking {
        data class DecodedSingleRez(
            val itemId: UUID,
            val ownerId: UUID,
            val attachmentPt: Int,
            val itemFlags: Long,
            val groupMask: Long,
            val everyoneMask: Long,
            val nextOwnerMask: Long,
            val name: String,
            val description: String,
        )

        fun decodeFullSingleAttachPackets(sim: MiniSim): List<DecodedSingleRez> = sim.receivedPackets
            .filter { it.first == Msg.RezSingleAttachmentFromInv }
            .map { (_, body) ->
                val r = WireReader(body)
                r.uuid() // AgentID
                r.uuid() // SessionID
                DecodedSingleRez(
                    itemId = r.uuid(),
                    ownerId = r.uuid(),
                    attachmentPt = r.u8(),
                    itemFlags = r.u32(),
                    groupMask = r.u32(),
                    everyoneMask = r.u32(),
                    nextOwnerMask = r.u32(),
                    name = r.str1(),
                    description = r.str1(),
                )
            }

        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val knownFolderId = UUID.randomUUID()
        val unknownFolderId = UUID.randomUUID()
        val nullOwnerFolderId = UUID.randomUUID()

        val knownOwnerId = UUID.randomUUID()
        val unknownOwnerId = UUID.randomUUID()
        val knownItemId = UUID.randomUUID()
        val unknownItemId = UUID.randomUUID()
        val nullOwnerItemId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))

                val knownItem = InventoryItem(
                    id = knownItemId,
                    parentId = knownFolderId,
                    name = "Known Bracelet",
                    assetType = 6,
                    invType = 6,
                    description = "Known bracelet desc",
                    assetId = UUID.randomUUID(),
                    flags = 0x1234,
                    ownerId = knownOwnerId,
                    groupMask = 0x0000A001L,
                    everyoneMask = 0x0000B002L,
                    nextOwnerMask = 0x0008C003L,
                )
                val unknownItem = InventoryItem(
                    id = unknownItemId,
                    parentId = unknownFolderId,
                    name = "Unknown Hat",
                    assetType = 6,
                    invType = 6,
                    description = "Unknown hat desc",
                    assetId = UUID.randomUUID(),
                    flags = 0x5678,
                    ownerId = unknownOwnerId,
                    groupMask = 0x0000D004L,
                    everyoneMask = 0x0000E005L,
                    nextOwnerMask = 0x0008F006L,
                )
                val nullOwnerItem = InventoryItem(
                    id = nullOwnerItemId,
                    parentId = nullOwnerFolderId,
                    name = "Fallback Owner Ring",
                    assetType = 6,
                    invType = 6,
                    description = "Null owner desc",
                    assetId = UUID.randomUUID(),
                    flags = 0x0042,
                    ownerId = Messages.NULL_UUID,
                    groupMask = 0x00001111L,
                    everyoneMask = 0x00002222L,
                    nextOwnerMask = 0x00003333L,
                )

                val inv = InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                        rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                        knownFolderId to InventoryFolder(knownFolderId, rlvRootId, "KnownSingle", -1, 1),
                        unknownFolderId to InventoryFolder(unknownFolderId, rlvRootId, "UnknownSingle", -1, 1),
                        nullOwnerFolderId to InventoryFolder(nullOwnerFolderId, rlvRootId, "NullOwnerSingle", -1, 1),
                    ),
                    items = mapOf(
                        rootId to emptyList(),
                        cofId to emptyList(),
                        rlvRootId to emptyList(),
                        knownFolderId to listOf(knownItem),
                        unknownFolderId to listOf(unknownItem),
                        nullOwnerFolderId to listOf(nullOwnerItem),
                    ),
                    loaded = setOf(rootId, cofId, rlvRootId, knownFolderId, unknownFolderId, nullOwnerFolderId),
                )
                val invField = ViewerSession::class.java.getDeclaredField("_inventory")
                invField.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>).value = inv

                // Teach known point (Left Hand = 5) for knownItem via manual attach before enabling RLVa.
                assertTrue(session.attachInventoryItem(knownItem, attachmentPt = 5, add = true))
                sim.activitySignal.awaitCondition(what = "seed manual attach packet") {
                    decodeFullSingleAttachPackets(sim).any { it.itemId == knownItemId }
                }
                val manualPkt = decodeFullSingleAttachPackets(sim).single { it.itemId == knownItemId }
                assertEquals(knownOwnerId, manualPkt.ownerId)
                assertEquals(0x1234L, manualPkt.itemFlags)
                assertEquals(0x0000A001L, manualPkt.groupMask)
                assertEquals(0x0000B002L, manualPkt.everyoneMask)
                assertEquals(0x0008C003L, manualPkt.nextOwnerMask)

                session.setRlvaEnabled(true)
                val relayId = UUID.randomUUID()
                // Also hold global manual attach locks to confirm scripted single-item #RLV attach succeeds.
                val _ = session.rlva.processCommand(relayId, "Relay", "@addattach=n,defaultwear=n")

                // 1. Known-point single-item #RLV attach.
                sim.receivedPackets.clear()
                sim.sendOwnerSay(relayId, "Relay", "@attachover:KnownSingle=force")
                sim.activitySignal.awaitCondition(what = "known-point #RLV RezSingleAttachmentFromInv") {
                    decodeFullSingleAttachPackets(sim).any { it.itemId == knownItemId }
                }
                val knownRlvaPkt = decodeFullSingleAttachPackets(sim).single { it.itemId == knownItemId }
                assertEquals(knownOwnerId, knownRlvaPkt.ownerId)
                assertEquals(5 or Messages.ATTACHMENT_ADD_FLAG, knownRlvaPkt.attachmentPt)
                assertEquals(0x1234L, knownRlvaPkt.itemFlags)
                assertEquals(0x0000A001L, knownRlvaPkt.groupMask)
                assertEquals(0x0000B002L, knownRlvaPkt.everyoneMask)
                assertEquals(0x0008C003L, knownRlvaPkt.nextOwnerMask)
                assertEquals("Known Bracelet", knownRlvaPkt.name)
                assertEquals("Known bracelet desc", knownRlvaPkt.description)

                // 2. Unknown-point single-item #RLV attach.
                sim.receivedPackets.clear()
                sim.sendOwnerSay(relayId, "Relay", "@attachover:UnknownSingle=force")
                sim.activitySignal.awaitCondition(what = "unknown-point #RLV RezSingleAttachmentFromInv") {
                    decodeFullSingleAttachPackets(sim).any { it.itemId == unknownItemId }
                }
                val unknownRlvaPkt = decodeFullSingleAttachPackets(sim).single { it.itemId == unknownItemId }
                assertEquals(unknownOwnerId, unknownRlvaPkt.ownerId)
                assertEquals(Messages.ATTACHMENT_ADD_FLAG, unknownRlvaPkt.attachmentPt)
                assertEquals(0x5678L, unknownRlvaPkt.itemFlags)
                assertEquals(0x0000D004L, unknownRlvaPkt.groupMask)
                assertEquals(0x0000E005L, unknownRlvaPkt.everyoneMask)
                assertEquals(0x0008F006L, unknownRlvaPkt.nextOwnerMask)
                assertEquals("Unknown Hat", unknownRlvaPkt.name)
                assertEquals("Unknown hat desc", unknownRlvaPkt.description)

                // 3. Unknown-point single-item #RLV attach with NULL_UUID owner falls back to agentId.
                sim.receivedPackets.clear()
                sim.sendOwnerSay(relayId, "Relay", "@attach:NullOwnerSingle=force")
                sim.activitySignal.awaitCondition(what = "null-owner #RLV RezSingleAttachmentFromInv") {
                    decodeFullSingleAttachPackets(sim).any { it.itemId == nullOwnerItemId }
                }
                val nullOwnerPkt = decodeFullSingleAttachPackets(sim).single { it.itemId == nullOwnerItemId }
                assertEquals(sim.agent, nullOwnerPkt.ownerId)
                assertEquals(0, nullOwnerPkt.attachmentPt)
                assertEquals(0x0042L, nullOwnerPkt.itemFlags)
                assertEquals(0x00001111L, nullOwnerPkt.groupMask)
                assertEquals(0x00002222L, nullOwnerPkt.everyoneMask)
                assertEquals(0x00003333L, nullOwnerPkt.nextOwnerMask)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `canAttachInventoryItem enforces detach locks when moving worn item and allows same-point re-attach`() {
        val rlva = RlvaEngine()
        val tracker = WornAttachmentTracker()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val unknownWornItemId = UUID.randomUUID()
        val relayId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = collarFullId,
                parentId = selfLocalId,
                attachmentPoint = 39, // Neck
                attachItemId = collarItemId,
            ),
        )

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { InventoryState() },
            attachedItemIdsProvider = { setOf(collarItemId, unknownWornItemId) },
        )

        rlva.enabled = true

        // 1. Per-object @detach=n self-lock blocks moving collar to a different point in both Add and Replace modes.
        val _ = rlva.processCommand(collarFullId, "Collar", "@detach=n")
        val selfLockAdd = gate.canAttachInventoryItem(
            collarItemId,
            collarItemId,
            intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
        )
        val selfLockReplace = gate.canAttachInventoryItem(
            collarItemId,
            collarItemId,
            intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(6),
        )
        assertTrue(selfLockAdd is AttachmentRlvaGate.Decision.Blocked)
        assertTrue(selfLockReplace is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(
            SessionNoticeReason.RlvaDetachLockedAttachmentRestricted,
            (selfLockAdd as AttachmentRlvaGate.Decision.Blocked).typedReason,
        )
        // Same-point re-attach (explicit Neck 39 or default point resolving to Neck 39) remains allowed.
        assertTrue(
            gate.canAttachInventoryItem(
                collarItemId,
                collarItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(39),
            ).isAllowed,
        )
        assertTrue(
            gate.canAttachInventoryItem(
                collarItemId,
                collarItemId,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(39),
            ).isAllowed,
        )
        assertTrue(
            gate.canAttachInventoryItem(
                collarItemId,
                collarItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertTrue(
            gate.canAttachInventoryItem(
                collarItemId,
                collarItemId,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
            ).isAllowed,
        )

        // 2. Per-point @detach:neck=n blocks moving collar off Neck in both Add and Replace modes.
        val _ = rlva.processCommand(collarFullId, "Collar", "@clear")
        val _ = rlva.processCommand(relayId, "Relay", "@detach:neck=n")
        val pointLockAdd = gate.canAttachInventoryItem(
            collarItemId,
            collarItemId,
            intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
        )
        val pointLockReplace = gate.canAttachInventoryItem(
            collarItemId,
            collarItemId,
            intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(6),
        )
        assertTrue(pointLockAdd is AttachmentRlvaGate.Decision.Blocked)
        assertTrue(pointLockReplace is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(
            SessionNoticeReason.RlvaDetachPointRestricted("neck"),
            (pointLockAdd as AttachmentRlvaGate.Decision.Blocked).typedReason,
        )
        // Same-point Add re-attach to Neck is allowed; Replace mode on Neck is still governed by @detach:neck=n.
        assertTrue(
            gate.canAttachInventoryItem(
                collarItemId,
                collarItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(39),
            ).isAllowed,
        )

        // 3. Global @remattach=n blocks moving collar off Neck for USER origin (bypassed for SCRIPT origin),
        // blocks explicit moves and replaces on worn items with unknown current point, and allows
        // explicit non-displacing default-point stacking (AddAtDefaultPoint).
        val _ = rlva.processCommand(relayId, "Relay", "@clear")
        val _ = rlva.processCommand(relayId, "Relay", "@remattach=n")
        val remAttachAdd = gate.canAttachInventoryItem(
            collarItemId,
            collarItemId,
            intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
        )
        val remAttachReplace = gate.canAttachInventoryItem(
            collarItemId,
            collarItemId,
            intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(6),
        )
        assertTrue(remAttachAdd is AttachmentRlvaGate.Decision.Blocked)
        assertTrue(remAttachReplace is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(
            SessionNoticeReason.RlvaDetachRestricted,
            (remAttachAdd as AttachmentRlvaGate.Decision.Blocked).typedReason,
        )
        assertTrue(
            gate.canAttachInventoryItem(
                collarItemId,
                collarItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
                origin = RlvaMutationOrigin.SCRIPT,
            ).isAllowed,
        )
        val unknownPtExplicitMove = gate.canAttachInventoryItem(
            unknownWornItemId,
            unknownWornItemId,
            intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
        )
        assertTrue(unknownPtExplicitMove is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(
            SessionNoticeReason.RlvaDetachRestricted,
            (unknownPtExplicitMove as AttachmentRlvaGate.Decision.Blocked).typedReason,
        )
        val unknownPtReplace = gate.canAttachInventoryItem(
            unknownWornItemId,
            unknownWornItemId,
            intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
        )
        assertTrue(unknownPtReplace is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(
            SessionNoticeReason.RlvaDetachRestricted,
            (unknownPtReplace as AttachmentRlvaGate.Decision.Blocked).typedReason,
        )
        // Explicit non-displacing default-point add skips detach checks when currentPt is null.
        assertTrue(
            gate.canAttachInventoryItem(
                unknownWornItemId,
                unknownWornItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        // Per-object @detach=n on unknown-point worn item: AddAtDefaultPoint still skips detach check,
        // while explicit move and replace remain blocked.
        val _ = rlva.processCommand(relayId, "Relay", "@clear")
        val _ = rlva.processCommand(unknownWornItemId, "Unknown Locked Collar", "@detach=n")
        assertTrue(
            gate.canAttachInventoryItem(
                unknownWornItemId,
                unknownWornItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertFalse(
            gate.canAttachInventoryItem(
                unknownWornItemId,
                unknownWornItemId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        assertFalse(
            gate.canAttachInventoryItem(
                unknownWornItemId,
                unknownWornItemId,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
            ).isAllowed,
        )
    }

    @Test
    fun `canAttachWorldObject enforces detach locks when moving worn scene object to different or unknown point`() {
        val rlva = RlvaEngine()
        val tracker = WornAttachmentTracker()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val collarFullId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val unknownWornFullId = UUID.randomUUID()
        val relayId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        val wornCollar = SimObject(
            localId = 200L,
            fullId = collarFullId,
            parentId = selfLocalId,
            attachmentPoint = 39, // Neck
            attachItemId = collarItemId,
        )
        val unknownPointWorn = SimObject(
            localId = 201L,
            fullId = unknownWornFullId,
            parentId = selfLocalId,
            attachmentPoint = 0,
        )
        scene.putForTest(wornCollar)
        scene.putForTest(unknownPointWorn)

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { InventoryState() },
            attachedItemIdsProvider = { setOf(collarItemId) },
        )

        rlva.enabled = true
        val _ = rlva.processCommand(collarFullId, "Collar", "@detach=n")

        // Moving detach-locked worn scene object to another point is blocked in both Add and Replace modes.
        assertFalse(
            gate.canAttachWorldObject(
                localId = 200L,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        assertFalse(
            gate.canAttachWorldObject(
                localId = 200L,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(6),
            ).isAllowed,
        )
        // Re-attaching to its current point (39 or default point) stays allowed.
        assertTrue(
            gate.canAttachWorldObject(
                localId = 200L,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(39),
            ).isAllowed,
        )
        assertTrue(
            gate.canAttachWorldObject(
                localId = 200L,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )

        // Worn scene object with unknown current point: explicit move and replace are blocked under @remattach=n,
        // while explicit non-displacing default-point add (AddAtDefaultPoint) is allowed.
        val _ = rlva.processCommand(relayId, "Relay", "@remattach=n")
        assertFalse(
            gate.canAttachWorldObject(
                localId = 201L,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        assertFalse(
            gate.canAttachWorldObject(
                localId = 201L,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(0),
            ).isAllowed,
        )
        assertTrue(
            gate.canAttachWorldObject(
                localId = 201L,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
    }

    @Test
    fun `attachInventoryItemResult blocks moving detach-locked worn item emits notice sends zero packets and exposes query helpers`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()

        MiniSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val collar = InventoryItem(collarItemId, rootId, "Locked Collar", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(collar), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )
                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 39, // Neck
                        attachItemId = collarItemId,
                    ),
                )

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(collarFullId, "Locked Collar", "@detach=n,addattach:chest=n")

                // Read-only query helpers report lock reasons without sending packets.
                assertEquals(
                    SessionNoticeReason.RlvaDetachLockedAttachmentRestricted,
                    session.queryRlvaDetachBlockReason(collar),
                )
                assertEquals(
                    SessionNoticeReason.RlvaDetachLockedAttachmentRestricted,
                    session.queryRlvaAttachInventoryItemBlockReason(collar, attachmentPt = 6, add = true),
                )
                assertEquals(
                    null,
                    session.queryRlvaAttachInventoryItemBlockReason(collar, attachmentPt = 39, add = true),
                )

                val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.first { it is ViewerNotice.Error }
                }
                sim.receivedPackets.clear()
                val result = session.attachInventoryItemResult(
                    item = collar,
                    attachmentPt = 6 or Messages.ATTACHMENT_ADD_FLAG,
                )
                assertTrue(
                    "Expected BlockedByRlva when moving detach-locked collar, got $result",
                    result is OutfitActionResult.BlockedByRlva,
                )
                assertTrue(
                    "Expected zero RezSingleAttachmentFromInv packets when blocked",
                    sim.receivedPackets.none { it.first == Msg.RezSingleAttachmentFromInv },
                )
                val emittedNotice = withTimeout(2_000) { noticeDeferred.await() } as ViewerNotice.Error
                assertEquals(
                    SessionNoticeReason.RlvaDetachLockedAttachmentRestricted,
                    emittedNotice.typedReason,
                )
            } finally {
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun `AttachmentRlvaGate enforces #RLV folder locks for manual attach detach wear and scene objects without blocking non-RLV items`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val outfitsId = UUID(0, 3)
        val formalId = UUID(0, 4)
        val regularFolderId = UUID(0, 5)
        val rlvShirtId = UUID(1, 1)
        val rlvCuffId = UUID(1, 2)
        val regularShirtId = UUID(1, 3)
        val regularCuffId = UUID(1, 4)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                formalId to InventoryFolder(formalId, outfitsId, "Formal", typeDefault = -1, version = 1),
                regularFolderId to InventoryFolder(regularFolderId, rootId, "Clothing", typeDefault = 5, version = 1),
            ),
            items = mapOf(
                formalId to listOf(
                    InventoryItem(rlvShirtId, formalId, "RLV Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 1), flags = 4),
                    InventoryItem(rlvCuffId, formalId, "RLV Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(2, 2)),
                ),
                regularFolderId to listOf(
                    InventoryItem(regularShirtId, regularFolderId, "Regular Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 3), flags = 4),
                    InventoryItem(regularCuffId, regularFolderId, "Regular Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(2, 4)),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, outfitsId, formalId, regularFolderId),
        )

        val selfId = UUID(9, 1)
        val scene = SceneStore()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR))
        val rlvCuffSceneObj = SimObject(
            localId = 10L,
            fullId = UUID(9, 10),
            parentId = 1L,
            attachmentPoint = 6,
            attachItemId = rlvCuffId,
        )
        scene.putForTest(rlvCuffSceneObj)

        val tracker = WornAttachmentTracker()
        tracker.recordFallback(rlvCuffId, 6)
        val rlva = RlvaEngine(enabled = false)
        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { setOf(rlvCuffId) },
        )
        val controllerId = UUID.randomUUID()

        // Opt-in guarantee: disabled RLVa allows everything immediately.
        rlva.processCommand(controllerId, "Collar", "@sharedwear=n,sharedunwear=n,attach=n")
        assertTrue(
            gate.canAttachInventoryItem(
                rlvCuffId,
                rlvCuffId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        assertTrue(gate.canDetachInventoryItem(rlvCuffId, rlvCuffId).isAllowed)
        assertTrue(gate.canDetachSceneObject(10L).isAllowed)
        assertTrue(gate.canWearWearable(WearableType.SHIRT, listOf(rlvShirtId)).isAllowed)
        assertTrue(gate.canRemoveWearable(WearableType.SHIRT, listOf(rlvShirtId)).isAllowed)

        // Enable RLVa and test @sharedwear=n, bare @attach=n, @attachall:<parent>=n, @attach:<exact>=n.
        rlva.enabled = true
        rlva.processCommand(controllerId, "Collar", "@attachall:Outfits=n")
        assertFalse(
            gate.canAttachInventoryItem(
                rlvCuffId,
                rlvCuffId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        assertFalse(gate.canWearWearable(WearableType.SHIRT, listOf(rlvShirtId)).isAllowed)
        // Non-#RLV items remain unaffected.
        assertTrue(
            gate.canAttachInventoryItem(
                regularCuffId,
                regularCuffId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        assertTrue(gate.canWearWearable(WearableType.SHIRT, listOf(regularShirtId)).isAllowed)

        // Bare @attach=n blocks #RLV items but not non-#RLV items.
        rlva.processCommand(controllerId, "Collar", "@attachall:Outfits=y,attach=n")
        assertFalse(
            gate.canAttachInventoryItem(
                rlvCuffId,
                rlvCuffId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        assertFalse(gate.canWearWearable(WearableType.SHIRT, listOf(rlvShirtId)).isAllowed)
        assertTrue(
            gate.canAttachInventoryItem(
                regularCuffId,
                regularCuffId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtPoint(6),
            ).isAllowed,
        )
        rlva.processCommand(controllerId, "Collar", "@attach=y")

        // @detachall:Outfits=n blocks manual detach, scene detach, wearable remove, and replacing a worn #RLV wearable.
        rlva.processCommand(controllerId, "Collar", "@detachall:Outfits=n")
        assertFalse(gate.canDetachInventoryItem(rlvCuffId, rlvCuffId).isAllowed)
        assertFalse(gate.canDetachSceneObject(10L).isAllowed)
        assertFalse(gate.canRemoveWearable(WearableType.SHIRT, listOf(rlvShirtId)).isAllowed)
        assertFalse(gate.canWearWearable(WearableType.SHIRT, listOf(regularShirtId), replacedItemIds = listOf(rlvShirtId)).isAllowed)
        // Non-#RLV detach stays allowed.
        assertTrue(gate.canDetachInventoryItem(regularCuffId, regularCuffId).isAllowed)
        assertTrue(gate.canRemoveWearable(WearableType.SHIRT, listOf(regularShirtId)).isAllowed)

        // Replacing attachment on point 6 is blocked when the displaced #RLV cuff is detach-locked.
        assertFalse(
            gate.canAttachInventoryItem(
                regularCuffId,
                regularCuffId,
                intent = AttachmentRlvaGate.AttachIntent.ReplaceAtPoint(6),
            ).isAllowed,
        )
    }

    @Test
    fun `AttachmentRlvaGate canModifyWearable enforces outfit and #RLV folder detach locks`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val outfitsId = UUID(0, 3)
        val formalId = UUID(0, 4)
        val regularFolderId = UUID(0, 5)
        val rlvShapeId = UUID(1, 10)
        val regularShapeId = UUID(1, 11)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                formalId to InventoryFolder(formalId, outfitsId, "Formal", typeDefault = -1, version = 1),
                regularFolderId to InventoryFolder(regularFolderId, rootId, "Body Parts", typeDefault = 13, version = 1),
            ),
            items = mapOf(
                formalId to listOf(
                    InventoryItem(rlvShapeId, formalId, "RLV Shape", assetType = 13, invType = 18, description = "", assetId = UUID(2, 10), flags = WearableType.SHAPE.code),
                ),
                regularFolderId to listOf(
                    InventoryItem(regularShapeId, regularFolderId, "Regular Shape", assetType = 13, invType = 18, description = "", assetId = UUID(2, 11), flags = WearableType.SHAPE.code),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, outfitsId, formalId, regularFolderId),
        )

        val rlva = RlvaEngine(enabled = false)
        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = SceneStore(),
            selfIdProvider = { UUID(9, 1) },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { emptySet() },
        )
        val controllerId = UUID.randomUUID()

        // Opt-in guarantee: disabled RLVa allows modification.
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Formal=n,remoutfit=n")
        assertTrue(gate.canModifyWearable(WearableType.SHAPE, listOf(rlvShapeId)).isAllowed)

        // Enable RLVa: exact folder detach lock blocks #RLV wearable but not non-#RLV wearable.
        rlva.enabled = true
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Formal=n")
        val exactBlocked = gate.canModifyWearable(WearableType.SHAPE, listOf(rlvShapeId))
        assertTrue("Expected Blocked for @detach:Outfits/Formal=n, got $exactBlocked", exactBlocked is AttachmentRlvaGate.Decision.Blocked)
        assertTrue(
            (exactBlocked as AttachmentRlvaGate.Decision.Blocked).typedReason is SessionNoticeReason.RlvaDetachSharedFolderRestricted,
        )
        assertTrue(gate.canModifyWearable(WearableType.SHAPE, listOf(regularShapeId)).isAllowed)

        // Recursive @detachall and global @sharedunwear also block #RLV wearable.
        val _ = rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Formal=y,detachall:Outfits=n")
        assertFalse(gate.canModifyWearable(WearableType.SHAPE, listOf(rlvShapeId)).isAllowed)
        assertTrue(gate.canModifyWearable(WearableType.SHAPE, listOf(regularShapeId)).isAllowed)

        val _ = rlva.processCommand(controllerId, "Collar", "@detachall:Outfits=y,sharedunwear=n")
        assertFalse(gate.canModifyWearable(WearableType.SHAPE, listOf(rlvShapeId)).isAllowed)
        assertTrue(gate.canModifyWearable(WearableType.SHAPE, listOf(regularShapeId)).isAllowed)

        // Global outfit locks block all wearables with RlvaOutfitRestricted.
        val _ = rlva.processCommand(controllerId, "Collar", "@sharedunwear=y,addoutfit=n")
        val outfitBlocked = gate.canModifyWearable(WearableType.SHAPE, listOf(regularShapeId))
        assertTrue(outfitBlocked is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaOutfitRestricted, (outfitBlocked as AttachmentRlvaGate.Decision.Blocked).typedReason)

        val _ = rlva.processCommand(controllerId, "Collar", "@addoutfit=y,remoutfit:shape=n")
        assertFalse(gate.canModifyWearable(WearableType.SHAPE, listOf(regularShapeId)).isAllowed)
        val _ = rlva.processCommand(controllerId, "Collar", "@remoutfit:shape=y")
        assertTrue(gate.canModifyWearable(WearableType.SHAPE, listOf(rlvShapeId)).isAllowed)
    }

    @Test
    fun `COF-only takeoff, folder unpack, try-on revert, Hypergrid remediation, and wearable saves enforce #RLV folder locks`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 70)
        val outfitsId = UUID(0, 71)
        val lockedFolderId = UUID(0, 72)
        val attachBlockedFolderId = UUID(0, 73)
        val regularClothingId = UUID(0, 74)
        val regularUnpackId = UUID(0, 75)
        val suitcaseId = UUID(0, 76)

        val lockedShirtId = UUID(71, 1)
        val lockedShapeId = UUID(71, 2)
        val lockedPantsId = UUID(71, 3)
        val lockedAlpha1Id = UUID(71, 4)
        val lockedAlpha2Id = UUID(71, 5)
        val attachBlockedJacketId = UUID(71, 6)
        val regularShapeId = UUID(71, 7)

        val cofLockedShirtLinkId = UUID(72, 1)
        val cofLockedShapeLinkId = UUID(72, 2)
        val cofLockedPantsLinkId = UUID(72, 3)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(lockedFolderId, outfitsId, "Locked", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(attachBlockedFolderId, outfitsId, "AttachBlocked", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(regularClothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(regularUnpackId, MockGrid.INV_ROOT, "UnpackBox", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(suitcaseId, MockGrid.INV_ROOT, "My Suitcase", typeDefault = ViewerSession.FT_SUITCASE)

            extraFolderItems[lockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedShirtId, lockedFolderId, "Locked Shirt", assetType = 5, invType = 18, assetId = UUID(73, 1), flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(lockedShapeId, lockedFolderId, "Locked Shape", assetType = 13, invType = 18, assetId = UUID(73, 2), flags = WearableType.SHAPE.code),
                MockGrid.MockInventoryItemSpec(lockedPantsId, lockedFolderId, "Locked Pants", assetType = 5, invType = 18, assetId = UUID(73, 3), flags = WearableType.PANTS.code),
                MockGrid.MockInventoryItemSpec(lockedAlpha1Id, lockedFolderId, "Locked Alpha 1", assetType = 5, invType = 18, assetId = UUID(73, 4), flags = WearableType.ALPHA.code),
                MockGrid.MockInventoryItemSpec(lockedAlpha2Id, lockedFolderId, "Locked Alpha 2", assetType = 5, invType = 18, assetId = UUID(73, 5), flags = WearableType.ALPHA.code),
            )
            extraFolderItems[attachBlockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(attachBlockedJacketId, attachBlockedFolderId, "Blocked Jacket", assetType = 5, invType = 18, assetId = UUID(73, 6), flags = WearableType.JACKET.code),
            )
            extraFolderItems[regularUnpackId] = listOf(
                MockGrid.MockInventoryItemSpec(regularShapeId, regularUnpackId, "Regular Shape", assetType = 13, invType = 18, assetId = UUID(73, 7), flags = WearableType.SHAPE.code),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(cofLockedShirtLinkId, cofId, "Locked Shirt", assetType = ViewerSession.AT_LINK, invType = 18, assetId = lockedShirtId, flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(cofLockedShapeLinkId, cofId, "Locked Shape", assetType = ViewerSession.AT_LINK, invType = 18, assetId = lockedShapeId, flags = WearableType.SHAPE.code),
                MockGrid.MockInventoryItemSpec(cofLockedPantsLinkId, cofId, "Locked Pants", assetType = ViewerSession.AT_LINK, invType = 18, assetId = lockedPantsId, flags = WearableType.PANTS.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-six-flows-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(outfitsId)
                session.fetchInventoryFolder(lockedFolderId)
                session.fetchInventoryFolder(attachBlockedFolderId)
                session.fetchInventoryFolder(regularUnpackId)
                session.fetchInventoryFolder(suitcaseId)

                val controllerId = UUID.randomUUID()

                // 1) COF-only single-item takeoff fallback: wornWearablesStore does NOT contain lockedShirtId, only COF has it.
                session.wornWearablesStore.seedForTest(emptyMap(), syncedFromServer = true)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Locked=n")
                val cofBlocked = session.takeOffWearableItemResult(lockedShirtId)
                assertTrue("Expected COF-only takeoff to be blocked by #RLV folder lock, got $cofBlocked", cofBlocked is OutfitActionResult.BlockedByRlva)
                assertTrue(
                    "COF link must remain intact when COF-only takeoff is blocked",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == cofLockedShirtLinkId },
                )

                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Locked=y")
                val cofUnlocked = session.takeOffWearableItemResult(lockedShirtId)
                assertTrue("Expected COF-only takeoff to succeed when unlocked, got $cofUnlocked", cofUnlocked.isSuccess)

                // 2) Folder unpack & wear (prepareFolderOutfitItems): blocks @attach:<folder>=n and displacing #RLV detach-locked wearable.
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, lockedShapeId, UUID(73, 2), "Locked Shape")),
                    ),
                    syncedFromServer = true,
                )
                val _ = session.rlva.processCommand(controllerId, "Collar", "@attach:Outfits/AttachBlocked=n,detachall:Outfits=n")
                val unpackAttachBlocked = session.wearFolderOutfitItemsResult(attachBlockedFolderId)
                assertTrue("Expected folder unpack of @attach-locked wearable to be blocked, got $unpackAttachBlocked", unpackAttachBlocked is OutfitActionResult.BlockedByRlva)
                assertTrue(session.wornWearables.value[WearableType.JACKET].isNullOrEmpty())

                val unpackDisplaceBlocked = session.wearFolderOutfitItemsResult(regularUnpackId)
                assertTrue("Expected folder unpack displacing #RLV-locked shape to be blocked, got $unpackDisplaceBlocked", unpackDisplaceBlocked is OutfitActionResult.BlockedByRlva)
                assertEquals(listOf(lockedShapeId), session.wornWearables.value[WearableType.SHAPE]?.map { it.itemId })

                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val unpackAttachUnlocked = session.wearFolderOutfitItemsResult(attachBlockedFolderId)
                assertTrue("Expected folder unpack to succeed when unlocked, got $unpackAttachUnlocked", unpackAttachUnlocked.isSuccess)
                assertEquals(listOf(attachBlockedJacketId), session.wornWearables.value[WearableType.JACKET]?.map { it.itemId })
                val unpackDisplaceUnlocked = session.wearFolderOutfitItemsResult(regularUnpackId)
                assertTrue("Expected folder unpack displacement to succeed when unlocked, got $unpackDisplaceUnlocked", unpackDisplaceUnlocked.isSuccess)
                assertEquals(listOf(regularShapeId), session.wornWearables.value[WearableType.SHAPE]?.map { it.itemId })

                // 3) Try-on snapshot revert: blocks #RLV detach-locked removal, #RLV attach-locked restore, and #RLV detach-locked reorder.
                val baseline = TryOnOutfitSnapshot(
                    capturedAtMs = 1_000L,
                    baseOutfitFolderId = null,
                    cofTargetIds = emptySet(),
                    wearableOrderDescriptions = emptyMap(),
                    wearablesBySlot = mapOf(
                        WearableType.JACKET to listOf(WornWearable(WearableType.JACKET, attachBlockedJacketId, UUID(73, 6), "Blocked Jacket")),
                        WearableType.ALPHA to listOf(
                            WornWearable(WearableType.ALPHA, lockedAlpha1Id, UUID(73, 4), "Locked Alpha 1"),
                            WornWearable(WearableType.ALPHA, lockedAlpha2Id, UUID(73, 5), "Locked Alpha 2"),
                        ),
                    ),
                    attachmentsByItemId = emptyMap(),
                )
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.PANTS to listOf(WornWearable(WearableType.PANTS, lockedPantsId, UUID(73, 3), "Locked Pants")),
                        WearableType.ALPHA to listOf(
                            WornWearable(WearableType.ALPHA, lockedAlpha2Id, UUID(73, 5), "Locked Alpha 2"),
                            WornWearable(WearableType.ALPHA, lockedAlpha1Id, UUID(73, 4), "Locked Alpha 1"),
                        ),
                    ),
                    syncedFromServer = true,
                )
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Locked=n,attach:Outfits/AttachBlocked=n")
                val revertBlocked = session.revertToTryOnSnapshotResult(baseline)
                val blockedTypes = revertBlocked.blockedSlots.mapNotNull { it.wearableType }.toSet()
                assertEquals(setOf(WearableType.PANTS, WearableType.JACKET, WearableType.ALPHA), blockedTypes)
                assertEquals(listOf(lockedPantsId), session.wornWearables.value[WearableType.PANTS]?.map { it.itemId })
                assertTrue(session.wornWearables.value[WearableType.JACKET].isNullOrEmpty())
                assertEquals(listOf(lockedAlpha2Id, lockedAlpha1Id), session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId })

                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val revertUnlocked = session.revertToTryOnSnapshotResult(baseline)
                assertTrue("Expected zero blocked slots after clearing folder locks, got ${revertUnlocked.blockedSlots}", revertUnlocked.blockedSlots.isEmpty())
                assertTrue(session.wornWearables.value[WearableType.PANTS].isNullOrEmpty())
                assertEquals(listOf(attachBlockedJacketId), session.wornWearables.value[WearableType.JACKET]?.map { it.itemId })
                assertEquals(listOf(lockedAlpha1Id, lockedAlpha2Id), session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId })

                // 4) Hypergrid remediation: marks #RLV detach-locked wearable as skippedByRlva = true.
                val curInv = session.inventory.value
                val exportPermMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER or ObjectPermissionsLogic.PERM_EXPORT
                val updatedLockedItems = curInv.items[lockedFolderId].orEmpty().map {
                    it.copy(ownerMask = exportPermMask, baseMask = exportPermMask)
                }
                session._inventory.value = curInv.copy(
                    items = curInv.items + (lockedFolderId to updatedLockedItems),
                )
                session._gridCapabilityProfile.value = GridCapabilityProfile(platform = GridPlatform.OPENSIM)
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, lockedShapeId, UUID(73, 2), "Locked Shape")),
                        WearableType.PANTS to listOf(WornWearable(WearableType.PANTS, lockedPantsId, UUID(73, 3), "Locked Pants")),
                    ),
                    syncedFromServer = true,
                )
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Outfits/Locked=n")
                val hgResult = session.remediateCurrentOutfitForHypergridAsync("hg.osgrid.org:80")
                assertTrue(
                    "Expected #RLV folder-locked wearables to be skipped by RLVa in Hypergrid remediation, got $hgResult",
                    hgResult.skippedRlvaCount >= 2 &&
                        hgResult.itemResults.any { it.sourceItemId == lockedAlpha1Id && it.skippedByRlva } &&
                        hgResult.itemResults.any { it.sourceItemId == lockedAlpha2Id && it.skippedByRlva },
                )

                // 5) Wearable & shape saves: canSaveWearableInPlace, saveWearableInPlace, saveWearableAsCopy, saveAndSyncShape, saveWornShapeAs.
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, lockedShapeId, UUID(73, 2), "Locked Shape")),
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, lockedShirtId, UUID(73, 1), "Locked Shirt")),
                    ),
                    syncedFromServer = true,
                )
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertTrue("Expected unlocked #RLV shirt to be saveable in place", session.canSaveWearableInPlace(WearableType.SHIRT))

                val _ = session.rlva.processCommand(controllerId, "Collar", "@sharedunwear=n")
                assertFalse("Expected @sharedunwear=n to block canSaveWearableInPlace", session.canSaveWearableInPlace(WearableType.SHIRT))

                val saveInPlaceError = runCatching {
                    session.saveWearableInPlace(WearableType.SHIRT, LLWearable.createDefault(WearableType.SHIRT, "Locked Shirt"))
                }.exceptionOrNull()
                assertTrue("Expected saveWearableInPlace to throw IllegalStateException under #RLV lock, got $saveInPlaceError", saveInPlaceError is IllegalStateException)

                val saveCopyError = runCatching {
                    session.saveWearableAsCopy(WearableType.SHIRT, LLWearable.createDefault(WearableType.SHIRT, "Locked Shirt"), "Copy Shirt")
                }.exceptionOrNull()
                assertTrue("Expected saveWearableAsCopy to throw IllegalStateException under #RLV lock, got $saveCopyError", saveCopyError is IllegalStateException)

                assertFalse("Expected saveAndSyncShape to return false under #RLV lock", session.saveAndSyncShape(VisualParams.defaultParams(), saveAsNew = false))
                val shapeSyncFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertEquals(AppearanceSyncFailureReason.RlvaShapeRestricted, shapeSyncFailed?.failureReason)

                val saveShapeAsResult = session.saveWornShapeAs("Copy Shape", VisualParams.defaultParams())
                assertTrue("Expected saveWornShapeAs to return BlockedByRlva under #RLV lock, got $saveShapeAsResult", saveShapeAsResult is ShapeSaveResult.BlockedByRlva)

                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertTrue("Expected canSaveWearableInPlace to return true after clearing locks", session.canSaveWearableInPlace(WearableType.SHIRT))

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `AttachmentRlvaGate distinguishes USER and SCRIPT origins across sharedwear sharedunwear unshared and explicit folder locks`() {
        val rlva = RlvaEngine(enabled = true)
        val tracker = WornAttachmentTracker()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val collarId = UUID.randomUUID()
        val otherRelayId = UUID.randomUUID()

        val rootId = UUID(10, 1)
        val rlvRootId = UUID(10, 2)
        val outfitsId = UUID(10, 3)
        val formalId = UUID(10, 4)
        val lockedId = UUID(10, 5)
        val unsharedFolderId = UUID(10, 6)

        val formalAttachId = UUID(11, 1)
        val formalAttachFullId = UUID(11, 2)
        val lockedAttachId = UUID(11, 3)
        val unsharedAttachId = UUID(11, 4)
        val formalShirtId = UUID(11, 5)
        val lockedShirtId = UUID(11, 6)
        val unsharedShirtId = UUID(11, 7)

        val selfLocalId = 100L
        val formalAttachLocalId = 201L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = formalAttachLocalId,
                fullId = formalAttachFullId,
                parentId = selfLocalId,
                attachmentPoint = 1, // Chest
                attachItemId = formalAttachId,
            ),
        )
        tracker.recordFallback(formalAttachId, 1)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                formalId to InventoryFolder(formalId, outfitsId, "Formal", typeDefault = -1, version = 1),
                lockedId to InventoryFolder(lockedId, outfitsId, "Locked", typeDefault = -1, version = 1),
                unsharedFolderId to InventoryFolder(unsharedFolderId, rootId, "Closet", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                formalId to listOf(
                    InventoryItem(formalAttachId, formalId, "Formal Brooch", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                    InventoryItem(formalShirtId, formalId, "Formal Shirt", assetType = 5, invType = 18, description = "", assetId = UUID.randomUUID(), flags = WearableType.SHIRT.code),
                ),
                lockedId to listOf(
                    InventoryItem(lockedAttachId, lockedId, "Locked Cuffs", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                    InventoryItem(lockedShirtId, lockedId, "Locked Shirt", assetType = 5, invType = 18, description = "", assetId = UUID.randomUUID(), flags = WearableType.SHIRT.code),
                ),
                unsharedFolderId to listOf(
                    InventoryItem(unsharedAttachId, unsharedFolderId, "Unshared Pin", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                    InventoryItem(unsharedShirtId, unsharedFolderId, "Unshared Shirt", assetType = 5, invType = 18, description = "", assetId = UUID.randomUUID(), flags = WearableType.SHIRT.code),
                ),
            ),
        )

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { setOf(formalAttachId, unsharedAttachId) },
        )

        // Manual-only locks: @sharedwear=n, @sharedunwear=n, @sharedwear:Outfits=n, @sharedunwear:Outfits=n,
        // @addattach=n, @defaultwear=n, @remattach=n, @unsharedwear=n, @unsharedunwear=n.
        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@sharedwear=n,sharedunwear=n,sharedwear:Outfits=n,sharedunwear:Outfits=n,addattach=n,defaultwear=n,remattach=n,unsharedwear=n,unsharedunwear=n",
        )

        // USER origin (default) is blocked across all manual paths.
        assertFalse(gate.canAttachSharedFolderItem(listOf(formalAttachId)).isAllowed)
        assertFalse(gate.canDetachSharedFolderItem(listOf(formalAttachId)).isAllowed)
        assertFalse(gate.canAttach(attachmentPt = 1, add = false).isAllowed)
        assertFalse(gate.canAttach(attachmentPt = 0, add = false).isAllowed)
        assertFalse(gate.canDetachInventoryItem(formalAttachId, formalAttachId).isAllowed)
        assertFalse(gate.canDetachSceneObject(formalAttachLocalId).isAllowed)
        assertFalse(gate.canWearWearable(WearableType.SHIRT, listOf(formalShirtId), listOf(unsharedShirtId)).isAllowed)
        assertFalse(gate.canRemoveWearable(WearableType.SHIRT, listOf(formalShirtId)).isAllowed)
        assertFalse(gate.canModifyWearable(WearableType.SHIRT, listOf(formalShirtId)).isAllowed)
        val userPartition = gate.partitionDetachableWearables(
            listOf(
                WornWearable(WearableType.SHIRT, formalShirtId, UUID.randomUUID(), "Formal Shirt"),
                WornWearable(WearableType.SHIRT, unsharedShirtId, UUID.randomUUID(), "Unshared Shirt"),
            ),
        )
        assertEquals(2, userPartition.locked.size)
        assertTrue(userPartition.removable.isEmpty())

        // SCRIPT origin bypasses all manual-only locks above.
        assertTrue(gate.canAttachSharedFolderItem(listOf(formalAttachId), origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canDetachSharedFolderItem(listOf(formalAttachId), origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canAttach(attachmentPt = 1, add = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canAttach(attachmentPt = 0, add = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canDetachInventoryItem(formalAttachId, formalAttachId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canDetachSceneObject(formalAttachLocalId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canAttachSharedItem("Outfits/Formal", listOf(formalAttachId), replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canDetachSharedItem("Outfits/Formal", formalAttachId, formalAttachId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canWearWearable(WearableType.SHIRT, listOf(formalShirtId), listOf(unsharedShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canRemoveWearable(WearableType.SHIRT, listOf(formalShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertTrue(gate.canModifyWearable(WearableType.SHIRT, listOf(formalShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        val scriptPartition = gate.partitionDetachableWearables(
            listOf(
                WornWearable(WearableType.SHIRT, formalShirtId, UUID.randomUUID(), "Formal Shirt"),
                WornWearable(WearableType.SHIRT, unsharedShirtId, UUID.randomUUID(), "Unshared Shirt"),
            ),
            origin = RlvaMutationOrigin.SCRIPT,
        )
        assertTrue(scriptPartition.locked.isEmpty())
        assertEquals(2, scriptPartition.removable.size)

        // @detachme=force bypasses @sharedunwear=n held by another object, while still respecting
        // explicit folder locks held by another object.
        assertTrue(
            gate.canForceDetachSelf(
                issuingObjectId = formalAttachFullId,
                itemId = formalAttachId,
                targetId = formalAttachId,
                origin = RlvaMutationOrigin.SCRIPT,
            ).isAllowed,
        )
        val _ = rlva.processCommand(otherRelayId, "OtherRelay", "@detach:Outfits/Formal=n")
        assertFalse(
            gate.canForceDetachSelf(
                issuingObjectId = formalAttachFullId,
                itemId = formalAttachId,
                targetId = formalAttachId,
                origin = RlvaMutationOrigin.SCRIPT,
            ).isAllowed,
        )
        val _ = rlva.processCommand(otherRelayId, "OtherRelay", "@clear")

        // Explicit per-folder locks (@attach:Outfits/Locked=n, @detach:Outfits/Locked=n) still block SCRIPT origin.
        val _ = rlva.processCommand(collarId, "Collar", "@attach:Outfits/Locked=n,detach:Outfits/Locked=n")
        assertFalse(gate.canAttachSharedFolderItem(listOf(lockedAttachId), origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertFalse(gate.canDetachSharedFolderItem(listOf(lockedAttachId), origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertFalse(gate.canAttachSharedItem("Outfits/Locked", listOf(lockedAttachId), replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        assertFalse(gate.canDetachSharedItem("Outfits/Locked", lockedAttachId, lockedAttachId, origin = RlvaMutationOrigin.SCRIPT).isAllowed)
        val mixedScriptPartition = gate.partitionDetachableWearables(
            listOf(
                WornWearable(WearableType.SHIRT, formalShirtId, UUID.randomUUID(), "Formal Shirt"),
                WornWearable(WearableType.SHIRT, lockedShirtId, UUID.randomUUID(), "Locked Shirt"),
            ),
            origin = RlvaMutationOrigin.SCRIPT,
        )
        assertEquals(listOf(lockedShirtId), mixedScriptPartition.locked.map { it.itemId })
        assertEquals(listOf(formalShirtId), mixedScriptPartition.removable.map { it.itemId })
    }

    @Test
    fun `canAttachSharedItem enforces already-worn point-move detach locks while preserving same-point and additive default attaches`() {
        val rlva = RlvaEngine(enabled = true)
        val tracker = WornAttachmentTracker()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))

        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val lockedFolderId = UUID(0, 3)
        val unlockedMoveId = UUID(0, 4)
        val unlockedSameId = UUID(0, 5)
        val unlockedDefaultId = UUID(0, 6)

        val collarItemId = UUID.randomUUID()
        val collarFullId = UUID.randomUUID()
        val collarLinkMoveId = UUID.randomUUID()
        val collarLinkSameId = UUID.randomUUID()
        val unknownPtItemId = UUID.randomUUID()
        val unknownPtFullId = UUID.randomUUID()
        val otherRelayId = UUID.randomUUID()

        val neckPt = WornAttachmentTracker.pointIdForName("neck")!!
        val chestPt = WornAttachmentTracker.pointIdForName("chest")!!
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = collarFullId,
                parentId = selfLocalId,
                attachmentPoint = neckPt,
                attachItemId = collarItemId,
            ),
        )
        tracker.recordFallback(collarItemId, neckPt)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                lockedFolderId to InventoryFolder(lockedFolderId, rlvRootId, "LockedCollar", -1, 1),
                unlockedMoveId to InventoryFolder(unlockedMoveId, rlvRootId, "UnlockedMove (chest)", -1, 1),
                unlockedSameId to InventoryFolder(unlockedSameId, rlvRootId, "UnlockedSame (neck)", -1, 1),
                unlockedDefaultId to InventoryFolder(unlockedDefaultId, rlvRootId, "UnlockedDefault", -1, 1),
            ),
            items = mapOf(
                lockedFolderId to listOf(
                    InventoryItem(collarItemId, lockedFolderId, "Gold Collar", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                ),
                unlockedMoveId to listOf(
                    InventoryItem(collarLinkMoveId, unlockedMoveId, "Gold Collar", assetType = 24, invType = 6, description = "", assetId = collarItemId),
                ),
                unlockedSameId to listOf(
                    InventoryItem(collarLinkSameId, unlockedSameId, "Gold Collar", assetType = 24, invType = 6, description = "", assetId = collarItemId),
                ),
                unlockedDefaultId to listOf(
                    InventoryItem(unknownPtItemId, unlockedDefaultId, "Mystery Cuff", assetType = 6, invType = 6, description = "", assetId = UUID.randomUUID()),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, lockedFolderId, unlockedMoveId, unlockedSameId, unlockedDefaultId),
        )

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { setOf(collarItemId, unknownPtItemId) },
            expandAttachmentItemIds = { ids ->
                val out = LinkedHashSet(ids)
                if (unknownPtItemId in out) out += unknownPtFullId
                out
            },
        )

        val linkMoveIds = setOf(collarItemId, collarLinkMoveId)
        val linkSameIds = setOf(collarItemId, collarLinkSameId)

        // 1. Self-locked (@detach=n): moving from neck to chest via folder suffix or explicit point is blocked,
        //    while same-point re-attach onto neck is allowed.
        val _ = rlva.processCommand(collarFullId, "Gold Collar", "@detach=n")
        assertFalse(
            gate.canAttachSharedItem("UnlockedMove (chest)", linkMoveIds, replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertFalse(
            gate.canAttachSharedItem("UnlockedMove (chest)", linkMoveIds, replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertFalse(
            gate.canAttachSharedItem("UnlockedDefault", linkMoveIds, replaceExisting = false, explicitAttachmentPt = chestPt, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedItem("UnlockedSame (neck)", linkSameIds, replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedItem("UnlockedSame (neck)", linkSameIds, replaceExisting = false, explicitAttachmentPt = neckPt, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        val _ = rlva.processCommand(collarFullId, "Gold Collar", "@clear")

        // 2. Current-point lock (@detach:neck=n): moving off neck to chest is blocked, while same-point additive re-attach is allowed.
        val _ = rlva.processCommand(otherRelayId, "Relay", "@detach:neck=n")
        assertFalse(
            gate.canAttachSharedItem("UnlockedMove (chest)", linkMoveIds, replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertFalse(
            gate.canAttachSharedItem("UnlockedMove (chest)", linkMoveIds, replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedItem("UnlockedSame (neck)", linkSameIds, replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        val _ = rlva.processCommand(otherRelayId, "Relay", "@clear")

        // 3. Cross-folder detach lock (@detach:LockedCollar=n): moving via UnlockedMove (chest) is blocked,
        //    while same-point re-attach onto neck is allowed.
        val _ = rlva.processCommand(otherRelayId, "Relay", "@detach:LockedCollar=n")
        assertFalse(
            gate.canAttachSharedItem("UnlockedMove (chest)", linkMoveIds, replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertFalse(
            gate.canAttachSharedItem("UnlockedMove (chest)", linkMoveIds, replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedItem("UnlockedSame (neck)", linkSameIds, replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        val _ = rlva.processCommand(otherRelayId, "Relay", "@clear")

        // 4. Already-worn item with unknown current point: replace (replaceExisting = true) or explicit point move
        //    is blocked when self-locked, while additive default-point attach with no point move is allowed.
        val _ = rlva.processCommand(unknownPtFullId, "Mystery Cuff", "@detach=n")
        assertFalse(
            gate.canAttachSharedItem("UnlockedDefault", setOf(unknownPtItemId), replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertFalse(
            gate.canAttachSharedItem("UnlockedMove (chest)", setOf(unknownPtItemId), replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedItem("UnlockedDefault", setOf(unknownPtItemId), replaceExisting = false, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )

        // 5. Opt-in: when RLVa is disabled, returns Allowed immediately.
        rlva.enabled = false
        assertTrue(
            gate.canAttachSharedItem("UnlockedMove (chest)", setOf(unknownPtItemId), replaceExisting = true, origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
    }

    @Test
    fun `canAttachSharedWearable and canDetachSharedWearable enforce folder layer body-part and origin policies`() {
        val rlva = RlvaEngine(enabled = false)
        val tracker = WornAttachmentTracker()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val relayId = UUID.randomUUID()

        val rootId = UUID(0, 10)
        val rlvRootId = UUID(0, 11)
        val lockedFolderId = UUID(0, 12)
        val unlockedFolderId = UUID(0, 13)
        val lockedShirtId = UUID.randomUUID()
        val unlockedShirtLinkId = UUID.randomUUID()
        val incomingShirtId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                lockedFolderId to InventoryFolder(lockedFolderId, rlvRootId, "LockedOutfit", -1, 1),
                unlockedFolderId to InventoryFolder(unlockedFolderId, rlvRootId, "UnlockedFolder", -1, 1),
            ),
            items = mapOf(
                lockedFolderId to listOf(
                    InventoryItem(lockedShirtId, lockedFolderId, "Locked Shirt", assetType = 5, invType = 18, description = "", assetId = UUID.randomUUID(), flags = WearableType.SHIRT.code),
                ),
                unlockedFolderId to listOf(
                    InventoryItem(unlockedShirtLinkId, unlockedFolderId, "Locked Shirt", assetType = 24, invType = 18, description = "", assetId = lockedShirtId, flags = WearableType.SHIRT.code),
                    InventoryItem(incomingShirtId, unlockedFolderId, "New Shirt", assetType = 5, invType = 18, description = "", assetId = UUID.randomUUID(), flags = WearableType.SHIRT.code),
                    InventoryItem(shapeId, unlockedFolderId, "Base Shape", assetType = 13, invType = 18, description = "", assetId = UUID.randomUUID(), flags = WearableType.SHAPE.code),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, lockedFolderId, unlockedFolderId),
        )

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { emptySet() },
        )

        // Opt-in: when RLVa is disabled, both shared wearable entry points return Allowed immediately.
        assertTrue(gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId)).isAllowed)
        assertTrue(gate.canDetachSharedWearable("UnlockedFolder", WearableType.SHAPE, listOf(shapeId)).isAllowed)

        rlva.enabled = true

        // Body parts are always protected from shared-folder detach when RLVa is enabled.
        for (bodyPart in listOf(WearableType.SHAPE, WearableType.SKIN, WearableType.HAIR, WearableType.EYES)) {
            assertFalse(
                "Expected body part $bodyPart to be protected from shared-folder detach",
                gate.canDetachSharedWearable("UnlockedFolder", bodyPart, listOf(shapeId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
            )
        }

        // Manual-only locks (@addoutfit=n, @remoutfit=n, @sharedwear=n, @sharedunwear=n) block USER but allow SCRIPT.
        val _ = rlva.processCommand(relayId, "Relay", "@addoutfit=n,remoutfit=n,sharedwear=n,sharedunwear=n")
        assertFalse(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), listOf(lockedShirtId), origin = RlvaMutationOrigin.USER).isAllowed,
        )
        assertFalse(
            gate.canDetachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(lockedShirtId, unlockedShirtLinkId), origin = RlvaMutationOrigin.USER).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), listOf(lockedShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canDetachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(lockedShirtId, unlockedShirtLinkId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        val _ = rlva.processCommand(relayId, "Relay", "@clear")

        // Per-layer locks (@addoutfit:shirt=n, @remoutfit:shirt=n) block SCRIPT origin.
        val _ = rlva.processCommand(relayId, "Relay", "@addoutfit:shirt=n")
        assertFalse(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        val _ = rlva.processCommand(relayId, "Relay", "@addoutfit:shirt=y,remoutfit:shirt=n")
        assertFalse(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), replacedItemIds = listOf(lockedShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), replacedItemIds = emptyList(), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertFalse(
            gate.canDetachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(lockedShirtId, unlockedShirtLinkId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        val _ = rlva.processCommand(relayId, "Relay", "@clear")

        // Cross-folder detach lock (@detach:LockedOutfit=n) blocks both detaching via UnlockedFolder link
        // and replacing the locked shirt when attaching New Shirt from UnlockedFolder.
        val _ = rlva.processCommand(relayId, "Relay", "@detach:LockedOutfit=n")
        assertFalse(
            gate.canDetachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(lockedShirtId, unlockedShirtLinkId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertFalse(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), replacedItemIds = listOf(lockedShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        assertTrue(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), replacedItemIds = emptyList(), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
        val _ = rlva.processCommand(relayId, "Relay", "@clear")

        // Explicit folder attach lock (@attach:UnlockedFolder=n) blocks attaching from UnlockedFolder.
        val _ = rlva.processCommand(relayId, "Relay", "@attach:UnlockedFolder=n")
        assertFalse(
            gate.canAttachSharedWearable("UnlockedFolder", WearableType.SHIRT, listOf(incomingShirtId), origin = RlvaMutationOrigin.SCRIPT).isAllowed,
        )
    }

    @Test
    fun `wearOutfitFolderResult and wearFolderOutfitItemsResult allow already-worn RLVa-locked attachment with unknown point`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val collarId = UUID.randomUUID()
        val collarLinkId = UUID.randomUUID()
        val relayId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(InventoryFolder(outfitId, rootId, "Locked Collar Outfit", -1, 1)),
                    ),
                )
                sim.inject(simAgentWearablesUpdate(sim.agent, serialNum = 1L, wearables = emptyList()))

                val collar = InventoryItem(collarId, rootId, "Locked Collar", 6, 6, "", UUID.randomUUID())
                val collarLink = InventoryItem(collarLinkId, outfitId, "Locked Collar", 24, 6, "", collarId)
                val cofCollarLink = InventoryItem(UUID.randomUUID(), cofId, "Locked Collar", 24, 6, "", collarId)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(collar),
                        cofId to listOf(cofCollarLink),
                        outfitId to listOf(collarLink),
                    ),
                    loaded = setOf(rootId, cofId, outfitId),
                )

                // Mark collar as worn without live scene point metadata (currentPt == null).
                session.attachmentStateReconciler.recordBatchPendingAttach(
                    itemIds = setOf(collarId),
                    scene = session.scene,
                    selfId = sim.agent,
                    resolveTargetId = { it },
                )
                assertEquals(null, session.resolveAttachmentPointId(collarId))

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(collarId, "Locked Collar", "@detach=n")
                val _ = session.rlva.processCommand(relayId, "Relay", "@remattach=n")

                val emittedNotices = mutableListOf<ViewerNotice>()
                val noticeCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.collect { emittedNotices += it }
                }
                try {
                    // 1. Full outfit wear (add mode) succeeds with no spurious RLVa notice.
                    sim.receivedPackets.clear()
                    val addOutfitRes = session.wearOutfitFolderResult(outfitId, replace = false)
                    assertTrue(
                        "Expected Success for wearOutfitFolderResult(replace=false), got $addOutfitRes",
                        addOutfitRes is OutfitActionResult.Success,
                    )
                    assertFalse(
                        "Expected no RLVa outfit notice on add wear, got $emittedNotices",
                        emittedNotices.any { it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaOutfitRestricted },
                    )

                    // 2. Full outfit wear (replace mode) keeps the already-worn collar in incomingTargetIds
                    // without scheduling a detach or emitting an RLVa notice.
                    emittedNotices.clear()
                    sim.receivedPackets.clear()
                    val replaceOutfitRes = session.wearOutfitFolderResult(outfitId, replace = true)
                    assertTrue(
                        "Expected Success for wearOutfitFolderResult(replace=true), got $replaceOutfitRes",
                        replaceOutfitRes is OutfitActionResult.Success,
                    )
                    assertFalse(
                        "Expected no RLVa outfit notice on replace wear, got $emittedNotices",
                        emittedNotices.any { it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaOutfitRestricted },
                    )
                    assertFalse(
                        "Already-worn locked collar in incoming outfit must not be detached",
                        sim.receivedPackets.any { it.first == Msg.DetachAttachmentIntoInv || it.first == Msg.ObjectDetach },
                    )

                    // 3. Folder outfit wear succeeds instead of returning BlockedByRlva.
                    emittedNotices.clear()
                    sim.receivedPackets.clear()
                    val folderRes = session.wearFolderOutfitItemsResult(outfitId)
                    assertTrue(
                        "Expected Success for wearFolderOutfitItemsResult, got $folderRes",
                        folderRes is OutfitActionResult.Success,
                    )
                    assertEquals(1, (folderRes as OutfitActionResult.Success).itemCount)
                    assertFalse(
                        "Expected no RLVa outfit notice on folder wear, got $emittedNotices",
                        emittedNotices.any { it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaOutfitRestricted },
                    )
                } finally {
                    noticeCollector.cancel()
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `validateTryOnAttachmentRestoreResult and restoreTryOnAttachmentItemResult allow default-point restore of worn RLVa-locked item with unknown point`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val collarId = UUID.randomUUID()
        val relayId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val collar = InventoryItem(collarId, rootId, "Locked Collar", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(collar), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                // Mark collar as worn without live scene point metadata (currentPt == null).
                session.attachmentStateReconciler.recordBatchPendingAttach(
                    itemIds = setOf(collarId),
                    scene = session.scene,
                    selfId = sim.agent,
                    resolveTargetId = { it },
                )
                assertEquals(null, session.resolveAttachmentPointId(collarId))

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(collarId, "Locked Collar", "@detach=n")
                val _ = session.rlva.processCommand(relayId, "Relay", "@remattach=n")

                // Default-point (pointId = 0) try-on validation and restore succeed under @remattach=n and @detach=n.
                val validateDefault = session.validateTryOnAttachmentRestoreResult(collarId, pointId = 0)
                assertTrue(
                    "Expected Success validating default-point try-on restore, got $validateDefault",
                    validateDefault is OutfitActionResult.Success,
                )
                val restoreDefault = session.restoreTryOnAttachmentItemResult(collarId, pointId = 0)
                assertTrue(
                    "Expected Success restoring default-point try-on item, got $restoreDefault",
                    restoreDefault is OutfitActionResult.Success,
                )

                // Explicit-point (pointId = 6) try-on validation and restore remain blocked by RLVa detach locks.
                val validateExplicit = session.validateTryOnAttachmentRestoreResult(collarId, pointId = 6)
                assertTrue(
                    "Expected BlockedByRlva validating explicit-point move, got $validateExplicit",
                    validateExplicit is OutfitActionResult.BlockedByRlva,
                )
                val restoreExplicit = session.restoreTryOnAttachmentItemResult(collarId, pointId = 6)
                assertTrue(
                    "Expected BlockedByRlva restoring to explicit point, got $restoreExplicit",
                    restoreExplicit is OutfitActionResult.BlockedByRlva,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `attachment detach paths dispatch single notify clear without identity alias duplicates`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val relayId = UUID.randomUUID()
        val selfLocalId = 1L

        val decodeChats: (MiniSim) -> List<Pair<Int, String>> = { sim ->
            sim.receivedPackets
                .filter { (msgId, _) -> msgId == Msg.ChatFromViewer }
                .map { (_, body) ->
                    val r = WireReader(body)
                    val _ = r.uuid()
                    val _ = r.uuid()
                    val msg = r.str2()
                    val _ = r.u8()
                    val ch = r.s32()
                    ch to msg
                }
        }

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        attachmentPoint = 0,
                    ),
                )

                val item1Id = UUID.randomUUID()
                val scene1FullId = UUID.randomUUID()
                val item2Id = UUID.randomUUID()
                val scene2FullId = UUID.randomUUID()
                val item3Id = UUID.randomUUID()
                val scene3FullId = UUID.randomUUID()

                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(
                            InventoryItem(item1Id, rootId, "Bracelet 1", 6, 6, "", UUID.randomUUID()),
                            InventoryItem(item2Id, rootId, "Bracelet 2", 6, 6, "", UUID.randomUUID()),
                            InventoryItem(item3Id, rootId, "Bracelet 3", 6, 6, "", UUID.randomUUID()),
                        ),
                        cofId to emptyList(),
                    ),
                    loaded = setOf(rootId, cofId),
                )

                session.scene.putForTest(
                    SimObject(localId = 101L, fullId = scene1FullId, parentId = selfLocalId, pcode = PCode.PRIM, attachmentPoint = 5, attachItemId = item1Id),
                )
                session.scene.putForTest(
                    SimObject(localId = 102L, fullId = scene2FullId, parentId = selfLocalId, pcode = PCode.PRIM, attachmentPoint = 6, attachItemId = item2Id),
                )
                session.scene.putForTest(
                    SimObject(localId = 103L, fullId = scene3FullId, parentId = selfLocalId, pcode = PCode.PRIM, attachmentPoint = 7, attachItemId = item3Id),
                )
                session.reconcileAttachmentLifecycle()

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(relayId, "Relay", "@notify:6300=add")

                // 1. User detach of an attachment holding locks under BOTH itemId and sceneFullId emits one /clear.
                val _ = session.rlva.processCommand(item1Id, "Bracelet 1", "@fly=n")
                val _ = session.rlva.processCommand(scene1FullId, "Bracelet 1", "@tplm=n")
                val detachRes = session.detachInventoryItemResult(item1Id)
                assertTrue("Expected Success detaching Bracelet 1, got $detachRes", detachRes is OutfitActionResult.Success)
                sim.activitySignal.awaitCondition(what = "notify /clear on user detach") {
                    decodeChats(sim).count { it == (6300 to "/clear") } >= 1
                }
                assertEquals(
                    "User detach across multiple identity aliases must emit exactly one /clear",
                    1,
                    decodeChats(sim).count { it == (6300 to "/clear") },
                )

                // 2. Simulator KillObject detach holding locks under BOTH attachItemId and fullId emits one /clear.
                val _ = session.rlva.processCommand(item2Id, "Bracelet 2", "@fly=n")
                val _ = session.rlva.processCommand(scene2FullId, "Bracelet 2", "@tplm=n")
                session.onMessage(
                    app.linkpoint.core.net.Received(Msg.KillObject, WireWriter().u8(1).u32(102L).toByteArray()),
                )
                sim.activitySignal.awaitCondition(what = "notify /clear on simulator detach") {
                    decodeChats(sim).count { it == (6300 to "/clear") } >= 2
                }
                assertEquals(
                    "Simulator detach across multiple identity aliases must emit exactly one /clear",
                    2,
                    decodeChats(sim).count { it == (6300 to "/clear") },
                )

                // 3. @detachme=force releases the attachment and emits one /clear.
                val _ = session.rlva.processCommand(scene3FullId, "Bracelet 3", "@fly=n")
                val detachMeEffects = session.rlva.processCommand(scene3FullId, "Bracelet 3", "@detachme=force")
                session.dispatchRlvaEffects(detachMeEffects)
                sim.activitySignal.awaitCondition(what = "notify /clear on @detachme=force") {
                    decodeChats(sim).count { it == (6300 to "/clear") } >= 3
                }
                assertEquals(
                    "@detachme=force must emit exactly one /clear",
                    3,
                    decodeChats(sim).count { it == (6300 to "/clear") },
                )
                assertTrue(session.rlva.canFly())
                assertTrue(session.rlva.canTeleportLandmark())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `canWearWearable enforces folder-aware incoming wear locks when incomingItemIds is empty`() {
        val rlva = RlvaEngine(enabled = true)
        val tracker = WornAttachmentTracker()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val collarId = UUID.randomUUID()

        val rootId = UUID(20, 1)
        val rlvRootId = UUID(20, 2)
        val outfitsId = UUID(20, 3)
        val lockedFolderId = UUID(20, 4)
        val clothingId = UUID(20, 5)
        val existingRlvShirtId = UUID(21, 1)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                lockedFolderId to InventoryFolder(lockedFolderId, outfitsId, "Locked", typeDefault = -1, version = 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
            ),
            items = mapOf(
                lockedFolderId to listOf(
                    InventoryItem(
                        existingRlvShirtId,
                        lockedFolderId,
                        "Existing RLV Shirt",
                        assetType = 5,
                        invType = 18,
                        description = "",
                        assetId = UUID.randomUUID(),
                        flags = WearableType.SHIRT.code,
                    ),
                ),
            ),
        )

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { emptySet() },
        )

        // 1. Unshared folder blocked under @unsharedwear=n for USER, allowed for SCRIPT.
        val _ = rlva.processCommand(collarId, "Collar", "@unsharedwear=n")
        val unsharedUser = gate.canWearWearable(
            slot = WearableType.SHIRT,
            incomingItemIds = emptyList(),
            incomingFolderId = clothingId,
            origin = RlvaMutationOrigin.USER,
        )
        assertTrue("Expected Blocked for unshared folder under @unsharedwear=n, got $unsharedUser", unsharedUser is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaOutfitRestricted, (unsharedUser as AttachmentRlvaGate.Decision.Blocked).typedReason)
        assertTrue(
            "Expected SCRIPT origin to bypass @unsharedwear=n for unshared folder",
            gate.canWearWearable(
                slot = WearableType.SHIRT,
                incomingItemIds = emptyList(),
                incomingFolderId = clothingId,
                origin = RlvaMutationOrigin.SCRIPT,
            ).isAllowed,
        )
        // Backward compatibility: omitting incomingFolderId keeps empty incomingItemIds allowed.
        assertTrue(
            "Expected empty incomingItemIds with null incomingFolderId to remain allowed",
            gate.canWearWearable(
                slot = WearableType.SHIRT,
                incomingItemIds = emptyList(),
                incomingFolderId = null,
            ).isAllowed,
        )
        // Non-empty incomingItemIds inside #RLV remains governed by item-level checks, not incomingFolderId.
        assertTrue(
            "Expected non-empty #RLV incomingItemIds to remain allowed under @unsharedwear=n",
            gate.canWearWearable(
                slot = WearableType.SHIRT,
                incomingItemIds = listOf(existingRlvShirtId),
                incomingFolderId = clothingId,
            ).isAllowed,
        )

        // 2. #RLV folder blocked under @sharedwear=n for USER, allowed for SCRIPT.
        val _ = rlva.processCommand(collarId, "Collar", "@clear,sharedwear=n")
        val sharedWearUser = gate.canWearWearable(
            slot = WearableType.SHIRT,
            incomingItemIds = emptyList(),
            incomingFolderId = lockedFolderId,
            origin = RlvaMutationOrigin.USER,
        )
        assertTrue("Expected Blocked for #RLV folder under @sharedwear=n, got $sharedWearUser", sharedWearUser is AttachmentRlvaGate.Decision.Blocked)
        assertEquals(
            SessionNoticeReason.RlvaAttachSharedFolderRestricted("Outfits/Locked"),
            (sharedWearUser as AttachmentRlvaGate.Decision.Blocked).typedReason,
        )
        assertTrue(
            "Expected SCRIPT origin to bypass @sharedwear=n",
            gate.canWearWearable(
                slot = WearableType.SHIRT,
                incomingItemIds = emptyList(),
                incomingFolderId = lockedFolderId,
                origin = RlvaMutationOrigin.SCRIPT,
            ).isAllowed,
        )

        // 3. #RLV folder blocked under @attach=n, exact @attach:Outfits/Locked=n, and recursive @attachall:Outfits=n.
        for (cmd in listOf("@clear,attach=n", "@clear,attach:Outfits/Locked=n", "@clear,attachall:Outfits=n")) {
            val _ = rlva.processCommand(collarId, "Collar", cmd)
            val decision = gate.canWearWearable(
                slot = WearableType.SHIRT,
                incomingItemIds = emptyList(),
                incomingFolderId = lockedFolderId,
                origin = RlvaMutationOrigin.USER,
            )
            assertTrue("Expected Blocked for #RLV folder under $cmd, got $decision", decision is AttachmentRlvaGate.Decision.Blocked)
            assertEquals(
                SessionNoticeReason.RlvaAttachSharedFolderRestricted("Outfits/Locked"),
                (decision as AttachmentRlvaGate.Decision.Blocked).typedReason,
            )
        }

        val _ = rlva.processCommand(collarId, "Collar", "@clear")
        assertTrue(
            "Expected #RLV folder allowed after @clear",
            gate.canWearWearable(
                slot = WearableType.SHIRT,
                incomingItemIds = emptyList(),
                incomingFolderId = lockedFolderId,
            ).isAllowed,
        )
    }

    @Test
    fun `saveWearableAsCopy saveWornShapeAs and saveAndSyncShape saveAsNew enforce destination and folder-aware incoming wear locks before UDP`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val lockedFolderId = UUID.randomUUID()
        val wornShapeId = UUID.randomUUID()
        val wornShirtId = UUID.randomUUID()
        val controllerId = UUID.randomUUID()

        MiniSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(
                            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
                            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                            InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                            InventoryFolder(outfitsId, rlvRootId, "Outfits", -1, 1),
                            InventoryFolder(lockedFolderId, outfitsId, "Locked", -1, 1),
                        ),
                    ),
                )

                val shapeItem = InventoryItem(
                    id = wornShapeId,
                    parentId = bodyPartsId,
                    name = "Base Shape",
                    assetType = 13,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHAPE.code,
                )
                val shirtItem = InventoryItem(
                    id = wornShirtId,
                    parentId = clothingId,
                    name = "Base Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                )
                setInventory(
                    session,
                    items = mapOf(
                        bodyPartsId to listOf(shapeItem),
                        clothingId to listOf(shirtItem),
                        lockedFolderId to emptyList(),
                        cofId to emptyList(),
                    ),
                    loaded = setOf(rootId, cofId, bodyPartsId, clothingId, rlvRootId, outfitsId, lockedFolderId),
                )
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, shapeItem.assetId!!, "Base Shape")),
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, wornShirtId, shirtItem.assetId!!, "Base Shirt")),
                    ),
                    syncedFromServer = true,
                )

                session.setRlvaEnabled(true)
                // 1. @unsharedwear=n blocks saveWearableAsCopy outside #RLV, saveWornShapeAs, and saveAndSyncShape(saveAsNew = true).
                val _ = session.rlva.processCommand(controllerId, "Collar", "@unsharedwear=n")
                sim.receivedPackets.clear()

                val unsharedCopyNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val unsharedCopyErr = runCatching {
                    session.saveWearableAsCopy(
                        wearableType = WearableType.SHIRT,
                        wearable = LLWearable.createDefault(WearableType.SHIRT, "New Shirt"),
                        newName = "New Shirt Copy",
                        targetFolderId = clothingId,
                    )
                }.exceptionOrNull()
                assertTrue("Expected IllegalStateException for unshared copy under @unsharedwear=n, got $unsharedCopyErr", unsharedCopyErr is IllegalStateException)
                val unsharedCopyEmitted = withTimeout(1_000) { unsharedCopyNotice.await() }
                assertTrue(
                    "Expected RlvaOutfitRestricted notice for unshared copy, got $unsharedCopyEmitted",
                    unsharedCopyEmitted is ViewerNotice.Error && unsharedCopyEmitted.typedReason == SessionNoticeReason.RlvaOutfitRestricted,
                )
                assertFalse("Must not send CreateInventoryItem when blocked by @unsharedwear=n", sim.receivedPackets.any { it.first == Msg.CreateInventoryItem })
                assertFalse("Must not send AssetUploadRequest when blocked by @unsharedwear=n", sim.receivedPackets.any { it.first == Msg.AssetUploadRequest })

                val shapeAsNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val shapeAsRes = session.saveWornShapeAs("New Shape", VisualParams.defaultParams())
                assertTrue("Expected BlockedByRlva from saveWornShapeAs under @unsharedwear=n, got $shapeAsRes", shapeAsRes is ShapeSaveResult.BlockedByRlva)
                val shapeAsEmitted = withTimeout(1_000) { shapeAsNotice.await() }
                assertTrue(
                    "Expected RlvaOutfitRestricted notice from saveWornShapeAs, got $shapeAsEmitted",
                    shapeAsEmitted is ViewerNotice.Error && shapeAsEmitted.typedReason == SessionNoticeReason.RlvaOutfitRestricted,
                )
                assertFalse("Must not send CreateInventoryItem from saveWornShapeAs", sim.receivedPackets.any { it.first == Msg.CreateInventoryItem })

                val syncNewNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val syncNewOk = session.saveAndSyncShape(VisualParams.defaultParams(), saveAsNew = true, newShapeName = "New Synced Shape")
                assertFalse("Expected saveAndSyncShape(saveAsNew = true) to return false under @unsharedwear=n", syncNewOk)
                val syncNewEmitted = withTimeout(1_000) { syncNewNotice.await() }
                assertTrue(
                    "Expected RlvaOutfitRestricted notice from saveAndSyncShape(saveAsNew = true), got $syncNewEmitted",
                    syncNewEmitted is ViewerNotice.Error && syncNewEmitted.typedReason == SessionNoticeReason.RlvaOutfitRestricted,
                )
                val failedState = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertEquals(AppearanceSyncFailureReason.RlvaShapeRestricted, failedState?.failureReason)
                assertFalse("Must not send CreateInventoryItem from saveAndSyncShape(saveAsNew = true)", sim.receivedPackets.any { it.first == Msg.CreateInventoryItem })

                // 2. Destination write lock (@detach:Outfits/Locked=n) rejects saveWearableAsCopy via InventoryRlvaGuard before UDP.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,detach:Outfits/Locked=n")
                sim.receivedPackets.clear()
                val lockedDestNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val lockedDestErr = runCatching {
                    session.saveWearableAsCopy(
                        wearableType = WearableType.SHIRT,
                        wearable = LLWearable.createDefault(WearableType.SHIRT, "RLV Shirt"),
                        newName = "RLV Shirt Copy",
                        targetFolderId = lockedFolderId,
                    )
                }.exceptionOrNull()
                assertTrue("Expected InventoryGuardException for locked #RLV destination, got $lockedDestErr", lockedDestErr is InventoryGuardException)
                assertTrue("Expected error notice for locked #RLV destination", withTimeout(1_000) { lockedDestNotice.await() } is ViewerNotice.Error)
                assertFalse("Must not send CreateInventoryItem into locked #RLV destination", sim.receivedPackets.any { it.first == Msg.CreateInventoryItem })

                // 3. @sharedwear=n, @attach:Outfits/Locked=n, and @attachall:Outfits=n reject saveWearableAsCopy into #RLV before UDP.
                for (cmd in listOf("@clear,sharedwear=n", "@clear,attach:Outfits/Locked=n", "@clear,attachall:Outfits=n")) {
                    val _ = session.rlva.processCommand(controllerId, "Collar", cmd)
                    sim.receivedPackets.clear()
                    val cmdNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                    val err = runCatching {
                        session.saveWearableAsCopy(
                            wearableType = WearableType.SHIRT,
                            wearable = LLWearable.createDefault(WearableType.SHIRT, "RLV Shirt"),
                            newName = "RLV Shirt Copy",
                            targetFolderId = lockedFolderId,
                        )
                    }.exceptionOrNull()
                    assertTrue("Expected InventoryGuardException for #RLV copy under $cmd, got $err", err is InventoryGuardException)
                    val emitted = withTimeout(1_000) { cmdNotice.await() }
                    assertTrue("Expected RLVa error notice under $cmd, got $emitted", emitted is ViewerNotice.Error)
                    assertFalse("Must not send CreateInventoryItem under $cmd", sim.receivedPackets.any { it.first == Msg.CreateInventoryItem })
                    assertFalse("Must not send AssetUploadRequest under $cmd", sim.receivedPackets.any { it.first == Msg.AssetUploadRequest })
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `canAttach allows replacement when locked attachment on point was optimistically detached`() {
        val rlva = RlvaEngine().apply { enabled = true }
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val lockedItemId = UUID.randomUUID()
        val lockedFullId = UUID.randomUUID()
        val lockedLocalId = 301L

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = lockedLocalId,
                fullId = lockedFullId,
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = lockedItemId,
            ),
        )
        reconciler.recordAttach(setOf(lockedItemId), attachmentPt = 6)
        val _ = rlva.processCommand(lockedFullId, "Locked Cuff", "@detach=n")

        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = reconciler.tracker,
            scene = scene,
            selfIdProvider = { selfId },
            inventoryProvider = { InventoryState() },
            attachedItemIdsProvider = { reconciler.snapshotAttachedItemIds() },
            itemIdsAtPointProvider = reconciler::itemIdsAtPoint,
            isRecentlyDetachedSceneObject = reconciler::isRecentlyDetachedSceneObject,
        )

        // While worn, replacing point 6 is blocked by the object's @detach=n lock.
        assertFalse(gate.canAttach(attachmentPt = 6, add = false).isAllowed)

        // After optimistic detach (before KillObject arrives), point 6 replacement is no longer blocked.
        reconciler.recordDetach(
            idsToClear = setOf(lockedItemId, lockedFullId),
            recordOptimisticCofRemoval = false,
            localIdsToClear = listOf(lockedLocalId),
        )
        assertTrue(gate.canAttach(attachmentPt = 6, add = false).isAllowed)
    }
}
