package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaWornOutfitPipelineTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `RlvaEngine routes worn-outfit commands preserves folder routing and enforces opt-in and channel validation`() {
        val objectId = UUID.randomUUID()

        // Strictly opt-in when disabled: zero effects and zero restrictions.
        val disabled = RlvaEngine(enabled = false)
        assertTrue(
            disabled.processCommand(
                objectId,
                "Collar",
                "@detach=force,detach:chest=force,remattach:neck=force,remoutfit:shirt=force,detachme=force,getattach=1234,getoutfit=1235",
            ).isEmpty(),
        )
        assertEquals(0, disabled.activeCount)

        val rlva = RlvaEngine(enabled = true)

        // Bare @detach=force and point-targeted @detach:<point>=force route to ForceDetachAttachments;
        // non-point paths route to DetachSharedFolder, and @detachall always routes to DetachSharedFolder(recursive=true).
        val detachEffects = rlva.processCommand(
            objectId,
            "Collar",
            "@detach=force,detach:Chest=force,detach:Right Hand=force,detach:r forearm=force,detach:Top Right=force,detach:Outfits/Formal=force,detachall:Outfits=force,detachall=force",
        )
        assertEquals(
            listOf(
                RlvaEffect.ForceDetachAttachments(pointName = ""),
                RlvaEffect.ForceDetachAttachments(pointName = "chest"),
                RlvaEffect.ForceDetachAttachments(pointName = "right hand"),
                RlvaEffect.ForceDetachAttachments(pointName = "right forearm"),
                RlvaEffect.ForceDetachAttachments(pointName = "hud top right"),
                RlvaEffect.DetachSharedFolder(subPath = "Outfits/Formal", recursive = false),
                RlvaEffect.DetachSharedFolder(subPath = "Outfits", recursive = true),
                RlvaEffect.DetachSharedFolder(subPath = "", recursive = true),
            ),
            detachEffects,
        )

        // @remattach, @remoutfit, @detachme, @getattach, @getoutfit parsing.
        val outfitEffects = rlva.processCommand(
            objectId,
            "HUD",
            "@remattach=force,remattach:Neck=force,remattach:UnknownPoint=force,remoutfit=force,remoutfit:Shirt=force,remoutfit:InvalidLayer=force,detachme=force,detachme=n,getattach=1234,getattach:Right Hand=1235,getoutfit=1236,getoutfit:Tattoo=1237",
        )
        assertEquals(
            listOf(
                RlvaEffect.ForceDetachAttachments(pointName = ""),
                RlvaEffect.ForceDetachAttachments(pointName = "neck"),
                RlvaEffect.ForceRemoveOutfit(layerName = ""),
                RlvaEffect.ForceRemoveOutfit(layerName = "shirt"),
                RlvaEffect.ForceDetachSelf(objectId = objectId),
                RlvaEffect.QueryAttachments(channel = 1234, pointName = ""),
                RlvaEffect.QueryAttachments(channel = 1235, pointName = "right hand"),
                RlvaEffect.QueryOutfit(channel = 1236, layerName = ""),
                RlvaEffect.QueryOutfit(channel = 1237, layerName = "tattoo"),
            ),
            outfitEffects,
        )

        // Positive-channel validation: channel 0, negative, or non-integer must be ignored.
        assertTrue(
            rlva.processCommand(
                objectId,
                "HUD",
                "@getattach=0,getattach=-5,getattach=abc,getoutfit=0,getoutfit=-1,getoutfit=force",
            ).isEmpty(),
        )

        // Non-force params on detach, detachall, remattach, and remoutfit still register restrictions.
        assertTrue(
            rlva.processCommand(
                objectId,
                "Collar",
                "@detach=n,remattach:chest=n,remoutfit:shirt=n",
            ).isEmpty(),
        )
        assertTrue(rlva.isObjectDetachLocked(objectId))
        assertFalse(rlva.canDetachPoint("chest"))
        assertFalse(rlva.canRemoveOutfit("shirt"))
        assertTrue(rlva.canRemoveOutfit("pants"))
    }

    @Test
    fun `formatGetAttachReply and formatGetOutfitReply emit canonical RLVa bitmasks`() {
        val attachMask = RlvaEngine.formatGetAttachReply(setOf(1, 6, 35, 39, 55))
        assertEquals(56, attachMask.length)
        assertEquals('0', attachMask[0])
        assertEquals('1', attachMask[1]) // Chest
        assertEquals('0', attachMask[2]) // Skull
        assertEquals('1', attachMask[6]) // Right Hand
        assertEquals('1', attachMask[35]) // HUD Center
        assertEquals('1', attachMask[39]) // Neck
        assertEquals('1', attachMask[55]) // Right Hind Foot
        assertEquals("1", RlvaEngine.formatGetAttachReply(setOf(1, 35), "chest"))
        assertEquals("1", RlvaEngine.formatGetAttachReply(setOf(1, 35), "center"))
        assertEquals("1", RlvaEngine.formatGetAttachReply(setOf(1, 35), "hud center"))
        assertEquals("0", RlvaEngine.formatGetAttachReply(setOf(1, 35), "neck"))
        assertEquals("0", RlvaEngine.formatGetAttachReply(setOf(1, 35), "not_a_point"))

        val wornTypes = setOf(
            WearableType.SHIRT,
            WearableType.SKIN,
            WearableType.EYES,
            WearableType.HAIR,
            WearableType.SHAPE,
            WearableType.TATTOO,
            WearableType.UNIVERSAL,
        )
        val outfitMask = RlvaEngine.formatGetOutfitReply(wornTypes)
        assertEquals(RlvaEngine.RLVA_OUTFIT_ORDER.size, outfitMask.length)
        // Order: gloves(0) jacket(1) pants(2) shirt(3) shoes(4) skirt(5) socks(6) underpants(7) undershirt(8)
        //        skin(9) eyes(10) hair(11) shape(12) alpha(13) tattoo(14) physics(15) universal(16)
        assertEquals("00010000011110101", outfitMask)
        assertEquals("1", RlvaEngine.formatGetOutfitReply(wornTypes, "shirt"))
        assertEquals("1", RlvaEngine.formatGetOutfitReply(wornTypes, "universal"))
        assertEquals("0", RlvaEngine.formatGetOutfitReply(wornTypes, "pants"))
        assertEquals("0", RlvaEngine.formatGetOutfitReply(wornTypes, "nonexistent"))
    }

    @Test
    fun `force detach bare and point-targeted respect locks skip HUDs on bare detach and require no RLV folder`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val chestItemId = UUID(30, 1)
        val handItemId = UUID(30, 2)
        val neckCollarItemId = UUID(30, 3)
        val spineLockedPtItemId = UUID(30, 4)
        val hudItemId = UUID(30, 5)

        val chestFullId = UUID(40, 1)
        val handFullId = UUID(40, 2)
        val neckCollarFullId = UUID(40, 3)
        val spineFullId = UUID(40, 4)
        val hudFullId = UUID(40, 5)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(chestItemId, MockGrid.INV_ROOT, "Chest Badge", assetType = 6, invType = 6, assetId = UUID(50, 1)),
                MockGrid.MockInventoryItemSpec(handItemId, MockGrid.INV_ROOT, "Sword", assetType = 6, invType = 6, assetId = UUID(50, 2)),
                MockGrid.MockInventoryItemSpec(neckCollarItemId, MockGrid.INV_ROOT, "Collar", assetType = 6, invType = 6, assetId = UUID(50, 3)),
                MockGrid.MockInventoryItemSpec(spineLockedPtItemId, MockGrid.INV_ROOT, "Backpack", assetType = 6, invType = 6, assetId = UUID(50, 4)),
                MockGrid.MockInventoryItemSpec(hudItemId, MockGrid.INV_ROOT, "HUD", assetType = 6, invType = 6, assetId = UUID(50, 5)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(60, 1), cofId, "Chest Badge", assetType = 24, invType = 6, assetId = chestItemId),
                MockGrid.MockInventoryItemSpec(UUID(60, 2), cofId, "Sword", assetType = 24, invType = 6, assetId = handItemId),
                MockGrid.MockInventoryItemSpec(UUID(60, 3), cofId, "Collar", assetType = 24, invType = 6, assetId = neckCollarItemId),
                MockGrid.MockInventoryItemSpec(UUID(60, 4), cofId, "Backpack", assetType = 24, invType = 6, assetId = spineLockedPtItemId),
                MockGrid.MockInventoryItemSpec(UUID(60, 5), cofId, "HUD", assetType = 24, invType = 6, assetId = hudItemId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val errorNotices = ArrayList<ViewerNotice.Error>()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detach-test"),
                )
                val session = createTestViewerSession(http, scope)
                val noticeJob = scope.launch {
                    session.notices.collect { notice ->
                        if (notice is ViewerNotice.Error) errorNotices += notice
                    }
                }
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = session.agentId,
                    textureEntryBytes = ByteArray(0),
                    visualParams = VisualParams.defaultParams(),
                    appearanceVersion = 1,
                    cofVersion = 1,
                    authoritative = true,
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial AgentSetAppearance after populated self appearance") { g ->
                    g.packetsReceived.count { it == Msg.AgentSetAppearance }.takeIf { it >= 1 }
                }

                val selfLocalId = 100L
                val chestLocalId = 201L
                val handLocalId = 202L
                val neckLocalId = 203L
                val spineLocalId = 204L
                val hudLocalId = 205L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = session.agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(SimObject(localId = chestLocalId, fullId = chestFullId, parentId = selfLocalId, attachmentPoint = 1, attachItemId = chestItemId))
                session.scene.putForTest(SimObject(localId = handLocalId, fullId = handFullId, parentId = selfLocalId, attachmentPoint = 6, attachItemId = handItemId))
                session.scene.putForTest(SimObject(localId = neckLocalId, fullId = neckCollarFullId, parentId = selfLocalId, attachmentPoint = 39, attachItemId = neckCollarItemId))
                session.scene.putForTest(SimObject(localId = spineLocalId, fullId = spineFullId, parentId = selfLocalId, attachmentPoint = 9, attachItemId = spineLockedPtItemId))
                session.scene.putForTest(SimObject(localId = hudLocalId, fullId = hudFullId, parentId = selfLocalId, attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT, attachItemId = hudItemId))

                suspend fun awaitReply(channel: Int, minCount: Int = 1): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    val matches = g.chatMessagesWithChannel.filter { it.first == channel }
                    if (matches.size >= minCount) matches.last().second else null
                }

                // Verify initial @getattach full bitmask and single-point queries.
                grid.sendOwnerSay(neckCollarFullId, "Collar", "@getattach=1001,getattach:chest=1002,getattach:right hand=1003,getattach:top right=1004,getattach:skull=1005")
                val initialMask = awaitReply(1001)
                assertEquals(56, initialMask.length)
                assertEquals('1', initialMask[1])
                assertEquals('1', initialMask[6])
                assertEquals('1', initialMask[9])
                assertEquals('1', initialMask[32])
                assertEquals('1', initialMask[39])
                assertEquals('0', initialMask[2])
                assertEquals("1", awaitReply(1002))
                assertEquals("1", awaitReply(1003))
                assertEquals("1", awaitReply(1004))
                assertEquals("0", awaitReply(1005))

                // Lock collar itself (@detach=n) and lock spine point (@remattach:spine=n).
                grid.sendOwnerSay(neckCollarFullId, "Collar", "@detach=n,remattach:spine=n")
                delay(50)

                // Point-targeted @detach:chest=force repeated in compound command + @getattach:chest=1010 (no #RLV folder exists).
                // Must send only ONE ObjectDetach and zero duplicate DetachAttachmentIntoInv packets before KillObject arrives.
                val objectDetachBefore = grid.packetsReceived.count { it == Msg.ObjectDetach }
                val detachIntoInvBefore = grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv }
                val detachedCountBefore = grid.detachedObjectsReceived.size
                val appearanceBefore = grid.packetsReceived.count { it == Msg.AgentSetAppearance }
                grid.sendOwnerSay(neckCollarFullId, "Collar", "@detach:chest=force,detach:chest=force,getattach:chest=1010")
                assertEquals("0", awaitReply(1010))
                assertEquals(objectDetachBefore + 1, grid.packetsReceived.count { it == Msg.ObjectDetach })
                assertEquals(detachIntoInvBefore, grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv })
                assertEquals(listOf(chestLocalId), grid.detachedObjectsReceived.drop(detachedCountBefore))
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "single AgentSetAppearance after @detach:chest=force") { g ->
                    g.packetsReceived.count { it == Msg.AgentSetAppearance }.takeIf { it >= appearanceBefore + 1 }
                }
                assertEquals(appearanceBefore + 1, grid.packetsReceived.count { it == Msg.AgentSetAppearance })
                val cofTargetsAfterChest = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Chest attachment COF link must be removed", chestItemId in cofTargetsAfterChest)

                // Bare @remattach=force detaches remaining unlocked body attachment (right hand),
                // skips locked collar (@detach=n), locked spine (@remattach:spine=n), and HUD (top right),
                // and emits zero ViewerNotice.Error toasts.
                val objectDetachBeforeBare = grid.packetsReceived.count { it == Msg.ObjectDetach }
                val detachedCountBeforeBare = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(neckCollarFullId, "Collar", "@remattach=force,getattach:right hand=1011,getattach:neck=1012,getattach:spine=1013,getattach:hud top right=1014")
                assertEquals("0", awaitReply(1011))
                assertEquals("1", awaitReply(1012))
                assertEquals("1", awaitReply(1013))
                assertEquals("1", awaitReply(1014))
                assertEquals(objectDetachBeforeBare + 1, grid.packetsReceived.count { it == Msg.ObjectDetach })
                assertEquals(listOf(handLocalId), grid.detachedObjectsReceived.drop(detachedCountBeforeBare))
                assertTrue("Scripted force detach skipping locked items must not emit ViewerNotice.Error", errorNotices.isEmpty())

                // @detachme=force repeated in compound command detaches the self-locked collar once
                // and clears all its restrictions (including @remattach:spine=n).
                val objectDetachBeforeSelf = grid.packetsReceived.count { it == Msg.ObjectDetach }
                val detachIntoInvBeforeSelf = grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv }
                val detachedCountBeforeSelf = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(neckCollarFullId, "Collar", "@detachme=force,detachme=force,getattach:neck=1015")
                assertEquals("0", awaitReply(1015))
                assertEquals(objectDetachBeforeSelf + 1, grid.packetsReceived.count { it == Msg.ObjectDetach })
                assertEquals(detachIntoInvBeforeSelf, grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv })
                assertEquals(listOf(neckLocalId), grid.detachedObjectsReceived.drop(detachedCountBeforeSelf))
                assertFalse("Collar self-lock must be cleared after @detachme=force", session.rlva.isObjectDetachLocked(neckCollarFullId))
                assertTrue("Collar @remattach:spine=n must be cleared after @detachme=force", session.rlva.canDetachPoint("spine"))

                // Now that spine is unlocked, @remattach:spine=force detaches it.
                val detachedCountBeforeSpine = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(hudFullId, "HUD", "@remattach:spine=force,getattach:spine=1016")
                assertEquals("0", awaitReply(1016))
                assertEquals(listOf(spineLocalId), grid.detachedObjectsReceived.drop(detachedCountBeforeSpine))

                // Explicitly targeting a HUD point detaches the HUD.
                val detachedCountBeforeHud = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(hudFullId, "HUD", "@detach:hud top right=force,getattach:hud top right=1017")
                assertEquals("0", awaitReply(1017))
                assertEquals(listOf(hudLocalId), grid.detachedObjectsReceived.drop(detachedCountBeforeHud))

                noticeJob.cancel()
                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `remoutfit force and getoutfit strip unlocked layers keep body parts and locked layers and batch sync`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val shapeId = UUID(70, 1)
        val skinId = UUID(70, 2)
        val hairId = UUID(70, 3)
        val eyesId = UUID(70, 4)
        val shirtId = UUID(70, 5)
        val pantsId = UUID(70, 6)
        val tattooId = UUID(70, 7)
        val universalId = UUID(70, 8)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraWearableAssets[UUID(90, 1)] = app.linkpoint.core.scene.LLWearable
                .createDefault(WearableType.SHAPE, "Shape")
                .serializeBytes()
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(80, 1), cofId, "Shape", assetType = 24, invType = 18, assetId = shapeId),
                MockGrid.MockInventoryItemSpec(UUID(80, 2), cofId, "Skin", assetType = 24, invType = 18, assetId = skinId),
                MockGrid.MockInventoryItemSpec(UUID(80, 3), cofId, "Hair", assetType = 24, invType = 18, assetId = hairId),
                MockGrid.MockInventoryItemSpec(UUID(80, 4), cofId, "Eyes", assetType = 24, invType = 18, assetId = eyesId),
                MockGrid.MockInventoryItemSpec(UUID(80, 5), cofId, "Shirt", assetType = 24, invType = 18, assetId = shirtId),
                MockGrid.MockInventoryItemSpec(UUID(80, 6), cofId, "Pants", assetType = 24, invType = 18, assetId = pantsId),
                MockGrid.MockInventoryItemSpec(UUID(80, 7), cofId, "Tattoo", assetType = 24, invType = 18, assetId = tattooId),
                MockGrid.MockInventoryItemSpec(UUID(80, 8), cofId, "Universal", assetType = 24, invType = 18, assetId = universalId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val errorNotices = ArrayList<ViewerNotice.Error>()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-outfit-test"),
                )
                val session = createTestViewerSession(http, scope)
                val noticeJob = scope.launch {
                    session.notices.collect { notice ->
                        if (notice is ViewerNotice.Error) errorNotices += notice
                    }
                }
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                val hudId = UUID.randomUUID()
                suspend fun awaitReply(channel: Int, minCount: Int = 1): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    val matches = g.chatMessagesWithChannel.filter { it.first == channel }
                    if (matches.size >= minCount) matches.last().second else null
                }

                // 0. Issue @getoutfit before AgentWearablesUpdate arrives; it must wait for sync
                // rather than replying with an all-zero bitmask.
                val wearablesDeliveryJob = scope.launch {
                    delay(50)
                    grid.sendAgentWearablesUpdate(
                        listOf(
                            WornWearable(WearableType.SHAPE, shapeId, UUID(90, 1), "Shape"),
                            WornWearable(WearableType.SKIN, skinId, UUID(90, 2), "Skin"),
                            WornWearable(WearableType.HAIR, hairId, UUID(90, 3), "Hair"),
                            WornWearable(WearableType.EYES, eyesId, UUID(90, 4), "Eyes"),
                            WornWearable(WearableType.SHIRT, shirtId, UUID(90, 5), "Shirt"),
                            WornWearable(WearableType.PANTS, pantsId, UUID(90, 6), "Pants"),
                            WornWearable(WearableType.TATTOO, tattooId, UUID(90, 7), "Tattoo"),
                            WornWearable(WearableType.UNIVERSAL, universalId, UUID(90, 8), "Universal"),
                        ),
                    )
                }
                grid.sendOwnerSay(hudId, "Dressing HUD", "@getoutfit=2221")
                // pants(2), shirt(3), skin(9), eyes(10), hair(11), shape(12), tattoo(14), universal(16)
                assertEquals("00110000011110101", awaitReply(2221))
                wearablesDeliveryJob.join()
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial 8 wearables synced") {
                    session.wornWearables.value.takeIf { it.size == 8 }
                }

                // 1. Compound command @remoutfit:shirt=force,@getoutfit:shirt=2222 executes in FIFO order.
                val wearingBeforeShirt = grid.packetsReceived.count { it == Msg.AgentIsNowWearing }
                val bakeBeforeShirt = grid.packetsReceived.count { it == Msg.AgentCachedTexture }
                grid.sendOwnerSay(hudId, "Dressing HUD", "@remoutfit:shirt=force,getoutfit:shirt=2222")
                assertEquals("0", awaitReply(2222))
                assertFalse(WearableType.SHIRT in session.wornWearables.value)
                assertTrue(WearableType.PANTS in session.wornWearables.value)
                assertEquals(wearingBeforeShirt + 1, grid.packetsReceived.count { it == Msg.AgentIsNowWearing })
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "single appearance bake after @remoutfit:shirt=force") { g ->
                    g.packetsReceived.count { it == Msg.AgentCachedTexture }.takeIf { it >= bakeBeforeShirt + 1 }
                }
                assertEquals(bakeBeforeShirt + 1, grid.packetsReceived.count { it == Msg.AgentCachedTexture })
                val cofTargetsAfterShirt = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Shirt COF link must be removed", shirtId in cofTargetsAfterShirt)

                // 2. Lock pants via @remoutfit:pants=n, then run bare @remoutfit=force + @getoutfit=2223.
                // Tattoo & Universal must be removed in ONE batched sync; SHAPE, SKIN, HAIR, EYES, and locked PANTS stay intact.
                val wearingBeforeBare = grid.packetsReceived.count { it == Msg.AgentIsNowWearing }
                val bakeBeforeBare = grid.packetsReceived.count { it == Msg.AgentCachedTexture }
                grid.sendOwnerSay(hudId, "Dressing HUD", "@remoutfit:pants=n,remoutfit=force,getoutfit=2223")
                val maskAfterBare = awaitReply(2223)
                // Only pants(2), skin(9), eyes(10), hair(11), shape(12) remain worn.
                assertEquals("00100000011110000", maskAfterBare)
                assertEquals(
                    setOf(WearableType.SHAPE, WearableType.SKIN, WearableType.HAIR, WearableType.EYES, WearableType.PANTS),
                    session.wornWearables.value.keys,
                )
                assertEquals(wearingBeforeBare + 1, grid.packetsReceived.count { it == Msg.AgentIsNowWearing })
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "single appearance bake after bare @remoutfit=force") { g ->
                    g.packetsReceived.count { it == Msg.AgentCachedTexture }.takeIf { it >= bakeBeforeBare + 1 }
                }
                assertEquals(bakeBeforeBare + 1, grid.packetsReceived.count { it == Msg.AgentCachedTexture })
                val cofTargetsAfterBare = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Tattoo COF link must be removed", tattooId in cofTargetsAfterBare)
                assertFalse("Universal COF link must be removed", universalId in cofTargetsAfterBare)
                assertTrue("Locked pants COF link must remain", pantsId in cofTargetsAfterBare)
                assertTrue("Mandatory shape COF link must remain", shapeId in cofTargetsAfterBare)
                assertTrue("Forced undress skipping locked pants must not emit ViewerNotice.Error", errorNotices.isEmpty())

                // 3. Explicit @remoutfit:shape=force must NEVER remove mandatory body parts.
                grid.sendOwnerSay(hudId, "Dressing HUD", "@remoutfit:shape=force,getoutfit:shape=2224")
                assertEquals("1", awaitReply(2224))
                assertTrue(WearableType.SHAPE in session.wornWearables.value)

                noticeJob.cancel()
                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `force detach commands succeed under global remattach lock while manual detach and specific locks stay enforced`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val chestItemId = UUID(130, 1)
        val handItemId = UUID(130, 2)
        val fallbackItemId = UUID(130, 3)
        val neckCollarItemId = UUID(130, 4)
        val spineLockedPtItemId = UUID(130, 5)
        val pelvisLockedPtItemId = UUID(130, 6)

        val chestFullId = UUID(140, 1)
        val handFullId = UUID(140, 2)
        val neckCollarFullId = UUID(140, 4)
        val spineFullId = UUID(140, 5)
        val pelvisFullId = UUID(140, 6)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(chestItemId, MockGrid.INV_ROOT, "Chest Badge", assetType = 6, invType = 6, assetId = UUID(150, 1)),
                MockGrid.MockInventoryItemSpec(handItemId, MockGrid.INV_ROOT, "Sword", assetType = 6, invType = 6, assetId = UUID(150, 2)),
                MockGrid.MockInventoryItemSpec(fallbackItemId, MockGrid.INV_ROOT, "Fallback Ring", assetType = 6, invType = 6, assetId = UUID(150, 3)),
                MockGrid.MockInventoryItemSpec(neckCollarItemId, MockGrid.INV_ROOT, "Collar", assetType = 6, invType = 6, assetId = UUID(150, 4)),
                MockGrid.MockInventoryItemSpec(spineLockedPtItemId, MockGrid.INV_ROOT, "Backpack", assetType = 6, invType = 6, assetId = UUID(150, 5)),
                MockGrid.MockInventoryItemSpec(pelvisLockedPtItemId, MockGrid.INV_ROOT, "Belt", assetType = 6, invType = 6, assetId = UUID(150, 6)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(160, 1), cofId, "Chest Badge", assetType = 24, invType = 6, assetId = chestItemId),
                MockGrid.MockInventoryItemSpec(UUID(160, 2), cofId, "Sword", assetType = 24, invType = 6, assetId = handItemId),
                MockGrid.MockInventoryItemSpec(UUID(160, 3), cofId, "Fallback Ring", assetType = 24, invType = 6, assetId = fallbackItemId),
                MockGrid.MockInventoryItemSpec(UUID(160, 4), cofId, "Collar", assetType = 24, invType = 6, assetId = neckCollarItemId),
                MockGrid.MockInventoryItemSpec(UUID(160, 5), cofId, "Backpack", assetType = 24, invType = 6, assetId = spineLockedPtItemId),
                MockGrid.MockInventoryItemSpec(UUID(160, 6), cofId, "Belt", assetType = 24, invType = 6, assetId = pelvisLockedPtItemId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            val errorNotices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice.Error>()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-global-detach-test"),
                )
                val session = createTestViewerSession(http, scope)
                val noticeJob = scope.launch {
                    session.notices.collect { notice ->
                        if (notice is ViewerNotice.Error) errorNotices += notice
                    }
                }
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                val selfLocalId = 100L
                val chestLocalId = 301L
                val handLocalId = 302L
                val neckLocalId = 304L
                val spineLocalId = 305L
                val pelvisLocalId = 306L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = session.agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(SimObject(localId = chestLocalId, fullId = chestFullId, parentId = selfLocalId, attachmentPoint = 1, attachItemId = chestItemId))
                session.scene.putForTest(SimObject(localId = handLocalId, fullId = handFullId, parentId = selfLocalId, attachmentPoint = 6, attachItemId = handItemId))
                session.scene.putForTest(SimObject(localId = neckLocalId, fullId = neckCollarFullId, parentId = selfLocalId, attachmentPoint = 39, attachItemId = neckCollarItemId))
                session.scene.putForTest(SimObject(localId = spineLocalId, fullId = spineFullId, parentId = selfLocalId, attachmentPoint = 9, attachItemId = spineLockedPtItemId))
                session.scene.putForTest(SimObject(localId = pelvisLocalId, fullId = pelvisFullId, parentId = selfLocalId, attachmentPoint = 10, attachItemId = pelvisLockedPtItemId))
                // Record known body attachment point for COF-only fallback item so blanket @detach=force classifies it as BODY.
                session.attachmentStateReconciler.tracker.recordFallback(fallbackItemId, 41) // Left Ring Finger

                suspend fun awaitReply(channel: Int, minCount: Int = 1): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    val matches = g.chatMessagesWithChannel.filter { it.first == channel }
                    if (matches.size >= minCount) matches.last().second else null
                }

                // Collar holds global @remattach=n plus per-object @detach=n and per-point @remattach:spine=n / @detach:pelvis=n.
                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(neckCollarFullId, "Collar", "@remattach=n,detach=n,remattach:spine=n,detach:pelvis=n")
                val _ = session.rlvaRestrictions.awaitState(what = "global and per-target detach locks") {
                    !session.rlva.canRemoveAttach() &&
                        session.rlva.isObjectDetachLocked(neckCollarFullId) &&
                        !session.rlva.canDetachPoint("spine") &&
                        !session.rlva.canDetachPoint("pelvis")
                }

                // 1. Targeted @detach:chest=force succeeds under global @remattach=n and cleans up COF link.
                val detachedBeforeChest = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(relayId, "Relay", "@detach:chest=force,getattach:chest=3010")
                assertEquals("0", awaitReply(3010))
                assertEquals(listOf(chestLocalId), grid.detachedObjectsReceived.drop(detachedBeforeChest))
                val cofTargetsAfterChest = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Chest attachment COF link must be removed", chestItemId in cofTargetsAfterChest)

                // 2. Bare @detach=force under global @remattach=n detaches unlocked scene attachment (right hand)
                // and COF-only fallback attachment (fallbackItemId), while preserving per-object @detach=n
                // (collar) and per-point @remattach:spine=n / @detach:pelvis=n.
                val detachedBeforeBare = grid.detachedObjectsReceived.size
                val detachIntoInvBefore = grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv }
                grid.sendOwnerSay(
                    relayId,
                    "Relay",
                    "@detach=force,getattach:right hand=3011,getattach:neck=3012,getattach:spine=3013,getattach:pelvis=3014",
                )
                assertEquals("0", awaitReply(3011))
                assertEquals("1", awaitReply(3012))
                assertEquals("1", awaitReply(3013))
                assertEquals("1", awaitReply(3014))
                assertEquals(listOf(handLocalId), grid.detachedObjectsReceived.drop(detachedBeforeBare))
                assertEquals(detachIntoInvBefore + 1, grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv })
                val cofTargetsAfterBare = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Hand attachment COF link must be removed", handItemId in cofTargetsAfterBare)
                assertFalse("Fallback attachment COF link must be removed", fallbackItemId in cofTargetsAfterBare)
                assertTrue("Locked collar COF link must remain", neckCollarItemId in cofTargetsAfterBare)
                assertTrue("Locked spine COF link must remain", spineLockedPtItemId in cofTargetsAfterBare)
                assertTrue("Locked pelvis COF link must remain", pelvisLockedPtItemId in cofTargetsAfterBare)

                // 3. Lifting @remattach:spine=n while keeping global @remattach=n active:
                // manual detach of spine stays blocked by global @remattach=n, while scripted @remattach=force detaches it.
                grid.sendOwnerSay(neckCollarFullId, "Collar", "@remattach:spine=y")
                val _ = session.rlvaRestrictions.awaitState(what = "spine point lock cleared") {
                    session.rlva.canDetachPoint("spine")
                }
                val detachedBeforeRemAttach = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(relayId, "Relay", "@remattach=force,getattach:spine=3015,getattach:pelvis=3016,getattach:neck=3017")
                assertEquals("0", awaitReply(3015))
                assertEquals("1", awaitReply(3016))
                assertEquals("1", awaitReply(3017))
                assertEquals(listOf(spineLocalId), grid.detachedObjectsReceived.drop(detachedBeforeRemAttach))
                assertTrue("Scripted force detach skipping locked items must not emit ViewerNotice.Error", errorNotices.isEmpty())

                // 4. Manual detaches of an unlocked attachment must remain blocked by global @remattach=n.
                val extraLocalId = 307L
                val extraItemId = UUID(130, 7)
                session.scene.putForTest(
                    SimObject(
                        localId = extraLocalId,
                        fullId = UUID(140, 7),
                        parentId = selfLocalId,
                        attachmentPoint = 5, // Left Hand (not point-locked or self-locked)
                        attachItemId = extraItemId,
                    ),
                )
                assertTrue(
                    "Manual scene detach must stay blocked under global @remattach=n",
                    session.detachWornObjectResult(extraLocalId) is app.linkpoint.core.model.OutfitActionResult.BlockedByRlva,
                )
                assertTrue(
                    "Manual inventory detach must stay blocked under global @remattach=n",
                    session.detachInventoryItemResult(extraItemId) is app.linkpoint.core.model.OutfitActionResult.BlockedByRlva,
                )

                noticeJob.cancel()
                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `remoutfit force commands succeed under global remoutfit lock while manual unwear and layer locks stay enforced`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val shapeId = UUID(170, 1)
        val skinId = UUID(170, 2)
        val hairId = UUID(170, 3)
        val eyesId = UUID(170, 4)
        val shirtId = UUID(170, 5)
        val pantsId = UUID(170, 6)
        val tattooId = UUID(170, 7)
        val universalId = UUID(170, 8)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraWearableAssets[UUID(190, 1)] = app.linkpoint.core.scene.LLWearable
                .createDefault(WearableType.SHAPE, "Shape")
                .serializeBytes()
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(180, 1), cofId, "Shape", assetType = 24, invType = 18, assetId = shapeId),
                MockGrid.MockInventoryItemSpec(UUID(180, 2), cofId, "Skin", assetType = 24, invType = 18, assetId = skinId),
                MockGrid.MockInventoryItemSpec(UUID(180, 3), cofId, "Hair", assetType = 24, invType = 18, assetId = hairId),
                MockGrid.MockInventoryItemSpec(UUID(180, 4), cofId, "Eyes", assetType = 24, invType = 18, assetId = eyesId),
                MockGrid.MockInventoryItemSpec(UUID(180, 5), cofId, "Shirt", assetType = 24, invType = 18, assetId = shirtId),
                MockGrid.MockInventoryItemSpec(UUID(180, 6), cofId, "Pants", assetType = 24, invType = 18, assetId = pantsId),
                MockGrid.MockInventoryItemSpec(UUID(180, 7), cofId, "Tattoo", assetType = 24, invType = 18, assetId = tattooId),
                MockGrid.MockInventoryItemSpec(UUID(180, 8), cofId, "Universal", assetType = 24, invType = 18, assetId = universalId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            val errorNotices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice.Error>()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-global-outfit-test"),
                )
                val session = createTestViewerSession(http, scope)
                val noticeJob = scope.launch {
                    session.notices.collect { notice ->
                        if (notice is ViewerNotice.Error) errorNotices += notice
                    }
                }
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHAPE, shapeId, UUID(190, 1), "Shape"),
                        WornWearable(WearableType.SKIN, skinId, UUID(190, 2), "Skin"),
                        WornWearable(WearableType.HAIR, hairId, UUID(190, 3), "Hair"),
                        WornWearable(WearableType.EYES, eyesId, UUID(190, 4), "Eyes"),
                        WornWearable(WearableType.SHIRT, shirtId, UUID(190, 5), "Shirt"),
                        WornWearable(WearableType.PANTS, pantsId, UUID(190, 6), "Pants"),
                        WornWearable(WearableType.TATTOO, tattooId, UUID(190, 7), "Tattoo"),
                        WornWearable(WearableType.UNIVERSAL, universalId, UUID(190, 8), "Universal"),
                    ),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial 8 wearables synced") {
                    session.wornWearables.value.takeIf { it.size == 8 }
                }

                suspend fun awaitReply(channel: Int, minCount: Int = 1): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    val matches = g.chatMessagesWithChannel.filter { it.first == channel }
                    if (matches.size >= minCount) matches.last().second else null
                }

                // Collar locks manual undressing globally (@remoutfit=n) and locks pants per-layer (@remoutfit:pants=n).
                val collarId = UUID.randomUUID()
                val furnitureId = UUID.randomUUID()
                grid.sendOwnerSay(collarId, "Collar", "@remoutfit=n,remoutfit:pants=n")
                val _ = session.rlvaRestrictions.awaitState(what = "global and per-layer outfit locks") {
                    !session.rlva.canRemoveOutfit() && !session.rlva.canRemoveOutfitLayer("pants")
                }

                // 1. Targeted @remoutfit:shirt=force succeeds under global @remoutfit=n.
                val wearingBeforeShirt = grid.packetsReceived.count { it == Msg.AgentIsNowWearing }
                grid.sendOwnerSay(furnitureId, "Furniture", "@remoutfit:shirt=force,getoutfit:shirt=3222")
                assertEquals("0", awaitReply(3222))
                assertFalse(WearableType.SHIRT in session.wornWearables.value)
                assertTrue(WearableType.PANTS in session.wornWearables.value)
                assertEquals(wearingBeforeShirt + 1, grid.packetsReceived.count { it == Msg.AgentIsNowWearing })
                val cofTargetsAfterShirt = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Shirt COF link must be removed", shirtId in cofTargetsAfterShirt)

                // 2. Targeted @remoutfit:pants=force stays blocked by per-layer @remoutfit:pants=n.
                grid.sendOwnerSay(furnitureId, "Furniture", "@remoutfit:pants=force,getoutfit:pants=3223")
                assertEquals("1", awaitReply(3223))
                assertTrue(WearableType.PANTS in session.wornWearables.value)

                // 3. Bare @remoutfit=force under global @remoutfit=n removes unlocked Tattoo & Universal in one batch
                // while keeping mandatory body parts and per-layer locked pants.
                val wearingBeforeBare = grid.packetsReceived.count { it == Msg.AgentIsNowWearing }
                grid.sendOwnerSay(furnitureId, "Furniture", "@remoutfit=force,getoutfit=3224")
                assertEquals("00100000011110000", awaitReply(3224))
                assertEquals(
                    setOf(WearableType.SHAPE, WearableType.SKIN, WearableType.HAIR, WearableType.EYES, WearableType.PANTS),
                    session.wornWearables.value.keys,
                )
                assertEquals(wearingBeforeBare + 1, grid.packetsReceived.count { it == Msg.AgentIsNowWearing })
                val cofTargetsAfterBare = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Tattoo COF link must be removed", tattooId in cofTargetsAfterBare)
                assertFalse("Universal COF link must be removed", universalId in cofTargetsAfterBare)
                assertTrue("Locked pants COF link must remain", pantsId in cofTargetsAfterBare)
                assertTrue("Mandatory shape COF link must remain", shapeId in cofTargetsAfterBare)
                assertTrue("Scripted force undress skipping locked layers must not emit ViewerNotice.Error", errorNotices.isEmpty())

                // 4. Lift per-layer pants lock while keeping global @remoutfit=n active:
                // manual unwear paths must remain blocked by global @remoutfit=n.
                grid.sendOwnerSay(collarId, "Collar", "@remoutfit:pants=y")
                val _ = session.rlvaRestrictions.awaitState(what = "pants per-layer lock cleared") {
                    session.rlva.canRemoveOutfitLayer("pants")
                }
                assertFalse("Manual unwear of pants must stay blocked under global @remoutfit=n", session.takeOffWearableResult(WearableType.PANTS).isSuccess)
                assertTrue(
                    "Manual removeAllClothesResult must stay blocked under global @remoutfit=n",
                    session.removeAllClothesResult() is app.linkpoint.core.model.OutfitActionResult.BlockedByRlva,
                )
                assertTrue("Pants must still be worn after blocked manual unwear", WearableType.PANTS in session.wornWearables.value)

                noticeJob.cancel()
                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `detachme force removes COF link releases RLVa restrictions and falls back to syncAppearanceToGrid without stale COF links`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val collarItemId = UUID(230, 1)
        val sceneOnlyItemId = UUID(230, 2)
        val collarFullId = UUID(240, 1)
        val sceneOnlyFullId = UUID(240, 2)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(collarItemId, MockGrid.INV_ROOT, "Collar", assetType = 6, invType = 6, assetId = UUID(250, 1)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(260, 1), cofId, "Collar", assetType = 24, invType = 6, assetId = collarItemId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            val errorNotices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice.Error>()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detachme-test"),
                )
                val session = createTestViewerSession(http, scope)
                val noticeJob = scope.launch {
                    session.notices.collect { notice ->
                        if (notice is ViewerNotice.Error) errorNotices += notice
                    }
                }
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = session.agentId,
                    textureEntryBytes = ByteArray(0),
                    visualParams = VisualParams.defaultParams(),
                    appearanceVersion = 1,
                    cofVersion = 1,
                    authoritative = true,
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial AgentSetAppearance after populated self appearance") { g ->
                    g.packetsReceived.count { it == Msg.AgentSetAppearance }.takeIf { it >= 1 }
                }

                val selfLocalId = 100L
                val collarLocalId = 401L
                val sceneOnlyLocalId = 402L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = session.agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = collarLocalId,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 39,
                        attachItemId = collarItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = sceneOnlyLocalId,
                        fullId = sceneOnlyFullId,
                        parentId = selfLocalId,
                        attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        attachItemId = sceneOnlyItemId,
                    ),
                )

                suspend fun awaitReply(channel: Int, minCount: Int = 1): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    val matches = g.chatMessagesWithChannel.filter { it.first == channel }
                    if (matches.size >= minCount) matches.last().second else null
                }

                // 1. @detachme=force with a matching COF link removes the COF link and releases RLVa restrictions.
                grid.sendOwnerSay(collarFullId, "Collar", "@detach=n,remattach:spine=n")
                val _ = session.rlvaRestrictions.awaitState(what = "collar restrictions active") {
                    session.rlva.isObjectDetachLocked(collarFullId) && !session.rlva.canDetachPoint("spine")
                }

                val detachedBeforeCollar = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(collarFullId, "Collar", "@detachme=force,getattach:neck=4010")
                assertEquals("0", awaitReply(4010))
                val detachedAfterCollar = grid.awaitState(timeoutMs = 5_000L, what = "collar detach packet received") { g ->
                    val newlyDetached = g.detachedObjectsReceived.drop(detachedBeforeCollar)
                    newlyDetached.takeIf { it.isNotEmpty() }
                }
                assertEquals(listOf(collarLocalId), detachedAfterCollar)
                val cofTargetsAfterCollar = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Collar COF link must be removed after @detachme=force", collarItemId in cofTargetsAfterCollar)
                assertFalse("Collar self-lock must be released after @detachme=force", session.rlva.isObjectDetachLocked(collarFullId))
                assertTrue("Collar point lock must be released after @detachme=force", session.rlva.canDetachPoint("spine"))
                assertTrue("Published RLVa restrictions must be empty after release", session.rlvaRestrictions.value.isEmpty())

                // 2. @detachme=force with no matching COF link releases RLVa restrictions and falls back to syncAppearanceToGrid().
                grid.sendOwnerSay(sceneOnlyFullId, "Temp HUD", "@detach=n,fly=n")
                val _ = session.rlvaRestrictions.awaitState(what = "temp HUD restrictions active") {
                    session.rlva.isObjectDetachLocked(sceneOnlyFullId) && !session.rlva.canFly()
                }

                val detachedBeforeSceneOnly = grid.detachedObjectsReceived.size
                val appearanceBeforeSceneOnly = grid.packetsReceived.count { it == Msg.AgentSetAppearance }
                grid.sendOwnerSay(sceneOnlyFullId, "Temp HUD", "@detachme=force,getattach:hud top right=4011")
                assertEquals("0", awaitReply(4011))
                assertEquals(listOf(sceneOnlyLocalId), grid.detachedObjectsReceived.drop(detachedBeforeSceneOnly))
                assertFalse("Temp HUD self-lock must be released after @detachme=force", session.rlva.isObjectDetachLocked(sceneOnlyFullId))
                assertTrue("Temp HUD @fly=n must be released after @detachme=force", session.rlva.canFly())
                assertTrue("Published RLVa restrictions must be empty after temp HUD release", session.rlvaRestrictions.value.isEmpty())
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "fallback AgentSetAppearance when no stale COF links exist") { g ->
                    g.packetsReceived.count { it == Msg.AgentSetAppearance }.takeIf { it >= appearanceBeforeSceneOnly + 1 }
                }
                assertTrue(
                    "Fallback AgentSetAppearance must be sent at least once",
                    grid.packetsReceived.count { it == Msg.AgentSetAppearance } >= appearanceBeforeSceneOnly + 1,
                )
                assertTrue("No ViewerNotice.Error expected for @detachme=force", errorNotices.isEmpty())

                noticeJob.cancel()
                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `blanket RLVa force detach skips unresolved unknown-point items and preserves their COF links`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val bodyFallbackItemId = UUID(210, 1)
        val unknownCofHudItemId = UUID(210, 2)
        val unknownReconcilerItemId = UUID(210, 3)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(bodyFallbackItemId, MockGrid.INV_ROOT, "Unrezzed Ring", assetType = 6, invType = 6, assetId = UUID(220, 1)),
                MockGrid.MockInventoryItemSpec(unknownCofHudItemId, MockGrid.INV_ROOT, "Unrezzed HUD", assetType = 6, invType = 6, assetId = UUID(220, 2)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(230, 1), cofId, "Unrezzed Ring", assetType = 24, invType = 6, assetId = bodyFallbackItemId),
                MockGrid.MockInventoryItemSpec(UUID(230, 2), cofId, "Unrezzed HUD", assetType = 24, invType = 6, assetId = unknownCofHudItemId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-unknown-detach-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                // Confirmed body fallback item (BODY), unrezzed COF item with no fallback point (UNKNOWN),
                // and reconciler point-0 item (UNKNOWN).
                session.attachmentStateReconciler.recordAttach(listOf(bodyFallbackItemId), attachmentPt = 41) // Left Ring Finger
                session.attachmentStateReconciler.recordAttach(listOf(unknownReconcilerItemId), attachmentPt = 0)

                assertEquals(AttachmentSlotKind.BODY, session.classifyAttachmentSlot(bodyFallbackItemId))
                assertEquals(AttachmentSlotKind.UNKNOWN, session.classifyAttachmentSlot(unknownCofHudItemId))
                assertEquals(AttachmentSlotKind.UNKNOWN, session.classifyAttachmentSlot(unknownReconcilerItemId))

                val relayId = UUID.randomUUID()
                val detachIntoInvBefore = grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv }
                grid.sendOwnerSay(relayId, "Relay", "@detach=force,getattach=5010")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 5010") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 5010 }?.second
                }

                // Only the confirmed BODY fallback item may be detached via DetachAttachmentIntoInv.
                assertEquals(detachIntoInvBefore + 1, grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv })
                assertFalse("Confirmed BODY fallback item must be detached", bodyFallbackItemId in session.wornAttachmentIds.value)
                assertTrue("Unresolved point-0 reconciler item must remain worn", unknownReconcilerItemId in session.wornAttachmentIds.value)
                val cofTargetsAfterDetach = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Confirmed BODY fallback COF link must be removed", bodyFallbackItemId in cofTargetsAfterDetach)
                assertTrue("Unresolved COF item link must remain intact after @detach=force", unknownCofHudItemId in cofTargetsAfterDetach)

                // Repeat with bare @remattach=force -> zero additional DetachAttachmentIntoInv packets, COF link still intact.
                val detachIntoInvBeforeRemAttach = grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv }
                grid.sendOwnerSay(relayId, "Relay", "@remattach=force,getattach=5011")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 5011") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 5011 }?.second
                }
                assertEquals(detachIntoInvBeforeRemAttach, grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv })
                assertTrue("Unresolved point-0 reconciler item must still remain worn", unknownReconcilerItemId in session.wornAttachmentIds.value)
                val cofTargetsAfterRemAttach = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertTrue("Unresolved COF item link must remain intact after @remattach=force", unknownCofHudItemId in cofTargetsAfterRemAttach)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `detachme force respects another object point lock and #RLV folder lock while bypassing its own self-lock`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 70)
        val lockedFolderId = UUID(0, 71)
        val collarItemId = UUID(40, 1)
        val collarFullId = UUID(40, 2)
        val otherLockId = UUID(40, 3)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(lockedFolderId, rlvRootId, "Restraints", typeDefault = -1)
            extraFolderItems[lockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(collarItemId, lockedFolderId, "Collar", assetType = 6, invType = 6, assetId = UUID(41, 1)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(42, 1), cofId, "Collar Link", assetType = 24, invType = 6, assetId = collarItemId),
            )
        }
        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detachme-cross-lock-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(lockedFolderId)

                val selfLocalId = 100L
                val collarLocalId = 601L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = session.agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = collarLocalId,
                        fullId = collarFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 39, // Neck
                        attachItemId = collarItemId,
                    ),
                )

                // 1. Collar locks itself (@detach=n), while ANOTHER object locks Neck (@detach:neck=n).
                grid.sendOwnerSay(collarFullId, "Collar", "@detach=n")
                grid.sendOwnerSay(otherLockId, "Controller", "@detach:neck=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "self and point lock active") {
                    session.rlva.isObjectDetachLocked(collarFullId) && !session.rlva.canDetachPoint("neck")
                }
                val detachBeforePointLock = grid.detachedObjectsReceived.size
                grid.sendOwnerSay(collarFullId, "Collar", "@detachme=force,getattach:neck=6010")
                val reply1 = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 6010") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6010 }?.second
                }
                assertEquals("1", reply1)
                assertEquals("Other object's @detach:neck=n must block @detachme=force", detachBeforePointLock, grid.detachedObjectsReceived.size)

                // 2. Release point lock, but have ANOTHER object lock #RLV/Restraints (@detach:Restraints=n).
                grid.sendOwnerSay(otherLockId, "Controller", "@detach:neck=y,detach:Restraints=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "folder lock active") {
                    session.rlva.canDetachPoint("neck") && !session.rlva.canDetachSharedFolder("Restraints")
                }
                grid.sendOwnerSay(collarFullId, "Collar", "@detachme=force,getattach:neck=6011")
                val reply2 = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 6011") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6011 }?.second
                }
                assertEquals("1", reply2)
                assertEquals("Other object's #RLV folder lock must block @detachme=force", detachBeforePointLock, grid.detachedObjectsReceived.size)

                // 3. Release other object's folder lock -> collar holding only its own @detach=n detaches via @detachme=force.
                grid.sendOwnerSay(otherLockId, "Controller", "@detach:Restraints=y")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "folder lock cleared") {
                    session.rlva.canDetachSharedFolder("Restraints")
                }
                grid.sendOwnerSay(collarFullId, "Collar", "@detachme=force,getattach:neck=6012")
                val reply3 = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 6012") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6012 }?.second
                }
                assertEquals("0", reply3)
                assertEquals(listOf(collarLocalId), grid.detachedObjectsReceived.drop(detachBeforePointLock))
                assertFalse("Collar self-lock must be released after @detachme=force", session.rlva.isObjectDetachLocked(collarFullId))

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `applyWearOutfitPlan replace under global remoutfit preserves unresolved cofEffType 5 clothing links`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val outfitFolderId = UUID(0, 80)
        val unresolvedClothingTargetId = UUID(50, 1)
        val unresolvedClothingLinkId = UUID(50, 2)
        val newPantsId = UUID(50, 3)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(outfitFolderId, MockGrid.INV_ROOT, "New Outfit", typeDefault = -1)
            extraFolderItems[cofId] = listOf(
                // Unresolved clothing COF link (assetType = 24 AT_LINK, invType = 18 clothing -> effectiveAssetType == 5, flags == 0 -> cofSlot == null).
                MockGrid.MockInventoryItemSpec(unresolvedClothingLinkId, cofId, "Unresolved Clothing Link", assetType = 24, invType = 18, assetId = unresolvedClothingTargetId, flags = 0),
            )
            extraFolderItems[outfitFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(newPantsId, outfitFolderId, "New Pants", assetType = 5, invType = 18, assetId = UUID(51, 3), flags = 5),
            )
        }
        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-unresolved-cof-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@remoutfit=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "remoutfit active") {
                    !session.rlva.canRemoveOutfit()
                }

                val _ = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                val cofLinkIdsAfter = session.inventory.value.items[cofId].orEmpty().map { it.id }.toSet()
                assertTrue(
                    "Unresolved cofEffType == 5 clothing link must be preserved under global @remoutfit=n",
                    unresolvedClothingLinkId in cofLinkIdsAfter,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `applyWearOutfitPlan replace under unsharedunwear preserves COF-only and unresolved unshared wearables while pruning unlocked #RLV wearables`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 90)
        val unlockedRlvFolderId = UUID(0, 91)
        val unsharedFolderId = UUID(0, 92)
        val outfitFolderId = UUID(0, 93)

        val cofOnlyUnsharedShirtId = UUID(52, 1)
        val cofOnlyUnsharedShirtLinkId = UUID(52, 2)
        val unresolvedUnsharedTargetId = UUID(52, 3)
        val unresolvedUnsharedLinkId = UUID(52, 4)
        val unlockedRlvShirtId = UUID(52, 5)
        val unlockedRlvShirtLinkId = UUID(52, 6)
        val newPantsId = UUID(52, 7)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(unlockedRlvFolderId, rlvRootId, "Unlocked", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(unsharedFolderId, MockGrid.INV_ROOT, "Regular Clothes", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(outfitFolderId, MockGrid.INV_ROOT, "New Outfit", typeDefault = -1)
            extraFolderItems[unsharedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(cofOnlyUnsharedShirtId, unsharedFolderId, "COF-Only Unshared Shirt", assetType = 5, invType = 18, assetId = UUID(53, 1), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[unlockedRlvFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(unlockedRlvShirtId, unlockedRlvFolderId, "Unlocked RLV Shirt", assetType = 5, invType = 18, assetId = UUID(53, 5), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[cofId] = listOf(
                // COF-only unshared wearable link (known SHIRT slot, not present in wornWearables.value).
                MockGrid.MockInventoryItemSpec(cofOnlyUnsharedShirtLinkId, cofId, "COF-Only Unshared Shirt", assetType = 24, invType = 18, assetId = cofOnlyUnsharedShirtId, flags = WearableType.SHIRT.code),
                // Unresolved unshared clothing link (assetType = 24 AT_LINK, invType = 18 -> cofEffType == 5, flags == 0 -> cofSlot == null).
                MockGrid.MockInventoryItemSpec(unresolvedUnsharedLinkId, cofId, "Unresolved Unshared Clothing Link", assetType = 24, invType = 18, assetId = unresolvedUnsharedTargetId, flags = 0),
                // Unlocked #RLV wearable link (target lives inside #RLV/Unlocked -> unaffected by @unsharedunwear=n).
                MockGrid.MockInventoryItemSpec(unlockedRlvShirtLinkId, cofId, "Unlocked RLV Shirt", assetType = 24, invType = 18, assetId = unlockedRlvShirtId, flags = WearableType.SHIRT.code),
            )
            extraFolderItems[outfitFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(newPantsId, outfitFolderId, "New Pants", assetType = 5, invType = 18, assetId = UUID(53, 7), flags = WearableType.PANTS.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-unsharedunwear-replace-cof-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(unlockedRlvFolderId)
                session.fetchInventoryFolder(unsharedFolderId)

                // Mark worn wearables as synced from server (with none worn) so COF-only and unresolved
                // wearable links reach the slotLocked pruning branch instead of the unsynced ambiguous guard.
                session.wornWearablesStore.seedForTest(emptyMap(), syncedFromServer = true)

                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@unsharedunwear=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "unsharedunwear active") {
                    !session.rlva.canDetachUnshared()
                }

                val _ = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                val cofItemsAfter = session.inventory.value.items[cofId].orEmpty()
                val cofLinkIdsAfter = cofItemsAfter.map { it.id }.toSet()
                val cofTargetIdsAfter = cofItemsAfter.map { session.inventory.value.linkTargetId(it) }.toSet()

                assertTrue(
                    "COF-only unshared wearable link must be preserved under @unsharedunwear=n",
                    cofOnlyUnsharedShirtLinkId in cofLinkIdsAfter,
                )
                assertTrue(
                    "Unresolved cofEffType == 5 unshared clothing link must be preserved under @unsharedunwear=n",
                    unresolvedUnsharedLinkId in cofLinkIdsAfter,
                )
                assertFalse(
                    "Unlocked #RLV wearable link must still be pruned during Replace Outfit under @unsharedunwear=n",
                    unlockedRlvShirtLinkId in cofLinkIdsAfter,
                )
                assertTrue(
                    "Incoming outfit wearable must be linked into COF",
                    newPantsId in cofTargetIdsAfter,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `remoutfit force preserves #RLV folder-locked wearables while removing unlocked layers`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 81)
        val lockedFolderId = UUID(0, 82)
        val regularFolderId = UUID(0, 83)

        val lockedShirtId = UUID(61, 1)
        val unlockedShirtId = UUID(61, 2)
        val unlockedPantsId = UUID(61, 3)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(lockedFolderId, rlvRootId, "Restraints", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(regularFolderId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5)
            extraFolderItems[lockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedShirtId, lockedFolderId, "Locked Shirt", assetType = 5, invType = 18, assetId = UUID(62, 1), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[regularFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(unlockedShirtId, regularFolderId, "Unlocked Shirt", assetType = 5, invType = 18, assetId = UUID(62, 2), flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(unlockedPantsId, regularFolderId, "Unlocked Pants", assetType = 5, invType = 18, assetId = UUID(62, 3), flags = WearableType.PANTS.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-remoutfit-folder-lock-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(lockedFolderId)
                session.fetchInventoryFolder(regularFolderId)

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(
                            WornWearable(WearableType.SHIRT, lockedShirtId, UUID(62, 1), "Locked Shirt"),
                            WornWearable(WearableType.SHIRT, unlockedShirtId, UUID(62, 2), "Unlocked Shirt"),
                        ),
                        WearableType.PANTS to listOf(
                            WornWearable(WearableType.PANTS, unlockedPantsId, UUID(62, 3), "Unlocked Pants"),
                        ),
                    ),
                    syncedFromServer = true,
                )

                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@detach:Restraints=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "folder detach lock active") {
                    !session.rlva.canDetachSharedFolder("Restraints")
                }

                // @remoutfit=force strips unlockedShirtId and unlockedPantsId while keeping lockedShirtId worn.
                grid.sendOwnerSay(controllerId, "Collar", "@remoutfit=force,getoutfit:shirt=6101,getoutfit:pants=6102")
                val shirtReply = grid.awaitState(timeoutMs = 5_000L, what = "shirt reply on 6101") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6101 }?.second
                }
                val pantsReply = grid.awaitState(timeoutMs = 5_000L, what = "pants reply on 6102") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6102 }?.second
                }
                assertEquals("1", shirtReply)
                assertEquals("0", pantsReply)
                assertEquals(listOf(lockedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertTrue(session.wornWearables.value[WearableType.PANTS].isNullOrEmpty())

                // Release folder lock -> @remoutfit=force removes the previously locked shirt.
                grid.sendOwnerSay(controllerId, "Collar", "@detach:Restraints=y,remoutfit=force,getoutfit:shirt=6103")
                val shirtAfterUnlock = grid.awaitState(timeoutMs = 5_000L, what = "shirt reply on 6103") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6103 }?.second
                }
                assertEquals("0", shirtAfterUnlock)
                assertTrue(session.wornWearables.value[WearableType.SHIRT].isNullOrEmpty())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `scripted shared-folder attach skips displacing wearables protected by #RLV folder detach locks`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 84)
        val lockedFolderId = UUID(0, 85)
        val replacementFolderId = UUID(0, 86)

        val lockedSkinId = UUID(63, 1)
        val lockedShirtId = UUID(63, 2)
        val replacementSkinId = UUID(63, 3)
        val replacementShirtId = UUID(63, 4)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(lockedFolderId, rlvRootId, "Restraints", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(replacementFolderId, rlvRootId, "Replacement", typeDefault = -1)
            extraFolderItems[lockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedSkinId, lockedFolderId, "Locked Skin", assetType = 13, invType = 18, assetId = UUID(64, 1), flags = WearableType.SKIN.code),
                MockGrid.MockInventoryItemSpec(lockedShirtId, lockedFolderId, "Locked Shirt", assetType = 5, invType = 18, assetId = UUID(64, 2), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[replacementFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(replacementSkinId, replacementFolderId, "Replacement Skin", assetType = 13, invType = 18, assetId = UUID(64, 3), flags = WearableType.SKIN.code),
                MockGrid.MockInventoryItemSpec(replacementShirtId, replacementFolderId, "Replacement Shirt", assetType = 5, invType = 18, assetId = UUID(64, 4), flags = WearableType.SHIRT.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-shared-attach-folder-lock-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(lockedFolderId)
                session.fetchInventoryFolder(replacementFolderId)

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, lockedSkinId, UUID(64, 1), "Locked Skin")),
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, lockedShirtId, UUID(64, 2), "Locked Shirt")),
                    ),
                    syncedFromServer = true,
                )

                val controllerId = UUID.randomUUID()
                // Under @detach:Restraints=n, @attach:Replacement=force (replaceExisting=true) must not displace lockedSkinId or lockedShirtId.
                grid.sendOwnerSay(controllerId, "Collar", "@detach:Restraints=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "Restraints detach lock active") {
                    !session.rlva.canDetachSharedFolder("Restraints")
                }
                grid.sendOwnerSay(controllerId, "Collar", "@attach:Replacement=force,getoutfit:shirt=6201")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on 6201") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6201 }?.second
                }
                assertEquals(listOf(lockedSkinId), session.wornWearables.value[WearableType.SKIN]?.map { it.itemId })
                assertEquals(listOf(lockedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })

                // Under @sharedunwear=n (manual lock only), scripted @attach:Replacement=force replaces
                // unlocked #RLV wearables even while manual removal remains blocked.
                grid.sendOwnerSay(controllerId, "Collar", "@detach:Restraints=y,sharedunwear=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "sharedunwear lock active") {
                    !session.rlva.canDetachSharedFolder("Restraints")
                }
                assertTrue(
                    "Manual takeOffWearableResult must remain blocked by @sharedunwear=n",
                    session.takeOffWearableResult(WearableType.SHIRT) is OutfitActionResult.BlockedByRlva,
                )
                grid.sendOwnerSay(controllerId, "Collar", "@attach:Replacement=force,getoutfit:shirt=6202")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on 6202") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6202 }?.second
                }
                assertEquals(listOf(replacementSkinId), session.wornWearables.value[WearableType.SKIN]?.map { it.itemId })
                assertEquals(listOf(replacementShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `scripted remoutfit force strips unshared wearables under unsharedunwear=n and reindexes surviving stackable COF layers`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 91)
        val lockedFolderId = UUID(0, 92)
        val unsharedFolderId = UUID(0, 93)

        val unsharedBaseShirtId = UUID(65, 1)
        val lockedTopShirtId = UUID(65, 2)
        val unsharedPantsId = UUID(65, 3)

        val unsharedBaseShirtLinkId = UUID(66, 1)
        val lockedTopShirtLinkId = UUID(66, 2)
        val unsharedPantsLinkId = UUID(66, 3)

        val shirtLayer0Desc = requireNotNull(app.linkpoint.core.model.WearableLayerOrderCodec.format(WearableType.SHIRT, 0))
        val shirtLayer1Desc = requireNotNull(app.linkpoint.core.model.WearableLayerOrderCodec.format(WearableType.SHIRT, 1))

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(lockedFolderId, rlvRootId, "Restraints", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(unsharedFolderId, MockGrid.INV_ROOT, "Regular Clothes", typeDefault = -1)
            extraFolderItems[unsharedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(unsharedBaseShirtId, unsharedFolderId, "Unshared Base Shirt", assetType = 5, invType = 18, assetId = UUID(67, 1), flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(unsharedPantsId, unsharedFolderId, "Unshared Pants", assetType = 5, invType = 18, assetId = UUID(67, 3), flags = WearableType.PANTS.code),
            )
            extraFolderItems[lockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedTopShirtId, lockedFolderId, "Locked Top Shirt", assetType = 5, invType = 18, assetId = UUID(67, 2), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(unsharedBaseShirtLinkId, cofId, "Unshared Base Shirt", assetType = 24, invType = 18, assetId = unsharedBaseShirtId, flags = WearableType.SHIRT.code, desc = shirtLayer0Desc),
                MockGrid.MockInventoryItemSpec(lockedTopShirtLinkId, cofId, "Locked Top Shirt", assetType = 24, invType = 18, assetId = lockedTopShirtId, flags = WearableType.SHIRT.code, desc = shirtLayer1Desc),
                MockGrid.MockInventoryItemSpec(unsharedPantsLinkId, cofId, "Unshared Pants", assetType = 24, invType = 18, assetId = unsharedPantsId, flags = WearableType.PANTS.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-remoutfit-unshared-reindex-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(lockedFolderId)
                session.fetchInventoryFolder(unsharedFolderId)

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(
                            WornWearable(WearableType.SHIRT, unsharedBaseShirtId, UUID(67, 1), "Unshared Base Shirt"),
                            WornWearable(WearableType.SHIRT, lockedTopShirtId, UUID(67, 2), "Locked Top Shirt"),
                        ),
                        WearableType.PANTS to listOf(
                            WornWearable(WearableType.PANTS, unsharedPantsId, UUID(67, 3), "Unshared Pants"),
                        ),
                    ),
                    syncedFromServer = true,
                )

                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@unsharedunwear=n,detach:Restraints=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "unsharedunwear and Restraints lock active") {
                    !session.rlva.canDetachUnshared() && !session.rlva.canDetachSharedFolder("Restraints")
                }

                // Scripted @remoutfit=force must strip unshared wearables despite @unsharedunwear=n,
                // keep the #RLV folder-locked shirt, and re-index its surviving COF link from @401 to @400.
                grid.sendOwnerSay(controllerId, "Collar", "@remoutfit=force,getoutfit:shirt=6301,getoutfit:pants=6302")
                val shirtReply = grid.awaitState(timeoutMs = 5_000L, what = "shirt reply on 6301") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6301 }?.second
                }
                val pantsReply = grid.awaitState(timeoutMs = 5_000L, what = "pants reply on 6302") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 6302 }?.second
                }
                assertEquals("1", shirtReply)
                assertEquals("0", pantsReply)
                assertEquals(listOf(lockedTopShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertTrue(session.wornWearables.value[WearableType.PANTS].isNullOrEmpty())

                // Verify surviving locked shirt COF link was re-indexed to layer 0 (@400) with no gap.
                val updatedGridCof = grid.awaitState(timeoutMs = 5_000L, what = "surviving COF link re-indexed to $shirtLayer0Desc") { g ->
                    val items = g.extraFolderItems[cofId].orEmpty()
                    items.firstOrNull { it.id == lockedTopShirtLinkId && it.desc == shirtLayer0Desc }
                }
                assertEquals(shirtLayer0Desc, updatedGridCof.desc)
                val localSurvivingLink = session.inventory.value.items[cofId].orEmpty().firstOrNull { it.id == lockedTopShirtLinkId }
                assertEquals(shirtLayer0Desc, localSurvivingLink?.description)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `unloaded COF loads on retry and deletes server COF links for RLVa detach and remoutfit commands`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 94)
        val outfitsFolderId = UUID(0, 95)
        val nestedRootId = UUID(0, 96)
        val nestedChildId = UUID(0, 97)

        val remattachItemId = UUID(70, 1)
        val detachPointItemId = UUID(70, 2)
        val detachMeItemId = UUID(70, 3)
        val detachAllAttachId = UUID(70, 4)
        val detachAllPantsId = UUID(70, 5)
        val detachThisCollarId = UUID(70, 6)
        val detachThisChildId = UUID(70, 7)
        val remoutfitShirtId = UUID(70, 8)

        val remattachFullId = UUID(71, 1)
        val detachPointFullId = UUID(71, 2)
        val detachMeFullId = UUID(71, 3)
        val detachThisCollarFullId = UUID(71, 6)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(outfitsFolderId, rlvRootId, "Outfits", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(nestedRootId, rlvRootId, "Nested", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(nestedChildId, nestedRootId, "Inner", typeDefault = -1)
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(remattachItemId, MockGrid.INV_ROOT, "Chest Badge", assetType = 6, invType = 6, assetId = UUID(72, 1)),
                MockGrid.MockInventoryItemSpec(detachPointItemId, MockGrid.INV_ROOT, "Hand Sword", assetType = 6, invType = 6, assetId = UUID(72, 2)),
                MockGrid.MockInventoryItemSpec(detachMeItemId, MockGrid.INV_ROOT, "Self HUD", assetType = 6, invType = 6, assetId = UUID(72, 3)),
                MockGrid.MockInventoryItemSpec(remoutfitShirtId, MockGrid.INV_ROOT, "Shirt", assetType = 5, invType = 18, assetId = UUID(72, 8), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[outfitsFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(detachAllAttachId, outfitsFolderId, "Outfit Ring", assetType = 6, invType = 6, assetId = UUID(72, 4)),
                MockGrid.MockInventoryItemSpec(detachAllPantsId, outfitsFolderId, "Outfit Pants", assetType = 5, invType = 18, assetId = UUID(72, 5), flags = WearableType.PANTS.code),
            )
            extraFolderItems[nestedRootId] = listOf(
                MockGrid.MockInventoryItemSpec(detachThisCollarId, nestedRootId, "Nested Collar", assetType = 6, invType = 6, assetId = UUID(72, 6)),
            )
            extraFolderItems[nestedChildId] = listOf(
                MockGrid.MockInventoryItemSpec(detachThisChildId, nestedChildId, "Nested Charm", assetType = 6, invType = 6, assetId = UUID(72, 7)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(73, 1), cofId, "Chest Badge", assetType = 24, invType = 6, assetId = remattachItemId),
                MockGrid.MockInventoryItemSpec(UUID(73, 2), cofId, "Hand Sword", assetType = 24, invType = 6, assetId = detachPointItemId),
                MockGrid.MockInventoryItemSpec(UUID(73, 3), cofId, "Self HUD", assetType = 24, invType = 6, assetId = detachMeItemId),
                MockGrid.MockInventoryItemSpec(UUID(73, 4), cofId, "Outfit Ring", assetType = 24, invType = 6, assetId = detachAllAttachId),
                MockGrid.MockInventoryItemSpec(UUID(73, 5), cofId, "Outfit Pants", assetType = 24, invType = 18, assetId = detachAllPantsId, flags = WearableType.PANTS.code),
                MockGrid.MockInventoryItemSpec(UUID(73, 6), cofId, "Nested Collar", assetType = 24, invType = 6, assetId = detachThisCollarId),
                MockGrid.MockInventoryItemSpec(UUID(73, 7), cofId, "Nested Charm", assetType = 24, invType = 6, assetId = detachThisChildId),
                MockGrid.MockInventoryItemSpec(UUID(73, 8), cofId, "Shirt", assetType = 24, invType = 18, assetId = remoutfitShirtId, flags = WearableType.SHIRT.code),
            )
        }

        grid.start().use {
            val baseHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val remainingCofFetchFailures = java.util.concurrent.atomic.AtomicInteger(0)
            val flakyHttp = object : app.linkpoint.core.net.Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ) = baseHttp.get(url, headers, timeoutMs, maxResponseBytes)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): app.linkpoint.core.net.HttpResponse {
                    if (url.endsWith("/inv") &&
                        body.decodeToString().contains(cofId.toString()) &&
                        remainingCofFetchFailures.getAndUpdate { if (it > 0) it - 1 else 0 } > 0
                    ) {
                        throw java.io.IOException("Simulated transient COF fetch failure")
                    }
                    return baseHttp.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
                }
            }
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    baseHttp,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-unloaded-cof-retry-test"),
                )
                val session = createTestViewerSession(flakyHttp, scope)
                session.inventoryHttpFetchMaxAttempts = 1
                session.inventoryHttpFetchRetryBaseDelayMs = 0L
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                val selfLocalId = session.scene.awaitSceneValue(timeoutMs = 5_000L, what = "self avatar in scene") {
                    it.findByFullId(session.agentId)?.localId
                }
                session.scene.putForTest(SimObject(localId = 701L, fullId = remattachFullId, parentId = selfLocalId, attachmentPoint = 1, attachItemId = remattachItemId))
                session.scene.putForTest(SimObject(localId = 702L, fullId = detachPointFullId, parentId = selfLocalId, attachmentPoint = 6, attachItemId = detachPointItemId))
                session.scene.putForTest(SimObject(localId = 703L, fullId = detachMeFullId, parentId = selfLocalId, attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT, attachItemId = detachMeItemId))
                session.scene.putForTest(SimObject(localId = 704L, fullId = detachThisCollarFullId, parentId = selfLocalId, attachmentPoint = 39, attachItemId = detachThisCollarId))
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, remoutfitShirtId, UUID(72, 8), "Shirt")),
                        WearableType.PANTS to listOf(WornWearable(WearableType.PANTS, detachAllPantsId, UUID(72, 5), "Outfit Pants")),
                    ),
                    syncedFromServer = true,
                )

                fun unloadCofAndArmTransientFailure(failures: Int = 1) {
                    session._inventory.value = session._inventory.value.let { st ->
                        st.copy(loaded = st.loaded - cofId, items = st.items - cofId)
                    }
                    remainingCofFetchFailures.set(failures)
                }

                suspend fun awaitChannel(channel: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on $channel") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == channel }?.second
                }

                suspend fun awaitCofLinkRemoved(targetId: UUID, label: String) {
                    grid.awaitState(timeoutMs = 5_000L, what = "$label removes COF link for $targetId") { g ->
                        if (g.extraFolderItems[cofId].orEmpty().none { it.assetId == targetId }) Unit else null
                    }
                }

                val controllerId = UUID.randomUUID()

                // 1. @remattach:chest=force with unloaded COF failing initial fetch (loads on CofSyncCoordinator retry).
                unloadCofAndArmTransientFailure(failures = 1)
                grid.sendOwnerSay(controllerId, "Collar", "@remattach:chest=force,getattach:chest=7001")
                assertEquals("0", awaitChannel(7001))
                awaitCofLinkRemoved(remattachItemId, "@remattach=force")

                // 2. @detach:right hand=force with unloaded COF failing twice (ensureCurrentOutfitFolderLoaded + first coordinator attempt).
                unloadCofAndArmTransientFailure(failures = 2)
                grid.sendOwnerSay(controllerId, "Collar", "@detach:right hand=force,getattach:right hand=7002")
                assertEquals("0", awaitChannel(7002))
                awaitCofLinkRemoved(detachPointItemId, "@detach=force")

                // 3. @detachme=force with unloaded COF.
                unloadCofAndArmTransientFailure(failures = 1)
                grid.sendOwnerSay(detachMeFullId, "Self HUD", "@detachme=force,getattach:hud top right=7003")
                assertEquals("0", awaitChannel(7003))
                awaitCofLinkRemoved(detachMeItemId, "@detachme=force")

                // 4. @detachall:Outfits=force with unloaded COF (both attachment and wearable links).
                unloadCofAndArmTransientFailure(failures = 1)
                grid.sendOwnerSay(controllerId, "Collar", "@detachall:Outfits=force,getoutfit:pants=7004")
                assertEquals("0", awaitChannel(7004))
                awaitCofLinkRemoved(detachAllAttachId, "@detachall attachment")
                awaitCofLinkRemoved(detachAllPantsId, "@detachall wearable")

                // 5. @detachthis=force and @detachallthis=force with unloaded COF.
                unloadCofAndArmTransientFailure(failures = 1)
                grid.sendOwnerSay(detachThisCollarFullId, "Nested Collar", "@detachthis=force,getattach:neck=7005")
                val _ = awaitChannel(7005)
                awaitCofLinkRemoved(detachThisCollarId, "@detachthis")
                assertTrue(
                    "@detachthis must leave child folder link intact before @detachallthis",
                    grid.extraFolderItems[cofId].orEmpty().any { it.assetId == detachThisChildId },
                )

                unloadCofAndArmTransientFailure(failures = 1)
                grid.sendOwnerSay(detachThisCollarFullId, "Nested Collar", "@detachallthis=force,getattach:neck=7006")
                val _ = awaitChannel(7006)
                awaitCofLinkRemoved(detachThisChildId, "@detachallthis")

                // 6. @remoutfit:shirt=force with unloaded COF failing initial fetch.
                unloadCofAndArmTransientFailure(failures = 1)
                grid.sendOwnerSay(controllerId, "Collar", "@remoutfit:shirt=force,getoutfit:shirt=7007")
                assertEquals("0", awaitChannel(7007))
                awaitCofLinkRemoved(remoutfitShirtId, "@remoutfit")

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `failed COF load during RLVa detach preserves simulator Detached fallback and enqueues deferred removal`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 98)
        val sharedFolderId = UUID(0, 99)
        val chestItemId = UUID(74, 1)
        val sharedAttachId = UUID(74, 2)
        val chestFullId = UUID(75, 1)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(sharedFolderId, rlvRootId, "Gear", typeDefault = -1)
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(chestItemId, MockGrid.INV_ROOT, "Chest Badge", assetType = 6, invType = 6, assetId = UUID(76, 1)),
            )
            extraFolderItems[sharedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(sharedAttachId, sharedFolderId, "Shared Cuff", assetType = 6, invType = 6, assetId = UUID(76, 2)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(77, 1), cofId, "Chest Badge", assetType = 24, invType = 6, assetId = chestItemId),
                MockGrid.MockInventoryItemSpec(UUID(77, 2), cofId, "Shared Cuff", assetType = 24, invType = 6, assetId = sharedAttachId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-failed-cof-fallback-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.regionTransitionAttachmentGraceMs = 1L
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.scene.awaitSceneValue(timeoutMs = 5_000L, what = "initial region transition grace window elapsed") {
                    if (!session.attachmentStateReconciler.hasActiveRegionTransition()) Unit else null
                }
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(sharedFolderId)

                val selfLocalId = session.scene.awaitSceneValue(timeoutMs = 5_000L, what = "self avatar in scene") {
                    it.findByFullId(session.agentId)?.localId
                }
                val chestLocalId = 710L
                session.scene.putForTest(
                    SimObject(localId = chestLocalId, fullId = chestFullId, parentId = selfLocalId, attachmentPoint = 1, attachItemId = chestItemId),
                )
                session.reconcileAttachmentLifecycle()

                // Force COF fetches to fail while COF is unloaded.
                session.inventoryHttpFetchMaxAttempts = 1
                session.inventoryHttpFetchRetryBaseDelayMs = 0L
                grid.failInventoryFetch = true
                val controllerId = UUID.randomUUID()

                grid.sendOwnerSay(controllerId, "Collar", "@detach:chest=force,getattach:chest=7101")
                val reply = grid.awaitState(timeoutMs = 5_000L, what = "reply on 7101") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 7101 }?.second
                }
                assertEquals("0", reply)
                assertTrue(
                    "Server COF link must still exist while COF fetch failed",
                    grid.extraFolderItems[cofId].orEmpty().any { it.assetId == chestItemId },
                )
                // Clear any deferred queue entry so the only path that can delete the COF link below
                // is the simulator Detached fallback (which runs only if consumeOptimisticCofRemoval returns false).
                val _ = session.attachmentStateReconciler.drainDeferredCofRemovals()

                // Re-enable inventory fetches and simulate simulator Detached event (KillObject).
                // Because optimistic COF removal was NOT recorded on failed sync, simulator fallback must delete the COF link.
                grid.failInventoryFetch = false
                val killBody = app.linkpoint.core.net.WireWriter().u8(1).u32(chestLocalId).toByteArray()
                val _ = session.scene.process(app.linkpoint.core.net.Received(Msg.KillObject, killBody))
                assertTrue(
                    "chest object should be removed from scene by KillObject",
                    session.scene.findByFullId(chestFullId) == null,
                )
                assertFalse(
                    "region transition must not be active",
                    session.attachmentStateReconciler.hasActiveRegionTransition(),
                )
                session.reconcileAttachmentLifecycle()
                grid.awaitState(timeoutMs = 5_000L, what = "simulator Detached fallback deletes chest COF link") { g ->
                    if (g.extraFolderItems[cofId].orEmpty().none { it.assetId == chestItemId }) Unit else null
                }

                // Also verify dispatchRlvaSharedDetachLocked does not record optimistic removal on COF failure.
                session._inventory.value = session._inventory.value.let { st ->
                    st.copy(loaded = st.loaded - cofId, items = st.items - cofId)
                }
                grid.failInventoryFetch = true
                grid.sendOwnerSay(controllerId, "Collar", "@detachall:Gear=force,getattach:chest=7102")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on 7102") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 7102 }?.second
                }
                assertFalse(
                    "consumeOptimisticCofRemoval must return false when @detachall COF sync failed",
                    session.attachmentStateReconciler.consumeOptimisticCofRemoval(sharedAttachId),
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `null cofId during reconcileRlvaForceDetachLocked queues deferred removals and flushes when COF becomes available`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val chestItemId = UUID(78, 1)
        val chestFullId = UUID(79, 1)

        // Start with NO Current Outfit folder in the login inventory skeleton so cofId is null.
        val grid = MockGrid().apply {
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(chestItemId, MockGrid.INV_ROOT, "Chest Badge", assetType = 6, invType = 6, assetId = UUID(80, 1)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(81, 1), cofId, "Chest Badge", assetType = 24, invType = 6, assetId = chestItemId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-null-cof-deferral-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                val selfLocalId = session.scene.awaitSceneValue(timeoutMs = 5_000L, what = "self avatar in scene") {
                    it.findByFullId(session.agentId)?.localId
                }
                val chestLocalId = 720L
                session.scene.putForTest(
                    SimObject(localId = chestLocalId, fullId = chestFullId, parentId = selfLocalId, attachmentPoint = 1, attachItemId = chestItemId),
                )

                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@detach:chest=force,getattach:chest=7201")
                val reply = grid.awaitState(timeoutMs = 5_000L, what = "reply on 7201") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 7201 }?.second
                }
                assertEquals("0", reply)
                assertFalse(
                    "consumeOptimisticCofRemoval must return false when cofId was null",
                    session.attachmentStateReconciler.consumeOptimisticCofRemoval(chestItemId),
                )
                assertTrue(
                    "Null cofId during reconcileRlvaForceDetachLocked must queue deferred COF removal",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )

                // Simulator removes the detached object from the scene, then COF becomes available in inventory state.
                val killBody = app.linkpoint.core.net.WireWriter().u8(1).u32(chestLocalId).toByteArray()
                val _ = session.scene.process(app.linkpoint.core.net.Received(Msg.KillObject, killBody))
                val cofFolder = app.linkpoint.core.model.InventoryFolder(
                    id = cofId,
                    parentId = MockGrid.INV_ROOT,
                    name = "Current Outfit",
                    typeDefault = 46,
                    version = 1,
                )
                session._inventory.value = session._inventory.value.let { st ->
                    st.copy(folders = st.folders + (cofId to cofFolder))
                }
                session.flushDeferredCofRemovals()
                grid.awaitState(timeoutMs = 5_000L, what = "deferred COF removal flushed after COF became available") { g ->
                    if (g.extraFolderItems[cofId].orEmpty().none { it.assetId == chestItemId }) Unit else null
                }

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `failing COF load during remoutfit and detachall skips SSA UpdateAvatarAppearance while preserving non-SSA AgentSetAppearance`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 100)
        val outfitsFolderId = UUID(0, 101)
        val shirtItemId = UUID(82, 1)
        val pantsItemId = UUID(82, 2)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(outfitsFolderId, rlvRootId, "Outfits", typeDefault = -1)
            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(shirtItemId, MockGrid.INV_ROOT, "Shirt", assetType = 5, invType = 18, assetId = UUID(83, 1), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[outfitsFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(pantsItemId, outfitsFolderId, "Pants", assetType = 5, invType = 18, assetId = UUID(83, 2), flags = WearableType.PANTS.code),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(84, 1), cofId, "Shirt", assetType = 24, invType = 18, assetId = shirtItemId, flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(UUID(84, 2), cofId, "Pants", assetType = 24, invType = 18, assetId = pantsItemId, flags = WearableType.PANTS.code),
            )
        }

        grid.start().use {
            val baseHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val ssaBakePosts = java.util.concurrent.atomic.AtomicInteger(0)
            val ssaHttp = object : app.linkpoint.core.net.Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ) = baseHttp.get(url, headers, timeoutMs, maxResponseBytes)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): app.linkpoint.core.net.HttpResponse {
                    if (url.endsWith("/update-appearance")) {
                        val _ = ssaBakePosts.incrementAndGet()
                        val reply = app.linkpoint.core.llsd.Llsd.toXml(mapOf("success" to true, "cof_version" to 1)).toByteArray()
                        return app.linkpoint.core.net.HttpResponse(200, reply)
                    }
                    val resp = baseHttp.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    if (url.contains("/seed") && resp.status == 200) {
                        val parsed = app.linkpoint.core.llsd.Llsd.parseXml(resp.body) as? Map<*, *>
                        if (parsed != null) {
                            val augmented = LinkedHashMap<String, Any>()
                            for ((k, v) in parsed) {
                                if (k is String && v != null) augmented[k] = v
                            }
                            augmented["UpdateAvatarAppearance"] = "http://127.0.0.1/update-appearance"
                            return app.linkpoint.core.net.HttpResponse(200, app.linkpoint.core.llsd.Llsd.toXml(augmented).toByteArray())
                        }
                    }
                    return resp
                }
            }

            // Part 1: SSA-enabled grid — failing COF load must NOT trigger UpdateAvatarAppearance.
            val ssaScope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    baseHttp,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-ssa-no-rebake-test"),
                )
                val session = createTestViewerSession(ssaHttp, ssaScope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val _ = session.appearanceBakeCoordinator.regionConfig.awaitState(timeoutMs = 4_000L, what = "SSA enabled") {
                    it.isSsaEnabled
                }
                assertTrue("Expected SSA to be enabled", session.appearanceBakeCoordinator.isSsaEnabled)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(outfitsFolderId)

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID(83, 1), "Shirt")),
                        WearableType.PANTS to listOf(WornWearable(WearableType.PANTS, pantsItemId, UUID(83, 2), "Pants")),
                    ),
                    syncedFromServer = true,
                )

                grid.failInventoryFetch = true
                val ssaBefore = ssaBakePosts.get()
                val controllerId = UUID.randomUUID()

                grid.sendOwnerSay(controllerId, "Collar", "@remoutfit:shirt=force,getoutfit:shirt=7301")
                val shirtReply = grid.awaitState(timeoutMs = 5_000L, what = "reply on 7301") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 7301 }?.second
                }
                assertEquals("0", shirtReply)
                assertTrue(session.wornWearables.value[WearableType.SHIRT].isNullOrEmpty())

                grid.sendOwnerSay(controllerId, "Collar", "@detachall:Outfits=force,getoutfit:pants=7302")
                val pantsReply = grid.awaitState(timeoutMs = 5_000L, what = "reply on 7302") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 7302 }?.second
                }
                assertEquals("0", pantsReply)
                assertTrue(session.wornWearables.value[WearableType.PANTS].isNullOrEmpty())

                delay(400)
                assertEquals(
                    "SSA UpdateAvatarAppearance must not run when COF fails to load during @remoutfit/@detachall",
                    ssaBefore,
                    ssaBakePosts.get(),
                )

                session.logout()
            } finally {
                ssaScope.cancel()
            }

            // Part 2: Non-SSA grid — failing COF load must still preserve legacy AgentSetAppearance sync.
            val legacyScope = liveIoTestScope()
            try {
                grid.failInventoryFetch = false
                val login = LoginClient.login(
                    baseHttp,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-legacy-sync-test"),
                )
                val session = createTestViewerSession(baseHttp, legacyScope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                assertFalse("Expected non-SSA grid", session.appearanceBakeCoordinator.isSsaEnabled)
                session.setRlvaEnabled(true)
                session.inventoryHttpFetchMaxAttempts = 1
                session.inventoryHttpFetchRetryBaseDelayMs = 0L
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = session.agentId,
                    textureEntryBytes = app.linkpoint.core.scene.TextureEntry(
                        app.linkpoint.core.scene.FaceAppearance(UUID.randomUUID(), floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        emptyMap(),
                    ).serialize(),
                    visualParams = app.linkpoint.core.scene.VisualParams.defaultParams(),
                    appearanceVersion = 1,
                    cofVersion = 1,
                )
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID(83, 1), "Shirt")),
                    ),
                    syncedFromServer = true,
                )

                grid.failInventoryFetch = true
                val legacyBefore = grid.packetsReceived.count { it == Msg.AgentSetAppearance }
                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@remoutfit:shirt=force,getoutfit:shirt=7303")
                val shirtReply = grid.awaitState(timeoutMs = 5_000L, what = "reply on 7303") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == 7303 }?.second
                }
                assertEquals("0", shirtReply)
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "legacy AgentSetAppearance on non-SSA grid") { g ->
                    g.packetsReceived.count { it == Msg.AgentSetAppearance }.takeIf { it > legacyBefore }
                }

                session.logout()
            } finally {
                legacyScope.cancel()
            }
        }
    }

    @Test
    fun `shared detach and detachall preserve remoutfit-locked wearables and COF links while removing unlocked wearables and attachments`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 110)
        val outfitsFolderId = UUID(0, 111)
        val extraFolderId = UUID(0, 112)
        val lockedOnlyFolderId = UUID(0, 113)

        val lockedShirtId = UUID(85, 1)
        val unlockedPantsId = UUID(85, 2)
        val unlockedPantsSharedLinkId = UUID(85, 3)
        val unlockedRingId = UUID(85, 4)
        val lockedGlovesId = UUID(85, 5)
        val unlockedSocksId = UUID(85, 6)
        val unlockedBraceletId = UUID(85, 7)
        val lockedOnlyShirtLinkId = UUID(85, 8)
        val unwornLockedShirtId = UUID(85, 9)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(outfitsFolderId, rlvRootId, "Outfits", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(extraFolderId, outfitsFolderId, "Extra", typeDefault = -1)
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(lockedOnlyFolderId, rlvRootId, "LockedOnly", typeDefault = -1)

            extraFolderItems[MockGrid.INV_ROOT] = listOf(
                MockGrid.MockInventoryItemSpec(unlockedPantsId, MockGrid.INV_ROOT, "Unlocked Pants", assetType = 5, invType = 18, assetId = UUID(86, 2), flags = WearableType.PANTS.code),
            )
            extraFolderItems[outfitsFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedShirtId, outfitsFolderId, "Locked Shirt", assetType = 5, invType = 18, assetId = UUID(86, 1), flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(unlockedPantsSharedLinkId, outfitsFolderId, "Unlocked Pants", assetType = 24, invType = 18, assetId = unlockedPantsId, flags = WearableType.PANTS.code),
                MockGrid.MockInventoryItemSpec(unlockedRingId, outfitsFolderId, "Unlocked Ring", assetType = 6, invType = 6, assetId = UUID(86, 4)),
            )
            extraFolderItems[extraFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedGlovesId, extraFolderId, "Locked Gloves", assetType = 5, invType = 18, assetId = UUID(86, 5), flags = WearableType.GLOVES.code),
                MockGrid.MockInventoryItemSpec(unlockedSocksId, extraFolderId, "Unlocked Socks", assetType = 5, invType = 18, assetId = UUID(86, 6), flags = WearableType.SOCKS.code),
                MockGrid.MockInventoryItemSpec(unlockedBraceletId, extraFolderId, "Unlocked Bracelet", assetType = 6, invType = 6, assetId = UUID(86, 7)),
            )
            extraFolderItems[lockedOnlyFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedOnlyShirtLinkId, lockedOnlyFolderId, "Locked Shirt", assetType = 24, invType = 18, assetId = lockedShirtId, flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(unwornLockedShirtId, lockedOnlyFolderId, "Unworn Locked Shirt", assetType = 5, invType = 18, assetId = UUID(86, 9), flags = WearableType.SHIRT.code),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(87, 1), cofId, "Locked Shirt", assetType = 24, invType = 18, assetId = lockedShirtId, flags = WearableType.SHIRT.code),
                // COF link references the shared-folder link alias rather than the worn target itemId to verify alias expansion.
                MockGrid.MockInventoryItemSpec(UUID(87, 2), cofId, "Unlocked Pants", assetType = 24, invType = 18, assetId = unlockedPantsSharedLinkId, flags = WearableType.PANTS.code),
                MockGrid.MockInventoryItemSpec(UUID(87, 3), cofId, "Unlocked Ring", assetType = 24, invType = 6, assetId = unlockedRingId),
                MockGrid.MockInventoryItemSpec(UUID(87, 4), cofId, "Locked Gloves", assetType = 24, invType = 18, assetId = lockedGlovesId, flags = WearableType.GLOVES.code),
                MockGrid.MockInventoryItemSpec(UUID(87, 5), cofId, "Unlocked Socks", assetType = 24, invType = 18, assetId = unlockedSocksId, flags = WearableType.SOCKS.code),
                MockGrid.MockInventoryItemSpec(UUID(87, 6), cofId, "Unlocked Bracelet", assetType = 24, invType = 6, assetId = unlockedBraceletId),
                MockGrid.MockInventoryItemSpec(UUID(87, 7), cofId, "Unworn Locked Shirt", assetType = 24, invType = 18, assetId = unwornLockedShirtId, flags = WearableType.SHIRT.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-shared-detach-locked-cof-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, lockedShirtId, UUID(86, 1), "Locked Shirt")),
                        WearableType.PANTS to listOf(WornWearable(WearableType.PANTS, unlockedPantsId, UUID(86, 2), "Unlocked Pants")),
                        WearableType.GLOVES to listOf(WornWearable(WearableType.GLOVES, lockedGlovesId, UUID(86, 5), "Locked Gloves")),
                        WearableType.SOCKS to listOf(WornWearable(WearableType.SOCKS, unlockedSocksId, UUID(86, 6), "Unlocked Socks")),
                    ),
                    syncedFromServer = true,
                )

                suspend fun awaitChannel(channel: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on $channel") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == channel }?.second
                }

                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@remoutfit:shirt=n,remoutfit:gloves=n")
                val _ = session.rlvaRestrictions.awaitState(timeoutMs = 3_000L, what = "shirt and gloves remoutfit locks active") {
                    !session.rlva.canRemoveOutfitLayer("shirt") && !session.rlva.canRemoveOutfitLayer("gloves")
                }

                // 1. Non-recursive @detach:Outfits=force removes unlocked pants (via link alias) and ring,
                // while preserving @remoutfit-locked shirt (worn state + COF link) and child folder items.
                grid.sendOwnerSay(controllerId, "Collar", "@detach:Outfits=force,getoutfit:shirt=7401,getoutfit:pants=7402")
                assertEquals("1", awaitChannel(7401))
                assertEquals("0", awaitChannel(7402))
                assertEquals(listOf(lockedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertTrue(session.wornWearables.value[WearableType.PANTS].isNullOrEmpty())
                assertEquals(listOf(lockedGlovesId), session.wornWearables.value[WearableType.GLOVES]?.map { it.itemId })
                assertEquals(listOf(unlockedSocksId), session.wornWearables.value[WearableType.SOCKS]?.map { it.itemId })
                val cofTargetsAfterDetach = grid.extraFolderItems[cofId].orEmpty().map { it.assetId }.toSet()
                assertTrue("Locked shirt COF link must remain after @detach:Outfits=force", lockedShirtId in cofTargetsAfterDetach)
                assertFalse("Unlocked pants alias COF link must be removed after @detach:Outfits=force", unlockedPantsSharedLinkId in cofTargetsAfterDetach)
                assertFalse("Unlocked ring COF link must be removed after @detach:Outfits=force", unlockedRingId in cofTargetsAfterDetach)
                assertTrue("Child folder gloves COF link must remain after non-recursive @detach", lockedGlovesId in cofTargetsAfterDetach)
                assertTrue("Child folder socks COF link must remain after non-recursive @detach", unlockedSocksId in cofTargetsAfterDetach)
                assertTrue("Child folder bracelet COF link must remain after non-recursive @detach", unlockedBraceletId in cofTargetsAfterDetach)

                // 2. Recursive @detachall:Outfits=force removes unlocked socks and bracelet in child folder,
                // while preserving @remoutfit-locked shirt and gloves (worn state + COF links).
                grid.sendOwnerSay(controllerId, "Collar", "@detachall:Outfits=force,getoutfit:gloves=7403,getoutfit:socks=7404")
                assertEquals("1", awaitChannel(7403))
                assertEquals("0", awaitChannel(7404))
                assertEquals(listOf(lockedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertEquals(listOf(lockedGlovesId), session.wornWearables.value[WearableType.GLOVES]?.map { it.itemId })
                assertTrue(session.wornWearables.value[WearableType.SOCKS].isNullOrEmpty())
                val cofTargetsAfterDetachAll = grid.extraFolderItems[cofId].orEmpty().map { it.assetId }.toSet()
                assertTrue("Locked shirt COF link must remain after @detachall:Outfits=force", lockedShirtId in cofTargetsAfterDetachAll)
                assertTrue("Locked gloves COF link must remain after @detachall:Outfits=force", lockedGlovesId in cofTargetsAfterDetachAll)
                assertFalse("Unlocked socks COF link must be removed after @detachall:Outfits=force", unlockedSocksId in cofTargetsAfterDetachAll)
                assertFalse("Unlocked bracelet COF link must be removed after @detachall:Outfits=force", unlockedBraceletId in cofTargetsAfterDetachAll)

                // 3. Folder containing only @remoutfit-locked wearables (worn link + unworn item) must skip
                // wearable transmit and preserve all locked COF links.
                val wearingBeforeLockedOnly = grid.packetsReceived.count { it == Msg.AgentIsNowWearing }
                grid.sendOwnerSay(controllerId, "Collar", "@detach:LockedOnly=force,detachall:LockedOnly=force,getoutfit:shirt=7405")
                assertEquals("1", awaitChannel(7405))
                assertEquals(wearingBeforeLockedOnly, grid.packetsReceived.count { it == Msg.AgentIsNowWearing })
                val cofTargetsAfterLockedOnly = grid.extraFolderItems[cofId].orEmpty().map { it.assetId }.toSet()
                assertTrue("Locked shirt COF link must remain after LockedOnly detach", lockedShirtId in cofTargetsAfterLockedOnly)
                assertTrue("Unworn locked shirt COF link must remain after LockedOnly detach", unwornLockedShirtId in cofTargetsAfterLockedOnly)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
