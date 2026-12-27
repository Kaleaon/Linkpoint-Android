package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.BulkContentAssetType
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class BulkContentPermissionsSessionTest {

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

    private fun sampleItem(
        parentId: UUID,
        name: String,
        assetType: Int,
        ownerId: UUID,
        ownerMask: Long = ObjectPermissionsLogic.PERM_ALL,
        nextOwnerMask: Long = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
    ): TaskInventoryItem = TaskInventoryItem(
        itemId = UUID.randomUUID(),
        parentId = parentId,
        assetId = UUID.randomUUID(),
        name = name,
        description = "",
        assetType = assetType,
        invType = assetType,
        ownerId = ownerId,
        baseMask = ObjectPermissionsLogic.PERM_ALL,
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
}
