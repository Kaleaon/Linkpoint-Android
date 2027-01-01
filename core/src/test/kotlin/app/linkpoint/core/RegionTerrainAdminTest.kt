package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.TerrainRawXferException
import app.linkpoint.core.net.TerrainRawXferFailure
import app.linkpoint.core.net.TerrainRawXferManager
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class RegionTerrainAdminTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun capsWantedIncludesModifyRegion() {
        assertTrue("ModifyRegion" in Caps.WANTED)
    }

    @Test
    fun initiateDownloadDecodesLow403Payload() {
        val agentId = UUID.randomUUID()
        val body = WireWriter()
            .uuid(agentId)
            .str1("sim_terrain_123.raw")
            .str1("aurelia.raw")
            .toByteArray()

        val decoded = Messages.parse(Msg.InitiateDownload, body) as Incoming.InitiateDownload
        assertEquals(403, Msg.InitiateDownload and 0xFFFF)
        assertEquals(agentId, decoded.agentId)
        assertEquals("sim_terrain_123.raw", decoded.simFilename)
        assertEquals("aurelia.raw", decoded.viewerFilename)
    }

    @Test
    fun estateTerrainCommandsAndModifyRegionSerializeCorrectly(): Unit = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val eqQueue = ScriptedEventQueue()
        val postedCapBodies = CopyOnWriteArrayList<Pair<String, String>>()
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

                else -> {
                    postedCapBodies += url to String(body, Charsets.UTF_8)
                    val okReply = Llsd.toXml(mapOf("success" to true))
                    HttpResponse(200, okReply.toByteArray(Charsets.UTF_8))
                }
            }
        }
        val session = createTestViewerSession(
            http = fakeHttp,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY) // Verify Locale.US dot formatting even under comma locale
            val sessionId = UUID.randomUUID()
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 12345,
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

            // 1. texturedetail + textureheights + texturecommit
            val texIds = List(4) { UUID.randomUUID() }
            val starts = floatArrayOf(10.5f, 12.25f, 8.0f, 15.75f)
            val ranges = floatArrayOf(40.0f, -5.0f, 35.5f, 50.0f) // negative range should clamp to 0.00
            sim.packets.clear()
            session.applyRegionTerrainTexturesAndHeights(texIds, starts, ranges)

            val (_, detailBody) = sim.awaitPacketMatching(what = "texturedetail") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "texturedetail"
            }
            val detailMsg = Messages.parse(Msg.EstateOwnerMessage, detailBody) as Incoming.EstateOwnerMessage
            assertEquals(
                listOf(
                    "0 ${texIds[0]}",
                    "1 ${texIds[1]}",
                    "2 ${texIds[2]}",
                    "3 ${texIds[3]}",
                ),
                detailMsg.params,
            )

            val (_, heightsBody) = sim.awaitPacketMatching(what = "textureheights") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "textureheights"
            }
            val heightsMsg = Messages.parse(Msg.EstateOwnerMessage, heightsBody) as Incoming.EstateOwnerMessage
            assertEquals(
                listOf(
                    "0 10.50 40.00",
                    "1 12.25 0.00",
                    "2 8.00 35.50",
                    "3 15.75 50.00",
                ),
                heightsMsg.params,
            )

            val (_, commitBody) = sim.awaitPacketMatching(what = "texturecommit") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "texturecommit"
            }
            val commitMsg = Messages.parse(Msg.EstateOwnerMessage, commitBody) as Incoming.EstateOwnerMessage
            assertEquals(emptyList<String>(), commitMsg.params)

            // 2. 9-parameter setregionterrain preserving sun settings and clamping bounds
            session.setRegionForTest(
                RegionInfo(
                    name = "Aurelia",
                    access = 21,
                    handle = 1L,
                    simOwner = sim.agent,
                    isEstateManager = true,
                    regionFlags = RegionFlags.SUN_FIXED,
                    useEstateSun = false,
                    sunHour = 14.5f,
                ),
            )
            session.dispatchMessageForTest(
                Received(
                    Msg.EstateOwnerMessage,
                    Messages.estateOwnerMessage(
                        sim.agent,
                        sessionId,
                        "estateupdateinfo",
                        listOf("Aurelia Estate", sim.agent.toString(), "42", RegionFlags.SUN_FIXED.toString(), "18432"), // 18.0f * 1024
                    ).body,
                ),
            )
            sim.packets.clear()
            session.setRegionTerrain(
                waterHeight = 150.0f, // clamps to 100.00
                terrainRaiseLimit = 200.0f, // clamps to 100.00
                terrainLowerLimit = -250.0f, // clamps to -100.00
            )
            val (_, terrainBody) = sim.awaitPacketMatching(what = "setregionterrain") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "setregionterrain"
            }
            val terrainMsg = Messages.parse(Msg.EstateOwnerMessage, terrainBody) as Incoming.EstateOwnerMessage
            assertEquals(9, terrainMsg.params.size)
            assertEquals(
                listOf("100.00", "100.00", "-100.00", "N", "Y", "14.50", "N", "Y", "18.00"),
                terrainMsg.params,
            )

            // 3. Bake terrain
            sim.packets.clear()
            session.bakeRegionTerrain()
            val (_, bakeBody) = sim.awaitPacketMatching(what = "terrain bake") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "terrain"
            }
            val bakeMsg = Messages.parse(Msg.EstateOwnerMessage, bakeBody) as Incoming.EstateOwnerMessage
            assertEquals(listOf("bake"), bakeMsg.params)

            // 4. ModifyRegion PBR materials capability
            assertTrue(session.hasModifyRegionCapability())
            val matIds = listOf(UUID.randomUUID(), null, UUID.randomUUID(), UUID.randomUUID())
            val transforms = listOf(
                TextureTransform(offsetU = 0.25f, offsetV = -0.5f, scaleU = 2.0f, scaleV = 3.0f, rotation = 1.57f),
                TextureTransform(),
                TextureTransform(scaleU = 4.0f, scaleV = 4.0f),
                TextureTransform(offsetU = 0.1f, offsetV = 0.2f),
            )
            assertTrue(session.setRegionTerrainMaterials(matIds, transforms))
            assertEquals(1, postedCapBodies.size)
            assertEquals("https://cap.test/modify-region", postedCapBodies[0].first)
            val capMap = Llsd.parseXml(postedCapBodies[0].second.toByteArray()).asLlsdMap()!!
            val sentIds = capMap["terrain_material_ids"].asLlsdList()!!
            assertEquals(4, sentIds.size)
            assertEquals(matIds[0], sentIds[0])
            assertEquals(Messages.NULL_UUID, sentIds[1])
            val sentXfs = capMap["terrain_material_transforms"].asLlsdList()!!
            assertEquals(4, sentXfs.size)
            val xf0 = sentXfs[0].asLlsdMap()!!
            assertEquals(listOf(2.0, 3.0), xf0["scale"].asLlsdList())
            assertEquals(listOf(0.25, -0.5), xf0["offset"].asLlsdList())
            assertEquals(1.57, (xf0["rotation"] as Double), 1e-4)

            // 5. Fallback cleanly when ModifyRegion capability is unavailable
            session.setCapabilitiesForTest(emptyMap())
            assertFalse(session.hasModifyRegionCapability())
            assertFalse(session.setRegionTerrainMaterials(matIds, transforms))
        } finally {
            Locale.setDefault(originalLocale)
            eqQueue.close()
            scope.cancel()
            dispatcher.close()
            sim.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun terrainRawXferManagerDownloadsAndUploadsAndValidatesSize() = runTest {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val sentPackets = CopyOnWriteArrayList<Outgoing>()
        val packetSent = TestSignal()
        val manager = TerrainRawXferManager(
            scope = scope,
            sendPacket = {
                sentPackets += it
                packetSent.signal()
            },
            transferTimeoutMs = 5_000L,
            xferRetryIntervalMs = 200L,
            xferMaxRetries = 2,
        )
        try {
            // 1. Reject invalid RAW upload sizes before sending any packet
            assertFalse(TerrainRawXferManager.isValidRawTerrainSize(0))
            assertFalse(TerrainRawXferManager.isValidRawTerrainSize(1024))
            assertTrue(TerrainRawXferManager.isValidRawTerrainSize(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES))

            var uploadRequestSent = false
            val badUpload = runCatching {
                manager.uploadRawTerrain(
                    filename = "bad.raw",
                    payload = ByteArray(100),
                    sendEstateUploadRequest = { uploadRequestSent = true },
                )
            }
            assertTrue(badUpload.isFailure)
            val invalidSizeErr = badUpload.exceptionOrNull() as? TerrainRawXferException
            assertEquals(
                TerrainRawXferFailure.InvalidFileSize(
                    actualBytes = 100,
                    expectedBytes = TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES,
                ),
                invalidSizeErr?.failure,
            )
            assertFalse(uploadRequestSent)

            // 2. Download RAW terrain via InitiateDownload + SendXferPacket
            val expectedDownloadBytes = ByteArray(2500) { (it % 251).toByte() }
            val downloadProgress = CopyOnWriteArrayList<Float>()
            val requestedDownloadNameDeferred = CompletableDeferred<String>()
            val dlJob = async {
                manager.downloadRawTerrain(
                    filename = "My Region!.raw",
                    sendEstateDownloadRequest = { val _ = requestedDownloadNameDeferred.complete(it) },
                    onProgress = { downloadProgress += it },
                )
            }
            val requestedDownloadName = requestedDownloadNameDeferred.await()
            assertEquals("My_Region_.raw", requestedDownloadName)

            assertTrue(
                manager.onInitiateDownload(
                    Incoming.InitiateDownload(
                        agentId = UUID.randomUUID(),
                        simFilename = "/tmp/sim_out.raw",
                        viewerFilename = requestedDownloadName,
                    ),
                ),
            )
            // Wait for RequestXfer packet
            val reqPkt = packetSent.awaitValue(what = "RequestXfer packet") {
                sentPackets.firstOrNull { it.id == Msg.RequestXfer }
            }
            val parsedReq = Messages.parse(Msg.RequestXfer, reqPkt.body) as Incoming.RequestXfer
            assertEquals("/tmp/sim_out.raw", parsedReq.filename)
            assertEquals(Messages.XFER_FILE_PATH_NONE, parsedReq.filePath)

            // Stream 3 chunks (packet 0 has S32 total size prefix)
            val pkt0Data = WireWriter().s32(expectedDownloadBytes.size).bytes(expectedDownloadBytes.copyOfRange(0, 1000)).toByteArray()
            assertTrue(manager.onSendXferPacket(Incoming.SendXferPacket(parsedReq.xferId, 0L, pkt0Data)))
            assertTrue(manager.onSendXferPacket(Incoming.SendXferPacket(parsedReq.xferId, 1L, expectedDownloadBytes.copyOfRange(1000, 2000))))
            assertTrue(
                manager.onSendXferPacket(
                    Incoming.SendXferPacket(
                        parsedReq.xferId,
                        2L or Messages.XFER_EOF_FLAG,
                        expectedDownloadBytes.copyOfRange(2000, 2500),
                    ),
                ),
            )

            val downloaded = dlJob.await()
            assertArrayEquals(expectedDownloadBytes, downloaded)
            assertTrue(downloadProgress.isNotEmpty())
            assertEquals(1f, downloadProgress.last(), 1e-4f)
            assertEquals(3, sentPackets.count { it.id == Msg.ConfirmXferPacket })

            // 3. Upload valid 851,968-byte RAW terrain via RequestXfer + SendXferPacket/ConfirmXferPacket
            sentPackets.clear()
            val uploadPayload = ByteArray(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES) { (it * 7 % 256).toByte() }
            val requestedUploadNameDeferred = CompletableDeferred<String>()
            val ulJob = async {
                manager.uploadRawTerrain(
                    filename = "upload_region.raw",
                    payload = uploadPayload,
                    sendEstateUploadRequest = { val _ = requestedUploadNameDeferred.complete(it) },
                )
            }
            val requestedUploadName = requestedUploadNameDeferred.await()
            assertEquals("upload_region.raw", requestedUploadName)

            val uploadXferId = 987654321L
            assertTrue(
                manager.onRequestXfer(
                    Incoming.RequestXfer(
                        xferId = uploadXferId,
                        filename = "upload_region.raw",
                        filePath = Messages.XFER_FILE_PATH_NONE,
                        deleteOnCompletion = true,
                        useBigPackets = true, // 4096-byte chunks -> 208 packets
                        vFileId = Messages.NULL_UUID,
                        vFileType = -1,
                    ),
                ),
            )

            // Confirm every SendXferPacket as it arrives
            val expectedPackets = (uploadPayload.size + TerrainRawXferManager.BIG_XFER_CHUNK_BYTES - 1) /
                TerrainRawXferManager.BIG_XFER_CHUNK_BYTES
            var confirmedCount = 0
            while (confirmedCount < expectedPackets) {
                packetSent.awaitCondition(what = "SendXferPacket #${confirmedCount + 1}") {
                    sentPackets.size > confirmedCount || ulJob.isCompleted
                }
                while (confirmedCount < sentPackets.size) {
                    val out = sentPackets[confirmedCount]
                    confirmedCount++
                    if (out.id == Msg.SendXferPacket) {
                        val parsed = Messages.parse(Msg.SendXferPacket, out.body) as Incoming.SendXferPacket
                        assertEquals(uploadXferId, parsed.xferId)
                        assertTrue(manager.onConfirmXferPacket(Incoming.ConfirmXferPacket(uploadXferId, parsed.packetNum.toLong())))
                    }
                }
            }
            ulJob.await()
            assertEquals(expectedPackets, sentPackets.count { it.id == Msg.SendXferPacket })
        } finally {
            manager.cancelAll()
            scope.cancel()
        }
    }

    @Test
    fun terrainRawXferManagerEmitsTypedFailuresForAbortTruncatedOversizedAndDisconnect() = runTest {
        var nextRequestXfer: CompletableDeferred<Incoming.RequestXfer>? = null
        val manager = TerrainRawXferManager(
            scope = backgroundScope,
            sendPacket = { out ->
                if (out.id == Msg.RequestXfer) {
                    val parsed = Messages.parse(Msg.RequestXfer, out.body) as Incoming.RequestXfer
                    val _ = nextRequestXfer?.complete(parsed)
                }
            },
            transferTimeoutMs = 5_000L,
            xferRetryIntervalMs = 50L,
            xferMaxRetries = 1,
        )
        try {
            // 1. Truncated packet 0
            val truncName = CompletableDeferred<String>()
            nextRequestXfer = CompletableDeferred()
            val truncJob = async {
                runCatching {
                    manager.downloadRawTerrain("trunc.raw", sendEstateDownloadRequest = { val _ = truncName.complete(it) })
                }
            }
            assertTrue(manager.onInitiateDownload(Incoming.InitiateDownload(UUID.randomUUID(), "/tmp/trunc.raw", truncName.await())))
            val truncReq = nextRequestXfer.await()
            assertTrue(manager.onSendXferPacket(Incoming.SendXferPacket(truncReq.xferId, 0L, byteArrayOf(1, 2))))
            val truncErr = truncJob.await().exceptionOrNull() as? TerrainRawXferException
            assertEquals(TerrainRawXferFailure.TruncatedHeaderPacket, truncErr?.failure)

            // 2. Oversized declared download
            val overName = CompletableDeferred<String>()
            nextRequestXfer = CompletableDeferred()
            val overJob = async {
                runCatching {
                    manager.downloadRawTerrain("over.raw", sendEstateDownloadRequest = { val _ = overName.complete(it) })
                }
            }
            assertTrue(manager.onInitiateDownload(Incoming.InitiateDownload(UUID.randomUUID(), "/tmp/over.raw", overName.await())))
            val overReq = nextRequestXfer.await()
            val tooBig = TerrainRawXferManager.MAX_RAW_DOWNLOAD_BYTES + 1
            assertTrue(manager.onSendXferPacket(Incoming.SendXferPacket(overReq.xferId, 0L, WireWriter().s32(tooBig).toByteArray())))
            val overErr = overJob.await().exceptionOrNull() as? TerrainRawXferException
            assertEquals(
                TerrainRawXferFailure.DownloadSizeExceeded(
                    declaredBytes = tooBig,
                    maxBytes = TerrainRawXferManager.MAX_RAW_DOWNLOAD_BYTES,
                ),
                overErr?.failure,
            )

            // 3. Simulator abort on download
            val abortDlName = CompletableDeferred<String>()
            nextRequestXfer = CompletableDeferred()
            val abortDlJob = async {
                runCatching {
                    manager.downloadRawTerrain("abort.raw", sendEstateDownloadRequest = { val _ = abortDlName.complete(it) })
                }
            }
            assertTrue(manager.onInitiateDownload(Incoming.InitiateDownload(UUID.randomUUID(), "/tmp/abort.raw", abortDlName.await())))
            val abortDlReq = nextRequestXfer.await()
            assertTrue(manager.onAbortXfer(Incoming.AbortXfer(abortDlReq.xferId, -42)))
            val abortDlErr = abortDlJob.await().exceptionOrNull() as? TerrainRawXferException
            assertEquals(TerrainRawXferFailure.SimulatorAbortedDownload(abortCode = -42), abortDlErr?.failure)

            // 4. Simulator abort on upload
            val abortUlName = CompletableDeferred<String>()
            val abortUlJob = async {
                runCatching {
                    manager.uploadRawTerrain(
                        filename = "abort_ul.raw",
                        payload = ByteArray(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES),
                        sendEstateUploadRequest = { val _ = abortUlName.complete(it) },
                    )
                }
            }
            assertEquals("abort_ul.raw", abortUlName.await())
            val abortUlXferId = 555_001L
            assertTrue(
                manager.onRequestXfer(
                    Incoming.RequestXfer(
                        xferId = abortUlXferId,
                        filename = "abort_ul.raw",
                        filePath = Messages.XFER_FILE_PATH_NONE,
                        deleteOnCompletion = true,
                        useBigPackets = false,
                        vFileId = Messages.NULL_UUID,
                        vFileType = -1,
                    ),
                ),
            )
            assertTrue(manager.onAbortXfer(Incoming.AbortXfer(abortUlXferId, -7)))
            val abortUlErr = abortUlJob.await().exceptionOrNull() as? TerrainRawXferException
            assertEquals(TerrainRawXferFailure.SimulatorAbortedUpload(abortCode = -7), abortUlErr?.failure)

            // 5. Session disconnect via cancelAll
            val discName = CompletableDeferred<String>()
            val discJob = async {
                runCatching {
                    manager.downloadRawTerrain("disc.raw", sendEstateDownloadRequest = { val _ = discName.complete(it) })
                }
            }
            val _ = discName.await()
            manager.cancelAll()
            val discErr = discJob.await().exceptionOrNull() as? TerrainRawXferException
            assertEquals(TerrainRawXferFailure.SessionDisconnected, discErr?.failure)
        } finally {
            manager.cancelAll()
        }
    }

    @Test
    fun regionTerrainMutationsBlockUnderRlvaWhileDownloadRemainsAllowed(): Unit = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val eqQueue = ScriptedEventQueue()
        val postedCapUrls = CopyOnWriteArrayList<String>()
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

                else -> {
                    postedCapUrls += url
                    HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray(Charsets.UTF_8))
                }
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
                    circuitCode = 12347,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    regionX = 256000,
                    regionY = 256000,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Terrain",
                    lastName = "Admin",
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.capabilities.awaitState(what = "ModifyRegion cap") { "ModifyRegion" in it }
            val _ = session.region.awaitState(what = "initial FakeSim RegionHandshake") { it?.name == sim.regionName }

            val controllerId = UUID.randomUUID()
            val texIds = List(4) { UUID.randomUUID() }
            val starts = floatArrayOf(10f, 12f, 14f, 16f)
            val ranges = floatArrayOf(40f, 40f, 40f, 40f)
            val matIds = listOf(UUID.randomUUID(), null, UUID.randomUUID(), UUID.randomUUID())
            val transforms = List(4) { TextureTransform() }
            val validRaw = ByteArray(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES)

            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@editworld=n")

            sim.packets.clear()
            postedCapUrls.clear()
            val noticesBefore = notices.value.size

            // Composite call must emit only one error notice and send zero packets.
            session.applyRegionTerrainTexturesAndHeights(texIds, starts, ranges)
            val afterComposite = notices.awaitState(what = "composite RLVa edit notice") {
                it.drop(noticesBefore).filterIsInstance<ViewerNotice.Error>().isNotEmpty()
            }
            assertEquals(
                listOf(SessionNoticeReason.RlvaEditRestricted),
                afterComposite.drop(noticesBefore).filterIsInstance<ViewerNotice.Error>().mapNotNull { it.typedReason },
            )

            session.setRegionTerrain(22f, 5f, -5f)
            assertFalse(session.setRegionTerrainMaterials(matIds, transforms))
            assertTrue(session.uploadRawTerrain("blocked.raw", validRaw).isFailure)

            val afterAll = notices.awaitState(what = "4 blocked RLVa edit notices") {
                it.drop(noticesBefore).filterIsInstance<ViewerNotice.Error>().size >= 4
            }
            assertTrue(
                sim.packets.none { (id, body) ->
                    id == Msg.EstateOwnerMessage &&
                        (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method in setOf(
                            "texturedetail",
                            "textureheights",
                            "texturecommit",
                            "setregionterrain",
                            "terrain",
                        )
                },
            )
            assertTrue(postedCapUrls.isEmpty())
            assertEquals(
                4,
                afterAll.drop(noticesBefore)
                    .filterIsInstance<ViewerNotice.Error>()
                    .count { it.typedReason == SessionNoticeReason.RlvaEditRestricted },
            )

            // Read-only downloadRawTerrain remains allowed under @edit=n.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,edit=n")
            val dlJob = async(dispatcher) { session.downloadRawTerrain("ro_backup.raw") }
            val _ = sim.awaitPacketMatching(what = "terrain download filename under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("download filename", "ro_backup.raw")
                    } == true
            }
            val expectedBytes = ByteArray(256) { (it % 199).toByte() }
            val initDownload = WireWriter()
                .uuid(sim.agent)
                .str1("sim_ro_backup.raw")
                .str1("ro_backup.raw")
                .toByteArray()
            session.dispatchMessageForTest(Received(Msg.InitiateDownload, initDownload))
            val (_, reqXferBody) = sim.awaitPacketMatching(what = "RequestXfer for ro_backup.raw") { (id, _) ->
                id == Msg.RequestXfer
            }
            val reqXfer = Messages.parse(Msg.RequestXfer, reqXferBody) as Incoming.RequestXfer
            val pkt0 = Messages.sendXferPacket(reqXfer.xferId, 0, expectedBytes, isLast = true, totalSizePrefix = expectedBytes.size)
            session.dispatchMessageForTest(Received(Msg.SendXferPacket, pkt0.body))
            val dlResult = dlJob.await()
            assertTrue(dlResult.isSuccess)
            assertArrayEquals(expectedBytes, dlResult.getOrThrow())

            // Clearing RLVa restores ModifyRegion and setRegionTerrain immediately.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
            sim.packets.clear()
            assertTrue(session.setRegionTerrainMaterials(matIds, transforms))
            assertEquals(listOf("https://cap.test/modify-region"), postedCapUrls.toList())
            session.setRegionTerrain(22f, 5f, -5f)
            val _ = sim.awaitPacketMatching(what = "setregionterrain after @clear") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "setregionterrain"
            }
        } finally {
            session.logout()
            eqQueue.close()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }
}
