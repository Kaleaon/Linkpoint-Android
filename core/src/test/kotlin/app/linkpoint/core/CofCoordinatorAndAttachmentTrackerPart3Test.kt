package app.linkpoint.core

import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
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
import app.linkpoint.core.scene.PCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class CofCoordinatorAndAttachmentTrackerPart3Test : CofCoordinatorAndAttachmentTrackerTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun removeLinksMatchingResolvesUnloadedCofOnDemandAndReturnsFalseWhenUnresolvable(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shirtTargetId = UUID.randomUUID()
        val pantsTargetId = UUID.randomUUID()
        val shirtLinkId = UUID.randomUUID()
        val pantsLinkId = UUID.randomUUID()
        val shirtLink = InventoryItem(shirtLinkId, cofId, "Shirt Link", ViewerSession.AT_LINK, 18, "", assetId = shirtTargetId)
        val pantsLink = InventoryItem(pantsLinkId, cofId, "Pants Link", ViewerSession.AT_LINK, 18, "", assetId = pantsTargetId)

        val deletedIds = CopyOnWriteArrayList<String>()
        val fakeAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun purgeFolder(folderId: String): Boolean = false
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean {
                val _ = deletedIds.add(itemId)
                return true
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(folderId: String, targetId: String, assetType: Int, invType: Int, name: String, description: String): String = error("unused")
        }
        val repo = InventoryRepository(fakeAis, UdpInventoryDataSource())

        // Case 1: FT_CURRENT_OUTFIT starts missing -> resolves via root fetch, loads COF, deletes matching link.
        val resolvableFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                loaded = emptySet(),
            ),
        )
        val fetchedFolders = CopyOnWriteArrayList<UUID>()
        val failures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val resolvableCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = {
                resolvableFlow.value.folders.values.firstOrNull { it.typeDefault == ViewerSession.FT_CURRENT_OUTFIT }?.id
            },
            inventoryFlow = resolvableFlow,
            fetchFolder = { id ->
                val _ = fetchedFolders.add(id)
                when (id) {
                    rootId -> {
                        val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)
                        resolvableFlow.value = resolvableFlow.value.copy(
                            folders = resolvableFlow.value.folders + (cofId to cofFolder),
                            loaded = resolvableFlow.value.loaded + rootId,
                        )
                    }

                    cofId -> {
                        resolvableFlow.value = resolvableFlow.value.copy(
                            items = resolvableFlow.value.items + (cofId to listOf(shirtLink, pantsLink)),
                            loaded = resolvableFlow.value.loaded + cofId,
                        )
                    }
                }
            },
            repositoryProvider = { repo },
            onSyncFailure = { msg, cause -> val _ = failures.add(msg to cause) },
            canFetchCof = { true },
            cofLoadRetryDelayMs = 0L,
        )

        assertTrue(resolvableCoordinator.removeLinksMatching(setOf(shirtTargetId)).succeeded)
        assertEquals(listOf(rootId, cofId), fetchedFolders.toList())
        assertEquals(listOf(shirtLinkId.toString()), deletedIds.toList())
        assertEquals(listOf(pantsLinkId), resolvableFlow.value.items[cofId]?.map { it.id })
        assertTrue(failures.isEmpty())

        // Case 2: Missing rootId -> returns false without fetching or writing to server.
        deletedIds.clear()
        val missingRootFetches = CopyOnWriteArrayList<UUID>()
        val missingRootFlow = MutableStateFlow(InventoryState(rootId = null))
        val missingRootCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { null },
            inventoryFlow = missingRootFlow,
            fetchFolder = { id -> val _ = missingRootFetches.add(id) },
            repositoryProvider = { repo },
        )

        assertFalse(missingRootCoordinator.removeLinksMatching(setOf(shirtTargetId)).succeeded)
        assertTrue(missingRootFetches.isEmpty())
        assertTrue(deletedIds.isEmpty())

        // Case 3: Root fetch does not populate FT_CURRENT_OUTFIT -> returns false without server writes.
        val unresolvableFetches = CopyOnWriteArrayList<UUID>()
        val unresolvableFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                loaded = emptySet(),
            ),
        )
        val unresolvableCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = {
                unresolvableFlow.value.folders.values.firstOrNull { it.typeDefault == ViewerSession.FT_CURRENT_OUTFIT }?.id
            },
            inventoryFlow = unresolvableFlow,
            fetchFolder = { id ->
                val _ = unresolvableFetches.add(id)
                unresolvableFlow.value = unresolvableFlow.value.copy(
                    loaded = unresolvableFlow.value.loaded + id,
                )
            },
            repositoryProvider = { repo },
        )

        assertFalse(unresolvableCoordinator.removeLinksMatching(setOf(shirtTargetId)).succeeded)
        assertEquals(listOf(rootId), unresolvableFetches.toList())
        assertTrue(deletedIds.isEmpty())
    }

    @Test
    fun clothingTakeOffPathsResolveUnloadedCofOnDemandBeforeAppearanceSync(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()

        val shirt1Item = InventoryItem(UUID.randomUUID(), rootId, "Layer 1 Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val shirt2Item = InventoryItem(UUID.randomUUID(), rootId, "Layer 2 Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val pantsItem = InventoryItem(UUID.randomUUID(), rootId, "Black Pants", 5, 18, "", UUID.randomUUID(), flags = WearableType.PANTS.code)
        val socksItem = InventoryItem(UUID.randomUUID(), rootId, "Wool Socks", 5, 18, "", UUID.randomUUID(), flags = WearableType.SOCKS.code)

        val shirt1LinkId = UUID.randomUUID()
        val shirt2LinkId = UUID.randomUUID()
        val pantsLinkId = UUID.randomUUID()
        val socksLinkId = UUID.randomUUID()

        val serverCofItems = CopyOnWriteArrayList<InventoryItem>()
        val patchedDescriptions = CopyOnWriteArrayList<Pair<String, String>>()

        fun llsdRootWithCofResponse(): ByteArray {
            val payload = mapOf(
                "folders" to listOf(
                    mapOf(
                        "folder_id" to rootId,
                        "categories" to listOf(
                            mapOf(
                                "category_id" to cofId,
                                "parent_id" to rootId,
                                "name" to "Current Outfit",
                                "type_default" to ViewerSession.FT_CURRENT_OUTFIT,
                                "version" to 1,
                            ),
                        ),
                        "items" to emptyList<Any>(),
                    ),
                ),
            )
            return Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
        }

        fun resetInventoryToUnloadedRoot(session: ViewerSession) {
            val field = ViewerSession::class.java.getDeclaredField("_inventory")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val flow = field.get(session) as MutableStateFlow<InventoryState>
            flow.value = InventoryState(
                rootId = rootId,
                folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                items = emptyMap(),
                loaded = emptySet(),
            )
        }

        FakeGridSim().use { sim ->
            sim.transferAssets[shapeAssetId] = app.linkpoint.core.scene.LLWearable
                .createDefault(WearableType.SHAPE, "Base Shape")
                .serializeBytes()

            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                override suspend fun request(
                    method: String,
                    url: String,
                    body: ByteArray?,
                    contentType: String?,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == "https://sim.test/seed" -> {
                        val caps = mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        )
                        HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                    }

                    url == "https://sim.test/fetch" -> {
                        val reqText = body?.toString(Charsets.UTF_8).orEmpty()
                        when {
                            reqText.contains(rootId.toString()) -> {
                                val _ = sim.events.add("HTTP:FETCH_ROOT")
                                HttpResponse(200, llsdRootWithCofResponse())
                            }

                            reqText.contains(cofId.toString()) -> {
                                val _ = sim.events.add("HTTP:FETCH_COF")
                                HttpResponse(200, llsdFolderResponse(cofId, serverCofItems.toList()))
                            }

                            else -> HttpResponse(404, ByteArray(0))
                        }
                    }

                    method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                        val deletedId = url.substringAfterLast('/')
                        val _ = serverCofItems.removeIf { it.id.toString() == deletedId }
                        val _ = sim.events.add("HTTP:AIS_DELETE:$deletedId")
                        HttpResponse(200, ByteArray(0))
                    }

                    method == "PATCH" && url.startsWith("https://sim.test/ais/item/") -> {
                        val patchedId = url.substringAfterLast('/')
                        val bodyMap = Llsd.parseXml(body?.toString(Charsets.UTF_8).orEmpty()) as? Map<*, *>
                        val newDesc = bodyMap?.get("desc")?.toString().orEmpty()
                        val _ = patchedDescriptions.add(patchedId to newDesc)
                        val _ = sim.events.add("HTTP:AIS_PATCH:$patchedId:$newDesc")
                        HttpResponse(200, """{"item_id":"$patchedId"}""".toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(http = http, scope = scope)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 42,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.test/seed",
                    firstName = "Ava",
                    lastName = "Tester",
                    regionX = 256000,
                    regionY = 256000,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootId.toString(),
                    mfaHash = null,
                    raw = emptyMap(),
                    inventorySkeleton = listOf(
                        InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    ),
                )
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                sim.activitySignal.awaitCondition(what = "initial connect UDP:APPEARANCE") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }

                // 1) takeOffWearableResult with unloaded FT_CURRENT_OUTFIT resolves COF, deletes link, then syncs appearance.
                val appearanceCountBeforeScenario1 = sim.events.count { it.startsWith("UDP:APPEARANCE:") }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SHIRT, shirt1Item.id, shirt1Item.assetId!!),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "SHIRT worn for scenario 1") {
                    it[WearableType.SHIRT]?.firstOrNull()?.itemId == shirt1Item.id
                }
                sim.activitySignal.awaitCondition(what = "initial UDP:APPEARANCE for scenario 1") {
                    sim.events.count { it.startsWith("UDP:APPEARANCE:") } > appearanceCountBeforeScenario1
                }
                serverCofItems.clear()
                val _ = serverCofItems.add(
                    InventoryItem(shirt1LinkId, cofId, shirt1Item.name, ViewerSession.AT_LINK, 18, "", shirt1Item.id, flags = shirt1Item.flags),
                )
                resetInventoryToUnloadedRoot(session)
                sim.events.clear()

                assertTrue(session.takeOffWearableResult(WearableType.SHIRT).isSuccess)
                sim.activitySignal.awaitCondition(what = "UDP:APPEARANCE after takeOffWearableResult") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }
                val s1RootIdx = sim.events.indexOf("HTTP:FETCH_ROOT")
                val s1CofIdx = sim.events.indexOf("HTTP:FETCH_COF")
                val s1DelIdx = sim.events.indexOf("HTTP:AIS_DELETE:$shirt1LinkId")
                val s1AppearIdx = sim.events.indexOfFirst { it.startsWith("UDP:APPEARANCE:") }
                assertTrue("takeOffWearableResult must resolve COF via root fetch before loading COF: ${sim.events}", s1RootIdx in 0 until s1CofIdx)
                assertTrue("takeOffWearableResult must load COF before deleting link: ${sim.events}", s1CofIdx in 0 until s1DelIdx)
                assertTrue("takeOffWearableResult must delete COF link before appearance sync: ${sim.events}", s1DelIdx in 0 until s1AppearIdx)

                // 2) takeOffWearableItemResult on a 2-layer stackable slot with unloaded FT_CURRENT_OUTFIT
                //    resolves COF, deletes removed link, syncs remaining layer order, then syncs appearance.
                val appearanceCountBeforeScenario2 = sim.events.count { it.startsWith("UDP:APPEARANCE:") }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SHIRT, shirt1Item.id, shirt1Item.assetId),
                            WornWearable(WearableType.SHIRT, shirt2Item.id, shirt2Item.assetId!!),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "two SHIRT layers worn for scenario 2") {
                    it[WearableType.SHIRT]?.map { w -> w.itemId } == listOf(shirt1Item.id, shirt2Item.id)
                }
                sim.activitySignal.awaitCondition(what = "initial UDP:APPEARANCE for scenario 2") {
                    sim.events.count { it.startsWith("UDP:APPEARANCE:") } > appearanceCountBeforeScenario2
                }
                val shirtLayer0Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.SHIRT, 0))
                val shirtLayer1Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.SHIRT, 1))
                serverCofItems.clear()
                val _ = serverCofItems.addAll(
                    listOf(
                        InventoryItem(shirt1LinkId, cofId, shirt1Item.name, ViewerSession.AT_LINK, 18, shirtLayer0Desc, shirt1Item.id, flags = shirt1Item.flags),
                        InventoryItem(shirt2LinkId, cofId, shirt2Item.name, ViewerSession.AT_LINK, 18, shirtLayer1Desc, shirt2Item.id, flags = shirt2Item.flags),
                    ),
                )
                patchedDescriptions.clear()
                resetInventoryToUnloadedRoot(session)
                sim.events.clear()

                assertTrue(session.takeOffWearableItemResult(shirt1Item.id).isSuccess)
                sim.activitySignal.awaitCondition(what = "UDP:APPEARANCE after takeOffWearableItemResult") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }
                val s2RootIdx = sim.events.indexOf("HTTP:FETCH_ROOT")
                val s2CofIdx = sim.events.indexOf("HTTP:FETCH_COF")
                val s2DelIdx = sim.events.indexOf("HTTP:AIS_DELETE:$shirt1LinkId")
                val s2PatchIdx = sim.events.indexOf("HTTP:AIS_PATCH:$shirt2LinkId:$shirtLayer0Desc")
                val s2AppearIdx = sim.events.indexOfFirst { it.startsWith("UDP:APPEARANCE:") }
                assertTrue("takeOffWearableItemResult must resolve COF via root fetch before loading COF: ${sim.events}", s2RootIdx in 0 until s2CofIdx)
                assertTrue("takeOffWearableItemResult must load COF before deleting link: ${sim.events}", s2CofIdx in 0 until s2DelIdx)
                assertTrue("takeOffWearableItemResult must sync remaining stackable layer order after delete: ${sim.events}", s2DelIdx in 0 until s2PatchIdx)
                assertTrue("takeOffWearableItemResult must sync layer order before appearance sync: ${sim.events}", s2PatchIdx in 0 until s2AppearIdx)
                assertEquals(listOf(shirt2LinkId.toString() to shirtLayer0Desc), patchedDescriptions.toList())

                // 3) removeAllClothesResult with unloaded FT_CURRENT_OUTFIT resolves COF, deletes clothing links, then syncs appearance.
                val appearanceCountBeforeScenario3 = sim.events.count { it.startsWith("UDP:APPEARANCE:") }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 3L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.PANTS, pantsItem.id, pantsItem.assetId!!),
                            WornWearable(WearableType.SOCKS, socksItem.id, socksItem.assetId!!),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "PANTS and SOCKS worn for scenario 3") {
                    it[WearableType.PANTS]?.firstOrNull()?.itemId == pantsItem.id &&
                        it[WearableType.SOCKS]?.firstOrNull()?.itemId == socksItem.id
                }
                sim.activitySignal.awaitCondition(what = "initial UDP:APPEARANCE for scenario 3") {
                    sim.events.count { it.startsWith("UDP:APPEARANCE:") } > appearanceCountBeforeScenario3
                }
                serverCofItems.clear()
                val _ = serverCofItems.addAll(
                    listOf(
                        InventoryItem(pantsLinkId, cofId, pantsItem.name, ViewerSession.AT_LINK, 18, "", pantsItem.id, flags = pantsItem.flags),
                        InventoryItem(socksLinkId, cofId, socksItem.name, ViewerSession.AT_LINK, 18, "", socksItem.id, flags = socksItem.flags),
                    ),
                )
                resetInventoryToUnloadedRoot(session)
                sim.events.clear()

                assertTrue(session.removeAllClothesResult().isSuccess)
                sim.activitySignal.awaitCondition(what = "UDP:APPEARANCE after removeAllClothesResult") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }
                val s3RootIdx = sim.events.indexOf("HTTP:FETCH_ROOT")
                val s3CofIdx = sim.events.indexOf("HTTP:FETCH_COF")
                val s3DelPantsIdx = sim.events.indexOf("HTTP:AIS_DELETE:$pantsLinkId")
                val s3DelSocksIdx = sim.events.indexOf("HTTP:AIS_DELETE:$socksLinkId")
                val s3AppearIdx = sim.events.indexOfFirst { it.startsWith("UDP:APPEARANCE:") }
                assertTrue("removeAllClothesResult must resolve COF via root fetch before loading COF: ${sim.events}", s3RootIdx in 0 until s3CofIdx)
                assertTrue("removeAllClothesResult must delete pants link after loading COF: ${sim.events}", s3CofIdx in 0 until s3DelPantsIdx)
                assertTrue("removeAllClothesResult must delete socks link after loading COF: ${sim.events}", s3CofIdx in 0 until s3DelSocksIdx)
                assertTrue("removeAllClothesResult must delete COF links before appearance sync: ${sim.events}", maxOf(s3DelPantsIdx, s3DelSocksIdx) < s3AppearIdx)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun partialRlvaLockedWearableRemovalReindexesSurvivingCofLayersBeforeAppearanceSync(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val lockedFolderId = UUID.randomUUID()
        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()

        val shirtUnlocked = InventoryItem(UUID.randomUUID(), rootId, "Unlocked Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val shirtLocked = InventoryItem(UUID.randomUUID(), lockedFolderId, "Locked Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val jacketUnlocked = InventoryItem(UUID.randomUUID(), rootId, "Unlocked Jacket", 5, 18, "", UUID.randomUUID(), flags = WearableType.JACKET.code)
        val jacketLocked = InventoryItem(UUID.randomUUID(), lockedFolderId, "Locked Jacket", 5, 18, "", UUID.randomUUID(), flags = WearableType.JACKET.code)
        val pantsLocked = InventoryItem(UUID.randomUUID(), lockedFolderId, "Locked Pants", 5, 18, "", UUID.randomUUID(), flags = WearableType.PANTS.code)

        val shirtUnlockedLinkId = UUID.randomUUID()
        val shirtLockedLinkId = UUID.randomUUID()
        val jacketUnlockedLinkId = UUID.randomUUID()
        val jacketLockedLinkId = UUID.randomUUID()
        val pantsLockedLinkId = UUID.randomUUID()

        val serverCofItems = CopyOnWriteArrayList<InventoryItem>()
        val patchedDescriptions = CopyOnWriteArrayList<Pair<String, String>>()

        fun seedInventory(session: ViewerSession) {
            val field = ViewerSession::class.java.getDeclaredField("_inventory")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val flow = field.get(session) as MutableStateFlow<InventoryState>
            flow.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                    rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                    lockedFolderId to InventoryFolder(lockedFolderId, rlvRootId, "Restraints", -1, 1),
                ),
                items = mapOf(
                    rootId to listOf(shirtUnlocked, jacketUnlocked),
                    lockedFolderId to listOf(shirtLocked, jacketLocked, pantsLocked),
                    cofId to serverCofItems.toList(),
                ),
                loaded = setOf(rootId, cofId, rlvRootId, lockedFolderId),
            )
        }

        FakeGridSim().use { sim ->
            sim.transferAssets[shapeAssetId] = app.linkpoint.core.scene.LLWearable
                .createDefault(WearableType.SHAPE, "Base Shape")
                .serializeBytes()

            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                override suspend fun request(
                    method: String,
                    url: String,
                    body: ByteArray?,
                    contentType: String?,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == "https://sim.test/seed" -> {
                        val caps = mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        )
                        HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                    }

                    url == "https://sim.test/fetch" -> {
                        val reqText = body?.toString(Charsets.UTF_8).orEmpty()
                        if (reqText.contains(cofId.toString())) {
                            HttpResponse(200, llsdFolderResponse(cofId, serverCofItems.toList()))
                        } else {
                            HttpResponse(404, ByteArray(0))
                        }
                    }

                    method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                        val deletedId = url.substringAfterLast('/')
                        val _ = serverCofItems.removeIf { it.id.toString() == deletedId }
                        val _ = sim.events.add("HTTP:AIS_DELETE:$deletedId")
                        HttpResponse(200, ByteArray(0))
                    }

                    method == "PATCH" && url.startsWith("https://sim.test/ais/item/") -> {
                        val patchedId = url.substringAfterLast('/')
                        val bodyMap = Llsd.parseXml(body?.toString(Charsets.UTF_8).orEmpty()) as? Map<*, *>
                        val newDesc = bodyMap?.get("desc")?.toString().orEmpty()
                        val _ = patchedDescriptions.add(patchedId to newDesc)
                        val _ = sim.events.add("HTTP:AIS_PATCH:$patchedId:$newDesc")
                        HttpResponse(200, """{"item_id":"$patchedId"}""".toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(http = http, scope = scope)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 43,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.test/seed",
                    firstName = "Ava",
                    lastName = "Tester",
                    regionX = 256000,
                    regionY = 256000,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootId.toString(),
                    mfaHash = null,
                    raw = emptyMap(),
                    inventorySkeleton = listOf(
                        InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                        InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                        InventoryFolder(lockedFolderId, rlvRootId, "Restraints", -1, 1),
                    ),
                )
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                sim.activitySignal.awaitCondition(what = "initial connect UDP:APPEARANCE") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }

                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Restraints=n")

                // 1) takeOffWearableResult removes unlocked SHIRT at index 0 and re-indexes surviving locked SHIRT from 1 -> 0 before appearance sync.
                val shirtLayer0Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.SHIRT, 0))
                val shirtLayer1Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.SHIRT, 1))
                serverCofItems.clear()
                val _ = serverCofItems.addAll(
                    listOf(
                        InventoryItem(shirtUnlockedLinkId, cofId, shirtUnlocked.name, ViewerSession.AT_LINK, 18, shirtLayer0Desc, shirtUnlocked.id, flags = shirtUnlocked.flags),
                        InventoryItem(shirtLockedLinkId, cofId, shirtLocked.name, ViewerSession.AT_LINK, 18, shirtLayer1Desc, shirtLocked.id, flags = shirtLocked.flags),
                    ),
                )
                seedInventory(session)

                val appearanceCountBeforeScenario1 = sim.events.count { it.startsWith("UDP:APPEARANCE:") }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SHIRT, shirtUnlocked.id, shirtUnlocked.assetId!!),
                            WornWearable(WearableType.SHIRT, shirtLocked.id, shirtLocked.assetId!!),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "two SHIRT layers worn") {
                    it[WearableType.SHIRT]?.map { w -> w.itemId } == listOf(shirtUnlocked.id, shirtLocked.id)
                }
                sim.activitySignal.awaitCondition(what = "initial UDP:APPEARANCE for scenario 1") {
                    sim.events.count { it.startsWith("UDP:APPEARANCE:") } > appearanceCountBeforeScenario1
                }
                patchedDescriptions.clear()
                sim.events.clear()

                val takeOffRes = session.takeOffWearableResult(WearableType.SHIRT)
                assertTrue("Expected Success, got $takeOffRes", takeOffRes is OutfitActionResult.Success)
                assertEquals(listOf(shirtLocked.id), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })

                sim.activitySignal.awaitCondition(what = "UDP:APPEARANCE after partial RLVa takeOffWearableResult") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }
                val s1DelIdx = sim.events.indexOf("HTTP:AIS_DELETE:$shirtUnlockedLinkId")
                val s1PatchIdx = sim.events.indexOf("HTTP:AIS_PATCH:$shirtLockedLinkId:$shirtLayer0Desc")
                val s1AppearIdx = sim.events.indexOfFirst { it.startsWith("UDP:APPEARANCE:") }
                assertTrue("takeOffWearableResult must delete unlocked link before re-indexing surviving locked link: ${sim.events}", s1DelIdx in 0 until s1PatchIdx)
                assertTrue("takeOffWearableResult must patch surviving locked link to index 0 before appearance sync: ${sim.events}", s1PatchIdx in 0 until s1AppearIdx)
                assertEquals(listOf(shirtLockedLinkId.toString() to shirtLayer0Desc), patchedDescriptions.toList())
                sim.activitySignal.awaitCondition(what = "pendingLayerOrderMutations released after takeOffWearableResult") {
                    session.pendingLayerOrderMutations.isEmpty()
                }
                assertTrue(session.pendingLayerOrderMutations.isEmpty())

                // 2) removeAllClothesResult removes unlocked JACKET at index 0, re-indexes locked JACKET from 1 -> 0,
                //    and skips untouched locked PANTS slot.
                val jacketLayer0Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.JACKET, 0))
                val jacketLayer1Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.JACKET, 1))
                val pantsStaleLayer1Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.PANTS, 1))
                serverCofItems.clear()
                val _ = serverCofItems.addAll(
                    listOf(
                        InventoryItem(jacketUnlockedLinkId, cofId, jacketUnlocked.name, ViewerSession.AT_LINK, 18, jacketLayer0Desc, jacketUnlocked.id, flags = jacketUnlocked.flags),
                        InventoryItem(jacketLockedLinkId, cofId, jacketLocked.name, ViewerSession.AT_LINK, 18, jacketLayer1Desc, jacketLocked.id, flags = jacketLocked.flags),
                        InventoryItem(pantsLockedLinkId, cofId, pantsLocked.name, ViewerSession.AT_LINK, 18, pantsStaleLayer1Desc, pantsLocked.id, flags = pantsLocked.flags),
                    ),
                )
                seedInventory(session)

                val appearanceCountBeforeScenario2 = sim.events.count { it.startsWith("UDP:APPEARANCE:") }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.JACKET, jacketUnlocked.id, jacketUnlocked.assetId!!),
                            WornWearable(WearableType.JACKET, jacketLocked.id, jacketLocked.assetId!!),
                            WornWearable(WearableType.PANTS, pantsLocked.id, pantsLocked.assetId!!),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "JACKET stack and locked PANTS worn") {
                    it[WearableType.JACKET]?.map { w -> w.itemId } == listOf(jacketUnlocked.id, jacketLocked.id) &&
                        it[WearableType.PANTS]?.map { w -> w.itemId } == listOf(pantsLocked.id)
                }
                sim.activitySignal.awaitCondition(what = "initial UDP:APPEARANCE for scenario 2") {
                    sim.events.count { it.startsWith("UDP:APPEARANCE:") } > appearanceCountBeforeScenario2
                }
                patchedDescriptions.clear()
                sim.events.clear()

                val stripRes = session.removeAllClothesResult()
                assertTrue("Expected Success, got $stripRes", stripRes is OutfitActionResult.Success)
                assertEquals(listOf(jacketLocked.id), session.wornWearables.value[WearableType.JACKET]?.map { it.itemId })
                assertEquals(listOf(pantsLocked.id), session.wornWearables.value[WearableType.PANTS]?.map { it.itemId })

                sim.activitySignal.awaitCondition(what = "UDP:APPEARANCE after partial RLVa removeAllClothesResult") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }
                val s2DelIdx = sim.events.indexOf("HTTP:AIS_DELETE:$jacketUnlockedLinkId")
                val s2PatchIdx = sim.events.indexOf("HTTP:AIS_PATCH:$jacketLockedLinkId:$jacketLayer0Desc")
                val s2AppearIdx = sim.events.indexOfFirst { it.startsWith("UDP:APPEARANCE:") }
                assertTrue("removeAllClothesResult must delete unlocked link before re-indexing surviving locked link: ${sim.events}", s2DelIdx in 0 until s2PatchIdx)
                assertTrue("removeAllClothesResult must patch surviving locked link to index 0 before appearance sync: ${sim.events}", s2PatchIdx in 0 until s2AppearIdx)
                assertEquals(listOf(jacketLockedLinkId.toString() to jacketLayer0Desc), patchedDescriptions.toList())
                sim.activitySignal.awaitCondition(what = "pendingLayerOrderMutations released after removeAllClothesResult") {
                    session.pendingLayerOrderMutations.isEmpty()
                }
                assertTrue(session.pendingLayerOrderMutations.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderReplacePurgesBrokenConfirmedMissingUnclassifiedAndNonOutfitLinksAndSavesCleanly(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val newOutfitId = UUID.randomUUID()

        val shapeId = UUID.randomUUID()
        val skinId = UUID.randomUUID()
        val carriedPantsId = UUID.randomUUID()
        val lockedJacketId = UUID.randomUUID()
        val lockedNeckAttachId = UUID.randomUUID()
        val incomingShirtId = UUID.randomUUID()

        val selfCycleId = UUID.randomUUID()
        val cycleAId = UUID.randomUUID()
        val cycleBId = UUID.randomUUID()
        val confirmedMissingAttachId = UUID.randomUUID()
        val confirmedMissingShirtId = UUID.randomUUID()

        val cofShapeLink = InventoryItem(UUID.randomUUID(), cofId, "Shape", ViewerSession.AT_LINK, 18, "", shapeId, flags = WearableType.SHAPE.code)
        val cofSkinLink = InventoryItem(UUID.randomUUID(), cofId, "Skin", ViewerSession.AT_LINK, 18, "", skinId, flags = WearableType.SKIN.code)
        val cofCarriedPantsLink = InventoryItem(UUID.randomUUID(), cofId, "Carried Pants", ViewerSession.AT_LINK, 18, "", carriedPantsId, flags = WearableType.PANTS.code)
        val cofLockedJacketLink = InventoryItem(UUID.randomUUID(), cofId, "Locked Jacket", ViewerSession.AT_LINK, 18, "", lockedJacketId, flags = WearableType.JACKET.code)
        val cofLockedNeckLink = InventoryItem(UUID.randomUUID(), cofId, "RLV Collar", ViewerSession.AT_LINK, 6, "", lockedNeckAttachId)

        val nullUuidAttachLink = InventoryItem(UUID.randomUUID(), cofId, "Broken Object Link", ViewerSession.AT_LINK, 6, "", Messages.NULL_UUID)
        val nullUuidMeshLink = InventoryItem(UUID.randomUUID(), cofId, "Broken Mesh Link", ViewerSession.AT_LINK, 22, "", Messages.NULL_UUID)
        val nullTargetLink = InventoryItem(UUID.randomUUID(), cofId, "Null Target Link", ViewerSession.AT_LINK, 6, "", null)
        val selfCycleLink = InventoryItem(selfCycleId, cofId, "Self Cycle Link", ViewerSession.AT_LINK, 6, "", selfCycleId)
        val cycleLinkA = InventoryItem(cycleAId, cofId, "Cycle Link A", ViewerSession.AT_LINK, 6, "", cycleBId)
        val cycleLinkB = InventoryItem(cycleBId, cofId, "Cycle Link B", ViewerSession.AT_LINK, 6, "", cycleAId)
        val confirmedMissingAttachLink = InventoryItem(UUID.randomUUID(), cofId, "Missing Attachment", ViewerSession.AT_LINK, 6, "", confirmedMissingAttachId)
        val confirmedMissingWearableLink = InventoryItem(UUID.randomUUID(), cofId, "Missing Shirt", ViewerSession.AT_LINK, 18, "", confirmedMissingShirtId, flags = WearableType.SHIRT.code)
        val unmappedInvTypeNoneLink = InventoryItem(UUID.randomUUID(), cofId, "Unmapped None", ViewerSession.AT_LINK, -1, "", UUID.randomUUID())
        val unmappedInvTypeOtherLink = InventoryItem(UUID.randomUUID(), cofId, "Unmapped Other", ViewerSession.AT_LINK, 99, "", UUID.randomUUID())
        val notecardLink = InventoryItem(UUID.randomUUID(), cofId, "Outfit Note", ViewerSession.AT_LINK, 7, "", UUID.randomUUID())
        val landmarkLink = InventoryItem(UUID.randomUUID(), cofId, "Shop LM", ViewerSession.AT_LINK, 3, "", UUID.randomUUID())
        val textureLink = InventoryItem(UUID.randomUUID(), cofId, "Preview Tex", ViewerSession.AT_LINK, 0, "", UUID.randomUUID())

        val incomingCarriedPants = InventoryItem(carriedPantsId, newOutfitId, "Carried Pants", 5, 18, "", UUID.randomUUID(), flags = WearableType.PANTS.code)
        val incomingShirt = InventoryItem(incomingShirtId, newOutfitId, "New Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)

        val initialCofItems = listOf(
            cofShapeLink,
            cofSkinLink,
            cofCarriedPantsLink,
            cofLockedJacketLink,
            cofLockedNeckLink,
            nullUuidAttachLink,
            nullUuidMeshLink,
            nullTargetLink,
            selfCycleLink,
            cycleLinkA,
            cycleLinkB,
            confirmedMissingAttachLink,
            confirmedMissingWearableLink,
            unmappedInvTypeNoneLink,
            unmappedInvTypeOtherLink,
            notecardLink,
            landmarkLink,
            textureLink,
        )
        val deletedIds = CopyOnWriteArrayList<String>()

        FakeGridSim().use { sim ->
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                        Llsd.toXml(
                            mapOf(
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                                "InventoryAPIv3" to "https://sim.test/ais",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url == "https://sim.test/fetch" -> {
                        val req = body?.toString(Charsets.UTF_8).orEmpty()
                        if (req.contains(cofId.toString())) {
                            val remaining = initialCofItems.filterNot {
                                it.id.toString() in deletedIds || it.id == selfCycleLink.id
                            }
                            HttpResponse(200, llsdFolderResponse(cofId, remaining))
                        } else {
                            HttpResponse(200, llsdFolderResponse(newOutfitId, listOf(incomingCarriedPants, incomingShirt)))
                        }
                    }

                    method == "POST" && url.startsWith("https://sim.test/ais/category/") -> {
                        val reqText = body?.toString(Charsets.UTF_8).orEmpty()
                        if (reqText.contains("categories")) {
                            val newCatId = UUID.randomUUID()
                            HttpResponse(
                                200,
                                Llsd.toXml(
                                    mapOf(
                                        "_embedded" to mapOf(
                                            "categories" to mapOf(
                                                newCatId.toString() to mapOf(
                                                    "category_id" to newCatId,
                                                    "name" to "Clean Saved Outfit",
                                                    "type_default" to 47,
                                                    "version" to 1,
                                                ),
                                            ),
                                        ),
                                    ),
                                ).toByteArray(Charsets.UTF_8),
                            )
                        } else {
                            val parsedReq = runCatching { Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *> }.getOrNull()
                            val requestedLinks = (parsedReq?.get("links") as? List<*>).orEmpty()
                            if (requestedLinks.isNotEmpty()) {
                                val createdLinks = requestedLinks.associate { entry ->
                                    val linkMap = entry as? Map<*, *>
                                    val newLinkId = UUID.randomUUID()
                                    val linkedId = linkMap?.get("linked_id") ?: UUID.randomUUID()
                                    newLinkId.toString() to mapOf(
                                        "item_id" to newLinkId,
                                        "linked_id" to linkedId,
                                    )
                                }
                                HttpResponse(
                                    200,
                                    Llsd.toXml(mapOf("_embedded" to mapOf("links" to createdLinks))).toByteArray(Charsets.UTF_8),
                                )
                            } else {
                                HttpResponse(200, """{"item_id":"${UUID.randomUUID()}"}""".toByteArray(Charsets.UTF_8))
                            }
                        }
                    }

                    method == "PATCH" && url.startsWith("https://sim.test/ais/item/") ->
                        HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))

                    method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                        deletedIds += url.substringAfterLast('/')
                        HttpResponse(200, ByteArray(0))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L)
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val noticeJob = scope.launch { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, myOutfitsId, newOutfitId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }

                val avatarLocalId = 100L
                sim.inject(Outgoing(Msg.ObjectUpdate, buildFullObjectUpdate(avatarLocalId, sim.agent, 0L, 0, PCode.AVATAR), true))
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        buildFullObjectUpdate(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = avatarLocalId,
                            attachmentPoint = 39, // Neck
                            nameValues = "AttachItemID STRING RW SV $lockedNeckAttachId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "locked neck point resolved") {
                    if (session.resolveAttachmentPointName(lockedNeckAttachId) == "neck") true else null
                }

                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeId, UUID.randomUUID()),
                            WornWearable(WearableType.SKIN, skinId, UUID.randomUUID()),
                            WornWearable(WearableType.PANTS, carriedPantsId, UUID.randomUUID()),
                            WornWearable(WearableType.JACKET, lockedJacketId, UUID.randomUUID()),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "4 initial worn wearables") { it.size == 4 }

                val shapeItem = InventoryItem(shapeId, rootId, "Shape", 13, 18, "", UUID.randomUUID(), flags = WearableType.SHAPE.code)
                val skinItem = InventoryItem(skinId, rootId, "Skin", 13, 18, "", UUID.randomUUID(), flags = WearableType.SKIN.code)
                val lockedJacketItem = InventoryItem(lockedJacketId, rootId, "Locked Jacket", 5, 18, "", UUID.randomUUID(), flags = WearableType.JACKET.code)
                val lockedNeckItem = InventoryItem(lockedNeckAttachId, rootId, "RLV Collar", 6, 6, "", UUID.randomUUID())
                seedFolderItems(session, rootId, listOf(shapeItem, skinItem, lockedJacketItem, lockedNeckItem), markLoaded = true)
                seedFolderItems(session, cofId, initialCofItems, markLoaded = true)
                seedFolderItems(session, newOutfitId, listOf(incomingCarriedPants, incomingShirt), markLoaded = true)
                val _ = session.confirmedMissingInventoryItemIds.add(confirmedMissingAttachId)
                val _ = session.confirmedMissingInventoryItemIds.add(confirmedMissingShirtId)

                session.setRlvaEnabled(true)
                session.rlva.processCommand(UUID.randomUUID(), "RLV Collar", "@remoutfit:jacket=n,detach:neck=n")

                assertTrue(session.wearOutfitFolder(newOutfitId, replace = true))

                val cofAfterIds = session.inventory.value.items[cofId].orEmpty().map { it.id }.toSet()
                val expectedServerDeleted = listOf(
                    nullUuidAttachLink,
                    nullUuidMeshLink,
                    nullTargetLink,
                    cycleLinkA,
                    cycleLinkB,
                    confirmedMissingAttachLink,
                    confirmedMissingWearableLink,
                    unmappedInvTypeNoneLink,
                    unmappedInvTypeOtherLink,
                    notecardLink,
                    landmarkLink,
                    textureLink,
                )
                for (purged in expectedServerDeleted) {
                    assertFalse("Expected ${purged.name} to be removed from COF", purged.id in cofAfterIds)
                    assertEquals("Expected server delete for ${purged.name}", 1, deletedIds.count { it == purged.id.toString() })
                }

                // Self-referential cyclic link is removed locally without sending a server DELETE.
                assertFalse("Expected self-referential cyclic link to be removed from COF", selfCycleLink.id in cofAfterIds)
                assertEquals("Self-referential cyclic link must not send server delete", 0, deletedIds.count { it == selfCycleLink.id.toString() })

                // Mandatory body parts, carried-over items, and RLVa-locked items remain intact.
                for (kept in listOf(cofShapeLink, cofSkinLink, cofCarriedPantsLink, cofLockedJacketLink, cofLockedNeckLink)) {
                    assertTrue("Expected ${kept.name} to remain in COF", kept.id in cofAfterIds)
                    assertEquals("Protected link ${kept.name} must not be deleted", 0, deletedIds.count { it == kept.id.toString() })
                }

                // Saving the outfit after replace must report zero broken links and emit no BrokenOutfitLinksSkipped notice.
                val saveResult = session.saveCurrentOutfitResult("Clean Saved Outfit")
                assertTrue("Expected clean SaveOutfitResult.Success, got $saveResult", saveResult is SaveOutfitResult.Success)
                val success = saveResult as SaveOutfitResult.Success
                assertEquals(0, success.skippedBrokenLinkCount)
                assertFalse(
                    "Expected no BrokenOutfitLinksSkipped notice after replace cleanup",
                    notices.filterIsInstance<ViewerNotice.Info>()
                        .any { it.typedReason is SessionNoticeReason.BrokenOutfitLinksSkipped },
                )
            } finally {
                noticeJob.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderAdditivePreservesBrokenLinksAndReplacePreservesProtectedConfirmedMissingLinks(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val additiveOutfitId = UUID.randomUUID()

        val shapeId = UUID.randomUUID()
        val missingSkinId = UUID.randomUUID()
        val missingCarriedPantsId = UUID.randomUUID()
        val missingLockedJacketId = UUID.randomUUID()
        val missingLockedNeckId = UUID.randomUUID()
        val incomingShirtId = UUID.randomUUID()

        val cofShapeLink = InventoryItem(UUID.randomUUID(), cofId, "Shape", ViewerSession.AT_LINK, 18, "", shapeId, flags = WearableType.SHAPE.code)
        val cofMissingSkinLink = InventoryItem(UUID.randomUUID(), cofId, "Missing Skin", ViewerSession.AT_LINK, 18, "", missingSkinId, flags = WearableType.SKIN.code)
        val cofMissingCarriedPantsLink = InventoryItem(UUID.randomUUID(), cofId, "Missing Carried Pants", ViewerSession.AT_LINK, 18, "", missingCarriedPantsId, flags = WearableType.PANTS.code)
        val cofMissingLockedJacketLink = InventoryItem(UUID.randomUUID(), cofId, "Missing Locked Jacket", ViewerSession.AT_LINK, 18, "", missingLockedJacketId, flags = WearableType.JACKET.code)
        val cofMissingLockedNeckLink = InventoryItem(UUID.randomUUID(), cofId, "Missing Locked Neck", ViewerSession.AT_LINK, 6, "", missingLockedNeckId)
        val nullUuidAttachLink = InventoryItem(UUID.randomUUID(), cofId, "Broken Attach", ViewerSession.AT_LINK, 6, "", Messages.NULL_UUID)
        val unmappedLink = InventoryItem(UUID.randomUUID(), cofId, "Unmapped", ViewerSession.AT_LINK, -1, "", UUID.randomUUID())
        val notecardLink = InventoryItem(UUID.randomUUID(), cofId, "Note", ViewerSession.AT_LINK, 7, "", UUID.randomUUID())

        val incomingShirt = InventoryItem(incomingShirtId, additiveOutfitId, "Incoming Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val incomingCarriedPantsLink = InventoryItem(UUID.randomUUID(), additiveOutfitId, "Carried Pants Link", ViewerSession.AT_LINK, 18, "", missingCarriedPantsId, flags = WearableType.PANTS.code)

        val initialCofItems = listOf(
            cofShapeLink,
            cofMissingSkinLink,
            cofMissingCarriedPantsLink,
            cofMissingLockedJacketLink,
            cofMissingLockedNeckLink,
            nullUuidAttachLink,
            unmappedLink,
            notecardLink,
        )
        val deletedIds = CopyOnWriteArrayList<String>()

        FakeGridSim().use { sim ->
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                        Llsd.toXml(
                            mapOf(
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                                "InventoryAPIv3" to "https://sim.test/ais",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url == "https://sim.test/fetch" -> {
                        val req = body?.toString(Charsets.UTF_8).orEmpty()
                        if (req.contains(cofId.toString())) {
                            val remaining = initialCofItems.filterNot { it.id.toString() in deletedIds }
                            HttpResponse(200, llsdFolderResponse(cofId, remaining))
                        } else {
                            HttpResponse(200, llsdFolderResponse(additiveOutfitId, listOf(incomingShirt, incomingCarriedPantsLink)))
                        }
                    }

                    method == "POST" && url.startsWith("https://sim.test/ais/category/") -> {
                        val parsed = body?.let { runCatching { Llsd.parseXml(it) as? Map<*, *> }.getOrNull() }
                        val count = ((parsed?.get("links") as? List<*>)?.size ?: 1).coerceAtLeast(1)
                        val linksJson = (1..count).joinToString(",") { """{"item_id":"${UUID.randomUUID()}"}""" }
                        HttpResponse(200, """{"_embedded":{"links":[$linksJson]}}""".toByteArray(Charsets.UTF_8))
                    }

                    method == "PATCH" && url.startsWith("https://sim.test/ais/item/") ->
                        HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))

                    method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                        deletedIds += url.substringAfterLast('/')
                        HttpResponse(200, ByteArray(0))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L)
            try {
                session.connect(buildLogin(sim, rootId, cofId, myOutfitsId, additiveOutfitId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }

                val avatarLocalId = 100L
                sim.inject(Outgoing(Msg.ObjectUpdate, buildFullObjectUpdate(avatarLocalId, sim.agent, 0L, 0, PCode.AVATAR), true))
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        buildFullObjectUpdate(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            parentId = avatarLocalId,
                            attachmentPoint = 39, // Neck
                            nameValues = "AttachItemID STRING RW SV $missingLockedNeckId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "missing locked neck point resolved") {
                    if (session.resolveAttachmentPointName(missingLockedNeckId) == "neck") true else null
                }

                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeId, UUID.randomUUID()),
                            WornWearable(WearableType.SKIN, missingSkinId, UUID.randomUUID()),
                            WornWearable(WearableType.PANTS, missingCarriedPantsId, UUID.randomUUID()),
                            WornWearable(WearableType.JACKET, missingLockedJacketId, UUID.randomUUID()),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "4 worn wearables") { it.size == 4 }

                seedFolderItems(
                    session,
                    cofId,
                    listOf(
                        cofShapeLink,
                        cofMissingSkinLink,
                        cofMissingCarriedPantsLink,
                        cofMissingLockedJacketLink,
                        cofMissingLockedNeckLink,
                        nullUuidAttachLink,
                        unmappedLink,
                        notecardLink,
                    ),
                    markLoaded = true,
                )
                seedFolderItems(session, additiveOutfitId, listOf(incomingShirt, incomingCarriedPantsLink), markLoaded = true)
                val _ = session.confirmedMissingInventoryItemIds.add(missingSkinId)
                val _ = session.confirmedMissingInventoryItemIds.add(missingCarriedPantsId)
                val _ = session.confirmedMissingInventoryItemIds.add(missingLockedJacketId)
                val _ = session.confirmedMissingInventoryItemIds.add(missingLockedNeckId)

                session.setRlvaEnabled(true)
                session.rlva.processCommand(UUID.randomUUID(), "RLV Collar", "@remoutfit:jacket=n,detach:neck=n")

                // 1) Additive wear (replace = false) must NOT purge broken, unclassified, or non-outfit COF links.
                assertTrue(session.wearOutfitFolder(additiveOutfitId, replace = false))
                val cofAfterAdditive = session.inventory.value.items[cofId].orEmpty().map { it.id }.toSet()
                assertTrue(nullUuidAttachLink.id in cofAfterAdditive)
                assertTrue(unmappedLink.id in cofAfterAdditive)
                assertTrue(notecardLink.id in cofAfterAdditive)
                assertTrue("Additive wear must not delete any COF links", deletedIds.isEmpty())

                // 2) Replace wear (replace = true) purges broken/unclassified/non-outfit links while preserving
                //    confirmed-missing body parts, carried-over items, and RLVa-locked wearables/attachments.
                assertTrue(session.wearOutfitFolder(additiveOutfitId, replace = true))
                val cofAfterReplace = session.inventory.value.items[cofId].orEmpty().map { it.id }.toSet()
                assertFalse(nullUuidAttachLink.id in cofAfterReplace)
                assertFalse(unmappedLink.id in cofAfterReplace)
                assertFalse(notecardLink.id in cofAfterReplace)

                for (protected in listOf(
                    cofShapeLink,
                    cofMissingSkinLink,
                    cofMissingCarriedPantsLink,
                    cofMissingLockedJacketLink,
                    cofMissingLockedNeckLink,
                )) {
                    assertTrue("Protected link ${protected.name} must remain in COF", protected.id in cofAfterReplace)
                    assertEquals("Protected link ${protected.name} must not be deleted", 0, deletedIds.count { it == protected.id.toString() })
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun syncAddItemsBaseOutfitUpdateHandlesPreserveClearReplaceInvalidAndDeleteFailure(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val oldOutfitId = UUID.randomUUID()
        val newOutfitId = UUID.randomUUID()
        val trashedOutfitId = UUID.randomUUID()

        val oldOutfitFolder = InventoryFolder(oldOutfitId, myOutfitsId, "Old Outfit", 47, 1)
        val newOutfitFolder = InventoryFolder(newOutfitId, myOutfitsId, "New Outfit", 47, 1)
        val trashedOutfitFolder = InventoryFolder(trashedOutfitId, trashId, "Trashed Outfit", 47, 1)
        val shirtItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Casual Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
        )
        val oldFolderLinkId = UUID.randomUUID()
        val oldFolderLink = InventoryItem(
            id = oldFolderLinkId,
            parentId = cofId,
            name = oldOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = oldOutfitId,
        )
        val extraFolderLinkId = UUID.randomUUID()
        val extraFolderLink = InventoryItem(
            id = extraFolderLinkId,
            parentId = cofId,
            name = "Duplicate Folder Link",
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = oldOutfitId,
        )

        val createdRequests = CopyOnWriteArrayList<Pair<Int, String>>()
        val deletedIds = CopyOnWriteArrayList<String>()
        val failDelete = AtomicBoolean(false)
        val failures = CopyOnWriteArrayList<String>()

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun purgeFolder(folderId: String): Boolean = false
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean {
                deletedIds += itemId
                return !failDelete.get()
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String {
                createdRequests += assetType to targetId
                return UUID.randomUUID().toString()
            }
            override suspend fun createLinks(
                folderId: String,
                links: List<app.linkpoint.core.inventory.AisLinkRequest>,
            ): List<String?> = links.map { req ->
                createLink(folderId, req.targetId, req.assetType, req.invType, req.name, req.description)
            }
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val baseFolders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
            myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            oldOutfitId to oldOutfitFolder,
            newOutfitId to newOutfitFolder,
            trashedOutfitId to trashedOutfitFolder,
        )
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = baseFolders,
                items = mapOf(
                    cofId to listOf(oldFolderLink),
                    rootId to listOf(shirtItem),
                ),
                loaded = setOf(rootId, cofId),
            ),
        )
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { error("COF already loaded") },
            repositoryProvider = { repo },
            onSyncFailure = { msg, _ -> failures += msg },
        )

        // 1) Preserve (default) keeps existing AT_LINK_FOLDER intact while adding normal items.
        assertTrue(
            coordinator.syncAddItems(
                itemsToLink = listOf(shirtItem),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Preserve,
            ).succeeded,
        )
        assertTrue("Preserve must not delete AT_LINK_FOLDER", deletedIds.isEmpty())
        assertEquals(
            listOf(oldOutfitId),
            invFlow.value.items[cofId].orEmpty()
                .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                .map { it.assetId },
        )

        // 2) Replace(validFolder) removes existing AT_LINK_FOLDER and creates the new one.
        createdRequests.clear()
        deletedIds.clear()
        assertTrue(
            coordinator.syncAddItems(
                itemsToLink = emptyList(),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(newOutfitFolder),
            ).succeeded,
        )
        assertEquals(listOf(oldFolderLinkId.toString()), deletedIds.toList())
        assertEquals(listOf(ViewerSession.AT_LINK_FOLDER to newOutfitId.toString()), createdRequests.toList())
        assertEquals(
            listOf(newOutfitId),
            invFlow.value.items[cofId].orEmpty()
                .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                .map { it.assetId },
        )

        // 3) Clear with empty itemsToLink removes ALL existing AT_LINK_FOLDER entries and triggers onCofMutated.
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (cofId to listOf(oldFolderLink, extraFolderLink)),
            loaded = setOf(rootId, cofId),
        )
        createdRequests.clear()
        deletedIds.clear()
        var mutatedCount = 0
        assertTrue(
            coordinator.syncAddItems(
                itemsToLink = emptyList(),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Clear,
                onCofMutated = { mutatedCount++ },
            ).succeeded,
        )
        assertEquals(
            setOf(oldFolderLinkId.toString(), extraFolderLinkId.toString()),
            deletedIds.toSet(),
        )
        assertTrue("Clear must not create any new links", createdRequests.isEmpty())
        assertTrue(
            "Clear must remove all AT_LINK_FOLDER entries from local COF",
            invFlow.value.items[cofId].orEmpty().none { it.assetType == ViewerSession.AT_LINK_FOLDER },
        )
        assertEquals("Clear removing AT_LINK_FOLDER must invoke onCofMutated", 1, mutatedCount)

        // 4) Replace(trashedFolder) treats invalid target as Clear (deletes existing, creates none).
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (cofId to listOf(oldFolderLink)),
            loaded = setOf(rootId, cofId),
        )
        createdRequests.clear()
        deletedIds.clear()
        assertTrue(
            coordinator.syncAddItems(
                itemsToLink = emptyList(),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(trashedOutfitFolder),
            ).succeeded,
        )
        assertEquals(listOf(oldFolderLinkId.toString()), deletedIds.toList())
        assertTrue("Replace(trashedFolder) must not create AT_LINK_FOLDER", createdRequests.isEmpty())
        assertTrue(
            invFlow.value.items[cofId].orEmpty().none { it.assetType == ViewerSession.AT_LINK_FOLDER },
        )

        // 5) Server failure deleting AT_LINK_FOLDER under Clear marks COF stale, preserves local COF, and returns false.
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (cofId to listOf(oldFolderLink)),
            loaded = setOf(rootId, cofId),
        )
        failDelete.set(true)
        failures.clear()
        deletedIds.clear()
        assertFalse(
            coordinator.syncAddItems(
                itemsToLink = emptyList(),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Clear,
            ).succeeded,
        )
        assertFalse("COF must be marked stale on AT_LINK_FOLDER delete failure", cofId in invFlow.value.loaded)
        assertEquals(
            "Local COF must retain AT_LINK_FOLDER when server delete fails",
            listOf(oldFolderLinkId),
            invFlow.value.items[cofId].orEmpty().map { it.id },
        )
        assertTrue("Delete failure must report via onSyncFailure", failures.isNotEmpty())
    }

    @Test
    fun syncAddItemsRecoversFromAisHttp404ViaUdpAndStillReportsPermanentUdpFailure() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothesId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val udpCreatedLinkId = UUID.randomUUID()
        val shirt = InventoryItem(shirtId, clothesId, "Blue Shirt", 5, 18, "", UUID.randomUUID())

        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 5),
                    clothesId to InventoryFolder(clothesId, rootId, "Clothing", 5, 1),
                ),
                items = mapOf(
                    cofId to emptyList(),
                    clothesId to listOf(shirt),
                ),
                loaded = setOf(rootId, cofId, clothesId),
            ),
        )

        // 1. AIS POST /category/{cofId} returns HTTP 404 (expired capability), UDP LinkInventoryItem succeeds -> COF sync succeeds with no COF_SYNC_FAILED.
        val ais404Client = app.linkpoint.core.inventory.AisClient(
            transport = app.linkpoint.core.inventory.FakeAisTransport { _, _, _, _ ->
                app.linkpoint.core.inventory.AisHttpResponse(404, "Not Found")
            },
            capabilityUrl = "https://sim.agni.secondlife.io:12043/cap/expired-ais",
        )
        val udpApprovingSender = object : app.linkpoint.core.inventory.UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? = if (folderId == cofId && targetId == shirtId) udpCreatedLinkId.toString() else null
        }
        val recoveringRepo = InventoryRepository(
            aisClient = ais404Client,
            udpDataSource = UdpInventoryDataSource(packetSender = udpApprovingSender),
        )
        val failures = mutableListOf<Pair<String, Throwable?>>()
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {},
            repositoryProvider = { recoveringRepo },
            onSyncFailure = { msg, cause -> failures += msg to cause },
        )

        assertTrue(
            "COF sync should recover via UDP when AIS POST returns HTTP 404",
            coordinator.syncAddItems(listOf(shirt)).succeeded,
        )
        assertTrue("No COF_SYNC_FAILED should be reported on UDP recovery", failures.isEmpty())
        assertEquals(listOf(udpCreatedLinkId), invFlow.value.items[cofId].orEmpty().map { it.id })
        assertTrue("AIS breaker should be opened after confirmed UDP fallback", recoveringRepo.isAisDisabled)

        // 2. When AIS returns HTTP 404 AND UDP also rejects the link, COF_SYNC_FAILED must still be reported.
        val missingItem = InventoryItem(UUID.randomUUID(), clothesId, "Deleted Hat", 5, 18, "", UUID.randomUUID())
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (clothesId to listOf(shirt, missingItem)),
        )
        val udpRejectingSender = object : app.linkpoint.core.inventory.UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String = throw java.io.IOException("Simulator rejected inventory link for $targetId")
        }
        val failingRepo = InventoryRepository(
            aisClient = ais404Client,
            udpDataSource = UdpInventoryDataSource(packetSender = udpRejectingSender),
        )
        val failingCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {},
            repositoryProvider = { failingRepo },
            onSyncFailure = { msg, cause -> failures += msg to cause },
        )

        assertFalse(
            "COF sync must fail when both AIS 404 and UDP rejection occur",
            failingCoordinator.syncAddItems(listOf(missingItem)).succeeded,
        )
        assertEquals(1, failures.size)
        assertEquals("Failed to save Current Outfit Folder link on server", failures[0].first)
        assertTrue(failures[0].second is java.io.IOException)
    }

    @Test
    fun cofMutationOutcomeReportsServerStateChangedOnPartialFailuresAndFalseOnTotalFailure(): Unit = runBlocking {
        // 0) Verify combine helper semantics.
        assertEquals(
            CofMutationOutcome(succeeded = false, serverStateChanged = true),
            CofMutationOutcome.combine(
                CofMutationOutcome(succeeded = true, serverStateChanged = true),
                CofMutationOutcome.NO_OP_FAILURE,
            ),
        )
        assertEquals(
            CofMutationOutcome(succeeded = false, serverStateChanged = true),
            CofMutationOutcome.combine(
                CofMutationOutcome.NO_OP_FAILURE,
                CofMutationOutcome(succeeded = true, serverStateChanged = true),
            ),
        )
        assertEquals(
            CofMutationOutcome.NO_OP_FAILURE,
            CofMutationOutcome.NO_OP_FAILURE.combine(CofMutationOutcome.NO_OP_FAILURE),
        )

        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()

        // 1) Partial batch delete failure (PartialBatchDeleteException) -> succeeded = false, serverStateChanged = true.
        run {
            val link1 = InventoryItem(UUID.randomUUID(), cofId, "Link 1", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
            val link2 = InventoryItem(UUID.randomUUID(), cofId, "Link 2", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
            val partialDeleteAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = itemId == link1.id.toString()
                override suspend fun deleteItemWithVersions(
                    itemId: String,
                ): app.linkpoint.core.inventory.AisMutationResult<Boolean> = if (itemId == link1.id.toString()) {
                    app.linkpoint.core.inventory.AisMutationResult(true, mapOf(cofId.toString() to 2), usedAis = true)
                } else {
                    throw app.linkpoint.core.inventory.AisHttpException(403, "Forbidden")
                }

                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = rootId,
                    items = mapOf(cofId to listOf(link1, link2)),
                    loaded = setOf(cofId),
                ),
            )
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { cofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(partialDeleteAis, UdpInventoryDataSource()) },
            )
            val outcome = coordinator.removeLinksByIds(cofId, listOf(link1.id, link2.id))
            assertFalse("Partial batch delete must report succeeded = false", outcome.succeeded)
            assertTrue("Partial batch delete must report serverStateChanged = true", outcome.serverStateChanged)
        }

        // 2) Partial batch create failure (PartialBatchCreateLinksException) -> succeeded = false, serverStateChanged = true.
        run {
            val item1 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 1", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val item2 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 2", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val item3 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 3", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            var chunkCalls = 0
            val partialCreateClient = app.linkpoint.core.inventory.AisClient(
                transport = app.linkpoint.core.inventory.FakeAisTransport { _, _, _, _ ->
                    chunkCalls++
                    if (chunkCalls == 1) {
                        app.linkpoint.core.inventory.AisHttpResponse(
                            201,
                            """{"_embedded":{"links":[{"item_id":"${UUID.randomUUID()}","target_id":"${item1.id}"},{"item_id":"${UUID.randomUUID()}","target_id":"${item2.id}"}]}}""",
                        )
                    } else {
                        app.linkpoint.core.inventory.AisHttpResponse(403, "Forbidden")
                    }
                },
                capabilityUrl = "https://grid.example/ais",
                maxLinksPerBatch = 2,
            )
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = rootId,
                    items = mapOf(rootId to listOf(item1, item2, item3), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                ),
            )
            val mutatedCount = AtomicInteger(0)
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { cofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(partialCreateClient, UdpInventoryDataSource()) },
            )
            val outcome = coordinator.syncAddItems(
                itemsToLink = listOf(item1, item2, item3),
                onCofMutated = { mutatedCount.incrementAndGet() },
            )
            assertFalse("Partial batch create must report succeeded = false", outcome.succeeded)
            assertTrue("Partial batch create must report serverStateChanged = true", outcome.serverStateChanged)
            assertEquals("onCofMutated must fire on partial batch create", 1, mutatedCount.get())
        }

        // 3) Failed post-create COF refresh after 2xx unconfirmed create -> succeeded = false, serverStateChanged = true.
        run {
            val item1 = InventoryItem(UUID.randomUUID(), rootId, "Shirt Refresh", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val unconfirmed2xxAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = true
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
                override suspend fun createLinksWithVersions(
                    folderId: String,
                    links: List<app.linkpoint.core.inventory.AisLinkRequest>,
                ): app.linkpoint.core.inventory.AisMutationResult<List<String?>> = throw app.linkpoint.core.inventory.AisHttpException(200, "unparseable 2xx body")
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = rootId,
                    items = mapOf(rootId to listOf(item1), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                ),
            )
            val mutatedCount = AtomicInteger(0)
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { cofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                refreshFolder = { throw java.io.IOException("COF refresh failed") },
                repositoryProvider = { InventoryRepository(unconfirmed2xxAis, UdpInventoryDataSource()) },
                canFetchCof = { true },
            )
            val outcome = coordinator.syncAddItems(
                itemsToLink = listOf(item1),
                onCofMutated = { mutatedCount.incrementAndGet() },
            )
            assertFalse("Failed post-create refresh must report succeeded = false", outcome.succeeded)
            assertTrue("2xx unconfirmed create before failed refresh must report serverStateChanged = true", outcome.serverStateChanged)
            assertEquals("onCofMutated must fire on 2xx unconfirmed create before failed refresh", 1, mutatedCount.get())
        }

        // 4) Failed deferred base-outfit cleanup -> succeeded = false, serverStateChanged = true.
        run {
            val oldOutfitId = UUID.randomUUID()
            val newOutfitId = UUID.randomUUID()
            val oldFolderLinkId = UUID.randomUUID()
            val oldFolder = InventoryFolder(oldOutfitId, myOutfitsId, "Old Outfit", 47, 1)
            val newFolder = InventoryFolder(newOutfitId, myOutfitsId, "New Outfit", 47, 1)
            val oldFolderLink = InventoryItem(oldFolderLinkId, cofId, oldFolder.name, ViewerSession.AT_LINK_FOLDER, 8, "", assetId = oldOutfitId)
            val deferredCleanupFailAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = false
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
                override suspend fun createLinksWithVersions(
                    folderId: String,
                    links: List<app.linkpoint.core.inventory.AisLinkRequest>,
                ): app.linkpoint.core.inventory.AisMutationResult<List<String?>> = app.linkpoint.core.inventory.AisMutationResult(
                    value = links.map { UUID.randomUUID().toString() },
                    categoryVersions = mapOf(cofId.toString() to 2),
                    usedAis = true,
                )
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                        cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                        oldOutfitId to oldFolder,
                        newOutfitId to newFolder,
                    ),
                    items = mapOf(cofId to listOf(oldFolderLink)),
                    loaded = setOf(rootId, cofId),
                ),
            )
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { cofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(deferredCleanupFailAis, UdpInventoryDataSource()) },
            )
            val outcome = coordinator.syncAddItems(
                itemsToLink = emptyList(),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(newFolder),
            )
            assertFalse("Failed deferred base-outfit cleanup must report succeeded = false", outcome.succeeded)
            assertTrue("Failed deferred base-outfit cleanup must report serverStateChanged = true", outcome.serverStateChanged)
        }

        // 5) Total failure with zero server mutations -> succeeded = false, serverStateChanged = false.
        run {
            val item1 = InventoryItem(UUID.randomUUID(), rootId, "Shirt Fail", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val link1 = InventoryItem(UUID.randomUUID(), cofId, "Existing Link", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
            val failingAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = false
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
                override suspend fun createLinksWithVersions(
                    folderId: String,
                    links: List<app.linkpoint.core.inventory.AisLinkRequest>,
                ): app.linkpoint.core.inventory.AisMutationResult<List<String?>> = throw app.linkpoint.core.inventory.AisHttpException(500, "create failed")
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = rootId,
                    items = mapOf(rootId to listOf(item1), cofId to listOf(link1)),
                    loaded = setOf(rootId, cofId),
                ),
            )
            val mutatedCount = AtomicInteger(0)
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { cofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(failingAis, UdpInventoryDataSource()) },
            )
            val addOutcome = coordinator.syncAddItems(
                itemsToLink = listOf(item1),
                onCofMutated = { mutatedCount.incrementAndGet() },
            )
            assertFalse("Total create failure must report succeeded = false", addOutcome.succeeded)
            assertFalse("Total create failure must report serverStateChanged = false", addOutcome.serverStateChanged)
            assertEquals("onCofMutated must not fire on total create failure", 0, mutatedCount.get())

            val removeOutcome = coordinator.removeLinksByIds(cofId, listOf(link1.id))
            assertFalse("Total delete failure must report succeeded = false", removeOutcome.succeeded)
            assertFalse("Total delete failure must report serverStateChanged = false", removeOutcome.serverStateChanged)
        }
    }
}
