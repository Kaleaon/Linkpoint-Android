package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OutfitActionResultTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val outfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")

    private fun noopHttp(): Http = object : Http {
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
        ): HttpResponse = HttpResponse(500, ByteArray(0))
    }

    private fun buildLogin(sim: FakeSim): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Outfit",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(outfitsId, rootId, "My Outfits", 48, 1),
            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun disconnectedSessionReturnsNotConnectedWithoutThrowing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = ViewerSession(noopHttp(), scope)
            val meshItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = objectsId,
                name = "Mesh Jacket",
                assetType = 49,
                invType = 22,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val folderId = UUID.randomUUID()

            assertEquals(OutfitActionResult.NotConnected, session.wearItemResult(meshItem))
            assertEquals(OutfitActionResult.NotConnected, session.takeOffWearableResult(WearableType.SHIRT))
            assertEquals(OutfitActionResult.NotConnected, session.takeOffWearableItemResult(meshItem.id))
            assertEquals(OutfitActionResult.NotConnected, session.moveWearableLayerResult(meshItem.id, 1))
            assertEquals(OutfitActionResult.NotConnected, session.takeOffOrDetachItemResult(meshItem))
            assertEquals(OutfitActionResult.NotConnected, session.wearOutfitFolderResult(folderId, replace = true))
            assertEquals(OutfitActionResult.NotConnected, session.attachInventoryItemResult(meshItem, 5 or 0x80))
            assertEquals(OutfitActionResult.NotConnected, session.detachInventoryItemResult(meshItem.id))
            assertEquals(OutfitActionResult.NotConnected, session.detachWornObjectResult(777L, "Top Right"))
            assertEquals(OutfitActionResult.NotConnected, session.rezInventoryItemResult(meshItem))
            assertEquals(OutfitActionResult.NotConnected, session.renameInventoryFolderResult(folderId, "New Name"))
            assertEquals(OutfitActionResult.NotConnected, session.deleteInventoryFolderResult(folderId))

            // Boolean compatibility delegates also return false without throwing when disconnected.
            assertFalse(session.wearItem(meshItem))
            assertFalse(session.takeOffWearable(WearableType.SHIRT))
            assertFalse(session.moveWearableLayer(meshItem.id, 1))
            assertFalse(session.attachInventoryItem(meshItem, 5))
            assertFalse(session.detachInventoryItem(meshItem.id))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun connectedSessionDistinguishesMandatoryBodyPartUnsupportedNotWornRlvaAndAddFlag() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)

                val notecard = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Readme",
                    assetType = 7,
                    invType = 7,
                    description = "",
                    assetId = UUID.randomUUID(),
                )
                val meshItem = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = objectsId,
                    name = "Cyber Visor",
                    assetType = 49,
                    invType = 22,
                    description = "",
                    assetId = UUID.randomUUID(),
                )

                // Mandatory body part -> MandatoryBodyPart (not RLVa)
                val shapeRes = session.takeOffWearableResult(WearableType.SHAPE)
                assertTrue(shapeRes is OutfitActionResult.MandatoryBodyPart)
                assertEquals(WearableType.SHAPE, (shapeRes as OutfitActionResult.MandatoryBodyPart).wearableType)

                // Non-worn clothing layer -> NotWorn (not RLVa)
                val notWornRes = session.takeOffWearableResult(WearableType.SHIRT)
                assertTrue(notWornRes is OutfitActionResult.NotWorn)
                val moveNotWorn = session.moveWearableLayerResult(UUID.randomUUID(), 1)
                assertTrue(moveNotWorn is OutfitActionResult.NotWorn)
                val moveZeroDelta = session.moveWearableLayerResult(UUID.randomUUID(), 0)
                assertTrue(moveZeroDelta is OutfitActionResult.Failed)

                // Sync wearables with 1 tattoo layer, then add a 2nd, and test moveWearableLayerResult.
                val tat1Id = UUID.randomUUID()
                val tat1AssetId = UUID.randomUUID()
                val tat2 = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Freckles",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.TATTOO.code,
                )
                val initialWearablesBody = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(1)
                    .uuid(tat1Id)
                    .uuid(tat1AssetId)
                    .u8(WearableType.TATTOO.code and 0xFF)
                    .toByteArray()
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, initialWearablesBody, true))
                val _ = session.wornWearables.awaitState(what = "initial tattoo wearable") {
                    it[WearableType.TATTOO]?.any { w -> w.itemId == tat1Id } == true
                }

                val singleLayerMove = session.moveWearableLayerResult(tat1Id, 1)
                assertTrue(singleLayerMove is OutfitActionResult.Failed)

                assertTrue(session.wearItemResult(tat2, replace = false) is OutfitActionResult.Success)
                val boundaryMove = session.moveWearableLayerResult(tat1Id, -1)
                assertTrue(boundaryMove is OutfitActionResult.Failed)

                val reorderOk = session.moveWearableLayerResult(tat1Id, 1)
                assertTrue(reorderOk is OutfitActionResult.Success)
                assertEquals(listOf(tat2.id, tat1Id), session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId })

                // Unsupported item -> UnsupportedItem (not RLVa)
                val unsupportedWear = session.wearItemResult(notecard)
                assertTrue(unsupportedWear is OutfitActionResult.UnsupportedItem)
                val unsupportedAttach = session.attachInventoryItemResult(notecard, 1)
                assertTrue(unsupportedAttach is OutfitActionResult.UnsupportedItem)
                val unsupportedRez = session.rezInventoryItemResult(notecard)
                assertTrue(unsupportedRez is OutfitActionResult.UnsupportedItem)

                // Mesh attach with Add flag (0x80) sends ptId | 0x80 on the wire
                val addPt = 2 or 0x80
                val attachRes = session.attachInventoryItemResult(meshItem, addPt)
                assertTrue(attachRes is OutfitActionResult.Success)

                val addPacketBody = sim.awaitPacket(Msg.RezSingleAttachmentFromInv)
                val reader = WireReader(addPacketBody)
                reader.uuid() // agentId
                reader.uuid() // sessionId
                val sentItemId = reader.uuid()
                reader.uuid() // ownerId
                val sentAttachPt = reader.u8()
                assertEquals(meshItem.id, sentItemId)
                assertEquals(addPt, sentAttachPt)

                // Mesh attach with Replace mode sends plain ptId (no 0x80 bit)
                val replacePt = 2
                val replaceRes = session.attachInventoryItemResult(meshItem, replacePt)
                assertTrue(replaceRes is OutfitActionResult.Success)
                val replacePacketBody = sim.awaitState(what = "2nd RezSingleAttachmentFromInv") { s ->
                    s.packets.filter { it.first == Msg.RezSingleAttachmentFromInv }.getOrNull(1)?.second
                }
                val replaceReader = WireReader(replacePacketBody)
                replaceReader.uuid() // agentId
                replaceReader.uuid() // sessionId
                assertEquals(meshItem.id, replaceReader.uuid())
                replaceReader.uuid() // ownerId
                assertEquals(replacePt, replaceReader.u8())

                // Connected detachWornObjectResult succeeds before RLVa @detach=n
                val detachOk = session.detachWornObjectResult(777L, "Top Right")
                assertTrue(detachOk is OutfitActionResult.Success)
                val _ = sim.awaitPacket(Msg.ObjectDetach)

                // RLVa restriction -> BlockedByRlva
                session.rlva.enabled = true
                val rlvRelayId = UUID.randomUUID()
                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@addattach=n")
                val rlvaBlocked = session.attachInventoryItemResult(meshItem, 2)
                assertTrue(rlvaBlocked is OutfitActionResult.BlockedByRlva)
                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@addoutfit=n")
                val moveBlocked = session.moveWearableLayerResult(tat2.id, 1)
                assertTrue(moveBlocked is OutfitActionResult.BlockedByRlva)

                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@remattach=n")
                val detachBlocked = session.detachWornObjectResult(778L, "Top Left")
                assertTrue(detachBlocked is OutfitActionResult.BlockedByRlva)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun cofOnlyMoveWearableLayerChecksBoundariesSingleLayerFolderLinksAndRlva() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)

                val tat1 = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "COF Tat 1",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.TATTOO.code,
                )
                val tat2 = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "COF Tat 2",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.TATTOO.code,
                )
                val singleShirt = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "COF Single Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                )
                val tat1Link = InventoryItem(UUID.randomUUID(), cofId, tat1.name, ViewerSession.AT_LINK, 18, "@1400", tat1.id, flags = tat1.flags)
                val tat2Link = InventoryItem(UUID.randomUUID(), cofId, tat2.name, ViewerSession.AT_LINK, 18, "@1401", tat2.id, flags = tat2.flags)
                val shirtLink = InventoryItem(UUID.randomUUID(), cofId, singleShirt.name, ViewerSession.AT_LINK, 18, "@400", singleShirt.id, flags = singleShirt.flags)
                val folderLink = InventoryItem(UUID.randomUUID(), cofId, "Outfit Link", 25, 8, "", outfitsId)

                val field = ViewerSession::class.java.getDeclaredField("_inventory")
                field.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val invFlow = field.get(session) as kotlinx.coroutines.flow.MutableStateFlow<app.linkpoint.core.model.InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        rootId to listOf(tat1, tat2, singleShirt),
                        cofId to listOf(folderLink, tat2Link, shirtLink, tat1Link),
                    ),
                    loaded = setOf(rootId, cofId),
                )

                // AT_LINK_FOLDER is skipped -> NotWorn
                assertTrue(session.moveWearableLayerResult(folderLink.id, 1) is OutfitActionResult.NotWorn)

                // Single COF-only layer -> Failed
                assertTrue(session.moveWearableLayerResult(singleShirt.id, 1) is OutfitActionResult.Failed)

                // Boundary checks on COF-only stack sorted by @1400 (bottom) and @1401 (top)
                assertTrue(session.moveWearableLayerResult(tat1.id, -1) is OutfitActionResult.Failed)
                assertTrue(session.moveWearableLayerResult(tat2.id, 1) is OutfitActionResult.Failed)
                assertTrue(session.moveWearableLayerResult(tat1Link.id, -1) is OutfitActionResult.Failed)
                assertTrue(session.moveWearableLayerResult(tat2Link.id, 1) is OutfitActionResult.Failed)

                // RLVa restriction blocks reordering COF-only stacks
                session.rlva.enabled = true
                val rlvRelayId = UUID.randomUUID()
                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@remoutfit:tattoo=n")
                assertTrue(session.moveWearableLayerResult(tat1.id, 1) is OutfitActionResult.BlockedByRlva)
                assertTrue(session.moveWearableLayerResult(tat2Link.id, -1) is OutfitActionResult.BlockedByRlva)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun moveWearableLayerEnforcesRlvSharedFolderDetachLocksAndPreservesOrderAndCofLinks() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)

                val rlvRootId = UUID.randomUUID()
                val rlvOutfitsId = UUID.randomUUID()
                val rlvLockedId = UUID.randomUUID()
                val lockedTat = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rlvLockedId,
                    name = "Locked RLV Tattoo",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.TATTOO.code,
                )
                val unlockedTat = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Unlocked Tattoo",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.TATTOO.code,
                )
                val lockedTatLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = cofId,
                    name = lockedTat.name,
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "@1400",
                    assetId = lockedTat.id,
                    flags = lockedTat.flags,
                )
                val unlockedTatLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = cofId,
                    name = unlockedTat.name,
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "@1401",
                    assetId = unlockedTat.id,
                    flags = unlockedTat.flags,
                )

                val field = ViewerSession::class.java.getDeclaredField("_inventory")
                field.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val invFlow = field.get(session) as kotlinx.coroutines.flow.MutableStateFlow<app.linkpoint.core.model.InventoryState>
                invFlow.value = invFlow.value.copy(
                    folders = invFlow.value.folders + mapOf(
                        rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                        rlvOutfitsId to InventoryFolder(rlvOutfitsId, rlvRootId, "Outfits", -1, 1),
                        rlvLockedId to InventoryFolder(rlvLockedId, rlvOutfitsId, "Locked", -1, 1),
                    ),
                    items = mapOf(
                        rootId to listOf(unlockedTat),
                        rlvLockedId to listOf(lockedTat),
                        cofId to listOf(lockedTatLink, unlockedTatLink),
                    ),
                    loaded = setOf(rootId, cofId, rlvRootId, rlvOutfitsId, rlvLockedId),
                )

                val initialWearablesBody = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(2)
                    .uuid(lockedTat.id)
                    .uuid(lockedTat.assetId!!)
                    .u8(WearableType.TATTOO.code and 0xFF)
                    .uuid(unlockedTat.id)
                    .uuid(unlockedTat.assetId!!)
                    .u8(WearableType.TATTOO.code and 0xFF)
                    .toByteArray()
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, initialWearablesBody, true))
                val _ = session.wornWearables.awaitState(what = "two tattoos worn") {
                    it[WearableType.TATTOO]?.map { w -> w.itemId } == listOf(lockedTat.id, unlockedTat.id)
                }

                val notices = mutableListOf<ViewerNotice>()
                val noticeJob = launch(Dispatchers.Unconfined) {
                    session.notices.collect { notices += it }
                }
                try {
                    session.rlva.enabled = true
                    val rlvRelayId = UUID.randomUUID()

                    fun assertOrderAndCofUnchanged() {
                        assertEquals(
                            listOf(lockedTat.id, unlockedTat.id),
                            session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
                        )
                        val cofDescriptions = session.inventory.value.items[cofId].orEmpty().associate { it.id to it.description }
                        assertEquals("@1400", cofDescriptions[lockedTatLink.id])
                        assertEquals("@1401", cofDescriptions[unlockedTatLink.id])
                    }

                    // 1. @sharedunwear=n blocks moving both the #RLV-locked layer and an unlocked layer past it.
                    val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@sharedunwear=n")
                    notices.clear()
                    val sharedUnwearLocked = session.moveWearableLayerResult(lockedTat.id, 1)
                    assertTrue("Expected BlockedByRlva for @sharedunwear=n, got $sharedUnwearLocked", sharedUnwearLocked is OutfitActionResult.BlockedByRlva)
                    assertTrue(
                        (notices.lastOrNull() as? ViewerNotice.Error)?.typedReason is SessionNoticeReason.RlvaDetachSharedFolderRestricted,
                    )
                    val sharedUnwearUnlocked = session.moveWearableLayerResult(unlockedTat.id, -1)
                    assertTrue("Moving unlocked layer past locked #RLV layer must be blocked, got $sharedUnwearUnlocked", sharedUnwearUnlocked is OutfitActionResult.BlockedByRlva)
                    val sharedUnwearLink = session.moveWearableLayerResult(unlockedTatLink.id, -1)
                    assertTrue("Moving via COF link ID must also be blocked, got $sharedUnwearLink", sharedUnwearLink is OutfitActionResult.BlockedByRlva)
                    assertOrderAndCofUnchanged()

                    // 2. Exact @detach:<folder>=n blocks reordering.
                    val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@sharedunwear=y,detach:Outfits/Locked=n")
                    notices.clear()
                    val exactBlocked = session.moveWearableLayerResult(lockedTat.id, 1)
                    assertTrue("Expected BlockedByRlva for @detach:Outfits/Locked=n, got $exactBlocked", exactBlocked is OutfitActionResult.BlockedByRlva)
                    assertTrue(
                        (notices.lastOrNull() as? ViewerNotice.Error)?.typedReason is SessionNoticeReason.RlvaDetachSharedFolderRestricted,
                    )
                    assertTrue(session.moveWearableLayerResult(unlockedTat.id, -1) is OutfitActionResult.BlockedByRlva)
                    assertOrderAndCofUnchanged()

                    // 3. Recursive @detachall:<folder>=n blocks reordering.
                    val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@detach:Outfits/Locked=y,detachall:Outfits=n")
                    notices.clear()
                    val recursiveBlocked = session.moveWearableLayerResult(lockedTat.id, 1)
                    assertTrue("Expected BlockedByRlva for @detachall:Outfits=n, got $recursiveBlocked", recursiveBlocked is OutfitActionResult.BlockedByRlva)
                    assertTrue(
                        (notices.lastOrNull() as? ViewerNotice.Error)?.typedReason is SessionNoticeReason.RlvaDetachSharedFolderRestricted,
                    )
                    assertTrue(session.moveWearableLayerResult(unlockedTat.id, -1) is OutfitActionResult.BlockedByRlva)
                    assertOrderAndCofUnchanged()

                    // 4. Outfit-level @remoutfit:<slot>=n preserves RlvaReorderWearableRestricted typedReason.
                    val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@detachall:Outfits=y,remoutfit:tattoo=n")
                    notices.clear()
                    val outfitBlocked = session.moveWearableLayerResult(lockedTat.id, 1)
                    assertTrue(outfitBlocked is OutfitActionResult.BlockedByRlva)
                    assertEquals(
                        SessionNoticeReason.RlvaReorderWearableRestricted(WearableType.TATTOO),
                        (notices.lastOrNull() as? ViewerNotice.Error)?.typedReason,
                    )
                    assertOrderAndCofUnchanged()

                    // 5. Clearing RLVa locks restores normal reordering.
                    val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@clear")
                    val unlockedRes = session.moveWearableLayerResult(lockedTat.id, 1)
                    assertTrue("Unlocked reorder should succeed, got $unlockedRes", unlockedRes is OutfitActionResult.Success)
                    assertEquals(
                        listOf(unlockedTat.id, lockedTat.id),
                        session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
                    )
                } finally {
                    noticeJob.cancel()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun toUserMessageFormatsAllVariantsWithBlankFallbacksAndPreservesToString() {
        assertEquals("Outfit action succeeded.", OutfitActionResult.Success().toUserMessage())
        assertEquals("Outfit action succeeded.", OutfitActionResult.Success(detail = "   ").toUserMessage())
        assertEquals("Wore 2 items.", OutfitActionResult.Success(itemCount = 2, detail = "Wore 2 items.").toUserMessage())

        assertEquals(
            "Not connected to Second Life. Connect first to make outfit changes.",
            OutfitActionResult.NotConnected.toUserMessage(),
        )

        assertEquals(
            "Locked by RLVa",
            OutfitActionResult.BlockedByRlva("Locked by RLVa").toUserMessage(),
        )
        assertEquals(
            "Action is restricted by RLVa.",
            OutfitActionResult.BlockedByRlva(null).toUserMessage(),
        )
        assertEquals(
            "Action is restricted by RLVa.",
            OutfitActionResult.BlockedByRlva("   ").toUserMessage(),
        )

        assertEquals(
            "Cannot remove required Shape without a replacement.",
            OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE).toUserMessage(),
        )
        assertEquals(
            "Cannot remove required body part without a replacement.",
            OutfitActionResult.MandatoryBodyPart(null).toUserMessage(),
        )

        assertEquals(
            "Notecards cannot be worn.",
            OutfitActionResult.UnsupportedItem(7, "Notecards cannot be worn.").toUserMessage(),
        )
        assertEquals(
            "This item type cannot be worn, attached, or rezzed.",
            OutfitActionResult.UnsupportedItem(7, null).toUserMessage(),
        )
        assertEquals(
            "This item type cannot be worn, attached, or rezzed.",
            OutfitActionResult.UnsupportedItem(7, "  ").toUserMessage(),
        )

        assertEquals(
            "Shirt is not currently worn.",
            OutfitActionResult.NotWorn("Shirt is not currently worn.").toUserMessage(),
        )
        assertEquals(
            "Item is not currently worn.",
            OutfitActionResult.NotWorn(null).toUserMessage(),
        )
        assertEquals(
            "Item is not currently worn.",
            OutfitActionResult.NotWorn("\t").toUserMessage(),
        )

        assertEquals(
            "Network timeout",
            OutfitActionResult.Failed("Network timeout").toUserMessage(),
        )
        assertEquals(
            "Outfit action failed.",
            OutfitActionResult.Failed("").toUserMessage(),
        )
        assertEquals(
            "Outfit action failed.",
            OutfitActionResult.Failed("   ").toUserMessage(),
        )

        // Default Kotlin toString() remains structured for logs and test assertions.
        assertEquals("NotConnected", OutfitActionResult.NotConnected.toString())
        assertEquals("BlockedByRlva(reason=Locked)", OutfitActionResult.BlockedByRlva("Locked").toString())
        assertEquals("Failed(reason=boom)", OutfitActionResult.Failed("boom").toString())
    }

    @Test
    fun bulkWearAndDetachPopulateFormattedErrorsAndTypedOutfitFailures() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)

                val notecard = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Readme",
                    assetType = 7,
                    invType = 7,
                    description = "",
                    assetId = UUID.randomUUID(),
                )
                val unwornShirt = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Unworn Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                )
                val meshItem = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = objectsId,
                    name = "Locked Collar",
                    assetType = 49,
                    invType = 22,
                    description = "",
                    assetId = UUID.randomUUID(),
                )

                session.rlva.enabled = true
                val rlvRelayId = UUID.randomUUID()
                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@addattach=n")

                val wearBulk = session.wearOrAddItemsBulkAsync(listOf(notecard, meshItem))
                assertEquals(0, wearBulk.succeeded)
                assertEquals(2, wearBulk.failed)
                assertEquals(setOf(notecard.id, meshItem.id), wearBulk.failedIds)
                assertEquals(2, wearBulk.outfitFailures.size)
                assertTrue(wearBulk.outfitFailures[0] is OutfitActionResult.UnsupportedItem)
                assertTrue(wearBulk.outfitFailures[1] is OutfitActionResult.BlockedByRlva)
                assertEquals(
                    wearBulk.outfitFailures.map { it.toUserMessage() },
                    wearBulk.errors,
                )
                assertFalse(wearBulk.errors.any { it.contains("UnsupportedItem(") || it.contains("BlockedByRlva(") })

                val shapeBodyPart = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Default Shape",
                    assetType = 13,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHAPE.code,
                )
                val detachBulk = session.detachItemsBulkAsync(listOf(unwornShirt, shapeBodyPart))
                assertEquals(0, detachBulk.succeeded)
                assertEquals(2, detachBulk.failed)
                assertEquals(setOf(unwornShirt.id, shapeBodyPart.id), detachBulk.failedIds)
                assertEquals(2, detachBulk.outfitFailures.size)
                assertTrue(detachBulk.outfitFailures[0] is OutfitActionResult.NotWorn)
                assertTrue(detachBulk.outfitFailures[1] is OutfitActionResult.MandatoryBodyPart)
                assertEquals(
                    detachBulk.outfitFailures.map { it.toUserMessage() },
                    detachBulk.errors,
                )
                assertFalse(detachBulk.errors.any { it.contains("NotWorn(") || it.contains("MandatoryBodyPart(") })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun defaultOneArgAttachInventoryItemResultStacksAdditivelyAndPreservesExplicitReplace() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val session = ViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)

                val meshItem = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = objectsId,
                    name = "Additive Mesh Bracelet",
                    assetType = 49,
                    invType = 22,
                    description = "",
                    assetId = UUID.randomUUID(),
                )
                val existingTatId = UUID.randomUUID()
                val existingTatAssetId = UUID.randomUUID()
                val stackedTat = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Stacked BoM Freckles",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.TATTOO.code,
                )
                val secondStackedTat = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = rootId,
                    name = "Stacked BoM Blush",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.TATTOO.code,
                )

                val initialWearablesBody = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(1)
                    .uuid(existingTatId)
                    .uuid(existingTatAssetId)
                    .u8(WearableType.TATTOO.code and 0xFF)
                    .toByteArray()
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, initialWearablesBody, true))
                val _ = session.wornWearables.awaitState(what = "initial BoM tattoo layer") {
                    it[WearableType.TATTOO]?.any { w -> w.itemId == existingTatId } == true
                }

                // 1-argument attachInventoryItemResult(item) sends 0x80 on RezSingleAttachmentFromInv
                assertTrue(session.attachInventoryItemResult(meshItem) is OutfitActionResult.Success)
                val defaultAddBody = sim.awaitState(what = "1st RezSingleAttachmentFromInv (default add)") { s ->
                    s.packets.filter { it.first == Msg.RezSingleAttachmentFromInv }.getOrNull(0)?.second
                }
                val defaultAddReader = WireReader(defaultAddBody)
                defaultAddReader.uuid() // agentId
                defaultAddReader.uuid() // sessionId
                assertEquals(meshItem.id, defaultAddReader.uuid())
                defaultAddReader.uuid() // ownerId
                assertEquals(Messages.ATTACHMENT_ADD_FLAG, defaultAddReader.u8())

                // 1-argument attachInventoryItemResult(wearable) preserves stacked BoM layers
                assertTrue(session.attachInventoryItemResult(stackedTat) is OutfitActionResult.Success)
                assertEquals(
                    listOf(existingTatId, stackedTat.id),
                    session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
                )

                // Under RLVa removal locks (@remattach=n, @remoutfit=n), 1-arg additive succeeds while explicit replace is blocked
                session.rlva.enabled = true
                val rlvRelayId = UUID.randomUUID()
                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@remattach=n")
                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@remoutfit=n")

                assertTrue(session.attachInventoryItemResult(meshItem) is OutfitActionResult.Success)
                assertTrue(session.attachInventoryItemResult(secondStackedTat) is OutfitActionResult.Success)
                assertEquals(
                    listOf(existingTatId, stackedTat.id, secondStackedTat.id),
                    session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
                )
                assertTrue(session.attachInventoryItemResult(meshItem, 0) is OutfitActionResult.BlockedByRlva)
                assertTrue(session.attachInventoryItemResult(meshItem, add = false) is OutfitActionResult.BlockedByRlva)
                assertTrue(session.attachInventoryItemResult(secondStackedTat, 0) is OutfitActionResult.BlockedByRlva)

                // Clear RLVa removal locks and verify explicit replace callers still clear bit 0x80
                val _ = session.rlva.processCommand(rlvRelayId, "RLV Relay", "@clear")

                assertTrue(session.attachInventoryItemResult(meshItem, 0) is OutfitActionResult.Success)
                val defaultReplaceBody = sim.awaitState(what = "3rd RezSingleAttachmentFromInv (default replace)") { s ->
                    s.packets.filter { it.first == Msg.RezSingleAttachmentFromInv }.getOrNull(2)?.second
                }
                val defaultReplaceReader = WireReader(defaultReplaceBody)
                defaultReplaceReader.uuid() // agentId
                defaultReplaceReader.uuid() // sessionId
                assertEquals(meshItem.id, defaultReplaceReader.uuid())
                defaultReplaceReader.uuid() // ownerId
                assertEquals(0, defaultReplaceReader.u8())

                assertTrue(session.attachInventoryItemResult(meshItem, 2) is OutfitActionResult.Success)
                val headReplaceBody = sim.awaitState(what = "4th RezSingleAttachmentFromInv (point 2 replace)") { s ->
                    s.packets.filter { it.first == Msg.RezSingleAttachmentFromInv }.getOrNull(3)?.second
                }
                val headReplaceReader = WireReader(headReplaceBody)
                headReplaceReader.uuid() // agentId
                headReplaceReader.uuid() // sessionId
                assertEquals(meshItem.id, headReplaceReader.uuid())
                headReplaceReader.uuid() // ownerId
                assertEquals(2, headReplaceReader.u8())

                assertTrue(session.attachInventoryItemResult(meshItem, add = false) is OutfitActionResult.Success)
                val namedReplaceBody = sim.awaitState(what = "5th RezSingleAttachmentFromInv (named add=false)") { s ->
                    s.packets.filter { it.first == Msg.RezSingleAttachmentFromInv }.getOrNull(4)?.second
                }
                val namedReplaceReader = WireReader(namedReplaceBody)
                namedReplaceReader.uuid() // agentId
                namedReplaceReader.uuid() // sessionId
                assertEquals(meshItem.id, namedReplaceReader.uuid())
                namedReplaceReader.uuid() // ownerId
                assertEquals(0, namedReplaceReader.u8())
            } finally {
                scope.cancel()
            }
        }
    }
}
