package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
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
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.ActiveGesture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

class TryOnAndOutfitStateHardeningTest {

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
                    val initialBakeCount = sim.packets.count { it.first == Msg.AgentSetAppearance }
                    injectWornWearables(
                        sim = sim,
                        serial = 1L,
                        entries = listOf(Triple(shirtItemId, Messages.NULL_UUID, WearableType.SHIRT)),
                    )
                    val _ = session.wornWearables.awaitState(what = "shirt with NULL_UUID worn") {
                        it[WearableType.SHIRT]?.any { w -> w.itemId == shirtItemId } == true
                    }
                    // Wait for the automatic AgentWearablesUpdate-triggered bake to finish before seeding visual params.
                    val _ = sim.awaitState(timeoutMs = 6_000, what = "initial AgentWearablesUpdate bake") { s ->
                        s.packets.count { it.first == Msg.AgentSetAppearance } > initialBakeCount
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

                    val beforeBake = sim.packets.count { it.first == Msg.AgentSetAppearance }
                    session.rebakeAvatarTextures()
                    val bakePkt = sim.awaitState(timeoutMs = 6_000, what = "legacy bake AgentSetAppearance") { s ->
                        s.packets.filter { it.first == Msg.AgentSetAppearance }.getOrNull(beforeBake)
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
}
