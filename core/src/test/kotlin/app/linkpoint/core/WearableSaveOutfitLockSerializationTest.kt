package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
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
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Behavioral concurrency tests for post-upload wearable/shape commit serialization under
 * `withOutfitMutationLock`.
 */
class WearableSaveOutfitLockSerializationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("aaaaaaaa-1000-4000-8000-000000000001")
    private val bodyPartsId = UUID.fromString("aaaaaaaa-1000-4000-8000-000000000002")
    private val clothingId = UUID.fromString("aaaaaaaa-1000-4000-8000-000000000003")
    private val cofId = UUID.fromString("aaaaaaaa-1000-4000-8000-000000000004")
    private val myOutfitsId = UUID.fromString("aaaaaaaa-1000-4000-8000-000000000005")
    private val outfitBFolderId = UUID.fromString("aaaaaaaa-1000-4000-8000-000000000006")

    private fun buildLogin(sim: FakeSim, secureSessionId: UUID): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = secureSessionId.toString(),
        circuitCode = 4242,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Lock",
        lastName = "Tester",
        regionX = sim.gridX * 256,
        regionY = sim.gridY * 256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
            InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            InventoryFolder(outfitBFolderId, myOutfitsId, "Outfit B", 47, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildSsaHttp(
        folderItems: Map<UUID, List<Map<String, Any>>>,
        wearablesByAssetId: Map<UUID, LLWearable>,
        liveCofItemsProvider: (() -> List<Map<String, Any>>?)? = null,
        onUpdateAvatarAppearance: (suspend () -> Unit)? = null,
    ): Http = object : Http {
        private var cofFetchedOnce = false

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val match = wearablesByAssetId.entries.firstOrNull { (assetId, _) ->
                url.contains(assetId.toString())
            }
            return if (match != null) {
                HttpResponse(200, match.value.serializeBytes())
            } else {
                HttpResponse(404, ByteArray(0))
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
                        "ViewerAsset" to "https://sim.test/viewer-asset",
                        "UpdateAvatarAppearance" to "https://sim.test/bake",
                    ),
                ).toByteArray(),
            )

            "https://sim.test/fetch" -> {
                val requestedIds = ((Llsd.parseXml(body) as? Map<*, *>)?.get("folders") as? List<*>)
                    .orEmpty()
                    .mapNotNull { (it as? Map<*, *>)?.get("folder_id") as? UUID }
                val folders = requestedIds.map { fid ->
                    val items = if (fid == cofId && cofFetchedOnce) {
                        liveCofItemsProvider?.invoke() ?: folderItems[fid].orEmpty()
                    } else {
                        if (fid == cofId) cofFetchedOnce = true
                        folderItems[fid].orEmpty()
                    }
                    mapOf(
                        "folder_id" to fid,
                        "version" to 2,
                        "categories" to emptyList<Any>(),
                        "items" to items,
                    )
                }
                HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())
            }

            "https://sim.test/bake" -> {
                onUpdateAvatarAppearance?.invoke()
                HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray())
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun liveCofAsLlsd(session: ViewerSession): List<Map<String, Any>> = session.inventory.value.items[cofId].orEmpty().map { item ->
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
                "base_mask" to item.baseMask.toInt(),
                "owner_mask" to item.ownerMask.toInt(),
            ),
        )
    }

    private fun llsdWearableItem(
        itemId: UUID,
        parentId: UUID,
        name: String,
        wearableType: WearableType,
        assetId: UUID,
        ownerMask: Long = InventoryItem.PERM_ALL,
    ): Map<String, Any> = mapOf(
        "item_id" to itemId,
        "parent_id" to parentId,
        "name" to name,
        "type" to if (wearableType.isBodyPart) 13 else 5,
        "inv_type" to 18,
        "asset_id" to assetId,
        "flags" to wearableType.code,
        "permissions" to mapOf(
            "base_mask" to ownerMask.toInt(),
            "owner_mask" to ownerMask.toInt(),
        ),
    )

    private fun llsdLinkItem(
        linkId: UUID,
        parentId: UUID,
        targetItemId: UUID,
        name: String,
        wearableType: WearableType,
    ): Map<String, Any> = mapOf(
        "item_id" to linkId,
        "parent_id" to parentId,
        "name" to name,
        "type" to ViewerSession.AT_LINK,
        "inv_type" to 18,
        "asset_id" to targetItemId,
        "flags" to wearableType.code,
        "permissions" to mapOf(
            "base_mask" to InventoryItem.PERM_ALL.toInt(),
            "owner_mask" to InventoryItem.PERM_ALL.toInt(),
        ),
    )

    private suspend fun connectAndSyncWearables(
        sim: FakeSim,
        session: ViewerSession,
        secureId: UUID,
        initialWearables: List<WornWearable>,
    ) {
        session.connect(buildLogin(sim, secureId))
        val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
        val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
            it["FetchInventoryDescendents2"] != null && it["UpdateAvatarAppearance"] != null
        }
        session.fetchInventoryFolder(bodyPartsId)
        session.fetchInventoryFolder(clothingId)
        session.fetchInventoryFolder(cofId)
        session.fetchInventoryFolder(outfitBFolderId)

        val w = WireWriter().uuid(sim.agent).uuid(UUID.randomUUID()).u32(1L).u8(initialWearables.size)
        for (worn in initialWearables) {
            w.uuid(worn.itemId).uuid(worn.assetId).u8(worn.wearableType.code and 0xFF)
        }
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
        val _ = session.wearablesSynced.awaitState(what = "wearables synced") { it }
        for (worn in initialWearables) {
            val _ = session.wornWearables.awaitState(what = "initial ${worn.wearableType} worn") {
                it[worn.wearableType]?.any { entry -> entry.itemId == worn.itemId } == true
            }
        }
        val _ = session.isOutfitMutationBusy.awaitState(what = "outfit mutation idle") { !it }
    }

    private fun cofLinksForSlot(session: ViewerSession, slot: WearableType): List<InventoryItem> {
        val inv = session.inventory.value
        return inv.items[cofId].orEmpty().filter { entry ->
            entry.assetType == ViewerSession.AT_LINK &&
                session.resolveWearableSlot(entry, inv) == slot
        }
    }

    @Test
    fun concurrentOutfitSwapDuringCopyUploadLeavesSingleCofLinkAcrossAllCopyEntryPoints() = runBlocking {
        val modes = listOf("saveAndSyncShapeNew", "saveWornShapeAs", "saveWearableAsCopyPhysics")
        for (mode in modes) {
            val isPhysics = mode == "saveWearableAsCopyPhysics"
            val slot = if (isPhysics) WearableType.PHYSICS else WearableType.SHAPE
            val targetFolder = if (isPhysics) clothingId else bodyPartsId

            val itemAId = UUID.randomUUID()
            val assetAId = UUID.randomUUID()
            val itemBId = UUID.randomUUID()
            val assetBId = UUID.randomUUID()
            val newCopyItemId = UUID.randomUUID()
            val secureId = UUID.randomUUID()

            val wearableA = LLWearable.createDefault(slot, "Outfit A ${slot.label}")
            val wearableB = LLWearable.createDefault(slot, "Outfit B ${slot.label}")

            val folderItems = mapOf(
                targetFolder to listOf(
                    llsdWearableItem(itemAId, targetFolder, wearableA.name, slot, assetAId),
                    llsdWearableItem(itemBId, targetFolder, wearableB.name, slot, assetBId),
                ),
                cofId to listOf(
                    llsdLinkItem(UUID.randomUUID(), cofId, itemAId, wearableA.name, slot),
                ),
                outfitBFolderId to listOf(
                    llsdLinkItem(UUID.randomUUID(), outfitBFolderId, itemBId, wearableB.name, slot),
                ),
            )

            FakeSim().use { sim ->
                val scope = liveIoTestScope()
                var sessionRef: ViewerSession? = null
                val session = createTestViewerSession(
                    http = buildSsaHttp(
                        folderItems = folderItems,
                        wearablesByAssetId = mapOf(assetAId to wearableA, assetBId to wearableB),
                        liveCofItemsProvider = { sessionRef?.let(::liveCofAsLlsd) },
                    ),
                    scope = scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                sessionRef = session
                try {
                    connectAndSyncWearables(
                        sim = sim,
                        session = session,
                        secureId = secureId,
                        initialWearables = listOf(WornWearable(slot, itemAId, assetAId, wearableA.name)),
                    )

                    val uploadEntered = CompletableDeferred<Unit>()
                    val releaseUpload = CompletableDeferred<Unit>()
                    val responder = scope.launch {
                        val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                        val created = parseCreateInventoryItem(createBody)
                        sim.inject(
                            encodeUpdateCreateInventoryItem(
                                agentId = sim.agent,
                                transactionId = created.transactionId,
                                callbackId = created.callbackId,
                                item = InventoryItem(
                                    id = newCopyItemId,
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
                        val uploadReq = sim.awaitPacket(Msg.AssetUploadRequest)
                        val _ = uploadEntered.complete(Unit)
                        releaseUpload.await()

                        val rr = WireReader(uploadReq)
                        val txId = rr.uuid()
                        val assetType = rr.u8()
                        val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                        sim.inject(
                            Outgoing(
                                Msg.AssetUploadComplete,
                                WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray(),
                                true,
                            ),
                        )
                        val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                        sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updateBody, derived))
                    }

                    val saveDeferred = async {
                        when (mode) {
                            "saveAndSyncShapeNew" -> session.saveAndSyncShape(
                                visualParams = VisualParams.defaultParams(),
                                saveAsNew = true,
                                newShapeName = "Edited Shape Copy",
                            )

                            "saveWornShapeAs" -> session.saveWornShapeAs(
                                name = "Edited Shape As",
                                visualParams = VisualParams.defaultParams(),
                            )

                            else -> session.saveWearableAsCopy(
                                wearableType = WearableType.PHYSICS,
                                wearable = LLWearable.createDefault(WearableType.PHYSICS, "Edited Physics"),
                                newName = "Edited Physics Copy",
                            )
                        }
                    }

                    uploadEntered.await()
                    assertFalse(
                        "isOutfitMutationBusy must stay false during UDP upload ($mode)",
                        session.isOutfitMutationBusy.value,
                    )

                    // Perform a concurrent outfit swap to Outfit B while UDP upload is in flight.
                    val swapResult = session.wearOutfitFolderResult(outfitBFolderId, replace = true)
                    assertTrue(
                        "Concurrent outfit swap during UDP upload must succeed ($mode): $swapResult",
                        swapResult is OutfitActionResult.Success,
                    )
                    assertEquals(
                        "Outfit B item must be worn after concurrent swap ($mode)",
                        listOf(itemBId),
                        session.wornWearables.value[slot].orEmpty().map { it.itemId },
                    )
                    assertEquals(
                        "COF must point only to Outfit B before upload commits ($mode)",
                        listOf(itemBId),
                        cofLinksForSlot(session, slot).map { it.assetId },
                    )

                    // Resume UDP upload so the post-upload commit phase runs under outfitMutationMutex.
                    val _ = releaseUpload.complete(Unit)
                    val saveOutcome = saveDeferred.await()
                    responder.join()

                    when (mode) {
                        "saveAndSyncShapeNew" -> assertEquals(true, saveOutcome)
                        "saveWornShapeAs" -> assertTrue(saveOutcome is ShapeSaveResult.Success)
                        else -> assertTrue(saveOutcome is WornWearable)
                    }

                    val finalCofLinks = cofLinksForSlot(session, slot)
                    assertEquals(
                        "COF must contain exactly one $slot link with no stale duplicate ($mode): $finalCofLinks",
                        listOf(newCopyItemId),
                        finalCofLinks.map { it.assetId },
                    )
                    assertEquals(
                        "Active $slot slot must match the newly committed copy ($mode)",
                        listOf(newCopyItemId),
                        session.wornWearables.value[slot].orEmpty().map { it.itemId },
                    )
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun concurrentOutfitSwapDuringInPlaceSavePreservesNewlyWornSlotAndVisualParams() = runBlocking {
        val modes = listOf("saveAndSyncShapeInPlace", "saveWearableInPlacePhysics", "saveWearableInPlaceShirt")
        for (mode in modes) {
            val slot = when (mode) {
                "saveAndSyncShapeInPlace" -> WearableType.SHAPE
                "saveWearableInPlacePhysics" -> WearableType.PHYSICS
                else -> WearableType.SHIRT
            }
            val targetFolder = if (slot.isBodyPart) bodyPartsId else clothingId

            val itemAId = UUID.randomUUID()
            val assetAId = UUID.randomUUID()
            val itemBId = UUID.randomUUID()
            val assetBId = UUID.randomUUID()
            val secureId = UUID.randomUUID()

            val wearableA = LLWearable.createDefault(slot, "Outfit A ${slot.label}")
            val wearableB = LLWearable.createDefault(slot, "Outfit B ${slot.label}")

            val folderItems = mapOf(
                targetFolder to listOf(
                    llsdWearableItem(itemAId, targetFolder, wearableA.name, slot, assetAId),
                    llsdWearableItem(itemBId, targetFolder, wearableB.name, slot, assetBId),
                ),
                cofId to listOf(
                    llsdLinkItem(UUID.randomUUID(), cofId, itemAId, wearableA.name, slot),
                ),
                outfitBFolderId to listOf(
                    llsdLinkItem(UUID.randomUUID(), outfitBFolderId, itemBId, wearableB.name, slot),
                ),
            )

            FakeSim().use { sim ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(
                    http = buildSsaHttp(
                        folderItems = folderItems,
                        wearablesByAssetId = mapOf(assetAId to wearableA, assetBId to wearableB),
                    ),
                    scope = scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                try {
                    connectAndSyncWearables(
                        sim = sim,
                        session = session,
                        secureId = secureId,
                        initialWearables = listOf(WornWearable(slot, itemAId, assetAId, wearableA.name)),
                    )

                    val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
                    val outfitBBaselineParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.85f)
                    val editedItemAParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.15f)

                    val uploadEntered = CompletableDeferred<Unit>()
                    val releaseUpload = CompletableDeferred<Unit>()
                    var uploadedAssetId: UUID? = null
                    val responder = scope.launch {
                        val uploadReq = sim.awaitPacket(Msg.AssetUploadRequest)
                        val _ = uploadEntered.complete(Unit)
                        releaseUpload.await()

                        val rr = WireReader(uploadReq)
                        val txId = rr.uuid()
                        val assetType = rr.u8()
                        val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                        uploadedAssetId = derived
                        sim.inject(
                            Outgoing(
                                Msg.AssetUploadComplete,
                                WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray(),
                                true,
                            ),
                        )
                        val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                        sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updateBody, derived))
                    }

                    val saveDeferred = async {
                        when (mode) {
                            "saveAndSyncShapeInPlace" -> session.saveAndSyncShape(
                                visualParams = editedItemAParams,
                                saveAsNew = false,
                            )

                            "saveWearableInPlacePhysics" -> session.saveWearableInPlace(
                                wearableType = WearableType.PHYSICS,
                                wearable = wearableA.withVisualParams(editedItemAParams),
                            )

                            else -> session.saveWearableInPlace(
                                wearableType = WearableType.SHIRT,
                                wearable = wearableA.withVisualParams(editedItemAParams),
                                itemId = itemAId,
                            )
                        }
                    }

                    uploadEntered.await()
                    assertFalse(
                        "isOutfitMutationBusy must stay false during in-place UDP upload ($mode)",
                        session.isOutfitMutationBusy.value,
                    )

                    // Swap to Outfit B while the in-place upload of itemA is suspended.
                    val swapResult = session.wearOutfitFolderResult(outfitBFolderId, replace = true)
                    assertTrue(
                        "Outfit swap during in-place upload must succeed ($mode): $swapResult",
                        swapResult is OutfitActionResult.Success,
                    )
                    val selfId = session.selfId!!
                    session.scene.commitPersistedVisualParams(
                        avatarId = selfId,
                        persistedVisualParams = outfitBBaselineParams,
                        previewVisualParams = outfitBBaselineParams,
                    )
                    val wearingPacketsAfterSwap = sim.packets.count { it.first == Msg.AgentIsNowWearing }

                    val _ = releaseUpload.complete(Unit)
                    val outcome = saveDeferred.await()
                    responder.join()

                    val expectedAssetId = uploadedAssetId!!
                    if (mode == "saveAndSyncShapeInPlace") {
                        assertEquals(true, outcome)
                    } else {
                        assertEquals(expectedAssetId, outcome)
                    }

                    // The edited inventory item must still be persisted with the uploaded asset ID.
                    assertEquals(
                        "Inventory item A must persist its new uploaded assetId ($mode)",
                        expectedAssetId,
                        session.inventory.value.findItem(itemAId)?.assetId,
                    )
                    // Newly worn Outfit B slot must NOT be overwritten or appended to.
                    assertEquals(
                        "Newly equipped Outfit B item must remain untouched in wornWearables ($mode)",
                        listOf(itemBId),
                        session.wornWearables.value[slot].orEmpty().map { it.itemId },
                    )
                    assertEquals(
                        "Outfit B item assetId must remain untouched ($mode)",
                        listOf(assetBId),
                        session.wornWearables.value[slot].orEmpty().map { it.assetId },
                    )
                    // No stale AgentIsNowWearing transmission should occur after Outfit B's swap.
                    assertEquals(
                        "In-place save for unworn item must not transmit stale AgentIsNowWearing ($mode)",
                        wearingPacketsAfterSwap,
                        sim.packets.count { it.first == Msg.AgentIsNowWearing },
                    )
                    // Persisted visual params for Outfit B must NOT be overwritten by unworn itemA.
                    assertArrayEquals(
                        "Persisted visual params must not be overwritten by unworn itemA ($mode)",
                        outfitBBaselineParams,
                        session.scene.avatarAppearance(selfId)?.persistedVisualParams,
                    )
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun outfitMutationBusyIsFalseDuringUploadAndRebakeAndTrueOnlyDuringPostUploadCommit() = runBlocking {
        val shapeAId = UUID.randomUUID()
        val assetAId = UUID.randomUUID()
        val newShapeId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shapeA = LLWearable.createDefault(WearableType.SHAPE, "Initial Shape")

        val folderItems = mapOf(
            bodyPartsId to listOf(
                llsdWearableItem(shapeAId, bodyPartsId, shapeA.name, WearableType.SHAPE, assetAId),
            ),
            cofId to listOf(
                llsdLinkItem(UUID.randomUUID(), cofId, shapeAId, shapeA.name, WearableType.SHAPE),
            ),
        )

        val uploadEntered = CompletableDeferred<Unit>()
        val releaseUpload = CompletableDeferred<Unit>()
        val commitLinkEntered = CompletableDeferred<Unit>()
        val releaseCommitLink = CompletableDeferred<Unit>()
        val bakeEntered = CompletableDeferred<Unit>()
        val releaseBake = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            sim.suppressLinkInventoryReply = true
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildSsaHttp(
                    folderItems = folderItems,
                    wearablesByAssetId = mapOf(assetAId to shapeA),
                    onUpdateAvatarAppearance = {
                        val _ = bakeEntered.complete(Unit)
                        releaseBake.await()
                    },
                ),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                connectAndSyncWearables(
                    sim = sim,
                    session = session,
                    secureId = secureId,
                    initialWearables = listOf(WornWearable(WearableType.SHAPE, shapeAId, assetAId, shapeA.name)),
                )

                val responder = scope.launch {
                    val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                    val created = parseCreateInventoryItem(createBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = newShapeId,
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
                    val uploadReq = sim.awaitPacket(Msg.AssetUploadRequest)
                    val _ = uploadEntered.complete(Unit)
                    releaseUpload.await()

                    val rr = WireReader(uploadReq)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                    sim.inject(
                        Outgoing(
                            Msg.AssetUploadComplete,
                            WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray(),
                            true,
                        ),
                    )
                    val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updateBody, derived))

                    // Pause on LinkInventoryItem inside syncWearableCofLinks (post-upload commit phase).
                    val linkBody = sim.awaitPacket(Msg.LinkInventoryItem)
                    val _ = commitLinkEntered.complete(Unit)
                    releaseCommitLink.await()

                    val lr = WireReader(linkBody)
                    lr.uuid() // AgentID
                    lr.uuid() // SessionID
                    val callbackId = lr.u32()
                    val folderId = lr.uuid()
                    val linkTxId = lr.uuid()
                    val targetItemId = lr.uuid()
                    val linkAssetType = lr.u8()
                    val linkInvType = lr.u8()
                    val linkName = lr.str1()
                    val linkDesc = lr.str1()
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = linkTxId,
                            callbackId = callbackId,
                            item = InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = linkName,
                                assetType = linkAssetType,
                                invType = linkInvType,
                                description = linkDesc,
                                assetId = targetItemId,
                                flags = WearableType.SHAPE.code,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                            ),
                        ),
                    )
                }

                val saveDeferred = async {
                    session.saveWornShapeAs(
                        name = "Busy Guard Shape",
                        visualParams = VisualParams.defaultParams(),
                    )
                }

                // Phase 1: UDP upload suspended -> isOutfitMutationBusy must be FALSE.
                uploadEntered.await()
                assertFalse("isOutfitMutationBusy must be false during UDP upload", session.isOutfitMutationBusy.value)
                val _ = releaseUpload.complete(Unit)

                // Phase 2: Post-upload commit suspended on COF LinkInventoryItem -> isOutfitMutationBusy must be TRUE.
                commitLinkEntered.await()
                assertTrue("isOutfitMutationBusy must be true during post-upload commit", session.isOutfitMutationBusy.value)
                val _ = releaseCommitLink.complete(Unit)

                // Phase 3: Rebake wait suspended on UpdateAvatarAppearance -> isOutfitMutationBusy must be FALSE again.
                bakeEntered.await()
                assertFalse("isOutfitMutationBusy must be false during final grid rebake wait", session.isOutfitMutationBusy.value)
                val _ = releaseBake.complete(Unit)

                val result = saveDeferred.await()
                responder.join()
                assertTrue("saveWornShapeAs should succeed: $result", result is ShapeSaveResult.Success)
                assertFalse("isOutfitMutationBusy must be false after completion", session.isOutfitMutationBusy.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun postUploadRlvaRestrictionBlocksEquippingSavedCopyWhilePreservingInventoryItem() = runBlocking {
        val modes = listOf("saveAndSyncShapeNew", "saveWornShapeAs", "saveWearableAsCopyPhysics")
        for (mode in modes) {
            val isPhysics = mode == "saveWearableAsCopyPhysics"
            val slot = if (isPhysics) WearableType.PHYSICS else WearableType.SHAPE
            val targetFolder = if (isPhysics) clothingId else bodyPartsId

            val itemAId = UUID.randomUUID()
            val assetAId = UUID.randomUUID()
            val newCopyItemId = UUID.randomUUID()
            val secureId = UUID.randomUUID()
            val wearableA = LLWearable.createDefault(slot, "Original ${slot.label}")

            val folderItems = mapOf(
                targetFolder to listOf(
                    llsdWearableItem(itemAId, targetFolder, wearableA.name, slot, assetAId),
                ),
                cofId to listOf(
                    llsdLinkItem(UUID.randomUUID(), cofId, itemAId, wearableA.name, slot),
                ),
            )

            FakeSim().use { sim ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(
                    http = buildSsaHttp(
                        folderItems = folderItems,
                        wearablesByAssetId = mapOf(assetAId to wearableA),
                    ),
                    scope = scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                try {
                    connectAndSyncWearables(
                        sim = sim,
                        session = session,
                        secureId = secureId,
                        initialWearables = listOf(WornWearable(slot, itemAId, assetAId, wearableA.name)),
                    )
                    session.setRlvaEnabled(true)

                    val uploadEntered = CompletableDeferred<Unit>()
                    val releaseUpload = CompletableDeferred<Unit>()
                    var uploadedAssetId: UUID? = null
                    val responder = scope.launch {
                        val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                        val created = parseCreateInventoryItem(createBody)
                        sim.inject(
                            encodeUpdateCreateInventoryItem(
                                agentId = sim.agent,
                                transactionId = created.transactionId,
                                callbackId = created.callbackId,
                                item = InventoryItem(
                                    id = newCopyItemId,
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
                        val uploadReq = sim.awaitPacket(Msg.AssetUploadRequest)
                        val _ = uploadEntered.complete(Unit)
                        releaseUpload.await()

                        val rr = WireReader(uploadReq)
                        val txId = rr.uuid()
                        val assetType = rr.u8()
                        val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                        uploadedAssetId = derived
                        sim.inject(
                            Outgoing(
                                Msg.AssetUploadComplete,
                                WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray(),
                                true,
                            ),
                        )
                        val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                        sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updateBody, derived))
                    }

                    val saveDeferred = async {
                        when (mode) {
                            "saveAndSyncShapeNew" -> session.saveAndSyncShape(
                                visualParams = VisualParams.defaultParams(),
                                saveAsNew = true,
                                newShapeName = "RLV Blocked Shape",
                            )

                            "saveWornShapeAs" -> session.saveWornShapeAs(
                                name = "RLV Blocked Shape As",
                                visualParams = VisualParams.defaultParams(),
                            )

                            else -> try {
                                val _ = session.saveWearableAsCopy(
                                    wearableType = WearableType.PHYSICS,
                                    wearable = LLWearable.createDefault(WearableType.PHYSICS, "RLV Blocked Physics"),
                                    newName = "RLV Blocked Physics",
                                )
                                null
                            } catch (e: IllegalStateException) {
                                e
                            }
                        }
                    }

                    uploadEntered.await()
                    // Activate RLVa lock mid-upload before the commit phase acquires outfitMutationMutex.
                    session.rlva.processCommand(UUID.randomUUID(), "RLV Collar", "@remoutfit:${slot.rlvaName}=n")
                    val _ = releaseUpload.complete(Unit)

                    val outcome = saveDeferred.await()
                    responder.join()

                    when (mode) {
                        "saveAndSyncShapeNew" -> {
                            assertEquals(false, outcome)
                            val failed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                            assertNotNull("Expected Failed state for $mode", failed)
                            assertEquals(AppearanceSyncFailureReason.RlvaShapeRestricted, failed!!.failureReason)
                            assertTrue("Saved copy must report persisted=true ($mode)", failed.persisted)
                            assertFalse("RLVa block must not be retryable ($mode)", failed.retryable)
                        }

                        "saveWornShapeAs" -> {
                            assertTrue("Expected BlockedByRlva for $mode: $outcome", outcome is ShapeSaveResult.BlockedByRlva)
                            val failed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                            assertNotNull("Expected Failed state for $mode", failed)
                            assertEquals(AppearanceSyncFailureReason.RlvaShapeRestricted, failed!!.failureReason)
                            assertTrue("Saved copy must report persisted=true ($mode)", failed.persisted)
                        }

                        else -> {
                            assertTrue("Expected IllegalStateException for $mode: $outcome", outcome is IllegalStateException)
                            val failed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                            assertNotNull("Expected Failed state for $mode", failed)
                            assertTrue("Saved copy must report persisted=true ($mode)", failed!!.persisted)
                            assertFalse("RLVa block must not be retryable ($mode)", failed.retryable)
                        }
                    }

                    // The uploaded inventory copy must remain persisted in inventory.
                    val savedInvItem = session.inventory.value.findItem(newCopyItemId)
                    assertNotNull("New inventory copy must remain persisted ($mode)", savedInvItem)
                    assertEquals(uploadedAssetId, savedInvItem!!.assetId)

                    // COF and wornWearables must remain untouched on the original item.
                    assertEquals(
                        "Worn slot must remain on original item ($mode)",
                        listOf(itemAId),
                        session.wornWearables.value[slot].orEmpty().map { it.itemId },
                    )
                    assertEquals(
                        "COF must remain on original item ($mode)",
                        listOf(itemAId),
                        cofLinksForSlot(session, slot).map { it.assetId },
                    )
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun stackableCopySaveSkipsEquipOnTargetLayerDriftWhilePreservingInventoryItem() = runBlocking {
        val shirtAId = UUID.randomUUID()
        val assetAId = UUID.randomUUID()
        val shirtBId = UUID.randomUUID()
        val assetBId = UUID.randomUUID()
        val newShirtCopyId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val shirtA = LLWearable.createDefault(WearableType.SHIRT, "Shirt A")
        val shirtB = LLWearable.createDefault(WearableType.SHIRT, "Shirt B")

        val folderItems = mapOf(
            clothingId to listOf(
                llsdWearableItem(shirtAId, clothingId, shirtA.name, WearableType.SHIRT, assetAId),
                llsdWearableItem(shirtBId, clothingId, shirtB.name, WearableType.SHIRT, assetBId),
            ),
            cofId to listOf(
                llsdLinkItem(UUID.randomUUID(), cofId, shirtAId, shirtA.name, WearableType.SHIRT),
            ),
            outfitBFolderId to listOf(
                llsdLinkItem(UUID.randomUUID(), outfitBFolderId, shirtBId, shirtB.name, WearableType.SHIRT),
            ),
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildSsaHttp(
                    folderItems = folderItems,
                    wearablesByAssetId = mapOf(assetAId to shirtA, assetBId to shirtB),
                ),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                connectAndSyncWearables(
                    sim = sim,
                    session = session,
                    secureId = secureId,
                    initialWearables = listOf(WornWearable(WearableType.SHIRT, shirtAId, assetAId, shirtA.name)),
                )

                val uploadEntered = CompletableDeferred<Unit>()
                val releaseUpload = CompletableDeferred<Unit>()
                var uploadedAssetId: UUID? = null
                val responder = scope.launch {
                    val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                    val created = parseCreateInventoryItem(createBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = newShirtCopyId,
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
                    val uploadReq = sim.awaitPacket(Msg.AssetUploadRequest)
                    val _ = uploadEntered.complete(Unit)
                    releaseUpload.await()

                    val rr = WireReader(uploadReq)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val derived = UdpAssetUploader.deriveAssetId(txId, secureId)
                    uploadedAssetId = derived
                    sim.inject(
                        Outgoing(
                            Msg.AssetUploadComplete,
                            WireWriter().uuid(derived).u8(assetType).bool(true).toByteArray(),
                            true,
                        ),
                    )
                    val updateBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updateBody, derived))
                }

                val saveDeferred = async {
                    try {
                        val _ = session.saveWearableAsCopy(
                            wearableType = WearableType.SHIRT,
                            wearable = LLWearable.createDefault(WearableType.SHIRT, "Shirt A Copy"),
                            newName = "Shirt A Copy",
                            itemId = shirtAId,
                            replaceExistingLayer = true,
                        )
                        null
                    } catch (e: IllegalStateException) {
                        e
                    }
                }

                uploadEntered.await()
                val swapResult = session.wearOutfitFolderResult(outfitBFolderId, replace = true)
                assertTrue("Outfit swap during stackable copy upload must succeed: $swapResult", swapResult is OutfitActionResult.Success)
                val _ = releaseUpload.complete(Unit)

                val error = saveDeferred.await()
                responder.join()
                assertNotNull("Expected target-layer drift to skip equipping and throw IllegalStateException", error)
                assertTrue(error!!.message.orEmpty().contains("no longer worn"))

                val failed = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertNotNull("Expected Failed state on target-layer drift", failed)
                assertTrue("Persisted copy must be marked persisted=true", failed!!.persisted)
                assertFalse("Target-layer drift should not be retryable", failed.retryable)

                // Inventory item must be persisted, while wornWearables and COF keep only Shirt B.
                assertEquals(uploadedAssetId, session.inventory.value.findItem(newShirtCopyId)?.assetId)
                assertEquals(
                    listOf(shirtBId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
                assertEquals(
                    listOf(shirtBId),
                    cofLinksForSlot(session, WearableType.SHIRT).map { it.assetId },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
