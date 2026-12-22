package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.EstateSettingsState
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.Received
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
import org.junit.Test
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class RegionTerrainAdminTest {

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
}
