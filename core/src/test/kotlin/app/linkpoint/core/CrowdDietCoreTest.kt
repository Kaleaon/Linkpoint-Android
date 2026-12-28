package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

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
        cofId: UUID,
        extraFolders: List<InventoryFolder> = emptyList(),
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 7171,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Crowd",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 2),
        ) + extraFolders,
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
}
