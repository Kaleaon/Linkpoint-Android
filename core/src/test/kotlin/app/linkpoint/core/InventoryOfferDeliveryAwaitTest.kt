package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class InventoryOfferDeliveryAwaitTest {

    private val invRoot = UUID.fromString("10000000-0000-0000-0000-000000000001")
    private val objectsFolder = UUID.fromString("10000000-0000-0000-0000-000000000002")
    private val notecardsFolder = UUID.fromString("10000000-0000-0000-0000-000000000003")
    private val landmarksFolder = UUID.fromString("10000000-0000-0000-0000-000000000004")
    private val receivedItemsFolder = UUID.fromString("10000000-0000-0000-0000-000000000005")

    private val skeleton = listOf(
        InventoryFolder(invRoot, null, "My Inventory", 8, 1),
        InventoryFolder(objectsFolder, invRoot, "Objects", 6, 1),
        InventoryFolder(notecardsFolder, invRoot, "Notecards", 7, 1),
        InventoryFolder(landmarksFolder, invRoot, "Landmarks", 3, 1),
        InventoryFolder(receivedItemsFolder, invRoot, "Received Items", 50, 1),
    )

    private class ObservingDatagramSocket(
        private val onImprovedImSend: () -> Unit,
    ) : DatagramSocket() {
        override fun send(p: DatagramPacket) {
            val pkt = PacketCodec.decode(p.data, p.length)
            if (pkt.messageId == Msg.ImprovedInstantMessage) {
                onImprovedImSend()
            }
            super.send(p)
        }
    }

    private class OfferDeliveryTestSim(
        private val dropFirstCompleteAgentMovement: Boolean = false,
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val agentId: UUID = UUID.randomUUID()
        val sessionId: UUID = UUID.randomUUID()
        val completeAgentMovementCount = AtomicInteger(0)
        private val outSeq = AtomicInteger(0)

        @Volatile
        private var peer: SocketAddress? = null

        val imsReceived = CopyOnWriteArrayList<Incoming.InstantMessage>()
        private val imQueue = LinkedBlockingQueue<Incoming.InstantMessage>()

        fun awaitNextIm(timeoutMs: Long = 2_000L): Incoming.InstantMessage = requireNotNull(imQueue.poll(timeoutMs, TimeUnit.MILLISECONDS)) {
            "Timed out waiting for ImprovedInstantMessage"
        }

        private val thread = Thread(::loop, "offer-delivery-test-sim").apply {
            isDaemon = true
            start()
        }

        private fun send(msg: Outgoing) {
            val dest = peer ?: return
            val bytes = PacketCodec.encode(
                sequence = outSeq.incrementAndGet(),
                flags = if (msg.reliable) PacketFlags.RELIABLE else 0,
                messageId = msg.id,
                body = msg.body,
            )
            socket.send(DatagramPacket(bytes, bytes.size, dest))
        }

        private fun loop() {
            val buf = ByteArray(65_536)
            while (!socket.isClosed) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: Throwable) {
                    break
                }
                peer = dp.socketAddress
                val pkt = PacketCodec.decode(dp.data, dp.length)
                if (pkt.reliable) {
                    send(Messages.packetAck(listOf(pkt.sequence)))
                }
                when (pkt.messageId) {
                    Msg.CompleteAgentMovement -> {
                        val attempt = completeAgentMovementCount.incrementAndGet()
                        if (dropFirstCompleteAgentMovement && attempt == 1) {
                            continue
                        }
                        val w = WireWriter()
                        w.uuid(agentId)
                        w.uuid(sessionId)
                        w.vec3(128f, 128f, 25f)
                        w.vec3(1f, 0f, 0f)
                        w.u64(0x0000_0100_0000_0100L)
                        w.u32(0)
                        w.u16(0)
                        send(Outgoing(Msg.AgentMovementComplete, w.toByteArray(), reliable = true))
                    }

                    Msg.LogoutRequest -> {
                        val w = WireWriter()
                        w.uuid(agentId)
                        w.uuid(sessionId)
                        w.u8(0)
                        send(Outgoing(Msg.LogoutReply, w.toByteArray(), reliable = true))
                    }

                    Msg.ImprovedInstantMessage -> {
                        val parsed = Messages.parse(Msg.ImprovedInstantMessage, pkt.body)
                        if (parsed is Incoming.InstantMessage) {
                            imsReceived += parsed
                            val _ = imQueue.offer(parsed)
                        }
                    }
                }
            }
        }

        override fun close() {
            socket.close()
            thread.join(2_000)
        }
    }

    private fun login(sim: OfferDeliveryTestSim): LoginResult = LoginResult(
        agentId = sim.agentId.toString(),
        sessionId = sim.sessionId.toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "http://127.0.0.1/cap/seed",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256_000,
        regionY = 256_000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = invRoot.toString(),
        inventorySkeleton = skeleton,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun makeItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID,
        name: String,
        assetType: Int = 6,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = assetType,
        description = "",
        assetId = UUID.randomUUID(),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryItem.PERM_ALL,
        nextOwnerMask = InventoryItem.PERM_ALL,
    )

    private fun buildFetchInventoryHttp(
        fetchedFolders: CopyOnWriteArrayList<UUID>,
        folderItemsByFolderId: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): FakeHttp = FakeHttp { url, body ->
        when (url) {
            "http://127.0.0.1/cap/seed" -> HttpResponse(
                200,
                Llsd.toXml(
                    mapOf("FetchInventoryDescendents2" to "http://127.0.0.1/cap/fetch-inv"),
                ).toByteArray(),
            )

            "http://127.0.0.1/cap/fetch-inv" -> {
                val parsed = Llsd.parseXml(body) as? Map<*, *>
                val reqFolders = (parsed?.get("folders") as? List<*>) ?: emptyList<Any?>()
                val responseFolders = reqFolders.mapNotNull { entry ->
                    val map = entry as? Map<*, *> ?: return@mapNotNull null
                    val fid = map["folder_id"] as? UUID ?: return@mapNotNull null
                    fetchedFolders += fid
                    val items = folderItemsByFolderId[fid].orEmpty()
                    mapOf(
                        "folder_id" to fid,
                        "agent_id" to Messages.NULL_UUID,
                        "owner_id" to Messages.NULL_UUID,
                        "version" to 2,
                        "descendents" to items.size,
                        "categories" to emptyList<Any>(),
                        "items" to items.map { item ->
                            mapOf(
                                "item_id" to item.id,
                                "parent_id" to item.parentId,
                                "name" to item.name,
                                "desc" to item.description,
                                "type" to item.assetType,
                                "inv_type" to item.invType,
                                "asset_id" to (item.assetId ?: Messages.NULL_UUID),
                                "flags" to item.flags,
                                "created_at" to item.creationDate,
                                "permissions" to mapOf(
                                    "base_mask" to item.baseMask.toInt(),
                                    "owner_mask" to item.ownerMask.toInt(),
                                    "group_mask" to item.groupMask.toInt(),
                                    "everyone_mask" to item.everyoneMask.toInt(),
                                    "next_owner_mask" to item.nextOwnerMask.toInt(),
                                    "creator_id" to item.creatorId,
                                    "owner_id" to item.ownerId,
                                    "last_owner_id" to item.lastOwnerId,
                                    "group_id" to item.groupId,
                                ),
                            )
                        },
                    )
                }
                HttpResponse(
                    200,
                    Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray(),
                )
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    @Test
    fun taskInventoryOfferSubscribesBeforeSendAndSkipsFallbackFetchOnLiveDelivery() = runTest {
        OfferDeliveryTestSim().use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val existingNotecard = makeItem(parentId = notecardsFolder, name = "Existing Note", assetType = 7)
            val http = buildFetchInventoryHttp(
                fetchedFolders = fetchedFolders,
                folderItemsByFolderId = mapOf(notecardsFolder to listOf(existingNotecard)),
            )
            val deliveryScheduler = TestCoroutineScheduler()
            val dispatcher = UnconfinedTestDispatcher(deliveryScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
            var subscriptionCountAtSend = -1
            lateinit var session: ViewerSession
            session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                inventoryOfferDeliveryTimeoutMs = 3_500L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                        socketFactory = {
                            ObservingDatagramSocket {
                                if (subscriptionCountAtSend < 0) {
                                    subscriptionCountAtSend = session._inventoryDeliveries.subscriptionCount.value
                                }
                            }
                        },
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                session.fetchInventoryFolder(notecardsFolder)
                assertTrue(notecardsFolder in session.inventory.value.loaded)
                fetchedFolders.clear()

                val offerId = UUID.randomUUID()
                val deliveredItem = makeItem(parentId = notecardsFolder, name = "Vendor Manual", assetType = 7)
                val offer = PendingOffer.InventoryOffer(
                    id = offerId,
                    fromName = "Vendor Kiosk",
                    text = "Vendor Manual",
                    fromId = UUID.randomUUID(),
                    assetType = 7,
                    objectId = null,
                    isTaskOffer = true,
                )

                session.acceptOffer(offer)
                val acceptIm = withContext(Dispatchers.Default) {
                    sim.awaitNextIm()
                }
                assertTrue(
                    "inventoryDeliveries listener must be subscribed before TASK_INVENTORY_ACCEPTED is sent",
                    subscriptionCountAtSend > 0,
                )
                assertEquals(ImDialog.TASK_INVENTORY_ACCEPTED, acceptIm.dialog)
                assertTrue("Target folder must remain loaded while awaiting live delivery", notecardsFolder in session.inventory.value.loaded)

                // Live simulator push arrives before the 3500 ms delivery timeout.
                deliveryScheduler.advanceTimeBy(200L)
                deliveryScheduler.runCurrent()
                session.mergeLiveInventoryUpdate(folders = emptyList(), items = listOf(deliveredItem))
                deliveryScheduler.runCurrent()

                // Advance well past the delivery timeout and confirm no fallback fetch runs.
                deliveryScheduler.advanceTimeBy(5_000L)
                deliveryScheduler.runCurrent()

                assertTrue("Fallback folder fetch must be skipped after live delivery", fetchedFolders.isEmpty())
                assertNotNull(session.inventory.value.findItem(deliveredItem.id))
                assertTrue(notecardsFolder in session.inventory.value.loaded)
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun taskInventoryOfferFallsBackToForcedFolderFetchOnTimeout() = runTest {
        OfferDeliveryTestSim().use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val fallbackItem = makeItem(parentId = notecardsFolder, name = "Fallback Manual", assetType = 7)
            val http = buildFetchInventoryHttp(
                fetchedFolders = fetchedFolders,
                folderItemsByFolderId = mapOf(notecardsFolder to listOf(fallbackItem)),
            )
            val deliveryScheduler = TestCoroutineScheduler()
            val dispatcher = UnconfinedTestDispatcher(deliveryScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                inventoryOfferDeliveryTimeoutMs = 3_500L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                session.fetchInventoryFolder(notecardsFolder)
                assertTrue(notecardsFolder in session.inventory.value.loaded)
                fetchedFolders.clear()

                val offer = PendingOffer.InventoryOffer(
                    id = UUID.randomUUID(),
                    fromName = "OpenSim Vendor",
                    text = "Fallback Manual",
                    fromId = UUID.randomUUID(),
                    assetType = 7,
                    objectId = null,
                    isTaskOffer = true,
                )

                session.acceptOffer(offer)
                val _ = withContext(Dispatchers.Default) {
                    sim.awaitNextIm()
                }

                // Before timeout expires, no fallback fetch should have started.
                deliveryScheduler.advanceTimeBy(3_499L)
                deliveryScheduler.runCurrent()
                assertTrue("Fallback fetch must not start before delivery timeout expires", fetchedFolders.isEmpty())

                // Once timeout expires without a live delivery, force-fetch runs.
                deliveryScheduler.advanceTimeBy(1L)
                deliveryScheduler.runCurrent()
                assertEquals(listOf(notecardsFolder), fetchedFolders.toList())
                assertNotNull(session.inventory.value.findItem(fallbackItem.id))
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun avatarInventoryOfferSkipsFetchWhenObjectAlreadyInLocalCache() = runTest {
        OfferDeliveryTestSim().use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val preDeliveredItem = makeItem(parentId = objectsFolder, name = "Gift Box", assetType = 6)
            val http = buildFetchInventoryHttp(
                fetchedFolders = fetchedFolders,
                folderItemsByFolderId = mapOf(objectsFolder to emptyList()),
            )
            val deliveryScheduler = TestCoroutineScheduler()
            val dispatcher = UnconfinedTestDispatcher(deliveryScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                inventoryOfferDeliveryTimeoutMs = 3_500L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                session.fetchInventoryFolder(objectsFolder)
                fetchedFolders.clear()

                // Avatar-to-avatar offer delivers the item before acceptance.
                session.mergeLiveInventoryUpdate(folders = emptyList(), items = listOf(preDeliveredItem))
                assertNotNull(session.inventory.value.findItem(preDeliveredItem.id))

                val offer = PendingOffer.InventoryOffer(
                    id = UUID.randomUUID(),
                    fromName = "Friend Resident",
                    text = "Gift Box",
                    fromId = UUID.randomUUID(),
                    assetType = 6,
                    objectId = preDeliveredItem.id,
                    isTaskOffer = false,
                )

                session.acceptOffer(offer)
                val acceptIm = withContext(Dispatchers.Default) {
                    sim.awaitNextIm()
                }
                assertEquals(ImDialog.INVENTORY_ACCEPTED, acceptIm.dialog)

                deliveryScheduler.advanceTimeBy(5_000L)
                deliveryScheduler.runCurrent()

                assertTrue(
                    "Already-cached avatar offer must not overwrite folder with a fetch",
                    fetchedFolders.isEmpty(),
                )
                assertNotNull(session.inventory.value.findItem(preDeliveredItem.id))
                assertTrue(objectsFolder in session.inventory.value.loaded)
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun avatarInventoryOfferMatchesExpectedObjectIdAndFallsBackOnTimeoutWhenMissing() = runTest {
        OfferDeliveryTestSim().use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val http = buildFetchInventoryHttp(fetchedFolders = fetchedFolders)
            val deliveryScheduler = TestCoroutineScheduler()
            val dispatcher = UnconfinedTestDispatcher(deliveryScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                inventoryOfferDeliveryTimeoutMs = 3_500L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                fetchedFolders.clear()

                // Case 1: Live delivery arrives matching expectedObjectId (even in a custom subfolder).
                val customFolderId = UUID.randomUUID()
                val liveItem = makeItem(parentId = customFolderId, name = "Delivered Outfit", assetType = 6)
                val liveOffer = PendingOffer.InventoryOffer(
                    id = UUID.randomUUID(),
                    fromName = "Friend Resident",
                    text = "Delivered Outfit",
                    fromId = UUID.randomUUID(),
                    assetType = 6,
                    objectId = liveItem.id,
                    isTaskOffer = false,
                )
                session.acceptOffer(liveOffer)
                val _ = withContext(Dispatchers.Default) {
                    sim.awaitNextIm()
                }

                session.mergeLiveInventoryUpdate(
                    folders = listOf(InventoryFolder(customFolderId, invRoot, "Custom", -1, 1)),
                    items = listOf(liveItem),
                )
                deliveryScheduler.advanceTimeBy(5_000L)
                deliveryScheduler.runCurrent()
                assertTrue("Matching expectedObjectId delivery must skip fallback fetch", fetchedFolders.isEmpty())

                // Case 2: No live delivery arrives -> fallback fetches both Objects and Received Items.
                val timeoutOffer = PendingOffer.InventoryOffer(
                    id = UUID.randomUUID(),
                    fromName = "Friend Resident",
                    text = "Delayed Gift",
                    fromId = UUID.randomUUID(),
                    assetType = 6,
                    objectId = UUID.randomUUID(),
                    isTaskOffer = false,
                )
                session.acceptOffer(timeoutOffer)
                val _ = withContext(Dispatchers.Default) {
                    sim.awaitNextIm()
                }

                deliveryScheduler.advanceTimeBy(3_500L)
                deliveryScheduler.runCurrent()
                assertEquals(listOf(objectsFolder, receivedItemsFolder), fetchedFolders.toList())
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun groupNoticeAttachmentSubscribesBeforeSendAndSkipsFallbackFetchOnLiveDelivery() = runTest {
        OfferDeliveryTestSim().use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val http = buildFetchInventoryHttp(fetchedFolders = fetchedFolders)
            val deliveryScheduler = TestCoroutineScheduler()
            val dispatcher = UnconfinedTestDispatcher(deliveryScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
            var subscriptionCountAtSend = -1
            lateinit var session: ViewerSession
            session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                inventoryOfferDeliveryTimeoutMs = 3_500L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                        socketFactory = {
                            ObservingDatagramSocket {
                                if (subscriptionCountAtSend < 0) {
                                    subscriptionCountAtSend = session._inventoryDeliveries.subscriptionCount.value
                                }
                            }
                        },
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                session.fetchInventoryFolder(landmarksFolder)
                assertTrue(landmarksFolder in session.inventory.value.loaded)
                fetchedFolders.clear()

                val notice = GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = UUID.randomUUID(),
                    groupName = "Music Club",
                    senderName = "DJ",
                    subject = "Tonight's Show",
                    body = "Teleport here!",
                    timestampMs = 1_700_000_000_000L,
                    hasAttachment = true,
                    attachmentName = "Venue LM",
                    attachmentAssetType = 3,
                    attachmentState = NoticeAttachmentState.AVAILABLE,
                )

                session.acceptGroupNoticeAttachment(notice)
                val acceptIm = withContext(Dispatchers.Default) {
                    sim.awaitNextIm()
                }
                assertTrue(
                    "inventoryDeliveries listener must be subscribed before GROUP_NOTICE_INVENTORY_ACCEPTED is sent",
                    subscriptionCountAtSend > 0,
                )
                assertEquals(ImDialog.GROUP_NOTICE_INVENTORY_ACCEPTED, acceptIm.dialog)
                assertTrue(landmarksFolder in session.inventory.value.loaded)

                val deliveredLm = makeItem(parentId = landmarksFolder, name = "Venue LM", assetType = 3)
                deliveryScheduler.advanceTimeBy(150L)
                deliveryScheduler.runCurrent()
                session.mergeLiveInventoryUpdate(folders = emptyList(), items = listOf(deliveredLm))
                deliveryScheduler.runCurrent()

                deliveryScheduler.advanceTimeBy(5_000L)
                deliveryScheduler.runCurrent()
                assertTrue("Fallback folder fetch must be skipped after live group notice delivery", fetchedFolders.isEmpty())
                assertNotNull(session.inventory.value.findItem(deliveredLm.id))
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun groupNoticeAttachmentFallsBackToForcedFolderFetchOnTimeout() = runTest {
        OfferDeliveryTestSim().use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val fallbackLm = makeItem(parentId = landmarksFolder, name = "Fallback Venue LM", assetType = 3)
            val http = buildFetchInventoryHttp(
                fetchedFolders = fetchedFolders,
                folderItemsByFolderId = mapOf(landmarksFolder to listOf(fallbackLm)),
            )
            val deliveryScheduler = TestCoroutineScheduler()
            val dispatcher = UnconfinedTestDispatcher(deliveryScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                inventoryOfferDeliveryTimeoutMs = 3_500L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                session.fetchInventoryFolder(landmarksFolder)
                fetchedFolders.clear()

                val notice = GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = UUID.randomUUID(),
                    groupName = "Music Club",
                    senderName = "DJ",
                    subject = "Tonight's Show",
                    body = "Teleport here!",
                    timestampMs = 1_700_000_000_000L,
                    hasAttachment = true,
                    attachmentName = "Fallback Venue LM",
                    attachmentAssetType = 3,
                    attachmentState = NoticeAttachmentState.AVAILABLE,
                )

                session.acceptGroupNoticeAttachment(notice)
                val _ = withContext(Dispatchers.Default) {
                    sim.awaitNextIm()
                }

                deliveryScheduler.advanceTimeBy(3_499L)
                deliveryScheduler.runCurrent()
                assertTrue("Fallback fetch must not start before delivery timeout expires", fetchedFolders.isEmpty())

                deliveryScheduler.advanceTimeBy(1L)
                deliveryScheduler.runCurrent()
                assertEquals(listOf(landmarksFolder), fetchedFolders.toList())
                assertNotNull(session.inventory.value.findItem(fallbackLm.id))
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun disconnectCancelsPendingOfferAndGroupNoticeDeliveryWaits() = runTest {
        OfferDeliveryTestSim().use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val http = buildFetchInventoryHttp(fetchedFolders = fetchedFolders)
            val deliveryScheduler = TestCoroutineScheduler()
            val dispatcher = UnconfinedTestDispatcher(deliveryScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                inventoryOfferDeliveryTimeoutMs = 3_500L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                fetchedFolders.clear()

                val taskOffer = PendingOffer.InventoryOffer(
                    id = UUID.randomUUID(),
                    fromName = "Vendor Kiosk",
                    text = "Store Manual",
                    fromId = UUID.randomUUID(),
                    assetType = 7,
                    objectId = null,
                    isTaskOffer = true,
                )
                val notice = GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = UUID.randomUUID(),
                    groupName = "Music Club",
                    senderName = "DJ",
                    subject = "Tonight's Show",
                    body = "Teleport here!",
                    timestampMs = 1_700_000_000_000L,
                    hasAttachment = true,
                    attachmentName = "Venue LM",
                    attachmentAssetType = 3,
                    attachmentState = NoticeAttachmentState.AVAILABLE,
                )

                session.acceptOffer(taskOffer)
                session.acceptGroupNoticeAttachment(notice)
                withContext(Dispatchers.Default) {
                    val _ = sim.awaitNextIm()
                    val _ = sim.awaitNextIm()
                }
                assertTrue(
                    "Both delivery listeners should be active before disconnect",
                    session._inventoryDeliveries.subscriptionCount.value >= 2,
                )

                // Disconnect before timeout expires; pending wait coroutines must cancel cleanly.
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                assertEquals(
                    "All inventoryDeliveries listeners must be cancelled on disconnect",
                    0,
                    session._inventoryDeliveries.subscriptionCount.value,
                )

                deliveryScheduler.advanceTimeBy(5_000L)
                deliveryScheduler.runCurrent()
                assertTrue("No fallback folder fetches may run after disconnect", fetchedFolders.isEmpty())
                assertFalse(notecardsFolder in session.inventory.value.loaded)
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun handshakeRetriesCompleteAgentMovementWhenSessionScopeUsesPausedTestScheduler() = runTest {
        OfferDeliveryTestSim(dropFirstCompleteAgentMovement = true).use { sim ->
            val fetchedFolders = CopyOnWriteArrayList<UUID>()
            val http = buildFetchInventoryHttp(fetchedFolders = fetchedFolders)
            val pausedScheduler = TestCoroutineScheduler()
            val pausedDispatcher = UnconfinedTestDispatcher(pausedScheduler)
            val sessionScope = CoroutineScope(SupervisorJob() + pausedDispatcher)
            val session = createTestViewerSession(
                http = http,
                scope = sessionScope,
                handshakeTimeoutMs = 5_000L,
                movementRetryIntervalMs = 100L,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                withContext(Dispatchers.Default) {
                    session.connect(login(sim))
                }
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                assertTrue(
                    "Expected movementRetryJob to resend CompleteAgentMovement on caller dispatcher, got ${sim.completeAgentMovementCount.get()}",
                    sim.completeAgentMovementCount.get() >= 2,
                )
                assertEquals(
                    "Paused sessionScope TestCoroutineScheduler must not have needed manual advancement",
                    0L,
                    pausedScheduler.currentTime,
                )
            } finally {
                withContext(Dispatchers.Default) {
                    session.logout()
                }
                sessionScope.cancel()
            }
        }
    }
}
