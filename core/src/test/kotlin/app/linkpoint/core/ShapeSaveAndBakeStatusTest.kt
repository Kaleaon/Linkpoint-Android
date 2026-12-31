package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.appearance.LegacyBakeHasher
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ShapeSaveResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ShapeSaveAndBakeStatusTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private suspend fun syncInitialWearables(sim: FakeSim, session: ViewerSession) {
        val marker = WornWearable(WearableType.SHAPE, UUID.randomUUID(), UUID.randomUUID())
        val w = WireWriter().uuid(sim.agent).uuid(UUID.randomUUID()).u32(1L).u8(1)
            .uuid(marker.itemId).uuid(marker.assetId).u8(marker.wearableType.code and 0xFF)
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
        val _ = session.wornWearables.awaitState(what = "initial shape wearable") {
            it[WearableType.SHAPE]?.any { worn -> worn.itemId == marker.itemId } == true
        }
        // wearItem fails fast unless CONNECTED, wearables are synced from the
        // server, and no outfit mutation holds the guard. The caps fetch and the
        // injected AgentWearablesUpdate above can both complete before the
        // handshake flips state to CONNECTED under load, so pin all three
        // event-driven instead of racing them.
        val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
        val _ = session.wearablesSynced.awaitState(what = "wearables synced") { it }
        val _ = session.isOutfitMutationBusy.awaitState(what = "outfit mutation idle") { !it }
    }

    private fun buildLogin(
        sim: FakeSim,
        rootId: UUID,
        cofId: UUID,
        bodyPartsId: UUID,
        cofInitialVersion: Int = 2,
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 5151,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Shape",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, cofInitialVersion),
            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun capsWantedExcludesUpdateAgentInventoryAndIncludesNewFileAgentInventory() = runBlocking {
        assertFalse("Caps.WANTED must not request nonexistent UpdateAgentInventory", "UpdateAgentInventory" in Caps.WANTED)
        assertFalse("Caps.WANTED must not request nonexistent UpdateWearableAgentInventory", "UpdateWearableAgentInventory" in Caps.WANTED)
        assertTrue("Caps.WANTED must request NewFileAgentInventory", "NewFileAgentInventory" in Caps.WANTED)
        var requested: List<String> = emptyList()
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                requested = (Llsd.parseXml(body) as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
                return HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "NewFileAgentInventory" to "https://sim.test/cap/new-file-agent-inv",
                        ),
                    ).toByteArray(),
                )
            }
        }
        val caps = Caps.fetch(fakeHttp, "https://sim.test/seed")
        assertFalse("UpdateAgentInventory" in requested)
        assertFalse("UpdateWearableAgentInventory" in requested)
        assertTrue("NewFileAgentInventory" in requested)
        assertEquals("https://sim.test/cap/new-file-agent-inv", caps["NewFileAgentInventory"])
    }

    @Test
    fun wearableAssetSerializerRoundTripsVisualParamsAndPreservesMetadata() {
        val texId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val creatorId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val existingRaw = """
            LLWearable version 22
            Classic Tall
            Custom tall description
            	permissions 0
            	{
            		base_mask	7fffffff
            		owner_mask	7fffffff
            		group_mask	00000000
            		everyone_mask	00000000
            		next_owner_mask	00082000
            		creator_id	$creatorId
            		owner_id	bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb
            		last_owner_id	00000000-0000-0000-0000-000000000000
            		group_id	00000000-0000-0000-0000-000000000000
            	}
            	sale_info	0
            	{
            		sale_type	not
            		sale_price	25
            	}
            type 0
            parameters 2
            33 0.5000
            999 0.7700
            textures 2
            0 $texId
            1 ${Messages.NULL_UUID}
        """.trimIndent()

        val parsedExisting = LLWearable.parse(existingRaw)
        assertEquals("Classic Tall", parsedExisting.name)
        assertEquals(22, parsedExisting.version)
        assertEquals(creatorId, parsedExisting.permissions.creatorId)
        assertEquals(25, parsedExisting.saleInfo.salePrice)
        assertEquals(Messages.NULL_UUID, parsedExisting.textures[1])

        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 33 }
        val shoulderSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 36 }
        val hipSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 37 }
        var params = VisualParams.defaultParams()
        params = VisualParams.writeSlider(params, heightSpec, 0.80f)
        params = VisualParams.writeSlider(params, shoulderSpec, 0.65f)
        params = VisualParams.writeSlider(params, hipSpec, 0.35f)

        val serializedText = parsedExisting.withVisualParams(params).serialize()
        val serializedBytes = serializedText.toByteArray(Charsets.UTF_8)
        assertFalse(
            "Canonical serializer must not emit an extra blank line before permissions",
            serializedText.contains("Custom tall description\n\n\tpermissions"),
        )
        val reparsed = LLWearable.parse(serializedBytes)
        assertEquals("Classic Tall", reparsed.name)
        assertEquals(WearableType.SHAPE.code, reparsed.typeCode)
        assertEquals(VisualParams.normalizedToWearableFloat(heightSpec, 0.80f), reparsed.parameters[33]!!, 0.03f)
        assertEquals(VisualParams.normalizedToWearableFloat(shoulderSpec, 0.65f), reparsed.parameters[36]!!, 0.03f)
        assertEquals(VisualParams.normalizedToWearableFloat(hipSpec, 0.35f), reparsed.parameters[37]!!, 0.03f)
        // Unedited parameter 999 and texture slots (including NULL_UUID) must be preserved
        assertEquals(0.77f, reparsed.parameters[999]!!, 0.001f)
        assertEquals(texId, reparsed.textures[0])
        assertEquals(Messages.NULL_UUID, reparsed.textures[1])
        assertEquals(creatorId, reparsed.permissions.creatorId)
        assertEquals(25, reparsed.saleInfo.salePrice)
        assertTrue(serializedText.contains("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"))
        assertTrue(serializedText.contains("sale_price\t25"))
    }

    @Test
    fun saveAndSyncShapeOnSsaGridUploadsShapeAndAwaitsBakeWithLiveState() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val newAssetId = UUID.randomUUID()
        val callOrder = CopyOnWriteArrayList<String>()
        val callSignal = TestSignal()
        var uploadedShapeText = ""

        val existingAssetText = """
            LLWearable version 22
            My Custom Shape

            	permissions 0
            	{
            		base_mask	7fffffff
            		owner_mask	7fffffff
            		group_mask	00000000
            		everyone_mask	00000000
            		next_owner_mask	00082000
            		creator_id	00000000-0000-0000-0000-000000000000
            		owner_id	00000000-0000-0000-0000-000000000000
            		last_owner_id	00000000-0000-0000-0000-000000000000
            		group_id	00000000-0000-0000-0000-000000000000
            	}
            type 0
            parameters 1
            777 0.4200
            textures 0
        """.trimIndent()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (url.startsWith("https://sim.test/viewer-asset") && url.contains("bodypart_id=$oldAssetId")) {
                    callOrder += "viewer_asset"
                    return HttpResponse(200, existingAssetText.toByteArray(Charsets.UTF_8))
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAgentInventory" to "https://sim.test/update-agent-inv",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> {
                    val folderMap = mapOf(
                        "folder_id" to bodyPartsId,
                        "version" to 1,
                        "categories" to emptyList<Any>(),
                        "items" to listOf(
                            mapOf(
                                "item_id" to shapeItemId,
                                "parent_id" to bodyPartsId,
                                "name" to "My Custom Shape",
                                "type" to 13,
                                "inv_type" to 18,
                                "asset_id" to oldAssetId,
                                "flags" to WearableType.SHAPE.code,
                                "permissions" to mapOf(
                                    "base_mask" to 0x7FFFFFFF,
                                    "owner_mask" to 0x7FFFFFFF,
                                ),
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to listOf(folderMap))).toByteArray())
                }

                "https://sim.test/update-agent-inv" -> {
                    val req = Llsd.parseXml(body).asLlsdMap()
                    assertEquals(shapeItemId, req?.get("item_id"))
                    callOrder += "update_step1"
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "upload", "uploader" to "https://sim.test/upload-shape")).toByteArray(),
                    )
                }

                "https://sim.test/upload-shape" -> {
                    callOrder += "update_step2"
                    uploadedShapeText = body.toString(Charsets.UTF_8)
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(),
                    )
                }

                "https://sim.test/ssa-bake" -> {
                    callOrder += "ssa_bake"
                    callSignal.signal()
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                fakeHttp,
                scope,
                appearanceBakeDebounceMs = 10L,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val observedStates = CopyOnWriteArrayList<AppearanceSyncState>()
            val collector = scope.launch {
                session.appearanceSyncState.collect { observedStates += it }
            }
            try {
                val login = buildLogin(sim, rootId, cofId, bodyPartsId)
                val secureId = UUID.fromString(login.secureSessionId)
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "UpdateAvatarAppearance capability") {
                    it["UpdateAvatarAppearance"] != null
                }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                val shapeItem = session.inventory.value.findItem(shapeItemId)!!
                assertTrue("wearItem must succeed after initial wearables sync", session.wearItem(shapeItem))
                val _ = session.wornWearables.awaitState(what = "worn shape item") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == shapeItemId } == true
                }
                callSignal.awaitCondition(what = "ssa_bake call") { callOrder.any { it == "ssa_bake" } }
                callOrder.clear()
                observedStates.clear()

                var derivedAssetId: UUID? = null
                val responder = scope.launch {
                    val req = sim.awaitState(what = "AssetUploadRequest packet") { f ->
                        f.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                    }
                    val r = WireReader(req.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    r.bool()
                    r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    derivedAssetId = expectedAsset
                    val receivedBytes = if (inlineData.isNotEmpty()) {
                        inlineData
                    } else {
                        val xferId = 6001L
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        val out = java.io.ByteArrayOutputStream()
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket #$nextPkt") { f ->
                                f.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                        out.toByteArray()
                    }
                    callOrder += "udp_upload"
                    uploadedShapeText = receivedBytes.toString(Charsets.UTF_8)
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    callOrder += "update_inventory_ack"
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updateBody, expectedAsset))
                }

                val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 33 }
                val shoulderSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 36 }
                var edited = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.90f)
                edited = VisualParams.writeSlider(edited, shoulderSpec, 0.10f)

                val ok = session.saveAndSyncShape(edited)
                responder.join()
                assertTrue("saveAndSyncShape must succeed on SSA grid", ok)
                assertTrue("Final state must be Succeeded", session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                assertEquals(listOf("viewer_asset", "udp_upload", "update_inventory_ack", "ssa_bake"), callOrder)
                val _ = sim.awaitPacket(Msg.UpdateInventoryItem)

                val parsedUploaded = LLWearable.parse(uploadedShapeText)
                assertEquals(VisualParams.normalizedToWearableFloat(heightSpec, 0.90f), parsedUploaded.parameters[33]!!, 0.03f)
                assertEquals(VisualParams.normalizedToWearableFloat(shoulderSpec, 0.10f), parsedUploaded.parameters[36]!!, 0.03f)
                assertEquals(0.42f, parsedUploaded.parameters[777]!!, 0.001f)
                assertEquals(derivedAssetId, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.assetId)
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun noModifyShapeIsNotOverwrittenAndSaveAsNewCreatesWearableAndUpdatesCof() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val noModShapeId = UUID.randomUUID()
        val noModShapeAssetId = UUID.randomUUID()
        val newShapeItemId = UUID.randomUUID()
        val updateCapCalled = CopyOnWriteArrayList<String>()
        val newFileCapCalled = CopyOnWriteArrayList<String>()
        var bakeCount = 0
        val noModShapeBytes = LLWearable.createDefault(WearableType.SHAPE, "Purchased NoMod Shape").serializeBytes()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$noModShapeAssetId") -> HttpResponse(200, noModShapeBytes)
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
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAgentInventory" to "https://sim.test/update-agent-inv",
                            "NewFileAgentInventory" to "https://sim.test/new-file-agent-inv",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> {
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
                                            "item_id" to noModShapeId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "Purchased NoMod Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to noModShapeAssetId,
                                            "flags" to WearableType.SHAPE.code,
                                            "permissions" to mapOf(
                                                "base_mask" to 0x00008000, // copy only, no PERM_MODIFY
                                                "owner_mask" to 0x00008000,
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

                "https://sim.test/update-agent-inv" -> {
                    updateCapCalled += "called"
                    HttpResponse(200, Llsd.toXml(mapOf("state" to "upload", "uploader" to "https://sim.test/bad")).toByteArray())
                }

                "https://sim.test/new-file-agent-inv" -> {
                    newFileCapCalled += "called"
                    HttpResponse(500, ByteArray(0))
                }

                "https://sim.test/ssa-bake" -> {
                    bakeCount++
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                fakeHttp,
                scope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            try {
                val login = buildLogin(sim, rootId, cofId, bodyPartsId)
                val secureId = UUID.fromString(login.secureSessionId)
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "NewFileAgentInventory capability") {
                    it["NewFileAgentInventory"] != null
                }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                val noModItem = session.inventory.value.findItem(noModShapeId)!!
                assertFalse("Purchased shape should report canModify == false", noModItem.canModify)
                assertTrue("wearItem must succeed after initial wearables sync", session.wearItem(noModItem))
                val _ = session.wornWearables.awaitState(what = "worn no-mod shape") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == noModShapeId } == true
                }
                delay(100)
                bakeCount = 0

                val params = VisualParams.defaultParams()
                val overwriteOk = session.saveAndSyncShape(params, saveAsNew = false)
                assertFalse("Must refuse to overwrite no-modify shape", overwriteOk)
                assertTrue("UpdateAgentInventory must NOT be called for no-modify shape", updateCapCalled.isEmpty())
                val failedState = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull(failedState)
                assertTrue("Failed state must indicate requiresSaveAsNew", failedState!!.requiresSaveAsNew)

                var expectedNewAssetId: UUID? = null
                var uploadedWearableName: String? = null
                val responder = scope.launch {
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
                                id = newShapeItemId,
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
                    val reqBody = sim.awaitPacket(Msg.AssetUploadRequest)
                    val rr = WireReader(reqBody)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    rr.bool()
                    rr.bool()
                    val inlineData = rr.bin2()
                    val derivedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    expectedNewAssetId = derivedAsset
                    val receivedBytes = if (inlineData.isNotEmpty()) {
                        inlineData
                    } else {
                        val xferId = 6002L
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
                        val out = java.io.ByteArrayOutputStream()
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $nextPkt") { f ->
                                f.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                        out.toByteArray()
                    }
                    uploadedWearableName = LLWearable.parse(receivedBytes).name
                    val reply = WireWriter().uuid(derivedAsset).u8(assetType).bool(true).toByteArray()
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

                val saveAsNewOk = session.saveAndSyncShape(params, saveAsNew = true, newShapeName = "Custom Tall Copy")
                responder.join()
                assertTrue("saveAsNew must create, wear, and bake new shape", saveAsNewOk)
                assertTrue("NewFileAgentInventory must NOT be called for wearable copies", newFileCapCalled.isEmpty())
                assertEquals("Custom Tall Copy", uploadedWearableName)
                assertEquals(newShapeItemId, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.itemId)
                assertEquals(expectedNewAssetId, session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.assetId)
                assertTrue("SSA bake must have been requested after wearing new shape", bakeCount >= 1)
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun disconnectedAndBakeFailureEmitFailedStateWithoutThrowing() = runBlocking {
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(500, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("UpdateAvatarAppearance" to "https://sim.test/ssa-bake-fail")).toByteArray(),
                )

                "https://sim.test/ssa-bake-fail" -> HttpResponse(500, ByteArray(0))

                else -> HttpResponse(500, ByteArray(0))
            }
        }

        val scope = liveIoTestScope()
        val session = createTestViewerSession(
            fakeHttp,
            scope,
            udpFolderFetchTimeoutMs = 10L,
        )
        try {
            // 1. Disconnected calls must never throw and must emit Failed state.
            assertFalse(session.saveAndSyncShape(VisualParams.defaultParams()))
            assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Failed)

            session.clearAppearanceSyncStatus()
            assertEquals(AppearanceSyncState.Idle, session.appearanceSyncState.value)

            session.rebakeAvatarTextures()
            assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Failed)

            session.syncAvatarAppearance(VisualParams.defaultParams())
            assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Failed)

            // 2. Connected SSA rebake returning HTTP 500 must transition to Failed.
            FakeSim().use { sim ->
                try {
                    val rootId = UUID.randomUUID()
                    val cofId = UUID.randomUUID()
                    val bodyPartsId = UUID.randomUUID()
                    session.connect(buildLogin(sim, rootId, cofId, bodyPartsId))
                    val _ = session.appearanceBakeCoordinator.regionConfig.awaitState(what = "SSA enabled") {
                        it.isSsaEnabled
                    }

                    session.rebakeAvatarTextures()
                    val finalState = session.appearanceSyncState.awaitStateValue(what = "Failed appearance sync state") {
                        it as? AppearanceSyncState.Failed
                    }
                    assertTrue(finalState.retryable)
                } finally {
                    session.logout()
                }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun dirtyFlagClearsOnlyOnConfirmedBakeSuccessForShapeAndWearableSaves() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val updatedAssetId = UUID.randomUUID()
        val copyItemId = UUID.randomUUID()
        val copyAssetId = UUID.randomUUID()
        val baseShapeBytes = LLWearable.createDefault(WearableType.SHAPE, "Mod Shape").serializeBytes()
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Mod Skin")
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()
        var bakeSucceeds = false

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains(shapeAssetId.toString()) -> HttpResponse(200, baseShapeBytes)

                url.contains(skinAssetId.toString()) -> HttpResponse(200, baseSkin.serializeBytes())

                else -> uploadedAssets.entries.firstOrNull { url.contains(it.key.toString()) }
                    ?.let { HttpResponse(200, it.value) }
                    ?: HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "ViewerAsset" to "https://sim.test/asset",
                            "UpdateAgentInventory" to "https://sim.test/update-agent-inv",
                            "NewFileAgentInventory" to "https://sim.test/new-file-agent-inv",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch-inv" -> {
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
                                            "name" to "Mod Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to shapeAssetId,
                                            "flags" to WearableType.SHAPE.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to skinItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "Mod Skin",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to skinAssetId,
                                            "flags" to WearableType.SKIN.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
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

                "https://sim.test/update-agent-inv" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("state" to "upload", "uploader" to "https://sim.test/upload-inplace")).toByteArray(),
                )

                "https://sim.test/upload-inplace" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("state" to "complete", "new_asset" to updatedAssetId)).toByteArray(),
                )

                "https://sim.test/new-file-agent-inv" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to "https://sim.test/upload-copy",
                            "upload_price" to 0,
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/upload-copy" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "new_asset" to copyAssetId,
                            "new_inventory_item" to copyItemId,
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/ssa-bake" -> if (bakeSucceeds) {
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                } else {
                    HttpResponse(500, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                fakeHttp,
                scope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val secureId = UUID.randomUUID()
            var handledUploads = 0
            val txToAsset = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
            val uploadResponder = scope.launch {
                var nextXferId = 7001L
                while (true) {
                    val req = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    handledUploads++
                    val r = WireReader(req.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    r.bool()
                    r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    txToAsset[txId] = expectedAsset
                    val receivedBytes = if (inlineData.isNotEmpty()) {
                        inlineData
                    } else {
                        val xferId = nextXferId++
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        val out = java.io.ByteArrayOutputStream()
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                        out.toByteArray()
                    }
                    uploadedAssets[expectedAsset] = receivedBytes
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                }
            }
            var handledCreates = 0
            val createResponder = scope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                    }
                    handledCreates++
                    val created = parseCreateInventoryItem(pkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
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
                }
            }
            var handledUpdates = 0
            val updateResponder = scope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(handledUpdates)
                    }
                    handledUpdates++
                    val upd = parseUpdateInventoryItem(pkt.second)
                    val derivedAsset = txToAsset[upd.itemTransactionId]
                        ?: UdpAssetUploader.deriveAssetId(upd.itemTransactionId, secureId)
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
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                assertTrue(session.wearItem(session.inventory.value.findItem(skinItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn skin") {
                    it[WearableType.SKIN]?.firstOrNull { w -> w.itemId == skinItemId }
                }

                val params = VisualParams.defaultParams()

                // 1. saveAndSyncShape: failed post-upload SSA bake emits Failed(persisted = true) and clears dirty.
                bakeSucceeds = false
                session.setAppearanceEditingDirty(true)
                assertFalse(session.saveAndSyncShape(params))
                val shapeFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected AppearanceSyncState.Failed on shape bake failure", shapeFailed)
                assertTrue("Post-upload shape bake failure must mark persisted = true", shapeFailed!!.persisted)
                assertFalse("Persisted shape upload must clear isAppearanceEditingDirty even on bake failure", session.isAppearanceEditingDirty.value)

                // 1b. saveAndSyncShape(saveAsNew = true): failed post-upload SSA bake still equips new copy and clears dirty.
                session.setAppearanceEditingDirty(true)
                assertFalse(session.saveAndSyncShape(params, saveAsNew = true, newShapeName = "Recovered Copy Shape"))
                val newShapeFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected AppearanceSyncState.Failed on new shape bake failure", newShapeFailed)
                assertTrue("Post-upload new shape bake failure must mark persisted = true", newShapeFailed!!.persisted)
                assertFalse("Persisted new shape copy must clear isAppearanceEditingDirty", session.isAppearanceEditingDirty.value)
                assertEquals(
                    "Recovered Copy Shape",
                    session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.name,
                )

                bakeSucceeds = true
                assertTrue(session.saveAndSyncShape(params))
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                assertFalse("Confirmed shape bake must clear isAppearanceEditingDirty", session.isAppearanceEditingDirty.value)

                // 2. saveWearableInPlace: failed post-upload bake emits Failed(persisted = true) and clears dirty.
                bakeSucceeds = false
                session.setAppearanceEditingDirty(true)
                val _ = session.saveWearableInPlace(WearableType.SKIN, baseSkin, params)
                val skinInPlaceFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected AppearanceSyncState.Failed on in-place skin bake failure", skinInPlaceFailed)
                assertTrue("Post-upload in-place bake failure must mark persisted = true", skinInPlaceFailed!!.persisted)
                assertFalse("Persisted wearable in-place upload must clear isAppearanceEditingDirty", session.isAppearanceEditingDirty.value)

                bakeSucceeds = true
                val _ = session.saveWearableInPlace(WearableType.SKIN, baseSkin, params)
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                assertFalse("Confirmed wearable in-place bake must clear isAppearanceEditingDirty", session.isAppearanceEditingDirty.value)

                // 3. saveWearableAsCopy: failed post-upload bake emits Failed(persisted = true) and clears dirty.
                bakeSucceeds = false
                session.setAppearanceEditingDirty(true)
                val _ = session.saveWearableAsCopy(WearableType.SKIN, baseSkin, "Skin Copy", params)
                val skinCopyFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected AppearanceSyncState.Failed on skin copy bake failure", skinCopyFailed)
                assertTrue("Post-upload copy bake failure must mark persisted = true", skinCopyFailed!!.persisted)
                assertFalse("Persisted wearable copy upload must clear isAppearanceEditingDirty", session.isAppearanceEditingDirty.value)

                bakeSucceeds = true
                val _ = session.saveWearableAsCopy(WearableType.SKIN, baseSkin, "Skin Copy 2", params)
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                assertFalse("Confirmed wearable copy bake must clear isAppearanceEditingDirty", session.isAppearanceEditingDirty.value)
            } finally {
                uploadResponder.cancelAndJoin()
                createResponder.cancelAndJoin()
                updateResponder.cancelAndJoin()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun duplicateUpdateInventoryConfirmationCannotHijackPendingCofLinkDuringSaveAsNew() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val baseShapeBytes = LLWearable.createDefault(WearableType.SHAPE, "Mod Shape").serializeBytes()
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains(shapeAssetId.toString()) -> HttpResponse(200, baseShapeBytes)

                else -> uploadedAssets.entries.firstOrNull { url.contains(it.key.toString()) }
                    ?.let { HttpResponse(200, it.value) }
                    ?: HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "ViewerAsset" to "https://sim.test/asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch-inv" -> {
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
                                            "name" to "Mod Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to shapeAssetId,
                                            "flags" to WearableType.SHAPE.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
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

                "https://sim.test/ssa-bake" -> HttpResponse(500, ByteArray(0))

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                fakeHttp,
                scope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val secureId = UUID.randomUUID()
            val txToAsset = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
            val lastUpdateCallbackId = AtomicReference<Long?>(null)
            val linkCallbackIdSeen = AtomicReference<Long?>(null)
            val uploadResponder = scope.launch {
                var nextXferId = 8001L
                val req = sim.awaitPacket(Msg.AssetUploadRequest)
                val r = WireReader(req)
                val txId = r.uuid()
                val assetType = r.u8()
                r.bool()
                r.bool()
                val inlineData = r.bin2()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                txToAsset[txId] = expectedAsset
                val receivedBytes = if (inlineData.isNotEmpty()) {
                    inlineData
                } else {
                    val xferId = nextXferId++
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = expectedAsset,
                            vFileType = assetType,
                        ),
                    )
                    val out = java.io.ByteArrayOutputStream()
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                    out.toByteArray()
                }
                uploadedAssets[expectedAsset] = receivedBytes
                val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
            }
            val createResponder = scope.launch {
                val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                val created = parseCreateInventoryItem(createBody)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = created.transactionId,
                        callbackId = created.callbackId,
                        item = InventoryItem(
                            id = UUID.randomUUID(),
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
            }
            val updateAndLinkResponder = scope.launch {
                val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                val upd = parseUpdateInventoryItem(updateBody)
                lastUpdateCallbackId.set(upd.callbackId)
                val derivedAsset = txToAsset[upd.itemTransactionId]
                    ?: UdpAssetUploader.deriveAssetId(upd.itemTransactionId, secureId)
                val confirmation = encodeUpdateCreateInventoryItem(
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
                )
                // Suppress FakeSim auto-reply to LinkInventoryItem until we inject a duplicate
                // UpdateCreateInventoryItem while the link request is actively pending.
                sim.suppressLinkInventoryReply = true
                sim.inject(confirmation)

                val linkPkt = sim.awaitState(what = "LinkInventoryItem for new shape copy") { s ->
                    s.packets.asSequence()
                        .filter { it.first == Msg.LinkInventoryItem }
                        .map { WireReader(it.second) }
                        .firstOrNull { r ->
                            r.uuid() // agentId
                            r.uuid() // sessionId
                            val cbId = r.u32()
                            val folderId = r.uuid()
                            val txId = r.uuid()
                            val targetId = r.uuid()
                            if (targetId == upd.itemId) {
                                linkCallbackIdSeen.set(cbId)
                                // Inject a duplicate/retransmitted UpdateInventoryItem confirmation first.
                                sim.inject(confirmation)
                                // Then reply to the LinkInventoryItem with a real link UUID.
                                val assetType = r.u8()
                                val invType = r.u8()
                                val name = r.str1()
                                val desc = r.str1()
                                sim.inject(
                                    encodeUpdateCreateInventoryItem(
                                        agentId = sim.agent,
                                        transactionId = txId,
                                        callbackId = cbId,
                                        item = InventoryItem(
                                            id = UUID.randomUUID(),
                                            parentId = folderId,
                                            name = name,
                                            assetType = assetType,
                                            invType = invType,
                                            description = desc,
                                            assetId = targetId,
                                            flags = 0,
                                            creatorId = sim.agent,
                                            ownerId = sim.agent,
                                            baseMask = InventoryItem.PERM_ALL,
                                            ownerMask = InventoryItem.PERM_ALL,
                                        ),
                                    ),
                                )
                                true
                            } else {
                                false
                            }
                        }
                }
                assertNotNull(linkPkt)
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                assertFalse(
                    session.saveAndSyncShape(
                        VisualParams.defaultParams(),
                        saveAsNew = true,
                        newShapeName = "Recovered Copy Shape",
                    ),
                )
                uploadResponder.join()
                createResponder.join()
                updateAndLinkResponder.join()

                assertNotNull(lastUpdateCallbackId.get())
                assertNotNull(linkCallbackIdSeen.get())
                assertTrue(
                    "LinkInventoryItem callbackId must not collide with UpdateInventoryItem callbackId",
                    lastUpdateCallbackId.get() != linkCallbackIdSeen.get(),
                )
                assertEquals(
                    "Recovered Copy Shape",
                    session.wornWearables.value[WearableType.SHAPE]?.firstOrNull()?.name,
                )
            } finally {
                uploadResponder.cancel()
                createResponder.cancel()
                updateAndLinkResponder.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun injectAvatarAppearance(
        sim: FakeSim,
        avatarId: UUID,
        visualParams: ByteArray,
        appearanceVersion: Int,
        cofVersion: Int = 2,
    ) {
        val w = WireWriter()
            .uuid(avatarId)
            .bool(false)
            .bin2(ByteArray(0))
            .u8(visualParams.size)
        for (b in visualParams) {
            w.u8(b.toInt() and 0xFF)
        }
        w.u8(1)
            .u8(appearanceVersion)
            .s32(cofVersion)
            .u32(0L)
            .u8(1)
            .vec3(0f, 0f, 0f)
        sim.inject(Outgoing(Msg.AvatarAppearance, w.toByteArray(), true))
    }

    @Test
    fun multiWearableSaveAppliesLocalParamsBeforeBakeAndMergesIncomingAvatarAppearancePerSlot(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()
        val bakeSucceeds = AtomicBoolean(true)
        val bakeEntered = AtomicReference<CompletableDeferred<Unit>?>(null)
        val bakeRelease = AtomicReference<CompletableDeferred<Unit>?>(null)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url.contains("bodypart_id=$shapeAssetId") -> HttpResponse(200, baseShape.serializeBytes())

                url.contains("bodypart_id=$skinAssetId") -> HttpResponse(200, baseSkin.serializeBytes())

                url.contains("bodypart_id=") -> {
                    val requestedId = runCatching { UUID.fromString(url.substringAfter("bodypart_id=").substringBefore('&')) }.getOrNull()
                    val bytes = requestedId?.let { uploadedAssets[it] }
                    if (bytes != null) HttpResponse(200, bytes) else HttpResponse(404, ByteArray(0))
                }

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
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch-inv" -> {
                    val req = Llsd.parseXml(body).asLlsdMap()
                    val folders = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        when (fid) {
                            bodyPartsId -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to shapeItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "My Shape",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "flags" to WearableType.SHAPE.code,
                                        "desc" to "",
                                        "asset_id" to shapeAssetId,
                                        "permissions" to mapOf(
                                            "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "group_mask" to 0,
                                            "everyone_mask" to 0,
                                            "next_owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                        ),
                                    ),
                                    mapOf(
                                        "item_id" to skinItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "My Skin",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "flags" to WearableType.SKIN.code,
                                        "desc" to "",
                                        "asset_id" to skinAssetId,
                                        "permissions" to mapOf(
                                            "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "group_mask" to 0,
                                            "everyone_mask" to 0,
                                            "next_owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                        ),
                                    ),
                                ),
                            )

                            else -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            )
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
                }

                "https://sim.test/ssa-bake" -> {
                    bakeEntered.get()?.complete(Unit)
                    bakeRelease.get()?.await()
                    if (bakeSucceeds.get()) {
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                    } else {
                        HttpResponse(500, ByteArray(0))
                    }
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                fakeHttp,
                scope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val secureId = UUID.randomUUID()
            var handledUploads = 0
            val txToAsset = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
            val uploadResponder = scope.launch {
                var nextXferId = 8001L
                while (true) {
                    val req = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    handledUploads++
                    val r = WireReader(req.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    r.bool()
                    r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    txToAsset[txId] = expectedAsset
                    val receivedBytes = if (inlineData.isNotEmpty()) {
                        inlineData
                    } else {
                        val xferId = nextXferId++
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        val out = java.io.ByteArrayOutputStream()
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                        out.toByteArray()
                    }
                    uploadedAssets[expectedAsset] = receivedBytes
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updateIndex = handledUploads - 1
                    val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$updateIndex") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updateIndex)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                }
            }
            var handledCreates = 0
            val createResponder = scope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                    }
                    handledCreates++
                    val created = parseCreateInventoryItem(pkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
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
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                assertTrue(session.wearItem(session.inventory.value.findItem(skinItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn skin") {
                    it[WearableType.SKIN]?.firstOrNull { w -> w.itemId == skinItemId }
                }

                val skinSlider = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
                val skinIdx = skinSlider.paramIndex
                val shapeIdx = VisualParams.IDX_HEIGHT

                val initialParams = VisualParams.defaultParams().also {
                    it[shapeIdx] = 220.toByte()
                    it[skinIdx] = 100.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = initialParams,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                )

                // Both SHAPE and SKIN have unsaved edits.
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                assertTrue(session.isAppearanceEditingDirty.value)
                assertEquals(setOf(WearableType.SHAPE, WearableType.SKIN), session.dirtyAppearanceSlots.value)

                // Save SKIN in-place and gate the SSA bake to verify persisted/preview update ran BEFORE bake finishes.
                val editedSkin = baseSkin.withSliderNormalized(skinSlider, 195f / 255f)
                val inPlaceBakeEntered = CompletableDeferred<Unit>()
                val inPlaceBakeRelease = CompletableDeferred<Unit>()
                bakeEntered.set(inPlaceBakeEntered)
                bakeRelease.set(inPlaceBakeRelease)
                val inPlaceJob = async {
                    session.saveWearableInPlace(WearableType.SKIN, editedSkin)
                }
                inPlaceBakeEntered.await()
                val preBakeSkinByte = session.scene.avatarAppearance(sim.agent)!!.visualParams[skinIdx].toInt() and 0xFF
                assertEquals(
                    "saveWearableInPlace must write effectiveVisualParams to SceneStore before grid bake finishes",
                    195,
                    preBakeSkinByte,
                )
                inPlaceBakeRelease.complete(Unit)
                val _ = inPlaceJob.await()
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                assertEquals(
                    "Saving SKIN must clear only SKIN while keeping SHAPE dirty",
                    setOf(WearableType.SHAPE),
                    session.dirtyAppearanceSlots.value,
                )
                assertTrue(session.isAppearanceEditingDirty.value)

                // Incoming AvatarAppearance packet: server tries to overwrite SHAPE (45) and updates SKIN (77).
                val serverParams = VisualParams.defaultParams().also {
                    it[shapeIdx] = 45.toByte()
                    it[skinIdx] = 77.toByte()
                }
                injectAvatarAppearance(sim, sim.agent, serverParams, appearanceVersion = 6, cofVersion = 3)
                val _ = session.scene.awaitSceneValue(what = "AvatarAppearance v6") { sc ->
                    sc.avatarAppearance(sim.agent)?.takeIf { it.appearanceVersion == 6 }
                }
                val mergedAfterSkinSave = session.scene.avatarAppearance(sim.agent)!!.visualParams
                assertEquals("Dirty SHAPE slot must keep local preview byte", 220, mergedAfterSkinSave[shapeIdx].toInt() and 0xFF)
                assertEquals("Clean SKIN slot must adopt server byte", 77, mergedAfterSkinSave[skinIdx].toInt() and 0xFF)

                // Save SKIN as copy: must also write effectiveVisualParams before grid bake finishes and clear only SKIN.
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                val editedSkinCopy = baseSkin.withSliderNormalized(skinSlider, 211f / 255f)
                val copyBakeEntered = CompletableDeferred<Unit>()
                val copyBakeRelease = CompletableDeferred<Unit>()
                bakeEntered.set(copyBakeEntered)
                bakeRelease.set(copyBakeRelease)
                val copyJob = async {
                    session.saveWearableAsCopy(WearableType.SKIN, editedSkinCopy, "Skin Copy Live")
                }
                copyBakeEntered.await()
                val preBakeCopySkinByte = session.scene.avatarAppearance(sim.agent)!!.visualParams[skinIdx].toInt() and 0xFF
                assertEquals(
                    "saveWearableAsCopy must write effectiveVisualParams to SceneStore before grid bake finishes",
                    211,
                    preBakeCopySkinByte,
                )
                copyBakeRelease.complete(Unit)
                val _ = copyJob.await()
                assertEquals(setOf(WearableType.SHAPE), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)

                // Save last remaining dirty slot (SHAPE) -> clears dirtyAppearanceSlots and isAppearanceEditingDirty.
                bakeEntered.set(null)
                bakeRelease.set(null)
                assertTrue(session.saveAndSyncShape(mergedAfterSkinSave))
                assertTrue(session.dirtyAppearanceSlots.value.isEmpty())
                assertFalse(session.isAppearanceEditingDirty.value)
            } finally {
                bakeRelease.get()?.complete(Unit)
                uploadResponder.cancelAndJoin()
                createResponder.cancelAndJoin()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeAndSaveWornShapeAsClearShapeDirtySlotOnSuccessAndPreserveOnFailure(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()
        val bakeSucceeds = AtomicBoolean(true)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url.contains("bodypart_id=$shapeAssetId") -> HttpResponse(200, baseShape.serializeBytes())

                url.contains("bodypart_id=") -> {
                    val requestedId = runCatching { UUID.fromString(url.substringAfter("bodypart_id=").substringBefore('&')) }.getOrNull()
                    val bytes = requestedId?.let { uploadedAssets[it] }
                    if (bytes != null) HttpResponse(200, bytes) else HttpResponse(404, ByteArray(0))
                }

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
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch-inv" -> {
                    val req = Llsd.parseXml(body).asLlsdMap()
                    val folders = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        when (fid) {
                            bodyPartsId -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to shapeItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "My Shape",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "flags" to WearableType.SHAPE.code,
                                        "desc" to "",
                                        "asset_id" to shapeAssetId,
                                        "permissions" to mapOf(
                                            "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "group_mask" to 0,
                                            "everyone_mask" to 0,
                                            "next_owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                        ),
                                    ),
                                ),
                            )

                            else -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            )
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
                }

                "https://sim.test/ssa-bake" -> if (bakeSucceeds.get()) {
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                } else {
                    HttpResponse(500, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                fakeHttp,
                scope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val secureId = UUID.randomUUID()
            var handledUploads = 0
            val uploadResponder = scope.launch {
                var nextXferId = 9001L
                while (true) {
                    val req = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    handledUploads++
                    val r = WireReader(req.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    r.bool()
                    r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    val receivedBytes = if (inlineData.isNotEmpty()) {
                        inlineData
                    } else {
                        val xferId = nextXferId++
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        val out = java.io.ByteArrayOutputStream()
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                        out.toByteArray()
                    }
                    uploadedAssets[expectedAsset] = receivedBytes
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updateIndex = handledUploads - 1
                    val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$updateIndex") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updateIndex)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                }
            }
            var handledCreates = 0
            val createResponder = scope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                    }
                    handledCreates++
                    val created = parseCreateInventoryItem(pkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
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
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                val params = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 210.toByte() }

                // 1. RLVa block preserves SHAPE dirty slot.
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "Relay", "@remoutfit:shape=n")
                assertFalse(session.saveAndSyncShape(params, saveAsNew = false))
                assertEquals(
                    AppearanceSyncFailureReason.RlvaShapeRestricted,
                    (session.appearanceSyncState.value as? AppearanceSyncState.Failed)?.failureReason,
                )
                assertEquals(setOf(WearableType.SHAPE, WearableType.SKIN), session.dirtyAppearanceSlots.value)
                assertTrue(session.saveWornShapeAs("Blocked", params) is ShapeSaveResult.BlockedByRlva)
                assertEquals(setOf(WearableType.SHAPE, WearableType.SKIN), session.dirtyAppearanceSlots.value)
                session.rlva.clearAll()

                // 2. saveAndSyncShape: failed post-upload bake clears only SHAPE, preserves SKIN, and emits Failed(persisted = true).
                bakeSucceeds.set(false)
                assertFalse(session.saveAndSyncShape(params, saveAsNew = false))
                val inPlaceBakeFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected AppearanceSyncState.Failed on saveAndSyncShape bake failure", inPlaceBakeFailed)
                assertTrue("Post-upload saveAndSyncShape bake failure must mark persisted = true", inPlaceBakeFailed!!.persisted)
                assertEquals(setOf(WearableType.SKIN), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)

                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                bakeSucceeds.set(true)
                assertTrue(session.saveAndSyncShape(params, saveAsNew = false))
                assertEquals(setOf(WearableType.SKIN), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)

                // 3. saveWornShapeAs: failed post-upload bake clears only SHAPE, preserves sibling slots, and emits Failed(persisted = true).
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                bakeSucceeds.set(false)
                assertTrue(session.saveWornShapeAs("Failed Copy", params) is ShapeSaveResult.Error)
                val copyBakeFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected AppearanceSyncState.Failed on saveWornShapeAs bake failure", copyBakeFailed)
                assertTrue("Post-upload saveWornShapeAs bake failure must mark persisted = true", copyBakeFailed!!.persisted)
                assertEquals(setOf(WearableType.SKIN), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)

                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE))
                bakeSucceeds.set(false)
                assertTrue(session.saveWornShapeAs("Failed Copy Last Slot", params) is ShapeSaveResult.Error)
                val copyLastSlotFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected AppearanceSyncState.Failed on last-slot bake failure", copyLastSlotFailed)
                assertTrue("Post-upload saveWornShapeAs bake failure must mark persisted = true", copyLastSlotFailed!!.persisted)
                assertTrue(session.dirtyAppearanceSlots.value.isEmpty())
                assertFalse(session.isAppearanceEditingDirty.value)

                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE))
                bakeSucceeds.set(true)
                assertTrue(session.saveWornShapeAs("Saved Copy", params) is ShapeSaveResult.Success)
                assertTrue(session.dirtyAppearanceSlots.value.isEmpty())
                assertFalse(session.isAppearanceEditingDirty.value)
            } finally {
                uploadResponder.cancelAndJoin()
                createResponder.cancelAndJoin()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeSurvivesCallerCancellationAndCompletesInSessionScope() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val bakeStarted = CompletableDeferred<Unit>()
        val releaseBake = CompletableDeferred<Unit>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (url.startsWith("https://sim.test/viewer-asset") && url.contains("bodypart_id=$oldAssetId")) {
                    return HttpResponse(200, LLWearable.createDefault(WearableType.SHAPE, "My Shape").serializeBytes())
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to oldAssetId,
                                            "flags" to 0,
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x7FFFFFFF,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/ssa-bake" -> {
                    val _ = bakeStarted.complete(Unit)
                    releaseBake.await()
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val callerScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
            )
            val uploadResponder = sessionScope.launch {
                val uploadPkt = sim.awaitState(what = "AssetUploadRequest") { s ->
                    s.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                }
                val r = WireReader(uploadPkt.second)
                val txId = r.uuid()
                val assetType = r.u8()
                val _ = r.bool()
                val _ = r.bool()
                val inlineData = r.bin2()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                if (inlineData.isEmpty()) {
                    val xferId = 9001L
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = expectedAsset,
                            vFileType = assetType,
                        ),
                    )
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket #$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                }
                val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateInventoryItem }
                }
                sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                val params = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 205.toByte() }
                val uiJob = callerScope.launch {
                    val _ = session.saveAndSyncShape(params)
                }
                bakeStarted.await()
                assertTrue(
                    "Expected Baking state while SSA bake is in flight",
                    session.appearanceSyncState.value is AppearanceSyncState.Baking,
                )
                assertTrue("Expected appearanceSaveActive true while saving", session.appearanceSaveActive.value)

                // Simulate Back press / UI navigation cancelling the composable scope.
                callerScope.cancel()
                uiJob.join()
                assertTrue(
                    "Cancelling caller scope must not cancel the session-scoped save",
                    session.appearanceSyncState.value is AppearanceSyncState.Baking,
                )

                // Release the server-side bake; session save must finish and reach Succeeded.
                val _ = releaseBake.complete(Unit)
                val finalState = session.appearanceSyncState.awaitState(what = "Succeeded after caller cancel") {
                    it is AppearanceSyncState.Succeeded
                }
                assertTrue(finalState is AppearanceSyncState.Succeeded)
                val _ = session.appearanceSaveActive.awaitState(what = "appearanceSaveActive false") { !it }
            } finally {
                val _ = releaseBake.complete(Unit)
                uploadResponder.cancel()
                callerScope.cancel()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeDisconnectDuringBakeResetsSyncStateToIdle() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val bakeStarted = CompletableDeferred<Unit>()
        val neverReleaseBake = CompletableDeferred<Unit>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (url.startsWith("https://sim.test/viewer-asset") && url.contains("bodypart_id=$oldAssetId")) {
                    return HttpResponse(200, LLWearable.createDefault(WearableType.SHAPE, "My Shape").serializeBytes())
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to oldAssetId,
                                            "flags" to 0,
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x7FFFFFFF,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/ssa-bake" -> {
                    val _ = bakeStarted.complete(Unit)
                    neverReleaseBake.await()
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
            )
            val uploadResponder = sessionScope.launch {
                val uploadPkt = sim.awaitState(what = "AssetUploadRequest") { s ->
                    s.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                }
                val r = WireReader(uploadPkt.second)
                val txId = r.uuid()
                val assetType = r.u8()
                val _ = r.bool()
                val _ = r.bool()
                val inlineData = r.bin2()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                if (inlineData.isEmpty()) {
                    val xferId = 9002L
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = expectedAsset,
                            vFileType = assetType,
                        ),
                    )
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket #$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                }
                val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateInventoryItem }
                }
                sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                val saveJob = session.launchAppearanceSave {
                    val _ = session.saveAndSyncShape(VisualParams.defaultParams())
                }
                bakeStarted.await()
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Baking)

                // Disconnect while SSA bake is active -> cancels save and resets state to Idle.
                session.logout()
                saveJob.join()
                val _ = session.appearanceSyncState.awaitState(what = "Idle after disconnect") {
                    it is AppearanceSyncState.Idle
                }
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                neverReleaseBake.cancel()
                uploadResponder.cancel()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun saveWearableInPlaceDisconnectDuringSsaBakeResetsSyncStateToIdle() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val bakeStarted = CompletableDeferred<Unit>()
        val neverReleaseBake = CompletableDeferred<Unit>()
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to skinItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Skin",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to oldAssetId,
                                            "flags" to WearableType.SKIN.code,
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x7FFFFFFF,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/ssa-bake" -> {
                    val _ = bakeStarted.complete(Unit)
                    neverReleaseBake.await()
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
            )
            val uploadResponder = sessionScope.launch {
                val uploadPkt = sim.awaitState(what = "AssetUploadRequest") { s ->
                    s.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                }
                val r = WireReader(uploadPkt.second)
                val txId = r.uuid()
                val assetType = r.u8()
                val _ = r.bool()
                val _ = r.bool()
                val inlineData = r.bin2()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                if (inlineData.isEmpty()) {
                    val xferId = 9003L
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = expectedAsset,
                            vFileType = assetType,
                        ),
                    )
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket #$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                }
                val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateInventoryItem }
                }
                sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(skinItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn skin") {
                    it[WearableType.SKIN]?.firstOrNull { w -> w.itemId == skinItemId }
                }

                val saveJob = session.launchAppearanceSave {
                    val _ = session.saveWearableInPlace(WearableType.SKIN, baseSkin, VisualParams.defaultParams())
                }
                bakeStarted.await()
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Baking)

                // Disconnect cancels the SSA wearable bake and resets _appearanceSyncState to Idle.
                session.logout()
                saveJob.join()
                val _ = session.appearanceSyncState.awaitState(what = "Idle after wearable SSA cancel") {
                    it is AppearanceSyncState.Idle
                }
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                neverReleaseBake.cancel()
                uploadResponder.cancel()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun overlappingSaveAndSyncShapeCancelsSupersededSaveWithoutClobberingNewerState() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val firstBakeStarted = CompletableDeferred<Unit>()
        val firstBakeGate = CompletableDeferred<Unit>()
        val bakeCount = java.util.concurrent.atomic.AtomicInteger(0)

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (url.startsWith("https://sim.test/viewer-asset")) {
                    return HttpResponse(200, LLWearable.createDefault(WearableType.SHAPE, "My Shape").serializeBytes())
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to oldAssetId,
                                            "flags" to 0,
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x7FFFFFFF,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/ssa-bake" -> {
                    val idx = bakeCount.incrementAndGet()
                    if (idx == 1) {
                        val _ = firstBakeStarted.complete(Unit)
                        firstBakeGate.await()
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
            )
            var handledUploads = 0
            val uploadResponder = sessionScope.launch {
                while (true) {
                    val uploadPkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    val idx = handledUploads++
                    val r = WireReader(uploadPkt.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    val _ = r.bool()
                    val _ = r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    if (inlineData.isEmpty()) {
                        val xferId = 9100L + idx
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                    }
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$idx") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(idx)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                val firstJob = sessionScope.launch {
                    val _ = session.saveAndSyncShape(VisualParams.defaultParams())
                }
                firstBakeStarted.await()
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Baking)

                // Launching a newer save supersedes the first save and completes with Succeeded.
                val secondOk = session.saveAndSyncShape(
                    VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 180.toByte() },
                )
                firstJob.join()
                assertTrue("Superseding save must succeed", secondOk)
                assertTrue(
                    "Superseded save cleanup must not clobber newer save Succeeded state",
                    session.appearanceSyncState.value is AppearanceSyncState.Succeeded,
                )
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                firstBakeGate.cancel()
                uploadResponder.cancelAndJoin()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeEmitsUploadingTracksActiveAndCancelsOnDisconnect() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val uploadStarted = CompletableDeferred<Unit>()
        val releaseUpload = CompletableDeferred<Unit>()
        val bakeStarted = CompletableDeferred<Unit>()
        val neverReleaseBake = CompletableDeferred<Unit>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (url.startsWith("https://sim.test/viewer-asset") && url.contains("bodypart_id=$oldAssetId")) {
                    return HttpResponse(200, LLWearable.createDefault(WearableType.SHAPE, "My Shape").serializeBytes())
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to oldAssetId,
                                            "flags" to 0,
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x7FFFFFFF,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/ssa-bake" -> {
                    val _ = bakeStarted.complete(Unit)
                    neverReleaseBake.await()
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val callerScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
            )
            val uploadResponder = sessionScope.launch {
                val uploadPkt = sim.awaitState(what = "AssetUploadRequest") { s ->
                    s.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                }
                val _ = uploadStarted.complete(Unit)
                releaseUpload.await()
                val r = WireReader(uploadPkt.second)
                val txId = r.uuid()
                val assetType = r.u8()
                val _ = r.bool()
                val _ = r.bool()
                val inlineData = r.bin2()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                if (inlineData.isEmpty()) {
                    val xferId = 9201L
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = expectedAsset,
                            vFileType = assetType,
                        ),
                    )
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                }
                val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateInventoryItem }
                }
                sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                val saveJob = callerScope.launch {
                    val _ = session.saveAndSyncShape(VisualParams.defaultParams(), saveAsNew = false)
                }
                uploadStarted.await()
                assertTrue(
                    "Expected Uploading state during saveAndSyncShape UDP upload",
                    session.appearanceSyncState.value is AppearanceSyncState.Uploading,
                )
                assertTrue("Expected appearanceSaveActive true during saveAndSyncShape", session.appearanceSaveActive.value)

                val _ = releaseUpload.complete(Unit)
                bakeStarted.await()
                assertTrue(
                    "Expected Baking state during saveAndSyncShape SSA bake",
                    session.appearanceSyncState.value is AppearanceSyncState.Baking,
                )
                assertTrue("Expected appearanceSaveActive true during saveAndSyncShape bake", session.appearanceSaveActive.value)

                // Disconnect cancels the tracked saveAndSyncShape job and resets state to Idle.
                session.logout()
                saveJob.join()
                val _ = session.appearanceSyncState.awaitState(what = "Idle after saveAndSyncShape disconnect") {
                    it is AppearanceSyncState.Idle
                }
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                val _ = releaseUpload.complete(Unit)
                neverReleaseBake.cancel()
                uploadResponder.cancel()
                callerScope.cancel()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun saveWornShapeAsEmitsUploadingTracksActiveAndCancelsOnDisconnect() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val uploadStarted = CompletableDeferred<Unit>()
        val releaseUpload = CompletableDeferred<Unit>()
        val bakeStarted = CompletableDeferred<Unit>()
        val neverReleaseBake = CompletableDeferred<Unit>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (url.startsWith("https://sim.test/viewer-asset") && url.contains("bodypart_id=$oldAssetId")) {
                    return HttpResponse(200, LLWearable.createDefault(WearableType.SHAPE, "My Shape").serializeBytes())
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> {
                    val req = Llsd.parseXml(body).asLlsdMap()
                    val folders = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        when (fid) {
                            bodyPartsId -> mapOf(
                                "folder_id" to fid,
                                "version" to 2,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to shapeItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "My Shape",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "asset_id" to oldAssetId,
                                        "flags" to 0,
                                        "permissions" to mapOf(
                                            "base_mask" to 0x7FFFFFFF,
                                            "owner_mask" to 0x7FFFFFFF,
                                        ),
                                    ),
                                ),
                            )

                            else -> mapOf(
                                "folder_id" to fid,
                                "version" to 2,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            )
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
                }

                "https://sim.test/ssa-bake" -> {
                    if (uploadStarted.isCompleted) {
                        val _ = bakeStarted.complete(Unit)
                        neverReleaseBake.await()
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val callerScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val createResponder = sessionScope.launch {
                val pkt = sim.awaitState(what = "CreateInventoryItem") { s ->
                    s.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                }
                val created = parseCreateInventoryItem(pkt.second)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = created.transactionId,
                        callbackId = created.callbackId,
                        item = InventoryItem(
                            id = UUID.randomUUID(),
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
            }
            val uploadResponder = sessionScope.launch {
                val uploadPkt = sim.awaitState(what = "AssetUploadRequest") { s ->
                    s.packets.firstOrNull { it.first == Msg.AssetUploadRequest }
                }
                val _ = uploadStarted.complete(Unit)
                releaseUpload.await()
                val r = WireReader(uploadPkt.second)
                val txId = r.uuid()
                val assetType = r.u8()
                val _ = r.bool()
                val _ = r.bool()
                val inlineData = r.bin2()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                if (inlineData.isEmpty()) {
                    val xferId = 9202L
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = expectedAsset,
                            vFileType = assetType,
                        ),
                    )
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                }
                val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateInventoryItem }
                }
                sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                val saveJob = callerScope.launch {
                    val _ = session.saveWornShapeAs("Copied Shape", VisualParams.defaultParams())
                }
                uploadStarted.await()
                assertTrue(
                    "Expected Uploading state during saveWornShapeAs UDP upload",
                    session.appearanceSyncState.value is AppearanceSyncState.Uploading,
                )
                assertTrue("Expected appearanceSaveActive true during saveWornShapeAs", session.appearanceSaveActive.value)

                val _ = releaseUpload.complete(Unit)
                bakeStarted.await()
                assertTrue(
                    "Expected Baking state during saveWornShapeAs SSA bake",
                    session.appearanceSyncState.value is AppearanceSyncState.Baking,
                )
                assertTrue("Expected appearanceSaveActive true during saveWornShapeAs bake", session.appearanceSaveActive.value)

                // Disconnect cancels the tracked saveWornShapeAs job and resets state to Idle.
                session.logout()
                saveJob.join()
                val _ = session.appearanceSyncState.awaitState(what = "Idle after saveWornShapeAs disconnect") {
                    it is AppearanceSyncState.Idle
                }
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                val _ = releaseUpload.complete(Unit)
                neverReleaseBake.cancel()
                uploadResponder.cancel()
                createResponder.cancel()
                callerScope.cancel()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeAndSaveWornShapeAsSerializeAgainstConcurrentAppearanceSaves() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val firstBakeStarted = CompletableDeferred<Unit>()
        val firstBakeGate = CompletableDeferred<Unit>()
        val thirdBakeStarted = CompletableDeferred<Unit>()
        val thirdBakeGate = CompletableDeferred<Unit>()
        val trackBakes = AtomicBoolean(false)
        val bakeCount = java.util.concurrent.atomic.AtomicInteger(0)
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$oldAssetId") -> HttpResponse(
                    200,
                    LLWearable.createDefault(WearableType.SHAPE, "My Shape").serializeBytes(),
                )

                url.contains("bodypart_id=") -> {
                    val requestedId = runCatching { UUID.fromString(url.substringAfter("bodypart_id=").substringBefore('&')) }.getOrNull()
                    val bytes = requestedId?.let { uploadedAssets[it] }
                    if (bytes != null) HttpResponse(200, bytes) else HttpResponse(404, ByteArray(0))
                }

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
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> {
                    val req = Llsd.parseXml(body).asLlsdMap()
                    val folders = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        when (fid) {
                            bodyPartsId -> mapOf(
                                "folder_id" to fid,
                                "version" to 2,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to shapeItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "My Shape",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "asset_id" to oldAssetId,
                                        "flags" to 0,
                                        "permissions" to mapOf(
                                            "base_mask" to 0x7FFFFFFF,
                                            "owner_mask" to 0x7FFFFFFF,
                                        ),
                                    ),
                                ),
                            )

                            else -> mapOf(
                                "folder_id" to fid,
                                "version" to 2,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            )
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
                }

                "https://sim.test/ssa-bake" -> {
                    if (trackBakes.get()) {
                        when (bakeCount.incrementAndGet()) {
                            1 -> {
                                val _ = firstBakeStarted.complete(Unit)
                                firstBakeGate.await()
                            }

                            3 -> {
                                val _ = thirdBakeStarted.complete(Unit)
                                thirdBakeGate.await()
                            }
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            var handledUploads = 0
            val uploadResponder = sessionScope.launch {
                while (true) {
                    val uploadPkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    val idx = handledUploads++
                    val r = WireReader(uploadPkt.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    val _ = r.bool()
                    val _ = r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    val receivedBytes = if (inlineData.isNotEmpty()) {
                        inlineData
                    } else {
                        val xferId = 9300L + idx
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        val out = java.io.ByteArrayOutputStream()
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                        out.toByteArray()
                    }
                    uploadedAssets[expectedAsset] = receivedBytes
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$idx") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(idx)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                }
            }
            var handledCreates = 0
            val createResponder = sessionScope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                    }
                    handledCreates++
                    val created = parseCreateInventoryItem(pkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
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
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                // 1. saveAndSyncShape in flight is superseded cleanly by saveWornShapeAs.
                trackBakes.set(true)
                val firstJob = sessionScope.launch {
                    val _ = session.saveAndSyncShape(VisualParams.defaultParams(), saveAsNew = false)
                }
                firstBakeStarted.await()
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Baking)

                val secondResult = session.saveWornShapeAs(
                    "Superseding Copy",
                    VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 190.toByte() },
                )
                firstJob.join()
                assertTrue("Superseding saveWornShapeAs must succeed: $secondResult", secondResult is ShapeSaveResult.Success)
                assertTrue(
                    "Superseded saveAndSyncShape cleanup must not clobber saveWornShapeAs Succeeded state",
                    session.appearanceSyncState.value is AppearanceSyncState.Succeeded,
                )
                assertFalse(session.appearanceSaveActive.value)

                // 2. saveWornShapeAs in flight is superseded cleanly by saveAndSyncShape.
                val thirdJob = sessionScope.launch {
                    val _ = session.saveWornShapeAs("Superseded Copy", VisualParams.defaultParams())
                }
                thirdBakeStarted.await()
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Baking)

                val fourthOk = session.saveAndSyncShape(
                    VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 200.toByte() },
                    saveAsNew = false,
                )
                thirdJob.join()
                assertTrue("Superseding saveAndSyncShape must succeed", fourthOk)
                assertTrue(
                    "Superseded saveWornShapeAs cleanup must not clobber saveAndSyncShape Succeeded state",
                    session.appearanceSyncState.value is AppearanceSyncState.Succeeded,
                )
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                firstBakeGate.cancel()
                thirdBakeGate.cancel()
                uploadResponder.cancelAndJoin()
                createResponder.cancelAndJoin()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeAndSaveWornShapeAsSetFailedSyncStateOnUploadError() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (url.startsWith("https://sim.test/viewer-asset") && url.contains("bodypart_id=$oldAssetId")) {
                    return HttpResponse(200, LLWearable.createDefault(WearableType.SHAPE, "My Shape").serializeBytes())
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "asset_id" to oldAssetId,
                                            "flags" to 0,
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x7FFFFFFF,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
            )
            var handledUploads = 0
            val failingUploadResponder = sessionScope.launch {
                while (true) {
                    val uploadPkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    val idx = handledUploads++
                    val r = WireReader(uploadPkt.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    val _ = r.bool()
                    val _ = r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    if (inlineData.isEmpty()) {
                        val xferId = 9400L + idx
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                    }
                    // Reject the upload so persistWearable* throws IOException after Uploading state is set.
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(false).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                }
            }
            var handledCreates = 0
            val createResponder = sessionScope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                    }
                    handledCreates++
                    val created = parseCreateInventoryItem(pkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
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
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                val inPlaceOk = session.saveAndSyncShape(VisualParams.defaultParams(), saveAsNew = false)
                assertFalse("Expected saveAndSyncShape error on rejected upload", inPlaceOk)
                val inPlaceFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull(
                    "Expected Failed sync state after saveAndSyncShape upload error, got ${session.appearanceSyncState.value}",
                    inPlaceFailed,
                )
                assertFalse("Pre-upload saveAndSyncShape error must keep persisted = false", inPlaceFailed!!.persisted)
                assertEquals(setOf(WearableType.SHAPE, WearableType.SKIN), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)
                assertFalse(session.appearanceSaveActive.value)

                val copyRes = session.saveWornShapeAs("Failing Copy", VisualParams.defaultParams())
                assertTrue("Expected saveWornShapeAs error on rejected upload, got $copyRes", copyRes is ShapeSaveResult.Error)
                val copyFailed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull(
                    "Expected Failed sync state after saveWornShapeAs upload error, got ${session.appearanceSyncState.value}",
                    copyFailed,
                )
                assertFalse("Pre-upload saveWornShapeAs error must keep persisted = false", copyFailed!!.persisted)
                assertEquals(setOf(WearableType.SHAPE, WearableType.SKIN), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                failingUploadResponder.cancelAndJoin()
                createResponder.cancelAndJoin()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun overlappingBackgroundSsaBakeDoesNotClobberSaveAndSyncShapeOrUploadFailure(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val bgBakeStarted = CompletableDeferred<Unit>()
        val secondBgBakeStarted = CompletableDeferred<Unit>()
        val bgBakeGate = CompletableDeferred<Unit>()
        val bakeCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val failNextUpload = AtomicBoolean(false)

        val existingAssetText = """
            LLWearable version 22
            My Shape

            	permissions 0
            	{
            		base_mask	7fffffff
            		owner_mask	7fffffff
            		group_mask	00000000
            		everyone_mask	00000000
            		next_owner_mask	00082000
            		creator_id	00000000-0000-0000-0000-000000000000
            		owner_id	00000000-0000-0000-0000-000000000000
            		last_owner_id	00000000-0000-0000-0000-000000000000
            		group_id	00000000-0000-0000-0000-000000000000
            	}
            type 0
            parameters 1
            33 0.5000
            textures 0
        """.trimIndent()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.startsWith("https://sim.test/viewer-asset") -> HttpResponse(200, existingAssetText.toByteArray(Charsets.UTF_8))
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
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/update-appearance",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch-inv" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "flags" to WearableType.SHAPE.code,
                                            "asset_id" to oldAssetId,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL,
                                                "owner_mask" to InventoryItem.PERM_ALL,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/update-appearance" -> {
                    val callNum = bakeCalls.incrementAndGet()
                    if (callNum == 1) {
                        // First background SSA bake: block until superseded or cancelled.
                        val _ = bgBakeStarted.complete(Unit)
                        bgBakeGate.await()
                    } else if (callNum == 3) {
                        // Second background SSA bake: block until superseded or cancelled.
                        val _ = secondBgBakeStarted.complete(Unit)
                        bgBakeGate.await()
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
                appearanceBakeDebounceMs = 0L,
            )
            var handledUploads = 0
            val uploadResponder = sessionScope.launch {
                while (true) {
                    val uploadPkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    val idx = handledUploads++
                    val r = WireReader(uploadPkt.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    val _ = r.bool()
                    val _ = r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    if (inlineData.isEmpty()) {
                        val xferId = 9200L + idx
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                    }
                    val uploadOk = !failNextUpload.get()
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(uploadOk).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    if (uploadOk) {
                        val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$idx") { f ->
                            f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(idx)
                        }
                        sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                    }
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                // Trigger an in-flight background SSA bake.
                session.syncAppearanceToGrid()
                bgBakeStarted.await()
                val _ = session.appearanceSyncState.awaitState(what = "background Baking") { it is AppearanceSyncState.Baking }

                val observed = CopyOnWriteArrayList<AppearanceSyncState>()
                val collector = sessionScope.launch {
                    session.appearanceSyncState.collect { observed += it }
                }

                // 1. Explicit shape save succeeds without stale Idle or premature Succeeded from the cancelled background bake.
                val saved = session.saveAndSyncShape(
                    VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 175.toByte() },
                )
                assertTrue("Explicit shape save must succeed", saved)
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                assertFalse(
                    "Overlapping background bake must not flash Idle during shape save, observed=$observed",
                    observed.any { it is AppearanceSyncState.Idle },
                )

                // 2. Upload failure while a background SSA bake is in flight must stay Failed(persisted = false) and never emit Succeeded or Idle.
                val failureObserved = CopyOnWriteArrayList<AppearanceSyncState>()
                collector.cancel()
                val failureCollector = sessionScope.launch {
                    session.appearanceSyncState.collect { failureObserved += it }
                }
                failNextUpload.set(true)
                session.syncAppearanceToGrid()
                secondBgBakeStarted.await()
                val _ = session.appearanceSyncState.awaitState(what = "second background Baking") { it is AppearanceSyncState.Baking }

                val failedSave = session.saveAndSyncShape(
                    VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 190.toByte() },
                )
                failureCollector.cancel()
                assertFalse("Shape save must fail when upload fails", failedSave)
                val finalState = session.appearanceSyncState.value
                assertTrue("Final state must be Failed, got: $finalState", finalState is AppearanceSyncState.Failed)
                assertFalse("Pre-upload failure must have persisted=false", (finalState as AppearanceSyncState.Failed).persisted)
                assertFalse(
                    "Cancelled background bake must not flash Idle during failed shape save, observed=$failureObserved",
                    failureObserved.any { it is AppearanceSyncState.Idle },
                )
            } finally {
                bgBakeGate.cancel()
                uploadResponder.cancelAndJoin()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun overlappingBackgroundSsaBakeDoesNotClobberSaveWearableInPlaceAndDisconnectResetsToIdle(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldAssetId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val bgBakeStarted = CompletableDeferred<Unit>()
        val bgBakeGate = CompletableDeferred<Unit>()
        val bakeCalls = java.util.concurrent.atomic.AtomicInteger(0)

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "UpdateAvatarAppearance" to "https://sim.test/update-appearance",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch-inv" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "Editable Shape",
                                            "type" to 13,
                                            "inv_type" to 18,
                                            "flags" to WearableType.SHAPE.code,
                                            "asset_id" to oldAssetId,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL,
                                                "owner_mask" to InventoryItem.PERM_ALL,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/update-appearance" -> {
                    val callNum = bakeCalls.incrementAndGet()
                    if (callNum == 1 || callNum >= 3) {
                        bgBakeStarted.complete(Unit)
                        bgBakeGate.await()
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sessionScope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = sessionScope,
                appearanceBakeDebounceMs = 0L,
            )
            var handledUploads = 0
            val uploadResponder = sessionScope.launch {
                while (true) {
                    val uploadPkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    val idx = handledUploads++
                    val r = WireReader(uploadPkt.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    val _ = r.bool()
                    val _ = r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    if (inlineData.isEmpty()) {
                        val xferId = 9300L + idx
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                    }
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$idx") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(idx)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "UpdateAvatarAppearance cap") { it["UpdateAvatarAppearance"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                // Start background SSA bake and confirm Baking state.
                session.syncAppearanceToGrid()
                bgBakeStarted.await()
                val _ = session.appearanceSyncState.awaitState(what = "background Baking") { it is AppearanceSyncState.Baking }

                val observed = CopyOnWriteArrayList<AppearanceSyncState>()
                val collector = sessionScope.launch {
                    session.appearanceSyncState.collect { observed += it }
                }

                val editedWearable = LLWearable(
                    version = LLWearable.FORMAT_VERSION,
                    name = "Editable Shape",
                    typeCode = WearableType.SHAPE.code,
                )
                val uploadedId = session.saveWearableInPlace(
                    wearableType = WearableType.SHAPE,
                    wearable = editedWearable,
                    itemId = shapeItemId,
                )
                collector.cancel()
                assertNotNull(uploadedId)
                assertTrue(
                    "saveWearableInPlace must end in Succeeded, got: ${session.appearanceSyncState.value}",
                    session.appearanceSyncState.value is AppearanceSyncState.Succeeded,
                )
                assertFalse(
                    "Overlapping background bake must not flash Idle during saveWearableInPlace, observed=$observed",
                    observed.any { it is AppearanceSyncState.Idle },
                )

                // Region change and disconnect must still reset _appearanceSyncState to Idle when no active save remains.
                session.syncAppearanceToGrid()
                val _ = session.appearanceSyncState.awaitState(what = "Baking before region change") { it is AppearanceSyncState.Baking }
                val _ = session.appearanceBakeCoordinator.onRegionChanging()
                assertEquals(
                    "onRegionChanging must reset appearanceSyncState to Idle when no save is active",
                    AppearanceSyncState.Idle,
                    session.appearanceSyncState.value,
                )

                val _ = session.appearanceBakeCoordinator.configureRegion("https://sim.test/update-appearance")
                session.syncAppearanceToGrid()
                val _ = session.appearanceSyncState.awaitState(what = "Baking before disconnect") { it is AppearanceSyncState.Baking }
                session.logout()
                assertEquals(
                    "Disconnect must reset appearanceSyncState to Idle when no save is active",
                    AppearanceSyncState.Idle,
                    session.appearanceSyncState.value,
                )
            } finally {
                bgBakeGate.cancel()
                uploadResponder.cancelAndJoin()
                session.logout()
                sessionScope.cancel()
            }
        }
    }

    @Test
    fun saveWornShapeAsClearsShapeDirtySlotAndMarksPersistedWhenCofSyncFailsAfterUpload(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val failCofLink = AtomicBoolean(false)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url.contains("bodypart_id=$shapeAssetId") -> HttpResponse(200, baseShape.serializeBytes())
                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "InventoryAPIv3" to "https://sim.test/ais",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                url == "https://sim.test/fetch-inv" -> {
                    val req = Llsd.parseXml(body).asLlsdMap()
                    val folders = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        when (fid) {
                            bodyPartsId -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to shapeItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "My Shape",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "flags" to WearableType.SHAPE.code,
                                        "desc" to "",
                                        "asset_id" to shapeAssetId,
                                        "permissions" to mapOf(
                                            "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "group_mask" to 0,
                                            "everyone_mask" to 0,
                                            "next_owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                        ),
                                    ),
                                ),
                            )

                            else -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            )
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
                }

                url.startsWith("https://sim.test/ais") -> if (failCofLink.get()) {
                    HttpResponse(403, ByteArray(0))
                } else {
                    HttpResponse(200, Llsd.toXml(mapOf("links" to listOf(mapOf("item_id" to UUID.randomUUID())))).toByteArray())
                }

                url == "https://sim.test/ssa-bake" -> HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = scope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val secureId = UUID.randomUUID()
            var handledUploads = 0
            val uploadResponder = scope.launch {
                var nextXferId = 9601L
                while (true) {
                    val req = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    handledUploads++
                    val r = WireReader(req.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    val _ = r.bool()
                    val _ = r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    if (inlineData.isEmpty()) {
                        val xferId = nextXferId++
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                    }
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updateIndex = handledUploads - 1
                    val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$updateIndex") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updateIndex)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                }
            }
            var handledCreates = 0
            val createResponder = scope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                    }
                    handledCreates++
                    val created = parseCreateInventoryItem(pkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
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
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(shapeItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") {
                    it[WearableType.SHAPE]?.firstOrNull { w -> w.itemId == shapeItemId }
                }

                val params = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 215.toByte() }
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                failCofLink.set(true)

                val result = session.saveWornShapeAs("COF Failure Copy", params)
                assertTrue("Expected ShapeSaveResult.Error when COF sync fails after upload, got $result", result is ShapeSaveResult.Error)
                val failed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull(
                    "Expected AppearanceSyncState.Failed when COF sync fails after upload, got ${session.appearanceSyncState.value}",
                    failed,
                )
                assertTrue("Post-upload COF sync exception must preserve persisted = true", failed!!.persisted)
                assertTrue("Post-upload COF sync exception must remain retryable", failed.retryable)
                assertEquals(setOf(WearableType.SKIN), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                uploadResponder.cancelAndJoin()
                createResponder.cancelAndJoin()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun saveWearableAsCopyClearsTargetDirtySlotAndMarksPersistedWhenCofSyncFailsAfterUpload(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
        val failCofLink = AtomicBoolean(false)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url.contains("bodypart_id=$skinAssetId") -> HttpResponse(200, baseSkin.serializeBytes())
                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch-inv",
                            "InventoryAPIv3" to "https://sim.test/ais",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(),
                )

                url == "https://sim.test/fetch-inv" -> {
                    val req = Llsd.parseXml(body).asLlsdMap()
                    val folders = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        when (fid) {
                            bodyPartsId -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to skinItemId,
                                        "parent_id" to bodyPartsId,
                                        "name" to "My Skin",
                                        "type" to 13,
                                        "inv_type" to 18,
                                        "flags" to WearableType.SKIN.code,
                                        "desc" to "",
                                        "asset_id" to skinAssetId,
                                        "permissions" to mapOf(
                                            "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            "group_mask" to 0,
                                            "everyone_mask" to 0,
                                            "next_owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                        ),
                                    ),
                                ),
                            )

                            else -> mapOf(
                                "folder_id" to fid,
                                "version" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            )
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
                }

                url.startsWith("https://sim.test/ais") -> if (failCofLink.get()) {
                    HttpResponse(403, ByteArray(0))
                } else {
                    HttpResponse(200, Llsd.toXml(mapOf("links" to listOf(mapOf("item_id" to UUID.randomUUID())))).toByteArray())
                }

                url == "https://sim.test/ssa-bake" -> HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = scope,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val secureId = UUID.randomUUID()
            var handledUploads = 0
            val uploadResponder = scope.launch {
                var nextXferId = 9701L
                while (true) {
                    val req = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                    }
                    handledUploads++
                    val r = WireReader(req.second)
                    val txId = r.uuid()
                    val assetType = r.u8()
                    val _ = r.bool()
                    val _ = r.bool()
                    val inlineData = r.bin2()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    if (inlineData.isEmpty()) {
                        val xferId = nextXferId++
                        sim.inject(
                            Messages.requestXfer(
                                xferId = xferId,
                                filename = "",
                                filePath = 0,
                                deleteOnCompletion = false,
                                useBigPackets = false,
                                vFileId = expectedAsset,
                                vFileType = assetType,
                            ),
                        )
                        var nextPkt = 0
                        while (true) {
                            val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                                s.packets.asSequence()
                                    .filter { it.first == Msg.SendXferPacket }
                                    .map { Messages.parse(Msg.SendXferPacket, it.second) as app.linkpoint.core.net.Incoming.SendXferPacket }
                                    .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                            }
                            sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                            if (pkt.isLastPacket) break
                            nextPkt++
                        }
                    }
                    val reply = WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updateIndex = handledUploads - 1
                    val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$updateIndex") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updateIndex)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
                }
            }
            var handledCreates = 0
            val createResponder = scope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                    }
                    handledCreates++
                    val created = parseCreateInventoryItem(pkt.second)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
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
                }
            }
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)
                session.fetchInventoryFolder(bodyPartsId)
                assertTrue(session.wearItem(session.inventory.value.findItem(skinItemId)!!))
                val _ = session.wornWearables.awaitStateValue(what = "worn skin") {
                    it[WearableType.SKIN]?.firstOrNull { w -> w.itemId == skinItemId }
                }

                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))
                failCofLink.set(true)

                var thrown: java.io.IOException? = null
                try {
                    val _ = session.saveWearableAsCopy(
                        wearableType = WearableType.SKIN,
                        wearable = baseSkin,
                        newName = "COF Failure Skin Copy",
                        targetFolderId = bodyPartsId,
                    )
                } catch (e: java.io.IOException) {
                    thrown = e
                }
                assertNotNull("Expected IOException when COF sync fails after wearable copy upload", thrown)
                val failed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull(
                    "Expected AppearanceSyncState.Failed when COF sync fails after upload, got ${session.appearanceSyncState.value}",
                    failed,
                )
                assertTrue("Post-upload COF sync exception must preserve persisted = true", failed!!.persisted)
                assertTrue("Post-upload COF sync exception must remain retryable", failed.retryable)
                assertEquals(setOf(WearableType.SHAPE), session.dirtyAppearanceSlots.value)
                assertTrue(session.isAppearanceEditingDirty.value)
                assertFalse(session.appearanceSaveActive.value)
            } finally {
                uploadResponder.cancelAndJoin()
                createResponder.cancelAndJoin()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun incomingAvatarAppearancePreservesUncuratedDirtyWearableWireIndicesUntilClean(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()

        val socksIdx = VisualParams.wireIndexForParamId(617) // SOCKS (0 curated sliders, 4 canonical wire indices)
        val uncuratedHairIdx = VisualParams.wireIndexForParamId(16) // Uncurated HAIR wire param
        val curatedSkinIndices = VisualParams.slidersFor(WearableType.SKIN).map { it.paramIndex }.toSet()
        val uncuratedSkinIdx = (VisualParams.wireIndicesFor(WearableType.SKIN) - curatedSkinIndices).first()

        assertTrue(socksIdx in VisualParams.wireIndicesFor(WearableType.SOCKS))
        assertTrue(uncuratedHairIdx in VisualParams.wireIndicesFor(WearableType.HAIR))
        assertTrue(uncuratedSkinIdx in VisualParams.wireIndicesFor(WearableType.SKIN))

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == "https://sim.test/seed") {
                    return HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateAvatarAppearance" to "https://sim.test/ssa-bake")).toByteArray(),
                    )
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http = fakeHttp, scope = scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                // This test exercises incoming appearance packets, not the legacy bake pipeline.
                // Resolve SSA first so the initial random Shape marker cannot start a background
                // legacy bake that recomputes unrelated preview bytes during the two injections.
                val _ = session.appearanceBakeCoordinator.regionConfig.awaitState(what = "SSA enabled") {
                    it.isSsaEnabled
                }
                syncInitialWearables(sim, session)

                val localParams = VisualParams.defaultParams().also {
                    it[socksIdx] = 210.toByte()
                    it[uncuratedHairIdx] = 188.toByte()
                    it[uncuratedSkinIdx] = 172.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = localParams,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                )

                // Mark SOCKS and HAIR dirty while keeping SKIN clean.
                session.setDirtyAppearanceSlots(setOf(WearableType.SOCKS, WearableType.HAIR))

                val serverParamsWhileDirty = VisualParams.defaultParams().also {
                    it[socksIdx] = 44.toByte()
                    it[uncuratedHairIdx] = 55.toByte()
                    it[uncuratedSkinIdx] = 66.toByte()
                }
                injectAvatarAppearance(sim, sim.agent, serverParamsWhileDirty, appearanceVersion = 2, cofVersion = 3)
                // Await the actual merged bytes and version together.
                val mergedAppearanceWhileDirty = session.scene.awaitSceneValue(what = "AvatarAppearance v2 while dirty") { sc ->
                    sc.avatarAppearance(sim.agent)?.takeIf {
                        it.appearanceVersion == 2 &&
                            (it.visualParams[socksIdx].toInt() and 0xFF) == 210 &&
                            (it.visualParams[uncuratedHairIdx].toInt() and 0xFF) == 188 &&
                            (it.visualParams[uncuratedSkinIdx].toInt() and 0xFF) == 66
                    }
                }

                assertArrayEquals(serverParamsWhileDirty, mergedAppearanceWhileDirty.persistedVisualParams)
                val mergedWhileDirty = mergedAppearanceWhileDirty.visualParams
                assertEquals(
                    "Dirty SOCKS slot must preserve local uncurated wire byte",
                    210,
                    mergedWhileDirty[socksIdx].toInt() and 0xFF,
                )
                assertEquals(
                    "Dirty HAIR slot must preserve local uncurated wire byte",
                    188,
                    mergedWhileDirty[uncuratedHairIdx].toInt() and 0xFF,
                )
                assertEquals(
                    "Clean SKIN slot must adopt incoming server uncurated wire byte",
                    66,
                    mergedWhileDirty[uncuratedSkinIdx].toInt() and 0xFF,
                )

                // Clear dirty slots -> subsequent AvatarAppearance must adopt server bytes for SOCKS and HAIR.
                session.setDirtyAppearanceSlots(emptySet())
                val serverParamsWhenClean = VisualParams.defaultParams().also {
                    it[socksIdx] = 91.toByte()
                    it[uncuratedHairIdx] = 102.toByte()
                    it[uncuratedSkinIdx] = 113.toByte()
                }
                injectAvatarAppearance(sim, sim.agent, serverParamsWhenClean, appearanceVersion = 3, cofVersion = 4)
                val mergedAppearanceWhenClean = session.scene.awaitSceneValue(what = "AvatarAppearance v3 when clean") { sc ->
                    sc.avatarAppearance(sim.agent)?.takeIf {
                        it.appearanceVersion == 3 &&
                            (it.visualParams[socksIdx].toInt() and 0xFF) == 91 &&
                            (it.visualParams[uncuratedHairIdx].toInt() and 0xFF) == 102 &&
                            (it.visualParams[uncuratedSkinIdx].toInt() and 0xFF) == 113
                    }
                }

                assertArrayEquals(serverParamsWhenClean, mergedAppearanceWhenClean.persistedVisualParams)
                val mergedWhenClean = mergedAppearanceWhenClean.visualParams
                assertEquals(
                    "Clean SOCKS slot must adopt server wire byte",
                    91,
                    mergedWhenClean[socksIdx].toInt() and 0xFF,
                )
                assertEquals(
                    "Clean HAIR slot must adopt server wire byte",
                    102,
                    mergedWhenClean[uncuratedHairIdx].toInt() and 0xFF,
                )
                assertEquals(
                    "Clean SKIN slot must adopt server wire byte",
                    113,
                    mergedWhenClean[uncuratedSkinIdx].toInt() and 0xFF,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun nonSsaSaveAndSyncShapeRebakesModifiedVisualParamsAndHandlesLegacyBakeFailureWithPersistedState(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val oldShapeAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()
        val uploadedBakeIds = CopyOnWriteArrayList<UUID>()
        val failBakeUpload = AtomicBoolean(false)

        val skinJ2k = J2kEncoder.encode(
            width = 16,
            height = 16,
            components = 4,
            pixels = ByteArray(16 * 16 * 4) { idx -> if (idx % 4 == 3) (-1).toByte() else 180.toByte() },
        ).bytes
        val skinWearableBytes = """
            LLWearable version 22
            Legacy Base Skin
            type 1
            parameters 0
            textures 3
            ${AvatarTextureSlots.HEAD_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.UPPER_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.LOWER_BODYPAINT} $skinTexId
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val initialShapeBytes = LLWearable.createDefault(WearableType.SHAPE, "Legacy Shape").serializeBytes()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$skinAssetId") -> HttpResponse(200, skinWearableBytes)
                url.contains("bodypart_id=") -> HttpResponse(200, initialShapeBytes)
                url.contains("texture_id=$skinTexId") -> HttpResponse(200, skinJ2k)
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
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "ViewerAsset" to "https://sim.test/viewer-asset",
                            "GetTexture" to "https://sim.test/get-texture",
                            "UploadBakedTexture" to "https://sim.test/upload-baked",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> {
                    val folderMap = mapOf(
                        "folder_id" to bodyPartsId,
                        "version" to 1,
                        "categories" to emptyList<Any>(),
                        "items" to listOf(
                            mapOf(
                                "item_id" to shapeItemId,
                                "parent_id" to bodyPartsId,
                                "name" to "Legacy Shape",
                                "type" to 13,
                                "inv_type" to 18,
                                "asset_id" to oldShapeAssetId,
                                "flags" to WearableType.SHAPE.code,
                                "permissions" to mapOf(
                                    "base_mask" to 0x7FFFFFFF,
                                    "owner_mask" to 0x7FFFFFFF,
                                ),
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to listOf(folderMap))).toByteArray())
                }

                "https://sim.test/upload-baked" -> {
                    if (failBakeUpload.get()) {
                        HttpResponse(500, ByteArray(0))
                    } else {
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "state" to "upload",
                                    "uploader" to "https://sim.test/upload-baked-data",
                                ),
                            ).toByteArray(),
                        )
                    }
                }

                "https://sim.test/upload-baked-data" -> {
                    if (failBakeUpload.get()) {
                        HttpResponse(500, ByteArray(0))
                    } else {
                        val bakedAssetId = UUID.randomUUID()
                        uploadedBakeIds += bakedAssetId
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to bakedAssetId)).toByteArray(),
                        )
                    }
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = fakeHttp,
                scope = scope,
                udpUploadTimeoutMs = 1_000L,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val cachedQueries = CopyOnWriteArrayList<List<Pair<Int, UUID>>>()
            val forceSkinCacheMiss = AtomicBoolean(true)
            var handledCached = 0
            val cachedResponder = scope.launch {
                while (true) {
                    val pkt = sim.awaitStateUntilCancelled { f ->
                        f.packets.filter { it.first == Msg.AgentCachedTexture }.getOrNull(handledCached)
                    }
                    handledCached++
                    val r = WireReader(pkt.second)
                    val _ = r.uuid() // AgentID
                    val _ = r.uuid() // SessionID
                    val serial = r.s32()
                    val count = r.u8()
                    val queried = List(count) {
                        val hash = r.uuid()
                        val idx = r.u8()
                        idx to hash
                    }
                    cachedQueries += queried
                    // Cache miss for HEAD/UPPER/LOWER (skin layers) when forceSkinCacheMiss is true;
                    // cache hit for all layers when false so shape saves reuse cached bakes.
                    val missIndices = if (forceSkinCacheMiss.get()) {
                        setOf(
                            BakedTextureLayer.HEAD.bakeIndex,
                            BakedTextureLayer.UPPER.bakeIndex,
                            BakedTextureLayer.LOWER.bakeIndex,
                        )
                    } else {
                        emptySet()
                    }
                    val entries = queried.map { (idx, _) ->
                        Incoming.CachedTextureEntry(
                            textureIndex = idx,
                            textureId = if (idx in missIndices) Messages.NULL_UUID else UUID.randomUUID(),
                            hostName = "sim.legacy.test",
                        )
                    }
                    sim.inject(Messages.agentCachedTextureResponse(sim.agent, UUID.randomUUID(), serial, entries))
                }
            }

            data class ParsedAgentSetAppearance(
                val size: FloatArray,
                val wearableData: List<Pair<Int, UUID>>,
                val visualParams: ByteArray,
            )

            fun parseAgentSetAppearance(body: ByteArray): ParsedAgentSetAppearance {
                val r = WireReader(body)
                val _ = r.uuid() // AgentID
                val _ = r.uuid() // SessionID
                val _ = r.u32() // SerialNum
                val size = r.vec3() // Size
                val wCount = r.u8()
                val wearableData = List(wCount) {
                    val cacheId = r.uuid()
                    val texIdx = r.u8()
                    texIdx to cacheId
                }
                val _ = r.bin2() // TextureEntry
                val pCount = r.u8()
                val visualParams = ByteArray(pCount) { r.u8().toByte() }
                return ParsedAgentSetAppearance(size, wearableData, visualParams)
            }

            try {
                val login = buildLogin(sim, rootId, cofId, bodyPartsId)
                val secureId = UUID.fromString(login.secureSessionId)
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "UploadBakedTexture capability") {
                    it["UploadBakedTexture"] != null
                }
                assertTrue("Must be non-SSA grid", !session.appearanceBakeCoordinator.isSsaEnabled)
                session.fetchInventoryFolder(bodyPartsId)

                // Inject initial worn SHAPE + SKIN wearables so legacy bake composites skin layers on cache miss.
                val wearablesBody = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(2)
                    .uuid(shapeItemId).uuid(oldShapeAssetId).u8(WearableType.SHAPE.code and 0xFF)
                    .uuid(skinItemId).uuid(skinAssetId).u8(WearableType.SKIN.code and 0xFF)
                    .toByteArray()
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesBody, true))
                val _ = session.wornWearables.awaitState(what = "worn shape and skin") {
                    it[WearableType.SHAPE]?.firstOrNull()?.assetId == oldShapeAssetId &&
                        it[WearableType.SKIN]?.firstOrNull()?.assetId == skinAssetId
                }

                // 1. Save modified visualParams on non-SSA grid: must rebake invalidated layers, upload baked textures,
                // transmit fresh cache hashes in AgentSetAppearance, succeed, and clear dirty SHAPE slot.
                val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 33 }
                val defaultHashes = LegacyBakeHasher.computeAllHashes(
                    session.wornWearables.value,
                    VisualParams.defaultParams(),
                )
                val modifiedParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.88f)
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.HAIR))

                val uploadsBeforeFirst = sim.packets.count { it.first == Msg.AssetUploadRequest }
                val updatesBeforeFirst = sim.packets.count { it.first == Msg.UpdateInventoryItem }
                val bakesBeforeFirst = uploadedBakeIds.size
                val firstUploadResponder = scope.launch {
                    val req = sim.awaitState(what = "first AssetUploadRequest") { f ->
                        f.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(uploadsBeforeFirst)
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                    val reply = WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updatePkt = sim.awaitState(what = "first UpdateInventoryItem") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updatesBeforeFirst)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, derived))
                }

                val firstOk = session.saveAndSyncShape(modifiedParams, saveAsNew = false)
                firstUploadResponder.join()

                assertTrue("Non-SSA saveAndSyncShape with valid legacy bake must return true", firstOk)
                assertTrue(
                    "Final sync state must be Succeeded, got ${session.appearanceSyncState.value}",
                    session.appearanceSyncState.value is AppearanceSyncState.Succeeded,
                )
                assertTrue(
                    "Invalidated skin layers must be rebaked and uploaded via UploadBakedTexture",
                    uploadedBakeIds.size >= bakesBeforeFirst + 3,
                )
                assertEquals(
                    "Only SHAPE dirty slot must be cleared while HAIR remains dirty",
                    setOf(WearableType.HAIR),
                    session.dirtyAppearanceSlots.value,
                )

                val persistedAfterFirst = session.scene.avatarAppearance(sim.agent)!!.persistedVisualParams
                val expectedFirstHashes = LegacyBakeHasher.computeAllHashes(
                    session.wornWearables.value,
                    persistedAfterFirst,
                )
                val lastAppAfterFirst = sim.awaitState(what = "AgentSetAppearance after first non-SSA shape save") { f ->
                    val pkts = f.packets.toList()
                    val updIdx = pkts.indexOfLast { it.first == Msg.UpdateInventoryItem }
                    pkts.withIndex()
                        .lastOrNull { it.index > updIdx && it.value.first == Msg.AgentSetAppearance }
                        ?.value
                        ?.second
                }
                val parsedFirstApp = parseAgentSetAppearance(lastAppAfterFirst)
                assertEquals(
                    "AgentSetAppearance wearableData must match freshly recomputed legacy bake hashes",
                    expectedFirstHashes,
                    parsedFirstApp.wearableData,
                )
                assertEquals(
                    "Shape visualParams edit must keep all 11 legacy bake hashes unchanged",
                    defaultHashes,
                    parsedFirstApp.wearableData,
                )
                assertArrayEquals(
                    "AgentSetAppearance must transmit updated shape visualParams",
                    persistedAfterFirst,
                    parsedFirstApp.visualParams,
                )
                val expectedFirstSize = VisualParams.computeAvatarSize(persistedAfterFirst)
                assertEquals(expectedFirstSize.x, parsedFirstApp.size[0], 1e-4f)
                assertEquals(expectedFirstSize.y, parsedFirstApp.size[1], 1e-4f)
                assertEquals(expectedFirstSize.z, parsedFirstApp.size[2], 1e-4f)

                // 1b. Subsequent shape save with simulator cache hits: must perform zero UploadBakedTexture uploads
                // while transmitting updated visualParams, updated avatarSize, and identical layer hashes.
                forceSkinCacheMiss.set(false)
                val cachedParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.55f)
                val uploadsBeforeCached = sim.packets.count { it.first == Msg.AssetUploadRequest }
                val updatesBeforeCached = sim.packets.count { it.first == Msg.UpdateInventoryItem }
                val bakesBeforeCached = uploadedBakeIds.size
                val cachedUploadResponder = scope.launch {
                    val req = sim.awaitState(what = "cached-hit AssetUploadRequest") { f ->
                        f.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(uploadsBeforeCached)
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                    val reply = WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updatePkt = sim.awaitState(what = "cached-hit UpdateInventoryItem") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updatesBeforeCached)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, derived))
                }

                val cachedOk = session.saveAndSyncShape(cachedParams, saveAsNew = false)
                cachedUploadResponder.join()

                assertTrue("Non-SSA saveAndSyncShape on simulator cache hits must return true", cachedOk)
                assertEquals(
                    "Non-SSA shape save with simulator cache hits must perform zero UploadBakedTexture calls",
                    bakesBeforeCached,
                    uploadedBakeIds.size,
                )
                val persistedAfterCached = session.scene.avatarAppearance(sim.agent)!!.persistedVisualParams
                val lastAppAfterCached = sim.awaitState(what = "AgentSetAppearance after cache-hit shape save") { f ->
                    val pkts = f.packets.toList()
                    val updIdx = pkts.indexOfLast { it.first == Msg.UpdateInventoryItem }
                    pkts.withIndex()
                        .lastOrNull { it.index > updIdx && it.value.first == Msg.AgentSetAppearance }
                        ?.value
                        ?.second
                }
                val parsedCachedApp = parseAgentSetAppearance(lastAppAfterCached)
                assertEquals(
                    "Cache-hit shape save must keep all 11 legacy bake hashes unchanged",
                    defaultHashes,
                    parsedCachedApp.wearableData,
                )
                assertArrayEquals(
                    "Cache-hit AgentSetAppearance must transmit updated shape visualParams",
                    persistedAfterCached,
                    parsedCachedApp.visualParams,
                )
                val expectedCachedSize = VisualParams.computeAvatarSize(persistedAfterCached)
                assertEquals(expectedCachedSize.x, parsedCachedApp.size[0], 1e-4f)
                assertEquals(expectedCachedSize.y, parsedCachedApp.size[1], 1e-4f)
                assertEquals(expectedCachedSize.z, parsedCachedApp.size[2], 1e-4f)

                // 2. Legacy bake failure after shape upload (simulator cache evicted): must return false,
                // preserve Failed(persisted = true), and still clear the dirty SHAPE slot.
                forceSkinCacheMiss.set(true)
                failBakeUpload.set(true)
                val secondParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.15f)
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.HAIR))

                val uploadsBeforeSecond = sim.packets.count { it.first == Msg.AssetUploadRequest }
                val updatesBeforeSecond = sim.packets.count { it.first == Msg.UpdateInventoryItem }
                val secondUploadResponder = scope.launch {
                    val req = sim.awaitState(what = "second AssetUploadRequest") { f ->
                        f.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(uploadsBeforeSecond)
                    }
                    val rr = WireReader(req.second)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                    val reply = WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray()
                    sim.inject(Outgoing(Msg.AssetUploadComplete, reply, true))
                    val updatePkt = sim.awaitState(what = "second UpdateInventoryItem") { f ->
                        f.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(updatesBeforeSecond)
                    }
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, derived))
                }

                val secondOk = session.saveAndSyncShape(secondParams, saveAsNew = false)
                secondUploadResponder.join()

                assertFalse("Non-SSA saveAndSyncShape must return false when legacy bake fails", secondOk)
                val failedState = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Sync state must be Failed after legacy bake error", failedState)
                assertTrue("Failed state must report persisted = true after shape upload succeeded", failedState!!.persisted)
                assertTrue(
                    "Failed state must report LegacyBakeFailed, got ${failedState.failureReason}",
                    failedState.failureReason is AppearanceSyncFailureReason.LegacyBakeFailed,
                )
                assertEquals(
                    "Dirty SHAPE slot must still be cleared after post-upload legacy bake failure",
                    setOf(WearableType.HAIR),
                    session.dirtyAppearanceSlots.value,
                )
            } finally {
                cachedResponder.cancelAndJoin()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun takeOffDirtyClothingSlotAllowsIncomingAppearanceRefreshWhileProtectingDirtyShape() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val shirtItemId = UUID.randomUUID()
        val shirtAssetId = UUID.randomUUID()

        val shapeIdx = VisualParams.IDX_HEIGHT
        val shirtIdx = VisualParams.wireIndicesFor(WearableType.SHIRT).first()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == "https://sim.test/seed") {
                    return HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(http = fakeHttp, scope = scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId, bodyPartsId).copy(secureSessionId = secureId.toString()))
                // This test checks the incoming server appearance's dirty-slot merge, not the
                // independently scheduled legacy bake's required reset of an unworn slot.
                // Hold the bake lock so that a local default-param commit cannot race these assertions.
                session.legacyBakeMutex.withLock {
                    val w = WireWriter().uuid(sim.agent).uuid(UUID.randomUUID()).u32(1L).u8(2)
                        .uuid(shapeItemId).uuid(shapeAssetId).u8(WearableType.SHAPE.code and 0xFF)
                        .uuid(shirtItemId).uuid(shirtAssetId).u8(WearableType.SHIRT.code and 0xFF)
                    sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
                    val _ = session.wornWearables.awaitState(what = "worn shape and shirt") {
                        it[WearableType.SHIRT]?.firstOrNull()?.itemId == shirtItemId
                    }
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.wearablesSynced.awaitState(what = "wearables synced") { it }
                    val _ = session.isOutfitMutationBusy.awaitState(what = "outfit mutation idle") { !it }

                    val localParams = VisualParams.defaultParams().also {
                        it[shapeIdx] = 215.toByte()
                        it[shirtIdx] = 205.toByte()
                    }
                    val _ = session.scene.applyAvatarAppearance(
                        avatarId = sim.agent,
                        textureEntryBytes = ByteArray(0),
                        visualParams = localParams,
                        appearanceVersion = 1,
                        cofVersion = 2,
                        hoverHeight = Vec3.ZERO,
                    )

                    session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SHIRT))
                    val takeOffRes = session.takeOffWearableResult(WearableType.SHIRT)
                    assertTrue("Expected Success, got $takeOffRes", takeOffRes is OutfitActionResult.Success)
                    assertEquals(setOf(WearableType.SHAPE), session.dirtyAppearanceSlots.value)

                    val serverParams = VisualParams.defaultParams().also {
                        it[shapeIdx] = 48.toByte()
                        it[shirtIdx] = 73.toByte()
                    }
                    injectAvatarAppearance(sim, sim.agent, serverParams, appearanceVersion = 2, cofVersion = 3)
                    val _ = session.scene.awaitSceneValue(what = "AvatarAppearance v2 after take-off") { sc ->
                        sc.avatarAppearance(sim.agent)?.takeIf {
                            it.appearanceVersion == 2 &&
                                (it.visualParams[shapeIdx].toInt() and 0xFF) == 215 &&
                                (it.visualParams[shirtIdx].toInt() and 0xFF) == 73
                        }
                    }

                    val merged = session.scene.avatarAppearance(sim.agent)!!.visualParams
                    assertEquals(
                        "Dirty SHAPE slot must keep local preview byte after taking off SHIRT",
                        215,
                        merged[shapeIdx].toInt() and 0xFF,
                    )
                    assertEquals(
                        "Taken-off SHIRT slot must adopt incoming server byte instead of stale preview byte",
                        73,
                        merged[shirtIdx].toInt() and 0xFF,
                    )
                }
                // The queued legacy bake still runs afterwards: an unworn SHIRT is neutralized,
                // while the unrelated unsaved SHAPE remains protected. Verify both phases so the
                // isolation above cannot conceal a legacy reset or suppress a pending bake.
                val neutralShirt = VisualParams.defaultParams()[shirtIdx]
                val bakedPreview = session.scene.awaitSceneValue(what = "legacy bake resets unworn SHIRT") { sc ->
                    sc.avatarAppearance(sim.agent)?.takeIf {
                        it.appearanceVersion == 2 && it.persistedVisualParams[shirtIdx] == neutralShirt
                    }
                }
                assertEquals(neutralShirt.toInt() and 0xFF, bakedPreview.visualParams[shirtIdx].toInt() and 0xFF)
                assertEquals(215, bakedPreview.visualParams[shapeIdx].toInt() and 0xFF)
            } finally {
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }
}
