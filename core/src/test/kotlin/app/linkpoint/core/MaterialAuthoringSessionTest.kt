package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class MaterialAuthoringSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val materialsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000057")
    private val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val currentOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val currentOutfitSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000146")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
    private val libraryMaterialsId = UUID.fromString("00000000-0000-4000-8000-000000000098")

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Material",
        lastName = "Author",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(materialsFolderId, rootId, "Materials", 57, 1),
            InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            InventoryFolder(currentOutfitFolderId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(currentOutfitSubfolderId, currentOutfitFolderId, "Nested Outfit Materials", -1, 1),
        ),
        libraryRootId = libraryRootId.toString(),
        librarySkeleton = listOf(
            InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
            InventoryFolder(libraryMaterialsId, libraryRootId, "Materials", 57, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun capsWantedIncludesUpdateMaterialAgentInventoryForSecondLifeAndOpenSim() {
        assertTrue("UpdateMaterialAgentInventory" in Caps.WANTED)
        assertTrue("UpdateMaterialAgentInventory" in Caps.wantedFor(GridPlatform.SECOND_LIFE))
        assertTrue("UpdateMaterialAgentInventory" in Caps.wantedFor(GridPlatform.OPENSIM))
    }

    @Test
    fun encodeAssetProducesBinaryLlsdEnvelopeThatRoundTripsThroughParseAsset() {
        val baseId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val mrId = UUID.fromString("22222222-3333-4444-8555-666666666666")
        val normalId = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val emissiveId = UUID.fromString("44444444-5555-4666-8777-888888888888")

        val original = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.4f, 0.2f, 0.75f),
            metallicFactor = 0.85f,
            roughnessFactor = 0.25f,
            emissive = floatArrayOf(0.1f, 0.3f, 0.6f),
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.35f,
            doubleSided = true,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseId,
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.NORMAL to normalId,
                TextureSlot.EMISSIVE to emissiveId,
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransform(
                    offsetU = 0.1f,
                    offsetV = 0.2f,
                    scaleU = 2.0f,
                    scaleV = 3.0f,
                    rotation = 0.5f,
                ),
            ),
        )

        val encoded = original.encodeAsset()
        val parsedLlsd = LlsdBinary.parse(encoded).value.asLlsdMap()
        assertNotNull("encodeAsset() must produce a valid binary LLSD map", parsedLlsd)
        assertEquals("1.1", parsedLlsd!!["version"])
        assertEquals("GLTF 2.0", parsedLlsd["type"])
        assertTrue("LLSD data field must be non-blank glTF JSON", (parsedLlsd["data"] as? String).orEmpty().isNotBlank())

        val roundTripped = GltfMaterial.parseAsset(encoded)
        assertArrayEquals(original.baseColor, roundTripped.baseColor, 0.001f)
        assertEquals(original.metallicFactor, roundTripped.metallicFactor, 0.001f)
        assertEquals(original.roughnessFactor, roundTripped.roughnessFactor, 0.001f)
        assertArrayEquals(original.emissive, roundTripped.emissive, 0.001f)
        assertEquals(original.alphaMode, roundTripped.alphaMode)
        assertEquals(original.alphaCutoff, roundTripped.alphaCutoff, 0.001f)
        assertEquals(original.doubleSided, roundTripped.doubleSided)
        assertEquals(baseId, roundTripped.textures[TextureSlot.BASE_COLOR])
        assertEquals(mrId, roundTripped.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(normalId, roundTripped.textures[TextureSlot.NORMAL])
        assertEquals(emissiveId, roundTripped.textures[TextureSlot.EMISSIVE])
        val xf = roundTripped.transforms[TextureSlot.BASE_COLOR]!!
        assertEquals(0.1f, xf.offsetU, 0.001f)
        assertEquals(0.2f, xf.offsetV, 0.001f)
        assertEquals(2.0f, xf.scaleU, 0.001f)
        assertEquals(3.0f, xf.scaleV, 0.001f)
        assertEquals(0.5f, xf.rotation, 0.001f)
    }

    @Test
    fun materialFetcherInvalidateEvictsCachedMaterialAndForcesRefetch() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val cacheDir = File.createTempFile("mat-invalidate-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        try {
            val fetchCount = AtomicInteger(0)
            val metallicRef = AtomicReference(0.2f)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    fetchCount.incrementAndGet()
                    val payload = GltfMaterial(metallicFactor = metallicRef.get()).encodeAsset()
                    return HttpResponse(200, payload)
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(405, ByteArray(0))
            }
            val fetcher = MaterialFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.test/asset" },
                diskCache = DiskByteCache(cacheDir, 1024L * 1024L),
            )
            val id = UUID.randomUUID()
            val first = fetcher.request(id)!!.await().getOrThrow()
            assertEquals(0.2f, first.metallicFactor, 0.001f)
            assertEquals(1, fetchCount.get())

            // Cached hit does not re-fetch
            assertNotNull(fetcher.peek(id))
            assertEquals(1, fetchCount.get())

            // Invalidate evicts memory & disk cache and forces re-fetch
            metallicRef.set(0.9f)
            fetcher.invalidate(id)
            assertNull(fetcher.peek(id))
            val second = fetcher.request(id)!!.await().getOrThrow()
            assertEquals(0.9f, second.metallicFactor, 0.001f)
            assertEquals(2, fetchCount.get())
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun createMaterialAsyncSendsCreateInventoryItemAndUploadsBinaryLlsdWithCrc32Update() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File.createTempFile("material-create-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)

        val createdItemId = UUID.randomUUID()
        val uploadedAssetId = UUID.randomUUID()
        val updatedAssetId = UUID.randomUUID()
        val uploadedItemIds = mutableListOf<UUID>()
        val uploadedPayloads = mutableListOf<ByteArray>()
        val uploadUrls = mutableListOf<String>()
        val nextAssetRef = AtomicReference(uploadedAssetId)

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "http://127.0.0.1:9000/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "http://127.0.0.1:9000/inv",
                            "UpdateMaterialAgentInventory" to "http://127.0.0.1:9000/update-material",
                            "ViewerAsset" to "http://127.0.0.1:9000/asset",
                        ),
                    ).toByteArray(),
                )

                "http://127.0.0.1:9000/inv" -> {
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to materialsFolderId,
                                "owner_id" to sim.agent,
                                "version" to 2,
                                "descendents" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to createdItemId,
                                        "parent_id" to materialsFolderId,
                                        "name" to "Brushed Gold",
                                        "type" to ViewerSession.AT_MATERIAL,
                                        "inv_type" to ViewerSession.IT_MATERIAL,
                                        "desc" to "Polished metallic surface",
                                        "asset_id" to UUID(0, 0),
                                        "permissions" to mapOf(
                                            "base_mask" to 0x7FFFFFFFL,
                                            "owner_mask" to 0x7FFFFFFFL,
                                            "next_owner_mask" to 0x7FFFFFFFL,
                                            "group_mask" to 0L,
                                            "everyone_mask" to 0L,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                "http://127.0.0.1:9000/update-material" -> {
                    val map = Llsd.parseXml(body ?: ByteArray(0)).asLlsdMap().orEmpty()
                    uploadedItemIds += (map["item_id"] as UUID)
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to "http://127.0.0.1:9000/upload-material")).toByteArray(),
                    )
                }

                "http://127.0.0.1:9000/upload-material" -> {
                    uploadUrls += url
                    uploadedPayloads += (body ?: ByteArray(0))
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "new_asset" to nextAssetRef.get(),
                            ),
                        ).toByteArray(),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(
            http = http,
            scope = scope,
            assetDiskCache = diskCache,
        )
        try {
            session.connect(buildLogin(sim, "http://127.0.0.1:9000/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateMaterialAgentInventory cap") {
                "UpdateMaterialAgentInventory" in it
            }

            val draft = GltfMaterial(
                baseColor = floatArrayOf(0.95f, 0.78f, 0.25f, 1f),
                metallicFactor = 0.92f,
                roughnessFactor = 0.18f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
            )

            val createTask = async {
                session.createMaterialAsync(
                    folderId = materialsFolderId,
                    name = "Brushed Gold",
                    material = draft,
                    description = "Polished metallic surface",
                )
            }

            val pkt = sim.awaitPacket(Msg.CreateInventoryItem, timeoutMs = 3_000L)
            val r = WireReader(pkt)
            assertEquals(sim.agent, r.uuid()) // agentId
            val _ = r.uuid() // sessionId
            val _ = r.u32() // callbackId
            assertEquals(materialsFolderId, r.uuid()) // folderId
            val _ = r.uuid() // transactionId
            val _ = r.u32() // nextOwnerMask
            assertEquals(ViewerSession.AT_MATERIAL, r.s8())
            assertEquals(ViewerSession.IT_MATERIAL, r.s8())
            assertEquals(0, r.u8()) // wearableType
            assertEquals("Brushed Gold", r.str1())
            assertEquals("Polished metallic surface", r.str1())

            val savedItem = createTask.await()
            assertEquals(createdItemId, savedItem.id)
            assertEquals(uploadedAssetId, savedItem.assetId)
            assertEquals(savedItem.withRecomputedCrc32().crc32, savedItem.crc32)
            assertEquals(listOf(createdItemId), uploadedItemIds)
            assertEquals(listOf("http://127.0.0.1:9000/upload-material"), uploadUrls)
            assertEquals(1, uploadedPayloads.size)

            val uploadedMat = GltfMaterial.parseAsset(uploadedPayloads[0])
            assertEquals(0.92f, uploadedMat.metallicFactor, 0.001f)
            assertEquals(0.18f, uploadedMat.roughnessFactor, 0.001f)
            assertTrue(uploadedMat.doubleSided)

            // Now save an updated revision to the same item and verify new_asset & CRC32 update.
            val prevCrc = savedItem.crc32
            nextAssetRef.set(updatedAssetId)
            val updatedDraft = draft.copy(roughnessFactor = 0.65f, alphaMode = AlphaMode.BLEND)
            val newAsset = session.saveMaterialAsset(savedItem, updatedDraft)
            assertEquals(updatedAssetId, newAsset)

            val invItem = session.inventory.value.findItem(createdItemId)
            assertNotNull(invItem)
            assertEquals(updatedAssetId, invItem!!.assetId)
            assertEquals(invItem.withRecomputedCrc32().crc32, invItem.crc32)
            assertNotEquals(prevCrc, invItem.crc32)
            assertEquals(AlphaMode.BLEND, GltfMaterial.parseAsset(uploadedPayloads[1]).alphaMode)
        } finally {
            session.logout()
            scope.cancel()
            dispatcher.close()
            sim.close()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun materialAuthoringRejectsLibraryTrashNoModifyAndMissingCapability() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val hasCap = AtomicReference(true)
        val noModItemId = UUID.randomUUID()
        val trashItemId = UUID.randomUUID()
        val libraryItemId = UUID.randomUUID()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> {
                    val caps = buildMap<String, Any> {
                        put("FetchInventoryDescendents2", "https://sim.test/inv")
                        if (hasCap.get()) {
                            put("UpdateMaterialAgentInventory", "https://sim.test/update-material")
                        }
                    }
                    HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(http = http, scope = scope)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateMaterialAgentInventory cap") {
                "UpdateMaterialAgentInventory" in it
            }

            // Inject test items directly into inventory state for validation checks.
            val currentInv = session.inventory.value
            val noModItem = InventoryItem(
                id = noModItemId,
                parentId = materialsFolderId,
                name = "Locked Material",
                assetType = ViewerSession.AT_MATERIAL,
                invType = ViewerSession.IT_MATERIAL,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryItem.PERM_COPY, // missing PERM_MODIFY
            )
            val trashItem = InventoryItem(
                id = trashItemId,
                parentId = trashFolderId,
                name = "Trashed Material",
                assetType = ViewerSession.AT_MATERIAL,
                invType = ViewerSession.IT_MATERIAL,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryItem.PERM_ALL,
            )
            val libraryItem = InventoryItem(
                id = libraryItemId,
                parentId = libraryMaterialsId,
                name = "Library Material",
                assetType = ViewerSession.AT_MATERIAL,
                invType = ViewerSession.IT_MATERIAL,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryItem.PERM_ALL,
            )
            session._inventory.value = currentInv.copy(
                items = currentInv.items + mapOf(
                    materialsFolderId to listOf(noModItem),
                    trashFolderId to listOf(trashItem),
                    libraryMaterialsId to listOf(libraryItem),
                ),
            )

            // Creating in Library rejected
            try {
                val _ = session.createMaterialAsync(libraryMaterialsId, "New Mat", GltfMaterial())
                fail("Expected LIBRARY_FOLDER_READ_ONLY")
            } catch (e: MaterialAuthoringValidationException) {
                assertEquals(MaterialAuthoringError.LIBRARY_FOLDER_READ_ONLY, e.error)
            }

            // Creating in Trash rejected
            try {
                val _ = session.createMaterialAsync(trashFolderId, "New Mat", GltfMaterial())
                fail("Expected TRASH_FOLDER_READ_ONLY")
            } catch (e: MaterialAuthoringValidationException) {
                assertEquals(MaterialAuthoringError.TRASH_FOLDER_READ_ONLY, e.error)
            }

            // Creating in Current Outfit and subfolder rejected
            val cofNotices = mutableListOf<ViewerNotice>()
            val cofNoticeJob = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { cofNotices += it }
            }
            try {
                for (blockedFolder in listOf(currentOutfitFolderId, currentOutfitSubfolderId)) {
                    try {
                        val _ = session.createMaterialAsync(blockedFolder, "COF Mat", GltfMaterial())
                        fail("Expected CURRENT_OUTFIT_FOLDER_READ_ONLY for $blockedFolder")
                    } catch (e: MaterialAuthoringValidationException) {
                        assertEquals(MaterialAuthoringError.CURRENT_OUTFIT_FOLDER_READ_ONLY, e.error)
                        assertTrue(e.message.orEmpty().contains("Current Outfit", ignoreCase = true))
                    }
                }
                assertEquals(
                    listOf(
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                        SessionNoticeReason.CannotCreateInCurrentOutfit,
                    ),
                    cofNotices.filterIsInstance<ViewerNotice.Error>().map { it.typedReason },
                )
                assertTrue(
                    "Blocked Current Outfit material creations must not send CreateInventoryItem",
                    sim.received.none { it == Msg.CreateInventoryItem },
                )
            } finally {
                cofNoticeJob.cancel()
            }

            // Saving Library item rejected
            try {
                val _ = session.saveMaterialAsset(libraryItem, GltfMaterial())
                fail("Expected LIBRARY_MATERIAL_READ_ONLY")
            } catch (e: MaterialAuthoringValidationException) {
                assertEquals(MaterialAuthoringError.LIBRARY_MATERIAL_READ_ONLY, e.error)
            }

            // Saving Trash item rejected
            try {
                val _ = session.saveMaterialAsset(trashItem, GltfMaterial())
                fail("Expected MATERIAL_IN_TRASH")
            } catch (e: MaterialAuthoringValidationException) {
                assertEquals(MaterialAuthoringError.MATERIAL_IN_TRASH, e.error)
            }

            // Saving no-modify item rejected
            try {
                val _ = session.saveMaterialAsset(noModItem, GltfMaterial())
                fail("Expected NO_MODIFY_PERMISSION")
            } catch (e: MaterialAuthoringValidationException) {
                assertEquals(MaterialAuthoringError.NO_MODIFY_PERMISSION, e.error)
            }

            // Missing capability rejected
            session._capabilities.value = emptyMap()
            try {
                val _ = session.createMaterialAsync(materialsFolderId, "Valid Name", GltfMaterial())
                fail("Expected CAPABILITY_UNAVAILABLE")
            } catch (e: MaterialAuthoringIoException) {
                assertEquals(MaterialAuthoringError.CAPABILITY_UNAVAILABLE, e.error)
            }
        } finally {
            session.logout()
            scope.cancel()
            dispatcher.close()
            sim.close()
        }
    }

    @Test
    fun createAndSaveMaterialAssetPersistStringEncodedNewAssetAndInvalidateFetcher() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File.createTempFile("material-str-uuid-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)
        val createdItemId = UUID.randomUUID()
        val firstAssetId = UUID.randomUUID()
        val secondAssetId = UUID.randomUUID()
        val nextAssetXml = AtomicReference(
            "<llsd><map><key>state</key><string>complete</string>" +
                "<key>new_asset</key><string> $firstAssetId </string></map></llsd>",
        )

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "http://127.0.0.1:9000/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "http://127.0.0.1:9000/inv",
                            "UpdateMaterialAgentInventory" to "http://127.0.0.1:9000/update-material",
                            "ViewerAsset" to "http://127.0.0.1:9000/asset",
                        ),
                    ).toByteArray(),
                )

                url == "http://127.0.0.1:9000/inv" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to materialsFolderId,
                                    "owner_id" to sim.agent,
                                    "version" to 2,
                                    "descendents" to 1,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to createdItemId,
                                            "parent_id" to materialsFolderId,
                                            "name" to "OpenSim Chrome",
                                            "type" to ViewerSession.AT_MATERIAL,
                                            "inv_type" to ViewerSession.IT_MATERIAL,
                                            "desc" to "String UUID material",
                                            "asset_id" to UUID(0, 0),
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFFL,
                                                "owner_mask" to 0x7FFFFFFFL,
                                                "next_owner_mask" to 0x7FFFFFFFL,
                                                "group_mask" to 0L,
                                                "everyone_mask" to 0L,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                url == "http://127.0.0.1:9000/update-material" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("uploader" to "http://127.0.0.1:9000/upload-material")).toByteArray(),
                )

                url == "http://127.0.0.1:9000/upload-material" -> HttpResponse(
                    200,
                    nextAssetXml.get().toByteArray(Charsets.UTF_8),
                )

                url.startsWith("http://127.0.0.1:9000/asset") -> HttpResponse(
                    200,
                    GltfMaterial(metallicFactor = 0.5f).encodeAsset(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(http = http, scope = scope, assetDiskCache = diskCache)
        val fetcher = MaterialFetcher(
            http = http,
            scope = scope,
            capability = { "http://127.0.0.1:9000/asset" },
        )
        try {
            session.connect(buildLogin(sim, "http://127.0.0.1:9000/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateMaterialAgentInventory cap") {
                "UpdateMaterialAgentInventory" in it
            }

            val draft = GltfMaterial(metallicFactor = 0.9f, roughnessFactor = 0.2f)
            val savedItem = session.createMaterialAsync(
                folderId = materialsFolderId,
                name = "OpenSim Chrome",
                material = draft,
                description = "String UUID material",
                materialFetcher = fetcher,
            )

            assertEquals(createdItemId, savedItem.id)
            assertEquals(firstAssetId, savedItem.assetId)
            assertEquals(savedItem.withRecomputedCrc32().crc32, savedItem.crc32)
            assertNotNull(diskCache.get("mat_$firstAssetId"))
            assertEquals(firstAssetId, session.inventory.value.findItem(createdItemId)?.assetId)

            // Prime MaterialFetcher with both the previous and upcoming asset IDs so we can verify
            // both are invalidated when saveMaterialAsset receives a <string>-encoded new_asset.
            val _ = fetcher.request(firstAssetId)?.await()
            val _ = fetcher.request(secondAssetId)?.await()
            assertNotNull(fetcher.peek(firstAssetId))
            assertNotNull(fetcher.peek(secondAssetId))

            val prevCrc = savedItem.crc32
            nextAssetXml.set(
                "<llsd><map><key>state</key><string>complete</string>" +
                    "<key>new_asset</key><string>$secondAssetId</string></map></llsd>",
            )
            val updatedAssetId = session.saveMaterialAsset(
                savedItem,
                draft.copy(roughnessFactor = 0.7f, alphaMode = AlphaMode.BLEND),
                materialFetcher = fetcher,
            )
            assertEquals(secondAssetId, updatedAssetId)
            assertNotNull(diskCache.get("mat_$secondAssetId"))
            val updatedInvItem = session.inventory.value.findItem(createdItemId)
            assertNotNull(updatedInvItem)
            assertEquals(secondAssetId, updatedInvItem!!.assetId)
            assertEquals(updatedInvItem.withRecomputedCrc32().crc32, updatedInvItem.crc32)
            assertNotEquals(prevCrc, updatedInvItem.crc32)
            assertNull("Previous asset ID must be invalidated in MaterialFetcher", fetcher.peek(firstAssetId))
            assertNull("New asset ID must be invalidated in MaterialFetcher", fetcher.peek(secondAssetId))

            // Absent new_asset remains non-fatal when state is complete.
            nextAssetXml.set("<llsd><map><key>state</key><string>complete</string></map></llsd>")
            val absentAssetId = session.saveMaterialAsset(
                updatedInvItem,
                draft.copy(roughnessFactor = 0.8f),
                materialFetcher = fetcher,
            )
            assertNull(absentAssetId)
            assertEquals(secondAssetId, session.inventory.value.findItem(createdItemId)?.assetId)
        } finally {
            session.logout()
            scope.cancel()
            dispatcher.close()
            sim.close()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun saveMaterialAssetRejectsNullUuidAndMalformedStringWithoutMutatingState() = runBlocking {
        val sim = FakeSim()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File.createTempFile("material-bad-id-cache", "").apply {
            val _ = delete()
            val _ = mkdirs()
        }
        val diskCache = DiskByteCache(cacheDir, 1024L * 1024L)
        val itemId = UUID.randomUUID()
        val originalAssetId = UUID.randomUUID()
        val nullUuid = UUID(0L, 0L)
        val uploadResponseXml = AtomicReference(
            "<llsd><map><key>state</key><string>complete</string>" +
                "<key>new_asset</key><uuid>$nullUuid</uuid></map></llsd>",
        )

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs)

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
                            "UpdateMaterialAgentInventory" to "https://sim.test/update-material",
                            "ViewerAsset" to "https://sim.test/asset",
                        ),
                    ).toByteArray(),
                )

                url == "https://sim.test/update-material" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("uploader" to "https://sim.test/upload-material")).toByteArray(),
                )

                url == "https://sim.test/upload-material" -> HttpResponse(
                    200,
                    uploadResponseXml.get().toByteArray(Charsets.UTF_8),
                )

                url.startsWith("https://sim.test/asset") -> HttpResponse(
                    200,
                    GltfMaterial(metallicFactor = 0.25f).encodeAsset(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(http = http, scope = scope, assetDiskCache = diskCache)
        val fetcher = MaterialFetcher(
            http = http,
            scope = scope,
            capability = { "https://sim.test/asset" },
        )
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "UpdateMaterialAgentInventory cap") {
                "UpdateMaterialAgentInventory" in it
            }
            val item = InventoryItem(
                id = itemId,
                parentId = materialsFolderId,
                name = "Existing Material",
                assetType = ViewerSession.AT_MATERIAL,
                invType = ViewerSession.IT_MATERIAL,
                description = "",
                assetId = originalAssetId,
                ownerMask = InventoryItem.PERM_ALL,
            )
            session.updateInventoryState { st, _ ->
                st.copy(items = st.items + (materialsFolderId to listOf(item)))
            }
            val _ = fetcher.request(originalAssetId)?.await()
            assertNotNull(fetcher.peek(originalAssetId))

            val invalidPayloads = listOf(
                "<llsd><map><key>state</key><string>complete</string><key>new_asset</key><uuid>$nullUuid</uuid></map></llsd>",
                "<llsd><map><key>state</key><string>complete</string><key>new_asset</key><string>$nullUuid</string></map></llsd>",
                "<llsd><map><key>state</key><string>complete</string><key>new_asset</key><string>not-a-valid-uuid</string></map></llsd>",
            )
            for (xml in invalidPayloads) {
                uploadResponseXml.set(xml)
                try {
                    val _ = session.saveMaterialAsset(
                        item,
                        GltfMaterial(metallicFactor = 0.8f),
                        materialFetcher = fetcher,
                    )
                    fail("Expected saveMaterialAsset to reject invalid new_asset payload: $xml")
                } catch (e: MaterialAuthoringIoException) {
                    assertEquals(MaterialAuthoringError.INVALID_ASSET_ID, e.error)
                }

                assertNull(diskCache.get("mat_$nullUuid"))
                assertNull(diskCache.get("mat_not-a-valid-uuid"))
                assertEquals(originalAssetId, session.inventory.value.findItem(itemId)?.assetId)
                assertNotNull(
                    "Invalid save must not invalidate cached material in MaterialFetcher",
                    fetcher.peek(originalAssetId),
                )
            }
        } finally {
            session.logout()
            scope.cancel()
            dispatcher.close()
            sim.close()
            val _ = cacheDir.deleteRecursively()
        }
    }
}
