package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelBoundaryOpResult
import app.linkpoint.core.model.ParcelExperiencesState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelPurchaseSubmissionResult
import app.linkpoint.core.model.ParcelSelectionBounds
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
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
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
                    assertFalse(
                        session.terraformLandSelection(
                            action = TerraformAction.FLATTEN,
                            bounds = ParcelSelectionBounds(16f, 16f, 48f, 48f),
                        ),
                    )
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
                    assertEquals("All 6 blocked land edit operations must emit $expectedReason", 6, emittedReasons.size)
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
                assertTrue(
                    session.terraformLandSelection(
                        action = TerraformAction.FLATTEN,
                        bounds = ParcelSelectionBounds(16f, 16f, 48f, 48f),
                    ),
                )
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
    fun `region terrain mutations, estate object returns, and direct sendEstateOwnerMessage block under RLVa locks with single notice per action, keep read-only allowed, and succeed when disabled or cleared`() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val eqQueue = ScriptedEventQueue()
        val modifyRegionPosts = CopyOnWriteArrayList<String>()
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
                "https://cap.test/seed" -> {
                    val xml = Llsd.toXml(
                        linkedMapOf(
                            "EventQueueGet" to "https://cap.test/eq",
                            "ModifyRegion" to "https://cap.test/modify-region",
                        ),
                    )
                    HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
                }

                "https://cap.test/eq" -> eqQueue.pollResponse()

                "https://cap.test/modify-region" -> {
                    modifyRegionPosts += url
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
        val noticeScope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val notices = session.notices.recordIn(noticeScope)
        try {
            val sessionId = UUID.randomUUID()
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 9001,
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

            val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000099")
            val targetId = UUID.fromString("cccccccc-0000-4000-8000-000000000088")
            val texIds = List(4) { UUID.randomUUID() }
            val starts = floatArrayOf(10f, 12f, 14f, 16f)
            val ranges = floatArrayOf(40f, 40f, 40f, 40f)
            val matIds = List<UUID?>(4) { UUID.randomUUID() }
            val transforms = List(4) { TextureTransform() }
            val validRaw = ByteArray(ViewerSession.TERRAIN_RAW_SIZE_BYTES)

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
                modifyRegionPosts.clear()
                val noticesBefore = notices.value.size

                session.setTerrainDetailTextures(texIds)
                session.setTerrainElevationRanges(starts, ranges)
                session.commitTerrainTextures()
                session.bakeTerrain()
                session.uploadTerrainRaw(validRaw, "blocked_impl.raw")
                session.applyRegionTerrainTexturesAndHeights(texIds, starts, ranges)
                session.setRegionTerrainTextures(texIds)
                session.setRegionTerrainHeights(starts, ranges)
                session.setRegionTerrain(20f, 4f, -4f)
                assertFalse(session.setRegionTerrainMaterials(matIds, transforms))
                assertTrue(session.uploadRawTerrain("blocked_internal.raw", validRaw).isFailure)
                session.returnEstateObjects(targetId, scriptedOnly = false, othersLandOnly = false, allEstateRegions = false)
                session.returnEstateObjects(targetId, scriptedOnly = false, othersLandOnly = false, allEstateRegions = true)
                session.sendEstateOwnerMessage("texturedetail", listOf("0 ${texIds[0]}"))
                session.sendEstateOwnerMessage("textureheights", listOf("0 10.00 40.00"))
                session.sendEstateOwnerMessage("texturecommit", emptyList())
                session.sendEstateOwnerMessage("setregionterrain", listOf("20.00"))
                session.sendEstateOwnerMessage("terrain", listOf("bake"))
                session.sendEstateOwnerMessage("terrain", listOf("upload filename", "direct.raw"))
                session.sendEstateOwnerMessage("estateobjectreturn", listOf("2", targetId.toString()))

                val _ = notices.awaitState(what = "20 blocked RLVa notices under $command") {
                    it.size >= noticesBefore + 20
                }
                yield()
                val forbiddenPackets = sim.packets.filter { (id, _) ->
                    id == Msg.EstateOwnerMessage || id == Msg.SimWideDeletes
                }
                assertTrue("Expected zero terrain/estate packets under $command, got $forbiddenPackets", forbiddenPackets.isEmpty())
                assertTrue("Expected zero ModifyRegion HTTP requests under $command", modifyRegionPosts.isEmpty())

                val emittedReasons = notices.value.drop(noticesBefore)
                    .filterIsInstance<ViewerNotice.Error>()
                    .mapNotNull { it.typedReason }
                assertEquals("Expected exactly 20 notices (1 per action, including composite) under $command", 20, emittedReasons.size)
                assertTrue(emittedReasons.all { it == expectedReason })
            }

            // Under @edit=n, read-only RAW terrain downloads and unrelated estate queries remain allowed.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,edit=n")
            sim.packets.clear()
            session.sendEstateOwnerMessage("getinfo")
            val _ = sim.awaitPacketMatching(what = "unrelated getinfo EstateOwnerMessage under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "getinfo"
            }

            sim.packets.clear()
            val dlImplJob = async(dispatcher) {
                runCatching { session.downloadTerrainRaw("allowed_impl.raw") }
            }
            val _ = sim.awaitPacketMatching(what = "downloadTerrainRaw under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("download filename", "allowed_impl.raw")
                    } == true
            }
            dlImplJob.cancel()

            sim.packets.clear()
            val dlInternalJob = async(dispatcher) {
                session.downloadRawTerrain("allowed_internal.raw")
            }
            val _ = sim.awaitPacketMatching(what = "downloadRawTerrain under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("download filename", "allowed_internal.raw")
                    } == true
            }
            dlInternalJob.cancel()

            // Disabling RLVa immediately restores terrain mutations and estate returns without a relog.
            session.setRlvaEnabled(false)
            sim.packets.clear()
            modifyRegionPosts.clear()
            session.setRegionTerrain(20f, 4f, -4f)
            assertTrue(session.setRegionTerrainMaterials(matIds, transforms))
            session.returnEstateObjects(targetId, scriptedOnly = false, othersLandOnly = false, allEstateRegions = false)
            val _ = sim.awaitPacketMatching(what = "setregionterrain with RLVa disabled") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "setregionterrain"
            }
            val _ = sim.awaitPacket(Msg.SimWideDeletes)
            assertEquals(1, modifyRegionPosts.size)

            // Re-enabling RLVa and clearing restrictions restores composite terrain and estate-wide returns.
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
            sim.packets.clear()
            session.applyRegionTerrainTexturesAndHeights(texIds, starts, ranges)
            session.returnEstateObjects(targetId, scriptedOnly = false, othersLandOnly = false, allEstateRegions = true)
            val _ = sim.awaitPacketMatching(what = "texturecommit after @clear") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "texturecommit"
            }
            val _ = sim.awaitPacketMatching(what = "estateobjectreturn after @clear") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "estateobjectreturn"
            }
        } finally {
            session.logout()
            eqQueue.close()
            noticeScope.cancel()
            scope.cancel()
            dispatcher.close()
            sim.close()
        }
    }

    @Test
    fun `all ten parcel mutation handlers block under edit and interact locks with zero packets or HTTP requests, keep read-only queries allowed, and succeed after clear`() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val eqQueue = ScriptedEventQueue()
        val parcelPropsCapPosts = CopyOnWriteArrayList<String>()
        val parcelPropsCapPosted = CompletableDeferred<Unit>()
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
                "https://cap.test/seed" -> {
                    val xml = Llsd.toXml(
                        linkedMapOf(
                            "EventQueueGet" to "https://cap.test/eq",
                            "ParcelPropertiesUpdate" to "https://cap.test/parcel-properties-update",
                        ),
                    )
                    HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
                }

                "https://cap.test/eq" -> eqQueue.pollResponse()

                "https://cap.test/parcel-properties-update" -> {
                    parcelPropsCapPosts += url
                    val _ = parcelPropsCapPosted.complete(Unit)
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
        val noticeScope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val notices = session.notices.recordIn(noticeScope)
        try {
            val sessionId = UUID.randomUUID()
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 9002,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    regionX = 256000,
                    regionY = 256000,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Parcel",
                    lastName = "Owner",
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.capabilities.awaitState(what = "ParcelPropertiesUpdate cap") { "ParcelPropertiesUpdate" in it }
            val _ = session.region.awaitState(what = "initial FakeSim RegionHandshake") { it?.name == sim.regionName }

            val groupId = UUID.fromString("dddddddd-0000-4000-8000-000000000021")
            val residentId = UUID.fromString("eeeeeeee-0000-4000-8000-000000000022")
            val experienceId = UUID.fromString("ffffffff-0000-4000-8000-000000000023")
            session._parcel.value = ParcelInfo(
                localId = 33,
                name = "Owned Meadow",
                description = "Test parcel",
                areaSqm = 1024,
                ownerId = sim.agent,
                maxPrims = 350,
                totalPrims = 12,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.ALLOW_TERRAFORM,
            )
            session._parcelExperiences.value = ParcelExperiencesState(
                parcelLocalId = 33,
                capabilitiesAvailable = true,
            )

            assertTrue(session.canManageParcel())
            assertEquals(null, session.rlvaLandEditBlockReason())

            val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000033")
            session.setRlvaEnabled(true)

            val lockCases = listOf(
                "@edit=n" to SessionNoticeReason.RlvaEditRestricted,
                "@edit_sec=n" to SessionNoticeReason.RlvaEditRestricted,
                "@editworld=n" to SessionNoticeReason.RlvaEditRestricted,
                "@editworld_sec=n" to SessionNoticeReason.RlvaEditRestricted,
                "@interact=n" to SessionNoticeReason.RlvaInteractRestricted,
            )

            val forbiddenMutationMsgs = setOf(
                Msg.ParcelSetOtherCleanTime,
                Msg.ParcelPropertiesUpdate,
                Msg.ParcelAccessListUpdate,
                Msg.ParcelReclaim,
                Msg.ParcelRelease,
                Msg.ParcelDeedToGroup,
                Msg.ParcelDivide,
                Msg.ParcelJoin,
            )

            for ((command, expectedReason) in lockCases) {
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val _ = session.rlva.processCommand(controllerId, "Collar", command)
                assertTrue("canManageParcel must remain true under $command", session.canManageParcel())
                assertEquals(expectedReason, session.rlvaLandEditBlockReason())

                sim.packets.clear()
                parcelPropsCapPosts.clear()
                val noticesBefore = notices.value.size

                assertFalse(session.setParcelAutoReturn(1))
                assertFalse(session.setParcelForSale(forSale = true, salePrice = 500))
                assertFalse(session.updateParcelAccessList(isBanList = false, entries = listOf(ParcelAccessEntry(residentId))))
                assertFalse(session.updateParcelExperienceList(blocked = false, experienceIds = listOf(experienceId)))
                assertFalse(
                    session.updateParcelProperties(
                        name = "Blocked Rename",
                        description = "Test parcel",
                        musicUrl = "",
                        mediaUrl = "",
                        parcelFlags = ParcelFlags.ALLOW_TERRAFORM,
                    ),
                )
                session.reclaimCurrentParcel()
                assertFalse(session.abandonCurrentParcel())
                session.deedCurrentParcelToGroup(groupId)
                assertEquals(
                    ParcelBoundaryOpResult.BlockedByRlva(expectedReason),
                    session.divideParcel(0f, 0f, 16f, 16f),
                )
                assertEquals(
                    ParcelBoundaryOpResult.BlockedByRlva(expectedReason),
                    session.joinParcel(0f, 0f, 32f, 32f),
                )

                val _ = notices.awaitState(what = "10 blocked parcel mutation notices under $command") {
                    it.size >= noticesBefore + 10
                }
                yield()
                val sentForbidden = sim.packets.filter { (id, _) -> id in forbiddenMutationMsgs }
                assertTrue("Expected zero parcel mutation UDP packets under $command, got $sentForbidden", sentForbidden.isEmpty())
                assertTrue("Expected zero ParcelPropertiesUpdate HTTP requests under $command", parcelPropsCapPosts.isEmpty())

                val emittedReasons = notices.value.drop(noticesBefore)
                    .filterIsInstance<ViewerNotice.Error>()
                    .mapNotNull { it.typedReason }
                assertEquals("Expected exactly 10 RLVa notices under $command", 10, emittedReasons.size)
                assertTrue(emittedReasons.all { it == expectedReason })
            }

            // Read-only parcel queries remain allowed while @edit=n is active.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,edit=n")
            sim.packets.clear()
            assertTrue(session.requestParcelProperties(0f, 0f, 16f, 16f))
            session.requestParcelAccessLists()
            session.requestParcelExperienceLists()
            session.requestParcelObjectOwners()
            session.requestParcelDwell()
            val _ = sim.awaitPacket(Msg.ParcelPropertiesRequest)
            val _ = sim.awaitPacket(Msg.ParcelAccessListRequest)
            val _ = sim.awaitPacket(Msg.ParcelObjectOwnersRequest)
            val _ = sim.awaitPacket(Msg.ParcelDwellRequest)

            // Clearing RLVa allows all ten parcel mutation handlers to transmit their protocol messages.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
            assertEquals(null, session.rlvaLandEditBlockReason())
            sim.packets.clear()
            parcelPropsCapPosts.clear()

            assertTrue(session.setParcelAutoReturn(5))
            assertTrue(session.setParcelForSale(forSale = true, salePrice = 500))
            assertTrue(session.updateParcelAccessList(isBanList = false, entries = listOf(ParcelAccessEntry(residentId))))
            assertTrue(session.updateParcelExperienceList(blocked = false, experienceIds = listOf(experienceId)))
            assertTrue(
                session.updateParcelProperties(
                    name = "Cleared Rename",
                    description = "Test parcel",
                    musicUrl = "",
                    mediaUrl = "",
                    parcelFlags = ParcelFlags.ALLOW_TERRAFORM,
                ),
            )
            session.reclaimCurrentParcel()
            assertTrue(session.abandonCurrentParcel())
            session.deedCurrentParcelToGroup(groupId)
            assertEquals(
                ParcelBoundaryOpResult.Sent(ParcelSelectionBounds(0f, 0f, 16f, 16f)),
                session.divideParcel(0f, 0f, 16f, 16f),
            )
            assertEquals(
                ParcelBoundaryOpResult.Sent(ParcelSelectionBounds(0f, 0f, 32f, 32f)),
                session.joinParcel(0f, 0f, 32f, 32f),
            )

            val _ = sim.awaitPacket(Msg.ParcelSetOtherCleanTime)
            val _ = sim.awaitPacket(Msg.ParcelPropertiesUpdate)
            val _ = sim.awaitPacket(Msg.ParcelAccessListUpdate)
            val _ = sim.awaitPacket(Msg.ParcelReclaim)
            val _ = sim.awaitPacket(Msg.ParcelRelease)
            val _ = sim.awaitPacket(Msg.ParcelDeedToGroup)
            val _ = sim.awaitPacket(Msg.ParcelDivide)
            val _ = sim.awaitPacket(Msg.ParcelJoin)
            // Wait for the async HTTP ParcelPropertiesUpdate capability POST.
            withTimeout(5_000L) {
                parcelPropsCapPosted.await()
            }
            assertEquals(1, parcelPropsCapPosts.size)
        } finally {
            session.logout()
            eqQueue.close()
            noticeScope.cancel()
            scope.cancel()
            dispatcher.close()
            sim.close()
        }
    }
}
