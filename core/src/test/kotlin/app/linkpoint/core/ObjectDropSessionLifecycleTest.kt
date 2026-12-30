package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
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
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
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

class ObjectDropSessionLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `dropSceneObject resolves linkset child to root and waits for simulator confirmation before clearing state`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val cofLinkId = UUID.randomUUID()
        val selfLocalId = 100L
        val rootLocalId = 501L
        val childLocalId = 502L
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()

        RecordingSim(agentId).use { sim ->
            val dispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val originalItem = InventoryItem(attachItemId, rootId, "Scripted Prop", 6, 6, "", UUID.randomUUID())
                val cofLink = InventoryItem(cofLinkId, cofId, "Scripted Prop", ViewerSession.AT_LINK, 6, "", attachItemId)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(originalItem),
                        cofId to listOf(cofLink),
                    ),
                    loaded = setOf(rootId, cofId),
                )

                // Wait for RecordingSim's initial AvatarAppearance (with its AttachmentData block)
                // before seeding attachment objects so the initial login transition finalizes immediately.
                val _ = session.authoritativeSelfHoverHeight.first { it != null }

                // Seed avatar + worn linkset (root + child prim).
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(selfLocalId, agentId, 0L, 0, "", PCode.AVATAR, 0L),
                        true,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = rootLocalId,
                            fullId = rootFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(6), // Right Hand
                            nameValue = "AttachItemID STRING RW DS $attachItemId",
                            pcode = PCode.PRIM,
                            updateFlags = 0L,
                        ),
                        true,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = childLocalId,
                            fullId = childFullId,
                            parentId = rootLocalId,
                            stateByte = 0,
                            nameValue = "",
                            pcode = PCode.PRIM,
                            updateFlags = 0L,
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.first { attachItemId in it }

                // Seed an RLVa non-detach restriction on the child prim (e.g. @fly=n) so we verify
                // simulator-confirmed drop releases child prim locks via descendantFullIds.
                session.rlva.enabled = true
                sim.inject(encodeOwnerSay(childFullId, agentId, "Scripted Prop Child", "@fly=n"))
                val _ = session.rlvaRestrictions.awaitState(what = "child @fly=n active") { restrictions ->
                    restrictions.any { it.objectId == childFullId && it.behaviour == "fly" }
                }
                assertFalse(session.rlva.canFly())

                // Drop via child prim localId: must resolve to attachment root and transmit ObjectDrop.
                assertTrue(session.dropSceneObject(childLocalId))
                assertTrue(
                    sim.awaitCondition("ObjectDrop packet") {
                        sim.receivedPackets.any { it.messageId == Msg.ObjectDrop }
                    },
                )
                val dropPackets = sim.receivedPackets.filter { it.messageId == Msg.ObjectDrop }
                assertEquals(1, dropPackets.size)
                assertEquals(listOf(rootLocalId), parseObjectDropLocalIds(dropPackets.single().body))

                // Before simulator confirmation (or if rejected on a no-build parcel):
                // worn tracking, RLVa restrictions, and COF links must remain intact!
                assertTrue(attachItemId in session.wornAttachmentIds.value)
                assertFalse(session.rlva.canFly())
                assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == cofLinkId })

                // Simulator confirms drop by reparenting root to ground (parentId = 0, attachmentPoint = 0).
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = rootLocalId,
                            fullId = rootFullId,
                            parentId = 0L,
                            stateByte = 0,
                            nameValue = "",
                            pcode = PCode.PRIM,
                            updateFlags = 0L,
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.first { attachItemId !in it }
                val _ = session.rlvaRestrictions.awaitState(what = "child @fly=n released after drop") { restrictions ->
                    restrictions.none { it.objectId == childFullId && it.behaviour == "fly" }
                }
                assertTrue(session.rlva.canFly())

                // Verify COF link was removed after simulator confirmation.
                val _ = session.inventory.awaitState(what = "COF link removed after drop confirmation") { inv ->
                    inv.items[cofId].orEmpty().none { it.id == cofLinkId }
                }
            } finally {
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun `drop APIs reject disconnected, busy, temporary, non-worn, and RLVa detach or rez restrictions`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val tempAttachItemId = UUID.randomUUID()
        val selfLocalId = 100L
        val normalLocalId = 601L
        val tempLocalId = 602L
        val groundLocalId = 603L
        val normalFullId = UUID.randomUUID()
        val tempFullId = UUID.randomUUID()

        val dispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val disconnectedSession = createTestViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            assertEquals(OutfitActionResult.NotConnected, disconnectedSession.dropWornObjectResult(normalLocalId))
            assertEquals(OutfitActionResult.NotConnected, disconnectedSession.dropInventoryItemResult(attachItemId))
        } finally {
            disconnectedSession.logout()
        }

        RecordingSim(agentId).use { sim ->
            val session = createTestViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val noticeSignal = TestSignal()
            val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect {
                    notices.add(it)
                    noticeSignal.signal()
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val normalItem = InventoryItem(attachItemId, rootId, "Normal Prop", 6, 6, "", UUID.randomUUID())
                val cofLink = InventoryItem(UUID.randomUUID(), cofId, "Normal Prop", ViewerSession.AT_LINK, 6, "", attachItemId)
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(normalItem), cofId to listOf(cofLink)),
                    loaded = setOf(rootId, cofId),
                )

                sim.inject(Outgoing(Msg.ObjectUpdate, encodeFullObjectUpdate(selfLocalId, agentId, 0L, 0, "", PCode.AVATAR, 0L), true))
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = normalLocalId,
                            fullId = normalFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(6), // Right Hand
                            nameValue = "AttachItemID STRING RW DS $attachItemId",
                            pcode = PCode.PRIM,
                            updateFlags = 0L,
                        ),
                        true,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = tempLocalId,
                            fullId = tempFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5), // Left Hand
                            nameValue = "AttachItemID STRING RW DS $tempAttachItemId",
                            pcode = PCode.PRIM,
                            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                        ),
                        true,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = groundLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = 0L,
                            stateByte = 0,
                            nameValue = "",
                            pcode = PCode.PRIM,
                            updateFlags = 0L,
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.first { attachItemId in it }
                val _ = session.scene.awaitObject(tempLocalId)
                val _ = session.scene.awaitObject(groundLocalId)

                // 1. Non-worn object -> NotWorn
                assertTrue(session.dropWornObjectResult(groundLocalId) is OutfitActionResult.NotWorn)
                assertTrue(session.dropInventoryItemResult(UUID.randomUUID()) is OutfitActionResult.NotWorn)

                // 2. Temporary attachment -> UnsupportedItem + notice, no ObjectDrop sent
                val tempRes = session.dropWornObjectResult(tempLocalId)
                assertTrue("Expected UnsupportedItem for temporary attachment, got $tempRes", tempRes is OutfitActionResult.UnsupportedItem)
                assertTrue(
                    "Expected TemporaryAttachmentCannotBeDropped notice",
                    noticeSignal.awaitValue(what = "TemporaryAttachmentCannotBeDropped notice") {
                        if (notices.any { it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.TemporaryAttachmentCannotBeDropped }) true else null
                    },
                )

                // 3. Busy outfit mutation guard -> Failed, no ObjectDrop sent
                val mutex = outfitMutationMutex(session)
                mutex.lock()
                try {
                    val busyRes = session.dropWornObjectResult(normalLocalId)
                    assertTrue("Expected Failed when busy, got $busyRes", busyRes is OutfitActionResult.Failed)
                    val busyInvRes = session.dropInventoryItemResult(attachItemId)
                    assertTrue("Expected Failed when busy, got $busyInvRes", busyInvRes is OutfitActionResult.Failed)
                } finally {
                    mutex.unlock()
                }

                // 4. RLVa @detach=n self-lock -> BlockedByRlva
                // Await published snapshots, not mutable-engine queries that can change before StateFlow emits.
                session.rlva.enabled = true
                sim.inject(encodeOwnerSay(normalFullId, agentId, "Normal Prop", "@detach=n"))
                val _ = session.rlvaRestrictions.awaitState(what = "@detach=n active") { restrictions ->
                    restrictions.any { it.objectId == normalFullId && it.behaviour == "detach" && it.option.isEmpty() }
                }
                assertTrue(session.rlva.isAnyObjectDetachLocked(setOf(normalFullId)))
                assertTrue(session.dropWornObjectResult(normalLocalId) is OutfitActionResult.BlockedByRlva)
                assertTrue(session.dropInventoryItemResult(attachItemId) is OutfitActionResult.BlockedByRlva)
                sim.inject(encodeOwnerSay(normalFullId, agentId, "Normal Prop", "@detach=y"))
                val _ = session.rlvaRestrictions.awaitState(what = "@detach=n cleared") { restrictions ->
                    restrictions.none { it.objectId == normalFullId && it.behaviour == "detach" && it.option.isEmpty() }
                }
                assertFalse(session.rlva.isAnyObjectDetachLocked(setOf(normalFullId)))

                // 5. RLVa @remattach=n -> BlockedByRlva
                val controllerId = UUID.randomUUID()
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@remattach=n"))
                val _ = session.rlvaRestrictions.awaitState(what = "@remattach=n active") { restrictions ->
                    restrictions.any { it.objectId == controllerId && it.behaviour == "remattach" && it.option.isEmpty() }
                }
                assertFalse(session.rlva.canRemoveAttach())
                assertTrue(session.dropWornObjectResult(normalLocalId) is OutfitActionResult.BlockedByRlva)
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@remattach=y"))
                val _ = session.rlvaRestrictions.awaitState(what = "@remattach=n cleared") { restrictions ->
                    restrictions.none { it.objectId == controllerId && it.behaviour == "remattach" && it.option.isEmpty() }
                }
                assertTrue(session.rlva.canRemoveAttach())

                // 6. RLVa per-point @detach:right hand=n -> BlockedByRlva
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@detach:right hand=n"))
                val _ = session.rlvaRestrictions.awaitState(what = "@detach:right hand=n active") { restrictions ->
                    restrictions.any { it.objectId == controllerId && it.behaviour == "detach" && it.option == "right hand" }
                }
                assertFalse(session.rlva.canDetachPoint("right hand"))
                assertTrue(session.dropWornObjectResult(normalLocalId, "right hand") is OutfitActionResult.BlockedByRlva)
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@detach:right hand=y"))
                val _ = session.rlvaRestrictions.awaitState(what = "@detach:right hand=n cleared") { restrictions ->
                    restrictions.none { it.objectId == controllerId && it.behaviour == "detach" && it.option == "right hand" }
                }
                assertTrue(session.rlva.canDetachPoint("right hand"))

                // 7. RLVa @rez=n -> BlockedByRlva + RlvaRezRestricted notice
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@rez=n"))
                val _ = session.rlvaRestrictions.awaitState(what = "@rez=n active") { restrictions ->
                    restrictions.any { it.objectId == controllerId && it.behaviour == "rez" }
                }
                assertFalse(session.rlva.canRez())
                val rezBlocked = session.dropWornObjectResult(normalLocalId)
                assertTrue("Expected BlockedByRlva for @rez=n, got $rezBlocked", rezBlocked is OutfitActionResult.BlockedByRlva)
                assertTrue(
                    "Expected RlvaRezRestricted notice",
                    noticeSignal.awaitValue(what = "RlvaRezRestricted notice") {
                        if (notices.any { it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaRezRestricted }) true else null
                    },
                )

                // Zero ObjectDrop packets should have been transmitted across all rejected cases.
                assertEquals(0, sim.receivedPackets.count { it.messageId == Msg.ObjectDrop })

                // Lift @rez=n, then verify @interact=n also blocks worn attachment drop -> BlockedByRlva + RlvaRezRestricted notice
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@rez=y"))
                val _ = session.rlvaRestrictions.awaitState(what = "@rez=n cleared") { restrictions ->
                    restrictions.none { it.objectId == controllerId && it.behaviour == "rez" }
                }
                assertTrue(session.rlva.canRez())

                val rezNoticesBeforeInteract = notices.count {
                    it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaRezRestricted
                }
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@interact=n"))
                val _ = session.rlvaRestrictions.awaitState(what = "@interact=n active") { restrictions ->
                    restrictions.any { it.objectId == controllerId && it.behaviour == "interact" }
                }
                assertFalse(session.rlva.canInteract())
                assertFalse(session.rlva.canRez())
                val interactBlocked = session.dropWornObjectResult(normalLocalId)
                assertTrue("Expected BlockedByRlva for @interact=n, got $interactBlocked", interactBlocked is OutfitActionResult.BlockedByRlva)
                assertTrue(
                    "Expected RlvaRezRestricted notice for @interact=n",
                    noticeSignal.awaitValue(what = "RlvaRezRestricted notice for @interact=n") {
                        val count = notices.count {
                            it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaRezRestricted
                        }
                        if (count > rezNoticesBeforeInteract) true else null
                    },
                )
                assertEquals(0, sim.receivedPackets.count { it.messageId == Msg.ObjectDrop })

                // Lift @interact=n and drop via dropInventoryItemResult(cofLink.id) -> succeeds!
                sim.inject(encodeOwnerSay(controllerId, agentId, "Controller", "@interact=y"))
                val _ = session.rlvaRestrictions.awaitState(what = "@interact=n cleared") { restrictions ->
                    restrictions.none { it.objectId == controllerId && it.behaviour == "interact" }
                }
                assertTrue(session.rlva.canInteract())
                assertTrue(session.rlva.canRez())
                val dropInvRes = session.dropInventoryItemResult(cofLink.id)
                assertTrue("Expected Success from dropInventoryItemResult, got $dropInvRes", dropInvRes.isSuccess)
                assertTrue(
                    sim.awaitCondition("ObjectDrop via dropInventoryItemResult") {
                        sim.receivedPackets.any { it.messageId == Msg.ObjectDrop }
                    },
                )
                assertEquals(
                    listOf(normalLocalId),
                    parseObjectDropLocalIds(sim.receivedPackets.last { it.messageId == Msg.ObjectDrop }.body),
                )
            } finally {
                noticeJob.cancel()
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    private data class RecordedPacket(val messageId: Int, val body: ByteArray)

    private class RecordingSim(val agent: UUID) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val receivedPackets = CopyOnWriteArrayList<RecordedPacket>()
        private val activitySignal = TestSignal()

        @Volatile
        private var running = true

        @Volatile
        private var client: java.net.SocketAddress? = null
        private var seq = 0
        private val sendLock = Any()

        init {
            Thread {
                val buf = ByteArray(4096)
                while (running) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                    } catch (_: Exception) {
                        return@Thread
                    }
                    client = dp.socketAddress
                    val p = PacketCodec.decode(buf, dp.length)
                    receivedPackets.add(RecordedPacket(p.messageId, p.body))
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
                                        // Empty AttachmentData block so attachment transition finalizes.
                                        .u8(0)
                                        .toByteArray(),
                                    true,
                                ),
                            )
                        }

                        Msg.AgentWearablesRequest -> {
                            val r = WireReader(p.body)
                            val reqAgent = r.uuid()
                            val reqSession = r.uuid()
                            send(
                                Outgoing(
                                    Msg.AgentWearablesUpdate,
                                    WireWriter().uuid(reqAgent).uuid(reqSession).u32(1L).u8(0).toByteArray(),
                                    true,
                                ),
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
                    }
                    activitySignal.signal()
                }
            }.apply {
                isDaemon = true
                start()
            }
        }

        suspend fun awaitCondition(what: String, predicate: () -> Boolean): Boolean = activitySignal.awaitValue(what = what) { if (predicate()) true else null }

        fun inject(m: Outgoing) = send(m)

        private fun send(m: Outgoing, zero: Boolean = false) {
            synchronized(sendLock) {
                val c = client ?: return
                val s = ++seq
                val flags = if (m.reliable) PacketFlags.RELIABLE else 0
                val bytes = if (zero) PacketCodec.encodeZeroCoded(s, flags, m.id, m.body) else PacketCodec.encode(s, flags, m.id, m.body)
                socket.send(DatagramPacket(bytes, bytes.size, c))
            }
        }

        override fun close() {
            running = false
            socket.close()
        }
    }

    private fun parseObjectDropLocalIds(body: ByteArray): List<Long> {
        val r = WireReader(body)
        val _ = r.uuid()
        val _ = r.uuid()
        val count = r.u8()
        return List(count) { r.u32() }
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
        ) = HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))
    }

    private fun buildLogin(
        sim: RecordingSim,
        rootId: UUID,
        cofId: UUID,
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
        ),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(
        session: ViewerSession,
        items: Map<UUID, List<InventoryItem>>,
        loaded: Set<UUID>,
    ) {
        val current = session.inventory.value
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = current.copy(items = items, loaded = loaded)
    }

    private fun outfitMutationMutex(session: ViewerSession): Mutex {
        val field = ViewerSession::class.java.getDeclaredField("outfitMutationMutex")
        field.isAccessible = true
        return field.get(session) as Mutex
    }

    private fun encodeOwnerSay(
        sourceId: UUID,
        ownerId: UUID,
        fromName: String,
        message: String,
    ): Outgoing = Outgoing(
        Msg.ChatFromSimulator,
        WireWriter()
            .str1(fromName)
            .uuid(sourceId)
            .uuid(ownerId)
            .u8(2)
            .u8(8)
            .u8(1)
            .vec3(128f, 128f, 25f)
            .str2(message)
            .toByteArray(),
        true,
    )

    private fun encodeAttachmentState(pointId: Int): Int {
        val p = pointId and 0x7F
        return ((p and 0x0F) shl 4) or ((p and 0xF0) shr 4)
    }

    private fun encodeFullObjectUpdate(
        localId: Long,
        fullId: UUID,
        parentId: Long,
        stateByte: Int,
        nameValue: String,
        pcode: Int,
        updateFlags: Long,
    ): ByteArray = WireWriter()
        .u64(0L).u16(0)
        .u8(1)
        .u32(localId).u8(stateByte)
        .uuid(fullId).u32(0L)
        .u8(pcode).u8(3).u8(0)
        .vec3(0.5f, 0.5f, 0.5f)
        .bin1(ByteArray(0))
        .u32(parentId)
        .u32(updateFlags)
        .u8(0x10).u8(1)
        .u16(0).u16(0)
        .u8(100).u8(100)
        .u8(0).u8(0)
        .u8(0).u8(0).u8(0)
        .u8(0).u8(0)
        .u8(0).u8(0)
        .u16(0).u16(0).u16(0)
        .bin2(ByteArray(0)).bin1(ByteArray(0))
        .str2(nameValue).bin2(ByteArray(0))
        .str1("").bytes(ByteArray(4)).str1("")
        .bin1(ByteArray(0))
        .bin1(ByteArray(0))
        .uuid(Messages.NULL_UUID).uuid(Messages.NULL_UUID).f32(0f).u8(0).f32(0f)
        .u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
        .toByteArray()
}
