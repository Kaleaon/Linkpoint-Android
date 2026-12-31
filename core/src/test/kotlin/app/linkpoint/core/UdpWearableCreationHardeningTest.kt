package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Behavioral unit tests for hardened UDP wearable creation polling, late reply racing,
 * strict candidate disambiguation, transient fetch error recovery, and no ambiguous resend.
 */
class UdpWearableCreationHardeningTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val bodyPartsId = UUID.fromString("00000000-0000-4000-8000-000000000013")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")

    private inline fun withTestScope(block: (CoroutineScope) -> Unit) {
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            block(scope)
        } finally {
            scope.cancel()
            dispatcher.close()
        }
    }

    private fun buildLogin(sim: FakeSim, secureSessionId: UUID = UUID.randomUUID()): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = secureSessionId.toString(),
        circuitCode = 303,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Test",
        lastName = "Resident",
        regionX = sim.gridX * 256,
        regionY = sim.gridY * 256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun itemToLlsd(item: InventoryItem): Map<String, Any> = mapOf(
        "item_id" to item.id,
        "parent_id" to item.parentId,
        "name" to item.name,
        "type" to item.assetType,
        "inv_type" to item.invType,
        "flags" to item.flags,
        "desc" to item.description,
        "asset_id" to (item.assetId ?: Messages.NULL_UUID),
        "permissions" to mapOf(
            "base_mask" to item.baseMask.toInt(),
            "owner_mask" to item.ownerMask.toInt(),
            "group_mask" to item.groupMask.toInt(),
            "everyone_mask" to item.everyoneMask.toInt(),
            "next_owner_mask" to item.nextOwnerMask.toInt(),
            "creator_id" to item.creatorId,
            "owner_id" to item.ownerId,
        ),
    )

    private fun buildHttp(
        onFetchFolder: (UUID) -> HttpResponse,
    ): Http = object : Http {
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
        ): HttpResponse = when (url) {
            "https://sim.test/seed" -> HttpResponse(
                200,
                Llsd.toXml(
                    mapOf(
                        "FetchInventoryDescendents2" to "https://sim.test/fetch",
                    ),
                ).toByteArray(),
            )

            "https://sim.test/fetch" -> {
                val parsed = Llsd.parseXml(body) as? Map<*, *>
                val reqFolders = (parsed?.get("folders") as? List<*>).orEmpty()
                val requestedId = (reqFolders.firstOrNull() as? Map<*, *>)?.get("folder_id") as? UUID ?: clothingId
                onFetchFolder(requestedId)
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun okFolderResponse(folderId: UUID, items: List<InventoryItem>): HttpResponse = HttpResponse(
        200,
        Llsd.toXml(
            mapOf(
                "folders" to listOf(
                    mapOf(
                        "folder_id" to folderId,
                        "version" to 1,
                        "descendents" to items.size,
                        "categories" to emptyList<Any>(),
                        "items" to items.map(::itemToLlsd),
                    ),
                ),
            ),
        ).toByteArray(),
    )

    @Test
    fun lateUpdateCreateInventoryItemResolvesImmediatelyDuringFallbackPollDelay() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val scheduler = Executors.newSingleThreadScheduledExecutor()
                val fetchCount = AtomicInteger(0)
                val createdId = UUID.randomUUID()
                val http = buildHttp { folderId ->
                    val _ = fetchCount.incrementAndGet()
                    okFolderResponse(folderId, emptyList())
                }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 40L
                    udpInventoryFallbackPollAttempts = 3
                    udpInventoryFallbackPollDelayMs = 2_000L
                    udpInventoryFallbackPollMaxDelayMs = 4_000L
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }

                    val responder = scope.launch {
                        val createPkt = sim.awaitState(what = "Msg.CreateInventoryItem") { f ->
                            f.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                        }
                        val req = parseCreateInventoryItem(createPkt.second)
                        // Inject UpdateCreateInventoryItem after the 40ms initial wait, well inside the 2_000ms fallback poll delay.
                        val _ = scheduler.schedule(
                            {
                                sim.inject(
                                    encodeUpdateCreateInventoryItem(
                                        agentId = sim.agent,
                                        transactionId = req.transactionId,
                                        callbackId = req.callbackId,
                                        item = InventoryItem(
                                            id = createdId,
                                            parentId = req.folderId,
                                            name = req.name,
                                            assetType = req.assetType,
                                            invType = req.invType,
                                            description = req.description,
                                            assetId = null,
                                            flags = req.wearableType,
                                            creatorId = sim.agent,
                                            ownerId = sim.agent,
                                            baseMask = InventoryItem.PERM_ALL,
                                            ownerMask = InventoryItem.PERM_ALL,
                                        ),
                                    ),
                                )
                            },
                            120L,
                            TimeUnit.MILLISECONDS,
                        )
                    }

                    val outcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.PANTS.code,
                        name = "Live BoM Pants 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    responder.join()

                    assertEquals(createdId, outcome.item?.id)
                    assertEquals(0, fetchCount.get())
                    assertEquals(0, outcome.pollAttempts)
                    assertEquals(0, outcome.retriesSent)
                    assertTrue(
                        "Expected late UpdateCreateInventoryItem to wake immediately (< 1000ms) instead of sleeping full 2000ms poll delay, took ${outcome.elapsedMs}ms",
                        outcome.elapsedMs < 1_000L,
                    )
                    assertTrue(session.pendingCreations.isEmpty())
                } finally {
                    val _ = scheduler.shutdownNow()
                    session.logout()
                }
            }
        }
    }

    @Test
    fun folderPollConvergesAfterTransientFetchErrorsWithoutDuplicateCreateAndPreservesErrorOnTimeout() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val fetchCalls = AtomicInteger(0)
                val failAllFetches = AtomicReference(false)
                val pantsId = UUID.randomUUID()
                val http = buildHttp { folderId ->
                    val call = fetchCalls.incrementAndGet()
                    if (failAllFetches.get() || call <= 2) {
                        HttpResponse(503, "Simulator busy".toByteArray())
                    } else {
                        okFolderResponse(
                            folderId,
                            listOf(
                                InventoryItem(
                                    id = pantsId,
                                    parentId = clothingId,
                                    name = "Live BoM Pants 0",
                                    assetType = 5,
                                    invType = 18,
                                    description = "",
                                    assetId = null,
                                    flags = WearableType.PANTS.code,
                                    creatorId = sim.agent,
                                    ownerId = sim.agent,
                                    baseMask = InventoryItem.PERM_ALL,
                                    ownerMask = InventoryItem.PERM_ALL,
                                ),
                            ),
                        )
                    }
                }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 30L
                    udpInventoryFallbackPollAttempts = 4
                    udpInventoryFallbackPollDelayMs = 10L
                    udpInventoryFallbackPollMaxDelayMs = 40L
                    inventoryHttpFetchMaxAttempts = 1
                    inventoryHttpFetchRetryBaseDelayMs = 1L
                    udpFolderFetchTimeoutMs = 20L
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }

                    // Part 1: First 2 folder fetches fail with HTTP 503; 3rd succeeds and converges without resending CreateInventoryItem.
                    val outcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.PANTS.code,
                        name = "Live BoM Pants 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    assertEquals(pantsId, outcome.item?.id)
                    assertEquals(0, outcome.retriesSent)
                    assertEquals(
                        "Transient folder fetch failures must not trigger duplicate CreateInventoryItem sends",
                        1,
                        sim.packets.count { it.first == Msg.CreateInventoryItem },
                    )

                    // Part 2: When all folder fetches fail, createWearableInventoryItemViaUdp surfaces diagnostic context and cause.
                    sim.packets.clear()
                    failAllFetches.set(true)
                    try {
                        val _ = session.saveWearableAsCopy(
                            wearableType = WearableType.PANTS,
                            wearable = LLWearable.createDefault(WearableType.PANTS, "Live BoM Pants 1"),
                            newName = "Live BoM Pants 1",
                            targetFolderId = clothingId,
                        )
                        fail("Expected IOException when wearable creation times out after fetch errors")
                    } catch (e: IOException) {
                        val msg = e.message.orEmpty()
                        assertTrue("Expected wearable name in timeout message: $msg", msg.contains("Live BoM Pants 1"))
                        assertTrue("Expected elapsed wait in timeout message: $msg", msg.contains("waited "))
                        assertTrue("Expected poll count in timeout message: $msg", msg.contains("polls=4"))
                        assertTrue("Expected lastFolderFetchError in timeout message: $msg", msg.contains("lastFolderFetchError="))
                        assertNotNull("Expected sanitized cause from fetchInventoryFolder", e.cause)
                        assertTrue(e.cause?.message.orEmpty().startsWith("Inventory folder fetch failed ("))
                        assertTrue(e.cause?.cause == null)
                        assertTrue("Raw simulator response must not leak", !e.cause?.message.orEmpty().contains("Simulator busy"))
                    }
                    assertEquals(
                        "All-failing folder polls must not blindly resend CreateInventoryItem",
                        1,
                        sim.packets.count { it.first == Msg.CreateInventoryItem },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun strictWearableCandidateMatchingDisambiguatesSharedClothingFolder() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val preExistingPantsId = UUID.randomUUID()
                val newShirtId = UUID.randomUUID()
                val otherPantsId = UUID.randomUUID()
                val wrongInvTypeId = UUID.randomUUID()
                val targetPantsId = UUID.randomUUID()
                val pollStep = AtomicInteger(0)

                val preExistingPants = InventoryItem(
                    id = preExistingPantsId,
                    parentId = clothingId,
                    name = "Live BoM Pants 0",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = null,
                    ownerId = sim.agent,
                    flags = WearableType.PANTS.code,
                )
                val newShirt = InventoryItem(
                    id = newShirtId,
                    parentId = clothingId,
                    name = "Live BoM Shirt 0",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = null,
                    ownerId = sim.agent,
                    flags = WearableType.SHIRT.code,
                )
                val otherPants = InventoryItem(
                    id = otherPantsId,
                    parentId = clothingId,
                    name = "Other Pants",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = null,
                    ownerId = sim.agent,
                    flags = WearableType.PANTS.code,
                )
                val wrongInvType = InventoryItem(
                    id = wrongInvTypeId,
                    parentId = clothingId,
                    name = "Live BoM Pants 0",
                    assetType = 5,
                    invType = 6,
                    description = "",
                    assetId = null,
                    ownerId = sim.agent,
                    flags = WearableType.PANTS.code,
                )
                val targetPants = InventoryItem(
                    id = targetPantsId,
                    parentId = clothingId,
                    name = "Live BoM Pants 0",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = null,
                    ownerId = sim.agent,
                    flags = WearableType.PANTS.code,
                )

                val http = buildHttp { folderId ->
                    val step = pollStep.incrementAndGet()
                    val items = when (step) {
                        // Initial preload before create.
                        1 -> listOf(preExistingPants)

                        // Distractor items only (different wearableType, different name, wrong invType, foreign owner, conflicting slot).
                        2 -> listOf(
                            preExistingPants,
                            newShirt,
                            otherPants,
                            wrongInvType,
                            targetPants.copy(id = UUID.randomUUID(), ownerId = UUID.randomUUID()),
                            targetPants.copy(id = UUID.randomUUID(), flags = WearableType.SHIRT.code),
                        )

                        else -> listOf(preExistingPants, newShirt, otherPants, wrongInvType, targetPants)
                    }
                    okFolderResponse(folderId, items)
                }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 30L
                    udpInventoryFallbackPollAttempts = 4
                    udpInventoryFallbackPollDelayMs = 10L
                    udpInventoryFallbackPollMaxDelayMs = 40L
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }
                    // Preload folder so preExistingPants is in beforeIds.
                    session.fetchInventoryFolder(clothingId, force = true)

                    val created = session.createInventoryItemViaUdp(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.PANTS.code,
                        name = "Live BoM Pants 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    assertEquals(targetPantsId, created?.id)
                    // Same-name/same-slot concurrent creation is ambiguous, not a safe upload target.
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(targetPants, targetPants.copy(id = UUID.randomUUID())),
                            beforeIds = emptySet(),
                            assetType = 5,
                            invType = 18,
                            wearableType = WearableType.PANTS.code,
                            name = targetPants.name,
                            rejectNullItemId = true,
                            folderId = clothingId,
                            ownerId = sim.agent,
                        ),
                    )

                    // Direct checks on shape (wearableType == 0, invType == 18) rejecting non-zero body parts (SKIN = 1).
                    val skinDistractor = InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = bodyPartsId,
                        name = "My Shape",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = null,
                        flags = WearableType.SKIN.code,
                        ownerId = sim.agent,
                    )
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(skinDistractor),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SHAPE.code,
                            name = "My Shape",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = sim.agent,
                        ),
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun emptyFolderSnapshotsDoNotProveCreateFailedOrAuthorizeAnotherTransaction() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val http = buildHttp { folderId -> okFolderResponse(folderId, emptyList()) }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 40L
                    udpInventoryFallbackPollAttempts = 4
                    udpInventoryFallbackPollDelayMs = 15L
                    udpInventoryFallbackPollMaxDelayMs = 40L
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }
                    val outcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.PANTS.code,
                        name = "Unconfirmed Pants",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    assertNull(outcome.item)
                    assertEquals(0, outcome.retriesSent)
                    assertEquals(4, outcome.pollAttempts)
                    assertEquals(1, sim.packets.count { it.first == Msg.CreateInventoryItem })
                    assertTrue(session.pendingCreations.isEmpty())
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun wearableCreateSendsNullTransactionIdWithUniqueCallbackIdsWhileSyntheticCreateKeepsNonNullTx() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val http = buildHttp { folderId -> okFolderResponse(folderId, emptyList()) }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 35L
                    udpInventoryFallbackPollAttempts = 3
                    udpInventoryFallbackPollDelayMs = 10L
                    udpInventoryFallbackPollMaxDelayMs = 30L
                    udpInventoryCreateMaxRetries = 1
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }

                    val skinOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = bodyPartsId,
                        assetType = 13,
                        invType = 18,
                        wearableType = WearableType.SKIN.code,
                        name = "Live BoM Skin 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    assertNull(skinOutcome.item)
                    assertEquals(0, skinOutcome.retriesSent)

                    val secondSkinOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = bodyPartsId,
                        assetType = 13,
                        invType = 18,
                        wearableType = WearableType.SKIN.code,
                        name = "Live BoM Skin 1",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    assertNull(secondSkinOutcome.item)
                    assertEquals(0, secondSkinOutcome.retriesSent)

                    val _ = sim.awaitState(what = "two separate wearable CreateInventoryItem packets") { s ->
                        s.packets.filter { it.first == Msg.CreateInventoryItem }.takeIf { it.size >= 2 }
                    }
                    val wearableCreates = sim.packets
                        .filter { it.first == Msg.CreateInventoryItem }
                        .map { parseCreateInventoryItem(it.second) }
                    assertEquals(2, wearableCreates.size)
                    for (req in wearableCreates) {
                        assertEquals(
                            "New default wearable CreateInventoryItem must send NULL_UUID transactionId",
                            Messages.NULL_UUID,
                            req.transactionId,
                        )
                        assertTrue("Expected non-zero callbackId", req.callbackId != 0L)
                    }
                    assertTrue(
                        "Expected unique callbackIds across separate wearable create requests",
                        wearableCreates[0].callbackId != wearableCreates[1].callbackId,
                    )

                    sim.packets.clear()
                    val noteOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = rootId,
                        assetType = 7,
                        invType = 7,
                        wearableType = 0,
                        name = "New Note",
                        description = "",
                        recordSyntheticItemId = true,
                        rejectNullItemId = false,
                    )
                    assertNull(noteOutcome.item)
                    val noteCreate = parseCreateInventoryItem(
                        sim.packets.first { it.first == Msg.CreateInventoryItem }.second,
                    )
                    assertTrue(
                        "Synthetic item creation must keep a non-null transactionId",
                        noteCreate.transactionId != Messages.NULL_UUID,
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun zeroCallbackAndZeroTransactionDeliveriesCorrelateByFolderAssetTypeAndName() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val fetchCount = AtomicInteger(0)
                val http = buildHttp { folderId ->
                    val _ = fetchCount.incrementAndGet()
                    okFolderResponse(folderId, emptyList())
                }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 500L
                    udpInventoryFallbackPollAttempts = 2
                    udpInventoryFallbackPollDelayMs = 20L
                    udpInventoryFallbackPollMaxDelayMs = 40L
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }

                    // 1. UpdateCreateInventoryItem with callbackId=0 and transactionId=NULL_UUID.
                    val skinItemId = UUID.randomUUID()
                    val responder1 = scope.launch {
                        val pkt = sim.awaitState(what = "Skin Msg.CreateInventoryItem") { f ->
                            f.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                        }
                        val req = parseCreateInventoryItem(pkt.second)
                        assertEquals(Messages.NULL_UUID, req.transactionId)
                        sim.inject(
                            encodeUpdateCreateInventoryItem(
                                agentId = sim.agent,
                                transactionId = Messages.NULL_UUID,
                                callbackId = 0L,
                                item = InventoryItem(
                                    id = skinItemId,
                                    parentId = req.folderId,
                                    name = req.name,
                                    assetType = req.assetType,
                                    invType = req.invType,
                                    description = req.description,
                                    assetId = null,
                                    flags = req.wearableType,
                                    creatorId = sim.agent,
                                    ownerId = sim.agent,
                                    baseMask = InventoryItem.PERM_ALL,
                                    ownerMask = InventoryItem.PERM_ALL,
                                ),
                            ),
                        )
                    }
                    val skinOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = bodyPartsId,
                        assetType = 13,
                        invType = 18,
                        wearableType = WearableType.SKIN.code,
                        name = "Live BoM Skin 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    responder1.join()
                    assertEquals(skinItemId, skinOutcome.item?.id)
                    assertEquals(0, skinOutcome.pollAttempts)
                    assertEquals(0, fetchCount.get())
                    assertTrue(session.pendingCreations.isEmpty())

                    // 2. BulkUpdateInventory with omitted callbackIds and transactionId=NULL_UUID.
                    sim.packets.clear()
                    val shirtItemId = UUID.randomUUID()
                    val responder2 = scope.launch {
                        val pkt = sim.awaitState(what = "Shirt Msg.CreateInventoryItem") { f ->
                            f.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                        }
                        val req = parseCreateInventoryItem(pkt.second)
                        sim.inject(
                            encodeBulkUpdateInventory(
                                agentId = sim.agent,
                                transactionId = Messages.NULL_UUID,
                                items = listOf(
                                    InventoryItem(
                                        id = shirtItemId,
                                        parentId = req.folderId,
                                        name = req.name,
                                        assetType = req.assetType,
                                        invType = req.invType,
                                        description = req.description,
                                        assetId = null,
                                        flags = req.wearableType,
                                        creatorId = sim.agent,
                                        ownerId = sim.agent,
                                        baseMask = InventoryItem.PERM_ALL,
                                        ownerMask = InventoryItem.PERM_ALL,
                                    ),
                                ),
                            ),
                        )
                    }
                    val shirtOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.SHIRT.code,
                        name = "Live BoM Shirt 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    responder2.join()
                    assertEquals(shirtItemId, shirtOutcome.item?.id)
                    assertEquals(0, shirtOutcome.pollAttempts)
                    assertEquals(0, fetchCount.get())
                    assertTrue(session.pendingCreations.isEmpty())

                    // 3. UpdateCreateInventoryItem with callbackId=0 and an unrelated server-generated txId
                    // still resolves via the inventoryDeliveries subscription without polling.
                    sim.packets.clear()
                    val pantsItemId = UUID.randomUUID()
                    val responder3 = scope.launch {
                        val pkt = sim.awaitState(what = "Pants Msg.CreateInventoryItem") { f ->
                            f.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                        }
                        val req = parseCreateInventoryItem(pkt.second)
                        sim.inject(
                            encodeUpdateCreateInventoryItem(
                                agentId = sim.agent,
                                transactionId = UUID.randomUUID(),
                                callbackId = 0L,
                                item = InventoryItem(
                                    id = pantsItemId,
                                    parentId = req.folderId,
                                    name = req.name,
                                    assetType = req.assetType,
                                    invType = req.invType,
                                    description = req.description,
                                    assetId = null,
                                    flags = req.wearableType,
                                    creatorId = sim.agent,
                                    ownerId = sim.agent,
                                    baseMask = InventoryItem.PERM_ALL,
                                    ownerMask = InventoryItem.PERM_ALL,
                                ),
                            ),
                        )
                    }
                    val pantsOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.PANTS.code,
                        name = "Live BoM Pants 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    responder3.join()
                    assertEquals(pantsItemId, pantsOutcome.item?.id)
                    assertEquals(0, pantsOutcome.pollAttempts)
                    assertEquals(0, fetchCount.get())
                    assertTrue(session.pendingCreations.isEmpty())
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun missingFlagsAndOmittedInvTypeFolderFetchFallbackAndTieredCandidateMatching() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val exactFlagDistractorId = UUID.randomUUID()
                val missingFlagSkinId = UUID.randomUUID()
                val http = buildHttp { folderId ->
                    // Simulator omits wearable flags (flags=0) on the newly created Skin while another
                    // skin in the same folder carries exact flags=SKIN.
                    okFolderResponse(
                        folderId,
                        listOf(
                            InventoryItem(
                                id = exactFlagDistractorId,
                                parentId = bodyPartsId,
                                name = "Other Skin",
                                assetType = 13,
                                invType = 18,
                                description = "",
                                assetId = null,
                                flags = WearableType.SKIN.code,
                            ),
                            InventoryItem(
                                id = missingFlagSkinId,
                                parentId = bodyPartsId,
                                name = "Live BoM Skin 0",
                                assetType = 13,
                                invType = 18,
                                description = "",
                                assetId = null,
                                flags = 0,
                            ),
                        ),
                    )
                }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 30L
                    udpInventoryFallbackPollAttempts = 3
                    udpInventoryFallbackPollDelayMs = 10L
                    udpInventoryFallbackPollMaxDelayMs = 30L
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }

                    val outcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = bodyPartsId,
                        assetType = 13,
                        invType = 18,
                        wearableType = WearableType.SKIN.code,
                        name = "Live BoM Skin 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    assertEquals(missingFlagSkinId, outcome.item?.id)

                    // Direct tiered matching checks:
                    val exactSkin = InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = bodyPartsId,
                        name = "Live BoM Skin 0",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = null,
                        flags = WearableType.SKIN.code,
                    )
                    val missingFlagsSkin = exactSkin.copy(id = UUID.randomUUID(), flags = 0)
                    val omittedInvTypeSkin = exactSkin.copy(id = UUID.randomUUID(), invType = -1, flags = 0)
                    val nullIdSkin = exactSkin.copy(id = Messages.NULL_UUID)

                    // Tier 1 exact match beats Tier 2 missing-flag item when both are present.
                    assertEquals(
                        exactSkin.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(missingFlagsSkin, exactSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                        )?.id,
                    )

                    // Tier 3 allows omitted inv_type (-1) + omitted flags (0) when assetType and name match.
                    assertEquals(
                        omittedInvTypeSkin.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(nullIdSkin, omittedInvTypeSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                        )?.id,
                    )

                    // Rejects null item ID and beforeIds even in fallback tiers.
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(nullIdSkin, omittedInvTypeSkin),
                            beforeIds = setOf(omittedInvTypeSkin.id),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                        ),
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun constrainedWearableTieredMatchingEnforcesFolderOwnerAndAmbiguityGuards() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val http = buildHttp { folderId -> okFolderResponse(folderId, emptyList()) }
                val session = createTestViewerSession(http = http, scope = scope)
                try {
                    val agentId = sim.agent
                    val foreignOwnerId = UUID.randomUUID()
                    val wrongFolderId = UUID.randomUUID()

                    val exactSkin = InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = bodyPartsId,
                        name = "Live BoM Skin 0",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = null,
                        flags = WearableType.SKIN.code,
                        ownerId = agentId,
                    )
                    val omittedFlagsSkin = exactSkin.copy(id = UUID.randomUUID(), flags = 0)
                    val omittedInvTypeExactFlagSkin = exactSkin.copy(id = UUID.randomUUID(), invType = -1)
                    val omittedInvTypeOmittedFlagsSkin = exactSkin.copy(id = UUID.randomUUID(), invType = 0, flags = 0)
                    val omittedOwnerSkin = omittedFlagsSkin.copy(id = UUID.randomUUID(), ownerId = Messages.NULL_UUID)
                    val omittedParentSkin = omittedFlagsSkin.copy(id = UUID.randomUUID(), parentId = Messages.NULL_UUID)
                    val foreignOwnerSkin = exactSkin.copy(id = UUID.randomUUID(), ownerId = foreignOwnerId)
                    val wrongFolderSkin = exactSkin.copy(id = UUID.randomUUID(), parentId = wrongFolderId)
                    val conflictingSlotSkin = exactSkin.copy(id = UUID.randomUUID(), flags = WearableType.HAIR.code)

                    // Tier 2: omitted flags (0) succeeds with folderId and ownerId set.
                    assertEquals(
                        omittedFlagsSkin.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(conflictingSlotSkin, omittedFlagsSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        )?.id,
                    )

                    // Tier 3: omitted invType (<= 0) with exact flags and omitted flags succeeds with folderId and ownerId set.
                    assertEquals(
                        omittedInvTypeExactFlagSkin.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(omittedInvTypeOmittedFlagsSkin, omittedInvTypeExactFlagSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        )?.id,
                    )
                    assertEquals(
                        omittedInvTypeOmittedFlagsSkin.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(omittedInvTypeOmittedFlagsSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        )?.id,
                    )

                    // Omitted ownerId (NULL_UUID) and omitted parentId (NULL_UUID) are accepted as omitted metadata.
                    assertEquals(
                        omittedOwnerSkin.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(omittedOwnerSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        )?.id,
                    )
                    assertEquals(
                        omittedParentSkin.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(omittedParentSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        )?.id,
                    )

                    // Explicit foreign ownerId and explicit wrong folderId are rejected across all tiers.
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(
                                foreignOwnerSkin,
                                foreignOwnerSkin.copy(id = UUID.randomUUID(), flags = 0),
                                foreignOwnerSkin.copy(id = UUID.randomUUID(), invType = -1, flags = 0),
                            ),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        ),
                    )
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(
                                wrongFolderSkin,
                                wrongFolderSkin.copy(id = UUID.randomUUID(), flags = 0),
                                wrongFolderSkin.copy(id = UUID.randomUUID(), invType = -1, flags = 0),
                            ),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        ),
                    )

                    // Blank name is rejected for constrained wearable lookups.
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(exactSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "   ",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        ),
                    )

                    // Duplicate-candidate ambiguity in Tier 1 returns null immediately without falling through to Tier 2.
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(exactSkin, exactSkin.copy(id = UUID.randomUUID()), omittedFlagsSkin),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        ),
                    )

                    // Duplicate-candidate ambiguity in Tier 2 returns null immediately without falling through to Tier 3.
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(
                                omittedFlagsSkin,
                                omittedFlagsSkin.copy(id = UUID.randomUUID()),
                                omittedInvTypeExactFlagSkin,
                            ),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        ),
                    )

                    // Duplicate-candidate ambiguity in Tier 3 returns null.
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(
                                omittedInvTypeOmittedFlagsSkin,
                                omittedInvTypeOmittedFlagsSkin.copy(id = UUID.randomUUID()),
                            ),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SKIN.code,
                            name = "Live BoM Skin 0",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        ),
                    )

                    // WearableType.SHAPE (flag 0) still rejects non-zero wearable flags in Tier 3 (invType <= 0).
                    val omittedInvTypeNonZeroSlot = exactSkin.copy(
                        id = UUID.randomUUID(),
                        name = "My Shape",
                        invType = -1,
                        flags = WearableType.SKIN.code,
                    )
                    val omittedInvTypeShape = exactSkin.copy(
                        id = UUID.randomUUID(),
                        name = "My Shape",
                        invType = -1,
                        flags = WearableType.SHAPE.code,
                    )
                    assertNull(
                        session.matchCreatedInventoryCandidate(
                            items = listOf(omittedInvTypeNonZeroSlot),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SHAPE.code,
                            name = "My Shape",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        ),
                    )
                    assertEquals(
                        omittedInvTypeShape.id,
                        session.matchCreatedInventoryCandidate(
                            items = listOf(omittedInvTypeNonZeroSlot, omittedInvTypeShape),
                            beforeIds = emptySet(),
                            assetType = 13,
                            invType = 18,
                            wearableType = WearableType.SHAPE.code,
                            name = "My Shape",
                            rejectNullItemId = true,
                            folderId = bodyPartsId,
                            ownerId = agentId,
                        )?.id,
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun staleFolderInvalidationAndTimeoutContextReportFolderCandidatesDeliveriesAndTransport() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val preExistingSkinId = UUID.randomUUID()
                val distractorSkinId = UUID.randomUUID()
                val fetchStep = AtomicInteger(0)
                val preExistingSkin = InventoryItem(
                    id = preExistingSkinId,
                    parentId = bodyPartsId,
                    name = "Live BoM Skin 0",
                    assetType = 13,
                    invType = 18,
                    description = "",
                    assetId = null,
                    flags = WearableType.SKIN.code,
                )
                val distractorSkin = InventoryItem(
                    id = distractorSkinId,
                    parentId = bodyPartsId,
                    name = "Unrelated Skin",
                    assetType = 13,
                    invType = 18,
                    description = "",
                    assetId = null,
                    flags = WearableType.SKIN.code,
                )
                val http = buildHttp { folderId ->
                    val step = fetchStep.incrementAndGet()
                    val items = if (step == 1) {
                        listOf(preExistingSkin)
                    } else {
                        listOf(preExistingSkin, distractorSkin)
                    }
                    okFolderResponse(folderId, items)
                }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 40L
                    udpInventoryFallbackPollAttempts = 2
                    udpInventoryFallbackPollDelayMs = 15L
                    udpInventoryFallbackPollMaxDelayMs = 30L
                    udpInventoryCreateMaxRetries = 0
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }
                    // Preload folder so preExistingSkin is in beforeIds and folder is marked loaded.
                    session.fetchInventoryFolder(bodyPartsId, force = true)
                    assertTrue(bodyPartsId in session.inventory.value.loaded)

                    val deliveryInjector = scope.launch {
                        val _ = sim.awaitState(what = "Msg.CreateInventoryItem") { f ->
                            f.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                        }
                        // Inject an unrelated live delivery event during creation.
                        sim.inject(
                            encodeUpdateCreateInventoryItem(
                                agentId = sim.agent,
                                transactionId = UUID.randomUUID(),
                                callbackId = 999_999L,
                                item = InventoryItem(
                                    id = UUID.randomUUID(),
                                    parentId = clothingId,
                                    name = "Unrelated Hat",
                                    assetType = 5,
                                    invType = 18,
                                    description = "",
                                    assetId = null,
                                    flags = WearableType.SHIRT.code,
                                ),
                            ),
                        )
                    }

                    val outcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = bodyPartsId,
                        assetType = 13,
                        invType = 18,
                        wearableType = WearableType.SKIN.code,
                        name = "Live BoM Skin 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    deliveryInjector.join()

                    assertNull(outcome.item)
                    assertEquals(2, outcome.pollAttempts)
                    assertEquals(2, outcome.targetFolderItemCount)
                    assertEquals(1, outcome.filteredCandidateCount)
                    assertTrue("Expected at least 1 observed delivery event", outcome.observedDeliveryEvents >= 1)
                    assertEquals("FetchInventoryDescendents2", outcome.fetchTransport)

                    val ctx = outcome.formatTimeoutContext()
                    assertTrue("Expected folderItems in timeout context: $ctx", ctx.contains("folderItems=2"))
                    assertTrue("Expected candidates in timeout context: $ctx", ctx.contains("candidates=1"))
                    assertTrue("Expected deliveryEvents in timeout context: $ctx", ctx.contains("deliveryEvents="))
                    assertTrue(
                        "Expected fetchTransport in timeout context: $ctx",
                        ctx.contains("fetchTransport=FetchInventoryDescendents2"),
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun sixConcurrentSessionsCreateWearablesDeterministicallyWithoutCrossSessionInterference() = runBlocking {
        val dispatcher = Executors.newFixedThreadPool(6).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val sims = List(6) { FakeSim() }
        val sessions = List(6) { idx ->
            val http = buildHttp { folderId -> okFolderResponse(folderId, emptyList()) }
            createTestViewerSession(http = http, scope = scope).apply {
                udpInventoryCreateTimeoutMs = 2_000L
                udpInventoryFallbackPollAttempts = 2
                udpInventoryFallbackPollDelayMs = 25L
                udpInventoryFallbackPollMaxDelayMs = 50L
            }
        }
        try {
            val results = (0 until 6).map { idx ->
                scope.async {
                    val sim = sims[idx]
                    val session = sessions[idx]
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap $idx") {
                        it["FetchInventoryDescendents2"]
                    }

                    val expectedSkinId = UUID.randomUUID()
                    val expectedShirtId = UUID.randomUUID()

                    val responder = scope.launch {
                        val skinPkt = sim.awaitState(what = "Skin CreateInventoryItem $idx") { f ->
                            f.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                        }
                        val skinReq = parseCreateInventoryItem(skinPkt.second)
                        // Vary OpenSim wire quirks across accounts: callbackId=0 + server-generated txId + omitted parentId.
                        sim.inject(
                            encodeUpdateCreateInventoryItem(
                                agentId = sim.agent,
                                transactionId = UUID.randomUUID(),
                                callbackId = 0L,
                                item = InventoryItem(
                                    id = expectedSkinId,
                                    parentId = if (idx % 2 == 0) Messages.NULL_UUID else skinReq.folderId,
                                    name = skinReq.name,
                                    assetType = skinReq.assetType,
                                    invType = skinReq.invType,
                                    description = skinReq.description,
                                    assetId = null,
                                    flags = skinReq.wearableType,
                                    creatorId = sim.agent,
                                    ownerId = sim.agent,
                                    baseMask = InventoryItem.PERM_ALL,
                                    ownerMask = InventoryItem.PERM_ALL,
                                ),
                            ),
                        )

                        val shirtPkt = sim.awaitState(what = "Shirt CreateInventoryItem $idx") { f ->
                            f.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(1)
                        }
                        val shirtReq = parseCreateInventoryItem(shirtPkt.second)
                        sim.inject(
                            encodeBulkUpdateInventory(
                                agentId = sim.agent,
                                transactionId = Messages.NULL_UUID,
                                items = listOf(
                                    InventoryItem(
                                        id = expectedShirtId,
                                        parentId = shirtReq.folderId,
                                        name = shirtReq.name,
                                        assetType = shirtReq.assetType,
                                        invType = shirtReq.invType,
                                        description = shirtReq.description,
                                        assetId = null,
                                        flags = shirtReq.wearableType,
                                        creatorId = sim.agent,
                                        ownerId = sim.agent,
                                        baseMask = InventoryItem.PERM_ALL,
                                        ownerMask = InventoryItem.PERM_ALL,
                                    ),
                                ),
                            ),
                        )
                    }

                    val skinOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = bodyPartsId,
                        assetType = 13,
                        invType = 18,
                        wearableType = WearableType.SKIN.code,
                        name = "Live BoM Skin 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    val shirtOutcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.SHIRT.code,
                        name = "Live BoM Shirt 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    responder.join()
                    Triple(
                        Pair(expectedSkinId, skinOutcome),
                        Pair(expectedShirtId, shirtOutcome),
                        session.pendingCreations.isEmpty(),
                    )
                }
            }.awaitAll()

            for ((idx, triple) in results.withIndex()) {
                val (skinPair, shirtPair, pendingEmpty) = triple
                assertEquals("Account $idx skin ID mismatch", skinPair.first, skinPair.second.item?.id)
                assertEquals("Account $idx skin should resolve without fallback polls", 0, skinPair.second.pollAttempts)
                assertEquals("Account $idx shirt ID mismatch", shirtPair.first, shirtPair.second.item?.id)
                assertEquals("Account $idx shirt should resolve without fallback polls", 0, shirtPair.second.pollAttempts)
                assertTrue("Account $idx pendingCreations should be empty", pendingEmpty)
            }
        } finally {
            for (session in sessions) {
                session.logout()
            }
            for (sim in sims) {
                sim.close()
            }
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun backgroundInventoryStateUpdateWakesFallbackWaitImmediately() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val scheduler = Executors.newSingleThreadScheduledExecutor()
                val fetchCount = AtomicInteger(0)
                val createdId = UUID.randomUUID()
                val http = buildHttp { folderId ->
                    val _ = fetchCount.incrementAndGet()
                    okFolderResponse(folderId, emptyList())
                }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 40L
                    udpInventoryFallbackPollAttempts = 3
                    udpInventoryFallbackPollDelayMs = 2_000L
                    udpInventoryFallbackPollMaxDelayMs = 4_000L
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }

                    val updater = scope.launch {
                        val createPkt = sim.awaitState(what = "Msg.CreateInventoryItem") { f ->
                            f.packets.firstOrNull { it.first == Msg.CreateInventoryItem }
                        }
                        val req = parseCreateInventoryItem(createPkt.second)
                        val _ = scheduler.schedule(
                            {
                                session.applyFetchedInventoryBatchForTest(
                                    folderUpdates = emptyList(),
                                    newItems = mapOf(
                                        req.folderId to listOf(
                                            InventoryItem(
                                                id = createdId,
                                                parentId = req.folderId,
                                                name = req.name,
                                                assetType = req.assetType,
                                                invType = req.invType,
                                                description = req.description,
                                                assetId = null,
                                                flags = req.wearableType,
                                                creatorId = sim.agent,
                                                ownerId = sim.agent,
                                                baseMask = InventoryItem.PERM_ALL,
                                                ownerMask = InventoryItem.PERM_ALL,
                                            ),
                                        ),
                                    ),
                                    refreshedParents = setOf(req.folderId),
                                )
                            },
                            120L,
                            TimeUnit.MILLISECONDS,
                        )
                    }

                    val outcome = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = bodyPartsId,
                        assetType = 13,
                        invType = 18,
                        wearableType = WearableType.SKIN.code,
                        name = "Live BoM Skin 0",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    updater.join()

                    assertEquals(createdId, outcome.item?.id)
                    assertEquals(0, fetchCount.get())
                    assertEquals(0, outcome.pollAttempts)
                    assertTrue(
                        "Expected background _inventory update to wake immediately (< 1000ms), took ${outcome.elapsedMs}ms",
                        outcome.elapsedMs < 1_000L,
                    )
                    assertTrue(session.pendingCreations.isEmpty())
                } finally {
                    val _ = scheduler.shutdownNow()
                    session.logout()
                }
            }
        }
    }
}
