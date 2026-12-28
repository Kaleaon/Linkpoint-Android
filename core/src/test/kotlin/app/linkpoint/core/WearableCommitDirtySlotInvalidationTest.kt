package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
import java.util.concurrent.Executors

class WearableCommitDirtySlotInvalidationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class MinimalFakeSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val sessionId: UUID = UUID.randomUUID()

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
                                    .uuid(agent).uuid(sessionId)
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
                                WireWriter().uuid(agent).uuid(sessionId).u8(1).uuid(UUID(0, 0)).toByteArray(),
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

        @Synchronized
        private fun send(m: Outgoing, zero: Boolean = false) {
            val dest = client ?: return
            val s = ++seq
            val flags = if (m.reliable) PacketFlags.RELIABLE else 0
            val pkt = if (zero) PacketCodec.encodeZeroCoded(s, flags, m.id, m.body) else PacketCodec.encode(s, flags, m.id, m.body)
            socket.send(DatagramPacket(pkt, pkt.size, dest))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(500)
        }
    }

    private fun noopHttp() = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun sendAvatarAppearance(
        sim: MinimalFakeSim,
        visualParams: ByteArray,
        appearanceVersion: Int,
    ) {
        val w = WireWriter()
            .uuid(sim.agent)
            .bool(false)
            .bin2(ByteArray(0))
            .u8(visualParams.size)
        for (b in visualParams) {
            val _ = w.u8(b.toInt() and 0xFF)
        }
        val _ = w
            .u8(1)
            .u8(appearanceVersion and 0xFF)
            .s32(appearanceVersion)
            .u32(0L)
            .u8(1)
            .vec3(0f, 0f, 0f)
        sim.inject(Outgoing(Msg.AvatarAppearance, w.toByteArray(), true))
    }

    private fun sendRlvaOwnerSay(sim: MinimalFakeSim, sourceId: UUID, sourceName: String, message: String) {
        val w = WireWriter()
            .str1(sourceName)
            .uuid(sourceId)
            .uuid(sim.agent)
            .u8(2) // CHAT_SOURCE_OBJECT
            .u8(8) // CHAT_TYPE_OWNER
            .u8(1) // audible
            .vec3(128f, 128f, 25f)
            .str2(message)
        sim.inject(Outgoing(Msg.ChatFromSimulator, w.toByteArray(), true))
    }

    private fun wearableItem(
        id: UUID,
        parentId: UUID,
        name: String,
        slot: WearableType,
        assetId: UUID = UUID.randomUUID(),
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = if (slot.isBodyPart) 13 else 5,
        invType = 18,
        description = "",
        assetId = assetId,
        flags = slot.code,
    )

    private fun seedInventory(
        session: ViewerSession,
        folders: List<InventoryFolder>,
        items: Map<UUID, List<InventoryItem>>,
    ) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val invFlow = invField.get(session) as MutableStateFlow<InventoryState>
        invFlow.value = invFlow.value.copy(
            folders = invFlow.value.folders + folders.associateBy { it.id },
            items = invFlow.value.items + items,
            loaded = invFlow.value.loaded + folders.map { it.id } + items.keys,
        )
    }

    private suspend fun connectSession(
        sim: MinimalFakeSim,
        scope: CoroutineScope,
        rootId: UUID,
        cofId: UUID,
        extraFolders: List<InventoryFolder> = emptyList(),
    ): ViewerSession {
        val session = createTestViewerSession(
            scope = scope,
            http = noopHttp(),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val login = LoginResult(
            agentId = sim.agent.toString(),
            sessionId = sim.sessionId.toString(),
            secureSessionId = "",
            circuitCode = 42,
            simIp = "127.0.0.1",
            simPort = sim.socket.localPort,
            seedCapability = "",
            firstName = "Commit",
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
        session.connect(login)
        val _ = session.state.awaitState(timeoutMs = 3_000L, what = "CONNECTED") {
            it == ConnectionState.CONNECTED
        }
        return session
    }

    @Test
    fun folderWearAndUnpackWearClearDirtySlotsAndAcceptIncomingAvatarAppearance() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val boxFolderId = UUID.randomUUID()

        val oldShape = WornWearable(WearableType.SHAPE, UUID.randomUUID(), UUID.randomUUID(), "Old Shape")
        val oldSkin = WornWearable(WearableType.SKIN, UUID.randomUUID(), UUID.randomUUID(), "Old Skin")
        val newShapeItem = wearableItem(UUID.randomUUID(), boxFolderId, "Unpacked Shape", WearableType.SHAPE)
        val newShirtItem = wearableItem(UUID.randomUUID(), boxFolderId, "Unpacked Shirt", WearableType.SHIRT)

        val dispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        MinimalFakeSim().use { sim ->
            val session = connectSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                extraFolders = listOf(InventoryFolder(boxFolderId, rootId, "Unpacked Box", -1, 1)),
            )
            val invalidations = CopyOnWriteArrayList<ViewerSession.AppearanceSlotInvalidation>()
            val invalidationSignal = TestSignal()
            val invalidationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.appearanceDraftSlotInvalidations.collect {
                    val _ = invalidations.add(it)
                    invalidationSignal.signal()
                }
            }
            try {
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHAPE to listOf(oldShape),
                        WearableType.SKIN to listOf(oldSkin),
                    ),
                    syncedFromServer = true,
                )
                seedInventory(
                    session = session,
                    folders = listOf(InventoryFolder(boxFolderId, rootId, "Unpacked Box", -1, 1)),
                    items = mapOf(
                        boxFolderId to listOf(newShapeItem, newShirtItem),
                        cofId to emptyList(),
                    ),
                )

                // Seed initial appearance with local dirty edits on SHAPE (height=200) and SKIN.
                val localDirtyParams = VisualParams.defaultParams().also {
                    it[VisualParams.IDX_HEIGHT] = 200.toByte()
                }
                sendAvatarAppearance(sim, localDirtyParams, appearanceVersion = 1)
                val _ = session.scene.awaitSceneValue(what = "initial appearance v1") { scene ->
                    scene.avatarAppearance(sim.agent)?.takeIf { it.appearanceVersion == 1 }
                }
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))

                // Folder wear / Unpack-and-Wear delegates to wearFolderOutfitItemsResult -> commitFolderOutfitItems.
                val result = session.wearFolderOutfitItemsResult(boxFolderId)
                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)

                invalidationSignal.awaitCondition(timeoutMs = 2_000L, what = "folder wear slot invalidation") {
                    invalidations.any { WearableType.SHAPE in it.slots && WearableType.SHIRT in it.slots }
                }
                assertEquals(
                    "Only applied slots (SHAPE, SHIRT) must be invalidated; SKIN must remain dirty",
                    setOf(WearableType.SKIN),
                    session.dirtyAppearanceSlots.value,
                )
                assertTrue(
                    "Full-slot invalidation must have empty itemIds",
                    invalidations.last().itemIds.isEmpty(),
                )

                // Incoming simulator AvatarAppearance must now apply the new SHAPE height (130) instead of overwriting with stale 200.
                val simParams = VisualParams.defaultParams().also {
                    it[VisualParams.IDX_HEIGHT] = 130.toByte()
                }
                sendAvatarAppearance(sim, simParams, appearanceVersion = 2)
                val updated = session.scene.awaitSceneValue(what = "post-folder-wear appearance v2") { scene ->
                    scene.avatarAppearance(sim.agent)?.takeIf { it.appearanceVersion == 2 }
                }
                assertEquals(
                    "Simulator height must apply cleanly after folder wear clears SHAPE dirty flag",
                    130,
                    updated.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF,
                )
            } finally {
                invalidationJob.cancel()
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun rlvaSharedAttachDetachAndRemoutfitClearDirtySlotsWithPartialStackableScoping() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val outfitsSubId = UUID.randomUUID()
        val controllerId = UUID.randomUUID()

        val baseShape = WornWearable(WearableType.SHAPE, UUID.randomUUID(), UUID.randomUUID(), "Base Shape")
        val baseSkin = WornWearable(WearableType.SKIN, UUID.randomUUID(), UUID.randomUUID(), "Base Skin")
        val shirtA = WornWearable(WearableType.SHIRT, UUID.randomUUID(), UUID.randomUUID(), "Shirt A")
        val shirtBItem = wearableItem(UUID.randomUUID(), outfitsSubId, "Shirt B", WearableType.SHIRT)
        val pantsItem = wearableItem(UUID.randomUUID(), outfitsSubId, "RLV Pants", WearableType.PANTS)

        val dispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        MinimalFakeSim().use { sim ->
            val extraFolders = listOf(
                InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                InventoryFolder(outfitsSubId, rlvRootId, "Uniform", -1, 1),
            )
            val session = connectSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                extraFolders = extraFolders,
            )
            val invalidations = CopyOnWriteArrayList<ViewerSession.AppearanceSlotInvalidation>()
            val invalidationSignal = TestSignal()
            val invalidationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.appearanceDraftSlotInvalidations.collect {
                    val _ = invalidations.add(it)
                    invalidationSignal.signal()
                }
            }
            try {
                session.rlva.enabled = true
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHAPE to listOf(baseShape),
                        WearableType.SKIN to listOf(baseSkin),
                        WearableType.SHIRT to listOf(shirtA),
                    ),
                    syncedFromServer = true,
                )
                seedInventory(
                    session = session,
                    folders = extraFolders,
                    items = mapOf(
                        rlvRootId to emptyList(),
                        outfitsSubId to listOf(shirtBItem, pantsItem),
                        cofId to emptyList(),
                    ),
                )

                // 1) @attachover:Uniform=force attaches shirtB (appended onto SHIRT) and pantsItem (added to PANTS).
                session.setDirtyAppearanceSlots(setOf(WearableType.SHIRT, WearableType.PANTS, WearableType.SKIN))
                sendRlvaOwnerSay(sim, controllerId, "RLV Relay", "@attachover:Uniform=force")
                val _ = session.wornWearables.awaitState(timeoutMs = 3_000L, what = "RLVa attachover committed") { worn ->
                    worn[WearableType.SHIRT].orEmpty().any { it.itemId == shirtBItem.id } &&
                        worn[WearableType.PANTS].orEmpty().any { it.itemId == pantsItem.id }
                }
                invalidationSignal.awaitCondition(timeoutMs = 2_000L, what = "RLVa attach invalidation") {
                    invalidations.any { WearableType.SHIRT in it.slots && WearableType.PANTS in it.slots }
                }
                assertEquals(
                    "RLVa attach must clear SHIRT and PANTS while preserving unrelated SKIN dirty slot",
                    setOf(WearableType.SKIN),
                    session.dirtyAppearanceSlots.value,
                )

                // 2) @detach:Uniform=force removes shirtB (partial stackable removal, shirtA remains) and pantsItem (full removal).
                invalidations.clear()
                session.setDirtyAppearanceSlots(setOf(WearableType.SHIRT, WearableType.PANTS, WearableType.SKIN))
                sendRlvaOwnerSay(sim, controllerId, "RLV Relay", "@detach:Uniform=force")
                val _ = session.wornWearables.awaitState(timeoutMs = 3_000L, what = "RLVa detach committed") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId } == listOf(shirtA.itemId) &&
                        worn[WearableType.PANTS].isNullOrEmpty()
                }
                invalidationSignal.awaitCondition(timeoutMs = 2_000L, what = "RLVa detach invalidations") {
                    invalidations.any { it.slots == setOf(WearableType.PANTS) && it.itemIds.isEmpty() } &&
                        invalidations.any { it.slots == setOf(WearableType.SHIRT) && it.itemIds == setOf(shirtBItem.id) }
                }
                assertEquals(
                    "RLVa detach must clear PANTS and SHIRT while preserving SKIN",
                    setOf(WearableType.SKIN),
                    session.dirtyAppearanceSlots.value,
                )

                // 3) @remoutfit:shirt=force when locked by @remoutfit:shirt=n must NOT commit or clear dirty slots.
                invalidations.clear()
                session.setDirtyAppearanceSlots(setOf(WearableType.SHIRT, WearableType.SKIN))
                val _ = session.rlva.processCommand(controllerId, "RLV Relay", "@remoutfit:shirt=n")
                sendRlvaOwnerSay(sim, controllerId, "RLV Relay", "@remoutfit:shirt=force")
                // Trigger an unlocked @remoutfit:pants=force (no pants worn -> commit=false) and verify dirty slots remain intact.
                sendRlvaOwnerSay(sim, controllerId, "RLV Relay", "@remoutfit:pants=force")

                // Now unlock and run @remoutfit:shirt=force -> must remove shirtA and clear SHIRT dirty slot.
                assertEquals(
                    "Locked/no-op remoutfit must preserve SHIRT and SKIN dirty slots",
                    setOf(WearableType.SHIRT, WearableType.SKIN),
                    session.dirtyAppearanceSlots.value,
                )
                session.rlva.clearAll()
                sendRlvaOwnerSay(sim, controllerId, "RLV Relay", "@remoutfit:shirt=force")
                val _ = session.wornWearables.awaitState(timeoutMs = 3_000L, what = "RLVa remoutfit committed") { worn ->
                    worn[WearableType.SHIRT].isNullOrEmpty()
                }
                invalidationSignal.awaitCondition(timeoutMs = 2_000L, what = "RLVa remoutfit invalidation") {
                    invalidations.any { it.slots == setOf(WearableType.SHIRT) && it.itemIds.isEmpty() }
                }
                assertEquals(
                    "RLVa remoutfit must clear SHIRT while preserving SKIN",
                    setOf(WearableType.SKIN),
                    session.dirtyAppearanceSlots.value,
                )
            } finally {
                invalidationJob.cancel()
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun moveWearableLayerOptOutPreservesDirtySlotsWithoutEmittingInvalidation() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shirtA = WornWearable(WearableType.SHIRT, UUID.randomUUID(), UUID.randomUUID(), "Shirt A")
        val shirtB = WornWearable(WearableType.SHIRT, UUID.randomUUID(), UUID.randomUUID(), "Shirt B")

        val dispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        MinimalFakeSim().use { sim ->
            val session = connectSession(sim = sim, scope = scope, rootId = rootId, cofId = cofId)
            val invalidations = CopyOnWriteArrayList<ViewerSession.AppearanceSlotInvalidation>()
            val invalidationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.appearanceDraftSlotInvalidations.collect {
                    val _ = invalidations.add(it)
                }
            }
            try {
                session.wornWearablesStore.seedForTest(
                    mapOf(WearableType.SHIRT to listOf(shirtA, shirtB)),
                    syncedFromServer = true,
                )
                session.setDirtyAppearanceSlots(setOf(WearableType.SHIRT))
                val revBefore = session.appearanceDraftResetRevision.value

                val moved = session.moveWearableLayerResult(shirtA.itemId, delta = 1)
                assertTrue("Expected layer reorder Success, got $moved", moved is OutfitActionResult.Success)
                assertEquals(
                    listOf(shirtB.itemId, shirtA.itemId),
                    session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId },
                )
                assertEquals(
                    "Layer reorder must preserve dirty state for SHIRT",
                    setOf(WearableType.SHIRT),
                    session.dirtyAppearanceSlots.value,
                )
                assertEquals(revBefore, session.appearanceDraftResetRevision.value)
                assertTrue("Layer reorder must not emit AppearanceSlotInvalidation", invalidations.isEmpty())
            } finally {
                invalidationJob.cancel()
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }
}
