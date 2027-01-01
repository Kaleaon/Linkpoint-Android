package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class AlphaWearableStackingSaveTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val bodyPartsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000013")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")

    @Test
    fun saveWearableAsCopyWithReplaceFalseStacksAlphaPreservesCofLinksAndHonorsRlvaAddOnly() = runBlocking {
        val sim = FakeSim()
        val existingAlphaItemId = UUID.fromString("aaaa3333-0000-4000-8000-000000000001")
        val existingAlphaAssetId = UUID.fromString("bbbb3333-0000-4000-8000-000000000001")
        val newAlphaItemId = UUID.fromString("aaaa3333-0000-4000-8000-000000000002")

        val existingAlpha = LLWearable.createDefault(WearableType.ALPHA, "Mesh Body Alpha")
            .withTexture(AvatarTextureSlots.UPPER_ALPHA, UUID.fromString("11111111-0000-4000-8000-000000000001"))
        val newBootAlpha = LLWearable.createDefault(WearableType.ALPHA, "Boots Alpha")
            .withTexture(AvatarTextureSlots.LOWER_ALPHA, UUID.fromString("22222222-0000-4000-8000-000000000002"))

        val clothingItems = listOf(
            mapOf(
                "item_id" to existingAlphaItemId,
                "parent_id" to clothingFolderId,
                "name" to "Mesh Body Alpha",
                "type" to 5,
                "inv_type" to 18,
                "flags" to WearableType.ALPHA.code,
                "desc" to "Existing body alpha",
                "asset_id" to existingAlphaAssetId,
                "permissions" to mapOf(
                    "base_mask" to InventoryItem.PERM_ALL.toInt(),
                    "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                ),
            ),
        )
        val cofItems = listOf(
            mapOf(
                "item_id" to UUID.fromString("cccc3333-0000-4000-8000-000000000001"),
                "parent_id" to cofId,
                "name" to "Mesh Body Alpha",
                "type" to 24,
                "inv_type" to 18,
                "flags" to WearableType.ALPHA.code,
                "asset_id" to existingAlphaItemId,
            ),
        )

        val http = buildMockHttp(
            assets = mapOf("clothing_id=$existingAlphaAssetId" to existingAlpha.serializeBytes()),
            folderItems = mapOf(
                clothingFolderId to clothingItems,
                cofId to cofItems,
            ),
        )
        val scope = liveIoTestScope()
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 100L)
        try {
            val login = buildLogin(sim)
            val secureId = UUID.fromString(login.secureSessionId)
            session.connect(login)
            val _ = session.capabilities.awaitStateValue(what = "ViewerAsset cap") { it["ViewerAsset"] }
            session.fetchInventoryFolder(clothingFolderId)
            session.fetchInventoryFolder(cofId)
            sendAgentWearablesUpdate(
                sim,
                listOf(
                    WornWearable(WearableType.ALPHA, existingAlphaItemId, existingAlphaAssetId, "Mesh Body Alpha"),
                ),
            )
            val _ = session.wornWearables.awaitState(what = "existing alpha worn") {
                it[WearableType.ALPHA]?.map { w -> w.itemId } == listOf(existingAlphaItemId)
            }

            // RLVa @addoutfit:alpha=n must still block stacking save.
            session.rlva.enabled = true
            val lockObj = UUID.randomUUID()
            session.rlva.processCommand(lockObj, "RLV Lock", "@addoutfit:alpha=n")
            try {
                val _ = session.saveWearableAsCopy(
                    wearableType = WearableType.ALPHA,
                    wearable = newBootAlpha,
                    newName = "Boots Alpha",
                    replaceExistingLayer = false,
                )
                fail("Expected @addoutfit:alpha=n to block stacked saveWearableAsCopy")
            } catch (_: IllegalStateException) {
                // Expected.
            }

            // RLVa @remoutfit:alpha=n must NOT block stacking save (replaceExistingLayer = false)
            // because no existing alpha layer is removed.
            session.rlva.processCommand(lockObj, "RLV Lock", "@clear")
            session.rlva.processCommand(lockObj, "RLV Lock", "@remoutfit:alpha=n")

            var derivedAssetId: UUID? = null
            val responder = scope.launch {
                val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                val created = parseCreateInventoryItem(createBody)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = created.transactionId,
                        callbackId = created.callbackId,
                        item = InventoryItem(
                            id = newAlphaItemId,
                            parentId = created.folderId,
                            name = created.name,
                            assetType = created.assetType,
                            invType = created.invType,
                            description = created.description,
                            assetId = null,
                            flags = created.wearableType,
                            creatorId = sim.agent,
                            ownerId = sim.agent,
                            baseMask = InventoryItem.PERM_ALL,
                            ownerMask = InventoryItem.PERM_ALL,
                            nextOwnerMask = created.nextOwnerMask,
                        ),
                    ),
                )
                val reqBody = sim.awaitPacket(Msg.AssetUploadRequest)
                val rr = WireReader(reqBody)
                val txId = rr.uuid()
                val assetType = rr.u8()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                derivedAssetId = expectedAsset
                sim.inject(
                    Outgoing(
                        Msg.AssetUploadComplete,
                        WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray(),
                        true,
                    ),
                )
                val updBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                val upd = parseUpdateInventoryItem(updBody)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = upd.headerTransactionId,
                        callbackId = upd.callbackId,
                        item = InventoryItem(
                            id = upd.itemId,
                            parentId = upd.parentId,
                            name = upd.name,
                            assetType = upd.assetType,
                            invType = upd.invType,
                            description = upd.description,
                            assetId = expectedAsset,
                            flags = upd.flags,
                            creatorId = sim.agent,
                            ownerId = sim.agent,
                            baseMask = InventoryItem.PERM_ALL,
                            ownerMask = InventoryItem.PERM_ALL,
                        ),
                    ),
                )
            }

            val saved = session.saveWearableAsCopy(
                wearableType = WearableType.ALPHA,
                wearable = newBootAlpha,
                newName = "Boots Alpha",
                replaceExistingLayer = false,
            )
            responder.join()

            assertEquals(newAlphaItemId, saved.itemId)
            assertEquals(derivedAssetId, saved.assetId)

            val wornAlphas = session.wornWearables.value[WearableType.ALPHA].orEmpty()
            assertEquals(
                "Both prior alpha and new stacked alpha must remain worn in order",
                listOf(existingAlphaItemId, newAlphaItemId),
                wornAlphas.map { it.itemId },
            )
            assertEquals(existingAlphaAssetId, wornAlphas[0].assetId)
            assertEquals(derivedAssetId, wornAlphas[1].assetId)

            val updatedInv = session.inventory.awaitState(what = "COF links preserve prior alpha and add new alpha") { inv ->
                val cofTargets = inv.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                existingAlphaItemId in cofTargets && newAlphaItemId in cofTargets
            }
            val cofByTarget = updatedInv.items[cofId].orEmpty().associateBy { it.assetId }
            assertTrue(existingAlphaItemId in cofByTarget)
            assertTrue(newAlphaItemId in cofByTarget)
            assertEquals("@1300", cofByTarget[existingAlphaItemId]?.description)
            assertEquals("@1301", cofByTarget[newAlphaItemId]?.description)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun saveWearableAsCopyWithReplaceFalseStillReplacesNonStackableBodyPartSlot() = runBlocking {
        val sim = FakeSim()
        val existingSkinItemId = UUID.fromString("aaaa4444-0000-4000-8000-000000000001")
        val existingSkinAssetId = UUID.fromString("bbbb4444-0000-4000-8000-000000000001")
        val copiedSkinItemId = UUID.fromString("aaaa4444-0000-4000-8000-000000000002")

        val existingSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin")
        val newSkin = LLWearable.createDefault(WearableType.SKIN, "New Skin")

        val bodyPartItems = listOf(
            mapOf(
                "item_id" to existingSkinItemId,
                "parent_id" to bodyPartsFolderId,
                "name" to "Base Skin",
                "type" to 13,
                "inv_type" to 18,
                "flags" to WearableType.SKIN.code,
                "desc" to "Original skin",
                "asset_id" to existingSkinAssetId,
                "permissions" to mapOf(
                    "base_mask" to InventoryItem.PERM_ALL.toInt(),
                    "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                ),
            ),
        )
        val http = buildMockHttp(
            assets = mapOf("bodypart_id=$existingSkinAssetId" to existingSkin.serializeBytes()),
            folderItems = mapOf(
                bodyPartsFolderId to bodyPartItems,
                cofId to emptyList(),
            ),
        )
        val scope = liveIoTestScope()
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 100L)
        try {
            val login = buildLogin(sim)
            val secureId = UUID.fromString(login.secureSessionId)
            session.connect(login)
            val _ = session.capabilities.awaitStateValue(what = "ViewerAsset cap") { it["ViewerAsset"] }
            session.fetchInventoryFolder(bodyPartsFolderId)
            session.fetchInventoryFolder(cofId)
            sendAgentWearablesUpdate(
                sim,
                listOf(
                    WornWearable(WearableType.SKIN, existingSkinItemId, existingSkinAssetId, "Base Skin"),
                ),
            )
            val _ = session.wornWearables.awaitState(what = "existing skin worn") {
                it[WearableType.SKIN]?.map { w -> w.itemId } == listOf(existingSkinItemId)
            }

            // Non-stackable slot (SKIN) must still check @remoutfit even when replaceExistingLayer = false.
            session.rlva.enabled = true
            val lockObj = UUID.randomUUID()
            session.rlva.processCommand(lockObj, "RLV Lock", "@remoutfit:skin=n")
            try {
                val _ = session.saveWearableAsCopy(
                    wearableType = WearableType.SKIN,
                    wearable = newSkin,
                    newName = "New Skin",
                    replaceExistingLayer = false,
                )
                fail("Expected @remoutfit:skin=n to block non-stackable SKIN even with replaceExistingLayer=false")
            } catch (_: IllegalStateException) {
                // Expected.
            }

            session.rlva.processCommand(lockObj, "RLV Lock", "@clear")
            val responder = scope.launch {
                val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                val created = parseCreateInventoryItem(createBody)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = created.transactionId,
                        callbackId = created.callbackId,
                        item = InventoryItem(
                            id = copiedSkinItemId,
                            parentId = created.folderId,
                            name = created.name,
                            assetType = created.assetType,
                            invType = created.invType,
                            description = created.description,
                            assetId = null,
                            flags = created.wearableType,
                            creatorId = sim.agent,
                            ownerId = sim.agent,
                            baseMask = InventoryItem.PERM_ALL,
                            ownerMask = InventoryItem.PERM_ALL,
                            nextOwnerMask = created.nextOwnerMask,
                        ),
                    ),
                )
                val reqBody = sim.awaitPacket(Msg.AssetUploadRequest)
                val rr = WireReader(reqBody)
                val txId = rr.uuid()
                val assetType = rr.u8()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                sim.inject(
                    Outgoing(
                        Msg.AssetUploadComplete,
                        WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray(),
                        true,
                    ),
                )
                val updBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                val upd = parseUpdateInventoryItem(updBody)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = upd.headerTransactionId,
                        callbackId = upd.callbackId,
                        item = InventoryItem(
                            id = upd.itemId,
                            parentId = upd.parentId,
                            name = upd.name,
                            assetType = upd.assetType,
                            invType = upd.invType,
                            description = upd.description,
                            assetId = expectedAsset,
                            flags = upd.flags,
                            creatorId = sim.agent,
                            ownerId = sim.agent,
                            baseMask = InventoryItem.PERM_ALL,
                            ownerMask = InventoryItem.PERM_ALL,
                        ),
                    ),
                )
            }

            val saved = session.saveWearableAsCopy(
                wearableType = WearableType.SKIN,
                wearable = newSkin,
                newName = "New Skin",
                replaceExistingLayer = false,
            )
            responder.join()

            assertEquals(copiedSkinItemId, saved.itemId)
            assertEquals(
                listOf(copiedSkinItemId),
                session.wornWearables.value[WearableType.SKIN]?.map { it.itemId },
            )
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun saveWearableAsCopyAt60WearablesRejectsStackedAndEmptySlotSavesBeforeUploadAndAllowsOccupiedSlotReplacement() = runBlocking {
        val sim = FakeSim()
        val wornList = List(WearableType.MAX_WORN_WEARABLES) { idx ->
            val type = if (idx == 0) WearableType.ALPHA else WearableType.TATTOO
            WornWearable(
                wearableType = type,
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "${type.label} $idx",
            )
        }
        val occupiedAlpha = wornList.first()
        val replacementAlphaItemId = UUID.fromString("aaaa5555-0000-4000-8000-000000000099")
        val http = buildMockHttp(
            assets = emptyMap(),
            folderItems = mapOf(
                clothingFolderId to emptyList(),
                cofId to wornList.map { w ->
                    mapOf(
                        "item_id" to UUID.randomUUID(),
                        "parent_id" to cofId,
                        "name" to w.name,
                        "type" to 24,
                        "inv_type" to 18,
                        "flags" to w.wearableType.code,
                        "asset_id" to w.itemId,
                    )
                },
            ),
        )
        val scope = liveIoTestScope()
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 100L)
        try {
            val login = buildLogin(sim)
            val secureId = UUID.fromString(login.secureSessionId)
            session.connect(login)
            val _ = session.capabilities.awaitStateValue(what = "ViewerAsset cap") { it["ViewerAsset"] }
            session.fetchInventoryFolder(clothingFolderId)
            session.fetchInventoryFolder(cofId)
            sendAgentWearablesUpdate(sim, wornList)
            val _ = session.wornWearables.awaitState(what = "60 wearables worn") { worn ->
                worn.values.sumOf { it.size } == WearableType.MAX_WORN_WEARABLES
            }

            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { val _ = notices.add(it) }
            }
            try {
                val packetsBeforeStacked = sim.packets.size
                val cofBeforeStacked = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()

                // 1. Stacked copy save (replaceExistingLayer = false) at 60 wearables must fail before UDP upload.
                try {
                    val _ = session.saveWearableAsCopy(
                        wearableType = WearableType.ALPHA,
                        wearable = LLWearable.createDefault(WearableType.ALPHA, "Overflow Alpha"),
                        newName = "Overflow Alpha",
                        replaceExistingLayer = false,
                    )
                    fail("Expected saveWearableAsCopy(replaceExistingLayer = false) at 60 wearables to fail")
                } catch (_: IllegalStateException) {
                    // Expected.
                }
                val uploadPacketsAfterStacked = sim.packets.drop(packetsBeforeStacked).filter {
                    it.first == Msg.CreateInventoryItem || it.first == Msg.AssetUploadRequest || it.first == Msg.UpdateInventoryItem
                }
                assertTrue("Stacked copy save at 60 must send zero UDP upload packets", uploadPacketsAfterStacked.isEmpty())
                assertEquals(WearableType.MAX_WORN_WEARABLES, session.wornWearables.value.values.sumOf { it.size })
                assertEquals(cofBeforeStacked, session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet())
                assertTrue(
                    "Stacked copy save at 60 must emit MaxWornWearablesExceeded",
                    notices.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES) },
                )

                // 2. Copy save into an empty slot (JACKET) at 60 wearables must fail before UDP upload.
                notices.clear()
                val packetsBeforeEmptySlot = sim.packets.size
                try {
                    val _ = session.saveWearableAsCopy(
                        wearableType = WearableType.JACKET,
                        wearable = LLWearable.createDefault(WearableType.JACKET, "Overflow Jacket"),
                        newName = "Overflow Jacket",
                        replaceExistingLayer = true,
                    )
                    fail("Expected saveWearableAsCopy into empty slot at 60 wearables to fail")
                } catch (_: IllegalStateException) {
                    // Expected.
                }
                val uploadPacketsAfterEmptySlot = sim.packets.drop(packetsBeforeEmptySlot).filter {
                    it.first == Msg.CreateInventoryItem || it.first == Msg.AssetUploadRequest || it.first == Msg.UpdateInventoryItem
                }
                assertTrue("Empty-slot copy save at 60 must send zero UDP upload packets", uploadPacketsAfterEmptySlot.isEmpty())
                assertTrue(
                    "Empty-slot copy save at 60 must emit MaxWornWearablesExceeded",
                    notices.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES) },
                )

                // 3. Replacement copy save (replaceExistingLayer = true) on occupied ALPHA slot at 60 wearables must succeed.
                val responder = scope.launch {
                    val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                    val created = parseCreateInventoryItem(createBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = replacementAlphaItemId,
                                parentId = created.folderId,
                                name = created.name,
                                assetType = created.assetType,
                                invType = created.invType,
                                description = created.description,
                                assetId = null,
                                flags = created.wearableType,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                                nextOwnerMask = created.nextOwnerMask,
                            ),
                        ),
                    )
                    val reqBody = sim.awaitPacket(Msg.AssetUploadRequest)
                    val rr = WireReader(reqBody)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    sim.inject(
                        Outgoing(
                            Msg.AssetUploadComplete,
                            WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray(),
                            true,
                        ),
                    )
                    val updBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    val upd = parseUpdateInventoryItem(updBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = upd.headerTransactionId,
                            callbackId = upd.callbackId,
                            item = InventoryItem(
                                id = upd.itemId,
                                parentId = upd.parentId,
                                name = upd.name,
                                assetType = upd.assetType,
                                invType = upd.invType,
                                description = upd.description,
                                assetId = expectedAsset,
                                flags = upd.flags,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                            ),
                        ),
                    )
                }

                val saved = session.saveWearableAsCopy(
                    wearableType = WearableType.ALPHA,
                    wearable = LLWearable.createDefault(WearableType.ALPHA, "Replaced Alpha"),
                    newName = "Replaced Alpha",
                    itemId = occupiedAlpha.itemId,
                    replaceExistingLayer = true,
                )
                responder.join()

                assertEquals(replacementAlphaItemId, saved.itemId)
                assertEquals(WearableType.MAX_WORN_WEARABLES, session.wornWearables.value.values.sumOf { it.size })
                assertEquals(listOf(replacementAlphaItemId), session.wornWearables.value[WearableType.ALPHA]?.map { it.itemId })
            } finally {
                noticeJob.cancel()
            }
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun saveWearableAsCopySkipsWearingAndCofLinkingWhenConcurrentWearFills60thSlotDuringUpload() = runBlocking {
        val sim = FakeSim()
        val initial59 = List(WearableType.MAX_WORN_WEARABLES - 1) { idx ->
            WornWearable(
                wearableType = WearableType.TATTOO,
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Tattoo $idx",
            )
        }
        val concurrent60th = WornWearable(
            wearableType = WearableType.TATTOO,
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Concurrent 60th Tattoo",
        )
        val uploadedAlphaItemId = UUID.fromString("aaaa6666-0000-4000-8000-000000000061")
        val http = buildMockHttp(
            assets = emptyMap(),
            folderItems = mapOf(
                clothingFolderId to emptyList(),
                cofId to emptyList(),
            ),
        )
        val scope = liveIoTestScope()
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 100L)
        try {
            val login = buildLogin(sim)
            val secureId = UUID.fromString(login.secureSessionId)
            session.connect(login)
            val _ = session.capabilities.awaitStateValue(what = "ViewerAsset cap") { it["ViewerAsset"] }
            session.fetchInventoryFolder(clothingFolderId)
            session.fetchInventoryFolder(cofId)
            sendAgentWearablesUpdate(sim, initial59, serial = 1L)
            val _ = session.wornWearables.awaitState(what = "59 wearables worn") { worn ->
                worn.values.sumOf { it.size } == WearableType.MAX_WORN_WEARABLES - 1
            }

            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { val _ = notices.add(it) }
            }
            try {
                val responder = scope.launch {
                    val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                    val created = parseCreateInventoryItem(createBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = uploadedAlphaItemId,
                                parentId = created.folderId,
                                name = created.name,
                                assetType = created.assetType,
                                invType = created.invType,
                                description = created.description,
                                assetId = null,
                                flags = created.wearableType,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                                nextOwnerMask = created.nextOwnerMask,
                            ),
                        ),
                    )
                    val reqBody = sim.awaitPacket(Msg.AssetUploadRequest)
                    val rr = WireReader(reqBody)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)

                    // Simulate concurrent wear filling the 60th wearable slot while UDP upload is in flight.
                    sendAgentWearablesUpdate(sim, initial59 + concurrent60th, serial = 2L)
                    val _ = session.wornWearables.awaitState(what = "concurrent 60th wearable applied") { worn ->
                        worn.values.sumOf { it.size } == WearableType.MAX_WORN_WEARABLES
                    }

                    sim.inject(
                        Outgoing(
                            Msg.AssetUploadComplete,
                            WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray(),
                            true,
                        ),
                    )
                    val updBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    val upd = parseUpdateInventoryItem(updBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = upd.headerTransactionId,
                            callbackId = upd.callbackId,
                            item = InventoryItem(
                                id = upd.itemId,
                                parentId = upd.parentId,
                                name = upd.name,
                                assetType = upd.assetType,
                                invType = upd.invType,
                                description = upd.description,
                                assetId = expectedAsset,
                                flags = upd.flags,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                            ),
                        ),
                    )
                }

                val saved = session.saveWearableAsCopy(
                    wearableType = WearableType.ALPHA,
                    wearable = LLWearable.createDefault(WearableType.ALPHA, "Concurrent Overflow Alpha"),
                    newName = "Concurrent Overflow Alpha",
                    replaceExistingLayer = false,
                )
                responder.join()

                assertEquals(uploadedAlphaItemId, saved.itemId)
                assertTrue(
                    "Uploaded copy item must be preserved in inventory",
                    session.inventory.value.findItem(uploadedAlphaItemId) != null,
                )
                assertEquals(
                    "Worn wearables must stay at 60 without adding the 61st layer",
                    WearableType.MAX_WORN_WEARABLES,
                    session.wornWearables.value.values.sumOf { it.size },
                )
                assertTrue(
                    "Overflow alpha layer must not be worn",
                    session.wornWearables.value[WearableType.ALPHA].orEmpty().none { it.itemId == uploadedAlphaItemId },
                )
                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Overflow alpha layer must not be linked in COF", uploadedAlphaItemId in cofTargets)
                assertTrue(
                    "Concurrent overflow must emit MaxWornWearablesExceeded notice",
                    notices.any { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES) },
                )
                val syncState = session.appearanceSyncState.value as? AppearanceSyncState.Failed
                assertTrue("Sync state should record persisted copy failure", syncState != null && syncState.persisted)
            } finally {
                noticeJob.cancel()
            }
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    private fun skeleton() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(bodyPartsFolderId, rootId, "Body Parts", 13, 1),
        InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
    )

    private fun buildLogin(sim: FakeSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Alpha",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeleton(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildMockHttp(
        assets: Map<String, ByteArray>,
        folderItems: Map<UUID, List<Map<String, Any>>>,
    ): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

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
                        "FetchInventoryDescendents2" to "https://sim.test/inv",
                        "ViewerAsset" to "https://sim.test/asset",
                    ),
                ).toByteArray(),
            )

            url.startsWith("https://sim.test/asset?") -> {
                val query = url.substringAfter("?")
                val bytes = assets[query]
                if (bytes != null) HttpResponse(200, bytes) else HttpResponse(404, ByteArray(0))
            }

            url == "https://sim.test/inv" -> {
                val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                val items = folderItems[folderId].orEmpty()
                HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to folderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to items,
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun sendAgentWearablesUpdate(sim: FakeSim, wearables: List<WornWearable>, serial: Long = 1L) {
        val w = WireWriter().uuid(sim.agent).uuid(UUID.randomUUID()).u32(serial).u8(wearables.size)
        for (entry in wearables) {
            w.uuid(entry.itemId).uuid(entry.assetId).u8(entry.wearableType.code and 0xFF)
        }
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
    }
}
