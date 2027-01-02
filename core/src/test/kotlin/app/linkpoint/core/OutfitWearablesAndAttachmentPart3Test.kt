package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.core.tools.GestureStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

class OutfitWearablesAndAttachmentPart3Test : OutfitWearablesAndAttachmentTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun wearOutfitFolderResultRejectsNonWearableAndBrokenGestureSubfoldersWithoutStripping(): Unit = runBlocking {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val nonWearableOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000621")
        val nonWearableSubId = UUID.fromString("00000000-0000-4000-8000-000000000622")
        val brokenGestureOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000623")
        val existingShirtId = UUID.fromString("10000000-0000-4000-8000-000000000621")
        val existingShirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000621")
        val existingGestureId = UUID.fromString("10000000-0000-4000-8000-000000000622")
        val existingGestureAssetId = UUID.fromString("20000000-0000-4000-8000-000000000622")
        val trashedGestureId = UUID.fromString("10000000-0000-4000-8000-000000000623")
        val missingGestureTargetId = UUID.fromString("10000000-0000-4000-8000-000000000624")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val requestedFolders = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    val folderResponses = requestedFolders.map { fid ->
                        val (cats, items) = when (fid) {
                            nonWearableOutfitId -> listOf(
                                mapOf("folder_id" to nonWearableSubId, "parent_id" to nonWearableOutfitId, "name" to "Docs", "type_default" to -1, "version" to 1),
                            ) to emptyList()

                            nonWearableSubId -> emptyList<Map<String, Any>>() to listOf(
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to nonWearableSubId,
                                    "name" to "Readme Notecard",
                                    "type" to 7,
                                    "inv_type" to 7,
                                    "flags" to 0,
                                    "asset_id" to UUID.randomUUID(),
                                ),
                            )

                            brokenGestureOutfitId -> emptyList<Map<String, Any>>() to listOf(
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to brokenGestureOutfitId,
                                    "name" to "Missing Gesture Link",
                                    "type" to 24,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to missingGestureTargetId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to brokenGestureOutfitId,
                                    "name" to "Trashed Gesture Link",
                                    "type" to 24,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to trashedGestureId,
                                ),
                            )

                            trashId -> emptyList<Map<String, Any>>() to listOf(
                                mapOf(
                                    "item_id" to trashedGestureId,
                                    "parent_id" to trashId,
                                    "name" to "Trashed Gesture",
                                    "type" to 21,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to UUID.randomUUID(),
                                ),
                            )

                            cofId -> emptyList<Map<String, Any>>() to listOf(
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to cofId,
                                    "name" to "Existing Shirt",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "asset_id" to existingShirtId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to cofId,
                                    "name" to "Existing Gesture",
                                    "type" to 24,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to existingGestureId,
                                ),
                            )

                            else -> emptyList<Map<String, Any>>() to emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to cats.size + items.size,
                            "categories" to cats,
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() +
                    InventoryFolder(trashId, rootId, "Trash", 14, 1) +
                    InventoryFolder(nonWearableOutfitId, myOutfitsId, "Notecards Only", -1, 1) +
                    InventoryFolder(brokenGestureOutfitId, myOutfitsId, "Broken Gestures", -1, 1)
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = folders,
                        activeGestures = listOf(existingGestureId to existingGestureAssetId),
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                val _ = sim.awaitPacket(Msg.AgentWearablesRequest)
                val wearablesPacket = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(1)
                    .uuid(existingShirtId)
                    .uuid(existingShirtAssetId)
                    .u8(WearableType.SHIRT.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket.toByteArray(), true))
                val _ = session.wornWearables.awaitStateValue(what = "initial worn shirt") { it[WearableType.SHIRT]?.firstOrNull() }
                session.fetchInventoryFolder(trashId)

                val nonWearableResult = session.wearOutfitFolderResult(nonWearableOutfitId, replace = true)
                assertTrue("Non-wearable subfolder outfit must fail, got $nonWearableResult", nonWearableResult is OutfitActionResult.Failed)

                val brokenResult = session.wearOutfitFolderResult(brokenGestureOutfitId, replace = true)
                assertTrue("Broken/trashed gesture-only outfit must fail, got $brokenResult", brokenResult is OutfitActionResult.Failed)

                // Existing shirt and gesture must remain untouched and no DeactivateGestures sent
                assertTrue(session.wornWearables.value[WearableType.SHIRT]?.any { it.itemId == existingShirtId } == true)
                assertTrue(session.activeGestures.value.any { it.itemId == existingGestureId })
                assertTrue(sim.packets.none { it.first == Msg.DeactivateGestures })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun batchedGestureHelpersChunkUdpPacketsAt255Entries(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(testHttp(sim), scope)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)

                val gestures = (1..260).map { idx ->
                    InventoryItem(
                        id = UUID(0x1000L, idx.toLong()),
                        parentId = rootId,
                        name = "Gesture $idx",
                        assetType = ViewerSession.AT_GESTURE,
                        invType = 20,
                        description = "",
                        assetId = UUID(0x2000L, idx.toLong()),
                    )
                }

                val activated = session.activateGesturesBatch(gestures)
                assertEquals(260, activated.size)
                assertEquals(260, session.activeGestures.value.size)

                val activateCounts = sim.awaitState(what = "2 chunked ActivateGestures packets") { f ->
                    val packets = f.packets.filter { it.first == Msg.ActivateGestures }
                    if (packets.size >= 2) {
                        packets.map { (_, payload) ->
                            val r = WireReader(payload)
                            r.uuid()
                            r.uuid()
                            r.u32()
                            r.u8()
                        }
                    } else {
                        null
                    }
                }
                assertEquals(listOf(255, 5), activateCounts)

                session.deactivateGesturesBatch(gestures.map { it.id })
                assertTrue(session.activeGestures.value.isEmpty())

                val deactivateCounts = sim.awaitState(what = "2 chunked DeactivateGestures packets") { f ->
                    val packets = f.packets.filter { it.first == Msg.DeactivateGestures }
                    if (packets.size >= 2) {
                        packets.map { (_, payload) ->
                            val r = WireReader(payload)
                            r.uuid()
                            r.uuid()
                            r.u32()
                            r.u8()
                        }
                    } else {
                        null
                    }
                }
                assertEquals(listOf(255, 5), deactivateCounts)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun activateGesturesBatchLoadsAssetsInParallelWithSingleCommit(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val gestureCount = 18
                val perRequestDelayMs = 60L
                val inFlight = AtomicInteger(0)
                val maxConcurrent = AtomicInteger(0)
                val requestCounts = ConcurrentHashMap<String, AtomicInteger>()

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                            Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                        )

                        url.startsWith("https://sim.test/asset?gesture_id=") -> {
                            val assetId = url.substringAfter("gesture_id=")
                            val _ = requestCounts.computeIfAbsent(assetId) { AtomicInteger(0) }.incrementAndGet()
                            val cur = inFlight.incrementAndGet()
                            maxConcurrent.accumulateAndGet(cur, Math::max)
                            try {
                                delay(perRequestDelayMs)
                            } finally {
                                val _ = inFlight.decrementAndGet()
                            }
                            HttpResponse(200, gestureAssetPayload("/trig_$assetId"))
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)
                val _ = withTimeout(5_000L) {
                    session.capabilities.first { it.containsKey("ViewerAsset") }
                }

                val gestures = (1..gestureCount).map { idx ->
                    InventoryItem(
                        id = UUID(0x3000L, idx.toLong()),
                        parentId = rootId,
                        name = "Gesture $idx",
                        assetType = ViewerSession.AT_GESTURE,
                        invType = 20,
                        description = "",
                        assetId = UUID(0x4000L, idx.toLong()),
                    )
                }

                val emissions = Collections.synchronizedList(ArrayList<List<app.linkpoint.core.tools.ActiveGesture>>())
                val collectorReady = CompletableDeferred<Unit>()
                val loadedEmissionSeen = CompletableDeferred<Unit>()
                val collectorJob = scope.launch {
                    session.activeGestures.collect { snapshot ->
                        val _ = emissions.add(snapshot)
                        if (!collectorReady.isCompleted) {
                            val _ = collectorReady.complete(Unit)
                        }
                        if (snapshot.count { it.loaded } == gestureCount &&
                            !loadedEmissionSeen.isCompleted
                        ) {
                            val _ = loadedEmissionSeen.complete(Unit)
                        }
                    }
                }
                withTimeout(5_000L) { collectorReady.await() }

                val startMs = System.currentTimeMillis()
                val activated = session.activateGesturesBatch(gestures)
                assertEquals(gestureCount, activated.size)

                val loadedList = withTimeout(5_000L) {
                    session.activeGestures.first { list -> list.size == gestureCount && list.all { it.loaded } }
                }
                val elapsedMs = System.currentTimeMillis() - startMs
                // The collector runs on Dispatchers.Default, so it may not have
                // processed the loaded emission yet even though the StateFlow
                // value already shows it; wait for it to observe that emission
                // before cancelling and counting emissions.
                withTimeout(5_000L) { loadedEmissionSeen.await() }
                collectorJob.cancel()

                assertEquals(gestures.map { it.id }, loadedList.map { it.itemId })
                for (g in loadedList) {
                    assertTrue("Gesture ${g.itemId} should be loaded", g.loaded)
                    assertEquals("/trig_${g.assetId}", g.trigger)
                }

                val peak = maxConcurrent.get()
                assertTrue(
                    "Expected concurrency in 2..${GESTURE_FETCH_CONCURRENCY}, got $peak",
                    peak in 2..GESTURE_FETCH_CONCURRENCY,
                )

                val loadedEmissions = emissions.filter { list -> list.any { it.loaded } }
                assertEquals(
                    "Expected a single batched _activeGestures emission for loaded gestures, got ${loadedEmissions.size}",
                    1,
                    loadedEmissions.size,
                )
                assertEquals(gestureCount, loadedEmissions.single().count { it.loaded })

                val sequentialFloorMs = gestureCount * perRequestDelayMs
                assertTrue(
                    "Expected parallel batch (${elapsedMs}ms) to beat sequential (${sequentialFloorMs}ms)",
                    elapsedMs < sequentialFloorMs * 3 / 4,
                )
                assertEquals(gestureCount, requestCounts.size)
                assertTrue(requestCounts.values.all { it.get() == 1 })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun fetchPendingGestureAssetsDeduplicatesOverlappingBatchAndBoundsConcurrency(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val gestureCount = 12
                val inFlight = AtomicInteger(0)
                val maxConcurrent = AtomicInteger(0)
                val requestCounts = ConcurrentHashMap<String, AtomicInteger>()
                val reachedConcurrency = CompletableDeferred<Unit>()
                val releaseGate = CompletableDeferred<Unit>()

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                            Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                        )

                        url.startsWith("https://sim.test/asset?gesture_id=") -> {
                            val assetId = url.substringAfter("gesture_id=")
                            val _ = requestCounts.computeIfAbsent(assetId) { AtomicInteger(0) }.incrementAndGet()
                            val cur = inFlight.incrementAndGet()
                            maxConcurrent.accumulateAndGet(cur, Math::max)
                            if (cur >= 2 && !reachedConcurrency.isCompleted) {
                                val _ = reachedConcurrency.complete(Unit)
                            }
                            try {
                                releaseGate.await()
                            } finally {
                                val _ = inFlight.decrementAndGet()
                            }
                            HttpResponse(200, gestureAssetPayload("/login_$assetId"))
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val loginGestures = (1..gestureCount).map { idx ->
                    UUID(0x5000L, idx.toLong()) to UUID(0x6000L, idx.toLong())
                }
                val overlappingItems = loginGestures.mapIndexed { idx, (itemId, assetId) ->
                    InventoryItem(
                        id = itemId,
                        parentId = rootId,
                        name = "Login Gesture ${idx + 1}",
                        assetType = ViewerSession.AT_GESTURE,
                        invType = 20,
                        description = "",
                        assetId = assetId,
                    )
                }

                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = skeletonFolders(),
                        activeGestures = loginGestures,
                    ),
                )
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)

                withTimeout(5_000L) { reachedConcurrency.await() }
                // Overlap activateGesturesBatch while fetchPendingGestureAssets is already in-flight.
                val _ = session.activateGesturesBatch(overlappingItems)
                val _ = releaseGate.complete(Unit)

                val loaded = withTimeout(5_000L) {
                    session.activeGestures.first { list -> list.size == gestureCount && list.all { it.loaded } }
                }

                assertEquals(loginGestures.map { it.first }, loaded.map { it.itemId })
                val peak = maxConcurrent.get()
                assertTrue(
                    "Expected concurrency in 2..${GESTURE_FETCH_CONCURRENCY}, got $peak",
                    peak in 2..GESTURE_FETCH_CONCURRENCY,
                )
                assertEquals(gestureCount, requestCounts.size)
                for ((assetId, count) in requestCounts) {
                    assertEquals("Expected asset $assetId to be fetched once, got ${count.get()}", 1, count.get())
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun queuedGestureBatchRechecksLoadedAssetAfterEarlierBatchReleasesClaim(): Unit = runBlocking {
        FakeSim().use { sim ->
            val delegate = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
            val holdTrackedBatch = AtomicBoolean(false)
            val heldBatch = CompletableDeferred<Pair<CoroutineContext, Runnable>>()
            lateinit var session: ViewerSession
            val dispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    val job = context[Job]
                    if (holdTrackedBatch.get() && job != null && job in session.gestureFetchJobs &&
                        heldBatch.complete(context to block)
                    ) {
                        return
                    }
                    delegate.dispatch(context, block)
                }
            }
            val scope = CoroutineScope(coroutineContext + SupervisorJob() + dispatcher)
            val releaseFirstFetch = CompletableDeferred<Unit>()
            val firstFetchStarted = CompletableDeferred<Unit>()
            val requestCount = AtomicInteger(0)
            val item = InventoryItem(
                id = UUID(0x6500L, 1L),
                parentId = rootId,
                name = "Overlapping gesture",
                assetType = ViewerSession.AT_GESTURE,
                invType = 20,
                description = "",
                assetId = UUID(0x6600L, 1L),
            )
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == "https://sim.test/asset?gesture_id=${item.assetId}" -> {
                        val request = requestCount.incrementAndGet()
                        if (request == 1) {
                            val _ = firstFetchStarted.complete(Unit)
                            releaseFirstFetch.await()
                        }
                        HttpResponse(200, gestureAssetPayload("/overlap"))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = if (url == "https://sim.test/seed") {
                    HttpResponse(200, Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray())
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }
            try {
                session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)
                val _ = session.capabilities.awaitState(what = "gesture ViewerAsset capability") {
                    it["ViewerAsset"] == "https://sim.test/asset"
                }
                val _ = session.capabilitiesSettled.awaitState(what = "initial capabilities settled") { it }
                // Let the login's empty pending-gesture pass run before adding test gestures.
                yield()

                val _ = session.activateGesturesBatch(listOf(item), syncCof = false)
                withTimeout(5_000L) { firstFetchStarted.await() }
                val firstJob = session.gestureFetchJobs.single()
                holdTrackedBatch.set(true)
                val _ = session.activateGesturesBatch(listOf(item), syncCof = false)
                val (secondContext, secondBlock) = withTimeout(5_000L) { heldBatch.await() }
                val secondJob = checkNotNull(secondContext[Job])

                // Let the first batch publish and release its item claim before running the
                // second batch, which captured the unloaded entry while the first was active.
                val _ = releaseFirstFetch.complete(Unit)
                withTimeout(5_000L) { firstJob.join() }
                assertTrue(session.activeGestures.value.single().loaded)
                assertFalse(session.gestureFetchInFlight.any { it.first == item.id })

                holdTrackedBatch.set(false)
                delegate.dispatch(secondContext, secondBlock)
                withTimeout(5_000L) { secondJob.join() }
                assertEquals("Queued stale batch must not refetch the loaded asset", 1, requestCount.get())
                assertTrue(session.activeGestures.value.single().loaded)
                assertFalse(session.gestureFetchInFlight.any { it.first == item.id })
            } finally {
                holdTrackedBatch.set(false)
                val _ = releaseFirstFetch.complete(Unit)
                scope.cancel()
            }
        }
    }

    @Test
    fun loadGestureAssetsBatchSkipsDeactivatedItemsAndIsolatesFailures(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val gestures = (1..6).map { idx ->
                    InventoryItem(
                        id = UUID(0x7000L, idx.toLong()),
                        parentId = rootId,
                        name = "Gesture $idx",
                        assetType = ViewerSession.AT_GESTURE,
                        invType = 20,
                        description = "",
                        assetId = UUID(0x8000L, idx.toLong()),
                    )
                }
                val deactivatedGesture = gestures[1]
                val failingGesture = gestures[3]
                val deactivatedFetchStarted = CompletableDeferred<Unit>()
                val releaseFetches = CompletableDeferred<Unit>()

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                            Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                        )

                        url.startsWith("https://sim.test/asset?gesture_id=") -> {
                            val assetId = url.substringAfter("gesture_id=")
                            if (assetId == deactivatedGesture.assetId.toString()) {
                                val _ = deactivatedFetchStarted.complete(Unit)
                            }
                            releaseFetches.await()
                            if (assetId == failingGesture.assetId.toString()) {
                                throw IllegalStateException("simulated fetch failure")
                            }
                            HttpResponse(200, gestureAssetPayload("/ok_$assetId"))
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)
                val _ = withTimeout(5_000L) {
                    session.capabilities.first { it.containsKey("ViewerAsset") }
                }

                val _ = session.activateGesturesBatch(gestures)
                withTimeout(5_000L) { deactivatedFetchStarted.await() }
                session.deactivateGesture(deactivatedGesture.id)
                val _ = releaseFetches.complete(Unit)

                val finalList = withTimeout(5_000L) {
                    session.activeGestures.first { list -> list.size == 5 && list.count { it.loaded } == 4 }
                }

                assertTrue(
                    "Deactivated gesture must not reappear after in-flight fetch completes",
                    finalList.none { it.itemId == deactivatedGesture.id },
                )
                val expectedOrder = gestures.filterNot { it.id == deactivatedGesture.id }.map { it.id }
                assertEquals(expectedOrder, finalList.map { it.itemId })
                val failedEntry = finalList.first { it.itemId == failingGesture.id }
                assertFalse("Failed gesture should remain unloaded", failedEntry.loaded)
                val succeeded = finalList.filterNot { it.itemId == failingGesture.id }
                assertEquals(4, succeeded.size)
                assertTrue(succeeded.all { it.loaded && it.trigger == "/ok_${it.assetId}" })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun playGestureItemOnInactiveGesturePlaysStepsWithoutActivatingOrHijackingChat(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val inactiveGesture = InventoryItem(
                    id = UUID(0x7100L, 1L),
                    parentId = rootId,
                    name = "Inactive Wave",
                    assetType = ViewerSession.AT_GESTURE,
                    invType = 20,
                    description = "",
                    assetId = UUID(0x8100L, 1L),
                )
                val payload = GestureEngine.serializeAsset(
                    GestureAsset(
                        trigger = "/wave",
                        replaceWith = "waves enthusiastically",
                        steps = listOf(GestureStep.Chat("one-shot wave")),
                    ),
                )
                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = when (url) {
                        "https://sim.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                        )

                        "https://sim.test/asset?gesture_id=${inactiveGesture.assetId}" -> HttpResponse(200, payload)

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)
                val _ = withTimeout(5_000L) {
                    session.capabilities.first { it.containsKey("ViewerAsset") }
                }

                session.playGestureItem(inactiveGesture)
                val _ = sim.awaitState(what = "one-shot gesture chat step") {
                    decodeChatFromViewerMessages(sim).firstOrNull { it == (0 to "one-shot wave") }
                }

                assertTrue(
                    "Playing an inactive gesture must not add it to activeGestures",
                    session.activeGestures.value.isEmpty(),
                )
                assertTrue(
                    "Playing an inactive gesture must not send ActivateGestures",
                    sim.packets.none { (msgId, _) -> msgId == Msg.ActivateGestures },
                )

                session.sendChat("/wave")
                val _ = sim.awaitState(what = "unmodified channel-0 chat after inactive preview") {
                    decodeChatFromViewerMessages(sim).firstOrNull { it == (0 to "/wave") }
                }
                assertTrue(
                    "Inactive gesture trigger must not replace outgoing local chat",
                    decodeChatFromViewerMessages(sim).none { (_, msg) -> msg == "waves enthusiastically" },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun activateGestureDeactivatedMidFetchDoesNotResurrectOrHijackChat(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val gesture = InventoryItem(
                    id = UUID(0x7100L, 2L),
                    parentId = rootId,
                    name = "Mid-Fetch Deactivate",
                    assetType = ViewerSession.AT_GESTURE,
                    invType = 20,
                    description = "",
                    assetId = UUID(0x8100L, 2L),
                )
                val fetchStarted = CompletableDeferred<Unit>()
                val releaseFetch = CompletableDeferred<Unit>()
                val payload = GestureEngine.serializeAsset(
                    GestureAsset(
                        trigger = "/cheer",
                        replaceWith = "cheers loudly",
                        steps = listOf(GestureStep.Chat("hooray!")),
                    ),
                )

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = when (url) {
                        "https://sim.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                        )

                        "https://sim.test/asset?gesture_id=${gesture.assetId}" -> {
                            val _ = fetchStarted.complete(Unit)
                            releaseFetch.await()
                            HttpResponse(200, payload)
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)
                val _ = withTimeout(5_000L) {
                    session.capabilities.first { it.containsKey("ViewerAsset") }
                }

                session.activateGesture(gesture)
                withTimeout(5_000L) { fetchStarted.await() }
                val fetchJobs = session.gestureFetchJobs.toList()
                assertTrue("Expected tracked gesture fetch job", fetchJobs.isNotEmpty())

                session.deactivateGesture(gesture.id)
                assertTrue(session.activeGestures.value.isEmpty())

                val _ = releaseFetch.complete(Unit)
                withTimeout(5_000L) { fetchJobs.forEach { it.join() } }

                assertTrue(
                    "Deactivated gesture must not reappear after in-flight single fetch completes",
                    session.activeGestures.value.isEmpty(),
                )

                session.sendChat("/cheer")
                val _ = sim.awaitState(what = "unmodified channel-0 chat after mid-fetch deactivation") {
                    decodeChatFromViewerMessages(sim).firstOrNull { it == (0 to "/cheer") }
                }
                assertTrue(
                    "Deactivated gesture trigger must not hijack outgoing local chat",
                    decodeChatFromViewerMessages(sim).none { (_, msg) -> msg == "cheers loudly" || msg == "hooray!" },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun activateGestureHydratesInPlaceAndHandlesDeactivateReactivateWithSameAssetId(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val gesture = InventoryItem(
                    id = UUID(0x7100L, 3L),
                    parentId = rootId,
                    name = "Hydrate Gesture",
                    assetType = ViewerSession.AT_GESTURE,
                    invType = 20,
                    description = "",
                    assetId = UUID(0x8100L, 3L),
                )
                val firstFetchStarted = CompletableDeferred<Unit>()
                val releaseFirstFetch = CompletableDeferred<Unit>()
                val fetchCount = AtomicInteger(0)
                val payload = GestureEngine.serializeAsset(
                    GestureAsset(
                        trigger = "/salute",
                        replaceWith = "salutes crisply",
                        steps = listOf(GestureStep.Chat("at attention!")),
                    ),
                )

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = when (url) {
                        "https://sim.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("ViewerAsset" to "https://sim.test/asset")).toByteArray(),
                        )

                        "https://sim.test/asset?gesture_id=${gesture.assetId}" -> {
                            val attempt = fetchCount.incrementAndGet()
                            if (attempt == 1) {
                                val _ = firstFetchStarted.complete(Unit)
                                releaseFirstFetch.await()
                            }
                            HttpResponse(200, payload)
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)
                val _ = withTimeout(5_000L) {
                    session.capabilities.first { it.containsKey("ViewerAsset") }
                }

                session.activateGesture(gesture)
                withTimeout(5_000L) { firstFetchStarted.await() }
                assertEquals(1, session.activeGestures.value.size)
                assertFalse("Active entry should start unloaded", session.activeGestures.value.single().loaded)

                // Deactivate and immediately re-activate with the same assetId while the first fetch is in flight.
                session.deactivateGesture(gesture.id)
                session.activateGesture(gesture)
                val _ = releaseFirstFetch.complete(Unit)

                val hydrated = withTimeout(5_000L) {
                    session.activeGestures.first { list -> list.size == 1 && list.single().loaded }
                }.single()
                assertEquals(gesture.id, hydrated.itemId)
                assertEquals(gesture.assetId, hydrated.assetId)
                assertEquals("/salute", hydrated.trigger)
                assertEquals("salutes crisply", hydrated.replaceWith)
                assertEquals(listOf(GestureStep.Chat("at attention!")), hydrated.steps)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun loadGestureAssetIgnoresStaleAssetIdAfterSaveGestureAsset(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val oldAssetId = UUID(0x8100L, 4L)
                val newAssetId = UUID(0x8100L, 5L)
                val gesture = InventoryItem(
                    id = UUID(0x7100L, 4L),
                    parentId = rootId,
                    name = "Editable Gesture",
                    assetType = ViewerSession.AT_GESTURE,
                    invType = 20,
                    description = "",
                    assetId = oldAssetId,
                    baseMask = 0x7FFFFFFF,
                    ownerMask = 0x7FFFFFFF,
                )
                val oldFetchStarted = CompletableDeferred<Unit>()
                val releaseOldFetch = CompletableDeferred<Unit>()
                val oldPayload = GestureEngine.serializeAsset(
                    GestureAsset(
                        trigger = "/old",
                        replaceWith = "old replacement",
                    ),
                )

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = when (url) {
                        "https://sim.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "ViewerAsset" to "https://sim.test/asset",
                                    "UpdateGestureAgentInventory" to "https://sim.test/update_gesture",
                                ),
                            ).toByteArray(),
                        )

                        "https://sim.test/asset?gesture_id=$oldAssetId" -> {
                            val _ = oldFetchStarted.complete(Unit)
                            releaseOldFetch.await()
                            HttpResponse(200, oldPayload)
                        }

                        "https://sim.test/update_gesture" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.test/upload_gesture")).toByteArray(),
                        )

                        "https://sim.test/upload_gesture" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(),
                        )

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim).copy(inventorySkeleton = skeletonFolders()))
                val _ = sim.awaitPacket(Msg.CompleteAgentMovement)
                val _ = withTimeout(5_000L) {
                    session.capabilities.first {
                        it.containsKey("ViewerAsset") && it.containsKey("UpdateGestureAgentInventory")
                    }
                }

                session.activateGesture(gesture)
                withTimeout(5_000L) { oldFetchStarted.await() }
                val oldFetchJobs = session.gestureFetchJobs.toList()
                assertTrue("Expected tracked gesture fetch job for old asset", oldFetchJobs.isNotEmpty())

                val savedAssetId = session.saveGestureAsset(
                    gesture,
                    GestureAsset(
                        trigger = "/new",
                        replaceWith = "new replacement",
                        steps = listOf(GestureStep.Chat("updated step")),
                    ),
                )
                assertEquals(newAssetId, savedAssetId)

                val _ = releaseOldFetch.complete(Unit)
                withTimeout(5_000L) { oldFetchJobs.forEach { it.join() } }

                val active = session.activeGestures.value.single()
                assertEquals(gesture.id, active.itemId)
                assertEquals(newAssetId, active.assetId)
                assertEquals("/new", active.trigger)
                assertEquals("new replacement", active.replaceWith)
                assertEquals(listOf(GestureStep.Chat("updated step")), active.steps)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultRejectsAllTrashedAndBrokenWearableAndAttachmentLinksWithoutStripping(): Unit = runBlocking {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val brokenOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000701")
        val existingShirtId = UUID.fromString("10000000-0000-4000-8000-000000000701")
        val existingShirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000701")
        val trashedShirtId = UUID.fromString("10000000-0000-4000-8000-000000000702")
        val trashedShirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000702")
        val trashedHatId = UUID.fromString("10000000-0000-4000-8000-000000000703")
        val missingAttachTargetId = UUID.fromString("10000000-0000-4000-8000-000000000704")
        val fetchedItemIds = java.util.Collections.synchronizedList(mutableListOf<UUID>())

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "FetchInventory2" to "https://sim.test/fetch_items",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val requestedFolders = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    val folderResponses = requestedFolders.map { fid ->
                        val items = when (fid) {
                            brokenOutfitId -> listOf(
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to brokenOutfitId,
                                    "name" to "Trashed Shirt Link",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "asset_id" to trashedShirtId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to brokenOutfitId,
                                    "name" to "Trashed Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to trashedHatId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to brokenOutfitId,
                                    "name" to "Deleted Attachment Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to missingAttachTargetId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to brokenOutfitId,
                                    "name" to "Null UUID Mesh Link",
                                    "type" to 24,
                                    "inv_type" to 22,
                                    "flags" to 0,
                                    "asset_id" to Messages.NULL_UUID,
                                ),
                            )

                            trashId -> listOf(
                                mapOf(
                                    "item_id" to trashedShirtId,
                                    "parent_id" to trashId,
                                    "name" to "Trashed Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "asset_id" to trashedShirtAssetId,
                                ),
                                mapOf(
                                    "item_id" to trashedHatId,
                                    "parent_id" to trashId,
                                    "name" to "Trashed Hat",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to UUID.randomUUID(),
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray())
                }

                "https://sim.test/fetch_items" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val reqItems = (req["items"] as List<*>).map { (it as Map<*, *>)["item_id"] as UUID }
                    fetchedItemIds.addAll(reqItems)
                    HttpResponse(200, Llsd.toXml(mapOf("items" to emptyList<Any>())).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(trashId, rootId, "Trash", 14, 1) +
                    InventoryFolder(brokenOutfitId, myOutfitsId, "All Broken Outfit", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }
                val _ = sim.awaitPacket(Msg.AgentWearablesRequest)
                val wearablesPacket = WireWriter()
                    .uuid(sim.agent)
                    .uuid(UUID.randomUUID())
                    .u32(1L)
                    .u8(1)
                    .uuid(existingShirtId)
                    .uuid(existingShirtAssetId)
                    .u8(WearableType.SHIRT.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket.toByteArray(), true))
                val _ = session.wornWearables.awaitStateValue(what = "initial worn shirt") { it[WearableType.SHIRT]?.firstOrNull() }
                session.fetchInventoryFolder(trashId)

                val result = session.wearOutfitFolderResult(brokenOutfitId, replace = true)
                assertTrue("All-trashed/broken outfit must fail, got $result", result is OutfitActionResult.Failed)
                assertTrue("FetchInventory2 must be queried for missing attachment link", missingAttachTargetId in fetchedItemIds)

                val errorNotice = notices.awaitStateValue(what = "broken outfit link notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Skipped 4 broken outfit links" in it.text }
                }
                assertTrue(errorNotice.text.contains("Skipped 4 broken outfit links"))
                assertTrue(
                    "Existing worn shirt must not be stripped when outfit has no valid items",
                    session.wornWearables.value[WearableType.SHIRT]?.any { it.itemId == existingShirtId } == true,
                )
                assertTrue("Must not send AgentIsNowWearing", sim.packets.none { it.first == Msg.AgentIsNowWearing })
                assertTrue("Must not send RezMultipleAttachmentsFromInv", sim.packets.none { it.first == Msg.RezMultipleAttachmentsFromInv })
                assertTrue("Must not send LinkInventoryItem", sim.packets.none { it.first == Msg.LinkInventoryItem })
                assertTrue("Must not record phantom pending attachments", session.wornAttachmentIds.value.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultEquipsOnlyValidItemsFromMixedBrokenAndTrashedOutfit(): Unit = runBlocking {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val mixedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000702")
        val validShirtId = UUID.fromString("10000000-0000-4000-8000-000000000711")
        val validShirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000711")
        val trashedPantsId = UUID.fromString("10000000-0000-4000-8000-000000000712")
        val trashedPantsAssetId = UUID.fromString("20000000-0000-4000-8000-000000000712")
        val validHatId = UUID.fromString("10000000-0000-4000-8000-000000000713")
        val trashedHatId = UUID.fromString("10000000-0000-4000-8000-000000000714")
        val missingAttachTargetId = UUID.fromString("10000000-0000-4000-8000-000000000715")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "FetchInventory2" to "https://sim.test/fetch_items",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val requestedFolders = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    val folderResponses = requestedFolders.map { fid ->
                        val items = when (fid) {
                            mixedOutfitId -> listOf(
                                mapOf(
                                    "item_id" to validShirtId,
                                    "parent_id" to mixedOutfitId,
                                    "name" to "Valid Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "asset_id" to validShirtAssetId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to mixedOutfitId,
                                    "name" to "Trashed Pants Link",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.PANTS.code,
                                    "asset_id" to trashedPantsId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to mixedOutfitId,
                                    "name" to "Valid Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to validHatId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to mixedOutfitId,
                                    "name" to "Trashed Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to trashedHatId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to mixedOutfitId,
                                    "name" to "Missing Hat Link",
                                    "type" to 24,
                                    "inv_type" to 22,
                                    "flags" to 0,
                                    "asset_id" to missingAttachTargetId,
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray())
                }

                "https://sim.test/fetch_items" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val reqItems = (req["items"] as List<*>).map { (it as Map<*, *>)["item_id"] as UUID }
                    val found = reqItems.mapNotNull { id ->
                        when (id) {
                            trashedPantsId -> mapOf(
                                "item_id" to trashedPantsId,
                                "parent_id" to trashId,
                                "name" to "Trashed Pants",
                                "type" to 5,
                                "inv_type" to 18,
                                "flags" to WearableType.PANTS.code,
                                "asset_id" to trashedPantsAssetId,
                            )

                            validHatId -> mapOf(
                                "item_id" to validHatId,
                                "parent_id" to objectsId,
                                "name" to "Valid Hat",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to UUID.randomUUID(),
                            )

                            trashedHatId -> mapOf(
                                "item_id" to trashedHatId,
                                "parent_id" to trashId,
                                "name" to "Trashed Hat",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to UUID.randomUUID(),
                            )

                            else -> null
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("items" to found)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(trashId, rootId, "Trash", 14, 1) +
                    InventoryFolder(objectsId, rootId, "Objects", 6, 1) +
                    InventoryFolder(mixedOutfitId, myOutfitsId, "Mixed Outfit", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }
                syncEmptyInitialWearables(sim, session)

                val result = session.wearOutfitFolderResult(mixedOutfitId, replace = false)
                assertTrue("Mixed outfit with valid items must succeed, got $result", result is OutfitActionResult.Success)
                assertEquals(2, (result as OutfitActionResult.Success).itemCount)

                val _ = notices.awaitStateValue(what = "3 skipped links notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Skipped 3 broken outfit links" in it.text }
                }
                assertTrue(session.wornWearables.value[WearableType.SHIRT]?.any { it.itemId == validShirtId } == true)
                assertTrue(session.wornWearables.value[WearableType.PANTS].isNullOrEmpty())

                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for valid hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { decodeRezMultipleAttachments(it.second) }
                }
                assertEquals(listOf(validHatId), rezzedIds)
                assertTrue(validHatId in session.wornAttachmentIds.value)
                assertFalse(trashedHatId in session.wornAttachmentIds.value)
                assertFalse(missingAttachTargetId in session.wornAttachmentIds.value)

                val linkedTargets = sim.awaitState(what = "COF links for valid outfit items") { f ->
                    f.packets.filter { it.first == Msg.LinkInventoryItem }
                        .map { decodeLinkInventoryItemTarget(it.second) }
                        .takeIf { validShirtId in it && validHatId in it }
                }
                assertFalse("Trashed pants must not link into COF", trashedPantsId in linkedTargets)
                assertFalse("Trashed hat must not link into COF", trashedHatId in linkedTargets)
                assertFalse("Missing attachment must not link into COF", missingAttachTargetId in linkedTargets)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultAllowsValidUnloadedAttachmentLinkWithoutItemFetchCap(): Unit = runBlocking {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val legacyOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000703")
        val unloadedHatTargetId = UUID.fromString("10000000-0000-4000-8000-000000000721")
        val trashedHatId = UUID.fromString("10000000-0000-4000-8000-000000000722")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val requestedFolders = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    val folderResponses = requestedFolders.map { fid ->
                        val items = when (fid) {
                            legacyOutfitId -> listOf(
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to legacyOutfitId,
                                    "name" to "Unloaded Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to unloadedHatTargetId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to legacyOutfitId,
                                    "name" to "Trashed Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to trashedHatId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to legacyOutfitId,
                                    "name" to "Null UUID Attachment Link",
                                    "type" to 24,
                                    "inv_type" to 17,
                                    "flags" to 0,
                                    "asset_id" to Messages.NULL_UUID,
                                ),
                            )

                            trashId -> listOf(
                                mapOf(
                                    "item_id" to trashedHatId,
                                    "parent_id" to trashId,
                                    "name" to "Trashed Hat",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to UUID.randomUUID(),
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(trashId, rootId, "Trash", 14, 1) +
                    InventoryFolder(legacyOutfitId, myOutfitsId, "Legacy OpenSim Outfit", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolder(trashId)

                val result = session.wearOutfitFolderResult(legacyOutfitId, replace = false)
                assertTrue("Valid unloaded attachment link must succeed without item-fetch cap, got $result", result is OutfitActionResult.Success)
                assertEquals(1, (result as OutfitActionResult.Success).itemCount)

                val _ = notices.awaitStateValue(what = "2 skipped links notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Skipped 2 broken outfit links" in it.text }
                }
                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for unloaded hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { decodeRezMultipleAttachments(it.second) }
                }
                assertEquals(listOf(unloadedHatTargetId), rezzedIds)
                assertTrue(unloadedHatTargetId in session.wornAttachmentIds.value)
                assertFalse(trashedHatId in session.wornAttachmentIds.value)
                assertFalse(Messages.NULL_UUID in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultPrefetchesAttachmentLinksAndFiltersTrashedAndBrokenItems(): Unit = runBlocking {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000704")
        val trashedShirtId = UUID.fromString("10000000-0000-4000-8000-000000000731")
        val trashedShirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000731")
        val validHatId = UUID.fromString("10000000-0000-4000-8000-000000000732")
        val trashedHatId = UUID.fromString("10000000-0000-4000-8000-000000000733")
        val missingAttachTargetId = UUID.fromString("10000000-0000-4000-8000-000000000734")
        val fetchedItemIds = java.util.Collections.synchronizedList(mutableListOf<UUID>())

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "FetchInventory2" to "https://sim.test/fetch_items",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val requestedFolders = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    val folderResponses = requestedFolders.map { fid ->
                        val items = when (fid) {
                            folderId -> listOf(
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to folderId,
                                    "name" to "Trashed Shirt Link",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "asset_id" to trashedShirtId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to folderId,
                                    "name" to "Valid Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to validHatId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to folderId,
                                    "name" to "Trashed Hat Link",
                                    "type" to 24,
                                    "inv_type" to 17,
                                    "flags" to 0,
                                    "asset_id" to trashedHatId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to folderId,
                                    "name" to "Broken Mesh Link",
                                    "type" to 24,
                                    "inv_type" to 22,
                                    "flags" to 0,
                                    "asset_id" to missingAttachTargetId,
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray())
                }

                "https://sim.test/fetch_items" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val reqItems = (req["items"] as List<*>).map { (it as Map<*, *>)["item_id"] as UUID }
                    fetchedItemIds.addAll(reqItems)
                    val found = reqItems.mapNotNull { id ->
                        when (id) {
                            trashedShirtId -> mapOf(
                                "item_id" to trashedShirtId,
                                "parent_id" to trashId,
                                "name" to "Trashed Shirt",
                                "type" to 5,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "asset_id" to trashedShirtAssetId,
                            )

                            validHatId -> mapOf(
                                "item_id" to validHatId,
                                "parent_id" to objectsId,
                                "name" to "Valid Hat",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to UUID.randomUUID(),
                            )

                            trashedHatId -> mapOf(
                                "item_id" to trashedHatId,
                                "parent_id" to trashId,
                                "name" to "Trashed Hat",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to UUID.randomUUID(),
                            )

                            else -> null
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("items" to found)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(trashId, rootId, "Trash", 14, 1) +
                    InventoryFolder(objectsId, rootId, "Objects", 6, 1) +
                    InventoryFolder(folderId, rootId, "Received Box", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }
                syncEmptyInitialWearables(sim, session)
                session.fetchInventoryFolder(folderId)

                val _ = session.wearFolderOutfitItemsResult(folderId)

                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for valid hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { decodeRezMultipleAttachments(it.second) }
                }
                assertTrue("FetchInventory2 must prefetch attachment links", validHatId in fetchedItemIds && missingAttachTargetId in fetchedItemIds)
                assertEquals(listOf(validHatId), rezzedIds)
                assertTrue(validHatId in session.wornAttachmentIds.value)
                assertFalse(trashedHatId in session.wornAttachmentIds.value)
                assertFalse(missingAttachTargetId in session.wornAttachmentIds.value)
                assertTrue(session.wornWearables.value.isEmpty())

                val _ = notices.awaitStateValue(what = "3 skipped links notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Skipped 3 broken outfit links" in it.text }
                }
                val linkedTargets = sim.awaitState(what = "COF link for valid hat") { f ->
                    f.packets.filter { it.first == Msg.LinkInventoryItem }
                        .map { decodeLinkInventoryItemTarget(it.second) }
                        .takeIf { validHatId in it }
                }
                assertFalse("Trashed shirt must not link into COF", trashedShirtId in linkedTargets)
                assertFalse("Trashed hat must not link into COF", trashedHatId in linkedTargets)
                assertFalse("Missing attachment must not link into COF", missingAttachTargetId in linkedTargets)
            } finally {
                scope.cancel()
            }
        }
    }
}
