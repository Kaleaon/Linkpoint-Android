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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Behavioral unit tests for hardened UDP wearable creation polling, late reply racing,
 * strict candidate disambiguation, transient fetch error recovery, and single idempotent retry.
 */
class UdpWearableCreationHardeningTest {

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
                        assertNotNull("Expected preserved cause from fetchInventoryFolder", e.cause)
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
                    flags = WearableType.PANTS.code,
                )

                val http = buildHttp { folderId ->
                    val step = pollStep.incrementAndGet()
                    val items = when (step) {
                        // Initial preload before create.
                        1 -> listOf(preExistingPants)

                        // Distractor items only (different wearableType, different name, wrong invType).
                        2 -> listOf(preExistingPants, newShirt, otherPants, wrongInvType)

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
                        ),
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun singleIdempotentRetrySendsAtMostOneRetryAfterFolderConfirmsAbsence() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { scope ->
                val http = buildHttp { folderId -> okFolderResponse(folderId, emptyList()) }
                val session = createTestViewerSession(http = http, scope = scope).apply {
                    udpInventoryCreateTimeoutMs = 40L
                    udpInventoryFallbackPollAttempts = 4
                    udpInventoryFallbackPollDelayMs = 15L
                    udpInventoryFallbackPollMaxDelayMs = 40L
                    udpInventoryCreateMaxRetries = 1
                }
                try {
                    session.connect(buildLogin(sim))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                        it["FetchInventoryDescendents2"]
                    }

                    // Part 1: Drop 1st CreateInventoryItem; reply to 2nd (the single retry) with UpdateCreateInventoryItem.
                    val retryItemId = UUID.randomUUID()
                    val responder = scope.launch {
                        val secondPkt = sim.awaitState(what = "2nd Msg.CreateInventoryItem") { f ->
                            f.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(1)
                        }
                        val req = parseCreateInventoryItem(secondPkt.second)
                        sim.inject(
                            encodeUpdateCreateInventoryItem(
                                agentId = sim.agent,
                                transactionId = req.transactionId,
                                callbackId = req.callbackId,
                                item = InventoryItem(
                                    id = retryItemId,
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

                    val retrySuccess = session.createInventoryItemViaUdpWithDiagnostics(
                        circuit = session.circuit!!,
                        folderId = clothingId,
                        assetType = 5,
                        invType = 18,
                        wearableType = WearableType.PANTS.code,
                        name = "Retried Pants",
                        description = "",
                        recordSyntheticItemId = false,
                        rejectNullItemId = true,
                    )
                    responder.join()

                    assertEquals(retryItemId, retrySuccess.item?.id)
                    assertEquals(1, retrySuccess.retriesSent)
                    assertEquals(2, sim.packets.count { it.first == Msg.CreateInventoryItem })
                    assertTrue(session.pendingCreations.isEmpty())

                    // Part 2: When both initial and retried requests are dropped, at most 1 retry (2 sends total) occurs.
                    sim.packets.clear()
                    val retryTimeout = session.createInventoryItemViaUdpWithDiagnostics(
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

                    assertNull(retryTimeout.item)
                    assertEquals(1, retryTimeout.retriesSent)
                    assertEquals(4, retryTimeout.pollAttempts)
                    assertEquals(2, sim.packets.count { it.first == Msg.CreateInventoryItem })
                    assertTrue(session.pendingCreations.isEmpty())
                } finally {
                    session.logout()
                }
            }
        }
    }
}
