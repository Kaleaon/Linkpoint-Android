package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class CrowdDietCoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val POINT_SKULL = 2
        const val POINT_SPINE = 9
        const val POINT_NECK = 39
        const val POINT_HUD_CENTER = 35
    }

    private suspend fun withSessionScope(block: suspend (CoroutineScope) -> Unit) {
        val dispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            block(scope)
        } finally {
            scope.cancel()
            dispatcher.close()
        }
    }

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun buildLogin(
        sim: FakeSim,
        rootId: UUID,
        cofId: UUID?,
        extraFolders: List<InventoryFolder> = emptyList(),
        seedCapability: String = "",
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 7171,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCapability,
        firstName = "Crowd",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = buildList {
            add(InventoryFolder(rootId, null, "My Inventory", 8, 1))
            if (cofId != null) {
                add(InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 2))
            }
            addAll(extraFolders)
        },
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun setInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun decodeRezMultipleAttachmentsItemIds(body: ByteArray): List<UUID> {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val _ = r.uuid() // CompoundMsgID
        val _ = r.u8() // TotalObjects
        val _ = r.bool() // FirstDetachAll
        val count = r.u8()
        return List(count) {
            val itemId = r.uuid()
            val _ = r.uuid() // OwnerID
            val _ = r.u8() // AttachmentPt
            val _ = r.u32() // ItemFlags
            val _ = r.u32() // GroupMask
            val _ = r.u32() // EveryoneMask
            val _ = r.u32() // NextOwnerMask
            val _ = r.str1() // Name
            val _ = r.str1() // Description
            itemId
        }
    }

    @Test
    fun shedAttachmentsForCrowdDietSkipsHudsAndRespectsRlvaLocks() = runBlocking {
        assertTrue("Point 35 must be a HUD attachment point", AttachmentPoints.isHud(POINT_HUD_CENTER))
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()

        val unlockedItemId = UUID.randomUUID()
        val lockedItemId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val missingItemId = UUID.randomUUID()
        val lockSourceObjectId = UUID.randomUUID()

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(stubHttp(), scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to listOf(
                                    InventoryItem(
                                        id = unlockedItemId,
                                        parentId = objectsId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                    InventoryItem(
                                        id = lockedItemId,
                                        parentId = objectsId,
                                        name = "RLVa Collar",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                    InventoryItem(
                                        id = hudItemId,
                                        parentId = objectsId,
                                        name = "Mesh Body HUD",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                                cofId to emptyList(),
                            ),
                            loaded = setOf(rootId, cofId, objectsId),
                        ),
                    )
                    session.wornAttachmentTracker.recordFallback(unlockedItemId, POINT_SPINE)
                    session.wornAttachmentTracker.recordFallback(lockedItemId, POINT_NECK)
                    session.wornAttachmentTracker.recordFallback(hudItemId, POINT_HUD_CENTER)
                    session.wornAttachmentTracker.recordFallback(missingItemId, POINT_SPINE)

                    // Apply RLVa detach lock on neck slot.
                    session.rlva.enabled = true
                    val _ = session.rlva.processCommand(lockSourceObjectId, "RLVa Collar", "@detach:neck=n")

                    val packetsBefore = sim.packets.size
                    val result = session.shedAttachmentsForCrowdDietResult(
                        listOf(
                            CrowdDietDetachTarget(
                                itemId = unlockedItemId,
                                localId = null,
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                name = "Heavy Wings",
                            ),
                            CrowdDietDetachTarget(
                                itemId = lockedItemId,
                                localId = null,
                                pointId = POINT_NECK,
                                pointLabel = "Neck",
                                name = "RLVa Collar",
                            ),
                            CrowdDietDetachTarget(
                                itemId = hudItemId,
                                localId = null,
                                pointId = POINT_HUD_CENTER,
                                pointLabel = "HUD Center",
                                name = "Mesh Body HUD",
                            ),
                            CrowdDietDetachTarget(
                                itemId = null,
                                localId = 999_123L,
                                pointId = POINT_SPINE,
                                name = "Unknown temporary attachment",
                            ),
                            CrowdDietDetachTarget(
                                itemId = missingItemId,
                                pointId = POINT_SPINE,
                                name = "Missing inventory item",
                            ),
                        ),
                    )

                    assertEquals(setOf(unlockedItemId), result.detachedItemIds)
                    assertTrue(result.detachedLocalIds.isEmpty())
                    assertTrue("Local-only attachment must not send ObjectDetach", sim.packets.drop(packetsBefore).none { it.first == Msg.ObjectDetach })
                    assertEquals(1, result.blockedSlots.size)
                    assertEquals("Neck", result.blockedSlots.single().slotLabel)
                    assertFalse(
                        "Locked item must not be detached",
                        result.detachedItemIds.contains(lockedItemId),
                    )
                    assertFalse(
                        "HUD item must not be detached",
                        result.detachedItemIds.contains(hudItemId),
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotResultWithOnlyRestoreAttachmentIdsRestoresOnlyShedItems() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()

        val shedItemId = UUID.randomUUID()
        val untouchedBaselineItemId = UUID.randomUUID()
        val newlyWornItemId = UUID.randomUUID()

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(stubHttp(), scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to listOf(
                                    InventoryItem(
                                        id = shedItemId,
                                        parentId = objectsId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                    InventoryItem(
                                        id = untouchedBaselineItemId,
                                        parentId = objectsId,
                                        name = "Default Hair",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                    InventoryItem(
                                        id = newlyWornItemId,
                                        parentId = objectsId,
                                        name = "Party Glowstick",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                                cofId to emptyList(),
                            ),
                            loaded = setOf(rootId, cofId, objectsId),
                        ),
                    )

                    // Currently wearing untouchedBaselineItemId + newlyWornItemId (shedItemId was shed).
                    session.wornAttachmentTracker.recordFallback(untouchedBaselineItemId, POINT_SKULL)
                    session.wornAttachmentTracker.recordFallback(newlyWornItemId, 6)

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(shedItemId, untouchedBaselineItemId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = mapOf(
                            WearableType.SHIRT to listOf(
                                WornWearable(
                                    wearableType = WearableType.SHIRT,
                                    itemId = UUID.randomUUID(),
                                    assetId = UUID.randomUUID(),
                                ),
                            ),
                        ),
                        attachmentsByItemId = linkedMapOf(
                            shedItemId to TryOnAttachmentRecord(
                                itemId = shedItemId,
                                name = "Heavy Wings",
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                arcScore = 34_000,
                            ),
                            untouchedBaselineItemId to TryOnAttachmentRecord(
                                itemId = untouchedBaselineItemId,
                                name = "Default Hair",
                                pointId = POINT_SKULL,
                                pointLabel = "Skull",
                                arcScore = 12_000,
                            ),
                        ),
                    )

                    val packetsBefore = sim.packets.size
                    val result = session.revertToTryOnSnapshotResult(
                        snapshot = baseline,
                        onlyRestoreAttachmentIds = setOf(shedItemId),
                    )

                    assertTrue("Crowd Diet restore should succeed", result.isFullRevert)
                    assertEquals(1, result.restoredAttachmentCount)
                    assertEquals(
                        "Crowd Diet restore must NOT detach newly worn items",
                        0,
                        result.detachedAttachmentCount,
                    )
                    assertEquals(
                        "Crowd Diet restore must NOT mutate wearables",
                        0,
                        result.restoredWearableSlotCount,
                    )

                    val newPackets = sim.packets.drop(packetsBefore)
                    val attachedIds = newPackets
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .flatMap { decodeRezMultipleAttachmentsItemIds(it.second) }
                    assertEquals(listOf(shedItemId), attachedIds)

                    val detachPackets = newPackets.filter { it.first == Msg.DetachAttachmentIntoInv || it.first == Msg.ObjectDetach }
                    assertTrue("No detach packet should be sent during Crowd Diet restore", detachPackets.isEmpty())

                    // Selective restore cannot silently succeed for an item absent from its baseline.
                    val omittedFromSnapshot = UUID.randomUUID()
                    val missing = session.revertToTryOnSnapshotResult(
                        snapshot = baseline,
                        onlyRestoreAttachmentIds = setOf(omittedFromSnapshot),
                    )
                    assertFalse(missing.isFullRevert)
                    assertEquals(listOf(omittedFromSnapshot), missing.unresolvedItems.map { it.itemId })
                    assertEquals(0, missing.restoredAttachmentCount)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun shedAttachmentsForCrowdDietSerializesCofRemovalWithSsaBakeAndSchedulesAppearanceSync() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val wingsItemId = UUID.randomUUID()
        val wingsLinkId = UUID.randomUUID()

        val serverCofVersion = AtomicInteger(2)
        val bakeCount = AtomicInteger(0)
        val firstBakeEntered = CompletableDeferred<Unit>()
        val releaseFirstBake = CompletableDeferred<Unit>()
        val secondBakeSignal = TestSignal()
        val deletedLinkIds = CopyOnWriteArrayList<UUID>()
        val timeline = CopyOnWriteArrayList<String>()

        val http = object : Http {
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
                            "InventoryAPIv3" to "https://sim.test/ais",
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                "https://sim.test/ssa-bake" -> {
                    val callNumber = bakeCount.incrementAndGet()
                    timeline += "bake-enter-$callNumber"
                    if (callNumber == 1) {
                        val _ = firstBakeEntered.complete(Unit)
                        releaseFirstBake.await()
                    }
                    timeline += "bake-exit-$callNumber"
                    if (callNumber >= 2) {
                        secondBakeSignal.signal()
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val linkId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    timeline += "cof-delete"
                    deletedLinkIds += linkId
                    val nextVer = serverCofVersion.incrementAndGet()
                    HttpResponse(
                        200,
                        """{"_updated_category_versions":{"$cofId":$nextVer}}""".toByteArray(Charsets.UTF_8),
                    )
                }

                method == "POST" -> post(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs, maxResponseBytes)

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                            seedCapability = "https://sim.test/seed",
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitState(what = "SSA and AISv3 caps") {
                        it["InventoryAPIv3"] != null && it["UpdateAvatarAppearance"] != null
                    }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to listOf(
                                    InventoryItem(
                                        id = wingsItemId,
                                        parentId = objectsId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                                cofId to listOf(
                                    InventoryItem(
                                        id = wingsLinkId,
                                        parentId = cofId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = ViewerSession.AT_LINK,
                                        invType = 6,
                                        flags = 0,
                                        assetId = wingsItemId,
                                    ),
                                ),
                            ),
                            loaded = setOf(rootId, cofId, objectsId),
                        ),
                    )
                    session.wornAttachmentTracker.recordFallback(wingsItemId, POINT_SPINE)

                    // Hold AppearanceBakeCoordinator.mutationMutex with an active SSA bake.
                    val bakeDeferred = async {
                        session.appearanceBakeCoordinator.requestBakeAndAwait(emitBakeState = false)
                    }
                    withTimeout(5_000) { firstBakeEntered.await() }

                    val detachPacketReceived = CompletableDeferred<Unit>()
                    val detachWatcher = launch {
                        sim.inboundPackets.collect { (msgId, _) ->
                            if (msgId == Msg.DetachAttachmentIntoInv) {
                                val _ = detachPacketReceived.complete(Unit)
                            }
                        }
                    }
                    val shedDeferred = async {
                        session.shedAttachmentsForCrowdDietResult(
                            listOf(
                                CrowdDietDetachTarget(
                                    itemId = wingsItemId,
                                    localId = null,
                                    pointId = POINT_SPINE,
                                    pointLabel = "Spine",
                                    name = "Heavy Wings",
                                ),
                            ),
                        )
                    }

                    // Wait until the detach packet is sent, proving shedding reached COF mutation.
                    withTimeout(5_000) { detachPacketReceived.await() }
                    detachWatcher.cancel()
                    assertTrue(
                        "COF link deletion must block while SSA bake holds mutationMutex",
                        deletedLinkIds.isEmpty(),
                    )
                    assertFalse(
                        "Crowd Diet shedding must wait for active SSA bake before finishing COF sync",
                        shedDeferred.isCompleted,
                    )

                    val _ = releaseFirstBake.complete(Unit)
                    assertTrue("Initial SSA bake must succeed", withTimeout(5_000) { bakeDeferred.await() })
                    val result = withTimeout(5_000) { shedDeferred.await() }

                    assertEquals(setOf(wingsItemId), result.detachedItemIds)
                    assertNull(result.failureReason)
                    assertNull(result.failureMessage)
                    assertEquals(listOf(wingsLinkId), deletedLinkIds)

                    // AppearanceBakeCoordinator must schedule an appearance sync after COF deletion.
                    secondBakeSignal.awaitCondition(what = "post-shedding appearance sync") { bakeCount.get() >= 2 }

                    val bakeExitIdx = timeline.indexOf("bake-exit-1")
                    val cofDeleteIdx = timeline.indexOf("cof-delete")
                    val secondBakeIdx = timeline.indexOf("bake-enter-2")
                    assertTrue("COF deletion must happen after first SSA bake exits: $timeline", cofDeleteIdx > bakeExitIdx)
                    assertTrue("Post-shedding appearance sync must happen after COF deletion: $timeline", secondBakeIdx > cofDeleteIdx)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun shedAttachmentsForCrowdDietClearsOptimisticCofRemovalsOnFailureSoSimulatorDetachFallsBack() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val wingsItemId = UUID.randomUUID()
        val wingsLinkId = UUID.randomUUID()
        val selfLocalId = 10L
        val wingsLocalId = 201L
        val wingsFullId = UUID.randomUUID()

        val failDeletes = AtomicBoolean(true)
        val deletedLinkIds = CopyOnWriteArrayList<UUID>()
        val deleteSignal = TestSignal()

        val http = object : Http {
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
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(Charsets.UTF_8),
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
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to wingsLinkId,
                                            "parent_id" to cofId,
                                            "name" to "Heavy Wings",
                                            "type" to ViewerSession.AT_LINK,
                                            "inv_type" to 6,
                                            "asset_id" to wingsItemId,
                                            "flags" to 0,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val linkId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    if (failDeletes.get()) {
                        HttpResponse(403, ByteArray(0))
                    } else {
                        deletedLinkIds += linkId
                        deleteSignal.signal()
                        HttpResponse(200, """{"_updated_category_versions":{"$cofId":3}}""".toByteArray(Charsets.UTF_8))
                    }
                }

                method == "POST" -> post(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs, maxResponseBytes)

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                            seedCapability = "https://sim.test/seed",
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitState(what = "AISv3 and fetch caps") {
                        it["InventoryAPIv3"] != null && it["FetchInventoryDescendents2"] != null
                    }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to listOf(
                                    InventoryItem(
                                        id = wingsItemId,
                                        parentId = objectsId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                                cofId to listOf(
                                    InventoryItem(
                                        id = wingsLinkId,
                                        parentId = cofId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = ViewerSession.AT_LINK,
                                        invType = 6,
                                        flags = 0,
                                        assetId = wingsItemId,
                                    ),
                                ),
                            ),
                            loaded = setOf(rootId, cofId, objectsId),
                        ),
                    )
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = wingsLocalId,
                            fullId = wingsFullId,
                            parentId = selfLocalId,
                            pcode = PCode.PRIM,
                            attachmentPoint = POINT_SPINE,
                            attachItemId = wingsItemId,
                        ),
                    )
                    session.reconcileAttachmentLifecycle()
                    val _ = session.attachmentStateReconciler.onAvatarAppearanceAttachments(
                        attachments = listOf(wingsItemId to POINT_SPINE),
                        scene = session.scene,
                        selfId = session.selfId,
                        expandIds = session::expandAttachmentItemIds,
                    )

                    val result = session.shedAttachmentsForCrowdDietResult(
                        listOf(
                            CrowdDietDetachTarget(
                                itemId = wingsItemId,
                                localId = wingsLocalId,
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                name = "Heavy Wings",
                            ),
                        ),
                    )

                    assertEquals(setOf(wingsItemId), result.detachedItemIds)
                    assertEquals(TryOnRevertFailureReason.COF_SYNC_FAILED, result.failureReason)
                    assertNotNull(result.failureMessage)
                    assertFalse(
                        "Target item optimistic removal marker must be cleared on COF sync failure",
                        session.attachmentStateReconciler.consumeOptimisticCofRemoval(wingsItemId),
                    )
                    assertFalse(
                        "COF link optimistic removal marker must be cleared on COF sync failure",
                        session.attachmentStateReconciler.consumeOptimisticCofRemoval(wingsLinkId),
                    )

                    // Subsequent simulator Detached event must enqueue fallback COF link deletion.
                    failDeletes.set(false)
                    session.onMessage(Received(Msg.KillObject, WireWriter().u8(1).u32(wingsLocalId).toByteArray()))
                    deleteSignal.awaitCondition(what = "fallback COF link deletion after simulator detach") {
                        wingsLinkId in deletedLinkIds
                    }
                    assertEquals(listOf(wingsLinkId), deletedLinkIds)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun shedAttachmentsForCrowdDietClearsOptimisticCofRemovalsWhenCofRemovalThrows() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val wingsItemId = UUID.randomUUID()
        val wingsLinkId = UUID.randomUUID()
        val selfLocalId = 10L
        val wingsLocalId = 202L
        val wingsFullId = UUID.randomUUID()

        val suspendFirstDelete = AtomicBoolean(true)
        val firstDeleteEntered = CompletableDeferred<Unit>()
        val deletedLinkIds = CopyOnWriteArrayList<UUID>()
        val deleteSignal = TestSignal()

        val http = object : Http {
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
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val linkId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    if (suspendFirstDelete.compareAndSet(true, false)) {
                        val _ = firstDeleteEntered.complete(Unit)
                        awaitCancellation()
                    }
                    deletedLinkIds += linkId
                    deleteSignal.signal()
                    HttpResponse(200, """{"_updated_category_versions":{"$cofId":3}}""".toByteArray(Charsets.UTF_8))
                }

                method == "POST" -> post(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs, maxResponseBytes)

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                            seedCapability = "https://sim.test/seed",
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitState(what = "AISv3 cap") { it["InventoryAPIv3"] != null }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to listOf(
                                    InventoryItem(
                                        id = wingsItemId,
                                        parentId = objectsId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                                cofId to listOf(
                                    InventoryItem(
                                        id = wingsLinkId,
                                        parentId = cofId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = ViewerSession.AT_LINK,
                                        invType = 6,
                                        flags = 0,
                                        assetId = wingsItemId,
                                    ),
                                ),
                            ),
                            loaded = setOf(rootId, cofId, objectsId),
                        ),
                    )
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = wingsLocalId,
                            fullId = wingsFullId,
                            parentId = selfLocalId,
                            pcode = PCode.PRIM,
                            attachmentPoint = POINT_SPINE,
                            attachItemId = wingsItemId,
                        ),
                    )
                    session.reconcileAttachmentLifecycle()
                    val _ = session.attachmentStateReconciler.onAvatarAppearanceAttachments(
                        attachments = listOf(wingsItemId to POINT_SPINE),
                        scene = session.scene,
                        selfId = session.selfId,
                        expandIds = session::expandAttachmentItemIds,
                    )

                    val shedJob = launch {
                        val _ = session.shedAttachmentsForCrowdDietResult(
                            listOf(
                                CrowdDietDetachTarget(
                                    itemId = wingsItemId,
                                    localId = wingsLocalId,
                                    pointId = POINT_SPINE,
                                    pointLabel = "Spine",
                                    name = "Heavy Wings",
                                ),
                            ),
                        )
                    }
                    withTimeout(5_000) { firstDeleteEntered.await() }
                    shedJob.cancelAndJoin()

                    assertFalse(
                        "Target item optimistic removal marker must be cleared when removeLinksMatching throws",
                        session.attachmentStateReconciler.consumeOptimisticCofRemoval(wingsItemId),
                    )
                    assertFalse(
                        "COF link optimistic removal marker must be cleared when removeLinksMatching throws",
                        session.attachmentStateReconciler.consumeOptimisticCofRemoval(wingsLinkId),
                    )

                    // Subsequent simulator Detached event must enqueue fallback COF link deletion.
                    session.onMessage(Received(Msg.KillObject, WireWriter().u8(1).u32(wingsLocalId).toByteArray()))
                    deleteSignal.awaitCondition(what = "fallback COF link deletion after cancellation") {
                        wingsLinkId in deletedLinkIds
                    }
                    assertEquals(listOf(wingsLinkId), deletedLinkIds)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun shedAttachmentsForCrowdDietWithoutCofEnqueuesDeferredRemovalsAndSyncsAppearance() = runBlocking {
        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val wingsItemId = UUID.randomUUID()

        val bakeCount = AtomicInteger(0)
        val bakeSignal = TestSignal()

        val http = object : Http {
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
                            "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                "https://sim.test/ssa-bake" -> {
                    val _ = bakeCount.incrementAndGet()
                    bakeSignal.signal()
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = null,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                            seedCapability = "https://sim.test/seed",
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitState(what = "UpdateAvatarAppearance cap") {
                        it["UpdateAvatarAppearance"] != null
                    }
                    assertNull("COF must be absent for this test", session.currentOutfitFolderId())

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to listOf(
                                    InventoryItem(
                                        id = wingsItemId,
                                        parentId = objectsId,
                                        name = "Heavy Wings",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                            ),
                            loaded = setOf(rootId, objectsId),
                        ),
                    )
                    session.wornAttachmentTracker.recordFallback(wingsItemId, POINT_SPINE)

                    val result = session.shedAttachmentsForCrowdDietResult(
                        listOf(
                            CrowdDietDetachTarget(
                                itemId = wingsItemId,
                                localId = null,
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                name = "Heavy Wings",
                            ),
                        ),
                    )

                    assertEquals(setOf(wingsItemId), result.detachedItemIds)
                    assertNull(result.failureReason)
                    assertNull(result.failureMessage)
                    assertTrue(
                        "Detached items must be queued for deferred COF removal when cofId is null",
                        session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                    )
                    assertEquals(
                        setOf(wingsItemId),
                        session.attachmentStateReconciler.drainDeferredCofRemovals(),
                    )
                    bakeSignal.awaitCondition(what = "syncAppearanceToGrid when cofId is null") {
                        bakeCount.get() >= 1
                    }
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotResultSetsItemIdForSharedPointPartialRlvaBlock() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val lockedFolderId = UUID.randomUUID()

        val unlockedItemId = UUID.randomUUID()
        val lockedItemId = UUID.randomUUID()
        val lockSourceObjectId = UUID.randomUUID()

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(stubHttp(), scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(
                                InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                                InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                                InventoryFolder(lockedFolderId, rlvRootId, "LockedGear", -1, 1),
                            ),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to listOf(
                                    InventoryItem(
                                        id = unlockedItemId,
                                        parentId = objectsId,
                                        name = "Unlocked Wings",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                                lockedFolderId to listOf(
                                    InventoryItem(
                                        id = lockedItemId,
                                        parentId = lockedFolderId,
                                        name = "Locked Cape",
                                        description = "",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 0,
                                        assetId = UUID.randomUUID(),
                                    ),
                                ),
                                cofId to emptyList(),
                            ),
                            loaded = setOf(rootId, cofId, objectsId, rlvRootId, lockedFolderId),
                        ),
                    )

                    session.rlva.enabled = true
                    val _ = session.rlva.processCommand(lockSourceObjectId, "RLVa Lock", "@attach:LockedGear=n")

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(unlockedItemId, lockedItemId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = linkedMapOf(
                            unlockedItemId to TryOnAttachmentRecord(
                                itemId = unlockedItemId,
                                name = "Unlocked Wings",
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                arcScore = 35_000,
                            ),
                            lockedItemId to TryOnAttachmentRecord(
                                itemId = lockedItemId,
                                name = "Locked Cape",
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                arcScore = 45_000,
                            ),
                        ),
                    )

                    val packetsBefore = sim.packets.size
                    val result = session.revertToTryOnSnapshotResult(
                        snapshot = baseline,
                        onlyRestoreAttachmentIds = setOf(unlockedItemId, lockedItemId),
                    )

                    assertFalse("Partial RLVa block must not report full revert", result.isFullRevert)
                    assertTrue("Partial RLVa block must report partial revert", result.isPartialRevert)
                    assertEquals(1, result.restoredAttachmentCount)
                    assertEquals(1, result.blockedSlots.size)

                    val blockedSlot = result.blockedSlots.single()
                    assertEquals(lockedItemId, blockedSlot.itemId)
                    assertEquals(POINT_SPINE, blockedSlot.pointId)
                    assertEquals("Spine", blockedSlot.slotLabel)

                    val attachedIds = sim.packets
                        .drop(packetsBefore)
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .flatMap { decodeRezMultipleAttachmentsItemIds(it.second) }
                    assertEquals(listOf(unlockedItemId), attachedIds)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotResultBudgetsPartialFitRestoreAndRecordsLinkAndTargetSkippedIds() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()

        val admittedItemId = UUID.randomUUID()
        val skippedTargetId = UUID.randomUUID()
        val skippedLinkId = UUID.randomUUID()
        val wornIds = List(AttachmentOccupancySnapshot.MAX_ATTACHMENTS - 1) { UUID.randomUUID() }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(stubHttp(), scope)
                val notices = CopyOnWriteArrayList<ViewerNotice>()
                val capNoticeReceived = CompletableDeferred<ViewerNotice.Error>()
                val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.collect { notice ->
                        notices += notice
                        if (notice is ViewerNotice.Error && notice.typedReason is SessionNoticeReason.AttachmentLimitReached) {
                            val _ = capNoticeReceived.complete(notice)
                        }
                    }
                }
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    val wornItems = wornIds.mapIndexed { idx, id ->
                        InventoryItem(
                            id = id,
                            parentId = objectsId,
                            name = "Worn Item $idx",
                            description = "",
                            assetType = 6,
                            invType = 6,
                            flags = 0,
                            assetId = UUID.randomUUID(),
                        )
                    }
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to (
                                    wornItems + listOf(
                                        InventoryItem(
                                            id = admittedItemId,
                                            parentId = objectsId,
                                            name = "Admitted Wings",
                                            description = "",
                                            assetType = 6,
                                            invType = 6,
                                            flags = 0,
                                            assetId = UUID.randomUUID(),
                                        ),
                                        InventoryItem(
                                            id = skippedTargetId,
                                            parentId = objectsId,
                                            name = "Skipped Cape Target",
                                            description = "",
                                            assetType = 6,
                                            invType = 6,
                                            flags = 0,
                                            assetId = UUID.randomUUID(),
                                        ),
                                        InventoryItem(
                                            id = skippedLinkId,
                                            parentId = objectsId,
                                            name = "Skipped Cape Link",
                                            description = "",
                                            assetType = 24,
                                            invType = 6,
                                            flags = 0,
                                            assetId = skippedTargetId,
                                        ),
                                    )
                                    ),
                                cofId to emptyList(),
                            ),
                            loaded = setOf(rootId, cofId, objectsId),
                        ),
                    )

                    for (id in wornIds) {
                        session.wornAttachmentTracker.recordFallback(id, POINT_SKULL)
                    }

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(admittedItemId, skippedTargetId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = linkedMapOf(
                            admittedItemId to TryOnAttachmentRecord(
                                itemId = admittedItemId,
                                name = "Admitted Wings",
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                arcScore = 30_000,
                            ),
                            skippedLinkId to TryOnAttachmentRecord(
                                itemId = skippedLinkId,
                                name = "Skipped Cape Link",
                                pointId = POINT_NECK,
                                pointLabel = "Neck",
                                arcScore = 40_000,
                            ),
                        ),
                    )

                    val packetsBefore = sim.packets.size
                    val result = session.revertToTryOnSnapshotResult(
                        snapshot = baseline,
                        onlyRestoreAttachmentIds = setOf(admittedItemId, skippedLinkId),
                    )

                    assertFalse("Partial-fit restore must not report full revert", result.isFullRevert)
                    assertTrue("Partial-fit restore must report partial revert", result.isPartialRevert)
                    assertEquals(1, result.restoredAttachmentCount)
                    assertTrue(skippedLinkId in result.skippedAttachmentIds)
                    assertTrue(skippedTargetId in result.skippedAttachmentIds)
                    assertFalse(admittedItemId in result.skippedAttachmentIds)
                    assertEquals(
                        "Attachment limit reached (38 / 38). Skipped 1 attachment.",
                        result.attachmentLimitMessage,
                    )

                    val attachedIds = sim.packets
                        .drop(packetsBefore)
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .flatMap { decodeRezMultipleAttachmentsItemIds(it.second) }
                    assertEquals(listOf(admittedItemId), attachedIds)

                    assertNull(
                        "Skipped attachment must not record a fallback attachment point",
                        session.wornAttachmentTracker.fallbackPointId(skippedTargetId),
                    )
                    assertEquals(POINT_SPINE, session.wornAttachmentTracker.fallbackPointId(admittedItemId))

                    val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                    assertTrue("Admitted item should be linked in COF", admittedItemId in cofTargets)
                    assertFalse("Skipped item must not write a phantom COF link", skippedTargetId in cofTargets)

                    val _ = withTimeout(3_000L) { capNoticeReceived.await() }
                    val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                        .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                    assertEquals(1, capNotices.size)
                    assertEquals(result.attachmentLimitMessage, capNotices.single().text)
                } finally {
                    noticeJob.cancelAndJoin()
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotResultSkipsTransmissionAndCofLinksOnZeroFitAtAttachmentCap() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()

        val shedOneId = UUID.randomUUID()
        val shedTwoId = UUID.randomUUID()
        val wornIds = List(AttachmentOccupancySnapshot.MAX_ATTACHMENTS) { UUID.randomUUID() }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(stubHttp(), scope)
                val notices = CopyOnWriteArrayList<ViewerNotice>()
                val capNoticeReceived = CompletableDeferred<ViewerNotice.Error>()
                val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.collect { notice ->
                        notices += notice
                        if (notice is ViewerNotice.Error && notice.typedReason is SessionNoticeReason.AttachmentLimitReached) {
                            val _ = capNoticeReceived.complete(notice)
                        }
                    }
                }
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    val wornItems = wornIds.mapIndexed { idx, id ->
                        InventoryItem(
                            id = id,
                            parentId = objectsId,
                            name = "Worn Item $idx",
                            description = "",
                            assetType = 6,
                            invType = 6,
                            flags = 0,
                            assetId = UUID.randomUUID(),
                        )
                    }
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsId to (
                                    wornItems + listOf(
                                        InventoryItem(
                                            id = shedOneId,
                                            parentId = objectsId,
                                            name = "Shed Wings",
                                            description = "",
                                            assetType = 6,
                                            invType = 6,
                                            flags = 0,
                                            assetId = UUID.randomUUID(),
                                        ),
                                        InventoryItem(
                                            id = shedTwoId,
                                            parentId = objectsId,
                                            name = "Shed Cape",
                                            description = "",
                                            assetType = 6,
                                            invType = 6,
                                            flags = 0,
                                            assetId = UUID.randomUUID(),
                                        ),
                                    )
                                    ),
                                cofId to emptyList(),
                            ),
                            loaded = setOf(rootId, cofId, objectsId),
                        ),
                    )

                    for (id in wornIds) {
                        session.wornAttachmentTracker.recordFallback(id, POINT_SKULL)
                    }

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(shedOneId, shedTwoId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = linkedMapOf(
                            shedOneId to TryOnAttachmentRecord(
                                itemId = shedOneId,
                                name = "Shed Wings",
                                pointId = POINT_SPINE,
                                pointLabel = "Spine",
                                arcScore = 30_000,
                            ),
                            shedTwoId to TryOnAttachmentRecord(
                                itemId = shedTwoId,
                                name = "Shed Cape",
                                pointId = POINT_NECK,
                                pointLabel = "Neck",
                                arcScore = 40_000,
                            ),
                        ),
                    )

                    val packetsBefore = sim.packets.size
                    val result = session.revertToTryOnSnapshotResult(
                        snapshot = baseline,
                        onlyRestoreAttachmentIds = setOf(shedOneId, shedTwoId),
                    )

                    assertFalse("Zero-fit restore must not report full revert", result.isFullRevert)
                    assertTrue("Zero-fit restore must report partial revert", result.isPartialRevert)
                    assertEquals(0, result.restoredAttachmentCount)
                    assertEquals(setOf(shedOneId, shedTwoId), result.skippedAttachmentIds)
                    assertEquals(
                        "Attachment limit reached (38 / 38). Detach an item before adding more attachments.",
                        result.attachmentLimitMessage,
                    )

                    val rezPackets = sim.packets
                        .drop(packetsBefore)
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                    assertTrue("Zero-fit restore must not transmit empty batch attach packets", rezPackets.isEmpty())

                    assertNull(session.wornAttachmentTracker.fallbackPointId(shedOneId))
                    assertNull(session.wornAttachmentTracker.fallbackPointId(shedTwoId))
                    assertTrue(
                        "Zero-fit restore must not write phantom COF links",
                        session.inventory.value.items[cofId].orEmpty().isEmpty(),
                    )

                    val _ = withTimeout(3_000L) { capNoticeReceived.await() }
                    val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                        .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                    assertEquals(1, capNotices.size)
                    assertEquals(result.attachmentLimitMessage, capNotices.single().text)
                } finally {
                    noticeJob.cancelAndJoin()
                    session.logout()
                }
            }
        }
    }
}
