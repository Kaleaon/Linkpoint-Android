package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ShapeSaveResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID

class PersistedAppearanceParamsIsolationTest {

    private fun decodeAgentSetAppearanceVisualParams(body: ByteArray): ByteArray {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val _ = r.u32() // SerialNum
        val _ = r.vec3() // Size
        val wearableCount = r.u8()
        repeat(wearableCount) {
            val _ = r.uuid() // CacheID
            val _ = r.u8() // TextureIndex
        }
        val _ = r.bin2() // TextureEntry
        val vpCount = r.u8()
        return ByteArray(vpCount) { r.u8().toByte() }
    }

    private fun buildNonSsaLogin(
        sim: FakeSim,
        rootId: UUID,
        cofId: UUID,
        bodyPartsId: UUID,
        secureId: UUID,
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = secureId.toString(),
        circuitCode = 6161,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Legacy",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 2),
            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun launchLegacyResponders(
        sim: FakeSim,
        scope: CoroutineScope,
        secureId: UUID,
        onLinked: (InventoryItem) -> Unit = {},
        onUploaded: (UUID, ByteArray) -> Unit = { _, _ -> },
    ): List<Job> {
        var handledUploads = 0
        val uploadJob = scope.launch {
            var nextXferId = 9501L
            while (true) {
                val req = sim.awaitStateUntilCancelled { s ->
                    s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                }
                val idx = handledUploads++
                val r = WireReader(req.second)
                val txId = r.uuid()
                val assetType = r.u8()
                val _ = r.bool()
                val _ = r.bool()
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
                    val out = ByteArrayOutputStream()
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                    out.toByteArray()
                }
                onUploaded(expectedAsset, receivedBytes)
                val minUpdateCount = sim.packets.count { it.first == Msg.UpdateInventoryItem }
                sim.inject(Outgoing(Msg.AssetUploadComplete, WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray(), true))
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$idx") { s ->
                    s.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(minUpdateCount)
                }
                sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
            }
        }
        var handledCreates = 0
        val createJob = scope.launch {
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
        var handledCached = 0
        val cachedJob = scope.launch {
            while (true) {
                val pkt = sim.awaitStateUntilCancelled { s ->
                    s.packets.filter { it.first == Msg.AgentCachedTexture }.getOrNull(handledCached)
                }
                handledCached++
                val r = WireReader(pkt.second)
                val _ = r.uuid() // AgentID
                val _ = r.uuid() // SessionID
                val serial = r.s32()
                val count = r.u8()
                val hashes = List(count) {
                    val id = r.uuid()
                    val idx = r.u8()
                    idx to id
                }
                val w = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .s32(serial)
                    .u8(hashes.size)
                for ((idx, _) in hashes) {
                    w.uuid(UUID.randomUUID()).u8(idx).str1("")
                }
                sim.inject(Outgoing(Msg.AgentCachedTextureResponse, w.toByteArray(), true))
            }
        }
        var handledLinks = 0
        val linkJob = scope.launch {
            while (true) {
                val pkt = sim.awaitStateUntilCancelled { s ->
                    s.packets.filter { it.first == Msg.LinkInventoryItem }.getOrNull(handledLinks)
                }
                handledLinks++
                val r = WireReader(pkt.second)
                val _ = r.uuid() // AgentID
                val _ = r.uuid() // SessionID
                val callbackId = r.u32()
                val folderId = r.uuid()
                val transactionId = r.uuid()
                val oldItemId = r.uuid()
                val assetType = r.u8()
                val invType = r.u8()
                val name = r.str1()
                val description = r.str1()
                val linkItem = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = folderId,
                    name = name,
                    assetType = assetType,
                    invType = invType,
                    description = description,
                    assetId = oldItemId,
                    flags = 0,
                    creatorId = sim.agent,
                    ownerId = sim.agent,
                    baseMask = InventoryItem.PERM_ALL,
                    ownerMask = InventoryItem.PERM_ALL,
                    nextOwnerMask = InventoryItem.PERM_ALL,
                )
                onLinked(linkItem)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = transactionId,
                        callbackId = callbackId,
                        item = linkItem,
                    ),
                )
            }
        }
        return listOf(uploadJob, createJob, cachedJob, linkJob)
    }

    @Test
    fun nonAuthoritativePreviewPreservesPersistedVisualParamsInSceneStore() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val persisted = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 100.toByte()
        }
        val preview = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 225.toByte()
        }

        assertTrue(
            store.applyAvatarAppearance(
                avatarId = avatarId,
                textureEntryBytes = ByteArray(0),
                visualParams = persisted,
                appearanceVersion = 1,
                cofVersion = 2,
                hoverHeight = Vec3.ZERO,
                authoritative = true,
            ),
        )
        val afterAuth = store.avatarAppearance(avatarId)!!
        assertEquals(100, afterAuth.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(100, afterAuth.persistedVisualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)

        assertTrue(
            store.applyAvatarAppearance(
                avatarId = avatarId,
                textureEntryBytes = ByteArray(0),
                visualParams = preview,
                appearanceVersion = 1,
                cofVersion = 2,
                hoverHeight = Vec3.ZERO,
                authoritative = false,
            ),
        )
        val afterPreview = store.avatarAppearance(avatarId)!!
        assertEquals(225, afterPreview.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(
            "Non-authoritative preview must preserve last authoritative persistedVisualParams",
            100,
            afterPreview.persistedVisualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF,
        )

        val stateA = AvatarAppearanceState(avatarId = avatarId, visualParams = preview, persistedVisualParams = persisted)
        val stateB = AvatarAppearanceState(avatarId = avatarId, visualParams = preview, persistedVisualParams = preview)
        assertNotEquals(stateA, stateB)

        val nextPersisted = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 140.toByte()
        }
        store.commitPersistedVisualParams(
            avatarId = avatarId,
            persistedVisualParams = nextPersisted,
            previewVisualParams = preview,
        )
        val afterCommit = store.avatarAppearance(avatarId)!!
        assertEquals(140, afterCommit.persistedVisualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(225, afterCommit.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
    }

    @Test
    fun nonSsaSkinSaveAndCopyTransmitOnlyPersistedBaselinePlusSkinEditsWhileKeepingDirtyShapePreview(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()

        val skinSlider = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val skinIdx = skinSlider.paramIndex
        val shapeIdx = VisualParams.IDX_HEIGHT

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
            .withSliderNormalized(skinSlider, 60f / 255f)
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$shapeAssetId") -> HttpResponse(200, baseShape.serializeBytes())

                url.contains("bodypart_id=$skinAssetId") -> HttpResponse(200, baseSkin.serializeBytes())

                else -> {
                    val matched = uploadedAssets.entries.firstOrNull { url.contains(it.key.toString()) }
                    if (matched != null) HttpResponse(200, matched.value) else HttpResponse(404, ByteArray(0))
                }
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
                            "ViewerAsset" to "https://sim.test/asset",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to cofId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to emptyList<Any>(),
                                ),
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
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
                                            "name" to "My Skin",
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
                            ),
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = createTestViewerSession(fakeHttp, scope, udpLinkReplyTimeoutMs = 2_000L)
            val responders = launchLegacyResponders(sim, scope, secureId) { id, bytes ->
                uploadedAssets[id] = bytes
            }
            try {
                session.connect(buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val wearablesPacket = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(2)
                    .uuid(shapeItemId).uuid(shapeAssetId).u8(WearableType.SHAPE.code)
                    .uuid(skinItemId).uuid(skinAssetId).u8(WearableType.SKIN.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "initial wearables") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == shapeItemId } == true &&
                        it[WearableType.SKIN]?.any { w -> w.itemId == skinItemId } == true
                }
                val _ = sim.awaitState(what = "initial login AgentSetAppearance") { s ->
                    s.packets.firstOrNull { it.first == Msg.AgentSetAppearance }
                }
                session.fetchInventoryFolder(bodyPartsId)

                // Authoritative baseline from simulator: SHAPE height = 100, SKIN = 60.
                val persistedBaseline = VisualParams.defaultParams().also {
                    it[shapeIdx] = 100.toByte()
                    it[skinIdx] = 60.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persistedBaseline,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                // Local unsaved draft edits on BOTH SHAPE (height=220) and SKIN (195).
                val combinedDraftPreview = persistedBaseline.copyOf().also {
                    it[shapeIdx] = 220.toByte()
                    it[skinIdx] = 195.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = combinedDraftPreview,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = false,
                )
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))

                val beforeInPlaceCount = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val editedSkin = baseSkin.withSliderNormalized(skinSlider, 195f / 255f)
                val _ = session.saveWearableInPlace(
                    wearableType = WearableType.SKIN,
                    wearable = editedSkin,
                    visualParams = combinedDraftPreview,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val inPlacePkt = sim.awaitState(what = "in-place AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeInPlaceCount }?.last()
                }
                val inPlaceSent = decodeAgentSetAppearanceVisualParams(inPlacePkt.second)
                assertEquals("Transmitted SKIN byte must reflect saved SKIN edit", 195, inPlaceSent[skinIdx].toInt() and 0xFF)
                assertEquals(
                    "Transmitted SHAPE height must stay at persisted baseline (100), not dirty preview (220)",
                    100,
                    inPlaceSent[shapeIdx].toInt() and 0xFF,
                )
                val stateAfterInPlace = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(100, stateAfterInPlace.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                assertEquals(195, stateAfterInPlace.persistedVisualParams[skinIdx].toInt() and 0xFF)
                assertEquals(
                    "Local 3D preview must still render unsaved dirty SHAPE height",
                    220,
                    stateAfterInPlace.visualParams[shapeIdx].toInt() and 0xFF,
                )
                assertEquals(setOf(WearableType.SHAPE), session.dirtyAppearanceSlots.value)

                // Now edit SKIN again (211) and Save As Copy while SHAPE (220) is still dirty.
                val combinedDraftPreview2 = stateAfterInPlace.visualParams.copyOf().also {
                    it[skinIdx] = 211.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = combinedDraftPreview2,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = false,
                )
                session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE, WearableType.SKIN))

                val beforeCopyCount = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val editedSkinCopy = baseSkin.withSliderNormalized(skinSlider, 211f / 255f)
                val _ = session.saveWearableAsCopy(
                    wearableType = WearableType.SKIN,
                    wearable = editedSkinCopy,
                    newName = "My Skin (Copy)",
                    visualParams = combinedDraftPreview2,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val copyPkt = sim.awaitState(what = "copy AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeCopyCount }?.last()
                }
                val copySent = decodeAgentSetAppearanceVisualParams(copyPkt.second)
                assertEquals("Transmitted SKIN byte must reflect copied SKIN edit", 211, copySent[skinIdx].toInt() and 0xFF)
                assertEquals(
                    "Transmitted SHAPE height on Save As Copy must stay at persisted baseline (100)",
                    100,
                    copySent[shapeIdx].toInt() and 0xFF,
                )
                val stateAfterCopy = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(100, stateAfterCopy.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                assertEquals(211, stateAfterCopy.persistedVisualParams[skinIdx].toInt() and 0xFF)
                assertEquals(220, stateAfterCopy.visualParams[shapeIdx].toInt() and 0xFF)
                assertEquals(setOf(WearableType.SHAPE), session.dirtyAppearanceSlots.value)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun legacyRebakeAndHoverFallbackTransmitPersistedParamsNotPreviewDraft(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()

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
                "https://sim.test/seed" -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = createTestViewerSession(fakeHttp, scope)
            val responders = launchLegacyResponders(sim, scope, secureId)
            try {
                session.connect(buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                val skinIdx = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }.paramIndex
                val shapeIdx = VisualParams.IDX_HEIGHT

                val persisted = VisualParams.defaultParams().also {
                    it[shapeIdx] = 105.toByte()
                    it[skinIdx] = 65.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persisted,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                // Apply unsaved preview draft edits.
                val previewDraft = persisted.copyOf().also {
                    it[shapeIdx] = 235.toByte()
                    it[skinIdx] = 205.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = previewDraft,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                    authoritative = false,
                )

                // 1. Hover-height fallback (no AgentPreferences cap -> sendAgentSetAppearance()).
                val beforeHover = sim.packets.count { it.first == Msg.AgentSetAppearance }
                session.setLocalHoverHeight(0.25f, syncToGrid = true)
                val hoverPkt = sim.awaitState(timeoutMs = 4_000, what = "hover AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.getOrNull(beforeHover)
                }
                val hoverSent = decodeAgentSetAppearanceVisualParams(hoverPkt.second)
                assertEquals("Hover fallback must transmit persisted SHAPE height", 105, hoverSent[shapeIdx].toInt() and 0xFF)
                assertEquals("Hover fallback must transmit persisted SKIN byte", 65, hoverSent[skinIdx].toInt() and 0xFF)

                // 2. Manual legacy rebake (performLegacyBake(visualParamsOverride = null)).
                val beforeRebake = sim.packets.count { it.first == Msg.AgentSetAppearance }
                session.rebakeAvatarTextures()
                val rebakePkt = sim.awaitState(timeoutMs = 4_000, what = "rebake AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.getOrNull(beforeRebake)
                }
                val rebakeSent = decodeAgentSetAppearanceVisualParams(rebakePkt.second)
                assertEquals("Legacy rebake must transmit persisted SHAPE height", 105, rebakeSent[shapeIdx].toInt() and 0xFF)
                assertEquals("Legacy rebake must transmit persisted SKIN byte", 65, rebakeSent[skinIdx].toInt() and 0xFF)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun saveAndSyncShapeAndSaveWornShapeAsUpdatePersistedBaselineWithoutLeakingDirtySkinEdits(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()

        val skinSlider = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val skinIdx = skinSlider.paramIndex
        val shapeIdx = VisualParams.IDX_HEIGHT

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$shapeAssetId") -> HttpResponse(200, baseShape.serializeBytes())

                else -> {
                    val matched = uploadedAssets.entries.firstOrNull { url.contains(it.key.toString()) }
                    if (matched != null) HttpResponse(200, matched.value) else HttpResponse(404, ByteArray(0))
                }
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
                            "ViewerAsset" to "https://sim.test/asset",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to cofId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to emptyList<Any>(),
                                ),
                                mapOf(
                                    "folder_id" to bodyPartsId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to shapeItemId,
                                            "parent_id" to bodyPartsId,
                                            "name" to "My Shape",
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
                            ),
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = createTestViewerSession(fakeHttp, scope, udpLinkReplyTimeoutMs = 2_000L)
            val responders = launchLegacyResponders(sim, scope, secureId) { id, bytes ->
                uploadedAssets[id] = bytes
            }
            try {
                session.connect(buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val wearablesPacket = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(1)
                    .uuid(shapeItemId).uuid(shapeAssetId).u8(WearableType.SHAPE.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "initial shape") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == shapeItemId } == true
                }
                val _ = sim.awaitState(what = "initial login AgentSetAppearance") { s ->
                    s.packets.firstOrNull { it.first == Msg.AgentSetAppearance }
                }
                session.fetchInventoryFolder(bodyPartsId)

                val persistedBaseline = VisualParams.defaultParams().also {
                    it[shapeIdx] = 100.toByte()
                    it[skinIdx] = 60.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persistedBaseline,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                // Both SHAPE (height=205) and SKIN (220) have unsaved local edits.
                val combinedPreview = persistedBaseline.copyOf().also {
                    it[shapeIdx] = 205.toByte()
                    it[skinIdx] = 220.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = combinedPreview,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = false,
                )

                // 1. saveAndSyncShape(saveAsNew = false) must transmit SHAPE height=205 and persisted SKIN=60 (not dirty 220).
                val beforeSaveShape = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val inPlaceOk = session.saveAndSyncShape(combinedPreview, saveAsNew = false)
                assertTrue("saveAndSyncShape must succeed", inPlaceOk)
                val inPlacePkt = sim.awaitState(what = "saveAndSyncShape AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeSaveShape }?.last()
                }
                val inPlaceSent = decodeAgentSetAppearanceVisualParams(inPlacePkt.second)
                assertEquals(205, inPlaceSent[shapeIdx].toInt() and 0xFF)
                assertEquals("saveAndSyncShape must not leak dirty SKIN byte", 60, inPlaceSent[skinIdx].toInt() and 0xFF)
                val afterSaveShape = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(205, afterSaveShape.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                assertEquals(60, afterSaveShape.persistedVisualParams[skinIdx].toInt() and 0xFF)
                assertEquals("Local preview must retain dirty SKIN byte", 220, afterSaveShape.visualParams[skinIdx].toInt() and 0xFF)

                // 2. saveWornShapeAs must transmit SHAPE height=175 and persisted SKIN=60 (not dirty 220).
                val combinedPreview2 = afterSaveShape.visualParams.copyOf().also {
                    it[shapeIdx] = 175.toByte()
                }
                val beforeSaveShapeAs = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val copyRes = session.saveWornShapeAs("Custom Shape Copy", combinedPreview2)
                assertTrue("saveWornShapeAs must succeed: $copyRes", copyRes is ShapeSaveResult.Success)
                val copyPkt = sim.awaitState(what = "saveWornShapeAs AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeSaveShapeAs }?.last()
                }
                val copySent = decodeAgentSetAppearanceVisualParams(copyPkt.second)
                assertEquals(175, copySent[shapeIdx].toInt() and 0xFF)
                assertEquals("saveWornShapeAs must not leak dirty SKIN byte", 60, copySent[skinIdx].toInt() and 0xFF)
                val afterSaveShapeAs = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(175, afterSaveShapeAs.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                assertEquals(60, afterSaveShapeAs.persistedVisualParams[skinIdx].toInt() and 0xFF)
                assertEquals(220, afterSaveShapeAs.visualParams[skinIdx].toInt() and 0xFF)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun legacyBakeUpdatesCleanSlotPreviewWhilePreservingDirtySlotDraft(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val initialShapeItemId = UUID.randomUUID()
        val initialShapeAssetId = UUID.randomUUID()
        val updatedShapeItemId = UUID.randomUUID()
        val updatedShapeAssetId = UUID.randomUUID()

        val skinIdx = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }.paramIndex
        val shapeIdx = VisualParams.IDX_HEIGHT

        val initialShape = LLWearable.createDefault(
            wearableType = WearableType.SHAPE,
            name = "Initial Shape",
            seedVisualParams = VisualParams.defaultParams().also { it[shapeIdx] = 100.toByte() },
        )
        val updatedShape = LLWearable.createDefault(
            wearableType = WearableType.SHAPE,
            name = "Tall Shape",
            seedVisualParams = VisualParams.defaultParams().also { it[shapeIdx] = 190.toByte() },
        )

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$initialShapeAssetId") -> HttpResponse(200, initialShape.serializeBytes())
                url.contains("bodypart_id=$updatedShapeAssetId") -> HttpResponse(200, updatedShape.serializeBytes())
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
                    Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(fakeHttp, scope)
            val responders = launchLegacyResponders(sim, scope, secureId)
            try {
                session.connect(buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                val initialWearables = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(1)
                    .uuid(initialShapeItemId).uuid(initialShapeAssetId).u8(WearableType.SHAPE.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, initialWearables.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "initial shape") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == initialShapeItemId } == true
                }
                val _ = sim.awaitState(what = "initial AgentSetAppearance") { s ->
                    s.packets.firstOrNull { it.first == Msg.AgentSetAppearance }
                }

                val persistedBaseline = VisualParams.defaultParams().also {
                    it[shapeIdx] = 100.toByte()
                    it[skinIdx] = 60.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persistedBaseline,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                val localPreview = persistedBaseline.copyOf().also {
                    it[shapeIdx] = 140.toByte()
                    it[skinIdx] = 220.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = localPreview,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                    authoritative = false,
                )
                session.setDirtyAppearanceSlots(setOf(WearableType.SKIN))

                val updatedWearables = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(2L)
                    .u8(1)
                    .uuid(updatedShapeItemId).uuid(updatedShapeAssetId).u8(WearableType.SHAPE.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, updatedWearables.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "updated shape") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == updatedShapeItemId } == true
                }

                val beforeBake = sim.packets.count { it.first == Msg.AgentSetAppearance }
                session.rebakeAvatarTextures()
                val bakePkt = sim.awaitState(timeoutMs = 4_000, what = "legacy bake AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.getOrNull(beforeBake)
                }

                val sent = decodeAgentSetAppearanceVisualParams(bakePkt.second)
                assertEquals("Wire AgentSetAppearance must transmit updated clean SHAPE height", 190, sent[shapeIdx].toInt() and 0xFF)
                assertEquals("Wire AgentSetAppearance must not leak dirty SKIN draft", 60, sent[skinIdx].toInt() and 0xFF)

                val afterBake = session.scene.avatarAppearance(sim.agent)!!
                assertEquals("Persisted SHAPE height must update", 190, afterBake.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                assertEquals("Persisted SKIN byte must remain unchanged", 60, afterBake.persistedVisualParams[skinIdx].toInt() and 0xFF)
                assertEquals("Preview must update clean SHAPE slot", 190, afterBake.visualParams[shapeIdx].toInt() and 0xFF)
                assertEquals("Preview must preserve dirty SKIN draft", 220, afterBake.visualParams[skinIdx].toInt() and 0xFF)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun legacyBakePreservesFullPreviewWhenAllSlotsLegacyDirty(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val initialShapeItemId = UUID.randomUUID()
        val initialShapeAssetId = UUID.randomUUID()
        val updatedShapeItemId = UUID.randomUUID()
        val updatedShapeAssetId = UUID.randomUUID()

        val skinIdx = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }.paramIndex
        val shapeIdx = VisualParams.IDX_HEIGHT

        val initialShape = LLWearable.createDefault(
            wearableType = WearableType.SHAPE,
            name = "Initial Shape",
            seedVisualParams = VisualParams.defaultParams().also { it[shapeIdx] = 100.toByte() },
        )
        val updatedShape = LLWearable.createDefault(
            wearableType = WearableType.SHAPE,
            name = "Tall Shape",
            seedVisualParams = VisualParams.defaultParams().also { it[shapeIdx] = 190.toByte() },
        )

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$initialShapeAssetId") -> HttpResponse(200, initialShape.serializeBytes())
                url.contains("bodypart_id=$updatedShapeAssetId") -> HttpResponse(200, updatedShape.serializeBytes())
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
                    Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(fakeHttp, scope)
            val responders = launchLegacyResponders(sim, scope, secureId)
            try {
                session.connect(buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                val initialWearables = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(1)
                    .uuid(initialShapeItemId).uuid(initialShapeAssetId).u8(WearableType.SHAPE.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, initialWearables.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "initial shape") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == initialShapeItemId } == true
                }
                val _ = sim.awaitState(what = "initial AgentSetAppearance") { s ->
                    s.packets.firstOrNull { it.first == Msg.AgentSetAppearance }
                }

                val persistedBaseline = VisualParams.defaultParams().also {
                    it[shapeIdx] = 100.toByte()
                    it[skinIdx] = 60.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persistedBaseline,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                val localPreview = persistedBaseline.copyOf().also {
                    it[shapeIdx] = 140.toByte()
                    it[skinIdx] = 220.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = localPreview,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                    authoritative = false,
                )
                session.setAppearanceEditingDirty(true)

                val updatedWearables = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(2L)
                    .u8(1)
                    .uuid(updatedShapeItemId).uuid(updatedShapeAssetId).u8(WearableType.SHAPE.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, updatedWearables.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "updated shape") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == updatedShapeItemId } == true
                }

                val beforeBake = sim.packets.count { it.first == Msg.AgentSetAppearance }
                session.rebakeAvatarTextures()
                val bakePkt = sim.awaitState(timeoutMs = 4_000, what = "allSlotsLegacy bake AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.getOrNull(beforeBake)
                }

                val sent = decodeAgentSetAppearanceVisualParams(bakePkt.second)
                assertEquals("Wire AgentSetAppearance must transmit updated SHAPE height", 190, sent[shapeIdx].toInt() and 0xFF)
                assertEquals("Wire AgentSetAppearance must transmit persisted SKIN byte", 60, sent[skinIdx].toInt() and 0xFF)

                val afterBake = session.scene.avatarAppearance(sim.agent)!!
                assertEquals("Persisted SHAPE height must update", 190, afterBake.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                assertEquals("Persisted SKIN byte must remain unchanged", 60, afterBake.persistedVisualParams[skinIdx].toInt() and 0xFF)
                assertEquals("Full preview SHAPE must remain preserved under allSlotsLegacy", 140, afterBake.visualParams[shapeIdx].toInt() and 0xFF)
                assertEquals("Full preview SKIN must remain preserved under allSlotsLegacy", 220, afterBake.visualParams[skinIdx].toInt() and 0xFF)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun nonSsaInnerStackedShirtSavesPreserveOuterVisualParamsWhileOutermostAppliesDirectly(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val innerShirtItemId = UUID.randomUUID()
        val innerShirtAssetId = UUID.randomUUID()
        val outerShirtItemId = UUID.randomUUID()
        val outerShirtAssetId = UUID.randomUUID()

        val shirtSlider = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }
        val shirtIdx = shirtSlider.paramIndex

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val baseInnerShirt = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt")
            .withSliderNormalized(shirtSlider, 50f / 255f)
        val baseOuterShirt = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
            .withSliderNormalized(shirtSlider, 210f / 255f)
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$shapeAssetId") -> HttpResponse(200, baseShape.serializeBytes())

                url.contains("clothing_id=$innerShirtAssetId") -> HttpResponse(200, baseInnerShirt.serializeBytes())

                url.contains("clothing_id=$outerShirtAssetId") -> HttpResponse(200, baseOuterShirt.serializeBytes())

                else -> {
                    val matched = uploadedAssets.entries.firstOrNull { url.contains(it.key.toString()) }
                    if (matched != null) HttpResponse(200, matched.value) else HttpResponse(404, ByteArray(0))
                }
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
                            "ViewerAsset" to "https://sim.test/asset",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to cofId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to emptyList<Any>(),
                                ),
                                mapOf(
                                    "folder_id" to clothingId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to innerShirtItemId,
                                            "parent_id" to clothingId,
                                            "name" to "Inner Shirt",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "asset_id" to innerShirtAssetId,
                                            "flags" to WearableType.SHIRT.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to outerShirtItemId,
                                            "parent_id" to clothingId,
                                            "name" to "Outer Shirt",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "asset_id" to outerShirtAssetId,
                                            "flags" to WearableType.SHIRT.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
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
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(fakeHttp, scope, udpLinkReplyTimeoutMs = 2_000L)
            val responders = launchLegacyResponders(sim, scope, secureId) { id, bytes ->
                uploadedAssets[id] = bytes
            }
            try {
                val baseLogin = buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId)
                session.connect(
                    baseLogin.copy(
                        inventorySkeleton = baseLogin.inventorySkeleton +
                            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                    ),
                )
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                val wearablesPacket = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(3)
                    .uuid(shapeItemId).uuid(shapeAssetId).u8(WearableType.SHAPE.code)
                    .uuid(innerShirtItemId).uuid(innerShirtAssetId).u8(WearableType.SHIRT.code)
                    .uuid(outerShirtItemId).uuid(outerShirtAssetId).u8(WearableType.SHIRT.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "initial stacked shirts") {
                    it[WearableType.SHIRT]?.map { w -> w.itemId } == listOf(innerShirtItemId, outerShirtItemId)
                }
                val _ = sim.awaitState(what = "initial login AgentSetAppearance") { s ->
                    s.packets.firstOrNull { it.first == Msg.AgentSetAppearance }
                }
                session.fetchInventoryFolder(clothingId)

                val persistedBaseline = VisualParams.defaultParams().also {
                    it[shirtIdx] = 210.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persistedBaseline,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                // 1. In-place save on inner stacked shirt must preserve outer shirt's visual params (210).
                val beforeInnerInPlace = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val editedInnerShirt = baseInnerShirt.withSliderNormalized(shirtSlider, 95f / 255f)
                val _ = session.saveWearableInPlace(
                    wearableType = WearableType.SHIRT,
                    wearable = editedInnerShirt,
                    itemId = innerShirtItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val innerInPlacePkt = sim.awaitState(what = "inner in-place AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeInnerInPlace }?.last()
                }
                val innerInPlaceSent = decodeAgentSetAppearanceVisualParams(innerInPlacePkt.second)
                assertEquals(
                    "Outbound AgentSetAppearance must preserve outer stacked shirt visual param on inner in-place save",
                    210,
                    innerInPlaceSent[shirtIdx].toInt() and 0xFF,
                )
                val stateAfterInnerInPlace = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(210, stateAfterInnerInPlace.persistedVisualParams[shirtIdx].toInt() and 0xFF)
                assertEquals(210, stateAfterInnerInPlace.visualParams[shirtIdx].toInt() and 0xFF)

                // 2. Save As Copy on inner stacked shirt must also preserve outer shirt's visual params (210).
                val beforeInnerCopy = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val editedInnerCopy = baseInnerShirt.withSliderNormalized(shirtSlider, 125f / 255f)
                val copiedInner = session.saveWearableAsCopy(
                    wearableType = WearableType.SHIRT,
                    wearable = editedInnerCopy,
                    newName = "Inner Shirt (Copy)",
                    itemId = innerShirtItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                assertEquals(
                    "Copied inner shirt must stay beneath outer shirt in stack order",
                    listOf(copiedInner.itemId, outerShirtItemId),
                    session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId },
                )
                val innerCopyPkt = sim.awaitState(what = "inner copy AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeInnerCopy }?.last()
                }
                val innerCopySent = decodeAgentSetAppearanceVisualParams(innerCopyPkt.second)
                assertEquals(
                    "Outbound AgentSetAppearance must preserve outer stacked shirt visual param on inner Save As Copy",
                    210,
                    innerCopySent[shirtIdx].toInt() and 0xFF,
                )
                val stateAfterInnerCopy = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(210, stateAfterInnerCopy.persistedVisualParams[shirtIdx].toInt() and 0xFF)
                assertEquals(210, stateAfterInnerCopy.visualParams[shirtIdx].toInt() and 0xFF)

                // 3. In-place save on outermost stacked shirt must still apply directly (180).
                val beforeOuterInPlace = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val editedOuterShirt = baseOuterShirt.withSliderNormalized(shirtSlider, 180f / 255f)
                val _ = session.saveWearableInPlace(
                    wearableType = WearableType.SHIRT,
                    wearable = editedOuterShirt,
                    itemId = outerShirtItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val outerInPlacePkt = sim.awaitState(what = "outer in-place AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeOuterInPlace }?.last()
                }
                val outerInPlaceSent = decodeAgentSetAppearanceVisualParams(outerInPlacePkt.second)
                assertEquals(180, outerInPlaceSent[shirtIdx].toInt() and 0xFF)
                val stateAfterOuterInPlace = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(180, stateAfterOuterInPlace.persistedVisualParams[shirtIdx].toInt() and 0xFF)
                assertEquals(180, stateAfterOuterInPlace.visualParams[shirtIdx].toInt() and 0xFF)

                // 4. Save As Copy on outermost stacked shirt must still apply directly (165).
                val beforeOuterCopy = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val editedOuterCopy = baseOuterShirt.withSliderNormalized(shirtSlider, 165f / 255f)
                val _ = session.saveWearableAsCopy(
                    wearableType = WearableType.SHIRT,
                    wearable = editedOuterCopy,
                    newName = "Outer Shirt (Copy)",
                    itemId = outerShirtItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val outerCopyPkt = sim.awaitState(what = "outer copy AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeOuterCopy }?.last()
                }
                val outerCopySent = decodeAgentSetAppearanceVisualParams(outerCopyPkt.second)
                assertEquals(165, outerCopySent[shirtIdx].toInt() and 0xFF)
                val stateAfterOuterCopy = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(165, stateAfterOuterCopy.persistedVisualParams[shirtIdx].toInt() and 0xFF)
                assertEquals(165, stateAfterOuterCopy.visualParams[shirtIdx].toInt() and 0xFF)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun nonSsaInnerStackedShirtSavePreservesOuterParamsWhenOuterFetchFailsDuringLegacyBake(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val innerShirtItemId = UUID.randomUUID()
        val innerShirtAssetId = UUID.randomUUID()
        val outerShirtItemId = UUID.randomUUID()
        val outerShirtAssetId = UUID.randomUUID()

        val shirtSlider = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }
        val shirtIdx = shirtSlider.paramIndex

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val baseInnerShirt = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt")
            .withSliderNormalized(shirtSlider, 50f / 255f)
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()

        // Outer shirt asset fetch intentionally returns 404 to verify fallback preserves persistedBase.
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("bodypart_id=$shapeAssetId") -> HttpResponse(200, baseShape.serializeBytes())

                url.contains("clothing_id=$innerShirtAssetId") -> HttpResponse(200, baseInnerShirt.serializeBytes())

                url.contains("clothing_id=$outerShirtAssetId") -> HttpResponse(404, ByteArray(0))

                else -> {
                    val matched = uploadedAssets.entries.firstOrNull { url.contains(it.key.toString()) }
                    if (matched != null) HttpResponse(200, matched.value) else HttpResponse(404, ByteArray(0))
                }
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
                            "ViewerAsset" to "https://sim.test/asset",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to cofId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to emptyList<Any>(),
                                ),
                                mapOf(
                                    "folder_id" to clothingId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to innerShirtItemId,
                                            "parent_id" to clothingId,
                                            "name" to "Inner Shirt",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "asset_id" to innerShirtAssetId,
                                            "flags" to WearableType.SHIRT.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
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
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(fakeHttp, scope, udpLinkReplyTimeoutMs = 2_000L)
            val responders = launchLegacyResponders(sim, scope, secureId) { id, bytes ->
                uploadedAssets[id] = bytes
            }
            try {
                val baseLogin = buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId)
                session.connect(
                    baseLogin.copy(
                        inventorySkeleton = baseLogin.inventorySkeleton +
                            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                    ),
                )
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                val wearablesPacket = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(3)
                    .uuid(shapeItemId).uuid(shapeAssetId).u8(WearableType.SHAPE.code)
                    .uuid(innerShirtItemId).uuid(innerShirtAssetId).u8(WearableType.SHIRT.code)
                    .uuid(outerShirtItemId).uuid(outerShirtAssetId).u8(WearableType.SHIRT.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "initial stacked shirts") {
                    it[WearableType.SHIRT]?.map { w -> w.itemId } == listOf(innerShirtItemId, outerShirtItemId)
                }
                val _ = sim.awaitState(what = "initial login AgentSetAppearance") { s ->
                    s.packets.firstOrNull { it.first == Msg.AgentSetAppearance }
                }
                session.fetchInventoryFolder(clothingId)

                val persistedBaseline = VisualParams.defaultParams().also {
                    it[shirtIdx] = 210.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persistedBaseline,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                val beforeSave = sim.packets.count { it.first == Msg.AgentSetAppearance }
                val editedInnerShirt = baseInnerShirt.withSliderNormalized(shirtSlider, 85f / 255f)
                val _ = session.saveWearableInPlace(
                    wearableType = WearableType.SHIRT,
                    wearable = editedInnerShirt,
                    itemId = innerShirtItemId,
                )
                assertTrue(
                    "Expected Succeeded or Failed(persisted=true) when outer fetch fails, got ${session.appearanceSyncState.value}",
                    session.appearanceSyncState.value is AppearanceSyncState.Succeeded ||
                        (session.appearanceSyncState.value as? AppearanceSyncState.Failed)?.persisted == true,
                )
                val savePkt = sim.awaitState(what = "fallback AgentSetAppearance") { s ->
                    s.packets.filter { it.first == Msg.AgentSetAppearance }.takeIf { it.size > beforeSave }?.last()
                }
                val sent = decodeAgentSetAppearanceVisualParams(savePkt.second)
                assertEquals(
                    "Fallback must keep persisted outer shirt visual param when outer asset fetch fails",
                    210,
                    sent[shirtIdx].toInt() and 0xFF,
                )
                val stateAfterSave = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(210, stateAfterSave.persistedVisualParams[shirtIdx].toInt() and 0xFF)
                assertEquals(210, stateAfterSave.visualParams[shirtIdx].toInt() and 0xFF)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun ssaInnerStackedPantsSavesPreserveOuterVisualParamsInSceneStoreWhileOutermostAppliesDirectly(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val innerPantsItemId = UUID.randomUUID()
        val innerPantsAssetId = UUID.randomUUID()
        val outerPantsItemId = UUID.randomUUID()
        val outerPantsAssetId = UUID.randomUUID()

        val pantsSlider = VisualParams.slidersFor(WearableType.PANTS).first { it.paramIndex >= 0 }
        val pantsIdx = pantsSlider.paramIndex

        val baseInnerPants = LLWearable.createDefault(WearableType.PANTS, "Inner Pants")
            .withSliderNormalized(pantsSlider, 45f / 255f)
        val baseOuterPants = LLWearable.createDefault(WearableType.PANTS, "Outer Pants")
            .withSliderNormalized(pantsSlider, 215f / 255f)
        val uploadedAssets = java.util.concurrent.ConcurrentHashMap<UUID, ByteArray>()
        val cofLinks = java.util.concurrent.CopyOnWriteArrayList<Map<String, Any>>(
            listOf(
                mapOf(
                    "item_id" to UUID.randomUUID(),
                    "parent_id" to cofId,
                    "name" to "Inner Pants",
                    "description" to "@500",
                    "type" to 24,
                    "inv_type" to 18,
                    "asset_id" to innerPantsItemId,
                    "flags" to 0,
                ),
                mapOf(
                    "item_id" to UUID.randomUUID(),
                    "parent_id" to cofId,
                    "name" to "Outer Pants",
                    "description" to "@501",
                    "type" to 24,
                    "inv_type" to 18,
                    "asset_id" to outerPantsItemId,
                    "flags" to 0,
                ),
            ),
        )

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when {
                url.contains("clothing_id=$innerPantsAssetId") -> HttpResponse(200, baseInnerPants.serializeBytes())

                url.contains("clothing_id=$outerPantsAssetId") -> HttpResponse(200, baseOuterPants.serializeBytes())

                else -> {
                    val matched = uploadedAssets.entries.firstOrNull { url.contains(it.key.toString()) }
                    if (matched != null) HttpResponse(200, matched.value) else HttpResponse(404, ByteArray(0))
                }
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
                            "ViewerAsset" to "https://sim.test/asset",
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
                                    "folder_id" to cofId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to cofLinks.toList(),
                                ),
                                mapOf(
                                    "folder_id" to clothingId,
                                    "version" to 2,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to innerPantsItemId,
                                            "parent_id" to clothingId,
                                            "name" to "Inner Pants",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "asset_id" to innerPantsAssetId,
                                            "flags" to WearableType.PANTS.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to outerPantsItemId,
                                            "parent_id" to clothingId,
                                            "name" to "Outer Pants",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "asset_id" to outerPantsAssetId,
                                            "flags" to WearableType.PANTS.code,
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                                "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/ssa-bake" -> HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                fakeHttp,
                scope,
                appearanceBakeDebounceMs = 10L,
                udpLinkReplyTimeoutMs = 2_000L,
            )
            val responders = launchLegacyResponders(
                sim = sim,
                scope = scope,
                secureId = secureId,
                onUploaded = { id, bytes -> uploadedAssets[id] = bytes },
                onLinked = { link ->
                    if (link.parentId == cofId) {
                        val _ = cofLinks.add(
                            mapOf(
                                "item_id" to link.id,
                                "parent_id" to link.parentId,
                                "name" to link.name,
                                "description" to link.description,
                                "type" to link.assetType,
                                "inv_type" to link.invType,
                                "asset_id" to (link.assetId ?: Messages.NULL_UUID),
                                "flags" to link.flags,
                            ),
                        )
                    }
                },
            )
            try {
                val baseLogin = buildNonSsaLogin(sim, rootId, cofId, bodyPartsId, secureId)
                session.connect(
                    baseLogin.copy(
                        inventorySkeleton = baseLogin.inventorySkeleton +
                            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                    ),
                )
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.capabilities.awaitState(what = "UpdateAvatarAppearance capability") {
                    it["UpdateAvatarAppearance"] != null
                }

                val wearablesPacket = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(3)
                    .uuid(shapeItemId).uuid(shapeAssetId).u8(WearableType.SHAPE.code)
                    .uuid(innerPantsItemId).uuid(innerPantsAssetId).u8(WearableType.PANTS.code)
                    .uuid(outerPantsItemId).uuid(outerPantsAssetId).u8(WearableType.PANTS.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket.toByteArray(), true))
                val _ = session.wornWearables.awaitState(what = "initial stacked pants") {
                    it[WearableType.PANTS]?.map { w -> w.itemId } == listOf(innerPantsItemId, outerPantsItemId)
                }
                session.fetchInventoryFolder(clothingId)

                val persistedBaseline = VisualParams.defaultParams().also {
                    it[pantsIdx] = 215.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = persistedBaseline,
                    appearanceVersion = 1,
                    cofVersion = 2,
                    hoverHeight = Vec3.ZERO,
                    authoritative = true,
                )

                // 1. In-place save on inner stacked pants must preserve outer pants in SceneStore (215).
                val editedInnerPants = baseInnerPants.withSliderNormalized(pantsSlider, 90f / 255f)
                val _ = session.saveWearableInPlace(
                    wearableType = WearableType.PANTS,
                    wearable = editedInnerPants,
                    itemId = innerPantsItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val stateAfterInnerInPlace = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(215, stateAfterInnerInPlace.persistedVisualParams[pantsIdx].toInt() and 0xFF)
                assertEquals(215, stateAfterInnerInPlace.visualParams[pantsIdx].toInt() and 0xFF)

                // 2. Save As Copy on inner stacked pants must preserve outer pants in SceneStore (215).
                val editedInnerCopy = baseInnerPants.withSliderNormalized(pantsSlider, 130f / 255f)
                val _ = session.saveWearableAsCopy(
                    wearableType = WearableType.PANTS,
                    wearable = editedInnerCopy,
                    newName = "Inner Pants (Copy)",
                    itemId = innerPantsItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val stateAfterInnerCopy = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(215, stateAfterInnerCopy.persistedVisualParams[pantsIdx].toInt() and 0xFF)
                assertEquals(215, stateAfterInnerCopy.visualParams[pantsIdx].toInt() and 0xFF)

                // 3. In-place save on outermost stacked pants must still update SceneStore directly (185).
                val editedOuterPants = baseOuterPants.withSliderNormalized(pantsSlider, 185f / 255f)
                val _ = session.saveWearableInPlace(
                    wearableType = WearableType.PANTS,
                    wearable = editedOuterPants,
                    itemId = outerPantsItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val stateAfterOuterInPlace = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(185, stateAfterOuterInPlace.persistedVisualParams[pantsIdx].toInt() and 0xFF)
                assertEquals(185, stateAfterOuterInPlace.visualParams[pantsIdx].toInt() and 0xFF)

                // 4. Save As Copy on outermost stacked pants must still update SceneStore directly (170).
                val editedOuterCopy = baseOuterPants.withSliderNormalized(pantsSlider, 170f / 255f)
                val copiedOuter = session.saveWearableAsCopy(
                    wearableType = WearableType.PANTS,
                    wearable = editedOuterCopy,
                    newName = "Outer Pants (Copy)",
                    itemId = outerPantsItemId,
                )
                assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Succeeded)
                val stateAfterOuterCopy = session.scene.avatarAppearance(sim.agent)!!
                assertEquals(
                    "Worn pants after outer copy: ${session.wornWearables.value[WearableType.PANTS]}, copiedOuter=$copiedOuter",
                    170,
                    stateAfterOuterCopy.persistedVisualParams[pantsIdx].toInt() and 0xFF,
                )
                assertEquals(170, stateAfterOuterCopy.visualParams[pantsIdx].toInt() and 0xFF)
            } finally {
                responders.forEach { it.cancelAndJoin() }
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun sendSelfAvatarAppearance(
        sim: FakeSim,
        avatarId: UUID,
        visualParams: ByteArray,
        appearanceVersion: Int,
        cofVersion: Int = appearanceVersion,
    ) {
        val w = WireWriter()
            .uuid(avatarId)
            .bool(false)
            .bin2(ByteArray(0))
            .u8(visualParams.size)
        for (b in visualParams) {
            val _ = w.u8(b.toInt() and 0xFF)
        }
        val _ = w
            .u8(1)
            .u8(appearanceVersion and 0xFF)
            .s32(cofVersion)
            .u32(0L)
            .u8(1)
            .vec3(0f, 0f, 0f)
        sim.inject(Outgoing(Msg.AvatarAppearance, w.toByteArray(), true))
    }

    @Test
    fun enterSimulatorResetsSlotScopedDirtyStateAndAppliesDestinationAvatarAppearance(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()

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
                "https://sim.test/seed", "https://dest.test/seed" -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { originSim ->
            FakeSim(regionName = "DestRegion").use { destSim ->
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val session = createTestViewerSession(fakeHttp, scope)
                try {
                    session.connect(buildNonSsaLogin(originSim, rootId, cofId, bodyPartsId, secureId))
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    val shapeIdx = VisualParams.IDX_HEIGHT
                    val originPersisted = VisualParams.defaultParams().also { it[shapeIdx] = 100.toByte() }
                    val originPreview = originPersisted.copyOf().also { it[shapeIdx] = 225.toByte() }
                    val _ = session.scene.applyAvatarAppearance(
                        avatarId = originSim.agent,
                        textureEntryBytes = ByteArray(0),
                        visualParams = originPersisted,
                        appearanceVersion = 1,
                        cofVersion = 1,
                        hoverHeight = Vec3.ZERO,
                        authoritative = true,
                    )
                    val _ = session.scene.applyAvatarAppearance(
                        avatarId = originSim.agent,
                        textureEntryBytes = ByteArray(0),
                        visualParams = originPreview,
                        appearanceVersion = 1,
                        cofVersion = 1,
                        hoverHeight = Vec3.ZERO,
                        authoritative = false,
                    )
                    session.setDirtyAppearanceSlots(setOf(WearableType.SHAPE))
                    assertEquals(setOf(WearableType.SHAPE), session.dirtyAppearanceSlots.value)
                    assertTrue(session.isAppearanceEditingDirty.value)
                    val resetRevisionBefore = session.appearanceDraftResetRevision.value

                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = destSim.socket.localPort,
                        seedCapability = "https://dest.test/seed",
                    )

                    assertTrue(
                        "enterSimulator must increment appearanceDraftResetRevision",
                        session.appearanceDraftResetRevision.value > resetRevisionBefore,
                    )
                    assertTrue("Slot-scoped dirty slots must be cleared on region handoff", session.dirtyAppearanceSlots.value.isEmpty())
                    assertTrue("Slot-scoped dirty layers must be cleared on region handoff", session.dirtyAppearanceLayers.value.isEmpty())
                    assertFalse("isAppearanceEditingDirty must be false after region handoff", session.isAppearanceEditingDirty.value)
                    assertEquals(null, session.scene.avatarAppearance(originSim.agent))

                    val destParams = VisualParams.defaultParams().also { it[shapeIdx] = 142.toByte() }
                    sendSelfAvatarAppearance(destSim, originSim.agent, destParams, appearanceVersion = 2, cofVersion = 2)
                    val _ = session.scene.appearanceRevision.awaitState(
                        timeoutMs = 4_000L,
                        what = "destination AvatarAppearance",
                    ) {
                        val state = session.scene.avatarAppearance(originSim.agent)
                        state != null && state.visualParams.isNotEmpty()
                    }
                    val destAppearance = session.scene.avatarAppearance(originSim.agent)!!
                    assertEquals(142, destAppearance.visualParams[shapeIdx].toInt() and 0xFF)
                    assertEquals(142, destAppearance.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun enterSimulatorResetsLegacyDirtyStateAndLegacyModeWithoutLocalPreviewAppliesIncoming(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val secureId = UUID.randomUUID()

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
                "https://sim.test/seed", "https://dest.test/seed" -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { originSim ->
            FakeSim(regionName = "DestRegion").use { destSim ->
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val session = createTestViewerSession(fakeHttp, scope)
                try {
                    session.connect(buildNonSsaLogin(originSim, rootId, cofId, bodyPartsId, secureId))
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    val shapeIdx = VisualParams.IDX_HEIGHT
                    val originParams = VisualParams.defaultParams().also { it[shapeIdx] = 115.toByte() }
                    val _ = session.scene.applyAvatarAppearance(
                        avatarId = originSim.agent,
                        textureEntryBytes = ByteArray(0),
                        visualParams = originParams,
                        appearanceVersion = 1,
                        cofVersion = 1,
                        hoverHeight = Vec3.ZERO,
                        authoritative = true,
                    )
                    session.setAppearanceEditingDirty(true)
                    assertTrue(session.isAppearanceEditingDirty.value)
                    val resetRevisionBefore = session.appearanceDraftResetRevision.value

                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = destSim.socket.localPort,
                        seedCapability = "https://dest.test/seed",
                    )

                    assertTrue(
                        "enterSimulator must increment appearanceDraftResetRevision in legacy dirty mode",
                        session.appearanceDraftResetRevision.value > resetRevisionBefore,
                    )
                    assertFalse("Legacy isAppearanceEditingDirty must be cleared on region handoff", session.isAppearanceEditingDirty.value)
                    assertEquals(null, session.scene.avatarAppearance(originSim.agent))

                    // Even if legacy dirty mode is re-enabled before any AvatarAppearance arrives after scene.clear(),
                    // incoming visualParams must be applied instead of storing ByteArray(0).
                    session.setAppearanceEditingDirty(true)
                    assertTrue(session.isAppearanceEditingDirty.value)

                    val destParams = VisualParams.defaultParams().also { it[shapeIdx] = 168.toByte() }
                    sendSelfAvatarAppearance(destSim, originSim.agent, destParams, appearanceVersion = 2, cofVersion = 2)
                    val _ = session.scene.appearanceRevision.awaitState(
                        timeoutMs = 4_000L,
                        what = "destination AvatarAppearance under legacy dirty mode without prior preview",
                    ) {
                        session.scene.avatarAppearance(originSim.agent)?.cofVersion == 2
                    }
                    val afterFirstPacket = session.scene.avatarAppearance(originSim.agent)!!
                    assertTrue("visualParams must not be empty when no prior local preview existed", afterFirstPacket.visualParams.isNotEmpty())
                    assertEquals(168, afterFirstPacket.visualParams[shapeIdx].toInt() and 0xFF)
                    assertEquals(168, afterFirstPacket.persistedVisualParams[shapeIdx].toInt() and 0xFF)

                    // Once a local preview exists in SceneStore, legacy dirty mode must still preserve it on subsequent packets.
                    val localPreview = destParams.copyOf().also { it[shapeIdx] = 230.toByte() }
                    val _ = session.scene.applyAvatarAppearance(
                        avatarId = originSim.agent,
                        textureEntryBytes = ByteArray(0),
                        visualParams = localPreview,
                        appearanceVersion = 2,
                        cofVersion = 2,
                        hoverHeight = Vec3.ZERO,
                        authoritative = false,
                    )
                    val laterServerParams = VisualParams.defaultParams().also { it[shapeIdx] = 180.toByte() }
                    sendSelfAvatarAppearance(destSim, originSim.agent, laterServerParams, appearanceVersion = 3, cofVersion = 3)
                    val _ = session.scene.appearanceRevision.awaitState(
                        timeoutMs = 4_000L,
                        what = "subsequent AvatarAppearance preserving local preview under legacy dirty mode",
                    ) {
                        session.scene.avatarAppearance(originSim.agent)?.cofVersion == 3
                    }
                    val afterSecondPacket = session.scene.avatarAppearance(originSim.agent)!!
                    assertEquals(230, afterSecondPacket.visualParams[shapeIdx].toInt() and 0xFF)
                    assertEquals(180, afterSecondPacket.persistedVisualParams[shapeIdx].toInt() and 0xFF)
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }
}
