package app.linkpoint.core

import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryCreationKind
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshUploadEncoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class AssetUploadFlowTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private suspend fun awaitStartupBalanceRequest(sim: FakeSim): Int = sim.awaitState(
        what = "startup MoneyBalanceRequest received",
    ) { fakeSim ->
        fakeSim.distinctBalanceRequestCount.takeIf { it > 0 }
    }

    private suspend fun awaitBalanceRefresh(sim: FakeSim, baseline: Int) {
        val _ = sim.awaitState(what = "new logical MoneyBalanceRequest received") { fakeSim ->
            fakeSim.distinctBalanceRequestCount.takeIf { it > baseline }
        }
    }

    // A fresh UUID name lookup goes through the same real circuit FIFO after
    // the upload. Wait for that exact wire message at the simulator before
    // counting balance requests, rather than sampling the receiver too early.
    private suspend fun awaitUploadWireMarker(session: ViewerSession, sim: FakeSim) {
        val marker = UUID.randomUUID()
        session.requestNames(listOf(marker))
        val _ = sim.awaitState(what = "post-upload UUIDNameRequest marker") { fakeSim ->
            fakeSim.receivedPackets.firstOrNull { (id, body) ->
                if (id != Msg.UUIDNameRequest) {
                    false
                } else {
                    val reader = WireReader(body)
                    List(reader.u8()) { reader.uuid() }.contains(marker)
                }
            }
        }
    }

    private fun buildGridMesh(cells: Int = 8): MeshUploadEncoder.ParsedModel {
        val vertsPerSide = cells + 1
        val positions = FloatArray(vertsPerSide * vertsPerSide * 3)
        val normals = FloatArray(vertsPerSide * vertsPerSide * 3)
        val uvs = FloatArray(vertsPerSide * vertsPerSide * 2)
        for (y in 0 until vertsPerSide) {
            for (x in 0 until vertsPerSide) {
                val i = y * vertsPerSide + x
                positions[i * 3] = x.toFloat() / cells
                positions[i * 3 + 1] = y.toFloat() / cells
                positions[i * 3 + 2] = kotlin.math.sin((x + y) * 0.5f) * 0.25f
                normals[i * 3 + 2] = 1f
                uvs[i * 2] = x.toFloat() / cells
                uvs[i * 2 + 1] = y.toFloat() / cells
            }
        }
        val indices = IntArray(cells * cells * 6)
        var cursor = 0
        for (y in 0 until cells) {
            for (x in 0 until cells) {
                val a = y * vertsPerSide + x
                val b = a + 1
                val c = a + vertsPerSide
                val d = c + 1
                indices[cursor++] = a
                indices[cursor++] = b
                indices[cursor++] = d
                indices[cursor++] = a
                indices[cursor++] = d
                indices[cursor++] = c
            }
        }
        return MeshUploadEncoder.ParsedModel(
            name = "TestGrid",
            submeshes = listOf(MeshUploadEncoder.SubmeshInput("GridFace", positions, normals, uvs, indices)),
        )
    }

    @Test
    fun meshUploadEncoderGeneratesAllFourLodsAndPhysicsConvexHull() {
        val model = buildGridMesh(cells = 10)
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)

        assertEquals(200, pkg.highTriangles)
        assertTrue("medium LOD should decimate (${pkg.mediumTriangles} vs ${pkg.highTriangles})", pkg.mediumTriangles in 1 until pkg.highTriangles)
        assertTrue("low LOD should decimate (${pkg.lowTriangles} vs ${pkg.mediumTriangles})", pkg.lowTriangles in 1..pkg.mediumTriangles)
        assertTrue("lowest LOD should decimate (${pkg.lowestTriangles} vs ${pkg.lowTriangles})", pkg.lowestTriangles in 1..pkg.lowTriangles)
        assertTrue("convex hull should contain at least 4 vertices", pkg.physicsHullVertices >= 4)

        // Verify all four LOD blocks decode cleanly through LlMesh.decode
        for (lod in listOf("high_lod", "medium_lod", "low_lod", "lowest_lod")) {
            val decoded = LlMesh.decode(pkg.llMeshBytes, preferred = lod)
            assertEquals(lod, decoded.lod)
            assertEquals(1, decoded.faces.size)
            assertTrue("$lod must contain triangles", decoded.faces.first().indices.size >= 3)
        }

        // Verify physics_convex block exists in header
        val header = LlsdBinary.parse(pkg.llMeshBytes).value.asLlsdMap()!!
        val physEntry = header["physics_convex"].asLlsdMap()
        assertNotNull("physics_convex block must be present in LLMesh header", physEntry)
        assertTrue(((physEntry!!["size"] as Number).toInt()) > 0)

        // Verify asset_resources LLSD structure
        val resources = MeshUploadEncoder.buildAssetResources(model, pkg.llMeshBytes, pkg.boundsSize)
        assertEquals(1, resources["mesh_list"].asLlsdList()?.size)
        assertEquals(1, resources["instance_list"].asLlsdList()?.size)
    }

    @Test
    fun wavPcmParserNormalizesAndEnforces30SecondLimit() {
        fun makeWav(sampleRate: Int, durationSec: Float): ByteArray {
            val frames = (sampleRate * durationSec).toInt()
            val dataBytes = frames * 2
            val bb = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.put("RIFF".toByteArray(Charsets.US_ASCII))
            bb.putInt(36 + dataBytes)
            bb.put("WAVE".toByteArray(Charsets.US_ASCII))
            bb.put("fmt ".toByteArray(Charsets.US_ASCII))
            bb.putInt(16)
            bb.putShort(1) // PCM
            bb.putShort(1) // mono
            bb.putInt(sampleRate)
            bb.putInt(sampleRate * 2)
            bb.putShort(2)
            bb.putShort(16)
            bb.put("data".toByteArray(Charsets.US_ASCII))
            bb.putInt(dataBytes)
            for (i in 0 until frames) bb.putShort((i % 1000).toShort())
            return bb.array()
        }

        val ok = WavPcmParser.parseAndNormalizeForSecondLife(makeWav(22050, 0.5f))
        assertEquals(0.5f, ok.durationSec, 0.01f)
        assertEquals(22050, ok.pcm16Mono44100.size)

        assertThrows(IllegalArgumentException::class.java) {
            WavPcmParser.parseAndNormalizeForSecondLife(makeWav(8000, 31.0f))
        }
    }

    @Test
    fun twoStepMeshQuoteAndConfirmUpdatesInventoryAndRefreshesBalance(): Unit = runBlocking {
        val objectsFolderId = UUID.randomUUID()
        val rootFolderId = UUID.randomUUID()
        val mintedAssetId = UUID.randomUUID()
        val mintedItemId = UUID.randomUUID()
        val mintedItemId2 = UUID.randomUUID()
        val mintedAssetId3 = UUID.randomUUID()

        val step1Requests = CopyOnWriteArrayList<Map<String, Any?>>()
        val step2Payloads = CopyOnWriteArrayList<ByteArray>()
        val step2ContentTypes = CopyOnWriteArrayList<String>()
        val step2Calls = AtomicInteger(0)

        val seedUrl = "https://fake.grid/seed"
        val capUrl = "https://fake.grid/cap/new_file"
        val fetchCapUrl = "https://fake.grid/cap/fetch_inventory"
        val uploaderUrl = "https://fake.grid/cap/uploader/1"

        val http = object : Http {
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
                seedUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "NewFileAgentInventory" to capUrl,
                            "FetchInventoryDescendents2" to fetchCapUrl,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                fetchCapUrl -> {
                    val req = Llsd.parseXml(body).asLlsdMap().orEmpty()
                    val requested = req["folders"].asLlsdList().orEmpty()
                    val folders = requested.mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        val items = if (fid == objectsFolderId && step2Calls.get() > 0) {
                            listOf(
                                mapOf(
                                    "item_id" to mintedItemId,
                                    "parent_id" to objectsFolderId,
                                    "name" to "Cyber Helmet v2",
                                    "desc" to "Test mesh",
                                    "asset_id" to mintedAssetId,
                                    "type" to 49,
                                    "inv_type" to 6,
                                ),
                            )
                        } else {
                            emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "version" to 2,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("folders" to folders)).toByteArray(Charsets.UTF_8),
                    )
                }

                capUrl -> {
                    val map = Llsd.parseXml(body).asLlsdMap().orEmpty()
                    step1Requests += map
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "upload",
                                "uploader" to uploaderUrl,
                                "upload_price" to 18,
                                "resource_cost" to 2.8,
                                "mesh_streaming_cost" to 2.8,
                                "physics_cost" to 1.4,
                                "simulation_cost" to 0.5,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                uploaderUrl -> {
                    val call = step2Calls.incrementAndGet()
                    step2Payloads += body.copyOf()
                    step2ContentTypes += contentType
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "new_asset" to when (call) {
                                    2 -> FaceAppearance.BLANK_ID
                                    3 -> mintedAssetId3
                                    4 -> AvatarTextureSlots.BOM_HEAD
                                    else -> mintedAssetId
                                },
                                "new_inventory_item" to when (call) {
                                    2 -> mintedItemId2
                                    3 -> AvatarTextureSlots.BOM_HEAD
                                    4 -> FaceAppearance.BLANK_ID
                                    else -> mintedItemId
                                },
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = UUID.randomUUID().toString(),
                    circuitCode = 42,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = seedUrl,
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootFolderId.toString(),
                    mfaHash = null,
                    raw = emptyMap(),
                    inventorySkeleton = listOf(
                        app.linkpoint.core.model.InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                        app.linkpoint.core.model.InventoryFolder(objectsFolderId, rootFolderId, "Objects", 6, 1),
                    ),
                )
                session.connect(login)

                // Wait until seed capability is fetched
                val _ =
                    session.capabilities.awaitState(what = "upload capability loaded") {
                        session.hasUploadCapability()
                    }
                assertTrue("NewFileAgentInventory capability should be loaded", session.hasUploadCapability())

                val model = buildGridMesh(cells = 4)
                val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)
                val resources = MeshUploadEncoder.buildAssetResources(model, pkg.llMeshBytes, pkg.boundsSize)

                // Step 1: Request quote ONLY — must NOT invoke step 2 uploader
                val quote = session.requestMeshUploadQuote(
                    name = "Cyber Helmet v2",
                    assetResources = resources,
                    description = "Test mesh",
                )
                assertEquals(18, quote.uploadPrice)
                assertEquals(uploaderUrl, quote.uploaderUrl)
                assertEquals(3, quote.landImpact)
                assertEquals(2.8, quote.downloadCost!!, 1e-3)
                assertEquals(1.4, quote.physicsCost!!, 1e-3)
                assertEquals(0.5, quote.serverCost!!, 1e-3)
                assertEquals(0, step2Calls.get())

                // Verify step 1 request used inventory_type = object, folder_id = Objects (6), and asset_resources
                val req1 = step1Requests.single()
                assertEquals("mesh", req1["asset_type"])
                assertEquals("object", req1["inventory_type"])
                assertEquals(objectsFolderId, req1["folder_id"])
                assertNotNull("asset_resources must be included in mesh quote request", req1["asset_resources"])

                val balanceReqsBefore = awaitStartupBalanceRequest(sim)

                // Step 2: Confirm upload — must transmit LLSD XML asset_resources with application/llsd+xml,
                // update _inventory, and call refreshBalance()
                val step2XmlPayload = MeshUploadEncoder.serializeAssetResourcesXml(resources)
                val result = session.confirmAssetUpload(quote, step2XmlPayload)
                assertEquals(1, step2Calls.get())
                assertEquals("application/llsd+xml", step2ContentTypes.single())
                assertArrayEquals(step2XmlPayload, step2Payloads.single())
                val parsedStep2 = Llsd.parseXml(step2Payloads.single()).asLlsdMap()
                assertNotNull("Step 2 mesh payload must parse as LLSD XML map", parsedStep2)
                assertEquals("MUT_Unspecified", parsedStep2!!["metric"])
                val step2MeshList = parsedStep2["mesh_list"].asLlsdList()
                assertNotNull("Step 2 LLSD map must include mesh_list", step2MeshList)
                assertArrayEquals(pkg.llMeshBytes, step2MeshList!!.single() as ByteArray)
                assertNotNull("Step 2 LLSD map must include texture_list", parsedStep2["texture_list"].asLlsdList())
                assertNotNull("Step 2 LLSD map must include instance_list", parsedStep2["instance_list"].asLlsdList())
                assertEquals(mintedAssetId, result.assetId)
                assertEquals(mintedItemId, result.inventoryItemId)

                val invItems = session.inventory.value.items[objectsFolderId].orEmpty()
                val added = invItems.firstOrNull { it.id == mintedItemId }
                assertNotNull("Confirmed upload must insert new_inventory_item into _inventory", added)
                assertEquals("Cyber Helmet v2", added!!.name)
                assertEquals(mintedAssetId, added.assetId)

                awaitUploadWireMarker(session, sim)
                awaitBalanceRefresh(sim, balanceReqsBefore)
                assertEquals(
                    "Confirmed upload must trigger exactly one refreshBalance() (MoneyBalanceRequest)",
                    balanceReqsBefore + 1,
                    sim.distinctBalanceRequestCount,
                )

                // Sentinel completion ids are masked like the null UUID: a
                // blank new_asset on a mesh upload falls back to the real
                // item id, and a BoM new_inventory_item falls back to the
                // real asset id; neither sentinel reaches inventory.
                val sentinelAssetResult = session.confirmAssetUpload(quote, step2XmlPayload)
                assertEquals(mintedItemId2, sentinelAssetResult.assetId)
                assertEquals(mintedItemId2, sentinelAssetResult.inventoryItemId)
                val sentinelItemResult = session.confirmAssetUpload(quote, step2XmlPayload)
                assertEquals(mintedAssetId3, sentinelItemResult.assetId)
                assertEquals(mintedAssetId3, sentinelItemResult.inventoryItemId)
                val allItems = session.inventory.value.items.values.flatten()
                assertTrue(allItems.none { it.id == FaceAppearance.BLANK_ID })
                assertTrue(allItems.none { it.id == AvatarTextureSlots.BOM_HEAD })
                assertTrue(allItems.none { it.assetId == AvatarTextureSlots.BOM_HEAD })

                // Both ids sentinel: no minted asset/item, so it fails
                // like a completion that returned neither id.
                val _ = assertThrows(java.io.IOException::class.java) {
                    runBlocking { session.confirmAssetUpload(quote, step2XmlPayload) }
                }
            } finally {
                try {
                    session.logout()
                } catch (_: Throwable) {
                }
                scope.cancel()
            }
        }
    }

    @Test
    fun snapshotQuoteTargetsPhotoAlbumAndSendsSnapshotInventoryType(): Unit = runBlocking {
        val rootFolderId = UUID.randomUUID()
        val texturesFolderId = UUID.randomUUID()
        val photoAlbumFolderId = UUID.randomUUID()
        val mintedAssetId = UUID.randomUUID()
        val mintedItemId = UUID.randomUUID()
        val mintedItemId2 = UUID.randomUUID()

        val step1Requests = CopyOnWriteArrayList<Map<String, Any?>>()
        val step2Payloads = CopyOnWriteArrayList<ByteArray>()
        val step2Calls = AtomicInteger(0)

        val seedUrl = "https://fake.grid/seed"
        val capUrl = "https://fake.grid/cap/new_file"
        val fetchCapUrl = "https://fake.grid/cap/fetch_inventory"
        val uploaderUrl = "https://fake.grid/cap/uploader/snapshot-1"

        val http = object : Http {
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
                seedUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "NewFileAgentInventory" to capUrl,
                            "FetchInventoryDescendents2" to fetchCapUrl,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                fetchCapUrl -> {
                    val req = Llsd.parseXml(body).asLlsdMap().orEmpty()
                    val requested = req["folders"].asLlsdList().orEmpty()
                    val folders = requested.mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        val items = if (fid == photoAlbumFolderId && step2Calls.get() > 0) {
                            listOf(
                                mapOf(
                                    "item_id" to mintedItemId,
                                    "parent_id" to photoAlbumFolderId,
                                    "name" to "Sunset Harbor 2026",
                                    "desc" to "Captured in Phototools",
                                    "asset_id" to mintedAssetId,
                                    "type" to 0,
                                    "inv_type" to 15,
                                ),
                            )
                        } else {
                            emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "version" to 2,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("folders" to folders)).toByteArray(Charsets.UTF_8),
                    )
                }

                capUrl -> {
                    val map = Llsd.parseXml(body).asLlsdMap().orEmpty()
                    step1Requests += map
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "upload",
                                "uploader" to uploaderUrl,
                                "upload_price" to 10,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                uploaderUrl -> {
                    val call = step2Calls.incrementAndGet()
                    step2Payloads += body.copyOf()
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "new_asset" to if (call == 2) FaceAppearance.BLANK_ID else mintedAssetId,
                                "new_inventory_item" to if (call == 2) mintedItemId2 else mintedItemId,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = UUID.randomUUID().toString(),
                    circuitCode = 43,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = seedUrl,
                    firstName = "Photo",
                    lastName = "Resident",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootFolderId.toString(),
                    mfaHash = null,
                    raw = emptyMap(),
                    inventorySkeleton = listOf(
                        app.linkpoint.core.model.InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                        app.linkpoint.core.model.InventoryFolder(texturesFolderId, rootFolderId, "Textures", 0, 1),
                        app.linkpoint.core.model.InventoryFolder(photoAlbumFolderId, rootFolderId, "Photo Album", 15, 1),
                    ),
                )
                session.connect(login)

                val _ =
                    session.capabilities.awaitState(what = "upload capability loaded") {
                        session.hasUploadCapability()
                    }
                assertTrue("NewFileAgentInventory capability should be loaded", session.hasUploadCapability())

                // Step 1: Request snapshot quote ONLY — must not call step 2 uploader
                val quote = session.requestSnapshotUploadQuote(
                    name = "Sunset Harbor 2026",
                    description = "Captured in Phototools",
                )
                assertEquals(10, quote.uploadPrice)
                assertEquals("texture", quote.assetType)
                assertEquals("snapshot", quote.inventoryType)
                assertEquals(0, quote.assetTypeCode)
                assertEquals(15, quote.invTypeCode)
                assertEquals(photoAlbumFolderId, quote.folderId)
                assertEquals(0, step2Calls.get())

                val req1 = step1Requests.single()
                assertEquals("texture", req1["asset_type"])
                assertEquals("snapshot", req1["inventory_type"])
                assertEquals(photoAlbumFolderId, req1["folder_id"])
                assertEquals("Sunset Harbor 2026", req1["name"])
                assertEquals("Captured in Phototools", req1["description"])

                // Step 2: Confirm upload with J2K codestream payload
                val j2cPayload = byteArrayOf(0xFF.toByte(), 0x4F, 0xFF.toByte(), 0x51, 0x00, 0x2F)
                val result = session.confirmAssetUpload(quote, j2cPayload)
                assertEquals(1, step2Calls.get())
                assertArrayEquals(j2cPayload, step2Payloads.single())
                assertEquals(mintedAssetId, result.assetId)
                assertEquals(photoAlbumFolderId, result.folderId)

                val photoAlbumItems = session.inventory.value.items[photoAlbumFolderId].orEmpty()
                val added = photoAlbumItems.firstOrNull { it.id == mintedItemId }
                assertNotNull("Confirmed snapshot must be inserted into Photo Album folder", added)
                assertEquals(0, added!!.assetType)
                assertEquals(15, added.invType)
                assertEquals("Sunset Harbor 2026", added.name)

                // Blank is a real texture asset: a texture upload whose
                // new_asset is the blank id keeps it, with the real item.
                val blankResult = session.confirmAssetUpload(quote, j2cPayload)
                assertEquals(FaceAppearance.BLANK_ID, blankResult.assetId)
                assertEquals(mintedItemId2, blankResult.inventoryItemId)
            } finally {
                try {
                    session.logout()
                } catch (_: Throwable) {
                }
                scope.cancel()
            }
        }
    }

    @Test
    fun confirmAssetUploadDefersFolderSyncAndBalanceRefreshWhenDisabledAndPreservesDefaults(): Unit = runBlocking {
        val rootFolderId = UUID.randomUUID()
        val texturesFolderId = UUID.randomUUID()
        val mintedAsset1 = UUID.randomUUID()
        val mintedItem1 = UUID.randomUUID()
        val mintedAsset2 = UUID.randomUUID()
        val mintedItem2 = UUID.randomUUID()
        val mintedAsset3 = UUID.randomUUID()
        val mintedItem3 = UUID.randomUUID()
        val mintedAsset4 = UUID.randomUUID()
        val mintedItem4 = UUID.randomUUID()
        var beforeUploadCompletion: () -> Unit = {}

        val fetchCapCalls = AtomicInteger(0)
        val step2Calls = AtomicInteger(0)

        val seedUrl = "https://fake.grid/seed"
        val capUrl = "https://fake.grid/cap/new_file"
        val fetchCapUrl = "https://fake.grid/cap/fetch_inventory"
        val uploaderUrl = "https://fake.grid/cap/uploader/bulk-1"

        val http = object : Http {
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
                seedUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "NewFileAgentInventory" to capUrl,
                            "FetchInventoryDescendents2" to fetchCapUrl,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                fetchCapUrl -> {
                    val _ = fetchCapCalls.incrementAndGet()
                    val req = Llsd.parseXml(body).asLlsdMap().orEmpty()
                    val requested = req["folders"].asLlsdList().orEmpty()
                    val folders = requested.mapNotNull { entry ->
                        val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                        val items = if (fid == texturesFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to mintedItem1,
                                    "parent_id" to texturesFolderId,
                                    "name" to "Bulk Tex 1",
                                    "desc" to "Bulk upload",
                                    "asset_id" to mintedAsset1,
                                    "type" to 0,
                                    "inv_type" to 0,
                                ),
                                mapOf(
                                    "item_id" to mintedItem2,
                                    "parent_id" to texturesFolderId,
                                    "name" to "Bulk Tex 2",
                                    "desc" to "Bulk upload",
                                    "asset_id" to mintedAsset2,
                                    "type" to 0,
                                    "inv_type" to 0,
                                ),
                            )
                        } else {
                            emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "version" to 2,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("folders" to folders)).toByteArray(Charsets.UTF_8),
                    )
                }

                capUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to uploaderUrl,
                            "upload_price" to 10,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                uploaderUrl -> {
                    val call = step2Calls.incrementAndGet()
                    val (assetId, itemId) = when (call) {
                        1 -> mintedAsset1 to mintedItem1
                        2 -> mintedAsset2 to mintedItem2
                        3 -> mintedAsset3 to mintedItem3
                        else -> mintedAsset4 to mintedItem4
                    }
                    beforeUploadCompletion()
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "new_asset" to assetId,
                                "new_inventory_item" to itemId,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = UUID.randomUUID().toString(),
                    circuitCode = 44,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = seedUrl,
                    firstName = "Bulk",
                    lastName = "Resident",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootFolderId.toString(),
                    mfaHash = null,
                    raw = emptyMap(),
                    inventorySkeleton = listOf(
                        app.linkpoint.core.model.InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                        app.linkpoint.core.model.InventoryFolder(texturesFolderId, rootFolderId, "Textures", 0, 1),
                    ),
                )
                session.connect(login)

                val _ =
                    session.capabilities.awaitState(what = "upload capability loaded") {
                        session.hasUploadCapability()
                    }
                val j2cPayload = byteArrayOf(0xFF.toByte(), 0x4F, 0xFF.toByte(), 0x51, 0x00, 0x2F)
                val quote1 = session.requestTextureUploadQuote(name = "Bulk Tex 1", targetFolderId = texturesFolderId)
                val quote2 = session.requestTextureUploadQuote(name = "Bulk Tex 2", targetFolderId = texturesFolderId)

                val balanceReqsBefore = awaitStartupBalanceRequest(sim)
                val res1 = session.confirmAssetUpload(
                    quote = quote1,
                    payload = j2cPayload,
                    syncFolder = false,
                    refreshBalanceAfter = false,
                )
                val res2 = session.confirmAssetUpload(
                    quote = quote2,
                    payload = j2cPayload,
                    syncFolder = false,
                    refreshBalanceAfter = false,
                )

                assertEquals(mintedAsset1, res1.assetId)
                assertEquals(mintedAsset2, res2.assetId)
                // Optimistic inventory inserts still run even when per-item folder sync is deferred
                val optimisticIds = session.inventory.value.items[texturesFolderId].orEmpty().map { it.id }.toSet()
                assertTrue(mintedItem1 in optimisticIds)
                assertTrue(mintedItem2 in optimisticIds)
                assertEquals("Per-item folder sync must be skipped when syncFolder=false", 0, fetchCapCalls.get())
                awaitUploadWireMarker(session, sim)
                assertEquals(
                    "Per-item balance refresh must be skipped when refreshBalanceAfter=false",
                    balanceReqsBefore,
                    sim.distinctBalanceRequestCount,
                )

                // Coalesced batch folder sync hits FetchInventoryDescendents2 once
                session.fetchInventoryFolders(listOf(texturesFolderId, texturesFolderId))
                assertEquals("Batch fetchInventoryFolders must issue a single fetch", 1, fetchCapCalls.get())

                // Default single-upload behavior still syncs folder and refreshes balance
                val quote3 = session.requestTextureUploadQuote(name = "Single Tex 3", targetFolderId = texturesFolderId)
                val res3 = session.confirmAssetUpload(quote3, j2cPayload)
                assertEquals(mintedAsset3, res3.assetId)
                assertEquals("Default confirmAssetUpload must still sync folder", 2, fetchCapCalls.get())
                awaitUploadWireMarker(session, sim)
                awaitBalanceRefresh(sim, balanceReqsBefore)
                assertEquals(
                    "Default confirmAssetUpload must still trigger exactly one refreshBalance()",
                    balanceReqsBefore + 1,
                    sim.distinctBalanceRequestCount,
                )

                val staleQuote = session.requestTextureUploadQuote(name = "Stale", targetFolderId = texturesFolderId)
                assertTrue(session.isAssetUploadQuoteCurrent(staleQuote))
                val originalAgent = session.agentIdBacking
                val originalSession = session.sessionIdBacking
                try {
                    // Deterministic identity transition without opening another real grid connection.
                    session.sessionIdBacking = UUID.randomUUID()
                    assertFalse(session.isAssetUploadQuoteCurrent(staleQuote))
                    assertThrows(IllegalStateException::class.java) {
                        runBlocking { session.confirmAssetUpload(staleQuote, j2cPayload) }
                    }
                    assertEquals(3, step2Calls.get())
                    val currentQuote = session.requestTextureUploadQuote(name = "In flight", targetFolderId = texturesFolderId)
                    assertTrue(session.isAssetUploadQuoteCurrent(currentQuote))
                    val fetchesBeforeSwitch = fetchCapCalls.get()
                    beforeUploadCompletion = {
                        session.agentIdBacking = UUID.randomUUID()
                        session.sessionIdBacking = UUID.randomUUID()
                    }
                    val completed = session.confirmAssetUpload(currentQuote, j2cPayload)
                    assertEquals(mintedAsset4, completed.assetId)
                    assertEquals(mintedItem4, completed.inventoryItemId)
                    assertFalse(session.isAssetUploadQuoteCurrent(currentQuote))
                    assertFalse(session.inventory.value.items[texturesFolderId].orEmpty().any { it.id == mintedItem4 })
                    assertEquals(fetchesBeforeSwitch, fetchCapCalls.get())
                    assertEquals(4, step2Calls.get())
                } finally {
                    session.agentIdBacking = originalAgent
                    session.sessionIdBacking = originalSession
                }
            } finally {
                try {
                    session.logout()
                } catch (_: Throwable) {
                }
                scope.cancel()
            }
        }
    }

    @Test
    fun uploadMeshModelSendsLlsdXmlAndNonMeshUploadsKeepOctetStream(): Unit = runBlocking {
        val rootFolderId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()
        val texturesFolderId = UUID.randomUUID()
        val mintedAssetId = UUID.randomUUID()
        val mintedItemId = UUID.randomUUID()

        val seedUrl = "https://fake.grid/seed"
        val capUrl = "https://fake.grid/cap/new_file"
        val uploaderUrl = "https://fake.grid/cap/uploader/content_type"

        val step2Records = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        val http = object : Http {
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
                seedUrl -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("NewFileAgentInventory" to capUrl)).toByteArray(Charsets.UTF_8),
                )

                capUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to uploaderUrl,
                            "upload_price" to 10,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                uploaderUrl -> {
                    step2Records += (contentType to body.copyOf())
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "new_asset" to mintedAssetId,
                                "new_inventory_item" to mintedItemId,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = UUID.randomUUID().toString(),
                        circuitCode = 45,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = seedUrl,
                        firstName = "Mesh",
                        lastName = "Uploader",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = rootFolderId.toString(),
                        mfaHash = null,
                        raw = emptyMap(),
                        inventorySkeleton = listOf(
                            app.linkpoint.core.model.InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                            app.linkpoint.core.model.InventoryFolder(objectsFolderId, rootFolderId, "Objects", 6, 1),
                            app.linkpoint.core.model.InventoryFolder(texturesFolderId, rootFolderId, "Textures", 0, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "upload capability loaded") { session.hasUploadCapability() }

                val model = buildGridMesh(cells = 3)
                val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)

                // 1. uploadMeshModel without explicit assetResources builds default LLSD XML map
                val _ = session.uploadMeshModel(
                    name = "DefaultMesh",
                    llMeshBytes = pkg.llMeshBytes,
                    syncFolder = false,
                    refreshBalanceAfter = false,
                )
                val (ct1, body1) = step2Records[0]
                assertEquals("application/llsd+xml", ct1)
                val parsed1 = Llsd.parseXml(body1).asLlsdMap()!!
                assertEquals("MUT_Unspecified", parsed1["metric"])
                assertArrayEquals(pkg.llMeshBytes, parsed1["mesh_list"].asLlsdList()!!.single() as ByteArray)
                assertTrue(parsed1["texture_list"].asLlsdList()!!.isEmpty())
                assertEquals(1, parsed1["instance_list"].asLlsdList()!!.size)

                // 2. uploadMeshModel with explicit assetResources sends that exact LLSD XML map
                val explicitResources = MeshUploadEncoder.buildAssetResources(model, pkg.llMeshBytes, pkg.boundsSize)
                val _ = session.uploadMeshModel(
                    name = "ExplicitMesh",
                    llMeshBytes = pkg.llMeshBytes,
                    assetResources = explicitResources,
                    syncFolder = false,
                    refreshBalanceAfter = false,
                )
                val (ct2, body2) = step2Records[1]
                assertEquals("application/llsd+xml", ct2)
                assertArrayEquals(MeshUploadEncoder.serializeAssetResourcesXml(explicitResources), body2)

                // 3. Non-mesh uploads continue to send application/octet-stream
                val sampleBytes = byteArrayOf(0xFF.toByte(), 0x4F, 0xFF.toByte(), 0x51)
                val nonMeshQuotes = listOf(
                    session.requestTextureUploadQuote(name = "Tex"),
                    session.requestSoundUploadQuote(name = "Snd"),
                    session.requestAnimationUploadQuote(name = "Anim"),
                    session.requestMaterialUploadQuote(name = "Mat"),
                    session.requestNotecardUploadQuote(name = "Note"),
                    session.requestScriptUploadQuote(name = "Script"),
                )
                for (q in nonMeshQuotes) {
                    assertEquals("application/octet-stream", q.uploadContentType)
                    val _ = session.confirmAssetUpload(q, sampleBytes, syncFolder = false, refreshBalanceAfter = false)
                }
                val nonMeshRecords = step2Records.drop(2)
                assertEquals(nonMeshQuotes.size, nonMeshRecords.size)
                nonMeshRecords.forEach { (ct, body) ->
                    assertEquals("application/octet-stream", ct)
                    assertArrayEquals(sampleBytes, body)
                }
            } finally {
                try {
                    session.logout()
                } catch (_: Throwable) {
                }
                scope.cancel()
            }
        }
    }

    @Test
    fun uploadQuoteAndSettingsSaveRejectTrashAndCurrentOutfitSubtreesBeforeHttpRequest(): Unit = runBlocking {
        val rootFolderId = UUID.randomUUID()
        val texturesFolderId = UUID.randomUUID()
        val trashFolderId = UUID.randomUUID()
        val trashSubfolderId = UUID.randomUUID()
        val currentOutfitFolderId = UUID.randomUUID()
        val currentOutfitSubfolderId = UUID.randomUUID()

        val seedUrl = "https://fake.grid/seed"
        val capUrl = "https://fake.grid/cap/new_file"
        val capCalls = AtomicInteger(0)
        val http = object : Http {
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
                seedUrl -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("NewFileAgentInventory" to capUrl)).toByteArray(Charsets.UTF_8),
                )

                capUrl -> {
                    val _ = capCalls.incrementAndGet()
                    HttpResponse(500, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val notices = mutableListOf<ViewerNotice>()
            val noticeJob = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { notices += it }
            }
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = UUID.randomUUID().toString(),
                        circuitCode = 46,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = seedUrl,
                        firstName = "Upload",
                        lastName = "Guard",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = rootFolderId.toString(),
                        mfaHash = null,
                        raw = emptyMap(),
                        inventorySkeleton = listOf(
                            app.linkpoint.core.model.InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                            app.linkpoint.core.model.InventoryFolder(texturesFolderId, rootFolderId, "Textures", 0, 1),
                            app.linkpoint.core.model.InventoryFolder(trashFolderId, rootFolderId, "Trash", 14, 1),
                            app.linkpoint.core.model.InventoryFolder(trashSubfolderId, trashFolderId, "Trashed Uploads", -1, 1),
                            app.linkpoint.core.model.InventoryFolder(currentOutfitFolderId, rootFolderId, "Current Outfit", 46, 1),
                            app.linkpoint.core.model.InventoryFolder(currentOutfitSubfolderId, currentOutfitFolderId, "Nested Outfit Uploads", -1, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "upload capability loaded") { session.hasUploadCapability() }

                for (blockedTrash in listOf(trashFolderId, trashSubfolderId)) {
                    val uploadErr = assertThrows(IllegalArgumentException::class.java) {
                        runBlocking {
                            val _ = session.requestTextureUploadQuote(name = "TrashTex", targetFolderId = blockedTrash)
                        }
                    }
                    assertTrue(uploadErr.message.orEmpty().contains("Trash", ignoreCase = true))

                    val settingsErr = assertThrows(IllegalArgumentException::class.java) {
                        runBlocking {
                            val _ = session.saveSettingsAsset(
                                name = "TrashSky",
                                settingsXml = "<llsd><map/></llsd>",
                                targetFolderId = blockedTrash,
                            )
                        }
                    }
                    assertTrue(settingsErr.message.orEmpty().contains("Trash", ignoreCase = true))
                }

                for (blockedCof in listOf(currentOutfitFolderId, currentOutfitSubfolderId)) {
                    val uploadErr = assertThrows(IllegalArgumentException::class.java) {
                        runBlocking {
                            val _ = session.requestTextureUploadQuote(name = "CofTex", targetFolderId = blockedCof)
                        }
                    }
                    assertTrue(uploadErr.message.orEmpty().contains("Current Outfit", ignoreCase = true))

                    val settingsErr = assertThrows(IllegalArgumentException::class.java) {
                        runBlocking {
                            val _ = session.saveSettingsAsset(
                                name = "CofSky",
                                settingsXml = "<llsd><map/></llsd>",
                                targetFolderId = blockedCof,
                            )
                        }
                    }
                    assertTrue(settingsErr.message.orEmpty().contains("Current Outfit", ignoreCase = true))
                }

                assertEquals(
                    listOf(
                        SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.UPLOAD),
                        SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.UPLOAD),
                        SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.UPLOAD),
                        SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.UPLOAD),
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                    ),
                    notices.filterIsInstance<ViewerNotice.Error>().map { it.typedReason },
                )
                assertEquals(
                    "Blocked upload targets must not call NewFileAgentInventory",
                    0,
                    capCalls.get(),
                )
            } finally {
                noticeJob.cancel()
                try {
                    session.logout()
                } catch (_: Throwable) {
                }
                scope.cancel()
            }
        }
    }
}
