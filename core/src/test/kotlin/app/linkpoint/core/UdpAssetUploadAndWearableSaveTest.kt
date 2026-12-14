package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class UdpAssetUploadAndWearableSaveTest {
    private val rootId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
    private val bodyPartsId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002")
    private val cofId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000003")
    private val shapeItemId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001")
    private val oldShapeAssetId = UUID.fromString("cccccccc-0000-4000-8000-000000000001")

    private fun buildLogin(sim: FakeSim, secureSessionId: UUID = UUID.randomUUID()) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = secureSessionId.toString(),
        circuitCode = 202,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "http://sim.test/seed",
        firstName = "Resident",
        lastName = "Xfer",
        regionX = sim.gridX * 256,
        regionY = sim.gridY * 256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildNonSsaHttp(
        includeNewFileCap: Boolean = false,
        shapeOwnerMask: Long = InventoryItem.PERM_ALL,
        onNewFileUpload: ((ByteArray) -> Pair<UUID, UUID>)? = null,
    ): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
            url.contains("bodypart_id=") -> HttpResponse(
                200,
                LLWearable.createDefault(WearableType.SHAPE, "Everyday Shape").serializeBytes(),
            )

            else -> HttpResponse(404, ByteArray(0))
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = when (url) {
            "http://sim.test/seed" -> {
                val caps = linkedMapOf(
                    "FetchInventoryDescendents2" to "http://sim.test/fetch",
                    "ViewerAsset" to "http://sim.test/viewer-asset",
                )
                if (includeNewFileCap) {
                    caps["NewFileAgentInventory"] = "http://sim.test/new-file"
                }
                HttpResponse(200, Llsd.toXml(caps).toByteArray())
            }

            "http://sim.test/fetch" -> {
                val requestedIds = ((Llsd.parseXml(body) as? Map<*, *>)?.get("folders") as? List<*>)
                    .orEmpty()
                    .mapNotNull { (it as? Map<*, *>)?.get("folder_id") as? UUID }
                val folders = buildList {
                    if (bodyPartsId in requestedIds || requestedIds.isEmpty()) {
                        add(
                            mapOf(
                                "folder_id" to bodyPartsId,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to shapeItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "Everyday Shape",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "asset_id" to oldShapeAssetId,
                                        "flags" to WearableType.SHAPE.code,
                                        "permissions" to mapOf(
                                            "base_mask" to shapeOwnerMask.toInt(),
                                            "owner_mask" to shapeOwnerMask.toInt(),
                                        ),
                                    ),
                                ),
                            ),
                        )
                    }
                    if (cofId in requestedIds) {
                        add(
                            mapOf(
                                "folder_id" to cofId,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            ),
                        )
                    }
                }
                HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
            }

            "http://sim.test/new-file" -> HttpResponse(
                200,
                Llsd.toXml(
                    mapOf(
                        "state" to "upload",
                        "uploader" to "http://sim.test/new-file-upload",
                        "upload_price" to 0,
                    ),
                ).toByteArray(),
            )

            "http://sim.test/new-file-upload" -> {
                val (newItemId, newAssetId) = onNewFileUpload?.invoke(body) ?: (UUID.randomUUID() to UUID.randomUUID())
                HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "new_inventory_item" to newItemId,
                            "new_asset" to newAssetId,
                        ),
                    ).toByteArray(),
                )
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun injectWornShape(sim: FakeSim) {
        val body = WireWriter()
            .uuid(sim.agent)
            .uuid(UUID.randomUUID())
            .u32(1L)
            .u8(1)
            .uuid(shapeItemId)
            .uuid(oldShapeAssetId)
            .u8(WearableType.SHAPE.code)
            .toByteArray()
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, body, true))
    }

    @Test
    fun deriveAssetIdMatchesMd5CombineOfTransactionAndSecureSession() {
        val txId = UUID.fromString("12345678-9abc-4def-8123-456789abcdef")
        val secId = UUID.fromString("fedcba98-7654-4321-8fed-cba987654321")
        val expectedBytes = MessageDigest.getInstance("MD5").digest(
            WireWriter().uuid(txId).uuid(secId).toByteArray(),
        )
        val expected = WireReader(expectedBytes).uuid()
        assertEquals(expected, UdpAssetUploader.deriveAssetId(txId, secId))
    }

    @Test
    fun messagesParseRoundTripsRequestXferAndConfirmXferPacket() {
        val vfileId = UUID.randomUUID()
        val reqOut = Messages.requestXfer(
            xferId = 0x1122334455667788L,
            filename = "",
            filePath = 0,
            deleteOnCompletion = false,
            useBigPackets = true,
            vFileId = vfileId,
            vFileType = 13,
        )
        val reqIn = Messages.parse(Msg.RequestXfer, reqOut.body) as Incoming.RequestXfer
        assertEquals(0x1122334455667788L, reqIn.xferId)
        assertEquals("", reqIn.filename)
        assertEquals(0, reqIn.filePath)
        assertFalse(reqIn.deleteOnCompletion)
        assertTrue(reqIn.useBigPackets)
        assertEquals(vfileId, reqIn.vFileId)
        assertEquals(13, reqIn.vFileType)

        val confOut = Messages.confirmXferPacket(xferId = 42L, packet = 7L)
        val confIn = Messages.parse(Msg.ConfirmXferPacket, confOut.body) as Incoming.ConfirmXferPacket
        assertEquals(42L, confIn.xferId)
        assertEquals(7, confIn.packetNum)
    }

    @Test
    fun uploaderHandlesMultiPacketXferWithRetransmissionAndBigPackets() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sent = CopyOnWriteArrayList<Outgoing>()
        val sentSignal = TestSignal()
        val uploader = UdpAssetUploader(
            scope = scope,
            sendPacket = {
                sent += it
                sentSignal.signal()
            },
            uploadTimeoutMs = 5_000L,
            xferRetryIntervalMs = 40L,
            xferMaxRetries = 4,
        )
        try {
            val secureId = UUID.randomUUID()
            val payload = ByteArray(2_650) { (it % 251).toByte() }
            val txId = UUID.randomUUID()
            val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)

            val uploadDeferred = async {
                uploader.upload(assetType = 13, payload = payload, secureSessionId = secureId, transactionId = txId)
            }

            // 1. Expect empty-body AssetUploadRequest for >1000-byte payload.
            sentSignal.awaitCondition(what = "AssetUploadRequest sent") {
                sent.any { it.id == Msg.AssetUploadRequest }
            }
            val req = sent.first { it.id == Msg.AssetUploadRequest }
            val rr = WireReader(req.body)
            assertEquals(txId, rr.uuid())
            assertEquals(13, rr.u8())
            rr.bool()
            rr.bool()
            assertEquals(0, rr.bin2().size)

            // 2. Simulator requests Xfer (standard 1000-byte chunks -> 3 packets: 0, 1, 2).
            val xferId = 9001L
            assertTrue(
                uploader.onRequestXfer(
                    Incoming.RequestXfer(
                        xferId = xferId,
                        filename = "",
                        filePath = 0,
                        deleteOnCompletion = false,
                        useBigPackets = false,
                        vFileId = expectedAsset,
                        vFileType = 13,
                    ),
                ),
            )

            // Wait for packet 0 and allow one retransmission before confirming.
            sentSignal.awaitCondition(what = "packet 0 + 1 retransmission") {
                sent.count {
                    it.id == Msg.SendXferPacket &&
                        (Messages.parse(Msg.SendXferPacket, it.body) as Incoming.SendXferPacket).packetNum == 0
                } >= 2
            }

            val reassembled = ByteArrayOutputStream()
            val pkt0 = Messages.parse(
                Msg.SendXferPacket,
                sent.first { it.id == Msg.SendXferPacket }.body,
            ) as Incoming.SendXferPacket
            assertEquals(0, pkt0.packetNum)
            assertFalse(pkt0.isLastPacket)
            val declaredTotal = WireReader(pkt0.data).s32()
            assertEquals(payload.size, declaredTotal)
            reassembled.write(pkt0.data, 4, pkt0.data.size - 4)

            assertTrue(uploader.onConfirmXferPacket(Incoming.ConfirmXferPacket(xferId, 0L)))

            sentSignal.awaitCondition(what = "SendXferPacket #1") {
                sent.any {
                    it.id == Msg.SendXferPacket &&
                        (Messages.parse(Msg.SendXferPacket, it.body) as Incoming.SendXferPacket).packetNum == 1
                }
            }
            val pkt1 = sent.mapNotNull {
                if (it.id == Msg.SendXferPacket) {
                    Messages.parse(Msg.SendXferPacket, it.body) as Incoming.SendXferPacket
                } else {
                    null
                }
            }.first { it.packetNum == 1 }
            assertFalse(pkt1.isLastPacket)
            reassembled.write(pkt1.data)
            assertTrue(uploader.onConfirmXferPacket(Incoming.ConfirmXferPacket(xferId, 1L)))

            sentSignal.awaitCondition(what = "SendXferPacket #2") {
                sent.any {
                    it.id == Msg.SendXferPacket &&
                        (Messages.parse(Msg.SendXferPacket, it.body) as Incoming.SendXferPacket).packetNum == 2
                }
            }
            val pkt2 = sent.mapNotNull {
                if (it.id == Msg.SendXferPacket) {
                    Messages.parse(Msg.SendXferPacket, it.body) as Incoming.SendXferPacket
                } else {
                    null
                }
            }.first { it.packetNum == 2 }
            assertTrue(pkt2.isLastPacket)
            reassembled.write(pkt2.data)
            assertTrue(uploader.onConfirmXferPacket(Incoming.ConfirmXferPacket(xferId, 2L)))

            assertArrayEquals(payload, reassembled.toByteArray())

            // 3. Simulator confirms AssetUploadComplete.
            assertTrue(uploader.onAssetUploadComplete(Incoming.AssetUploadComplete(expectedAsset, 13, true)))
            val result = uploadDeferred.await()
            assertEquals(txId, result.transactionId)
            assertEquals(expectedAsset, result.assetId)
            assertEquals(0, uploader.pendingCount)
            assertEquals(0, uploader.activeXferCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun uploaderCorrelatesConcurrentUploadsByDerivedAssetIdOutOfOrder() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sent = CopyOnWriteArrayList<Outgoing>()
        val sentSignal = TestSignal()
        val uploader = UdpAssetUploader(
            scope = scope,
            sendPacket = {
                sent += it
                sentSignal.signal()
            },
        )
        try {
            val secureId = UUID.randomUUID()
            val tx1 = UUID.randomUUID()
            val tx2 = UUID.randomUUID()
            val asset1 = UdpAssetUploader.deriveAssetId(tx1, secureId)
            val asset2 = UdpAssetUploader.deriveAssetId(tx2, secureId)

            val d1 = async { uploader.upload(13, "shape-1".toByteArray(), secureId, tx1) }
            val d2 = async { uploader.upload(5, "shirt-2".toByteArray(), secureId, tx2) }
            sentSignal.awaitCondition(what = "2 concurrent upload requests") { sent.size >= 2 }

            // Complete upload #2 BEFORE upload #1 to verify correlation by asset ID, not FIFO.
            assertTrue(uploader.onAssetUploadComplete(Incoming.AssetUploadComplete(asset2, 5, true)))
            val res2 = d2.await()
            assertEquals(tx2, res2.transactionId)
            assertEquals(asset2, res2.assetId)
            assertFalse(d1.isCompleted)

            assertTrue(uploader.onAssetUploadComplete(Incoming.AssetUploadComplete(asset1, 13, true)))
            val res1 = d1.await()
            assertEquals(tx1, res1.transactionId)
            assertEquals(asset1, res1.assetId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveWearableInPlaceStreamsLargeWearableOverXferAndBindsConfirmedTransaction(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = ViewerSession(
                http = buildNonSsaHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val secureId = UUID.randomUUID()
                session.connect(buildLogin(sim, secureId))
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                    it["FetchInventoryDescendents2"] != null
                }
                session.fetchInventoryFolder(bodyPartsId)
                injectWornShape(sim)
                val _ = session.wornWearables.awaitState(what = "worn shape with oldShapeAssetId") {
                    it[WearableType.SHAPE]?.firstOrNull()?.assetId == oldShapeAssetId
                }

                // Build a wearable whose serialized payload exceeds 1000 bytes (triggers Xfer).
                val largeParams = LinkedHashMap<Int, Float>().apply {
                    for (i in 1..150) put(i, (i % 100) / 100f)
                }
                val largeWearable = LLWearable(
                    version = 22,
                    name = "Large Detailed Shape",
                    description = "Over 1000 bytes to force outbound Xfer",
                    permissions = WearablePermissions(ownerMask = InventoryItem.PERM_ALL),
                    saleInfo = WearableSaleInfo(),
                    typeCode = WearableType.SHAPE.code,
                    parameters = largeParams,
                    textures = emptyMap(),
                )
                assertTrue(largeWearable.serializeBytes().size > UdpAssetUploader.MAX_INLINE_UPLOAD_BYTES)

                val reassembled = ByteArrayOutputStream()
                var expectedTxId: UUID? = null
                var expectedAssetId: UUID? = null
                val responder = scope.launch {
                    val req = sim.awaitState(what = "AssetUploadRequest packet") { f ->
                        f.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    rr.bool()
                    rr.bool()
                    val inlineData = rr.bin2()
                    assertEquals("Payload >1000 bytes must use empty inline AssetData", 0, inlineData.size)

                    expectedTxId = txId
                    val derivedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    expectedAssetId = derivedAsset

                    val xferId = 7777L
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = derivedAsset,
                            vFileType = assetType,
                        ),
                    )

                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket #$nextPkt") { f ->
                            f.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        if (pkt.packetNum == 0) {
                            reassembled.write(pkt.data, 4, pkt.data.size - 4)
                        } else {
                            reassembled.write(pkt.data)
                        }
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }

                    val complete = WireWriter().uuid(derivedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, complete, true))
                    val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    val upd = parseUpdateInventoryItem(updateBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = upd.headerTransactionId,
                            callbackId = upd.callbackId,
                            item = InventoryItem(
                                id = upd.itemId,
                                parentId = upd.parentId,
                                name = upd.name,
                                assetType = upd.assetType,
                                invType = upd.invType,
                                description = upd.description,
                                assetId = derivedAsset,
                                flags = upd.flags,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                            ),
                        ),
                    )
                }

                val savedAssetId = session.saveWearableInPlace(WearableType.SHAPE, largeWearable)
                responder.join()

                assertEquals(expectedAssetId, savedAssetId)
                assertArrayEquals(largeWearable.serializeBytes(), reassembled.toByteArray())

                // Verify UpdateInventoryItem carried the exact confirmed transactionId and preserved shapeItemId.
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem packet") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateInventoryItem }
                }
                val ur = WireReader(updatePkt.second)
                ur.uuid() // AgentID
                ur.uuid() // SessionID
                val headerTxId = ur.uuid()
                assertEquals(expectedTxId, headerTxId)
                assertEquals(1, ur.u8())
                assertEquals(shapeItemId, ur.uuid())

                assertEquals(expectedAssetId, session.inventory.value.findItem(shapeItemId)?.assetId)
                assertEquals(expectedAssetId, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.assetId)
                val _ = sim.awaitPacket(Msg.AgentIsNowWearing)
                val _ = sim.awaitPacket(Msg.AgentSetAppearance)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun abortXferRejectionAndTimeoutFailWithoutMutatingInventoryOrSendingUpdateInventoryItem() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = ViewerSession(
                http = buildNonSsaHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                udpUploadTimeoutMs = 250L,
                udpXferRetryIntervalMs = 50L,
                udpXferMaxRetries = 2,
            )
            try {
                val secureId = UUID.randomUUID()
                session.connect(buildLogin(sim, secureId))
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                    it["FetchInventoryDescendents2"] != null
                }
                session.fetchInventoryFolder(bodyPartsId)
                injectWornShape(sim)
                val _ = session.wornWearables.awaitState(what = "worn shape with oldShapeAssetId") {
                    it[WearableType.SHAPE]?.firstOrNull()?.assetId == oldShapeAssetId
                }

                val smallWearable = LLWearable.createDefault(WearableType.SHAPE, "Small Shape")

                // 1. Timeout: simulator never responds -> must throw IOException and NOT fabricate asset ID.
                try {
                    session.saveWearableInPlace(WearableType.SHAPE, smallWearable)
                    fail("Expected timeout IOException")
                } catch (_: IOException) {
                    // Expected
                }
                assertFalse(sim.received.any { it == Msg.UpdateInventoryItem })
                assertEquals(oldShapeAssetId, session.inventory.value.findItem(shapeItemId)?.assetId)
                assertEquals(oldShapeAssetId, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.assetId)

                // 2. Simulator rejection (success = false) -> must throw IOException and NOT send UpdateInventoryItem.
                val beforeRejectCount = sim.packets.count { it.first == Msg.AssetUploadRequest }
                val rejectResponder = scope.launch {
                    val req = sim.awaitState(what = "AssetUploadRequest for rejection") { f ->
                        f.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(beforeRejectCount)
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derivedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    val reply = WireWriter().uuid(derivedAsset).u8(assetType).bool(false).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                }
                try {
                    session.saveWearableInPlace(WearableType.SHAPE, smallWearable)
                    fail("Expected rejection IOException")
                } catch (_: IOException) {
                    // Expected
                }
                rejectResponder.join()
                assertFalse(sim.received.any { it == Msg.UpdateInventoryItem })
                assertEquals(oldShapeAssetId, session.inventory.value.findItem(shapeItemId)?.assetId)

                // 3. AbortXfer during large payload transfer -> must fail cleanly without mutating inventory.
                val largeParams = LinkedHashMap<Int, Float>().apply {
                    for (i in 1..150) put(i, 0.5f)
                }
                val largeWearable = smallWearable.copy(parameters = largeParams)
                val beforeAbortCount = sim.packets.count { it.first == Msg.AssetUploadRequest }
                val abortResponder = scope.launch {
                    val req = sim.awaitState(what = "AssetUploadRequest for abort") { f ->
                        f.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(beforeAbortCount)
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derivedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    val xferId = 8888L
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = derivedAsset,
                            vFileType = assetType,
                        ),
                    )
                    val _ = sim.awaitPacket(Msg.SendXferPacket)
                    sim.inject(Messages.abortXfer(xferId, -1))
                }
                try {
                    session.saveWearableInPlace(WearableType.SHAPE, largeWearable)
                    fail("Expected AbortXfer IOException")
                } catch (_: IOException) {
                    // Expected
                }
                abortResponder.join()
                assertFalse(sim.received.any { it == Msg.UpdateInventoryItem })
                assertEquals(oldShapeAssetId, session.inventory.value.findItem(shapeItemId)?.assetId)
                assertEquals(oldShapeAssetId, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.assetId)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun canSaveWearableInPlaceRespectsConnectionWornPresencePermissionsAndRlvaWithoutCaps() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = ViewerSession(
                http = buildNonSsaHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                // Disconnected -> false
                assertFalse(session.canSaveWearableInPlace(WearableType.SHAPE))

                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                    it["FetchInventoryDescendents2"] != null
                }
                // Connected, nothing worn -> false
                assertFalse(session.canSaveWearableInPlace(WearableType.SHAPE))

                session.fetchInventoryFolder(bodyPartsId)
                injectWornShape(sim)
                val _ = session.wornWearables.awaitState(what = "worn shape with shapeItemId") {
                    it[WearableType.SHAPE]?.firstOrNull()?.itemId == shapeItemId
                }

                // No UpdateWearableAgentInventory or UpdateAgentInventory cap, yet modifiable worn item -> true!
                assertTrue(session.capabilities.value["UpdateWearableAgentInventory"] == null)
                assertTrue(session.capabilities.value["UpdateAgentInventory"] == null)
                assertTrue(session.canSaveWearableInPlace(WearableType.SHAPE))

                // RLVa lock -> false and saveWearableInPlace throws IllegalStateException
                session.rlva.enabled = true
                val collar = UUID.randomUUID()
                session.rlva.processCommand(collar, "Lock", "@remoutfit:shape=n")
                assertFalse(session.canSaveWearableInPlace(WearableType.SHAPE))
                try {
                    session.saveWearableInPlace(WearableType.SHAPE, LLWearable.createDefault(WearableType.SHAPE, "Locked"))
                    fail("Expected RLVa to block saveWearableInPlace")
                } catch (_: IllegalStateException) {
                    // Expected
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeOnNonSsaGridPersistsAssetBeforeAgentSetAppearanceForBothModes(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val newCapItemId = UUID.fromString("dddddddd-0000-4000-8000-000000000001")
            val newCapAssetId = UUID.fromString("dddddddd-0000-4000-8000-000000000002")
            var newFileUploaded = false
            val session = ViewerSession(
                http = buildNonSsaHttp(
                    includeNewFileCap = true,
                    onNewFileUpload = {
                        newFileUploaded = true
                        newCapItemId to newCapAssetId
                    },
                ),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val secureId = UUID.randomUUID()
                session.connect(buildLogin(sim, secureId))
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                    it["FetchInventoryDescendents2"] != null
                }
                assertTrue("Must be non-SSA grid", session.capabilities.value["UpdateAvatarAppearance"] == null)
                session.fetchInventoryFolder(bodyPartsId)
                injectWornShape(sim)
                val _ = session.wornWearables.awaitState(what = "worn shape with oldShapeAssetId") {
                    it[WearableType.SHAPE]?.firstOrNull()?.assetId == oldShapeAssetId
                }

                // 1. Non-SSA saveAsNew = false: must upload via UDP + acknowledged UpdateInventoryItem BEFORE AgentSetAppearance.
                var inPlaceDerivedAsset: UUID? = null
                val responder = scope.launch {
                    val req = sim.awaitState(what = "AssetUploadRequest packet") { f ->
                        f.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                    inPlaceDerivedAsset = derived
                    val reply = WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    val upd = parseUpdateInventoryItem(updateBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = upd.headerTransactionId,
                            callbackId = upd.callbackId,
                            item = InventoryItem(
                                id = upd.itemId,
                                parentId = upd.parentId,
                                name = upd.name,
                                assetType = upd.assetType,
                                invType = upd.invType,
                                description = upd.description,
                                assetId = derived,
                                flags = upd.flags,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                            ),
                        ),
                    )
                }

                val okInPlace = session.saveAndSyncShape(VisualParams.defaultParams(), saveAsNew = false)
                responder.join()
                assertTrue("Non-SSA in-place saveAndSyncShape must succeed", okInPlace)
                assertEquals(inPlaceDerivedAsset, session.inventory.value.findItem(shapeItemId)?.assetId)
                assertEquals(inPlaceDerivedAsset, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.assetId)

                val _ = sim.awaitPacket(Msg.AgentSetAppearance)
                val uploadIdx = sim.received.indexOfFirst { it == Msg.AssetUploadRequest }
                val updateIdx = sim.received.indexOfFirst { it == Msg.UpdateInventoryItem }
                val setAppIdx = sim.received.indexOfFirst { it == Msg.AgentSetAppearance }
                assertTrue("AssetUploadRequest must precede UpdateInventoryItem", uploadIdx in 0 until updateIdx)
                assertTrue("UpdateInventoryItem must precede AgentSetAppearance", updateIdx in 0 until setAppIdx)

                // 2. Non-SSA saveAsNew = true: must persist new wearable via UDP CreateInventoryItem + AssetUploadRequest + UpdateInventoryItem, NEVER NewFileAgentInventory.
                val setAppCountBefore = sim.received.count { it == Msg.AgentSetAppearance }
                val uploadsBefore = sim.packets.count { it.first == Msg.AssetUploadRequest }
                val updatesBefore = sim.packets.count { it.first == Msg.UpdateInventoryItem }
                var copyDerivedAsset: UUID? = null
                val copyResponder = scope.launch {
                    val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                    val created = parseCreateInventoryItem(createBody)
                    assertEquals(WearableType.SHAPE.code, created.wearableType)
                    assertEquals(13, created.assetType)
                    assertEquals(18, created.invType)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = newCapItemId,
                                parentId = created.folderId,
                                name = created.name,
                                assetType = created.assetType,
                                invType = created.invType,
                                description = created.description,
                                assetId = null,
                                flags = created.wearableType,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                                nextOwnerMask = created.nextOwnerMask,
                            ),
                        ),
                    )
                    val req = sim.awaitState(what = "copy AssetUploadRequest") { f ->
                        f.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(uploadsBefore)
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                    copyDerivedAsset = derived
                    val reply = WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updatePkt = sim.awaitState(what = "copy UpdateInventoryItem") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updatesBefore)
                    }
                    val upd = parseUpdateInventoryItem(updatePkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = upd.headerTransactionId,
                            callbackId = upd.callbackId,
                            item = InventoryItem(
                                id = upd.itemId,
                                parentId = upd.parentId,
                                name = upd.name,
                                assetType = upd.assetType,
                                invType = upd.invType,
                                description = upd.description,
                                assetId = derived,
                                flags = upd.flags,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                            ),
                        ),
                    )
                }
                val okNew = session.saveAndSyncShape(
                    visualParams = VisualParams.defaultParams(),
                    saveAsNew = true,
                    newShapeName = "OpenSim Custom Shape",
                )
                copyResponder.join()
                assertTrue("Non-SSA saveAsNew saveAndSyncShape must succeed", okNew)
                assertFalse("NewFileAgentInventory must NOT be called for wearable copy saves", newFileUploaded)
                assertEquals(newCapItemId, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.itemId)
                assertEquals(copyDerivedAsset, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.assetId)
                val _ = sim.awaitState(what = "second AgentSetAppearance") { f ->
                    if (f.received.count { it == Msg.AgentSetAppearance } > setAppCountBefore) true else null
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
