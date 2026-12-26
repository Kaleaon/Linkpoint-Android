package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.LandScriptObjectEntry
import app.linkpoint.core.model.ScriptResourceSummary
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AreaSearchSortMode
import app.linkpoint.core.scene.BatchObjectCostProgress
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParcelBudgetAggregator
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class ParcelBudgetInspectorTest {

    private fun face(texId: UUID) = FaceAppearance(
        textureId = texId,
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    private fun loginResult(
        sim: FakeSim,
        seedCap: String,
    ) = app.linkpoint.core.login.LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCap,
        firstName = "Budget",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun batchObjectCostChunksRequestsUsesVerbatimHttpCapCachesAndReusesHits() = runBlocking {
        val seedCapUrl = "http://127.0.0.1:9201/cap/seed"
        // Verbatim http:// capability URL (OpenSim / SL simulator capability) must never be blocked or rewritten
        val costCapUrl = "http://127.0.0.1:9201/cap/GetObjectCost"
        val requestedUrls = CopyOnWriteArrayList<String>()
        val chunkSizes = CopyOnWriteArrayList<Int>()
        val ids = (1..70).map { UUID.randomUUID() }

        val fakeHttp = FakeHttp { url, body ->
            requestedUrls += url
            when (url) {
                seedCapUrl -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("GetObjectCost" to costCapUrl)).toByteArray(Charsets.UTF_8),
                )

                costCapUrl -> {
                    val bodyText = body.orEmpty()
                    val parsedReq = Llsd.parseXml(bodyText) as? Map<*, *>
                    val reqIds = (parsedReq?.get("object_ids") as? List<*>)
                        ?.mapNotNull { runCatching { UUID.fromString(it.toString()) }.getOrNull() }
                        .orEmpty()
                    chunkSizes += reqIds.size
                    val respMap = reqIds.associate { id ->
                        val idx = ids.indexOf(id).coerceAtLeast(0) + 1
                        id.toString() to mapOf(
                            "streaming" to idx.toDouble(),
                            "physics" to 0.5,
                            "simulation" to 0.5,
                            "resource" to idx.toDouble(),
                        )
                    }
                    HttpResponse(200, Llsd.toXml(respMap).toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val sc = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(fakeHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(loginResult(sim, seedCap = seedCapUrl))
                val _ = session.capabilities.awaitStateValue(what = "GetObjectCost cap") { caps ->
                    if ("GetObjectCost" in caps) caps else null
                }

                ids.forEachIndexed { idx, uuid ->
                    val localId = 100L + idx
                    session.scene.putForTest(
                        SimObject(
                            localId = localId,
                            fullId = uuid,
                            pcode = PCode.PRIM,
                            position = Vec3(10f + idx, 20f, 25f),
                        ),
                    )
                }

                val progressEvents = CopyOnWriteArrayList<BatchObjectCostProgress>()
                val result = session.requestObjectCostsBatch(
                    objectIds = ids,
                    chunkSize = 32,
                    maxConcurrency = 2,
                    interChunkDelayMs = 0L,
                ) { progress ->
                    progressEvents += progress
                }

                assertTrue("Expected Available result", result is CapabilityResourceResult.Available)
                val costs = (result as CapabilityResourceResult.Available).data
                assertEquals(70, costs.size)
                assertEquals(listOf(32, 32, 6), chunkSizes.sortedDescending())
                assertTrue(
                    "Capability URL must be invoked verbatim with http:// scheme",
                    requestedUrls.count { it == costCapUrl } == 3,
                )
                assertTrue(progressEvents.isNotEmpty())
                assertEquals(70, progressEvents.last().completedCount)
                assertEquals(70, progressEvents.last().totalCount)

                // Verify SceneStore cached every cost entry
                val firstCached = session.scene.get(100L)?.costData
                assertNotNull(firstCached)
                assertEquals(1, firstCached!!.landImpact)

                // Second call with forceRefresh = false must reuse cache with zero new HTTP calls
                val callsBefore = requestedUrls.count { it == costCapUrl }
                val cachedResult = session.requestObjectCostsBatch(
                    objectIds = ids,
                    chunkSize = 32,
                    forceRefresh = false,
                )
                assertTrue(cachedResult is CapabilityResourceResult.Available)
                assertEquals(70, (cachedResult as CapabilityResourceResult.Available).data.size)
                assertEquals(callsBefore, requestedUrls.count { it == costCapUrl })
            } finally {
                closeTestResources(sc, dispatcher) { session.logout() }
            }
        }
    }

    @Test
    fun batchObjectCostReturnsCapabilityUnavailableWhenCapMissingAndSupportsCancellation() = runBlocking {
        val seedCapUrl = "http://127.0.0.1:9202/cap/seed"
        val fakeHttp = FakeHttp { url, _ ->
            when (url) {
                seedCapUrl -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val sc = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(fakeHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(loginResult(sim, seedCap = seedCapUrl))
                val _ = session.capabilitiesSettled.awaitState(what = "seed capability response settled") { it }
                val res = session.requestObjectCostsBatch(listOf(UUID.randomUUID()))
                assertTrue(
                    "Expected CapabilityUnavailable when GetObjectCost is absent",
                    res is CapabilityResourceResult.CapabilityUnavailable,
                )
            } finally {
                closeTestResources(sc, dispatcher) { session.logout() }
            }
        }

        // Cancellation test with slow chunk
        val slowSeedUrl = "http://127.0.0.1:9203/cap/seed"
        val slowCostUrl = "http://127.0.0.1:9203/cap/GetObjectCost"
        val requestCount = AtomicInteger(0)
        val firstChunkStarted = CompletableDeferred<Unit>()
        val allowChunkFinish = CompletableDeferred<Unit>()
        val slowHttp = FakeHttp { url, _ ->
            when (url) {
                slowSeedUrl -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("GetObjectCost" to slowCostUrl)).toByteArray(Charsets.UTF_8),
                )

                slowCostUrl -> {
                    requestCount.incrementAndGet()
                    val _ = firstChunkStarted.complete(Unit)
                    allowChunkFinish.await()
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val sc = CoroutineScope(SupervisorJob() + dispatcher)
            val session = createTestViewerSession(slowHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(loginResult(sim, seedCap = slowSeedUrl))
                val _ = session.capabilities.awaitStateValue(what = "GetObjectCost cap") { caps ->
                    if ("GetObjectCost" in caps) caps else null
                }
                val batchIds = (1..96).map { UUID.randomUUID() }
                val deferred = async {
                    session.requestObjectCostsBatch(
                        objectIds = batchIds,
                        chunkSize = 16,
                        maxConcurrency = 1,
                        interChunkDelayMs = 100L,
                    )
                }
                withTimeout(5_000L) { firstChunkStarted.await() }
                deferred.cancel()
                var cancelled = false
                try {
                    val _ = deferred.await()
                } catch (_: CancellationException) {
                    cancelled = true
                }
                assertTrue("Batch scan must propagate CancellationException", cancelled)
                assertTrue("Cancelled batch must stop issuing remaining chunks", requestCount.get() < 6)
                assertEquals("Exactly the blocked first chunk may have started", 1, requestCount.get())
            } finally {
                closeTestResources(sc, dispatcher) {
                    allowChunkFinish.cancel()
                    session.logout()
                }
            }
        }
    }

    private suspend fun closeTestResources(
        scope: CoroutineScope,
        dispatcher: ExecutorCoroutineDispatcher,
        logout: suspend () -> Unit,
    ) {
        try {
            logout()
        } finally {
            try {
                scope.cancel()
            } finally {
                dispatcher.close()
            }
        }
    }

    @Test
    fun cleanupClosesOwnedScopeAndExecutorEvenWhenLogoutThrows() = runBlocking {
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val job = SupervisorJob()
        val scope = CoroutineScope(job + dispatcher)
        val logoutFailure = IllegalStateException("fixture logout failed")
        try {
            val thrown = runCatching {
                closeTestResources(scope, dispatcher) { throw logoutFailure }
            }.exceptionOrNull()
            assertEquals(logoutFailure, thrown)
            assertTrue("Scope must be cancelled after a failed logout", job.isCancelled)
            assertTrue("Executor must be closed after a failed logout", executor.isShutdown)
        } finally {
            // Keep the regression itself leak-free when run against broken cleanup.
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun aggregatorJoinsLandResourcesDeduplicatesLinksetTextureVramAndSortsMetrics() {
        val scene = SceneStore()
        val sharedTex = UUID.randomUUID()
        val uniqueTex = UUID.randomUUID()
        val rootAId = UUID.randomUUID()
        val rootBId = UUID.randomUUID()

        // Linkset A: root + 1 child sharing sharedTex across faces (must count sharedTex ONCE!)
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = rootAId,
                pcode = PCode.PRIM,
                position = Vec3(50f, 50f, 25f),
                textures = TextureEntry(
                    default = face(sharedTex),
                    faces = mapOf(
                        0 to face(sharedTex),
                        1 to face(uniqueTex),
                    ),
                ),
                costData = ObjectCostData(
                    downloadWeight = 42.0,
                    physicsWeight = 8.0,
                    serverWeight = 2.0,
                    linkedSetResourceCost = 42.0,
                ),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 11L,
                fullId = UUID.randomUUID(),
                parentId = 10L,
                pcode = PCode.PRIM,
                position = Vec3(51f, 50f, 25f),
                textures = TextureEntry(
                    default = face(sharedTex),
                    faces = emptyMap(),
                ),
            ),
        )

        // Linkset B: low LI, high script memory
        scene.putForTest(
            SimObject(
                localId = 20L,
                fullId = rootBId,
                pcode = PCode.PRIM,
                position = Vec3(60f, 50f, 25f),
                textures = TextureEntry(
                    default = face(sharedTex),
                    faces = emptyMap(),
                ),
                costData = ObjectCostData(
                    downloadWeight = 2.0,
                    physicsWeight = 1.0,
                    serverWeight = 1.0,
                    linkedSetResourceCost = 2.0,
                ),
            ),
        )

        val scriptEntry = LandScriptObjectEntry(
            objectId = rootBId,
            name = "Scripted Vendor",
            parcelId = UUID.randomUUID(),
            parcelName = "Builder Sandbox",
            memoryBytes = 512L * 1024L,
            urls = 6,
        )
        val landReport = LandResourcesReport(
            summary = ScriptResourceSummary(
                usedMemoryBytes = 512L * 1024L,
                availableMemoryBytes = 4096L * 1024L,
                usedUrls = 6,
                availableUrls = 64,
            ),
            objects = listOf(scriptEntry),
        )

        val vramLookup: (UUID) -> Long? = { id ->
            when (id) {
                sharedTex -> 4L * 1024L * 1024L

                // 4 MB
                uniqueTex -> 2L * 1024L * 1024L

                // 2 MB
                else -> null
            }
        }

        val byLi = ParcelBudgetAggregator.buildSnapshot(
            scene = scene,
            referencePos = Vec3(50f, 50f, 25f),
            landResourcesReport = landReport,
            residentTextureBytesLookup = vramLookup,
            sortMetric = ParcelBudgetMetric.LAND_IMPACT,
        )
        assertEquals(2, byLi.rows.size)
        assertEquals(10L, byLi.rows.first().localId)
        assertEquals(2, byLi.rows.first().primCount)
        assertEquals(42, byLi.rows.first().landImpact)
        // Deduplicated VRAM for House: sharedTex (4MB) + uniqueTex (2MB) = 6MB (NOT 14MB)
        assertEquals(6L * 1024L * 1024L, byLi.rows.first().estimatedTextureVramBytes)
        assertEquals(2, byLi.rows.first().uniqueTextureCount)
        assertEquals(2, byLi.rows.first().residentTextureCount)
        assertEquals(0L, byLi.rows.first().scriptMemoryKb)

        // Sort by Script KB puts Scripted Vendor first with joined LandResources metrics
        val byScript = ParcelBudgetAggregator.sortRows(byLi.rows, ParcelBudgetMetric.SCRIPT_KB)
        assertEquals(20L, byScript.first().localId)
        assertEquals(512L, byScript.first().scriptMemoryKb)
        assertEquals(6, byScript.first().scriptUrls)

        // AreaSearchEngine exposes budget metrics and sorts by SCRIPT_KB
        val searchResults = AreaSearchEngine.search(
            scene = scene,
            query = AreaSearchQuery(
                sortMode = AreaSearchSortMode.SCRIPT_KB,
                minScriptMemoryKb = 256L,
            ),
            referencePos = Vec3(50f, 50f, 25f),
            landResourcesLookup = { id -> if (id == rootBId) scriptEntry else null },
            residentTextureBytesLookup = vramLookup,
        )
        assertEquals(1, searchResults.size)
        assertEquals(20L, searchResults.first().localId)
        assertEquals(512L, searchResults.first().scriptMemoryKb)
        assertEquals(6, searchResults.first().scriptUrls)
        assertEquals(4L * 1024L * 1024L, searchResults.first().estimatedTextureVramBytes)
    }

    @Test
    fun unnamedObjectsReturnBlankNameAndFormattersRespectExplicitLocale() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 77L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(10f, 10f, 25f),
            ),
        )

        val snapshot = ParcelBudgetAggregator.buildSnapshot(
            scene = scene,
            referencePos = Vec3(10f, 10f, 25f),
        )
        assertEquals(1, snapshot.rows.size)
        assertEquals("", snapshot.rows.first().name)

        val oneAndHalfMb = (1.5 * 1024.0 * 1024.0).toLong()
        assertEquals("1,5 MB", ParcelBudgetAggregator.formatBytesCompact(oneAndHalfMb, Locale.GERMANY))
        assertEquals("0 KB", ParcelBudgetAggregator.formatBytesCompact(0L, Locale.GERMANY))
        assertEquals(
            "1,5 MB",
            ParcelBudgetAggregator.formatMetricValue(
                metric = ParcelBudgetMetric.TEXTURE_VRAM,
                landImpact = 10,
                primCount = 2,
                scriptMemoryKb = 64L,
                textureVramBytes = oneAndHalfMb,
                combinedScore = 2.5,
                locale = Locale.GERMANY,
            ),
        )
        assertEquals(
            "2,5x",
            ParcelBudgetAggregator.formatMetricValue(
                metric = ParcelBudgetMetric.COMBINED,
                landImpact = 10,
                primCount = 2,
                scriptMemoryKb = 64L,
                textureVramBytes = oneAndHalfMb,
                combinedScore = 2.5,
                locale = Locale.GERMANY,
            ),
        )
    }
}
