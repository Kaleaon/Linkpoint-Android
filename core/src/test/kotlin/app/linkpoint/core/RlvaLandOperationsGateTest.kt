package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelPurchaseSubmissionResult
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class RlvaLandOperationsGateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `parcel buy and parcel pass purchase block under buy, pay, and interact locks with zero packets or payment notices, then succeed after clear`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-land-buy-test"),
                )
                session.connect(login)
                val _ = session.balance.awaitState(what = "initial balance") { it == 1234 }
                val _ = session.parcel.awaitState(what = "initial parcel") { it != null }

                val parcelOwnerId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
                session._parcel.value = ParcelInfo(
                    localId = 17,
                    name = "Emerald Cove",
                    description = "For sale parcel with passes",
                    areaSqm = 1024,
                    ownerId = parcelOwnerId,
                    maxPrims = 350,
                    totalPrims = 12,
                    musicUrl = "",
                    mediaUrl = "",
                    parcelFlags = ParcelFlags.FOR_SALE or ParcelFlags.USE_PASS_LIST,
                    salePrice = 500,
                    passPrice = 50,
                    passHours = 2f,
                )
                session._estateCovenant.value = EstateCovenantInfo(
                    covenantId = Messages.NULL_UUID,
                    timestamp = 0L,
                    estateName = "Mock Estate",
                    estateOwnerId = parcelOwnerId,
                )

                val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000010")
                session.setRlvaEnabled(true)

                val lockCases = listOf(
                    "@buy=n" to SessionNoticeReason.RlvaBuyRestricted,
                    "@pay=n" to SessionNoticeReason.RlvaPayRestricted,
                    "@interact=n" to SessionNoticeReason.RlvaInteractRestricted,
                )

                for ((command, expectedReason) in lockCases) {
                    val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                    val _ = session.rlva.processCommand(controllerId, "Collar", command)
                    assertEquals(expectedReason, session.rlvaLandPurchaseBlockReason())

                    val packetsBefore = grid.packetsReceived.size
                    val noticesBefore = notices.value.size
                    val paymentsBefore = session.paymentNotices.value.size

                    val buyRes = session.buyCurrentParcel(covenantLoaded = true, covenantAccepted = true)
                    assertEquals(ParcelPurchaseSubmissionResult.BlockedByRlva(expectedReason), buyRes)

                    val passRes = session.buyParcelPass()
                    assertEquals(ParcelPurchaseSubmissionResult.BlockedByRlva(expectedReason), passRes)

                    yield()
                    val forbiddenPackets = grid.packetsReceived.drop(packetsBefore).filter {
                        it == Msg.ParcelBuy || it == Msg.ParcelBuyPass || it == Msg.MoneyBalanceRequest
                    }
                    assertTrue("Expected zero land purchase packets for $command, got $forbiddenPackets", forbiddenPackets.isEmpty())
                    assertEquals("Expected zero PaymentNotice entries for $command", paymentsBefore, session.paymentNotices.value.size)

                    val emittedReasons = notices.value.drop(noticesBefore)
                        .filterIsInstance<ViewerNotice.Error>()
                        .mapNotNull { it.typedReason }
                    assertEquals(listOf(expectedReason, expectedReason), emittedReasons)
                }

                // Clearing RLVa unlocks both parcel buy and parcel pass purchase.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertEquals(null, session.rlvaLandPurchaseBlockReason())

                val packetsBeforeClear = grid.packetsReceived.size
                val buyAfterClear = session.buyCurrentParcel(covenantLoaded = true, covenantAccepted = true)
                assertTrue("Expected Sent after @clear, got $buyAfterClear", buyAfterClear is ParcelPurchaseSubmissionResult.Sent)
                val passAfterClear = session.buyParcelPass()
                assertTrue("Expected Sent after @clear, got $passAfterClear", passAfterClear is ParcelPurchaseSubmissionResult.Sent)

                grid.awaitCondition(what = "ParcelBuy and ParcelBuyPass packets after @clear") { g ->
                    val sent = g.packetsReceived.drop(packetsBeforeClear)
                    sent.any { it == Msg.ParcelBuy } && sent.any { it == Msg.ParcelBuyPass }
                }
                val sentAfterClear = grid.packetsReceived.drop(packetsBeforeClear)
                assertTrue("Expected ParcelBuy after @clear", sentAfterClear.any { it == Msg.ParcelBuy })
                assertTrue("Expected ParcelBuyPass after @clear", sentAfterClear.any { it == Msg.ParcelBuyPass })
                assertEquals(2, session.paymentNotices.value.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `terraform, undoTerraform, returnParcelObjects, and returnLandStatTask block under edit and interact locks with zero packets, then succeed after clear`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-land-edit-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                val pillarId = pillar.fullId!!
                val _ = session.parcel.awaitState(what = "initial parcel") { it != null }
                val remoteTaskId = UUID.fromString("cccccccc-0000-4000-8000-000000000099")

                session._parcel.value = ParcelInfo(
                    localId = 21,
                    name = "Builder Sandbox",
                    description = "Owned parcel",
                    areaSqm = 2048,
                    ownerId = session.selfId,
                    maxPrims = 700,
                    totalPrims = 10,
                    musicUrl = "",
                    mediaUrl = "",
                    parcelFlags = ParcelFlags.ALLOW_TERRAFORM,
                )
                session._region.value = RegionInfo(
                    name = "Mock Region",
                    access = 21,
                    handle = 0L,
                )

                assertTrue(session.canManageParcel())
                assertTrue(session.canTerraformCurrentParcel())

                val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000011")
                session.setRlvaEnabled(true)

                val lockCases = listOf(
                    "@edit=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@edit_sec=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@editworld=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@editworld_sec=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@interact=n" to SessionNoticeReason.RlvaInteractRestricted,
                )

                for ((command, expectedReason) in lockCases) {
                    val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                    val _ = session.rlva.processCommand(controllerId, "Collar", command)

                    // canManageParcel stays focused on simulator ownership/group authority while canTerraformCurrentParcel blocks.
                    assertTrue("canManageParcel must remain true for read-only parcel inspection", session.canManageParcel())
                    assertFalse("canTerraformCurrentParcel must be false under $command", session.canTerraformCurrentParcel())

                    val packetsBefore = grid.packetsReceived.size
                    val noticesBefore = notices.value.size

                    assertFalse(session.terraformLand(TerraformAction.RAISE))
                    session.undoTerraform()
                    assertFalse(session.returnParcelObjects(returnType = 8L))
                    assertFalse(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                    assertFalse(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))

                    yield()
                    val forbiddenPackets = grid.packetsReceived.drop(packetsBefore).filter {
                        it == Msg.ModifyLand ||
                            it == Msg.UndoLand ||
                            it == Msg.ParcelReturnObjects ||
                            it == Msg.DeRezObject
                    }
                    assertTrue("Expected zero land edit/return packets for $command, got $forbiddenPackets", forbiddenPackets.isEmpty())

                    val emittedReasons = notices.value.drop(noticesBefore)
                        .filterIsInstance<ViewerNotice.Error>()
                        .mapNotNull { it.typedReason }
                    assertEquals("All 5 blocked land edit operations must emit $expectedReason", 5, emittedReasons.size)
                    assertTrue(emittedReasons.all { it == expectedReason })
                }

                // @editworld_sec=n rejects cross-controller @edit:<uuid>=add and permits same-controller @edit:<uuid>=add.
                val otherControllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000012")
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,editworld_sec=n")
                val _ = session.rlva.processCommand(otherControllerId, "RelayB", "@edit:$remoteTaskId=add,edit:$pillarId=add")
                val packetsBeforeSecExempt = grid.packetsReceived.size
                assertFalse(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertFalse(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))
                yield()
                assertTrue(
                    grid.packetsReceived.drop(packetsBeforeSecExempt).none {
                        it == Msg.ParcelReturnObjects || it == Msg.DeRezObject
                    },
                )
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit:$remoteTaskId=add,edit:$pillarId=add")
                val packetsBeforeSecAllow = grid.packetsReceived.size
                assertTrue(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertTrue(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))
                grid.awaitCondition(what = "land stat return packets after same-controller @edit:<uuid>=add under @editworld_sec=n") { g ->
                    val sent = g.packetsReceived.drop(packetsBeforeSecAllow)
                    sent.any { it == Msg.ParcelReturnObjects } && sent.any { it == Msg.DeRezObject }
                }

                // Per-object @editobj:<uuid>=n blocks only that estate task while leaving unrelated operations allowed.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val _ = session.rlva.processCommand(otherControllerId, "RelayB", "@clear")
                val _ = session.rlva.processCommand(controllerId, "Collar", "@editobj:$remoteTaskId=n,editobj:$pillarId=n")
                val packetsBeforeObjLock = grid.packetsReceived.size
                assertFalse(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertFalse(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))
                yield()
                assertTrue(
                    grid.packetsReceived.drop(packetsBeforeObjLock).none {
                        it == Msg.ParcelReturnObjects || it == Msg.DeRezObject
                    },
                )

                // Clearing RLVa allows every land edit and object return operation to transmit its packet.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertTrue(session.canTerraformCurrentParcel())

                val packetsBeforeClear = grid.packetsReceived.size
                assertTrue(session.terraformLand(TerraformAction.RAISE))
                session.undoTerraform()
                assertTrue(session.returnParcelObjects(returnType = 8L))
                assertTrue(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertTrue(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))

                grid.awaitCondition(what = "land edit and return packets after @clear") { g ->
                    val sent = g.packetsReceived.drop(packetsBeforeClear)
                    sent.any { it == Msg.ModifyLand } &&
                        sent.any { it == Msg.UndoLand } &&
                        sent.count { it == Msg.ParcelReturnObjects } >= 2 &&
                        sent.any { it == Msg.DeRezObject }
                }
                val sentAfterClear = grid.packetsReceived.drop(packetsBeforeClear)
                assertTrue("Expected ModifyLand after @clear", sentAfterClear.any { it == Msg.ModifyLand })
                assertTrue("Expected UndoLand after @clear", sentAfterClear.any { it == Msg.UndoLand })
                assertTrue("Expected ParcelReturnObjects after @clear", sentAfterClear.count { it == Msg.ParcelReturnObjects } >= 2)
                assertTrue("Expected DeRezObject after @clear", sentAfterClear.any { it == Msg.DeRezObject })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `region terrain, estate return, and direct estate owner terrain RPCs block under edit, editworld, and interact locks with single notice and recover after disable or clear`() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val eqQueue = ScriptedEventQueue()
        val postedModifyRegionBodies = CopyOnWriteArrayList<String>()
        val fakeHttp = object : Http {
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
                "https://cap.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        linkedMapOf(
                            "EventQueueGet" to "https://cap.test/eq",
                            "ModifyRegion" to "https://cap.test/modify-region",
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                "https://cap.test/eq" -> eqQueue.pollResponse()

                "https://cap.test/modify-region" -> {
                    postedModifyRegionBodies += String(body, Charsets.UTF_8)
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(
            http = fakeHttp,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val notices = session.notices.recordIn(scope)
        try {
            val sessionId = UUID.randomUUID()
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 12346,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    regionX = 256000,
                    regionY = 256000,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Estate",
                    lastName = "Owner",
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.capabilities.awaitState(what = "ModifyRegion cap") { "ModifyRegion" in it }
            val _ = session.region.awaitState(what = "initial FakeSim RegionHandshake") { it?.name == sim.regionName }

            val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000021")
            val targetId = UUID.fromString("cccccccc-0000-4000-8000-000000000022")
            val texIds = List(4) { UUID.randomUUID() }
            val starts = floatArrayOf(10f, 12f, 14f, 16f)
            val ranges = floatArrayOf(30f, 32f, 34f, 36f)
            val matIds = listOf(UUID.randomUUID(), null, UUID.randomUUID(), UUID.randomUUID())
            val transforms = List(4) { TextureTransform() }
            val validRaw = ByteArray(ViewerSession.TERRAIN_RAW_SIZE_BYTES) { (it and 0xFF).toByte() }

            session.setRlvaEnabled(true)

            val lockCases = listOf(
                "@edit=n" to SessionNoticeReason.RlvaEditRestricted,
                "@editworld=n" to SessionNoticeReason.RlvaEditRestricted,
                "@interact=n" to SessionNoticeReason.RlvaInteractRestricted,
            )

            for ((command, expectedReason) in lockCases) {
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val _ = session.rlva.processCommand(controllerId, "Collar", command)
                sim.packets.clear()
                postedModifyRegionBodies.clear()
                val noticesBefore = notices.value.size

                // LandEstateTerrainHandler methods (6)
                session.setTerrainDetailTextures(texIds)
                session.setTerrainElevationRanges(starts, ranges)
                session.commitTerrainTextures()
                session.bakeTerrain()
                session.uploadTerrainRaw(validRaw, "blocked_legacy.raw")
                session.applyRegionTerrainTexturesAndHeights(texIds, starts, ranges)

                // TerrainHandler methods (5)
                session.setRegionTerrainTextures(texIds)
                session.setRegionTerrainHeights(starts, ranges)
                session.setRegionTerrain(20f, 4f, -4f)
                assertFalse(session.setRegionTerrainMaterials(matIds, transforms))
                val uploadRes = session.uploadRawTerrain("blocked_mgr.raw", validRaw)
                assertTrue("uploadRawTerrain must fail under $command", uploadRes.isFailure)

                // EstateHandler returnEstateObjects (2: SimWideDeletes + estateobjectreturn)
                session.returnEstateObjects(targetId = targetId, allEstateRegions = false)
                session.returnEstateObjects(targetId = targetId, allEstateRegions = true)

                // Direct sendEstateOwnerMessage calls for guarded methods (7)
                session.sendEstateOwnerMessage("texturedetail", listOf("0 ${texIds[0]}"))
                session.sendEstateOwnerMessage("textureheights", listOf("0 10.00 40.00"))
                session.sendEstateOwnerMessage("texturecommit", emptyList())
                session.sendEstateOwnerMessage("setregionterrain", listOf("20.00"))
                session.sendEstateOwnerMessage("estateobjectreturn", listOf("2", targetId.toString()))
                session.sendEstateOwnerMessage("terrain", listOf("bake"))
                session.sendEstateOwnerMessage("terrain", listOf("upload filename", "direct.raw"))

                val recorded = notices.awaitState(what = "20 blocked RLVa notices under $command") {
                    it.drop(noticesBefore).filterIsInstance<ViewerNotice.Error>().size >= 20
                }
                yield()
                val forbiddenPackets = sim.packets.filter { (id, body) ->
                    id == Msg.SimWideDeletes || id == Msg.SendXferPacket || (
                        id == Msg.EstateOwnerMessage &&
                            (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method in setOf(
                                "texturedetail",
                                "textureheights",
                                "texturecommit",
                                "setregionterrain",
                                "estateobjectreturn",
                                "terrain",
                            )
                        )
                }
                assertTrue(
                    "Expected zero terrain/return packets under $command, got ${forbiddenPackets.map { it.first }}",
                    forbiddenPackets.isEmpty(),
                )
                assertTrue(
                    "Expected zero ModifyRegion HTTP requests under $command",
                    postedModifyRegionBodies.isEmpty(),
                )

                val emittedReasons = recorded.drop(noticesBefore)
                    .filterIsInstance<ViewerNotice.Error>()
                    .mapNotNull { it.typedReason }
                assertEquals(
                    "Expected exactly 20 single-notice emissions (1 per blocked action) under $command",
                    20,
                    emittedReasons.size,
                )
                assertTrue(emittedReasons.all { it == expectedReason })
            }

            // Read-only downloadTerrainRaw and unrelated estate commands remain allowed under @edit=n
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
            val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=n")
            sim.packets.clear()
            session.sendEstateOwnerMessage("getinfo")
            val _ = sim.awaitPacketMatching(what = "EstateOwnerMessage getinfo under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "getinfo"
            }

            val expectedDownload = ByteArray(512) { (it % 251).toByte() }
            val dlJob = async(dispatcher) { session.downloadTerrainRaw("allowed_download.raw") }
            val _ = sim.awaitPacketMatching(what = "EstateOwnerMessage terrain download under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("download filename", "allowed_download.raw")
                    } == true
            }
            val initDownloadBody = WireWriter()
                .uuid(sim.agent)
                .str1("sim_allowed_download.raw")
                .str1("allowed_download.raw")
                .toByteArray()
            session.dispatchMessageForTest(Received(Msg.InitiateDownload, initDownloadBody))
            val (_, reqXferBody) = sim.awaitPacketMatching(what = "RequestXfer for allowed RAW download") { (id, _) ->
                id == Msg.RequestXfer
            }
            val reqXfer = Messages.parse(Msg.RequestXfer, reqXferBody) as Incoming.RequestXfer
            val pkt0 = Messages.sendXferPacket(reqXfer.xferId, 0, expectedDownload, isLast = true, totalSizePrefix = expectedDownload.size)
            session.dispatchMessageForTest(Received(Msg.SendXferPacket, pkt0.body))
            assertArrayEquals(expectedDownload, dlJob.await())

            // Disabling RLVa immediately restores terrain & estate return operations without relog
            session.setRlvaEnabled(false)
            sim.packets.clear()
            postedModifyRegionBodies.clear()
            session.bakeTerrain()
            session.returnEstateObjects(targetId = targetId, allEstateRegions = false)
            assertTrue(session.setRegionTerrainMaterials(matIds, transforms))
            val _ = sim.awaitPacketMatching(what = "terrain bake after RLVa disabled") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("bake")
                    } == true
            }
            val _ = sim.awaitPacket(Msg.SimWideDeletes)
            assertEquals(1, postedModifyRegionBodies.size)
        } finally {
            session.logout()
            eqQueue.close()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }
}
