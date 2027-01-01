package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableLayerOrderCodec
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.ActiveGesture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class TryOnAndOutfitStateHardeningTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private data class DecodedMultiAttachPacket(
        val compoundMsgId: UUID,
        val totalObjects: Int,
        val firstDetachAll: Boolean,
        val items: List<Pair<UUID, Int>>,
    )

    private fun decodeRezMultipleAttachmentsFromInv(body: ByteArray): DecodedMultiAttachPacket {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val compoundMsgId = r.uuid()
        val totalObjects = r.u8()
        val firstDetachAll = r.bool()
        val count = r.u8()
        val items = List(count) {
            val itemId = r.uuid()
            val _ = r.uuid() // OwnerID
            val attachmentPt = r.u8()
            val _ = r.u32() // ItemFlags
            val _ = r.u32() // GroupMask
            val _ = r.u32() // EveryoneMask
            val _ = r.u32() // NextOwnerMask
            val _ = r.str1() // Name
            val _ = r.str1() // Description
            itemId to attachmentPt
        }
        return DecodedMultiAttachPacket(
            compoundMsgId = compoundMsgId,
            totalObjects = totalObjects,
            firstDetachAll = firstDetachAll,
            items = items,
        )
    }

    private fun decodeAgentSetAppearanceSerial(body: ByteArray): Long {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        return r.u32()
    }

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
        seedCapability = "https://sim.test/seed",
        firstName = "Hardening",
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

    private fun setActiveGestures(session: ViewerSession, gestures: List<ActiveGesture>) {
        val field = ViewerSession::class.java.getDeclaredField("_activeGestures")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<List<ActiveGesture>>
        flow.value = gestures
    }

    private fun injectWornWearables(
        sim: FakeSim,
        serial: Long,
        entries: List<Triple<UUID, UUID, WearableType>>,
    ) {
        val w = WireWriter()
            .uuid(sim.agent)
            .uuid(UUID.randomUUID())
            .u32(serial)
            .u8(entries.size)
        for ((itemId, assetId, type) in entries) {
            val _ = w.uuid(itemId).uuid(assetId).u8(type.code)
        }
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
    }

    @Test
    fun revertToTryOnSnapshotReportsFailureWhenCofRemoveOrSyncFails() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val shirtBaseId = UUID.randomUUID()
        val shirtDemoId = UUID.randomUUID()
        val cofDemoLinkId = UUID.randomUUID()

        val shirtBase = InventoryItem(
            id = shirtBaseId,
            parentId = clothingId,
            name = "Base Shirt",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
            assetId = UUID.randomUUID(),
        )
        val shirtDemo = InventoryItem(
            id = shirtDemoId,
            parentId = clothingId,
            name = "Demo Shirt",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
            assetId = UUID.randomUUID(),
        )
        val cofDemoLink = InventoryItem(
            id = cofDemoLinkId,
            parentId = cofId,
            name = "Demo Shirt",
            description = "",
            assetType = 24,
            invType = 18,
            flags = WearableType.SHIRT.code,
            assetId = shirtDemoId,
        )

        // FetchInventoryDescendents2 returns HTTP 500 so cofCoordinator.removeLinksMatching fails
        // even when addOk is true (no itemsToLink to add).
        val failingHttp = object : Http {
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
                    Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv")).toByteArray(),
                )

                else -> HttpResponse(500, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(failingHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(clothingId, rootId, "Clothing", 5, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    // Leave cofId unloaded so removeLinksMatching fails to load COF and returns false.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                clothingId to listOf(shirtBase, shirtDemo),
                                cofId to listOf(cofDemoLink),
                            ),
                            loaded = setOf(rootId, clothingId),
                        ),
                    )

                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(shirtDemoId, shirtDemo.assetId!!, WearableType.SHIRT)),
                    )
                    val _ = session.wornWearables.awaitState(what = "demo shirt worn") {
                        it[WearableType.SHIRT]?.any { w -> w.itemId == shirtDemoId } == true
                    }

                    // Baseline has NO shirt (so itemsToLink is empty -> addOk is true, only removeLinksMatching runs).
                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = emptySet(),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = emptyMap(),
                    )

                    val result = session.revertToTryOnSnapshotResult(baseline)
                    assertNotNull(
                        "revertToTryOnSnapshotResult must report failureMessage when removeLinksMatching returns false",
                        result.failureMessage,
                    )
                    assertFalse("Failed COF revert must not report full revert", result.isFullRevert)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotRespectsGlobalAddOutfitLockAndReorderOnlyRlvaLocks() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val shirtBaseId = UUID.randomUUID()
        val alpha1Id = UUID.randomUUID()
        val alpha2Id = UUID.randomUUID()

        val shirtBase = InventoryItem(
            id = shirtBaseId,
            parentId = clothingId,
            name = "Base Shirt",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
            assetId = UUID.randomUUID(),
        )
        val alpha1 = InventoryItem(
            id = alpha1Id,
            parentId = clothingId,
            name = "Alpha 1",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.ALPHA.code,
            assetId = UUID.randomUUID(),
        )
        val alpha2 = InventoryItem(
            id = alpha2Id,
            parentId = clothingId,
            name = "Alpha 2",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.ALPHA.code,
            assetId = UUID.randomUUID(),
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(clothingId, rootId, "Clothing", 5, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(clothingId to listOf(shirtBase, alpha1, alpha2)),
                            loaded = setOf(rootId, cofId, clothingId),
                        ),
                    )

                    // Currently wearing only alpha2, alpha1 (reversed order) and NO shirt.
                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(
                            Triple(alpha2Id, alpha2.assetId!!, WearableType.ALPHA),
                            Triple(alpha1Id, alpha1.assetId!!, WearableType.ALPHA),
                        ),
                    )
                    val _ = session.wornWearables.awaitState(what = "reordered alphas worn") {
                        it[WearableType.ALPHA]?.map { w -> w.itemId } == listOf(alpha2Id, alpha1Id)
                    }

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(shirtBaseId, alpha1Id, alpha2Id),
                        wearableOrderDescriptions = mapOf(
                            alpha1Id to WearableLayerOrderCodec.format(WearableType.ALPHA, 0).orEmpty(),
                            alpha2Id to WearableLayerOrderCodec.format(WearableType.ALPHA, 1).orEmpty(),
                        ),
                        wearablesBySlot = mapOf(
                            WearableType.SHIRT to listOf(
                                WornWearable(WearableType.SHIRT, shirtBaseId, shirtBase.assetId!!, "Base Shirt"),
                            ),
                            WearableType.ALPHA to listOf(
                                WornWearable(WearableType.ALPHA, alpha1Id, alpha1.assetId, "Alpha 1"),
                                WornWearable(WearableType.ALPHA, alpha2Id, alpha2.assetId, "Alpha 2"),
                            ),
                        ),
                        attachmentsByItemId = emptyMap(),
                    )

                    // Enable global @addoutfit=n lock -> must block BOTH Shirt add and Alpha reorder-only revert!
                    val lockObjectId = UUID.randomUUID()
                    session.rlva.enabled = true
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@addoutfit=n")

                    val result = session.revertToTryOnSnapshotResult(baseline)
                    val blockedLabels = result.blockedSlots.map { it.slotLabel }.toSet()
                    assertTrue(
                        "Global @addoutfit=n must block restoring removed Shirt slot, got $blockedLabels",
                        WearableType.SHIRT.label in blockedLabels,
                    )
                    assertTrue(
                        "Global @addoutfit=n must block reorder-only Alpha slot revert, got $blockedLabels",
                        WearableType.ALPHA.label in blockedLabels,
                    )
                    assertEquals(
                        "Blocked reorder must keep current Alpha order unchanged",
                        listOf(alpha2Id, alpha1Id),
                        session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId },
                    )

                    // Also verify slot-scoped restoreTryOnWearableSlotOrderResult blocks under @remoutfit:alpha=n.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@clear")
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@remoutfit:alpha=n")
                    val slotReorderRes = session.restoreTryOnWearableSlotOrderResult(baseline, WearableType.ALPHA)
                    assertTrue(
                        "Slot-scoped reorder must be blocked by RLVa @remoutfit:alpha=n, got $slotReorderRes",
                        slotReorderRes is OutfitActionResult.BlockedByRlva,
                    )

                    // Clear RLVa locks -> slot-scoped reorder restores ONLY Alpha order without touching Shirt.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@clear")
                    val unlockedRes = session.restoreTryOnWearableSlotOrderResult(baseline, WearableType.ALPHA)
                    assertTrue("Unlocked slot-scoped reorder must succeed, got $unlockedRes", unlockedRes.isSuccess)
                    assertEquals(
                        listOf(alpha1Id, alpha2Id),
                        session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId },
                    )
                    assertNull(
                        "Slot-scoped Alpha reorder must not touch Shirt slot",
                        session.wornWearables.value[WearableType.SHIRT],
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun restoreTryOnWearableSlotOrderEnforcesRlvSharedFolderDetachLocksAndPreservesOrderAndCofLinks() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val rlvOutfitsId = UUID.randomUUID()
        val rlvLockedId = UUID.randomUUID()
        val alphaLockedId = UUID.randomUUID()
        val alphaUnlockedId = UUID.randomUUID()

        val alphaLocked = InventoryItem(
            id = alphaLockedId,
            parentId = rlvLockedId,
            name = "RLV Locked Alpha",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.ALPHA.code,
            assetId = UUID.randomUUID(),
        )
        val alphaUnlocked = InventoryItem(
            id = alphaUnlockedId,
            parentId = clothingId,
            name = "Unlocked Alpha",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.ALPHA.code,
            assetId = UUID.randomUUID(),
        )
        val alphaUnlockedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = alphaUnlocked.name,
            description = "@1500",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            flags = WearableType.ALPHA.code,
            assetId = alphaUnlockedId,
        )
        val alphaLockedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = alphaLocked.name,
            description = "@1501",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            flags = WearableType.ALPHA.code,
            assetId = alphaLockedId,
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(
                                InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                                InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                                InventoryFolder(rlvOutfitsId, rlvRootId, "Outfits", -1, 1),
                                InventoryFolder(rlvLockedId, rlvOutfitsId, "Locked", -1, 1),
                            ),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                clothingId to listOf(alphaUnlocked),
                                rlvLockedId to listOf(alphaLocked),
                                cofId to listOf(alphaUnlockedLink, alphaLockedLink),
                            ),
                            loaded = setOf(rootId, cofId, clothingId, rlvRootId, rlvOutfitsId, rlvLockedId),
                        ),
                    )

                    // Currently wearing [alphaUnlocked, alphaLocked] (reversed from baseline).
                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(
                            Triple(alphaUnlockedId, alphaUnlocked.assetId!!, WearableType.ALPHA),
                            Triple(alphaLockedId, alphaLocked.assetId!!, WearableType.ALPHA),
                        ),
                    )
                    val _ = session.wornWearables.awaitState(what = "reordered alphas worn") {
                        it[WearableType.ALPHA]?.map { w -> w.itemId } == listOf(alphaUnlockedId, alphaLockedId)
                    }

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(alphaLockedId, alphaUnlockedId),
                        wearableOrderDescriptions = mapOf(
                            alphaLockedId to WearableLayerOrderCodec.format(WearableType.ALPHA, 0).orEmpty(),
                            alphaUnlockedId to WearableLayerOrderCodec.format(WearableType.ALPHA, 1).orEmpty(),
                        ),
                        wearablesBySlot = mapOf(
                            WearableType.ALPHA to listOf(
                                WornWearable(WearableType.ALPHA, alphaLockedId, alphaLocked.assetId, "RLV Locked Alpha"),
                                WornWearable(WearableType.ALPHA, alphaUnlockedId, alphaUnlocked.assetId, "Unlocked Alpha"),
                            ),
                        ),
                        attachmentsByItemId = emptyMap(),
                    )

                    fun assertOrderAndCofUnchanged() {
                        assertEquals(
                            listOf(alphaUnlockedId, alphaLockedId),
                            session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId },
                        )
                        val cofDescriptions = session.inventory.value.items[cofId].orEmpty().associate { it.id to it.description }
                        assertEquals("@1500", cofDescriptions[alphaUnlockedLink.id])
                        assertEquals("@1501", cofDescriptions[alphaLockedLink.id])
                    }

                    val lockObjectId = UUID.randomUUID()
                    session.rlva.enabled = true

                    // 1. @sharedunwear=n blocks restoring Alpha order.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@sharedunwear=n")
                    val sharedUnwearRes = session.restoreTryOnWearableSlotOrderResult(baseline, WearableType.ALPHA)
                    assertTrue(
                        "Slot-scoped reorder must be blocked by @sharedunwear=n, got $sharedUnwearRes",
                        sharedUnwearRes is OutfitActionResult.BlockedByRlva,
                    )
                    assertOrderAndCofUnchanged()

                    // 2. Exact @detach:<folder>=n blocks restoring Alpha order.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@sharedunwear=y,detach:Outfits/Locked=n")
                    val exactRes = session.restoreTryOnWearableSlotOrderResult(baseline, WearableType.ALPHA)
                    assertTrue(
                        "Slot-scoped reorder must be blocked by @detach:Outfits/Locked=n, got $exactRes",
                        exactRes is OutfitActionResult.BlockedByRlva,
                    )
                    assertOrderAndCofUnchanged()

                    // 3. Recursive @detachall:<folder>=n blocks restoring Alpha order.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@detach:Outfits/Locked=y,detachall:Outfits=n")
                    val recursiveRes = session.restoreTryOnWearableSlotOrderResult(baseline, WearableType.ALPHA)
                    assertTrue(
                        "Slot-scoped reorder must be blocked by @detachall:Outfits=n, got $recursiveRes",
                        recursiveRes is OutfitActionResult.BlockedByRlva,
                    )
                    assertOrderAndCofUnchanged()

                    // 4. Slot-level @remoutfit:<slot>=n still returns BlockedByRlva even when curLayers is empty.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@detachall:Outfits=y,remoutfit:shirt=n")
                    val emptySlotBlocked = session.restoreTryOnWearableSlotOrderResult(baseline, WearableType.SHIRT)
                    assertTrue(
                        "Empty slot under @remoutfit:shirt=n must still return BlockedByRlva, got $emptySlotBlocked",
                        emptySlotBlocked is OutfitActionResult.BlockedByRlva,
                    )

                    // 5. Clearing RLVa locks allows restoring Alpha order.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@clear")
                    val unlockedRes = session.restoreTryOnWearableSlotOrderResult(baseline, WearableType.ALPHA)
                    assertTrue("Unlocked slot-scoped reorder must succeed, got $unlockedRes", unlockedRes.isSuccess)
                    assertEquals(
                        listOf(alphaLockedId, alphaUnlockedId),
                        session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun wearOutfitFolderWithIncludeGesturesFalseSkipsDemoGesturesAndPreservesActiveGestures() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val demoFolderId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val demoGestureId = UUID.randomUUID()
        val baseGestureId = UUID.randomUUID()
        val baseGestureAssetId = UUID.randomUUID()

        val demoShirt = InventoryItem(
            id = shirtId,
            parentId = demoFolderId,
            name = "Demo Shirt",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
            assetId = UUID.randomUUID(),
        )
        val demoGesture = InventoryItem(
            id = demoGestureId,
            parentId = demoFolderId,
            name = "Demo Dance Gesture",
            description = "",
            assetType = 21,
            invType = 21,
            assetId = UUID.randomUUID(),
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(demoFolderId, rootId, "Demo Folder", 47, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val baseShapeId = UUID.randomUUID()
                    val baseShapeAssetId = UUID.randomUUID()
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                demoFolderId to listOf(demoShirt, demoGesture),
                                cofId to emptyList(),
                            ),
                            loaded = setOf(rootId, cofId, demoFolderId),
                        ),
                    )
                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(baseShapeId, baseShapeAssetId, WearableType.SHAPE)),
                    )
                    val _ = session.wornWearables.awaitState(what = "wearables synced") {
                        it[WearableType.SHAPE]?.any { w -> w.itemId == baseShapeId } == true
                    }
                    setActiveGestures(
                        session,
                        listOf(ActiveGesture(itemId = baseGestureId, assetId = baseGestureAssetId)),
                    )

                    val res = session.wearOutfitFolderResult(
                        folderId = demoFolderId,
                        replace = true,
                        includeGestures = false,
                    )
                    assertTrue("Expected try-on wear to succeed, got $res", res.isSuccess)
                    assertEquals(
                        "Base active gesture must remain untouched and demo gesture must not be activated",
                        listOf(baseGestureId),
                        session.activeGestures.value.map { it.itemId },
                    )
                    assertTrue(
                        "No ActivateGestures packet should be sent when includeGestures = false",
                        sim.packets.none { it.first == Msg.ActivateGestures },
                    )
                    assertTrue(
                        "No DeactivateGestures packet should be sent when includeGestures = false",
                        sim.packets.none { it.first == Msg.DeactivateGestures },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun performLegacyBakePreservesClothingParamsForNullUuidSlotsWhileResettingTrulyEmptySlots() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shirtItemId = UUID.randomUUID()

        val shirtSlider = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }
        val pantsSlider = VisualParams.slidersFor(WearableType.PANTS).first { it.paramIndex >= 0 }
        val shirtIdx = shirtSlider.paramIndex
        val pantsIdx = pantsSlider.paramIndex
        val defaultParams = VisualParams.defaultParams()
        val customShirtByte = if ((defaultParams[shirtIdx].toInt() and 0xFF) == 210) 140 else 210
        val customPantsByte = if ((defaultParams[pantsIdx].toInt() and 0xFF) == 205) 135 else 205
        val defaultPantsByte = defaultParams[pantsIdx].toInt() and 0xFF

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(buildLogin(sim, rootId, cofId))
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    // Worn SHIRT has NULL_UUID assetId (unresolved), PANTS slot is truly empty.
                    val initialBakeSerial = sim.packets
                        .filter { it.first == Msg.AgentSetAppearance }
                        .maxOfOrNull { decodeAgentSetAppearanceSerial(it.second) } ?: 0L
                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(shirtItemId, Messages.NULL_UUID, WearableType.SHIRT)),
                    )
                    val _ = session.wornWearables.awaitState(what = "shirt with NULL_UUID worn") {
                        it[WearableType.SHIRT]?.any { w -> w.itemId == shirtItemId } == true
                    }
                    // AgentSetAppearance is reliable UDP; FakeSim records retransmissions as well.
                    // A duplicate of a previous serial must not satisfy the initial-bake barrier.
                    val _ = sim.awaitState(timeoutMs = 6_000, what = "initial AgentWearablesUpdate bake") { s ->
                        s.packets.firstOrNull {
                            it.first == Msg.AgentSetAppearance &&
                                decodeAgentSetAppearanceSerial(it.second) > initialBakeSerial
                        }
                    }
                    val _ = session.appearanceSyncState.awaitState(what = "initial legacy bake terminal state") {
                        it is AppearanceSyncState.Succeeded || it is AppearanceSyncState.Failed
                    }

                    // Seed persisted visual params with custom non-default SHIRT and PANTS values.
                    val persisted = VisualParams.defaultParams().also {
                        it[shirtIdx] = customShirtByte.toByte()
                        it[pantsIdx] = customPantsByte.toByte()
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

                    val seeded = requireNotNull(session.scene.avatarAppearance(sim.agent)).persistedVisualParams
                    assertEquals(customShirtByte, seeded[shirtIdx].toInt() and 0xFF)
                    assertEquals(customPantsByte, seeded[pantsIdx].toInt() and 0xFF)

                    val beforeBakeSerial = sim.packets
                        .filter { it.first == Msg.AgentSetAppearance }
                        .maxOf { decodeAgentSetAppearanceSerial(it.second) }
                    session.rebakeAvatarTextures()
                    // Select the first newer serial, not a packet with the expected parameter values:
                    // the assertions below must still expose a genuine production regression.
                    val bakePkt = sim.awaitState(timeoutMs = 6_000, what = "legacy bake AgentSetAppearance") { s ->
                        s.packets.firstOrNull {
                            it.first == Msg.AgentSetAppearance &&
                                decodeAgentSetAppearanceSerial(it.second) > beforeBakeSerial
                        }
                    }

                    val sent = decodeAgentSetAppearanceVisualParams(bakePkt.second)
                    assertEquals(
                        "Worn SHIRT slot with NULL_UUID assetId must preserve existing clothing visual param",
                        customShirtByte,
                        sent[shirtIdx].toInt() and 0xFF,
                    )
                    assertEquals(
                        "Truly empty non-mandatory PANTS slot must still reset to default visual param",
                        defaultPantsByte,
                        sent[pantsIdx].toInt() and 0xFF,
                    )
                    assertNotEquals(customPantsByte, defaultPantsByte)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun publishDerivedOutfitsSnapshotRepublishesWhenLinkTargetLoadsInAnotherFolder() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitAId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val unrelatedId = UUID.randomUUID()
        val targetItemId = UUID.randomUUID()
        val linkItemId = UUID.randomUUID()

        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
        val clothing = InventoryFolder(clothingId, rootId, "Clothing", 5, 1)
        val unrelated = InventoryFolder(unrelatedId, rootId, "Textures", 0, 1)

        val outfitLink = InventoryItem(
            id = linkItemId,
            parentId = outfitAId,
            name = "Cyber Jacket Link",
            description = "",
            assetType = 24,
            invType = 18,
            flags = WearableType.JACKET.code,
            assetId = targetItemId,
        )
        val resolvedTarget = InventoryItem(
            id = targetItemId,
            parentId = clothingId,
            name = "Cyber Jacket Real Target",
            description = "",
            assetType = 5,
            invType = 18,
            flags = WearableType.JACKET.code,
            assetId = UUID.randomUUID(),
        )
        val unrelatedTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = unrelatedId,
            name = "Unrelated Brick Texture",
            description = "",
            assetType = 0,
            invType = 0,
            assetId = UUID.randomUUID(),
        )

        val okHttp = object : Http {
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

        withSessionScope { scope ->
            val session = createTestViewerSession(okHttp, scope)
            try {
                val baseFolders = mapOf(
                    rootId to root,
                    cofId to cof,
                    myOutfitsId to myOutfits,
                    outfitAId to outfitA,
                    clothingId to clothing,
                    unrelatedId to unrelated,
                )
                // Initial state: outfitA contains link to targetItemId, which is NOT loaded yet.
                setInventory(
                    session,
                    InventoryState(
                        rootId = rootId,
                        folders = baseFolders,
                        items = mapOf(outfitAId to listOf(outfitLink)),
                        loaded = setOf(rootId, cofId, myOutfitsId, outfitAId),
                    ),
                )
                val snap1 = session.outfitsInventorySnapshot.awaitState(what = "initial outfits snapshot") {
                    it.outfitFolderItems[outfitAId]?.size == 1
                }

                // 1. Unrelated folder update must leave outfitsInventorySnapshot reference-equal.
                // ViewerSession collects _inventory on Dispatchers.Unconfined, so snapshot publication is synchronous.
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = session.inventory.value.items + (unrelatedId to listOf(unrelatedTexture)),
                        loaded = session.inventory.value.loaded + unrelatedId,
                    ),
                )
                assertSame(
                    "Unrelated folder load must not republish outfitsInventorySnapshot",
                    snap1,
                    session.outfitsInventorySnapshot.value,
                )

                // 2. Loading the link target item in Clothing folder MUST republish outfitsInventorySnapshot.
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = session.inventory.value.items + (clothingId to listOf(resolvedTarget)),
                        loaded = session.inventory.value.loaded + clothingId,
                    ),
                )
                val snap2 = session.outfitsInventorySnapshot.awaitState(what = "snapshot updated after link target load") {
                    it.linkTargetRevision > snap1.linkTargetRevision
                }
                assertNotSame(
                    "Loading a referenced link target must publish a new outfitsInventorySnapshot",
                    snap1,
                    snap2,
                )
                assertEquals(snap1.linkTargetRevision + 1L, snap2.linkTargetRevision)
            } finally {
                session.logout()
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotClearsOrRestoresBaseOutfitFolderLinkEvenWhenItemsToLinkIsEmpty() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val triedOnOutfitId = UUID.randomUUID()
        val baselineOutfitId = UUID.randomUUID()
        val trashedBaselineOutfitId = UUID.randomUUID()
        val missingBaselineOutfitId = UUID.randomUUID()
        val triedOnFolderLinkId = UUID.randomUUID()
        val restoredBaselineFolderLinkId = UUID.randomUUID()

        val deletedItemIds = java.util.concurrent.CopyOnWriteArrayList<String>()
        val createdBodies = java.util.concurrent.CopyOnWriteArrayList<String>()

        val aisHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    deletedItemIds += url.substringAfterLast('/')
                    HttpResponse(200, ByteArray(0))
                }

                method == "POST" && url.startsWith("https://sim.test/ais/category/$cofId?tid=") -> {
                    createdBodies += body?.toString(Charsets.UTF_8).orEmpty()
                    HttpResponse(200, """{"item_id":"$restoredBaselineFolderLinkId"}""".toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val triedOnFolderLink = InventoryItem(
            id = triedOnFolderLinkId,
            parentId = cofId,
            name = "Tried-On Outfit",
            description = "",
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            assetId = triedOnOutfitId,
        )

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(aisHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(
                                InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                                InventoryFolder(trashId, rootId, "Trash", 14, 1),
                                InventoryFolder(triedOnOutfitId, myOutfitsId, "Tried-On Outfit", 47, 1),
                                InventoryFolder(baselineOutfitId, myOutfitsId, "Saved Baseline", 47, 1),
                                InventoryFolder(trashedBaselineOutfitId, trashId, "Trashed Baseline", 47, 1),
                            ),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }

                    // Helper to seed COF with only the tried-on AT_LINK_FOLDER (no item changes -> itemsToLink is empty).
                    fun seedTriedOnFolderLink() {
                        deletedItemIds.clear()
                        createdBodies.clear()
                        setInventory(
                            session,
                            session.inventory.value.copy(
                                items = mapOf(cofId to listOf(triedOnFolderLink)),
                                loaded = setOf(rootId, cofId, myOutfitsId, trashId),
                            ),
                        )
                    }

                    // 1) Custom baseline (baseOutfitFolderId == null): clears tried-on AT_LINK_FOLDER and activeBaseOutfitId.
                    seedTriedOnFolderLink()
                    val customBaseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = emptySet(),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = emptyMap(),
                    )
                    val customResult = session.revertToTryOnSnapshotResult(customBaseline)
                    assertNull("Custom baseline revert must succeed", customResult.failureMessage)
                    assertTrue(customResult.isFullRevert)
                    assertEquals(listOf(triedOnFolderLinkId.toString()), deletedItemIds.toList())
                    assertTrue("Custom baseline revert must not create any AT_LINK_FOLDER", createdBodies.isEmpty())
                    assertTrue(
                        "COF must have zero AT_LINK_FOLDER entries after custom-baseline revert",
                        session.inventory.value.items[cofId].orEmpty().none { it.assetType == ViewerSession.AT_LINK_FOLDER },
                    )
                    assertNull(session.activeBaseOutfitFolderId())
                    val customSnap = session.outfitsInventorySnapshot.value
                    assertNull("outfitsInventorySnapshot.activeBaseOutfitId must be null", customSnap.activeBaseOutfitId)
                    assertNull("outfitsInventorySnapshot.activeOutfitTitle must be null", customSnap.activeOutfitTitle)

                    // 2) Missing baseline folder: clears tried-on AT_LINK_FOLDER.
                    seedTriedOnFolderLink()
                    val missingBaseline = customBaseline.copy(baseOutfitFolderId = missingBaselineOutfitId)
                    val missingResult = session.revertToTryOnSnapshotResult(missingBaseline)
                    assertNull("Missing baseline folder revert must succeed", missingResult.failureMessage)
                    assertEquals(listOf(triedOnFolderLinkId.toString()), deletedItemIds.toList())
                    assertTrue(createdBodies.isEmpty())
                    assertNull(session.outfitsInventorySnapshot.value.activeBaseOutfitId)

                    // 3) Trashed baseline folder: clears tried-on AT_LINK_FOLDER.
                    seedTriedOnFolderLink()
                    val trashedBaseline = customBaseline.copy(baseOutfitFolderId = trashedBaselineOutfitId)
                    val trashedResult = session.revertToTryOnSnapshotResult(trashedBaseline)
                    assertNull("Trashed baseline folder revert must succeed", trashedResult.failureMessage)
                    assertEquals(listOf(triedOnFolderLinkId.toString()), deletedItemIds.toList())
                    assertTrue(createdBodies.isEmpty())
                    assertNull(session.outfitsInventorySnapshot.value.activeBaseOutfitId)

                    // 4) Valid baseline folder: replaces tried-on AT_LINK_FOLDER with baseline AT_LINK_FOLDER.
                    seedTriedOnFolderLink()
                    val validBaseline = customBaseline.copy(baseOutfitFolderId = baselineOutfitId)
                    val validResult = session.revertToTryOnSnapshotResult(validBaseline)
                    assertNull("Valid baseline folder revert must succeed", validResult.failureMessage)
                    assertEquals(listOf(triedOnFolderLinkId.toString()), deletedItemIds.toList())
                    assertEquals(1, createdBodies.size)
                    assertTrue(
                        "Created link must target baselineOutfitId",
                        createdBodies.single().contains(baselineOutfitId.toString()),
                    )
                    assertEquals(baselineOutfitId, session.activeBaseOutfitFolderId())
                    assertEquals(baselineOutfitId, session.outfitsInventorySnapshot.value.activeBaseOutfitId)
                    assertEquals("Saved Baseline", session.outfitsInventorySnapshot.value.activeOutfitTitle)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotReportsFailureAndMarksCofStaleWhenFolderLinkDeleteFails() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val triedOnOutfitId = UUID.randomUUID()
        val triedOnFolderLinkId = UUID.randomUUID()

        val failingDeleteHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") ->
                    HttpResponse(403, "Forbidden".toByteArray(Charsets.UTF_8))

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val triedOnFolderLink = InventoryItem(
            id = triedOnFolderLinkId,
            parentId = cofId,
            name = "Tried-On Outfit",
            description = "",
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            assetId = triedOnOutfitId,
        )

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(failingDeleteHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(
                                InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                                InventoryFolder(triedOnOutfitId, myOutfitsId, "Tried-On Outfit", 47, 1),
                            ),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(cofId to listOf(triedOnFolderLink)),
                            loaded = setOf(rootId, cofId, myOutfitsId),
                        ),
                    )

                    val customBaseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = emptySet(),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = emptyMap(),
                    )
                    val result = session.revertToTryOnSnapshotResult(customBaseline)
                    assertNotNull(
                        "Server failure deleting AT_LINK_FOLDER must populate failureMessage",
                        result.failureMessage,
                    )
                    assertFalse("Failed AT_LINK_FOLDER delete must not report full revert", result.isFullRevert)
                    assertFalse("COF must be marked stale on AT_LINK_FOLDER delete failure", cofId in session.inventory.value.loaded)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun `outfitsInventorySnapshot increments linkTargetRevision when ancestor folder of linked outfit item moves into and out of Trash`() {
        runBlocking {
            val rootId = UUID.randomUUID()
            val cofId = UUID.randomUUID()
            val myOutfitsId = UUID.randomUUID()
            val outfitAId = UUID.randomUUID()
            val trashId = UUID.randomUUID()
            val wardrobeId = UUID.randomUUID()
            val jacketsId = UUID.randomUUID()
            val unrelatedId = UUID.randomUUID()
            val linkItemId = UUID.randomUUID()
            val targetItemId = UUID.randomUUID()

            val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
            val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
            val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
            val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
            val trash = InventoryFolder(trashId, rootId, "Trash", 14, 1)
            val wardrobe = InventoryFolder(wardrobeId, rootId, "Wardrobe", 5, 1)
            val jackets = InventoryFolder(jacketsId, wardrobeId, "Jackets", 5, 1)
            val unrelated = InventoryFolder(unrelatedId, rootId, "Textures", 0, 1)

            val outfitLink = InventoryItem(
                id = linkItemId,
                parentId = outfitAId,
                name = "Cyber Jacket Link",
                description = "",
                assetType = 24,
                invType = 18,
                flags = WearableType.JACKET.code,
                assetId = targetItemId,
            )
            val jacketTarget = InventoryItem(
                id = targetItemId,
                parentId = jacketsId,
                name = "Cyber Jacket Real Target",
                description = "",
                assetType = 5,
                invType = 18,
                flags = WearableType.JACKET.code,
                assetId = UUID.randomUUID(),
            )

            val okHttp = object : Http {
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

            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    val baseFolders = mapOf(
                        rootId to root,
                        cofId to cof,
                        myOutfitsId to myOutfits,
                        outfitAId to outfitA,
                        trashId to trash,
                        wardrobeId to wardrobe,
                        jacketsId to jackets,
                        unrelatedId to unrelated,
                    )
                    setInventory(
                        session,
                        InventoryState(
                            rootId = rootId,
                            folders = baseFolders,
                            items = mapOf(
                                outfitAId to listOf(outfitLink),
                                jacketsId to listOf(jacketTarget),
                            ),
                            loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, jacketsId),
                        ),
                    )
                    val snap1 = session.outfitsInventorySnapshot.awaitState(what = "initial outfits snapshot") {
                        it.outfitFolderItems[outfitAId]?.size == 1
                    }
                    assertFalse(session.inventory.value.isItemByIdInitialized())

                    // 1. Moving an unrelated folder into Trash must keep outfitsInventorySnapshot reference-equal.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            folders = session.inventory.value.folders + (unrelatedId to unrelated.copy(parentId = trashId)),
                        ),
                    )
                    assertSame(
                        "Moving an unrelated folder into Trash must not republish outfitsInventorySnapshot",
                        snap1,
                        session.outfitsInventorySnapshot.value,
                    )
                    assertFalse(session.inventory.value.isItemByIdInitialized())

                    // 2. Moving the ancestor folder (Wardrobe) into Trash must increment linkTargetRevision.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            folders = session.inventory.value.folders + (wardrobeId to wardrobe.copy(parentId = trashId)),
                        ),
                    )
                    val snap2 = session.outfitsInventorySnapshot.awaitState(what = "snapshot updated after ancestor folder trashed") {
                        it.linkTargetRevision > snap1.linkTargetRevision
                    }
                    assertNotSame(snap1, snap2)
                    assertEquals(snap1.linkTargetRevision + 1L, snap2.linkTargetRevision)
                    assertTrue(session.inventory.value.isItemOrTargetInTrash(outfitLink, resolved = jacketTarget))

                    // 3. Restoring the ancestor folder (Wardrobe) from Trash must increment linkTargetRevision again.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            folders = session.inventory.value.folders + (wardrobeId to wardrobe.copy(parentId = rootId)),
                        ),
                    )
                    val snap3 = session.outfitsInventorySnapshot.awaitState(what = "snapshot updated after ancestor folder restored") {
                        it.linkTargetRevision > snap2.linkTargetRevision
                    }
                    assertNotSame(snap2, snap3)
                    assertEquals(snap2.linkTargetRevision + 1L, snap3.linkTargetRevision)
                    assertFalse(session.inventory.value.isItemOrTargetInTrash(outfitLink, resolved = jacketTarget))
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun `outfitsInventorySnapshot tracks multi-hop AT_LINK chains and guards against link cycles`() {
        runBlocking {
            val rootId = UUID.randomUUID()
            val cofId = UUID.randomUUID()
            val myOutfitsId = UUID.randomUUID()
            val outfitAId = UUID.randomUUID()
            val trashId = UUID.randomUUID()
            val linksFolderId = UUID.randomUUID()
            val clothingId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val unrelatedId = UUID.randomUUID()

            val outfitLinkId = UUID.randomUUID()
            val midLinkId = UUID.randomUUID()
            val finalTargetId = UUID.randomUUID()

            val cofLinkId = UUID.randomUUID()
            val cofMidLinkId = UUID.randomUUID()
            val cofTargetId = UUID.randomUUID()

            val cycleAId = UUID.randomUUID()
            val cycleBId = UUID.randomUUID()
            val selfCycleId = UUID.randomUUID()

            val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
            val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
            val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
            val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Layered Look", 47, 1)
            val trash = InventoryFolder(trashId, rootId, "Trash", 14, 1)
            val linksFolder = InventoryFolder(linksFolderId, rootId, "Saved Links", -1, 1)
            val clothing = InventoryFolder(clothingId, rootId, "Clothing", 5, 1)
            val objects = InventoryFolder(objectsId, rootId, "Objects", 6, 1)
            val unrelated = InventoryFolder(unrelatedId, rootId, "Landmarks", 3, 1)

            val outfitLink = InventoryItem(
                id = outfitLinkId,
                parentId = outfitAId,
                name = "Outfit Hop 1",
                description = "",
                assetType = 24,
                invType = 18,
                assetId = midLinkId,
            )
            val midLink = InventoryItem(
                id = midLinkId,
                parentId = linksFolderId,
                name = "Outfit Hop 2",
                description = "",
                assetType = 24,
                invType = 18,
                assetId = finalTargetId,
            )
            val finalTarget = InventoryItem(
                id = finalTargetId,
                parentId = clothingId,
                name = "Chained Jacket",
                description = "",
                assetType = 5,
                invType = 18,
                flags = WearableType.JACKET.code,
                assetId = UUID.randomUUID(),
            )

            val cofLink = InventoryItem(
                id = cofLinkId,
                parentId = cofId,
                name = "COF Hop 1",
                description = "",
                assetType = 24,
                invType = 6,
                assetId = cofMidLinkId,
            )
            val cofMidLink = InventoryItem(
                id = cofMidLinkId,
                parentId = linksFolderId,
                name = "COF Hop 2",
                description = "",
                assetType = 24,
                invType = 6,
                assetId = cofTargetId,
            )
            val cofTarget = InventoryItem(
                id = cofTargetId,
                parentId = objectsId,
                name = "Chained Visor HUD",
                description = "",
                assetType = 6,
                invType = 6,
                assetId = UUID.randomUUID(),
            )

            val cycleA = InventoryItem(
                id = cycleAId,
                parentId = outfitAId,
                name = "Cycle A",
                description = "",
                assetType = 24,
                invType = 18,
                assetId = cycleBId,
            )
            val cycleB = InventoryItem(
                id = cycleBId,
                parentId = linksFolderId,
                name = "Cycle B",
                description = "",
                assetType = 24,
                invType = 18,
                assetId = cycleAId,
            )
            val selfCycle = InventoryItem(
                id = selfCycleId,
                parentId = outfitAId,
                name = "Self Cycle",
                description = "",
                assetType = 24,
                invType = 18,
                assetId = selfCycleId,
            )

            val okHttp = object : Http {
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

            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    val baseFolders = mapOf(
                        rootId to root,
                        cofId to cof,
                        myOutfitsId to myOutfits,
                        outfitAId to outfitA,
                        trashId to trash,
                        linksFolderId to linksFolder,
                        clothingId to clothing,
                        objectsId to objects,
                        unrelatedId to unrelated,
                    )
                    // Initial state: midLink and cycleB are loaded, finalTarget and cofMidLink/cofTarget are not yet loaded.
                    setInventory(
                        session,
                        InventoryState(
                            rootId = rootId,
                            folders = baseFolders,
                            items = mapOf(
                                cofId to listOf(cofLink),
                                outfitAId to listOf(outfitLink, cycleA, selfCycle),
                                linksFolderId to listOf(midLink, cycleB),
                            ),
                            loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, linksFolderId),
                        ),
                    )
                    val snap1 = session.outfitsInventorySnapshot.awaitState(what = "initial multi-hop snapshot") {
                        it.outfitFolderItems[outfitAId]?.size == 3 && it.cofItems.size == 1
                    }

                    // 1. Loading the 2nd-hop target of outfitLink must increment linkTargetRevision.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = session.inventory.value.items + (clothingId to listOf(finalTarget)),
                            loaded = session.inventory.value.loaded + clothingId,
                        ),
                    )
                    val snap2 = session.outfitsInventorySnapshot.awaitState(what = "2nd-hop target loaded") {
                        it.linkTargetRevision > snap1.linkTargetRevision
                    }
                    assertEquals(snap1.linkTargetRevision + 1L, snap2.linkTargetRevision)

                    // 2. Renaming the 2nd-hop target must increment linkTargetRevision.
                    val renamedTarget = finalTarget.copy(name = "Chained Jacket v2")
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = session.inventory.value.items + (clothingId to listOf(renamedTarget)),
                        ),
                    )
                    val snap3 = session.outfitsInventorySnapshot.awaitState(what = "2nd-hop target renamed") {
                        it.linkTargetRevision > snap2.linkTargetRevision
                    }
                    assertEquals(snap2.linkTargetRevision + 1L, snap3.linkTargetRevision)

                    // 3. Moving the 2nd-hop target's folder into Trash must increment linkTargetRevision.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            folders = session.inventory.value.folders + (clothingId to clothing.copy(parentId = trashId)),
                        ),
                    )
                    val snap4 = session.outfitsInventorySnapshot.awaitState(what = "2nd-hop target folder trashed") {
                        it.linkTargetRevision > snap3.linkTargetRevision
                    }
                    assertEquals(snap3.linkTargetRevision + 1L, snap4.linkTargetRevision)

                    // 4. Loading COF 1st-hop intermediate link and then 2nd-hop target must each increment linkTargetRevision.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = session.inventory.value.items + (linksFolderId to listOf(midLink, cycleB, cofMidLink)),
                        ),
                    )
                    val snap5 = session.outfitsInventorySnapshot.awaitState(what = "COF intermediate hop loaded") {
                        it.linkTargetRevision > snap4.linkTargetRevision
                    }
                    assertEquals(snap4.linkTargetRevision + 1L, snap5.linkTargetRevision)

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = session.inventory.value.items + (objectsId to listOf(cofTarget)),
                            loaded = session.inventory.value.loaded + objectsId,
                        ),
                    )
                    val snap6 = session.outfitsInventorySnapshot.awaitState(what = "COF 2nd-hop target loaded") {
                        it.linkTargetRevision > snap5.linkTargetRevision
                    }
                    assertEquals(snap5.linkTargetRevision + 1L, snap6.linkTargetRevision)

                    // 5. Unrelated folder load must still keep outfitsInventorySnapshot reference-equal.
                    val unrelatedLandmark = InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = unrelatedId,
                        name = "Unrelated Plaza",
                        description = "",
                        assetType = 3,
                        invType = 3,
                        assetId = UUID.randomUUID(),
                    )
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = session.inventory.value.items + (unrelatedId to listOf(unrelatedLandmark)),
                            loaded = session.inventory.value.loaded + unrelatedId,
                        ),
                    )
                    assertSame(snap6, session.outfitsInventorySnapshot.value)
                } finally {
                    session.logout()
                }
            }
        }
    }

    private fun buildFetchInventory2ItemLlsd(
        itemId: UUID,
        parentId: UUID,
        name: String,
        assetType: Int,
        invType: Int,
        flags: Int,
        assetId: UUID,
        ownerId: UUID,
    ): Map<String, Any?> = mapOf(
        "item_id" to itemId,
        "parent_id" to parentId,
        "name" to name,
        "type" to assetType,
        "inv_type" to invType,
        "desc" to "",
        "asset_id" to assetId,
        "flags" to flags,
        "created_at" to 1_700_000_000,
        "permissions" to mapOf(
            "creator_id" to ownerId,
            "owner_id" to ownerId,
            "last_owner_id" to ownerId,
            "group_id" to Messages.NULL_UUID,
            "is_owner_group" to false,
            "base_mask" to InventoryItem.PERM_ALL.toInt(),
            "owner_mask" to InventoryItem.PERM_ALL.toInt(),
            "group_mask" to 0,
            "everyone_mask" to 0,
            "next_owner_mask" to InventoryItem.PERM_ALL.toInt(),
        ),
        "sale_info" to mapOf(
            "sale_type" to 0,
            "sale_price" to 0,
        ),
    )

    @Test
    fun revertToTryOnSnapshotBatchFetchesUnloadedBaselineItemsAndRestoresAttachmentsAndCofLinks() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val unopenedHairFolderId = UUID.randomUUID()
        val unopenedClothingFolderId = UUID.randomUUID()
        val baseHairId = UUID.randomUUID()
        val baseHairAssetId = UUID.randomUUID()
        val baseShirtId = UUID.randomUUID()
        val baseShirtAssetId = UUID.randomUUID()
        val demoShirtId = UUID.randomUUID()
        val demoShirtAssetId = UUID.randomUUID()
        val cofDemoShirtLinkId = UUID.randomUUID()

        val cofDemoShirtLink = InventoryItem(
            id = cofDemoShirtLinkId,
            parentId = cofId,
            name = "Demo Shirt",
            description = "",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            flags = WearableType.SHIRT.code,
            assetId = demoShirtId,
        )

        val fetchBatchCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val fetchedBatchSizes = java.util.Collections.synchronizedList(mutableListOf<Int>())

        FakeSim().use { sim ->
            val fetchHttp = object : Http {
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
                        Llsd.toXml(mapOf("FetchInventory2" to "https://sim.test/fetch-inv2")).toByteArray(),
                    )

                    "https://sim.test/fetch-inv2" -> {
                        val _ = fetchBatchCalls.incrementAndGet()
                        val req = Llsd.parseXml(body) as? Map<*, *>
                        val reqIds = (req?.get("items") as? List<*>)
                            ?.mapNotNull { (it as? Map<*, *>)?.get("item_id") as? UUID }
                            .orEmpty()
                        val _ = fetchedBatchSizes.add(reqIds.size)
                        val items = buildList {
                            if (baseHairId in reqIds) {
                                add(
                                    buildFetchInventory2ItemLlsd(
                                        itemId = baseHairId,
                                        parentId = unopenedHairFolderId,
                                        name = "Baseline Hair",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 2,
                                        assetId = baseHairAssetId,
                                        ownerId = sim.agent,
                                    ),
                                )
                            }
                            if (baseShirtId in reqIds) {
                                add(
                                    buildFetchInventory2ItemLlsd(
                                        itemId = baseShirtId,
                                        parentId = unopenedClothingFolderId,
                                        name = "Baseline Shirt",
                                        assetType = 5,
                                        invType = 18,
                                        flags = WearableType.SHIRT.code,
                                        assetId = baseShirtAssetId,
                                        ownerId = sim.agent,
                                    ),
                                )
                            }
                        }
                        HttpResponse(200, Llsd.toXml(mapOf("items" to items)).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            withSessionScope { scope ->
                val session = createTestViewerSession(fetchHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(
                                InventoryFolder(unopenedHairFolderId, rootId, "Hair", -1, 1),
                                InventoryFolder(unopenedClothingFolderId, rootId, "Clothing", 5, 1),
                            ),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }

                    // Only COF is loaded; unopenedHairFolderId and unopenedClothingFolderId are NOT loaded.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(cofId to listOf(cofDemoShirtLink)),
                            loaded = setOf(rootId, cofId),
                        ),
                    )

                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(demoShirtId, demoShirtAssetId, WearableType.SHIRT)),
                    )
                    val _ = session.wornWearables.awaitState(what = "demo shirt worn") {
                        it[WearableType.SHIRT]?.any { w -> w.itemId == demoShirtId } == true
                    }

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(baseHairId, baseShirtId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = mapOf(
                            WearableType.SHIRT to listOf(
                                WornWearable(WearableType.SHIRT, baseShirtId, baseShirtAssetId, "Baseline Shirt"),
                            ),
                        ),
                        attachmentsByItemId = mapOf(
                            baseHairId to TryOnAttachmentRecord(
                                itemId = baseHairId,
                                name = "Baseline Hair",
                                pointId = 2,
                                pointLabel = "Skull",
                            ),
                        ),
                    )

                    val result = session.revertToTryOnSnapshotResult(baseline)
                    assertTrue("Expected full revert after batch-fetching unloaded baseline items, got $result", result.isFullRevert)
                    assertTrue("Expected no unresolved items, got ${result.unresolvedItems}", result.unresolvedItems.isEmpty())
                    assertEquals(1, result.restoredAttachmentCount)
                    assertEquals(1, result.restoredWearableSlotCount)
                    assertEquals("Expected one batched FetchInventory2 call", 1, fetchBatchCalls.get())
                    assertEquals("Expected both unloaded baseline items in the single batch", listOf(2), fetchedBatchSizes.toList())

                    // Baseline shirt is worn again.
                    assertEquals(
                        listOf(baseShirtId),
                        session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId },
                    )
                    // Displaced baseline attachment was re-attached over UDP with its saved Skull point (2) and additive flag.
                    val multiRezPackets = sim.packets
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .map { decodeRezMultipleAttachmentsFromInv(it.second) }
                    assertTrue(
                        "Expected RezMultipleAttachmentsFromInv packet for restored baseline hair",
                        multiRezPackets.isNotEmpty(),
                    )
                    val rezzedByItemId = multiRezPackets.flatMap { it.items }.toMap()
                    assertEquals(
                        "Restored Skull attachment must encode point 2 with ATTACHMENT_ADD_FLAG",
                        2 or Messages.ATTACHMENT_ADD_FLAG,
                        rezzedByItemId[baseHairId],
                    )
                    assertEquals(
                        "Fallback tracker must record Skull point 2 for restored hair",
                        2,
                        session.wornAttachmentTracker.fallbackPointId(baseHairId),
                    )
                    // COF links contain both restored baseline shirt and restored baseline hair, without demo shirt.
                    val cofTargetIds = session.inventory.value.items[cofId]
                        .orEmpty()
                        .mapNotNull { it.assetId }
                        .toSet()
                    assertTrue("COF must contain restored baseline shirt link, got $cofTargetIds", baseShirtId in cofTargetIds)
                    assertTrue("COF must contain restored baseline hair link, got $cofTargetIds", baseHairId in cofTargetIds)
                    assertFalse("COF must not retain demo shirt link, got $cofTargetIds", demoShirtId in cofTargetIds)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotTracksUnresolvedBaselineItemsAndGuardsCofLinkRemovalOnPartialFetchFailure() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val unopenedFolderId = UUID.randomUUID()
        val resolvableHairId = UUID.randomUUID()
        val resolvableHairAssetId = UUID.randomUUID()
        val missingBootsId = UUID.randomUUID()
        val missingShirtId = UUID.randomUUID()
        val missingShirtAssetId = UUID.randomUUID()
        val demoShirtId = UUID.randomUUID()
        val demoShirtAssetId = UUID.randomUUID()
        val cofDemoShirtLinkId = UUID.randomUUID()

        val cofDemoShirtLink = InventoryItem(
            id = cofDemoShirtLinkId,
            parentId = cofId,
            name = "Demo Shirt",
            description = "",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            flags = WearableType.SHIRT.code,
            assetId = demoShirtId,
        )

        FakeSim().use { sim ->
            val partialHttp = object : Http {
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
                        Llsd.toXml(mapOf("FetchInventory2" to "https://sim.test/fetch-inv2")).toByteArray(),
                    )

                    "https://sim.test/fetch-inv2" -> {
                        val req = Llsd.parseXml(body) as? Map<*, *>
                        val reqIds = (req?.get("items") as? List<*>)
                            ?.mapNotNull { (it as? Map<*, *>)?.get("item_id") as? UUID }
                            .orEmpty()
                        // Only resolvableHairId succeeds; missingBootsId and missingShirtId are omitted.
                        val items = if (resolvableHairId in reqIds) {
                            listOf(
                                buildFetchInventory2ItemLlsd(
                                    itemId = resolvableHairId,
                                    parentId = unopenedFolderId,
                                    name = "Resolvable Hair",
                                    assetType = 6,
                                    invType = 6,
                                    flags = 2,
                                    assetId = resolvableHairAssetId,
                                    ownerId = sim.agent,
                                ),
                            )
                        } else {
                            emptyList()
                        }
                        HttpResponse(200, Llsd.toXml(mapOf("items" to items)).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            withSessionScope { scope ->
                val session = createTestViewerSession(partialHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(unopenedFolderId, rootId, "Outfits", -1, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(cofId to listOf(cofDemoShirtLink)),
                            loaded = setOf(rootId, cofId),
                        ),
                    )

                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(demoShirtId, demoShirtAssetId, WearableType.SHIRT)),
                    )
                    val _ = session.wornWearables.awaitState(what = "demo shirt worn") {
                        it[WearableType.SHIRT]?.any { w -> w.itemId == demoShirtId } == true
                    }

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(resolvableHairId, missingBootsId, missingShirtId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = mapOf(
                            WearableType.SHIRT to listOf(
                                WornWearable(WearableType.SHIRT, missingShirtId, missingShirtAssetId, "Deleted Shirt"),
                            ),
                        ),
                        attachmentsByItemId = mapOf(
                            resolvableHairId to TryOnAttachmentRecord(
                                itemId = resolvableHairId,
                                name = "Resolvable Hair",
                                pointId = 2,
                                pointLabel = "Skull",
                            ),
                            missingBootsId to TryOnAttachmentRecord(
                                itemId = missingBootsId,
                                name = "Deleted Boots",
                                pointId = 7,
                                pointLabel = "Left Foot",
                            ),
                        ),
                    )

                    val result = session.revertToTryOnSnapshotResult(baseline)
                    assertFalse("Partial fetch failure must not report full revert", result.isFullRevert)
                    assertTrue("Partial fetch failure must report partial revert", result.isPartialRevert)
                    assertNull("COF sync itself succeeded for available items", result.failureMessage)
                    assertEquals("Available baseline attachment must still restore", 1, result.restoredAttachmentCount)
                    assertEquals(
                        setOf(missingBootsId, missingShirtId),
                        result.unresolvedItems.map { it.itemId }.toSet(),
                    )

                    // Guarded COF link removal: demo shirt COF link must NOT be removed when baseline shirt is unresolved.
                    val cofTargetIds = session.inventory.value.items[cofId]
                        .orEmpty()
                        .mapNotNull { it.assetId }
                        .toSet()
                    assertTrue(
                        "COF must retain existing shirt link when baseline shirt cannot be resolved, got $cofTargetIds",
                        demoShirtId in cofTargetIds,
                    )
                    assertTrue(
                        "COF must add link for resolved baseline hair, got $cofTargetIds",
                        resolvableHairId in cofTargetIds,
                    )
                    assertEquals(
                        "Unresolved wearable slot must preserve current worn shirt to stay consistent with COF",
                        listOf(demoShirtId),
                        session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun singleItemTryOnRestoreAndValidateResolveUnloadedItemsAndFailClosedWhenDeleted() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val unopenedFolderId = UUID.randomUUID()
        val unloadedAttId = UUID.randomUUID()
        val unloadedAttAssetId = UUID.randomUUID()
        val unloadedShirtId = UUID.randomUUID()
        val unloadedShirtAssetId = UUID.randomUUID()
        val deletedAttId = UUID.randomUUID()

        FakeSim().use { sim ->
            val fetchHttp = object : Http {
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
                        Llsd.toXml(mapOf("FetchInventory2" to "https://sim.test/fetch-inv2")).toByteArray(),
                    )

                    "https://sim.test/fetch-inv2" -> {
                        val req = Llsd.parseXml(body) as? Map<*, *>
                        val reqIds = (req?.get("items") as? List<*>)
                            ?.mapNotNull { (it as? Map<*, *>)?.get("item_id") as? UUID }
                            .orEmpty()
                        val items = buildList {
                            if (unloadedAttId in reqIds) {
                                add(
                                    buildFetchInventory2ItemLlsd(
                                        itemId = unloadedAttId,
                                        parentId = unopenedFolderId,
                                        name = "Unloaded Hair",
                                        assetType = 6,
                                        invType = 6,
                                        flags = 2,
                                        assetId = unloadedAttAssetId,
                                        ownerId = sim.agent,
                                    ),
                                )
                            }
                            if (unloadedShirtId in reqIds) {
                                add(
                                    buildFetchInventory2ItemLlsd(
                                        itemId = unloadedShirtId,
                                        parentId = unopenedFolderId,
                                        name = "Unloaded Shirt",
                                        assetType = 5,
                                        invType = 18,
                                        flags = WearableType.SHIRT.code,
                                        assetId = unloadedShirtAssetId,
                                        ownerId = sim.agent,
                                    ),
                                )
                            }
                        }
                        HttpResponse(200, Llsd.toXml(mapOf("items" to items)).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            withSessionScope { scope ->
                val session = createTestViewerSession(fetchHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(unopenedFolderId, rootId, "Clothing", 5, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(cofId to emptyList()),
                            loaded = setOf(rootId, cofId),
                        ),
                    )
                    val baseShapeId = UUID.randomUUID()
                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(baseShapeId, UUID.randomUUID(), WearableType.SHAPE)),
                    )
                    val _ = session.wornWearables.awaitState(what = "initial wearables synced") {
                        it[WearableType.SHAPE]?.any { w -> w.itemId == baseShapeId } == true
                    }

                    // 1. Deleted baseline attachment fails validation without touching worn state.
                    val deletedRes = session.validateTryOnAttachmentRestoreResult(deletedAttId, pointId = 2)
                    assertTrue("Deleted attachment validation must fail, got $deletedRes", deletedRes is OutfitActionResult.Failed)

                    // 2. Unloaded baseline attachment validates and restores on demand via FetchInventory2.
                    val validRes = session.validateTryOnAttachmentRestoreResult(unloadedAttId, pointId = 2)
                    assertTrue("Unloaded attachment validation must succeed via FetchInventory2, got $validRes", validRes.isSuccess)
                    assertNotNull("Validation must populate inventory cache", session.inventory.value.findItem(unloadedAttId))

                    val attRestoreRes = session.restoreTryOnAttachmentItemResult(unloadedAttId, pointId = 2)
                    assertTrue("Single-item attachment restore must succeed, got $attRestoreRes", attRestoreRes.isSuccess)
                    // Sending UDP returns before FakeSim's receive thread necessarily records it.
                    val restoredPacket = sim.awaitPacket(Msg.RezSingleAttachmentFromInv)
                    val reader = WireReader(restoredPacket)
                    val _ = reader.uuid() // AgentID
                    val _ = reader.uuid() // SessionID
                    assertEquals("Restored attachment item", unloadedAttId, reader.uuid())
                    val _ = reader.uuid() // OwnerID
                    assertEquals("Restore adds at the original attachment point", 2 or Messages.ATTACHMENT_ADD_FLAG, reader.u8())

                    // 3. Unloaded baseline wearable restores on demand via FetchInventory2.
                    val wearRestoreRes = session.restoreTryOnWearableItemResult(unloadedShirtId, WearableType.SHIRT)
                    assertTrue("Single-item wearable restore must succeed via FetchInventory2, got $wearRestoreRes", wearRestoreRes.isSuccess)
                    assertEquals(
                        listOf(unloadedShirtId),
                        session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotPreservesHudAndMixedAttachmentPointsInSingleCompoundBatch() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachmentsFolderId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val skullItemId = UUID.randomUUID()
        val defaultItemId = UUID.randomUUID()
        val negativePtItemId = UUID.randomUUID()
        val highBitPtItemId = UUID.randomUUID()

        fun makeAttachment(id: UUID, name: String) = InventoryItem(
            id = id,
            parentId = attachmentsFolderId,
            name = name,
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )

        val hudItem = makeAttachment(hudItemId, "HUD Center 2 Controller")
        val skullItem = makeAttachment(skullItemId, "Baseline Hair")
        val defaultItem = makeAttachment(defaultItemId, "Default Point Charm")
        val negativePtItem = makeAttachment(negativePtItemId, "Negative Point Item")
        val highBitPtItem = makeAttachment(highBitPtItemId, "High Bit Right Hand Item")

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(
                                InventoryFolder(attachmentsFolderId, rootId, "Objects", 6, 1),
                            ),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to emptyList(),
                                attachmentsFolderId to listOf(
                                    hudItem,
                                    skullItem,
                                    defaultItem,
                                    negativePtItem,
                                    highBitPtItem,
                                ),
                            ),
                            loaded = setOf(rootId, cofId, attachmentsFolderId),
                        ),
                    )

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(hudItemId, skullItemId, defaultItemId, negativePtItemId, highBitPtItemId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = linkedMapOf(
                            hudItemId to TryOnAttachmentRecord(
                                itemId = hudItemId,
                                name = hudItem.name,
                                pointId = 31,
                                pointLabel = "HUD Center 2",
                            ),
                            skullItemId to TryOnAttachmentRecord(
                                itemId = skullItemId,
                                name = skullItem.name,
                                pointId = 2,
                                pointLabel = "Skull",
                            ),
                            defaultItemId to TryOnAttachmentRecord(
                                itemId = defaultItemId,
                                name = defaultItem.name,
                                pointId = 0,
                                pointLabel = "Default",
                            ),
                            negativePtItemId to TryOnAttachmentRecord(
                                itemId = negativePtItemId,
                                name = negativePtItem.name,
                                pointId = -5,
                                pointLabel = "Invalid Negative",
                            ),
                            highBitPtItemId to TryOnAttachmentRecord(
                                itemId = highBitPtItemId,
                                name = highBitPtItem.name,
                                pointId = 17 or Messages.ATTACHMENT_ADD_FLAG,
                                pointLabel = "Right Hand",
                            ),
                        ),
                    )

                    val result = session.revertToTryOnSnapshotResult(baseline)
                    assertTrue("Expected full revert for mixed attachments, got $result", result.isFullRevert)
                    assertEquals(5, result.restoredAttachmentCount)

                    val multiRezPackets = sim.packets
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .map { decodeRezMultipleAttachmentsFromInv(it.second) }
                    assertTrue("Expected at least one RezMultipleAttachmentsFromInv packet", multiRezPackets.isNotEmpty())
                    assertEquals(
                        "All chunks must belong to a single compound batch",
                        1,
                        multiRezPackets.map { it.compoundMsgId }.toSet().size,
                    )
                    assertTrue(
                        "Compound batch must report TotalObjects == 5",
                        multiRezPackets.all { it.totalObjects == 5 && !it.firstDetachAll },
                    )
                    val rezzedByItemId = multiRezPackets.flatMap { it.items }.toMap()
                    assertEquals(5, rezzedByItemId.size)
                    assertEquals(31 or Messages.ATTACHMENT_ADD_FLAG, rezzedByItemId[hudItemId])
                    assertEquals(2 or Messages.ATTACHMENT_ADD_FLAG, rezzedByItemId[skullItemId])
                    assertEquals(0 or Messages.ATTACHMENT_ADD_FLAG, rezzedByItemId[defaultItemId])
                    assertEquals(0 or Messages.ATTACHMENT_ADD_FLAG, rezzedByItemId[negativePtItemId])
                    assertEquals(17 or Messages.ATTACHMENT_ADD_FLAG, rezzedByItemId[highBitPtItemId])

                    assertEquals(31, session.wornAttachmentTracker.fallbackPointId(hudItemId))
                    assertEquals(2, session.wornAttachmentTracker.fallbackPointId(skullItemId))
                    assertNull(session.wornAttachmentTracker.fallbackPointId(defaultItemId))
                    assertNull(session.wornAttachmentTracker.fallbackPointId(negativePtItemId))
                    assertEquals(17, session.wornAttachmentTracker.fallbackPointId(highBitPtItemId))

                    val cofTargetIds = session.inventory.value.items[cofId]
                        .orEmpty()
                        .mapNotNull { it.assetId }
                        .toSet()
                    assertEquals(
                        setOf(hudItemId, skullItemId, defaultItemId, negativePtItemId, highBitPtItemId),
                        cofTargetIds,
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotMatchesRlvaPointLockWithWireAttachmentPoint() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachmentsFolderId = UUID.randomUUID()
        val skullItemId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()

        val skullItem = InventoryItem(
            id = skullItemId,
            parentId = attachmentsFolderId,
            name = "Baseline Hair",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val hudItem = InventoryItem(
            id = hudItemId,
            parentId = attachmentsFolderId,
            name = "Baseline HUD",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(
                                InventoryFolder(attachmentsFolderId, rootId, "Objects", 6, 1),
                            ),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to emptyList(),
                                attachmentsFolderId to listOf(skullItem, hudItem),
                            ),
                            loaded = setOf(rootId, cofId, attachmentsFolderId),
                        ),
                    )

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(skullItemId, hudItemId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = linkedMapOf(
                            skullItemId to TryOnAttachmentRecord(
                                itemId = skullItemId,
                                name = skullItem.name,
                                pointId = 2 or Messages.ATTACHMENT_ADD_FLAG,
                                pointLabel = "Skull",
                            ),
                            hudItemId to TryOnAttachmentRecord(
                                itemId = hudItemId,
                                name = hudItem.name,
                                pointId = 31,
                                pointLabel = "HUD Center 2",
                            ),
                        ),
                    )

                    // Lock Skull attach -> Skull must be blocked with sanitized pointId=2 while HUD Center 2 restores on slot 31.
                    val lockObjectId = UUID.randomUUID()
                    session.rlva.enabled = true
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@addattach:skull=n")

                    val firstResult = session.revertToTryOnSnapshotResult(baseline)
                    assertEquals(1, firstResult.restoredAttachmentCount)
                    assertEquals(1, firstResult.blockedSlots.size)
                    assertEquals("Skull", firstResult.blockedSlots.single().slotLabel)
                    assertEquals(2, firstResult.blockedSlots.single().pointId)

                    val firstRezzed = sim.packets
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .flatMap { decodeRezMultipleAttachmentsFromInv(it.second).items }
                        .toMap()
                    assertEquals(mapOf(hudItemId to (31 or Messages.ATTACHMENT_ADD_FLAG)), firstRezzed)
                    assertEquals(31, session.wornAttachmentTracker.fallbackPointId(hudItemId))
                    assertNull(session.wornAttachmentTracker.fallbackPointId(skullItemId))

                    // Now swap lock to HUD Center 2 and clear worn state -> HUD is blocked while Skull restores on slot 2.
                    val packetsBeforeSecond = sim.packets.size
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@clear")
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@addattach:hud center 2=n")
                    session.attachmentStateReconciler.recordDetach(
                        idsToClear = setOf(hudItemId),
                        recordOptimisticCofRemoval = false,
                    )
                    session.wornAttachmentTracker.removeFallback(hudItemId)
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = session.inventory.value.items + (cofId to emptyList()),
                        ),
                    )

                    val secondResult = session.revertToTryOnSnapshotResult(baseline)
                    assertEquals(1, secondResult.restoredAttachmentCount)
                    assertEquals(1, secondResult.blockedSlots.size)
                    assertEquals("HUD Center 2", secondResult.blockedSlots.single().slotLabel)
                    assertEquals(31, secondResult.blockedSlots.single().pointId)

                    val secondRezzed = sim.packets
                        .drop(packetsBeforeSecond)
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .flatMap { decodeRezMultipleAttachmentsFromInv(it.second).items }
                        .toMap()
                    assertEquals(mapOf(skullItemId to (2 or Messages.ATTACHMENT_ADD_FLAG)), secondRezzed)
                    assertEquals(2, session.wornAttachmentTracker.fallbackPointId(skullItemId))
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun tryOnSnapshotAndRevertIgnoreTemporaryOnRezAttachments() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachmentsFolderId = UUID.randomUUID()
        val hairId = UUID.randomUUID()
        val hairItem = InventoryItem(
            id = hairId,
            parentId = attachmentsFolderId,
            name = "Baseline Hair",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val cofHairLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "Baseline Hair",
            description = "",
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            assetId = hairId,
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(attachmentsFolderId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to listOf(cofHairLink),
                                attachmentsFolderId to listOf(hairItem),
                            ),
                            loaded = setOf(rootId, cofId, attachmentsFolderId),
                        ),
                    )

                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 2,
                            attachItemId = hairId,
                        ),
                    )
                    val baselineTempPropId = UUID.randomUUID()
                    session.scene.putForTest(
                        SimObject(
                            localId = 102L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = baselineTempPropId,
                            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                        ),
                    )

                    val snapshot = session.captureTryOnSnapshot()
                    assertEquals(setOf(hairId), snapshot.attachmentsByItemId.keys)

                    // Simulate the baseline temporary prop expiring and a new temporary HUD attaching during try-on.
                    assertTrue(session.scene.removeObjectLocal(102L))
                    val newTempHudFullId = UUID.randomUUID()
                    session.scene.putForTest(
                        SimObject(
                            localId = 103L,
                            fullId = newTempHudFullId,
                            parentId = selfLocalId,
                            attachmentPoint = AttachmentPoint.HUD_CENTER,
                            attachItemId = null,
                            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                        ),
                    )

                    val packetsBeforeRevert = sim.packets.size
                    val result = session.revertToTryOnSnapshotResult(snapshot)
                    assertTrue("Temporary attachments must not cause partial revert or failure, got $result", result.isFullRevert)
                    assertTrue("Expired temporary prop must not become unresolved, got ${result.unresolvedItems}", result.unresolvedItems.isEmpty())
                    assertEquals(0, result.detachedAttachmentCount)
                    assertEquals(0, result.restoredAttachmentCount)

                    val revertPackets = sim.packets.drop(packetsBeforeRevert)
                    assertTrue(
                        "Revert must not detach temporary HUDs",
                        revertPackets.none { it.first == Msg.DetachAttachmentIntoInv || it.first == Msg.ObjectDetach },
                    )
                    val cofTargetIds = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                    assertEquals(setOf(hairId), cofTargetIds)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotReconcilesMovedAttachmentPointBeforeKillObjectAndPreservesCofLink() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachmentsFolderId = UUID.randomUUID()
        val hairId = UUID.randomUUID()
        val hairItem = InventoryItem(
            id = hairId,
            parentId = attachmentsFolderId,
            name = "Baseline Hair",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val cofHairLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "Baseline Hair",
            description = "",
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            assetId = hairId,
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(attachmentsFolderId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to listOf(cofHairLink),
                                attachmentsFolderId to listOf(hairItem),
                            ),
                            loaded = setOf(rootId, cofId, attachmentsFolderId),
                        ),
                    )

                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    // Baseline: worn on Skull (2).
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 2,
                            attachItemId = hairId,
                        ),
                    )
                    val snapshot = session.captureTryOnSnapshot()
                    assertEquals(2, snapshot.attachmentsByItemId[hairId]?.pointId)

                    // During try-on: same item moved to Right Hand (6) and still live in scene (no KillObject yet).
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = hairId,
                        ),
                    )

                    val result = session.revertToTryOnSnapshotResult(snapshot)
                    assertTrue("Expected full revert for moved attachment point, got $result", result.isFullRevert)
                    assertEquals(1, result.restoredAttachmentCount)
                    assertEquals(0, result.detachedAttachmentCount)

                    val detachPacket = sim.awaitPacket(Msg.DetachAttachmentIntoInv)
                    assertNotNull("Moved attachment must be detached before re-rezzing on baseline point", detachPacket)
                    val rezPacket = sim.awaitPacket(Msg.RezMultipleAttachmentsFromInv)
                    val rezzed = decodeRezMultipleAttachmentsFromInv(rezPacket).items.toMap()
                    assertEquals(
                        "Moved attachment must re-rez on baseline Skull point (2) with ATTACHMENT_ADD_FLAG even before KillObject",
                        mapOf(hairId to (2 or Messages.ATTACHMENT_ADD_FLAG)),
                        rezzed,
                    )
                    assertEquals(2, session.wornAttachmentTracker.fallbackPointId(hairId))
                    val cofTargetIds = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                    assertEquals("COF link must remain intact for moved attachment", setOf(hairId), cofTargetIds)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotIgnoresUnknownZeroPointIdFallback() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachmentsFolderId = UUID.randomUUID()
        val hairId = UUID.randomUUID()
        val hairItem = InventoryItem(
            id = hairId,
            parentId = attachmentsFolderId,
            name = "Baseline Hair",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val cofHairLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "Baseline Hair",
            description = "",
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            assetId = hairId,
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(attachmentsFolderId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to listOf(cofHairLink),
                                attachmentsFolderId to listOf(hairItem),
                            ),
                            loaded = setOf(rootId, cofId, attachmentsFolderId),
                        ),
                    )

                    // Baseline has known point 2, but current scene is unloaded so current pointId == 0 (COF-only).
                    val baselineKnown = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(hairId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = mapOf(
                            hairId to TryOnAttachmentRecord(
                                itemId = hairId,
                                name = "Baseline Hair",
                                pointId = 2,
                                pointLabel = "Skull",
                            ),
                        ),
                    )

                    val packetsBefore = sim.packets.size
                    val result = session.revertToTryOnSnapshotResult(baselineKnown)
                    assertTrue(result.isFullRevert)
                    assertEquals(0, result.restoredAttachmentCount)
                    assertEquals(0, result.detachedAttachmentCount)
                    val sent = sim.packets.drop(packetsBefore)
                    assertTrue(
                        "Unknown pointId == 0 must not trigger detach or re-rez",
                        sent.none { it.first == Msg.DetachAttachmentIntoInv || it.first == Msg.RezMultipleAttachmentsFromInv },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotLeavesMovedAttachmentWornWhenRlvaBlocksAttachOrDetach() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachmentsFolderId = UUID.randomUUID()
        val hairId = UUID.randomUUID()
        val hairItem = InventoryItem(
            id = hairId,
            parentId = attachmentsFolderId,
            name = "Baseline Hair",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val cofHairLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "Baseline Hair",
            description = "",
            assetType = ViewerSession.AT_LINK,
            invType = 6,
            assetId = hairId,
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(attachmentsFolderId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to listOf(cofHairLink),
                                attachmentsFolderId to listOf(hairItem),
                            ),
                            loaded = setOf(rootId, cofId, attachmentsFolderId),
                        ),
                    )

                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 2,
                            attachItemId = hairId,
                        ),
                    )
                    val snapshot = session.captureTryOnSnapshot()

                    // Move to Right Hand (6).
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = hairId,
                        ),
                    )

                    // 1. Block attaching back to baseline Skull (2) -> must NOT detach from Right Hand (6).
                    val lockObjectId = UUID.randomUUID()
                    session.rlva.enabled = true
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@addattach:skull=n")

                    val packetsBeforeAttachBlocked = sim.packets.size
                    val attachBlockedRes = session.revertToTryOnSnapshotResult(snapshot)
                    assertTrue(attachBlockedRes.isPartialRevert)
                    assertEquals(0, attachBlockedRes.restoredAttachmentCount)
                    assertEquals(0, attachBlockedRes.detachedAttachmentCount)
                    assertEquals(1, attachBlockedRes.blockedSlots.size)
                    assertEquals(2, attachBlockedRes.blockedSlots.single().pointId)
                    val sentOnAttachBlock = sim.packets.drop(packetsBeforeAttachBlocked)
                    assertTrue(
                        "Must not detach moved attachment when baseline attach is RLVa-blocked",
                        sentOnAttachBlock.none { it.first == Msg.DetachAttachmentIntoInv || it.first == Msg.RezMultipleAttachmentsFromInv },
                    )

                    // 2. Clear attach lock, block detaching from Right Hand (6) -> must NOT detach or re-rez.
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@clear")
                    val _ = session.rlva.processCommand(lockObjectId, "Lock", "@remattach:right hand=n")

                    val packetsBeforeDetachBlocked = sim.packets.size
                    val detachBlockedRes = session.revertToTryOnSnapshotResult(snapshot)
                    assertTrue(detachBlockedRes.isPartialRevert)
                    assertEquals(0, detachBlockedRes.restoredAttachmentCount)
                    assertEquals(0, detachBlockedRes.detachedAttachmentCount)
                    assertEquals(1, detachBlockedRes.blockedSlots.size)
                    assertEquals(6, detachBlockedRes.blockedSlots.single().pointId)
                    val sentOnDetachBlock = sim.packets.drop(packetsBeforeDetachBlocked)
                    assertTrue(
                        "Must not detach or re-rez moved attachment when current point detach is RLVa-blocked",
                        sentOnDetachBlock.none { it.first == Msg.DetachAttachmentIntoInv || it.first == Msg.RezMultipleAttachmentsFromInv },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotReturnsEarlyOnMidRevertNotConnectedWithoutSendingRestorePackets() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()
        val baseHatId = UUID.randomUUID()
        val demoOneId = UUID.randomUUID()
        val demoTwoId = UUID.randomUUID()

        val baseHat = InventoryItem(
            id = baseHatId,
            parentId = objectsFolderId,
            name = "Baseline Hat",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val demoOne = InventoryItem(
            id = demoOneId,
            parentId = objectsFolderId,
            name = "Demo Attachment 1",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val demoTwo = InventoryItem(
            id = demoTwoId,
            parentId = objectsFolderId,
            name = "Demo Attachment 2",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to emptyList(),
                                objectsFolderId to listOf(baseHat, demoOne, demoTwo),
                            ),
                            loaded = setOf(rootId, cofId, objectsFolderId),
                        ),
                    )

                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 2,
                            attachItemId = demoOneId,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 102L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = demoTwoId,
                        ),
                    )

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(baseHatId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = mapOf(
                            baseHatId to TryOnAttachmentRecord(
                                itemId = baseHatId,
                                name = "Baseline Hat",
                                pointId = 2,
                                pointLabel = "Skull",
                            ),
                        ),
                    )

                    val packetsBefore = sim.packets.size
                    var detachCalls = 0
                    val result = session.revertToTryOnSnapshotResultImpl(baseline) { itemId, pointName, syncCof, recordOptimisticCofRemoval ->
                        detachCalls += 1
                        val outcome = session.detachInventoryItemInternal(
                            itemId = itemId,
                            attachmentPointName = pointName,
                            syncCof = syncCof,
                            recordOptimisticCofRemoval = recordOptimisticCofRemoval,
                        )
                        if (detachCalls == 1) {
                            session.circuit = null
                        }
                        outcome
                    }

                    assertFalse("Mid-revert disconnect must not report full revert", result.isFullRevert)
                    assertEquals(TryOnRevertFailureReason.NOT_CONNECTED, result.failureReason)
                    assertEquals(OutfitActionResult.NotConnected.toUserMessage(), result.failureMessage)
                    assertEquals(1, result.detachedAttachmentCount)
                    assertEquals(0, result.restoredAttachmentCount)
                    val _ = sim.awaitState(what = "first DetachAttachmentIntoInv packet") { s ->
                        s.packets.drop(packetsBefore).firstOrNull { it.first == Msg.DetachAttachmentIntoInv }
                    }
                    val sent = sim.packets.drop(packetsBefore)
                    assertEquals(
                        "Only the first attachment before disconnect should send DetachAttachmentIntoInv",
                        1,
                        sent.count { it.first == Msg.DetachAttachmentIntoInv },
                    )
                    assertTrue(
                        "Mid-revert NotConnected must return early before sending restore packets",
                        sent.none { it.first == Msg.RezMultipleAttachmentsFromInv },
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotReportsUnsupportedItemFailureOnGestureDetachWhileDetachingRemainingItems() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val demoFolderId = UUID.randomUUID()
        val gestureId = UUID.randomUUID()
        val demoAttachmentId = UUID.randomUUID()

        val demoGesture = InventoryItem(
            id = gestureId,
            parentId = demoFolderId,
            name = "Demo Gesture",
            description = "",
            assetType = ViewerSession.AT_GESTURE,
            invType = ViewerSession.AT_GESTURE,
            flags = 0,
            assetId = UUID.randomUUID(),
        )
        val demoAttachment = InventoryItem(
            id = demoAttachmentId,
            parentId = demoFolderId,
            name = "Demo Bracelet",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(demoFolderId, rootId, "Demo", 47, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to emptyList(),
                                demoFolderId to listOf(demoGesture, demoAttachment),
                            ),
                            loaded = setOf(rootId, cofId, demoFolderId),
                        ),
                    )

                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 2,
                            attachItemId = gestureId,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 102L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = demoAttachmentId,
                        ),
                    )

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = emptySet(),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = emptyMap(),
                    )

                    val result = session.revertToTryOnSnapshotResult(baseline)
                    assertFalse("UnsupportedItem gesture detach failure must not report full revert", result.isFullRevert)
                    assertNull("Non-connection detach failure should leave failureReason null", result.failureReason)
                    assertEquals(
                        "\"Demo Gesture\" is a gesture and cannot be detached as an attachment.",
                        result.failureMessage,
                    )
                    assertEquals(
                        "Remaining unlocked attachment should still detach cleanly",
                        1,
                        result.detachedAttachmentCount,
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotReportsMandatoryBodyPartFailureOnBodyPartDetachWhileDetachingRemainingItems() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val demoAttachmentId = UUID.randomUUID()

        val demoAttachment = InventoryItem(
            id = demoAttachmentId,
            parentId = objectsFolderId,
            name = "Demo Ring",
            description = "",
            assetType = 6,
            invType = 6,
            flags = 0,
            assetId = UUID.randomUUID(),
        )

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    // Keep shapeId absent from loaded inventory so collectCurrentAttachments retains it
                    // as an unresolved live scene entry while wornWearables identifies it as SHAPE.
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                cofId to emptyList(),
                                objectsFolderId to listOf(demoAttachment),
                            ),
                            loaded = setOf(rootId, cofId, objectsFolderId),
                        ),
                    )

                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(shapeId, shapeAssetId, WearableType.SHAPE)),
                    )
                    val _ = session.wornWearables.awaitState(what = "shape worn") {
                        it[WearableType.SHAPE]?.any { w -> w.itemId == shapeId } == true
                    }

                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 2,
                            attachItemId = shapeId,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 102L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = demoAttachmentId,
                        ),
                    )

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = setOf(shapeId),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = mapOf(
                            WearableType.SHAPE to listOf(
                                WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape"),
                            ),
                        ),
                        attachmentsByItemId = emptyMap(),
                    )

                    val result = session.revertToTryOnSnapshotResult(baseline)
                    assertFalse("MandatoryBodyPart detach failure must not report full revert", result.isFullRevert)
                    assertNull("Non-connection detach failure should leave failureReason null", result.failureReason)
                    assertEquals(
                        OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE).toUserMessage(),
                        result.failureMessage,
                    )
                    assertEquals(
                        "Remaining unlocked attachment should still detach cleanly",
                        1,
                        result.detachedAttachmentCount,
                    )
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotBudgetsOverflowWhenRlvaLockedTryOnItemRemainsWorn() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()
        val baseHatId = UUID.randomUUID()
        val lockedTryOnId = UUID.randomUUID()
        val staticWornIds = List(AttachmentOccupancySnapshot.MAX_ATTACHMENTS - 1) { UUID.randomUUID() }

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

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
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    val staticItems = staticWornIds.mapIndexed { idx, id ->
                        InventoryItem(
                            id = id,
                            parentId = objectsFolderId,
                            name = "Static Attachment $idx",
                            description = "",
                            assetType = 6,
                            invType = 6,
                            flags = 0,
                            assetId = UUID.randomUUID(),
                        )
                    }
                    val baseHat = InventoryItem(
                        id = baseHatId,
                        parentId = objectsFolderId,
                        name = "Baseline Hat",
                        description = "",
                        assetType = 6,
                        invType = 6,
                        flags = 0,
                        assetId = UUID.randomUUID(),
                    )
                    val lockedTryOn = InventoryItem(
                        id = lockedTryOnId,
                        parentId = objectsFolderId,
                        name = "Locked Try-On Prop",
                        description = "",
                        assetType = 6,
                        invType = 6,
                        flags = 0,
                        assetId = UUID.randomUUID(),
                    )
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                objectsFolderId to (staticItems + listOf(baseHat, lockedTryOn)),
                                cofId to emptyList(),
                            ),
                            loaded = setOf(rootId, cofId, objectsFolderId),
                        ),
                    )

                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                    staticWornIds.forEachIndexed { idx, id ->
                        session.scene.putForTest(
                            SimObject(
                                localId = 200L + idx,
                                fullId = UUID.randomUUID(),
                                parentId = selfLocalId,
                                attachmentPoint = 2,
                                attachItemId = id,
                            ),
                        )
                    }
                    // Currently wearing 37 static baseline attachments + 1 RLVa-locked tried-on attachment (38 total).
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = lockedTryOnId,
                        ),
                    )

                    val baselineAttachments = LinkedHashMap<UUID, TryOnAttachmentRecord>()
                    staticWornIds.forEachIndexed { idx, id ->
                        baselineAttachments[id] = TryOnAttachmentRecord(
                            itemId = id,
                            name = "Static Attachment $idx",
                            pointId = 2,
                            pointLabel = "Skull",
                        )
                    }
                    baselineAttachments[baseHatId] = TryOnAttachmentRecord(
                        itemId = baseHatId,
                        name = "Baseline Hat",
                        pointId = 2,
                        pointLabel = "Skull",
                    )

                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = baselineAttachments.keys.toSet(),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = emptyMap(),
                        attachmentsByItemId = baselineAttachments,
                    )

                    // Lock detaching from Right Hand (6) so lockedTryOnId stays worn at 38/38.
                    session.rlva.enabled = true
                    val _ = session.rlva.processCommand(UUID.randomUUID(), "Lock", "@remattach:right hand=n")

                    val packetsBefore = sim.packets.size
                    val result = session.revertToTryOnSnapshotResult(baseline)

                    assertFalse("RLVa-locked cap overflow must not report full revert", result.isFullRevert)
                    assertTrue("RLVa-locked cap overflow must report partial revert", result.isPartialRevert)
                    assertEquals(0, result.detachedAttachmentCount)
                    assertEquals(0, result.restoredAttachmentCount)
                    assertEquals(1, result.blockedSlots.size)
                    assertEquals(lockedTryOnId, result.blockedSlots.single().itemId)
                    assertEquals(setOf(baseHatId), result.skippedAttachmentIds)
                    assertEquals(
                        "Attachment limit reached (38 / 38). Detach an item before adding more attachments.",
                        result.attachmentLimitMessage,
                    )

                    val rezPackets = sim.packets
                        .drop(packetsBefore)
                        .filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                    assertTrue("Skipped baseline hat must not be transmitted when at 38/38 cap", rezPackets.isEmpty())
                    assertNull(session.wornAttachmentTracker.fallbackPointId(baseHatId))
                    val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                    assertFalse("Skipped baseline hat must not write a phantom COF link", baseHatId in cofTargets)

                    val cofFailureWithSkip = result.copy(
                        failureReason = TryOnRevertFailureReason.COF_SYNC_FAILED,
                        failureMessage = "Failed to update Current Outfit folder while reverting try-on changes.",
                    )
                    assertFalse(cofFailureWithSkip.isFullRevert)
                    assertFalse(cofFailureWithSkip.isPartialRevert)
                } finally {
                    session.logout()
                }
            }
        }
    }

    @Test
    fun revertToTryOnSnapshotBudgetsWearablesAt60CapWithRlvaLockedLayersAndReportsPartialRevert() = runBlocking {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000902")
        val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000903")

        val unchangedTattoos = List(55) { idx ->
            WornWearable(WearableType.TATTOO, UUID.randomUUID(), UUID.randomUUID(), "Unchanged Tattoo $idx")
        }
        val lockedTryOnShirts = List(4) { idx ->
            WornWearable(WearableType.SHIRT, UUID.randomUUID(), UUID.randomUUID(), "Locked Try-On Shirt $idx")
        }
        val baseAlpha1 = WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), "Base Alpha 1")
        val baseAlpha2 = WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), "Base Alpha 2")
        val baseAlpha3 = WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), "Base Alpha 3")

        val okHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                else -> HttpResponse(200, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            withSessionScope { scope ->
                val session = createTestViewerSession(okHttp, scope)
                try {
                    session.connect(
                        buildLogin(
                            sim = sim,
                            rootId = rootId,
                            cofId = cofId,
                            extraFolders = listOf(InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1)),
                        ),
                    )
                    val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                    val allWearables = unchangedTattoos + lockedTryOnShirts + listOf(baseAlpha1, baseAlpha2, baseAlpha3)
                    val invItems = allWearables.map { w ->
                        InventoryItem(
                            id = w.itemId,
                            parentId = clothingFolderId,
                            name = w.name,
                            description = "",
                            assetType = 5,
                            invType = 18,
                            flags = w.wearableType.code,
                            assetId = w.assetId,
                        )
                    }
                    setInventory(
                        session,
                        session.inventory.value.copy(
                            items = mapOf(
                                clothingFolderId to invItems,
                                cofId to (unchangedTattoos + lockedTryOnShirts).map { w ->
                                    InventoryItem(
                                        id = UUID.randomUUID(),
                                        parentId = cofId,
                                        name = w.name,
                                        description = "",
                                        assetType = 24,
                                        invType = 18,
                                        flags = w.wearableType.code,
                                        assetId = w.itemId,
                                    )
                                },
                            ),
                            loaded = setOf(rootId, cofId, clothingFolderId),
                        ),
                    )

                    // Currently wearing 55 unchanged tattoos + 4 RLVa-locked try-on shirts = 59 wearables.
                    session.wornWearablesStore.seedForTest(
                        wearables = mapOf(
                            WearableType.TATTOO to unchangedTattoos,
                            WearableType.SHIRT to lockedTryOnShirts,
                        ),
                        syncedFromServer = true,
                    )

                    // Baseline had 55 tattoos + 3 alphas (no shirts). With SHIRT locked (4 kept),
                    // 59 slots are fixed, leaving 1 slot for ALPHA -> baseAlpha1 fits, baseAlpha2 & baseAlpha3 skip.
                    val baseline = TryOnOutfitSnapshot(
                        capturedAtMs = 1_000L,
                        baseOutfitFolderId = null,
                        cofTargetIds = (unchangedTattoos + listOf(baseAlpha1, baseAlpha2, baseAlpha3)).map { it.itemId }.toSet(),
                        wearableOrderDescriptions = emptyMap(),
                        wearablesBySlot = mapOf(
                            WearableType.TATTOO to unchangedTattoos,
                            WearableType.ALPHA to listOf(baseAlpha1, baseAlpha2, baseAlpha3),
                        ),
                        attachmentsByItemId = emptyMap(),
                    )

                    session.rlva.enabled = true
                    val _ = session.rlva.processCommand(UUID.randomUUID(), "Lock", "@remoutfit:shirt=n")

                    val notices = CopyOnWriteArrayList<ViewerNotice>()
                    val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        session.notices.collect { val _ = notices.add(it) }
                    }
                    try {
                        val result = session.revertToTryOnSnapshotResult(baseline)

                        assertFalse("Over-cap wearable revert must not report full revert", result.isFullRevert)
                        assertTrue("Over-cap wearable revert must report partial revert", result.isPartialRevert)
                        assertEquals(1, result.restoredWearableSlotCount)
                        assertEquals(1, result.blockedSlots.size)
                        assertEquals(WearableType.SHIRT, result.blockedSlots.single().wearableType)
                        assertEquals(setOf(baseAlpha2.itemId, baseAlpha3.itemId), result.skippedWearableIds)
                        assertNotNull("wearableLimitMessage must be populated", result.wearableLimitMessage)

                        assertEquals(
                            "Committed worn wearables must not exceed 60",
                            WearableType.MAX_WORN_WEARABLES,
                            session.wornWearables.value.values.sumOf { it.size },
                        )
                        assertEquals(
                            "Only fitting alpha layer should be restored",
                            listOf(baseAlpha1.itemId),
                            session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId },
                        )
                        assertEquals(
                            "RLVa-locked shirts must remain worn",
                            lockedTryOnShirts.map { it.itemId },
                            session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId },
                        )

                        val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                        assertTrue("Committed baseAlpha1 must be linked in COF", baseAlpha1.itemId in cofTargets)
                        assertFalse("Skipped baseAlpha2 must not be linked in COF", baseAlpha2.itemId in cofTargets)
                        assertFalse("Skipped baseAlpha3 must not be linked in COF", baseAlpha3.itemId in cofTargets)
                        assertTrue(
                            "Revert must emit MaxWornWearablesExceeded notice",
                            notices.any {
                                (it as? ViewerNotice.Error)?.typedReason ==
                                    SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES)
                            },
                        )
                    } finally {
                        noticeJob.cancel()
                    }
                } finally {
                    session.logout()
                }
            }
        }
    }
}
