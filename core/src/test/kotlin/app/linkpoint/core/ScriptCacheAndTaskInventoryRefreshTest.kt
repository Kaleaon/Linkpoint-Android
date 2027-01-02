package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ScriptCacheAndTaskInventoryRefreshTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun login(
        sim: FakeSim,
        seedCapability: String = "",
        inventoryRootId: String? = null,
        inventorySkeleton: List<InventoryFolder> = emptyList(),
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
        inventoryRootId = inventoryRootId,
        inventorySkeleton = inventorySkeleton,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun parseRequestTaskInventoryLocalId(body: ByteArray): Long {
        val r = WireReader(body)
        val _ = r.uuid() // agentId
        val _ = r.uuid() // sessionId
        return r.u32()
    }

    private fun stubHttp(
        onGet: suspend (String) -> HttpResponse = { HttpResponse(404, ByteArray(0)) },
        onPost: suspend (String, ByteArray) -> HttpResponse = { _, _ -> HttpResponse(404, ByteArray(0)) },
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
        ): HttpResponse = onPost(url, body)
    }

    @Test
    fun createTaskScriptDelaysRequestTaskInventoryUntilAfterDelayWhileConnected() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                val localId = 4242L
                session.createTaskScript(localId = localId, name = "DoorScript")

                val _ = sim.awaitState(what = "RezScript received") { f ->
                    f.packets.firstOrNull { it.first == Msg.RezScript }
                }
                assertEquals(
                    "RequestTaskInventory must not be sent immediately after RezScript",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS - 1L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must still be pending before the 250 ms delay elapses",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(1L)
                scheduler.runCurrent()
                val reqPkt = sim.awaitState(what = "delayed RequestTaskInventory") { f ->
                    f.packets.firstOrNull { it.first == Msg.RequestTaskInventory }
                }
                assertEquals(localId, parseRequestTaskInventoryLocalId(reqPkt.second))
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun createTaskScriptSkipsDelayedRefreshAfterDisconnectOrCircuitSwitch() = runBlocking {
        // 1. Disconnecting before the delay elapses must prevent RequestTaskInventory.
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                session.createTaskScript(localId = 101L)
                val _ = sim.awaitState(what = "RezScript before logout") { f ->
                    f.packets.firstOrNull { it.first == Msg.RezScript }
                }

                session.logout()
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must not be sent after disconnect",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
            } finally {
                sc.cancel()
            }
        }

        // 2. Switching circuits before the delay elapses must prevent RequestTaskInventory on the old circuit.
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            val replacementCircuit = Circuit(
                sc,
                InetSocketAddress("127.0.0.1", sim.socket.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                session.createTaskScript(localId = 202L)
                val _ = sim.awaitState(what = "RezScript before circuit swap") { f ->
                    f.packets.firstOrNull { it.first == Msg.RezScript }
                }

                val originalCircuit = session.circuit
                session.circuit = replacementCircuit
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must not be sent after circuit switches",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
                session.circuit = originalCircuit
            } finally {
                replacementCircuit.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveTaskScriptMaskedNewAssetSchedulesTaskInventoryRefreshWithoutCaching() = runBlocking {
        val taskId = UUID.fromString("aaaaaaaa-1111-4222-8333-aaaaaaaaaaaa")
        val itemId = UUID.fromString("bbbbbbbb-1111-4222-8333-bbbbbbbbbbbb")
        val oldAssetId = UUID.fromString("cccccccc-1111-4222-8333-cccccccccccc")
        val localId = 7331L
        val updateCap = "https://fake.local/cap/update-script-task"
        val uploaderUrl = "https://fake.local/upload/task-script-masked"
        val diskCache = DiskByteCache(tempFolder.newFolder("masked_task_cache"), initialMaxBytes = 1024L * 1024L)

        val http = stubHttp(
            onPost = { url, _ ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateScriptTask" to updateCap)).toByteArray(),
                    )

                    updateCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                    )

                    uploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "errors" to emptyList<String>(),
                                "new_asset" to AvatarTextureSlots.BOM_HEAD,
                            ),
                        ).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(
                http = http,
                scope = sc,
                assetDiskCache = diskCache,
            )
            try {
                session.connect(login(sim, seedCapability = "http://127.0.0.1/seed"))
                val _ = session.capabilities.awaitState(what = "UpdateScriptTask cap") {
                    it["UpdateScriptTask"] == updateCap
                }
                session.scene.putForTest(SimObject(localId = localId, fullId = taskId))
                sim.packets.clear()

                val res = session.saveTaskScript(
                    taskId = taskId,
                    itemId = itemId,
                    source = "default { state_entry() { llOwnerSay(\"masked\"); } }",
                )
                assertTrue(res.success)
                assertTrue(res.compiled)
                assertNull("Masked BoM sentinel must be normalized to null", res.newAssetId)
                assertNull(
                    "Masked BoM sentinel must never be written to assetDiskCache",
                    diskCache.get("${LSL_SCRIPT_CACHE_KEY_PREFIX}${AvatarTextureSlots.BOM_HEAD}"),
                )
                assertEquals(
                    "Refresh should be delayed, not immediate",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS)
                scheduler.runCurrent()

                val reqPkt = sim.awaitState(what = "fallback RequestTaskInventory") { f ->
                    f.packets.firstOrNull { it.first == Msg.RequestTaskInventory }
                }
                assertEquals(localId, parseRequestTaskInventoryLocalId(reqPkt.second))
                assertNull(
                    "Old assetId should not be cached under new key",
                    diskCache.get("${LSL_SCRIPT_CACHE_KEY_PREFIX}$oldAssetId"),
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveTaskScriptFailureWithMissingNewAssetDoesNotScheduleRefresh() = runBlocking {
        val taskId = UUID.fromString("aaaaaaaa-2222-4222-8333-aaaaaaaaaaaa")
        val itemId = UUID.fromString("bbbbbbbb-2222-4222-8333-bbbbbbbbbbbb")
        val localId = 8442L
        val updateCap = "https://fake.local/cap/update-script-task"
        val uploaderUrl = "https://fake.local/upload/task-script-failed"

        val http = stubHttp(
            onPost = { url, _ ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateScriptTask" to updateCap)).toByteArray(),
                    )

                    updateCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                    )

                    uploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "error",
                                "compiled" to false,
                                "errors" to listOf("Syntax error"),
                            ),
                        ).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = http, scope = sc)
            try {
                session.connect(login(sim, seedCapability = "http://127.0.0.1/seed"))
                val _ = session.capabilities.awaitState(what = "UpdateScriptTask cap") {
                    it["UpdateScriptTask"] == updateCap
                }
                session.scene.putForTest(SimObject(localId = localId, fullId = taskId))
                sim.packets.clear()

                val res = session.saveTaskScript(
                    taskId = taskId,
                    itemId = itemId,
                    source = "broken lsl",
                )
                assertFalse(res.success)
                assertFalse(res.compiled)
                assertNull(res.newAssetId)

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertEquals(
                    "Failed save must not schedule RequestTaskInventory",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveTaskScriptAndSaveAgentScriptPopulateSharedCacheKeyForImmediateFetchAssetTextHit() = runBlocking {
        val taskId = UUID.fromString("dddddddd-1111-4222-8333-dddddddddddd")
        val taskScriptItemId = UUID.fromString("dddddddd-2222-4222-8333-dddddddddddd")
        val taskScriptNewAsset = UUID.fromString("dddddddd-3333-4222-8333-dddddddddddd")
        val agentScriptItemId = UUID.fromString("eeeeeeee-1111-4222-8333-eeeeeeeeeeee")
        val agentScriptOldAsset = UUID.fromString("eeeeeeee-2222-4222-8333-eeeeeeeeeeee")
        val agentScriptNewAsset = UUID.fromString("eeeeeeee-3333-4222-8333-eeeeeeeeeeee")
        val scriptsFolderId = UUID.fromString("ffffffff-1111-4222-8333-ffffffffffff")
        val rootFolderId = UUID.fromString("ffffffff-0000-4222-8333-ffffffffffff")

        val updateTaskCap = "https://fake.local/cap/update-script-task"
        val updateAgentCap = "https://fake.local/cap/update-script-agent"
        val viewerAssetCap = "https://fake.local/cap/viewer-asset"
        val fetchDescCap = "https://fake.local/cap/fetch-desc"
        val taskUploaderUrl = "https://fake.local/upload/task-script"
        val agentUploaderUrl = "https://fake.local/upload/agent-script"

        val taskSource = "default { state_entry() { llSay(0, \"Task cached!\"); } }"
        val agentSource = "default { state_entry() { llSay(0, \"Agent cached!\"); } }"
        val viewerAssetGets = AtomicInteger(0)
        val diskCache = DiskByteCache(tempFolder.newFolder("shared_script_cache"), initialMaxBytes = 1024L * 1024L)

        var agentReturnAsset: UUID = agentScriptNewAsset

        val http = stubHttp(
            onGet = { url ->
                if (url.startsWith(viewerAssetCap)) {
                    val _ = viewerAssetGets.incrementAndGet()
                }
                HttpResponse(500, "unexpected network fetch".toByteArray())
            },
            onPost = { url, _ ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "UpdateScriptTask" to updateTaskCap,
                                "UpdateScriptAgent" to updateAgentCap,
                                "ViewerAsset" to viewerAssetCap,
                                "FetchInventoryDescendents2" to fetchDescCap,
                            ),
                        ).toByteArray(),
                    )

                    fetchDescCap -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "folders" to listOf(
                                    mapOf(
                                        "folder_id" to scriptsFolderId,
                                        "items" to listOf(
                                            mapOf(
                                                "item_id" to agentScriptItemId,
                                                "parent_id" to scriptsFolderId,
                                                "name" to "MyAgentScript",
                                                "type" to 10,
                                                "inv_type" to 10,
                                                "asset_id" to agentScriptOldAsset,
                                                "permissions" to mapOf(
                                                    "owner_mask" to 0x7fffffff,
                                                    "base_mask" to 0x7fffffff,
                                                    "group_mask" to 0,
                                                    "everyone_mask" to 0,
                                                    "next_owner_mask" to 0x7fffffff,
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ).toByteArray(),
                    )

                    updateTaskCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to taskUploaderUrl, "state" to "upload")).toByteArray(),
                    )

                    taskUploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "errors" to emptyList<String>(),
                                "new_asset" to taskScriptNewAsset,
                            ),
                        ).toByteArray(),
                    )

                    updateAgentCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to agentUploaderUrl, "state" to "upload")).toByteArray(),
                    )

                    agentUploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "errors" to emptyList<String>(),
                                "new_asset" to agentReturnAsset,
                            ),
                        ).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        FakeSim().use { sim ->
            val sc = liveIoTestScope()
            val session = createTestViewerSession(
                http = http,
                scope = sc,
                assetDiskCache = diskCache,
            )
            try {
                val loginRes = login(
                    sim = sim,
                    seedCapability = "http://127.0.0.1/seed",
                    inventoryRootId = rootFolderId.toString(),
                    inventorySkeleton = listOf(
                        InventoryFolder(rootFolderId, Messages.NULL_UUID, "My Inventory", 8, 1),
                        InventoryFolder(scriptsFolderId, rootFolderId, "Scripts", 10, 1),
                    ),
                )
                session.connect(loginRes)
                val _ = session.capabilities.awaitState(what = "script caps ready") {
                    it["UpdateScriptTask"] == updateTaskCap &&
                        it["UpdateScriptAgent"] == updateAgentCap &&
                        it["ViewerAsset"] == viewerAssetCap
                }
                session.fetchInventoryFolder(scriptsFolderId)

                // 1. saveTaskScript writes under lsltext_id_<newAssetId> and fetchAssetText hits disk cache.
                val taskRes = session.saveTaskScript(
                    taskId = taskId,
                    itemId = taskScriptItemId,
                    source = taskSource,
                )
                assertEquals(taskScriptNewAsset, taskRes.newAssetId)
                assertNotNull(diskCache.get("lsltext_id_$taskScriptNewAsset"))
                assertNull(diskCache.get("lsltext_$taskScriptNewAsset"))
                assertEquals(taskSource, session.fetchAssetText(taskScriptNewAsset, 10))
                assertEquals("fetchAssetText after saveTaskScript must make 0 HTTP requests", 0, viewerAssetGets.get())

                // 2. saveAgentScript writes under lsltext_id_<newAssetId> and fetchAssetText hits disk cache.
                val agentRes = session.saveAgentScript(
                    itemId = agentScriptItemId,
                    source = agentSource,
                )
                assertEquals(agentScriptNewAsset, agentRes.newAssetId)
                assertNotNull(diskCache.get("lsltext_id_$agentScriptNewAsset"))
                assertNull(diskCache.get("lsltext_$agentScriptNewAsset"))
                assertEquals(agentSource, session.fetchAssetText(agentScriptNewAsset, 10))
                assertEquals("fetchAssetText after saveAgentScript must make 0 HTTP requests", 0, viewerAssetGets.get())

                // 3. saveAgentScript with NULL_UUID does not cache or overwrite item.assetId.
                agentReturnAsset = Messages.NULL_UUID
                val maskedAgentRes = session.saveAgentScript(
                    itemId = agentScriptItemId,
                    source = "default { state_entry() {} }",
                )
                assertNull("NULL_UUID must be normalized to null in saveAgentScript", maskedAgentRes.newAssetId)
                assertNull(diskCache.get("lsltext_id_${Messages.NULL_UUID}"))
                assertEquals(
                    "Existing inventory item assetId must remain intact when new_asset is NULL_UUID",
                    agentScriptNewAsset,
                    session.inventory.value.findItem(agentScriptItemId)?.assetId,
                )

                // 4. saveAgentScript with a blank sentinel does not cache or overwrite either.
                agentReturnAsset = FaceAppearance.BLANK_ID
                val blankAgentRes = session.saveAgentScript(
                    itemId = agentScriptItemId,
                    source = "default { state_entry() {} }",
                )
                assertNull("Blank sentinel must be normalized to null in saveAgentScript", blankAgentRes.newAssetId)
                assertNull(diskCache.get("lsltext_id_${FaceAppearance.BLANK_ID}"))
                assertEquals(
                    "Existing inventory item assetId must remain intact when new_asset is the blank sentinel",
                    agentScriptNewAsset,
                    session.inventory.value.findItem(agentScriptItemId)?.assetId,
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveScriptPreservesAssetDiskCacheDirGenerationGuard() = runBlocking {
        val taskId = UUID.fromString("12121212-1111-4222-8333-121212121212")
        val itemId = UUID.fromString("12121212-2222-4222-8333-121212121212")
        val newAssetId = UUID.fromString("12121212-3333-4222-8333-121212121212")
        val updateTaskCap = "https://fake.local/cap/update-script-task"
        val uploaderUrl = "https://fake.local/upload/task-script-gen-guard"
        val diskCache = DiskByteCache(tempFolder.newFolder("dir_gen_guard_cache"), initialMaxBytes = 1024L * 1024L)

        val http = stubHttp(
            onPost = { url, _ ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateScriptTask" to updateTaskCap)).toByteArray(),
                    )

                    updateTaskCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                    )

                    uploaderUrl -> {
                        // Simulate a cache clear / grid switch while the upload is in flight.
                        diskCache.clear()
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "state" to "complete",
                                    "compiled" to true,
                                    "errors" to emptyList<String>(),
                                    "new_asset" to newAssetId,
                                ),
                            ).toByteArray(),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        FakeSim().use { sim ->
            val sc = liveIoTestScope()
            val session = createTestViewerSession(
                http = http,
                scope = sc,
                assetDiskCache = diskCache,
            )
            try {
                session.connect(login(sim, seedCapability = "http://127.0.0.1/seed"))
                val _ = session.capabilities.awaitState(what = "UpdateScriptTask cap") {
                    it["UpdateScriptTask"] == updateTaskCap
                }

                val res = session.saveTaskScript(
                    taskId = taskId,
                    itemId = itemId,
                    source = "default { state_entry() { llSay(0, \"stale\"); } }",
                )
                assertEquals(newAssetId, res.newAssetId)
                assertNull(
                    "Stale script entry must not be written after assetDiskCache dirGeneration changes",
                    diskCache.get("lsltext_id_$newAssetId"),
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun copyTaskInventoryToFolderCoalescesRapidBatchIntoSingleDebouncedRefresh() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                val rootId = UUID.randomUUID()
                val folderId = UUID.randomUUID()
                session.connect(
                    login(
                        sim = sim,
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                            InventoryFolder(folderId, rootId, "Objects", 6, 1),
                        ),
                    ),
                )
                val _ = session.region.awaitState(what = "region connected") { it != null }

                val localId = 3030L
                val taskId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = localId, fullId = taskId, ownerId = sim.agent))
                sim.packets.clear()

                session.copyTaskInventoryToFolder(localId = localId, folderId = folderId, itemId = UUID.randomUUID())
                scheduler.advanceTimeBy(100L)
                scheduler.runCurrent()
                session.copyTaskInventoryToFolder(localId = localId, folderId = folderId, itemId = UUID.randomUUID())
                scheduler.advanceTimeBy(100L)
                scheduler.runCurrent()
                session.copyTaskInventoryToFolder(localId = localId, folderId = folderId, itemId = UUID.randomUUID())

                val _ = sim.awaitState(what = "all 3 MoveTaskInventory packets") { f ->
                    f.packets.count { it.first == Msg.MoveTaskInventory }.takeIf { it == 3 }
                }
                assertEquals(
                    "RequestTaskInventory must not fire before final debounce window elapses",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS - 1L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must still be pending 1 ms before final debounce window ends",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(1L)
                scheduler.runCurrent()
                val reqPkt = sim.awaitState(what = "single coalesced RequestTaskInventory") { f ->
                    f.packets.firstOrNull { it.first == Msg.RequestTaskInventory }
                }
                assertEquals(localId, parseRequestTaskInventoryLocalId(reqPkt.second))
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS * 2L)
                scheduler.runCurrent()
                assertEquals(
                    "Rapid batch copies for the same localId must coalesce into exactly one RequestTaskInventory",
                    1,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun copyTaskInventoryToFolderCancelsPendingRefreshOnDisconnectOrCircuitSwitch() = runBlocking {
        // 1. Disconnect before debounce delay elapses must cancel pending RequestTaskInventory.
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                val rootId = UUID.randomUUID()
                val folderId = UUID.randomUUID()
                session.connect(
                    login(
                        sim = sim,
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                            InventoryFolder(folderId, rootId, "Objects", 6, 1),
                        ),
                    ),
                )
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                session.copyTaskInventoryToFolder(
                    localId = 4040L,
                    folderId = folderId,
                    itemId = UUID.randomUUID(),
                )
                val _ = sim.awaitState(what = "MoveTaskInventory before logout") { f ->
                    f.packets.firstOrNull { it.first == Msg.MoveTaskInventory }
                }

                session.logout()
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must not be sent after disconnect",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
            } finally {
                sc.cancel()
            }
        }

        // 2. Switching circuits before debounce delay elapses must not send RequestTaskInventory.
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            val replacementCircuit = Circuit(
                sc,
                InetSocketAddress("127.0.0.1", sim.socket.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val rootId = UUID.randomUUID()
                val folderId = UUID.randomUUID()
                session.connect(
                    login(
                        sim = sim,
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                            InventoryFolder(folderId, rootId, "Objects", 6, 1),
                        ),
                    ),
                )
                val _ = session.region.awaitState(what = "region connected") { it != null }
                sim.packets.clear()

                session.copyTaskInventoryToFolder(
                    localId = 5050L,
                    folderId = folderId,
                    itemId = UUID.randomUUID(),
                )
                val _ = sim.awaitState(what = "MoveTaskInventory before circuit swap") { f ->
                    f.packets.firstOrNull { it.first == Msg.MoveTaskInventory }
                }

                val originalCircuit = session.circuit
                session.circuit = replacementCircuit
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must not be sent after circuit switches",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
                session.circuit = originalCircuit
            } finally {
                replacementCircuit.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun copyInventoryToTaskCoalescesRapidBatchIntoSingleRequestTaskInventory() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
            val scriptsId = UUID.fromString("00000000-0000-4000-8000-000000000902")
            try {
                session.connect(
                    login(
                        sim = sim,
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(scriptsId, rootId, "Scripts", 10, 1),
                        ),
                    ),
                )
                val _ = session.region.awaitState(what = "region connected") { it != null }
                val localId = 6060L
                session.scene.putForTest(SimObject(localId = localId, fullId = UUID.randomUUID(), ownerId = sim.agent))
                sim.packets.clear()

                repeat(10) { idx ->
                    session.copyInventoryToTask(
                        localId = localId,
                        item = InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = scriptsId,
                            name = "Script $idx",
                            assetType = 10,
                            invType = 10,
                            description = "",
                            assetId = UUID.randomUUID(),
                            ownerMask = InventoryItem.PERM_ALL,
                        ),
                    )
                }

                val _ = sim.awaitState(what = "all 10 UpdateTaskInventory packets") { f ->
                    f.packets.count { it.first == Msg.UpdateTaskInventory }.takeIf { it == 10 }
                }
                assertEquals(
                    "RequestTaskInventory must not fire before debounce delay elapses",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS - 1L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must still be pending 1 ms before debounce delay ends",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(1L)
                scheduler.runCurrent()
                val reqPkt = sim.awaitState(what = "single coalesced RequestTaskInventory") { f ->
                    f.packets.firstOrNull { it.first == Msg.RequestTaskInventory }
                }
                assertEquals(localId, parseRequestTaskInventoryLocalId(reqPkt.second))

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS * 2L)
                scheduler.runCurrent()
                assertEquals(
                    "10 rapid copyInventoryToTask calls for the same prim must send exactly one RequestTaskInventory",
                    1,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun copyInventoryToTaskCoalescesNoCopyFolderRefreshPerFolder() = runBlocking {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000911")
        val folderA = UUID.fromString("00000000-0000-4000-8000-000000000912")
        val folderB = UUID.fromString("00000000-0000-4000-8000-000000000913")
        val fetchDescCap = "https://fake.local/cap/fetch-desc-coalesce"
        val fetchedFolders = java.util.concurrent.CopyOnWriteArrayList<UUID>()

        val http = stubHttp(
            onPost = { url, body ->
                when (url) {
                    "http://127.0.0.1/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to fetchDescCap)).toByteArray(),
                    )

                    fetchDescCap -> {
                        val req = Llsd.parseXml(body) as? Map<*, *>
                        val reqFolders = (req?.get("folders") as? List<*>).orEmpty()
                        val respFolders = reqFolders.mapNotNull { entry ->
                            val folderId = (entry as? Map<*, *>)?.get("folder_id") as? UUID ?: return@mapNotNull null
                            val _ = fetchedFolders.add(folderId)
                            mapOf(
                                "folder_id" to folderId,
                                "version" to 2,
                                "descendents" to 0,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            )
                        }
                        HttpResponse(200, Llsd.toXml(mapOf("folders" to respFolders)).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = http, scope = sc)
            try {
                session.connect(
                    login(
                        sim = sim,
                        seedCapability = "http://127.0.0.1/seed",
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(folderA, rootId, "Objects A", 6, 1),
                            InventoryFolder(folderB, rootId, "Objects B", 6, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"] == fetchDescCap
                }
                val localId = 7070L
                session.scene.putForTest(SimObject(localId = localId, fullId = UUID.randomUUID(), ownerId = sim.agent))
                fetchedFolders.clear()

                val noCopyMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER
                repeat(3) { idx ->
                    session.copyInventoryToTask(
                        localId = localId,
                        item = InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderA,
                            name = "NoCopy A $idx",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = UUID.randomUUID(),
                            ownerMask = noCopyMask,
                        ),
                    )
                }
                repeat(2) { idx ->
                    session.copyInventoryToTask(
                        localId = localId,
                        item = InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderB,
                            name = "NoCopy B $idx",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = UUID.randomUUID(),
                            ownerMask = noCopyMask,
                        ),
                    )
                }

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS - 1L)
                scheduler.runCurrent()
                assertEquals(
                    "Folder refresh must not fire before debounce delay elapses",
                    0,
                    fetchedFolders.size,
                )

                scheduler.advanceTimeBy(1L)
                scheduler.runCurrent()
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS * 2L)
                scheduler.runCurrent()

                assertEquals(
                    "Multiple no-copy drops from folderA must coalesce to exactly one forced fetch",
                    1,
                    fetchedFolders.count { it == folderA },
                )
                assertEquals(
                    "Multiple no-copy drops from folderB must coalesce to exactly one forced fetch",
                    1,
                    fetchedFolders.count { it == folderB },
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun copyInventoryToTaskSkipsDelayedTaskAndFolderRefreshOnDisconnectOrCircuitSwitch() = runBlocking {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000921")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000922")
        val fetchDescCap = "https://fake.local/cap/fetch-desc-guard"
        val noCopyMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER

        // 1. Disconnecting before the debounce delay elapses cancels both RequestTaskInventory and folder refresh.
        FakeSim().use { sim ->
            val fetchCount = AtomicInteger(0)
            val http = stubHttp(
                onPost = { url, _ ->
                    when (url) {
                        "http://127.0.0.1/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("FetchInventoryDescendents2" to fetchDescCap)).toByteArray(),
                        )

                        fetchDescCap -> {
                            val _ = fetchCount.incrementAndGet()
                            HttpResponse(200, Llsd.toXml(mapOf("folders" to emptyList<Any>())).toByteArray())
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                },
            )
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = http, scope = sc)
            try {
                session.connect(
                    login(
                        sim = sim,
                        seedCapability = "http://127.0.0.1/seed",
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"] == fetchDescCap
                }
                sim.packets.clear()

                session.copyInventoryToTask(
                    localId = 8080L,
                    item = InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = objectsId,
                        name = "Unique Trophy",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = UUID.randomUUID(),
                        ownerMask = noCopyMask,
                    ),
                )
                val _ = sim.awaitState(what = "UpdateTaskInventory before logout") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateTaskInventory }
                }

                session.logout()
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()

                assertEquals(
                    "RequestTaskInventory must not be sent after disconnect",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
                assertEquals(
                    "Forced folder refresh must not run after disconnect",
                    0,
                    fetchCount.get(),
                )
            } finally {
                sc.cancel()
            }
        }

        // 2. Swapping circuits before the debounce delay elapses prevents both RequestTaskInventory and folder refresh.
        FakeSim().use { sim ->
            val fetchCount = AtomicInteger(0)
            val http = stubHttp(
                onPost = { url, _ ->
                    when (url) {
                        "http://127.0.0.1/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("FetchInventoryDescendents2" to fetchDescCap)).toByteArray(),
                        )

                        fetchDescCap -> {
                            val _ = fetchCount.incrementAndGet()
                            HttpResponse(200, Llsd.toXml(mapOf("folders" to emptyList<Any>())).toByteArray())
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                },
            )
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = http, scope = sc)
            val replacementCircuit = Circuit(
                sc,
                InetSocketAddress("127.0.0.1", sim.socket.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(
                    login(
                        sim = sim,
                        seedCapability = "http://127.0.0.1/seed",
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"] == fetchDescCap
                }
                sim.packets.clear()

                session.copyInventoryToTask(
                    localId = 9090L,
                    item = InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = objectsId,
                        name = "Unique Trophy 2",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = UUID.randomUUID(),
                        ownerMask = noCopyMask,
                    ),
                )
                val _ = sim.awaitState(what = "UpdateTaskInventory before circuit swap") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateTaskInventory }
                }

                val originalCircuit = session.circuit
                session.circuit = replacementCircuit
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()

                assertEquals(
                    "RequestTaskInventory must not be sent after circuit switches",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
                assertEquals(
                    "Forced folder refresh must not run after circuit switches",
                    0,
                    fetchCount.get(),
                )
                session.circuit = originalCircuit
            } finally {
                replacementCircuit.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun copyInventoryToTaskEnforcesTransferPermissionAndRlvaGuards() = runBlocking {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000931")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000932")
        val otherOwnerId = UUID.fromString("00000000-0000-4000-8000-000000000933")
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000000934")
        val controllerId = UUID.fromString("00000000-0000-4000-8000-000000000935")

        val noTransferMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_COPY
        val transferableMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER

        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            val collectedNotices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice>()
            val noticeJob = sc.launch(start = CoroutineStart.UNDISPATCHED) {
                session.notices.collect { val _ = collectedNotices.add(it) }
            }
            try {
                session.connect(
                    login(
                        sim = sim,
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                        ),
                    ),
                )

                val selfObjId = UUID.randomUUID()
                val groupObjId = UUID.randomUUID()
                val thirdPartyObjId = UUID.randomUUID()
                val pendingObjId = UUID.randomUUID()

                session.scene.putForTest(SimObject(localId = 1001L, fullId = selfObjId, ownerId = sim.agent))
                session.scene.putForTest(SimObject(localId = 1002L, fullId = groupObjId, ownerId = null))
                session.scene.putForTest(SimObject(localId = 1003L, fullId = thirdPartyObjId, ownerId = otherOwnerId))
                session.scene.putForTest(SimObject(localId = 1004L, fullId = pendingObjId, ownerId = null))

                session._activeGroupId.value = groupId
                val _ = session.objectPropertiesBacking.put(
                    selfObjId,
                    ObjectInspectInfo(
                        objectId = selfObjId,
                        ownerId = sim.agent,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    ),
                )
                val _ = session.objectPropertiesBacking.put(
                    groupObjId,
                    ObjectInspectInfo(
                        objectId = groupObjId,
                        ownerId = Messages.NULL_UUID,
                        groupId = groupId,
                        ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
                    ),
                )
                val _ = session.objectPropertiesBacking.put(
                    thirdPartyObjId,
                    ObjectInspectInfo(
                        objectId = thirdPartyObjId,
                        ownerId = otherOwnerId,
                        everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
                    ),
                )

                val noTransferItem = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = objectsId,
                    name = "Personal HUD",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerMask = noTransferMask,
                )
                val transferableItem = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = objectsId,
                    name = "Gift Box",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerMask = transferableMask,
                )

                // 1. Group-owned modifiable prim rejects no-transfer item without transmitting UpdateTaskInventory.
                sim.packets.clear()
                collectedNotices.clear()
                var groupThrew = false
                try {
                    session.copyInventoryToTask(1002L, noTransferItem)
                } catch (_: IllegalArgumentException) {
                    groupThrew = true
                }
                assertTrue("Expected group-owned prim to reject no-transfer item", groupThrew)
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                assertTrue(
                    "Expected NoTransferPermissionForObjectDrop notice, got $collectedNotices",
                    collectedNotices.any {
                        (it as? ViewerNotice.Error)?.typedReason ==
                            SessionNoticeReason.NoTransferPermissionForObjectDrop(noTransferItem.name)
                    },
                )

                // 2. Third-party modifiable prim rejects no-transfer item without transmitting UpdateTaskInventory.
                sim.packets.clear()
                collectedNotices.clear()
                var thirdPartyThrew = false
                try {
                    session.copyInventoryToTask(1003L, noTransferItem)
                } catch (_: IllegalArgumentException) {
                    thirdPartyThrew = true
                }
                assertTrue("Expected third-party prim to reject no-transfer item", thirdPartyThrew)
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                assertTrue(
                    collectedNotices.any {
                        (it as? ViewerNotice.Error)?.typedReason ==
                            SessionNoticeReason.NoTransferPermissionForObjectDrop(noTransferItem.name)
                    },
                )

                // 3. Only verified self-owned prims permit no-transfer items.
                sim.packets.clear()
                session.copyInventoryToTask(1001L, noTransferItem)
                val _ = sim.awaitState(what = "UpdateTaskInventory for self-owned no-transfer") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateTaskInventory }
                }

                sim.packets.clear()
                var pendingThrew = false
                try {
                    session.copyInventoryToTask(1004L, noTransferItem)
                } catch (_: IllegalArgumentException) {
                    pendingThrew = true
                }
                assertTrue("Unknown ownership cannot exempt no-transfer items", pendingThrew)
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })

                // 4. RLVa @rez=n blocks drops even on self-owned prims.
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@rez=n")
                sim.packets.clear()
                collectedNotices.clear()
                var rezBlocked = false
                try {
                    session.copyInventoryToTask(1001L, transferableItem)
                } catch (_: IllegalArgumentException) {
                    rezBlocked = true
                }
                assertTrue("Expected @rez=n to block copyInventoryToTask", rezBlocked)
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                assertTrue(
                    collectedNotices.any {
                        (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaRezRestricted
                    },
                )

                // 5. Lift @rez=n, apply @share=n: blocks group-owned & third-party, allows self-owned.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@rez=y,share=n")
                sim.packets.clear()
                collectedNotices.clear()
                var groupShareBlocked = false
                try {
                    session.copyInventoryToTask(1002L, transferableItem)
                } catch (_: IllegalArgumentException) {
                    groupShareBlocked = true
                }
                assertTrue("Expected @share=n to block group-owned drop", groupShareBlocked)
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                assertTrue(
                    collectedNotices.any {
                        (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaShareRestricted
                    },
                )

                sim.packets.clear()
                collectedNotices.clear()
                var thirdPartyShareBlocked = false
                try {
                    session.copyInventoryToTask(1003L, transferableItem)
                } catch (_: IllegalArgumentException) {
                    thirdPartyShareBlocked = true
                }
                assertTrue("Expected @share=n to block third-party drop", thirdPartyShareBlocked)
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })
                assertTrue(
                    collectedNotices.any {
                        (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaShareRestricted
                    },
                )

                sim.packets.clear()
                var pendingShareBlocked = false
                try {
                    session.copyInventoryToTask(1004L, transferableItem)
                } catch (_: IllegalArgumentException) {
                    pendingShareBlocked = true
                }
                assertTrue("Unknown ownership cannot exempt share restrictions", pendingShareBlocked)
                assertEquals(0, sim.packets.count { it.first == Msg.UpdateTaskInventory })

                // Self-owned drop still succeeds under @share=n.
                sim.packets.clear()
                session.copyInventoryToTask(1001L, noTransferItem)
                val _ = sim.awaitState(what = "UpdateTaskInventory for self-owned under @share=n") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateTaskInventory }
                }

                // 6. Per-resident @share:<ownerId>=add exception permits transferable drop to that owner's prim.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@share:$otherOwnerId=add")
                sim.packets.clear()
                session.copyInventoryToTask(1003L, transferableItem)
                val _ = sim.awaitState(what = "UpdateTaskInventory for exempted third-party owner") { f ->
                    f.packets.firstOrNull { it.first == Msg.UpdateTaskInventory }
                }
            } finally {
                noticeJob.cancel()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun removeTaskInventoryItemSchedulesAndCoalescesDelayedRequestTaskInventory() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                val localId = 6161L
                val objectId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = localId, fullId = objectId, ownerId = sim.agent))
                sim.packets.clear()

                session.removeTaskInventoryItem(localId = localId, objectId = objectId, itemId = UUID.randomUUID())
                scheduler.advanceTimeBy(100L)
                scheduler.runCurrent()
                session.removeTaskInventoryItem(localId = localId, objectId = objectId, itemId = UUID.randomUUID())

                val _ = sim.awaitState(what = "both RemoveTaskInventory packets") { f ->
                    f.packets.count { it.first == Msg.RemoveTaskInventory }.takeIf { it == 2 }
                }
                assertEquals(
                    "RequestTaskInventory must not be sent immediately after RemoveTaskInventory",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS - 1L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must still be pending before the debounce delay elapses",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )

                scheduler.advanceTimeBy(1L)
                scheduler.runCurrent()
                val reqPkt = sim.awaitState(what = "delayed RequestTaskInventory after delete") { f ->
                    f.packets.firstOrNull { it.first == Msg.RequestTaskInventory }
                }
                assertEquals(localId, parseRequestTaskInventoryLocalId(reqPkt.second))

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS * 2L)
                scheduler.runCurrent()
                assertEquals(
                    "Consecutive deletes on one prim must coalesce into a single RequestTaskInventory",
                    1,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun removeTaskInventoryItemSkipsDelayedRefreshAfterDisconnectOrCircuitSwitch() = runBlocking {
        // 1. Disconnecting before the delay elapses must prevent RequestTaskInventory.
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                val localId = 6262L
                val objectId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = localId, fullId = objectId, ownerId = sim.agent))
                sim.packets.clear()

                session.removeTaskInventoryItem(localId = localId, objectId = objectId, itemId = UUID.randomUUID())
                val _ = sim.awaitState(what = "RemoveTaskInventory before logout") { f ->
                    f.packets.firstOrNull { it.first == Msg.RemoveTaskInventory }
                }

                session.logout()
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must not be sent after disconnect",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
            } finally {
                sc.cancel()
            }
        }

        // 2. Switching circuits before the delay elapses must prevent RequestTaskInventory on the old circuit.
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val sc = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = stubHttp(), scope = sc)
            val replacementCircuit = Circuit(
                sc,
                InetSocketAddress("127.0.0.1", sim.socket.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login(sim))
                val _ = session.region.awaitState(what = "region connected") { it != null }
                val localId = 6363L
                val objectId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = localId, fullId = objectId, ownerId = sim.agent))
                sim.packets.clear()

                session.removeTaskInventoryItem(localId = localId, objectId = objectId, itemId = UUID.randomUUID())
                val _ = sim.awaitState(what = "RemoveTaskInventory before circuit swap") { f ->
                    f.packets.firstOrNull { it.first == Msg.RemoveTaskInventory }
                }

                val originalCircuit = session.circuit
                session.circuit = replacementCircuit
                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertEquals(
                    "RequestTaskInventory must not be sent after circuit switches",
                    0,
                    sim.packets.count { it.first == Msg.RequestTaskInventory },
                )
                session.circuit = originalCircuit
            } finally {
                replacementCircuit.close()
                session.logout()
                sc.cancel()
            }
        }
    }
}
