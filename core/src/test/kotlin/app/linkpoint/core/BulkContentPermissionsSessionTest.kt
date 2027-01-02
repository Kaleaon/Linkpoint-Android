package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.BulkContentAssetType
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class BulkContentPermissionsSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    /**
     * Advances virtual time until [deferred] completes, coordinating with [progressSignal]
     * (and [Deferred.onJoin]) so virtual-time advances do not race asynchronous work on real
     * IO threads (such as `Circuit.flushPendingSends()`). The short `onTimeout` branch in
     * `select` guards against the narrow cross-thread preemption window between `onProgress`
     * returning on the IO thread and `delay(packetDelayMs)` registering on [scheduler].
     */
    private suspend fun advanceVirtualTimeUntilComplete(
        scheduler: TestCoroutineScheduler,
        deferred: Deferred<*>,
        progressSignal: Channel<Unit>,
    ) {
        withTimeout(DEFAULT_AWAIT_TIMEOUT_MS) {
            while (!deferred.isCompleted) {
                scheduler.advanceTimeBy(100L)
                scheduler.runCurrent()
                if (deferred.isCompleted) break
                select<Unit> {
                    deferred.onJoin {}
                    progressSignal.onReceive {}
                    onTimeout(25L) {}
                }
            }
            scheduler.runCurrent()
        }
    }

    private fun stubHttp(): Http = object : Http {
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

    private fun login(sim: FakeSim): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Bulk",
        lastName = "Builder",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        inventorySkeleton = emptyList(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private data class ParsedUpdateTaskInventory(
        val localId: Long,
        val itemId: UUID,
        val groupMask: Long,
        val everyoneMask: Long,
        val nextOwnerMask: Long,
    )

    private fun parseUpdateTaskInventory(body: ByteArray): ParsedUpdateTaskInventory {
        val r = WireReader(body)
        val _ = r.uuid() // agentId
        val _ = r.uuid() // sessionId
        val localId = r.u32()
        val _ = r.u8() // key
        val itemId = r.uuid()
        val _ = r.uuid() // parentId
        val _ = r.uuid() // creatorId
        val _ = r.uuid() // ownerId
        val _ = r.uuid() // groupId
        val _ = r.u32() // baseMask
        val _ = r.u32() // ownerMask
        val groupMask = r.u32()
        val everyoneMask = r.u32()
        val nextOwnerMask = r.u32()
        return ParsedUpdateTaskInventory(
            localId = localId,
            itemId = itemId,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            nextOwnerMask = nextOwnerMask,
        )
    }

    private fun parseRequestTaskInventoryLocalId(body: ByteArray): Long {
        val r = WireReader(body)
        val _ = r.uuid()
        val _ = r.uuid()
        return r.u32()
    }

    private fun parseObjectSelectLocalIds(body: ByteArray): List<Long> {
        val r = WireReader(body)
        val _ = r.uuid()
        val _ = r.uuid()
        val count = r.u8()
        return List(count) { r.u32() }
    }

    private fun sampleItem(
        parentId: UUID,
        name: String,
        assetType: Int,
        ownerId: UUID,
        creatorId: UUID? = ownerId,
        assetId: UUID? = UUID.randomUUID(),
        baseMask: Long = ObjectPermissionsLogic.PERM_ALL,
        ownerMask: Long = ObjectPermissionsLogic.PERM_ALL,
        nextOwnerMask: Long = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
    ): TaskInventoryItem = TaskInventoryItem(
        itemId = UUID.randomUUID(),
        parentId = parentId,
        creatorId = creatorId,
        assetId = assetId,
        name = name,
        description = "",
        assetType = assetType,
        invType = assetType,
        ownerId = ownerId,
        baseMask = baseMask,
        ownerMask = ownerMask,
        groupMask = groupMask,
        everyoneMask = everyoneMask,
        nextOwnerMask = nextOwnerMask,
    )

    @Test
    fun bulkUpdateTraversesLinksetSkipsNonModifiablePrimsClampsMasksAndSchedulesRefresh() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                val childModId = UUID.randomUUID()
                val childReadOnlyId = UUID.randomUUID()
                val rootPrim = SimObject(localId = 100L, fullId = rootId, parentId = 0L)
                val childModPrim = SimObject(localId = 101L, fullId = childModId, parentId = 100L)
                val childReadOnlyPrim = SimObject(localId = 102L, fullId = childReadOnlyId, parentId = 100L)
                session.scene.putObject(rootPrim)
                session.scene.putObject(childModPrim)
                session.scene.putObject(childReadOnlyPrim)

                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "Vendor Booth",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                session.objectPropertiesBacking[childModId] = ObjectInspectInfo(
                    objectId = childModId,
                    name = "Display Panel",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                session.objectPropertiesBacking[childReadOnlyId] = ObjectInspectInfo(
                    objectId = childReadOnlyId,
                    name = "Locked Trim",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_COPY, // no modify
                )

                val rootScript = sampleItem(rootId, "Main.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val rootTexture = sampleItem(rootId, "Logo", BulkContentAssetType.TEXTURE.assetTypeCode, sim.agent)
                val childScript = sampleItem(childModId, "Panel.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val childNoModScript = sampleItem(
                    childModId,
                    "ThirdParty.lsl",
                    BulkContentAssetType.SCRIPT.assetTypeCode,
                    sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_COPY, // no modify
                    nextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                )
                val lockedPrimScript = sampleItem(childReadOnlyId, "Locked.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)

                session.putTaskInventoryState(rootId, TaskInventoryLoadState.Loaded(listOf(rootScript, rootTexture)))
                session.putTaskInventoryState(childModId, TaskInventoryLoadState.Loaded(listOf(childScript, childNoModScript)))
                session.putTaskInventoryState(childReadOnlyId, TaskInventoryLoadState.Loaded(listOf(lockedPrimScript)))

                val progressSnapshots = mutableListOf<BulkContentPermissionsProgress>()
                val result = session.bulkUpdateTaskInventoryPermissions(
                    selectedLocalId = childModPrim.localId,
                    includeLinkset = true,
                    assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                    desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                    shareWithGroup = true,
                    allowEveryoneCopy = true,
                    packetDelayMs = 0L,
                    onProgress = { progressSnapshots += it },
                )

                assertEquals(2, result.traversedPrims)
                assertEquals(1, result.skippedPrims)
                assertEquals(2, result.updatedItems)
                assertEquals(1, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)
                assertTrue(progressSnapshots.isNotEmpty())

                val _ = sim.awaitState(what = "2 UpdateTaskInventory packets received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 2) updates else null
                }
                val parsed = sim.packets
                    .filter { it.first == Msg.UpdateTaskInventory }
                    .map { parseUpdateTaskInventory(it.second) }
                assertEquals(2, parsed.size)
                assertEquals(setOf(rootScript.itemId, childScript.itemId), parsed.map { it.itemId }.toSet())
                for (pkt in parsed) {
                    assertEquals(ObjectPermissionsLogic.GROUP_SHARE_MASK, pkt.groupMask)
                    assertEquals(ObjectPermissionsLogic.PERM_COPY, pkt.everyoneMask)
                    assertEquals(ObjectPermissionsLogic.PERM_COPY, pkt.nextOwnerMask)
                }

                // Advance virtual time to fire scheduled task inventory refreshes for both updated prims
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                val _ = sim.awaitState(what = "RequestTaskInventory refreshes received") { f ->
                    val reqs = f.packets.filter { it.first == Msg.RequestTaskInventory }
                    if (reqs.size >= 2) reqs else null
                }
                val refreshedLocalIds = sim.packets
                    .filter { it.first == Msg.RequestTaskInventory }
                    .map { parseRequestTaskInventoryLocalId(it.second) }
                    .toSet()
                assertEquals(setOf(rootPrim.localId, childModPrim.localId), refreshedLocalIds)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateFiltersAllElevenFirestormAssetTypesAndEnforcesSettingsCopy() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val primId = UUID.randomUUID()
                val prim = SimObject(localId = 200L, fullId = primId, parentId = 0L)
                session.scene.putObject(prim)
                session.objectPropertiesBacking[primId] = ObjectInspectInfo(
                    objectId = primId,
                    name = "AllTypesPrim",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val allItems = BulkContentAssetType.entries.map { type ->
                    sampleItem(primId, "Item_${type.name}", type.assetTypeCode, sim.agent)
                }
                val unsupportedCallingCard = sampleItem(primId, "Card", 2, sim.agent)
                session.putTaskInventoryState(primId, TaskInventoryLoadState.Loaded(allItems + unsupportedCallingCard))

                val result = session.bulkUpdateTaskInventoryPermissions(
                    selectedLocalId = prim.localId,
                    includeLinkset = false,
                    assetTypes = BulkContentAssetType.ALL_CODES,
                    desiredNextOwnerMask = ObjectPermissionsLogic.PERM_TRANSFER,
                    shareWithGroup = false,
                    allowEveryoneCopy = false,
                    packetDelayMs = 0L,
                )

                assertEquals(11, result.updatedItems)
                assertEquals(0, result.skippedItems)

                val _ = sim.awaitState(what = "11 UpdateTaskInventory packets received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 11) updates else null
                }
                val parsedById = sim.packets
                    .filter { it.first == Msg.UpdateTaskInventory }
                    .map { parseUpdateTaskInventory(it.second) }
                    .associateBy { it.itemId }
                assertEquals(11, parsedById.size)
                assertFalse(unsupportedCallingCard.itemId in parsedById)

                val settingsItem = allItems.first { it.assetType == ObjectPermissionsLogic.ASSET_TYPE_SETTINGS }
                val settingsPacket = parsedById.getValue(settingsItem.itemId)
                assertTrue(
                    "Settings item must enforce PERM_COPY when owner holds copy",
                    (settingsPacket.nextOwnerMask and ObjectPermissionsLogic.PERM_COPY) != 0L,
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateFetchesStaleChildInventoryBeforeApplying() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                val childId = UUID.randomUUID()
                val rootPrim = SimObject(localId = 300L, fullId = rootId, parentId = 0L)
                val childPrim = SimObject(localId = 301L, fullId = childId, parentId = 300L)
                session.scene.putObject(rootPrim)
                session.scene.putObject(childPrim)
                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "Root",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                session.objectPropertiesBacking[childId] = ObjectInspectInfo(
                    objectId = childId,
                    name = "Child",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                session.putTaskInventoryState(rootId, TaskInventoryLoadState.Loaded(emptyList()))
                // Child inventory is NOT loaded yet (stale/missing)
                val childNote = sampleItem(childId, "Guide", BulkContentAssetType.NOTECARD.assetTypeCode, sim.agent)

                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = rootPrim.localId,
                        includeLinkset = true,
                        assetTypes = setOf(BulkContentAssetType.NOTECARD.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = true,
                        allowEveryoneCopy = false,
                        packetDelayMs = 0L,
                        inventoryFetchTimeoutMs = 5_000L,
                    )
                }

                // Wait until RequestTaskInventory is emitted for childPrim, then deliver Loaded state
                val _ = sim.awaitState(what = "RequestTaskInventory for child prim") { f ->
                    f.packets.firstOrNull {
                        it.first == Msg.RequestTaskInventory && parseRequestTaskInventoryLocalId(it.second) == childPrim.localId
                    }
                }
                session.putTaskInventoryState(childId, TaskInventoryLoadState.Loaded(listOf(childNote)))

                val result = deferred.await()
                assertEquals(2, result.traversedPrims)
                assertEquals(1, result.updatedItems)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateCancellationRethrowsPreservesCachedInventoryAndRefreshesUpdatedPrims() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val primId = UUID.randomUUID()
                val prim = SimObject(localId = 400L, fullId = primId, parentId = 0L)
                session.scene.putObject(prim)
                session.objectPropertiesBacking[primId] = ObjectInspectInfo(
                    objectId = primId,
                    name = "MultiScript",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                val item1 = sampleItem(primId, "S1.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val item2 = sampleItem(primId, "S2.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val cachedItems = listOf(item1, item2)
                session.taskInventoriesBacking[primId] = cachedItems
                session.putTaskInventoryState(primId, TaskInventoryLoadState.Loaded(cachedItems))

                var caughtCancellation = false
                lateinit var batchJob: kotlinx.coroutines.Job
                batchJob = sc.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                    try {
                        val _ = session.bulkUpdateTaskInventoryPermissions(
                            selectedLocalId = prim.localId,
                            includeLinkset = false,
                            assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                            desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                            shareWithGroup = false,
                            allowEveryoneCopy = false,
                            packetDelayMs = 1_000L,
                            onProgress = { snap ->
                                if (snap.updatedItems == 1) {
                                    batchJob.cancel()
                                }
                            },
                        )
                    } catch (e: CancellationException) {
                        caughtCancellation = true
                        throw e
                    }
                }
                val _ = batchJob.start()
                batchJob.join()

                assertTrue("CancellationException must propagate cleanly", caughtCancellation)
                // Cached task inventory must remain intact and uncorrupted
                assertEquals(cachedItems, session.taskInventoriesBacking[primId])
                assertEquals(TaskInventoryLoadState.Loaded(cachedItems), session.taskInventoryStates.value[primId])

                // First item was sent before cancel, and refresh was scheduled in finally
                val _ = sim.awaitState(what = "1 UpdateTaskInventory packet received") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateTaskInventory }
                }
                val updatePackets = sim.packets.filter { it.first == Msg.UpdateTaskInventory }
                assertEquals(1, updatePackets.size)

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                val _ = sim.awaitState(what = "Refresh RequestTaskInventory received after cancel") { f ->
                    f.packets.firstOrNull {
                        it.first == Msg.RequestTaskInventory && parseRequestTaskInventoryLocalId(it.second) == prim.localId
                    }
                }
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateDiscoversUncachedLinksetInventoriesInBoundedParallelPreservingOrderAndMonotonicProgress() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootLocalId = 500L
                val rootId = UUID.randomUUID()
                val rootPrim = SimObject(localId = rootLocalId, fullId = rootId, parentId = 0L)
                session.scene.putObject(rootPrim)
                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "RootPrim",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val itemsByLocalId = LinkedHashMap<Long, Pair<UUID, TaskInventoryItem>>()
                itemsByLocalId[rootLocalId] = rootId to sampleItem(
                    rootId,
                    "Script_0.lsl",
                    BulkContentAssetType.SCRIPT.assetTypeCode,
                    sim.agent,
                )

                // 7 additional uncached modifiable child prims (8 modifiable prims total)
                for (i in 1..7) {
                    val localId = rootLocalId + i
                    val objId = UUID.randomUUID()
                    session.scene.putObject(SimObject(localId = localId, fullId = objId, parentId = rootLocalId))
                    session.objectPropertiesBacking[objId] = ObjectInspectInfo(
                        objectId = objId,
                        name = "ModChild_$i",
                        ownerId = sim.agent,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    )
                    itemsByLocalId[localId] = objId to sampleItem(
                        objId,
                        "Script_$i.lsl",
                        BulkContentAssetType.SCRIPT.assetTypeCode,
                        sim.agent,
                    )
                }

                // 1 non-modifiable child prim and 1 child prim with null fullId (must be pre-filtered)
                val readOnlyLocalId = 590L
                val readOnlyId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = readOnlyLocalId, fullId = readOnlyId, parentId = rootLocalId))
                session.objectPropertiesBacking[readOnlyId] = ObjectInspectInfo(
                    objectId = readOnlyId,
                    name = "LockedChild",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_COPY,
                )
                val nullFullIdLocalId = 591L
                session.scene.putObject(SimObject(localId = nullFullIdLocalId, fullId = null, parentId = rootLocalId))

                val expectedOrder = session.scene.linksetMembers(rootPrim)
                    .map { it.localId }
                    .filter { it in itemsByLocalId }
                assertEquals(8, expectedOrder.size)

                val progressSnapshots = Collections.synchronizedList(ArrayList<BulkContentPermissionsProgress>())
                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = rootLocalId,
                        includeLinkset = true,
                        assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 0L,
                        inventoryFetchTimeoutMs = 5_000L,
                        onProgress = { progressSnapshots += it },
                    )
                }

                // Wait for the first bounded-parallel wave before delivering any replies.
                // Fails if discovery reverts to serial execution (where only 1 request would be sent).
                val firstWave = sim.awaitState(what = "4 concurrent RequestTaskInventory packets in flight") { f ->
                    val distinct = f.packets
                        .filter { it.first == Msg.RequestTaskInventory }
                        .map { parseRequestTaskInventoryLocalId(it.second) }
                        .distinct()
                    if (distinct.size >= DEFAULT_ASSET_BATCH_CONCURRENCY) distinct else null
                }
                assertTrue(
                    "Expected > 1 concurrent RequestTaskInventory in flight before replies arrive, got ${firstWave.size}",
                    firstWave.size > 1,
                )
                assertEquals(DEFAULT_ASSET_BATCH_CONCURRENCY, firstWave.size)
                assertFalse("Pre-filtered non-modifiable prim must not be fetched", readOnlyLocalId in firstWave)
                assertFalse("Pre-filtered null-fullId prim must not be fetched", nullFullIdLocalId in firstWave)

                // Deliver first wave replies in REVERSE order to verify deterministic output ordering.
                for (localId in firstWave.reversed()) {
                    val (objId, item) = itemsByLocalId.getValue(localId)
                    session.putTaskInventoryState(objId, TaskInventoryLoadState.Loaded(listOf(item)))
                }

                // Wait for the second wave (all 8 modifiable prims requested) and deliver in reverse order.
                val allRequested = sim.awaitState(what = "all 8 RequestTaskInventory packets") { f ->
                    val distinct = f.packets
                        .filter { it.first == Msg.RequestTaskInventory }
                        .map { parseRequestTaskInventoryLocalId(it.second) }
                        .distinct()
                    if (distinct.size >= 8) distinct else null
                }
                val secondWave = allRequested.filterNot { it in firstWave }
                assertEquals(4, secondWave.size)
                for (localId in secondWave.reversed()) {
                    val (objId, item) = itemsByLocalId.getValue(localId)
                    session.putTaskInventoryState(objId, TaskInventoryLoadState.Loaded(listOf(item)))
                }

                val result = deferred.await()
                assertEquals(8, result.traversedPrims)
                assertEquals(2, result.skippedPrims)
                assertEquals(8, result.updatedItems)
                assertEquals(0, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                // Verify UpdateTaskInventory packets dispatched in exact deterministic targetPrims order.
                val updates = sim.awaitState(what = "8 UpdateTaskInventory packets") { f ->
                    val u = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (u.size >= 8) u else null
                }.map { parseUpdateTaskInventory(it.second) }
                assertEquals(expectedOrder, updates.map { it.localId })
                assertEquals(
                    expectedOrder.map { itemsByLocalId.getValue(it).second.itemId },
                    updates.map { it.itemId },
                )

                // Verify monotonic processedPrims up to totalPrims during discovery before switching phases.
                val snapshots = synchronized(progressSnapshots) { progressSnapshots.toList() }
                assertTrue(snapshots.isNotEmpty())
                var sawMutationPhase = false
                var lastDiscoveryProcessed = 0
                var maxDiscoveryProcessed = 0
                for (snap in snapshots) {
                    assertEquals(10, snap.totalPrims)
                    if (snap.fetchingInventories) {
                        assertFalse("Discovery progress must not appear after mutation phase starts", sawMutationPhase)
                        assertTrue(
                            "Discovery processedPrims must be monotonically non-decreasing ($lastDiscoveryProcessed -> ${snap.processedPrims})",
                            snap.processedPrims >= lastDiscoveryProcessed,
                        )
                        lastDiscoveryProcessed = snap.processedPrims
                        if (snap.processedPrims > maxDiscoveryProcessed) {
                            maxDiscoveryProcessed = snap.processedPrims
                        }
                    } else {
                        sawMutationPhase = true
                    }
                }
                assertTrue("Expected mutation phase progress snapshot", sawMutationPhase)
                assertEquals(10, maxDiscoveryProcessed)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateIsolatesPerPrimTimeoutDuringParallelDiscovery() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootLocalId = 600L
                val timedOutLocalId = 602L
                val itemsByLocalId = LinkedHashMap<Long, Pair<UUID, TaskInventoryItem>>()
                for (i in 0..5) {
                    val localId = rootLocalId + i
                    val objId = UUID.randomUUID()
                    val parentId = if (i == 0) 0L else rootLocalId
                    session.scene.putObject(SimObject(localId = localId, fullId = objId, parentId = parentId))
                    session.objectPropertiesBacking[objId] = ObjectInspectInfo(
                        objectId = objId,
                        name = "Prim_$i",
                        ownerId = sim.agent,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    )
                    itemsByLocalId[localId] = objId to sampleItem(
                        objId,
                        "Note_$i",
                        BulkContentAssetType.NOTECARD.assetTypeCode,
                        sim.agent,
                    )
                }

                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = rootLocalId,
                        includeLinkset = true,
                        assetTypes = setOf(BulkContentAssetType.NOTECARD.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 0L,
                        inventoryFetchTimeoutMs = 200L,
                    )
                }

                // Wait for the initial wave, reply to every prim except timedOutLocalId,
                // then wait for all 6 prims to be requested and reply to the remaining siblings.
                val firstWave = sim.awaitState(what = "initial RequestTaskInventory wave") { f ->
                    val distinct = f.packets
                        .filter { it.first == Msg.RequestTaskInventory }
                        .map { parseRequestTaskInventoryLocalId(it.second) }
                        .distinct()
                    if (distinct.size >= DEFAULT_ASSET_BATCH_CONCURRENCY) distinct else null
                }
                val replied = HashSet<Long>()
                for (localId in firstWave) {
                    if (localId == timedOutLocalId) continue
                    val _ = replied.add(localId)
                    val (objId, item) = itemsByLocalId.getValue(localId)
                    session.putTaskInventoryState(objId, TaskInventoryLoadState.Loaded(listOf(item)))
                }

                val allRequested = sim.awaitState(what = "all 6 RequestTaskInventory packets") { f ->
                    val distinct = f.packets
                        .filter { it.first == Msg.RequestTaskInventory }
                        .map { parseRequestTaskInventoryLocalId(it.second) }
                        .distinct()
                    if (distinct.size >= 6) distinct else null
                }
                for (localId in allRequested) {
                    if (localId == timedOutLocalId || !replied.add(localId)) continue
                    val (objId, item) = itemsByLocalId.getValue(localId)
                    session.putTaskInventoryState(objId, TaskInventoryLoadState.Loaded(listOf(item)))
                }

                // Advance virtual time past inventoryFetchTimeoutMs so timedOutLocalId times out cleanly.
                scheduler.advanceTimeBy(250L)
                scheduler.runCurrent()

                val result = deferred.await()

                assertEquals(5, result.traversedPrims)
                assertEquals(1, result.skippedPrims)
                assertEquals(5, result.updatedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                val updates = sim.awaitState(what = "5 UpdateTaskInventory packets") { f ->
                    val u = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (u.size >= 5) u else null
                }.map { parseUpdateTaskInventory(it.second) }
                assertFalse("Timed-out prim must not produce updates", timedOutLocalId in updates.map { it.localId })
                assertEquals(5, updates.size)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateCancellationDuringParallelDiscoveryRethrowsAndPreservesCachedInventories() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootLocalId = 700L
                val cachedRootId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = rootLocalId, fullId = cachedRootId, parentId = 0L))
                session.objectPropertiesBacking[cachedRootId] = ObjectInspectInfo(
                    objectId = cachedRootId,
                    name = "CachedRoot",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                val cachedItems = listOf(
                    sampleItem(cachedRootId, "Cached.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent),
                )
                session.taskInventoriesBacking[cachedRootId] = cachedItems
                session.putTaskInventoryState(cachedRootId, TaskInventoryLoadState.Loaded(cachedItems))

                for (i in 1..6) {
                    val localId = rootLocalId + i
                    val objId = UUID.randomUUID()
                    session.scene.putObject(SimObject(localId = localId, fullId = objId, parentId = rootLocalId))
                    session.objectPropertiesBacking[objId] = ObjectInspectInfo(
                        objectId = objId,
                        name = "Uncached_$i",
                        ownerId = sim.agent,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    )
                }

                var caughtCancellation = false
                val batchJob = sc.launch {
                    try {
                        val _ = session.bulkUpdateTaskInventoryPermissions(
                            selectedLocalId = rootLocalId,
                            includeLinkset = true,
                            assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                            desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                            shareWithGroup = false,
                            allowEveryoneCopy = false,
                            packetDelayMs = 0L,
                            inventoryFetchTimeoutMs = 5_000L,
                        )
                    } catch (e: CancellationException) {
                        caughtCancellation = true
                        throw e
                    }
                }

                val _ = sim.awaitState(what = "concurrent RequestTaskInventory packets before cancel") { f ->
                    val distinct = f.packets
                        .filter { it.first == Msg.RequestTaskInventory }
                        .map { parseRequestTaskInventoryLocalId(it.second) }
                        .distinct()
                    if (distinct.size >= 2) distinct else null
                }

                batchJob.cancel()
                batchJob.join()

                assertTrue("CancellationException must propagate during parallel discovery", caughtCancellation)
                assertEquals(cachedItems, session.taskInventoriesBacking[cachedRootId])
                assertEquals(TaskInventoryLoadState.Loaded(cachedItems), session.taskInventoryStates.value[cachedRootId])
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateParallelDiscoveryBenchmarkImprovesLatencyOverSerial() = runBlocking {
        data class DiscoveryBenchmarkMeasurement(
            val simulatedLatencyMs: Long,
            val roundTripWaves: Int,
        )

        suspend fun measureSimulatedDiscovery(concurrency: Int): DiscoveryBenchmarkMeasurement {
            val primCount = 12
            val simulatedRttMs = 40L
            return FakeSim().use { sim ->
                val scheduler = TestCoroutineScheduler()
                val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
                val session = createTestViewerSession(http = stubHttp(), scope = sc)
                try {
                    session.connect(login(sim))
                    val _ = session.region.awaitState(what = "region connected") { it != null }
                    sim.packets.clear()

                    val rootLocalId = 800L
                    val itemsByLocalId = LinkedHashMap<Long, Pair<UUID, TaskInventoryItem>>(primCount)
                    for (i in 0 until primCount) {
                        val localId = rootLocalId + i
                        val objId = UUID.randomUUID()
                        val parentId = if (i == 0) 0L else rootLocalId
                        session.scene.putObject(SimObject(localId = localId, fullId = objId, parentId = parentId))
                        session.objectPropertiesBacking[objId] = ObjectInspectInfo(
                            objectId = objId,
                            name = "BenchPrim_$i",
                            ownerId = sim.agent,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        )
                        itemsByLocalId[localId] = objId to sampleItem(
                            objId,
                            "Bench_$i.lsl",
                            BulkContentAssetType.SCRIPT.assetTypeCode,
                            sim.agent,
                        )
                    }

                    val startVirtualMs = scheduler.currentTime
                    val deferred = sc.async {
                        session.bulkUpdateTaskInventoryPermissions(
                            selectedLocalId = rootLocalId,
                            includeLinkset = true,
                            assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                            desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                            shareWithGroup = false,
                            allowEveryoneCopy = false,
                            packetDelayMs = 0L,
                            inventoryFetchTimeoutMs = 5_000L,
                            inventoryFetchConcurrency = concurrency,
                        )
                    }

                    val delivered = HashSet<Long>()
                    var waves = 0
                    while (delivered.size < primCount) {
                        val expectedWaveSize = minOf(concurrency, primCount - delivered.size)
                        val wave = sim.awaitState(
                            what = "wave ${waves + 1} ($expectedWaveSize RequestTaskInventory packets)",
                        ) { f ->
                            val newlyRequested = f.packets
                                .filter { it.first == Msg.RequestTaskInventory }
                                .map { parseRequestTaskInventoryLocalId(it.second) }
                                .distinct()
                                .filterNot { it in delivered }
                            if (newlyRequested.size >= expectedWaveSize) newlyRequested else null
                        }
                        scheduler.advanceTimeBy(simulatedRttMs)
                        scheduler.runCurrent()
                        for (localId in wave) {
                            val _ = delivered.add(localId)
                            val (objId, item) = itemsByLocalId.getValue(localId)
                            session.putTaskInventoryState(objId, TaskInventoryLoadState.Loaded(listOf(item)))
                        }
                        waves++
                    }

                    val result = deferred.await()
                    val simulatedLatencyMs = scheduler.currentTime - startVirtualMs
                    assertEquals(primCount, result.traversedPrims)
                    assertEquals(0, result.skippedPrims)
                    assertEquals(primCount, result.updatedItems)
                    DiscoveryBenchmarkMeasurement(
                        simulatedLatencyMs = simulatedLatencyMs,
                        roundTripWaves = waves,
                    )
                } finally {
                    session.logout()
                    sc.cancel()
                }
            }
        }

        val serial = measureSimulatedDiscovery(concurrency = 1)
        val parallel = measureSimulatedDiscovery(concurrency = DEFAULT_ASSET_BATCH_CONCURRENCY)
        val waveRatio = serial.simulatedLatencyMs.toDouble() / parallel.simulatedLatencyMs.coerceAtLeast(1L).toDouble()
        println(
            "BENCHMARK bulkUpdateParallelDiscovery (12 prims, 40ms simulated RTT): " +
                "serial=${serial.simulatedLatencyMs}ms (${serial.roundTripWaves} waves) " +
                "parallel=${parallel.simulatedLatencyMs}ms (${parallel.roundTripWaves} waves) " +
                "ratio=${"%.2f".format(waveRatio)}x",
        )
        assertEquals(12, serial.roundTripWaves)
        assertEquals(3, parallel.roundTripWaves)
        assertEquals(480L, serial.simulatedLatencyMs)
        assertEquals(120L, parallel.simulatedLatencyMs)
        assertTrue(
            "Expected bounded-parallel discovery (concurrency=$DEFAULT_ASSET_BATCH_CONCURRENCY, ${parallel.simulatedLatencyMs}ms) " +
                "to reduce simulated discovery latency 4x vs serial (${serial.simulatedLatencyMs}ms)",
            parallel.simulatedLatencyMs * DEFAULT_ASSET_BATCH_CONCURRENCY <= serial.simulatedLatencyMs,
        )
    }

    @Test
    fun bulkUpdateSkipsPrimsWithMissingOrIncompleteProperties() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                val missingPropsId = UUID.randomUUID()
                val zeroMaskId = UUID.randomUUID()
                val missingOwnerAndGroupId = UUID.randomUUID()

                session.scene.putObject(SimObject(localId = 900L, fullId = rootId, parentId = 0L))
                session.scene.putObject(SimObject(localId = 901L, fullId = missingPropsId, parentId = 900L))
                session.scene.putObject(SimObject(localId = 902L, fullId = zeroMaskId, parentId = 900L))
                session.scene.putObject(SimObject(localId = 903L, fullId = missingOwnerAndGroupId, parentId = 900L))

                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "VerifiedRoot",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                // missingPropsId intentionally omitted from objectPropertiesBacking
                session.objectPropertiesBacking[zeroMaskId] = ObjectInspectInfo(
                    objectId = zeroMaskId,
                    name = "ZeroMaskPrim",
                    ownerId = sim.agent,
                    ownerMask = 0L,
                )
                session.objectPropertiesBacking[missingOwnerAndGroupId] = ObjectInspectInfo(
                    objectId = missingOwnerAndGroupId,
                    name = "NoOwnerOrGroupPrim",
                    ownerId = null,
                    groupId = UUID(0L, 0L),
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val rootScript = sampleItem(rootId, "Root.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                session.putTaskInventoryState(rootId, TaskInventoryLoadState.Loaded(listOf(rootScript)))

                val result = session.bulkUpdateTaskInventoryPermissions(
                    selectedLocalId = 900L,
                    includeLinkset = true,
                    assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                    desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                    shareWithGroup = false,
                    allowEveryoneCopy = false,
                    packetDelayMs = 0L,
                )

                assertEquals(1, result.traversedPrims)
                assertEquals(3, result.skippedPrims)
                assertEquals(1, result.updatedItems)
                assertEquals(0, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                val _ = sim.awaitState(what = "1 UpdateTaskInventory packet received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 1) updates else null
                }
                assertEquals(1, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                val requestedLocalIds = sim.packets
                    .filter { it.first == Msg.RequestTaskInventory }
                    .map { parseRequestTaskInventoryLocalId(it.second) }
                assertTrue("Unverified prims must not trigger RequestTaskInventory", requestedLocalIds.isEmpty())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateSkipsItemsWithMissingProvenance() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val primId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 910L, fullId = primId, parentId = 0L))
                session.objectPropertiesBacking[primId] = ObjectInspectInfo(
                    objectId = primId,
                    name = "ProvenancePrim",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val validScript = sampleItem(primId, "Valid.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val missingCreator = sampleItem(
                    primId,
                    "NoCreator.lsl",
                    BulkContentAssetType.SCRIPT.assetTypeCode,
                    sim.agent,
                    creatorId = null,
                )
                val missingAsset = sampleItem(
                    primId,
                    "NoAsset.lsl",
                    BulkContentAssetType.SCRIPT.assetTypeCode,
                    sim.agent,
                    assetId = null,
                )
                val zeroBaseMask = sampleItem(
                    primId,
                    "ZeroBase.lsl",
                    BulkContentAssetType.SCRIPT.assetTypeCode,
                    sim.agent,
                    baseMask = 0L,
                )
                session.putTaskInventoryState(
                    primId,
                    TaskInventoryLoadState.Loaded(listOf(validScript, missingCreator, missingAsset, zeroBaseMask)),
                )

                val result = session.bulkUpdateTaskInventoryPermissions(
                    selectedLocalId = 910L,
                    includeLinkset = false,
                    assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                    desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                    shareWithGroup = false,
                    allowEveryoneCopy = false,
                    packetDelayMs = 0L,
                )

                assertEquals(1, result.traversedPrims)
                assertEquals(0, result.skippedPrims)
                assertEquals(1, result.updatedItems)
                assertEquals(3, result.skippedItems)
                assertEquals(0, result.failedItems)

                val _ = sim.awaitState(what = "1 UpdateTaskInventory packet received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 1) updates else null
                }
                val parsed = sim.packets
                    .filter { it.first == Msg.UpdateTaskInventory }
                    .map { parseUpdateTaskInventory(it.second) }
                assertEquals(listOf(validScript.itemId), parsed.map { it.itemId })
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateEnforcesBaseMaskPreservesNonMctBitsAndClampsGroupAndEveryoneMasks() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val primId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 920L, fullId = primId, parentId = 0L))
                session.objectPropertiesBacking[primId] = ObjectInspectInfo(
                    objectId = primId,
                    name = "BaseMaskPrim",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                // baseMask lacks PERM_TRANSFER -> requesting PERM_TRANSFER must be skipped
                val impossibleTransferItem = sampleItem(
                    primId,
                    "NoBaseTransfer.lsl",
                    BulkContentAssetType.SCRIPT.assetTypeCode,
                    sim.agent,
                    baseMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    nextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                )
                // baseMask allows PERM_MODIFY | PERM_TRANSFER | PERM_MOVE | PERM_EXPORT (no PERM_COPY)
                val preservedNonMctItem = sampleItem(
                    primId,
                    "PreservedBits.lsl",
                    BulkContentAssetType.SCRIPT.assetTypeCode,
                    sim.agent,
                    baseMask = ObjectPermissionsLogic.PERM_MODIFY or
                        ObjectPermissionsLogic.PERM_TRANSFER or
                        ObjectPermissionsLogic.PERM_MOVE or
                        ObjectPermissionsLogic.PERM_EXPORT,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS or
                        ObjectPermissionsLogic.PERM_MOVE or
                        ObjectPermissionsLogic.PERM_EXPORT,
                )
                session.putTaskInventoryState(
                    primId,
                    TaskInventoryLoadState.Loaded(listOf(impossibleTransferItem, preservedNonMctItem)),
                )

                val result = session.bulkUpdateTaskInventoryPermissions(
                    selectedLocalId = 920L,
                    includeLinkset = false,
                    assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                    desiredNextOwnerMask = ObjectPermissionsLogic.PERM_TRANSFER,
                    shareWithGroup = true,
                    allowEveryoneCopy = true,
                    packetDelayMs = 0L,
                )

                assertEquals(1, result.updatedItems)
                assertEquals(1, result.skippedItems)
                assertEquals(0, result.failedItems)

                val _ = sim.awaitState(what = "1 UpdateTaskInventory packet received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 1) updates else null
                }
                val parsed = sim.packets
                    .filter { it.first == Msg.UpdateTaskInventory }
                    .map { parseUpdateTaskInventory(it.second) }
                assertEquals(1, parsed.size)
                val pkt = parsed.single()
                assertEquals(preservedNonMctItem.itemId, pkt.itemId)
                assertEquals(
                    ObjectPermissionsLogic.PERM_TRANSFER or
                        ObjectPermissionsLogic.PERM_MOVE or
                        ObjectPermissionsLogic.PERM_EXPORT,
                    pkt.nextOwnerMask,
                )
                // Clamped against ownerMask & baseMask (lacks PERM_COPY, has PERM_MODIFY | PERM_MOVE)
                assertEquals(
                    ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
                    pkt.groupMask,
                )
                // Everyone Copy must be 0 because baseMask lacks PERM_COPY
                assertEquals(0L, pkt.everyoneMask)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateSkipsStaleSnapshotsAfterPacketDelay() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                val childId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 930L, fullId = rootId, parentId = 0L))
                session.scene.putObject(SimObject(localId = 931L, fullId = childId, parentId = 930L))
                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "RootStale",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                session.objectPropertiesBacking[childId] = ObjectInspectInfo(
                    objectId = childId,
                    name = "ChildStale",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val item1 = sampleItem(rootId, "S1.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val item2 = sampleItem(rootId, "S2.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val item3 = sampleItem(childId, "S3.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                session.putTaskInventoryState(rootId, TaskInventoryLoadState.Loaded(listOf(item1, item2)))
                session.putTaskInventoryState(childId, TaskInventoryLoadState.Loaded(listOf(item3)))

                val progressSignal = Channel<Unit>(Channel.CONFLATED)
                var mutatedAfterFirstPacket = false
                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = 930L,
                        includeLinkset = true,
                        assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 100L,
                        onProgress = { snap ->
                            if (!mutatedAfterFirstPacket && snap.updatedItems == 1) {
                                mutatedAfterFirstPacket = true
                                // Mutate item2 in rootId's loaded snapshot and rebind child localId to a new object UUID
                                session.putTaskInventoryState(
                                    rootId,
                                    TaskInventoryLoadState.Loaded(listOf(item1, item2.copy(description = "changed"))),
                                )
                                session.scene.putObject(
                                    SimObject(localId = 931L, fullId = UUID.randomUUID(), parentId = 930L),
                                )
                            }
                            val _ = progressSignal.trySend(Unit)
                        },
                    )
                }

                advanceVirtualTimeUntilComplete(scheduler, deferred, progressSignal)

                val result = deferred.await()
                assertEquals(1, result.updatedItems)
                assertEquals(2, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                val _ = sim.awaitState(what = "1 UpdateTaskInventory packet received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 1) updates else null
                }
                val parsed = sim.packets
                    .filter { it.first == Msg.UpdateTaskInventory }
                    .map { parseUpdateTaskInventory(it.second) }
                assertEquals(listOf(item1.itemId), parsed.map { it.itemId })
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateSkipsRlvaBlockedChildPrimDuringLinksetDiscovery() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                val blockedChildId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 940L, fullId = rootId, parentId = 0L))
                session.scene.putObject(SimObject(localId = 941L, fullId = blockedChildId, parentId = 940L))
                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "AllowedRoot",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                session.objectPropertiesBacking[blockedChildId] = ObjectInspectInfo(
                    objectId = blockedChildId,
                    name = "BlockedChild",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val rootScript = sampleItem(rootId, "Root.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                session.putTaskInventoryState(rootId, TaskInventoryLoadState.Loaded(listOf(rootScript)))

                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "Controller", "@editobj:$blockedChildId=n")

                val result = session.bulkUpdateTaskInventoryPermissions(
                    selectedLocalId = 940L,
                    includeLinkset = true,
                    assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                    desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                    shareWithGroup = false,
                    allowEveryoneCopy = false,
                    packetDelayMs = 0L,
                )

                assertEquals(1, result.traversedPrims)
                assertEquals(1, result.skippedPrims)
                assertEquals(1, result.updatedItems)
                assertEquals(0, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                val _ = sim.awaitState(what = "1 UpdateTaskInventory packet received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 1) updates else null
                }
                val parsed = sim.packets
                    .filter { it.first == Msg.UpdateTaskInventory }
                    .map { parseUpdateTaskInventory(it.second) }
                assertEquals(listOf(rootScript.itemId), parsed.map { it.itemId })
                val requestedLocalIds = sim.packets
                    .filter { it.first == Msg.RequestTaskInventory }
                    .map { parseRequestTaskInventoryLocalId(it.second) }
                assertFalse("RLVa-blocked child prim must not be fetched", 941L in requestedLocalIds)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateSkipsMidLoopRlvaBlockedItemsAndEmitsAtMostOneNotice() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val primId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 950L, fullId = primId, parentId = 0L))
                session.objectPropertiesBacking[primId] = ObjectInspectInfo(
                    objectId = primId,
                    name = "MidLoopRlvaPrim",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                val item1 = sampleItem(primId, "S1.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val item2 = sampleItem(primId, "S2.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val item3 = sampleItem(primId, "S3.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                session.putTaskInventoryState(primId, TaskInventoryLoadState.Loaded(listOf(item1, item2, item3)))

                session.rlva.enabled = true
                val collectedNotices = Collections.synchronizedList(ArrayList<ViewerNotice>())
                val noticeJob = sc.launch {
                    session.notices.collect { collectedNotices += it }
                }
                val progressSignal = Channel<Unit>(Channel.CONFLATED)
                var appliedRestriction = false
                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = 950L,
                        includeLinkset = false,
                        assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 100L,
                        onProgress = { snap ->
                            if (!appliedRestriction && snap.updatedItems == 1) {
                                appliedRestriction = true
                                val _ = session.rlva.processCommand(UUID.randomUUID(), "Controller", "@edit=n")
                            }
                            val _ = progressSignal.trySend(Unit)
                        },
                    )
                }

                advanceVirtualTimeUntilComplete(scheduler, deferred, progressSignal)

                val result = deferred.await()
                noticeJob.cancel()

                assertEquals(1, result.updatedItems)
                assertEquals(2, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                val _ = sim.awaitState(what = "1 UpdateTaskInventory packet received") { f ->
                    val updates = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (updates.size >= 1) updates else null
                }
                assertEquals(1, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                val rlvaEditNotices = synchronized(collectedNotices) {
                    collectedNotices.filter {
                        it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaEditRestricted
                    }
                }
                assertEquals(
                    "Mid-loop RLVa restriction must emit at most one RlvaEditRestricted notice",
                    1,
                    rlvaEditNotices.size,
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateFailsRemainingItemsAndSkipsRefreshOnMidLoopDisconnect() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val primId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 960L, fullId = primId, parentId = 0L))
                session.objectPropertiesBacking[primId] = ObjectInspectInfo(
                    objectId = primId,
                    name = "DisconnectPrim",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                val item1 = sampleItem(primId, "S1.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val item2 = sampleItem(primId, "S2.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val item3 = sampleItem(primId, "S3.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                session.putTaskInventoryState(primId, TaskInventoryLoadState.Loaded(listOf(item1, item2, item3)))

                val progressSignal = Channel<Unit>(Channel.CONFLATED)
                val logoutCompleted = CompletableDeferred<Unit>()
                var disconnected = false
                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = 960L,
                        includeLinkset = false,
                        assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 100L,
                        onProgress = { snap ->
                            if (!disconnected && snap.updatedItems == 1) {
                                disconnected = true
                                val _ = sc.launch {
                                    try {
                                        session.logout()
                                    } finally {
                                        val _ = logoutCompleted.complete(Unit)
                                        val _ = progressSignal.trySend(Unit)
                                    }
                                }
                            } else {
                                val _ = progressSignal.trySend(Unit)
                            }
                        },
                    )
                }

                withTimeout(DEFAULT_AWAIT_TIMEOUT_MS) {
                    select<Unit> {
                        deferred.onJoin {}
                        logoutCompleted.onJoin {}
                    }
                }
                advanceVirtualTimeUntilComplete(scheduler, deferred, progressSignal)

                val result = deferred.await()
                assertEquals(1, result.updatedItems)
                assertEquals(0, result.skippedItems)
                assertEquals(2, result.failedItems)
                assertFalse(result.cancelled)

                assertEquals(1, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                assertEquals(0, sim.packets.count { it.first == Msg.RequestTaskInventory })
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateFetchesMissingChildPropertiesBeforeFilteringAndAppliesUpdates() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                val childModId = UUID.randomUUID()
                val childReadOnlyId = UUID.randomUUID()
                val rootPrim = SimObject(localId = 970L, fullId = rootId, parentId = 0L)
                val childModPrim = SimObject(localId = 971L, fullId = childModId, parentId = 970L)
                val childReadOnlyPrim = SimObject(localId = 972L, fullId = childReadOnlyId, parentId = 970L)
                session.scene.putObject(rootPrim)
                session.scene.putObject(childModPrim)
                session.scene.putObject(childReadOnlyPrim)

                // Only root has cached properties; both children are uninspected initially.
                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "InspectedRoot",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val rootScript = sampleItem(rootId, "Root.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val childModScript = sampleItem(childModId, "ChildMod.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val childReadOnlyScript = sampleItem(childReadOnlyId, "ChildLocked.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                session.putTaskInventoryState(rootId, TaskInventoryLoadState.Loaded(listOf(rootScript)))
                session.putTaskInventoryState(childModId, TaskInventoryLoadState.Loaded(listOf(childModScript)))
                session.putTaskInventoryState(childReadOnlyId, TaskInventoryLoadState.Loaded(listOf(childReadOnlyScript)))

                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = rootPrim.localId,
                        includeLinkset = true,
                        assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 0L,
                        inventoryFetchTimeoutMs = 5_000L,
                    )
                }

                // Wait for ObjectSelect packets for both uninspected child prims.
                val _ = sim.awaitState(what = "ObjectSelect for both uninspected children") { f ->
                    val selected = f.packets
                        .filter { it.first == Msg.ObjectSelect }
                        .flatMap { parseObjectSelectLocalIds(it.second) }
                        .toSet()
                    if (childModPrim.localId in selected && childReadOnlyPrim.localId in selected) selected else null
                }

                session.handleObjectProperties(
                    Incoming.ObjectProperties(
                        listOf(
                            ObjectInspectInfo(
                                objectId = childModId,
                                name = "ChildMod",
                                ownerId = sim.agent,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            ObjectInspectInfo(
                                objectId = childReadOnlyId,
                                name = "ChildLocked",
                                ownerId = sim.agent,
                                ownerMask = ObjectPermissionsLogic.PERM_COPY,
                            ),
                        ),
                    ),
                )

                val result = deferred.await()
                assertEquals(2, result.traversedPrims)
                assertEquals(1, result.skippedPrims)
                assertEquals(2, result.updatedItems)
                assertEquals(0, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                val updates = sim.awaitState(what = "2 UpdateTaskInventory packets received") { f ->
                    val u = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (u.size >= 2) u else null
                }.map { parseUpdateTaskInventory(it.second) }
                assertEquals(setOf(rootScript.itemId, childModScript.itemId), updates.map { it.itemId }.toSet())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdatePropertyFetchTimeoutSkipsTimedOutPrimAndContinuesRemainingPrims() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                val fetchedChildId = UUID.randomUUID()
                val timedOutChildId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 980L, fullId = rootId, parentId = 0L))
                session.scene.putObject(SimObject(localId = 981L, fullId = fetchedChildId, parentId = 980L))
                session.scene.putObject(SimObject(localId = 982L, fullId = timedOutChildId, parentId = 980L))

                session.objectPropertiesBacking[rootId] = ObjectInspectInfo(
                    objectId = rootId,
                    name = "Root",
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )

                val rootScript = sampleItem(rootId, "Root.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val fetchedChildScript = sampleItem(fetchedChildId, "Fetched.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                val timedOutChildScript = sampleItem(timedOutChildId, "TimedOut.lsl", BulkContentAssetType.SCRIPT.assetTypeCode, sim.agent)
                session.putTaskInventoryState(rootId, TaskInventoryLoadState.Loaded(listOf(rootScript)))
                session.putTaskInventoryState(fetchedChildId, TaskInventoryLoadState.Loaded(listOf(fetchedChildScript)))
                session.putTaskInventoryState(timedOutChildId, TaskInventoryLoadState.Loaded(listOf(timedOutChildScript)))

                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = 980L,
                        includeLinkset = true,
                        assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 0L,
                        inventoryFetchTimeoutMs = 200L,
                    )
                }

                val _ = sim.awaitState(what = "ObjectSelect for both uninspected children") { f ->
                    val selected = f.packets
                        .filter { it.first == Msg.ObjectSelect }
                        .flatMap { parseObjectSelectLocalIds(it.second) }
                        .toSet()
                    if (981L in selected && 982L in selected) selected else null
                }

                // Reply only for fetchedChildId; let timedOutChildId time out.
                session.handleObjectProperties(
                    Incoming.ObjectProperties(
                        listOf(
                            ObjectInspectInfo(
                                objectId = fetchedChildId,
                                name = "FetchedChild",
                                ownerId = sim.agent,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                        ),
                    ),
                )

                scheduler.advanceTimeBy(250L)
                scheduler.runCurrent()

                val result = deferred.await()
                assertEquals(2, result.traversedPrims)
                assertEquals(1, result.skippedPrims)
                assertEquals(2, result.updatedItems)
                assertEquals(0, result.skippedItems)
                assertEquals(0, result.failedItems)
                assertFalse(result.cancelled)

                val updates = sim.awaitState(what = "2 UpdateTaskInventory packets received") { f ->
                    val u = f.packets.filter { it.first == Msg.UpdateTaskInventory }
                    if (u.size >= 2) u else null
                }.map { parseUpdateTaskInventory(it.second) }
                assertEquals(setOf(rootScript.itemId, fetchedChildScript.itemId), updates.map { it.itemId }.toSet())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkUpdateStopsRequestingPropertiesWhenSessionDisconnectsMidFetch() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val rootId = UUID.randomUUID()
                session.scene.putObject(SimObject(localId = 990L, fullId = rootId, parentId = 0L))
                for (i in 1..4) {
                    session.scene.putObject(SimObject(localId = 990L + i, fullId = UUID.randomUUID(), parentId = 990L))
                }

                val deferred = sc.async {
                    session.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = 990L,
                        includeLinkset = true,
                        assetTypes = setOf(BulkContentAssetType.SCRIPT.assetTypeCode),
                        desiredNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
                        shareWithGroup = false,
                        allowEveryoneCopy = false,
                        packetDelayMs = 0L,
                        inventoryFetchTimeoutMs = 5_000L,
                        inventoryFetchConcurrency = 1,
                    )
                }

                val _ = sim.awaitState(what = "first ObjectSelect sent before disconnect") { f ->
                    f.packets.firstOrNull { it.first == Msg.ObjectSelect }
                }
                session.logout()

                val result = deferred.await()
                assertEquals(0, result.traversedPrims)
                assertEquals(5, result.skippedPrims)
                assertEquals(0, result.updatedItems)
                assertFalse(result.cancelled)

                val selectedLocalIds = sim.packets
                    .filter { it.first == Msg.ObjectSelect }
                    .flatMap { parseObjectSelectLocalIds(it.second) }
                    .distinct()
                assertEquals(
                    "Session disconnect mid-fetch must stop requesting remaining prim properties",
                    1,
                    selectedLocalIds.size,
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }
}
