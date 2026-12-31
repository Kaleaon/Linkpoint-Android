package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class TaskNotecardUploadTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun login(
        sim: FakeSim,
        seedCapability: String,
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCapability,
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        inventorySkeleton = emptyList(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun stubHttp(
        onGet: suspend (String) -> HttpResponse = { HttpResponse(404, ByteArray(0)) },
        onPost: suspend (String, ByteArray, String) -> HttpResponse = { _, _, _ -> HttpResponse(404, ByteArray(0)) },
    ): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onGet(url)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onPost(url, body, contentType)
    }

    private fun sampleEmbeddedBlock(embeddedItemId: UUID, name: String): ByteArray = """
        LLEmbeddedItems version 1
        {
        count 1
        {
        ext char index 0
        	inv_item	0
        	{
        		item_id	$embeddedItemId
        		parent_id	00000000-0000-0000-0000-000000000000
        		permissions 0
        		{
        			base_mask	7fffffff
        			owner_mask	7fffffff
        			group_mask	00000000
        			everyone_mask	00000000
        			next_owner_mask	0008e000
        		}
        		asset_id	33333333-3333-4333-8333-333333333333
        		type	landmark
        		inv_type	landmark
        		name	$name|
        		desc	|
        	}
        }
        }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun seedTaskNotecard(
        session: ViewerSession,
        localId: Long,
        taskId: UUID,
        itemId: UUID,
        assetId: UUID?,
        ownerId: UUID,
        ownerMask: Long = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        objectOwnerMask: Long = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
    ) {
        session.scene.putForTest(SimObject(localId = localId, fullId = taskId))
        val inspect = ObjectInspectInfo(
            objectId = taskId,
            name = "Config Prim",
            ownerId = ownerId,
            ownerMask = objectOwnerMask,
            baseMask = objectOwnerMask,
        )
        session.objectPropertiesBacking[taskId] = inspect
        session._objectProperties.value = session.objectPropertiesBacking.toMap()
        val items = listOf(
            TaskInventoryItem(
                itemId = itemId,
                parentId = taskId,
                name = "Settings",
                description = "",
                assetType = 7,
                invType = 7,
                assetId = assetId,
                ownerId = ownerId,
                ownerMask = ownerMask,
                baseMask = ownerMask,
            ),
        )
        session.taskInventoriesBacking[taskId] = items
        session._taskInventories.value = session.taskInventoriesBacking.toMap()
        session.putTaskInventoryState(taskId, TaskInventoryLoadState.Loaded(items))
    }

    @Test
    fun saveTaskNotecardUploadsEncodedNotecardCachesNewAssetAndUpdatesTaskInventoryStates() = runBlocking {
        val taskId = UUID.fromString("11111111-aaaa-4bbb-8ccc-111111111111")
        val itemId = UUID.fromString("22222222-aaaa-4bbb-8ccc-222222222222")
        val oldAssetId = UUID.fromString("33333333-aaaa-4bbb-8ccc-333333333333")
        val newAssetId = UUID.fromString("44444444-aaaa-4bbb-8ccc-444444444444")
        val updateCap = "https://sim.example.com/cap/update-notecard-task"
        val uploaderUrl = "https://sim.example.com/upload/notecard-1"
        val viewerAssetCap = "https://sim.example.com/cap/viewer-asset"
        val step1Payload = AtomicReference<Map<String, Any?>>()
        val step2ContentType = AtomicReference<String>()
        val step2Bytes = AtomicReference<ByteArray>()
        val viewerAssetGets = AtomicInteger(0)

        val http = stubHttp(
            onGet = { url ->
                if (url.startsWith(viewerAssetCap)) {
                    viewerAssetGets.incrementAndGet()
                }
                HttpResponse(404, ByteArray(0))
            },
            onPost = { url, body, contentType ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "UpdateNotecardTaskInventory" to updateCap,
                                "ViewerAsset" to viewerAssetCap,
                            ),
                        ).toByteArray(),
                    )

                    updateCap -> {
                        step1Payload.set(Llsd.parseXml(body).asLlsdMap())
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                        )
                    }

                    uploaderUrl -> {
                        step2ContentType.set(contentType)
                        step2Bytes.set(body)
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        val cache = DiskByteCache(tempFolder.newFolder("notecard_cache"), initialMaxBytes = 1024L * 1024L)
        FakeSim().use { sim ->
            val sc = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = sc,
                assetDiskCache = cache,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login(sim, "http://127.0.0.1/seed"))
                val _ = session.capabilities.awaitState(what = "UpdateNotecardTaskInventory cap") {
                    it["UpdateNotecardTaskInventory"] == updateCap
                }
                seedTaskNotecard(session, 101L, taskId, itemId, oldAssetId, sim.agent)

                val savedId = session.saveTaskNotecard(
                    taskId = taskId,
                    itemId = itemId,
                    plainText = "channel=42\nmode=live",
                    preserveExistingEmbeddedItems = false,
                )

                assertEquals(newAssetId, savedId)
                assertEquals(taskId, step1Payload.get()?.get("task_id"))
                assertEquals(itemId, step1Payload.get()?.get("item_id"))
                assertEquals("application/octet-stream", step2ContentType.get())

                val parsedUpload = NotecardParser.parse(step2Bytes.get()!!)
                assertEquals("channel=42\nmode=live", parsedUpload.bodyText)

                // Disk cache contains notecard_<newAssetId>, so fetchTaskNotecard hits cache with 0 HTTP GETs.
                val cachedBytes = cache.get("notecard_$newAssetId")
                assertNotNull(cachedBytes)
                val fetched = session.fetchTaskNotecard(taskId, itemId, sim.agent, newAssetId)
                assertEquals("channel=42\nmode=live", fetched.bodyText)
                assertEquals(0, viewerAssetGets.get())

                // Both taskInventories and taskInventoryStates are updated.
                assertEquals(newAssetId, session.taskInventories.value[taskId]?.single()?.assetId)
                val loadedState = session.taskInventoryStates.value[taskId] as? TaskInventoryLoadState.Loaded
                assertNotNull(loadedState)
                assertEquals(newAssetId, loadedState!!.items.single().assetId)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveTaskNotecardPreservesEmbeddedItemsFromFetchedAssetAndFailsClosedOnFetchError() = runBlocking {
        val taskId = UUID.fromString("11111111-bbbb-4bbb-8ccc-111111111111")
        val itemId = UUID.fromString("22222222-bbbb-4bbb-8ccc-222222222222")
        val existingAssetId = UUID.fromString("33333333-bbbb-4bbb-8ccc-333333333333")
        val failingAssetId = UUID.fromString("55555555-bbbb-4bbb-8ccc-555555555555")
        val newAssetId = UUID.fromString("44444444-bbbb-4bbb-8ccc-444444444444")
        val embeddedItemId = UUID.fromString("66666666-bbbb-4bbb-8ccc-666666666666")
        val embeddedBlock = sampleEmbeddedBlock(embeddedItemId, "HQ Landmark")
        val existingRaw = NotecardParser.encodeLindenNotecard("Old body \uDBC0\uDC00", embeddedBlock)
        val updateCap = "https://sim.example.com/cap/update-notecard-task"
        val uploaderUrl = "https://sim.example.com/upload/notecard-2"
        val viewerAssetCap = "https://sim.example.com/cap/viewer-asset"
        val uploadedBytes = AtomicReference<ByteArray>()
        val step1Calls = AtomicInteger(0)

        val http = stubHttp(
            onGet = { url ->
                when {
                    url.contains(existingAssetId.toString()) -> HttpResponse(200, existingRaw)
                    url.contains(failingAssetId.toString()) -> HttpResponse(503, ByteArray(0))
                    else -> HttpResponse(404, ByteArray(0))
                }
            },
            onPost = { url, body, _ ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "UpdateNotecardTaskInventory" to updateCap,
                                "ViewerAsset" to viewerAssetCap,
                            ),
                        ).toByteArray(),
                    )

                    updateCap -> {
                        step1Calls.incrementAndGet()
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                        )
                    }

                    uploaderUrl -> {
                        uploadedBytes.set(body)
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        FakeSim().use { sim ->
            val sc = liveIoTestScope()
            val session = ViewerSession(http = http, scope = sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim, "http://127.0.0.1/seed"))
                val _ = session.capabilities.awaitState(what = "caps ready") {
                    it["UpdateNotecardTaskInventory"] == updateCap
                }
                seedTaskNotecard(session, 102L, taskId, itemId, existingAssetId, sim.agent)

                // Preserve embedded items automatically when embeddedItemsBlock is omitted.
                val savedId = session.saveTaskNotecard(
                    taskId = taskId,
                    itemId = itemId,
                    plainText = "Updated body \uDBC0\uDC00",
                )
                assertEquals(newAssetId, savedId)
                val parsed = NotecardParser.parse(uploadedBytes.get()!!)
                assertEquals("Updated body \uDBC0\uDC00", parsed.bodyText)
                assertEquals(1, parsed.embeddedItemCount)
                assertEquals("HQ Landmark", parsed.embeddedItems.single().name)

                // Fail closed when existing asset cannot be loaded (never strip embedded items or call step 1).
                val callsBeforeFail = step1Calls.get()
                val err = runCatching {
                    session.saveTaskNotecard(
                        taskId = taskId,
                        itemId = itemId,
                        plainText = "Should fail closed",
                        assetId = failingAssetId,
                    )
                }.exceptionOrNull()
                assertTrue("Expected IOException on fail-closed fetch error, got $err", err is IOException)
                assertEquals(callsBeforeFail, step1Calls.get())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveTaskNotecardSchedulesTaskInventoryRefreshWhenNewAssetIsMaskedOrMissing() = runBlocking {
        val taskId = UUID.fromString("11111111-cccc-4bbb-8ccc-111111111111")
        val itemId = UUID.fromString("22222222-cccc-4bbb-8ccc-222222222222")
        val oldAssetId = UUID.fromString("33333333-cccc-4bbb-8ccc-333333333333")
        val localId = 404L
        val updateCap = "https://sim.example.com/cap/update-notecard-task"
        val uploaderUrl = "https://sim.example.com/upload/notecard-masked"

        val http = stubHttp(
            onPost = { url, _, _ ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateNotecardTaskInventory" to updateCap)).toByteArray(),
                    )

                    updateCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                    )

                    uploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "complete", "new_asset" to Messages.NULL_UUID)).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        val cache = DiskByteCache(tempFolder.newFolder("masked_notecard_cache"), initialMaxBytes = 1024L * 1024L)
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(
                http = http,
                scope = sc,
                assetDiskCache = cache,
            )
            try {
                session.connect(login(sim, "http://127.0.0.1/seed"))
                val _ = session.capabilities.awaitState(what = "caps ready") {
                    it["UpdateNotecardTaskInventory"] == updateCap
                }
                seedTaskNotecard(session, localId, taskId, itemId, oldAssetId, sim.agent)
                sim.packets.clear()

                val savedId = session.saveTaskNotecard(
                    taskId = taskId,
                    itemId = itemId,
                    plainText = "Masked new asset body",
                    preserveExistingEmbeddedItems = false,
                )

                assertNull("Masked NULL_UUID new_asset must return null", savedId)
                assertNull("Must not cache NULL_UUID notecard entry", cache.get("notecard_${Messages.NULL_UUID}"))
                assertEquals(oldAssetId, session.taskInventories.value[taskId]?.single()?.assetId)

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS)
                scheduler.runCurrent()

                val reqPkt = sim.awaitState(what = "fallback RequestTaskInventory") { f ->
                    f.packets.firstOrNull { it.first == Msg.RequestTaskInventory }
                }
                val r = WireReader(reqPkt.second)
                val _ = r.uuid()
                val _ = r.uuid()
                assertEquals(localId, r.u32())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveTaskNotecardEnforcesDisconnectedRlvaPermissionsSizeLimitAndCapabilities() = runBlocking {
        val taskId = UUID.fromString("11111111-dddd-4bbb-8ccc-111111111111")
        val itemId = UUID.fromString("22222222-dddd-4bbb-8ccc-222222222222")
        val newAssetId = UUID.fromString("44444444-dddd-4bbb-8ccc-444444444444")
        val httpCap = "http://opensim.example.org:9000/CAPS/update-notecard-task"
        val httpUploader = "http://opensim.example.org:9000/CAPS/upload-notecard-1"
        val postCalls = AtomicInteger(0)

        val http = stubHttp(
            onPost = { url, _, _ ->
                if (url != "http://127.0.0.1/seed") {
                    postCalls.incrementAndGet()
                }
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateNotecardTaskInventory" to httpCap)).toByteArray(),
                    )

                    httpCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to httpUploader, "state" to "upload")).toByteArray(),
                    )

                    httpUploader -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        val sc = liveIoTestScope()
        val disconnectedSession = ViewerSession(http = http, scope = sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val disconnectedErr = runCatching {
                disconnectedSession.saveTaskNotecard(taskId, itemId, "hi", preserveExistingEmbeddedItems = false)
            }.exceptionOrNull()
            assertTrue("Expected IllegalStateException when disconnected", disconnectedErr is IllegalStateException)
            assertEquals(0, postCalls.get())
        } finally {
            disconnectedSession.logout()
        }

        val openSimPolicy = EndpointPolicy.withResolver(
            allowsLocal = true,
            allowCleartextCaps = true,
        ) { host ->
            if (host == "127.0.0.1" || host == "localhost") {
                listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            } else {
                listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            }
        }
        FakeSim().use { sim ->
            val simScope = liveIoTestScope()
            val session = ViewerSession(http = http, scope = simScope, endpointPolicy = openSimPolicy)
            try {
                session.connect(login(sim, "http://127.0.0.1/seed"))
                val _ = session.capabilities.awaitState(what = "http cap ready") {
                    it["UpdateNotecardTaskInventory"] == httpCap
                }
                seedTaskNotecard(session, 103L, taskId, itemId, null, sim.agent)

                // 1. RLVa @viewnote=n blocks save before HTTP.
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(taskId, "Collar", "@viewnote=n")
                val viewNoteErr = runCatching {
                    session.saveTaskNotecard(taskId, itemId, "hi", preserveExistingEmbeddedItems = false)
                }.exceptionOrNull()
                assertTrue("Expected IllegalStateException under @viewnote=n", viewNoteErr is IllegalStateException)
                assertEquals(0, postCalls.get())
                val _ = session.rlva.processCommand(taskId, "Collar", "@viewnote=y")

                // 2. RLVa @edit=n blocks save before HTTP.
                val _ = session.rlva.processCommand(taskId, "Collar", "@edit=n")
                val editErr = runCatching {
                    session.saveTaskNotecard(taskId, itemId, "hi", preserveExistingEmbeddedItems = false)
                }.exceptionOrNull()
                assertTrue("Expected IllegalStateException under @edit=n", editErr is IllegalStateException)
                assertEquals(0, postCalls.get())
                val _ = session.rlva.processCommand(taskId, "Collar", "@edit=y")

                // 3. Body exceeding 65,536 UTF-8 bytes fails before HTTP.
                val oversizedBody = "a".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES + 1)
                val sizeErr = runCatching {
                    session.saveTaskNotecard(taskId, itemId, oversizedBody, preserveExistingEmbeddedItems = false)
                }.exceptionOrNull()
                assertTrue("Expected IllegalArgumentException for oversized body", sizeErr is IllegalArgumentException)
                assertEquals(0, postCalls.get())

                // 4. Missing item modify permission fails before HTTP.
                seedTaskNotecard(
                    session = session,
                    localId = 103L,
                    taskId = taskId,
                    itemId = itemId,
                    assetId = null,
                    ownerId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_COPY,
                    objectOwnerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                )
                val permErr = runCatching {
                    session.saveTaskNotecard(taskId, itemId, "hi", preserveExistingEmbeddedItems = false)
                }.exceptionOrNull()
                assertTrue("Expected IllegalArgumentException without modify permission", permErr is IllegalArgumentException)
                assertEquals(0, postCalls.get())

                // 5. Restore modify permission: http:// OpenSim custom grid cap works verbatim.
                seedTaskNotecard(session, 103L, taskId, itemId, null, sim.agent)
                val openSimAsset = session.saveTaskNotecard(taskId, itemId, "OpenSim config", preserveExistingEmbeddedItems = false)
                assertEquals(newAssetId, openSimAsset)
                assertEquals(2, postCalls.get())
            } finally {
                session.logout()
                simScope.cancel()
            }
        }

        // 6. Missing UpdateNotecardTaskInventory capability throws IOException.
        val noCapHttp = stubHttp(
            onPost = { url, _, _ ->
                if (url == "http://127.0.0.1/seed") {
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            },
        )
        FakeSim().use { sim ->
            val session = ViewerSession(http = noCapHttp, scope = sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim, "http://127.0.0.1/seed"))
                seedTaskNotecard(session, 104L, taskId, itemId, null, sim.agent)
                val missingCapErr = runCatching {
                    session.saveTaskNotecard(taskId, itemId, "hi", preserveExistingEmbeddedItems = false)
                }.exceptionOrNull()
                assertTrue("Expected IOException when capability is missing", missingCapErr is IOException)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }
}
