package app.linkpoint.core.inventory

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AisClientPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun testRetriedDeleteReturning404After408IsTreatedAsSuccess() = runBlocking {
        var nowMs = 1_000L
        var calls = 0
        val client = AisClient(
            transport = FakeAisTransport { method, _, _, _ ->
                assertEquals("DELETE", method)
                calls++
                if (calls == 1) {
                    AisHttpResponse(408, "Request Timeout")
                } else {
                    AisHttpResponse(404, "Not Found")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 2,
            baseBackoffMs = 50L,
            clockMs = { nowMs },
            delayFn = { nowMs += it },
            jitterFraction = { 0.0 },
        )

        val result = client.deleteItemWithVersions("item-123")
        assertTrue("404 on retried DELETE after 408 must be treated as deleted", result.value)
        assertEquals(2, calls)

        // First-attempt 404 (without prior 408) must still throw AisHttpException(404) without retrying.
        var initial404Calls = 0
        val initial404Client = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                initial404Calls++
                AisHttpResponse(404, "Not Found")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 3,
            baseBackoffMs = 50L,
            clockMs = { nowMs },
            delayFn = { nowMs += it },
        )
        try {
            val _ = initial404Client.deleteItemWithVersions("missing-item")
            fail("Initial HTTP 404 on DELETE must still throw AisHttpException")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
        }
        assertEquals(1, initial404Calls)
    }

    @Test
    fun testRetriedDeleteFolderReturning404After408IsTreatedAsSuccess() = runBlocking {
        var nowMs = 1_000L
        var calls = 0
        val client = AisClient(
            transport = FakeAisTransport { method, url, _, _ ->
                assertEquals("DELETE", method)
                assertEquals("https://grid.example/ais/category/folder-123", url)
                calls++
                if (calls == 1) {
                    AisHttpResponse(408, "Request Timeout")
                } else {
                    AisHttpResponse(404, "Not Found")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 2,
            baseBackoffMs = 50L,
            clockMs = { nowMs },
            delayFn = { nowMs += it },
            jitterFraction = { 0.0 },
        )

        val result = client.deleteFolder("folder-123")
        assertTrue("404 on retried DELETE folder after 408 must be treated as deleted", result)
        assertEquals(2, calls)

        // First-attempt 404 (without prior 408) must still throw AisHttpException(404) without retrying.
        var initial404Calls = 0
        val initial404Client = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                initial404Calls++
                AisHttpResponse(404, "Not Found")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 3,
            baseBackoffMs = 50L,
            clockMs = { nowMs },
            delayFn = { nowMs += it },
        )
        try {
            val _ = initial404Client.deleteFolder("missing-folder")
            fail("Initial HTTP 404 on DELETE folder must still throw AisHttpException")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
        }
        assertEquals(1, initial404Calls)

        // Non-404 error (e.g. 403) must still propagate without retrying.
        var forbiddenCalls = 0
        val forbiddenClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                forbiddenCalls++
                AisHttpResponse(403, "Forbidden")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 3,
            baseBackoffMs = 50L,
            clockMs = { nowMs },
            delayFn = { nowMs += it },
        )
        try {
            val _ = forbiddenClient.deleteFolder("protected-folder")
            fail("HTTP 403 on DELETE folder must propagate AisHttpException")
        } catch (e: AisHttpException) {
            assertEquals(403, e.statusCode)
        }
        assertEquals(1, forbiddenCalls)
    }

    @Test
    fun testSharedThrottleWindowDelaysConcurrentDeletesDuring429RetryAfter() = runBlocking {
        val nowMs = java.util.concurrent.atomic.AtomicLong(10_000L)
        val firstGot429 = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseWindow = kotlinx.coroutines.CompletableDeferred<Unit>()
        val requestTimestamps = java.util.concurrent.ConcurrentHashMap<String, MutableList<Long>>()
        val recordedDelays = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val item1Attempts = java.util.concurrent.atomic.AtomicInteger(0)

        val transport = object : AisTransport {
            override suspend fun execute(
                method: String,
                url: String,
                body: String?,
                headers: Map<String, String>,
            ): AisHttpResponse {
                val itemId = url.substringAfterLast('/')
                requestTimestamps.computeIfAbsent(itemId) { java.util.concurrent.CopyOnWriteArrayList() } += nowMs.get()
                if (itemId == "item-1" && item1Attempts.incrementAndGet() == 1) {
                    throw AisHttpException(
                        statusCode = 429,
                        message = "Rate limited",
                        headers = mapOf("Retry-After" to "3"),
                        retryAfterMs = 3_000L,
                    )
                }
                return AisHttpResponse(200, "")
            }
        }

        val client = AisClient(
            transport = transport,
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 2,
            baseBackoffMs = 250L,
            maxRetryDelayMs = 10_000L,
            maxTotalRetryDurationMs = 20_000L,
            clockMs = { nowMs.get() },
            delayFn = { ms ->
                recordedDelays += ms
                val _ = firstGot429.complete(Unit)
                releaseWindow.await()
            },
            jitterFraction = { 0.0 },
        )

        val job1 = async { client.deleteItemWithVersions("item-1") }
        firstGot429.await()

        // Sibling request starts while 429 throttle window (10_000..13_000) is active
        val job2 = async { client.deleteItemWithVersions("item-2") }
        // Yield to let job2 hit awaitSharedThrottle
        repeat(5) { kotlinx.coroutines.yield() }
        assertNull(
            "Sibling DELETE must not fire while 429 Retry-After window is active",
            requestTimestamps["item-2"],
        )

        // Advance clock past the 3s Retry-After window and release both coroutines
        nowMs.set(13_000L)
        val _ = releaseWindow.complete(Unit)

        assertTrue(job1.await().value)
        assertTrue(job2.await().value)
        assertEquals(listOf(10_000L, 13_000L), requestTimestamps["item-1"])
        assertEquals(listOf(13_000L), requestTimestamps["item-2"])
        assertEquals(listOf(3_000L, 3_000L), recordedDelays.toList())
    }

    @Test
    fun testPermanent4xxErrorsAreNotRetriedAndCancellationAbortsImmediately() = runBlocking {
        for (status in listOf(400, 401, 403, 405, 415)) {
            var calls = 0
            val client = AisClient(
                transport = FakeAisTransport { _, _, _, _ ->
                    calls++
                    AisHttpResponse(status, "Client Error $status")
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 3,
                delayFn = { fail("Permanent HTTP $status must not trigger retry delay") },
            )
            try {
                val _ = client.renameItem("item-1", "Name")
                fail("Expected HTTP $status to throw")
            } catch (e: AisHttpException) {
                assertEquals(status, e.statusCode)
            }
            assertEquals("Permanent HTTP $status must not be retried", 1, calls)
        }

        // Coroutine cancellation during retry delay aborts immediately
        val enteredDelay = kotlinx.coroutines.CompletableDeferred<Unit>()
        var cancelCalls = 0
        val cancelClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                cancelCalls++
                AisHttpResponse(429, "Rate limited", headers = mapOf("Retry-After" to "5"))
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 3,
            delayFn = {
                val _ = enteredDelay.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            },
        )
        val job = launch {
            val _ = cancelClient.deleteItemWithVersions("item-cancel")
        }
        enteredDelay.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals("Cancelled retry must not issue additional transport calls", 1, cancelCalls)
    }

    @Test
    fun testUpdateCategoryThumbnailSerializesSetAndClearLlsd() = runBlocking {
        val folderId = "11111111-1111-4111-8111-111111111111"
        val thumbId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val recordedRequests = mutableListOf<Triple<String, String, String?>>()

        val client = AisClient(
            transport = FakeAisTransport { method, url, body, headers ->
                assertEquals(AisClient.CONTENT_TYPE_LLSD_XML, headers["Content-Type"])
                recordedRequests += Triple(method, url, body)
                AisHttpResponse(200, """{"category_id":"$folderId","_updated_category_versions":{"$folderId":7}}""")
            },
            capabilityUrl = "https://grid.example/ais",
        )

        val setRes = client.updateCategoryThumbnailWithVersions(folderId, thumbId)
        assertEquals(folderId, setRes.value)
        assertEquals(mapOf(folderId to 7), setRes.categoryVersions)
        assertTrue(setRes.usedAis)

        val clearRes = client.updateCategoryThumbnailWithVersions(folderId, null)
        assertEquals(folderId, clearRes.value)
        assertTrue(clearRes.usedAis)

        assertEquals(2, recordedRequests.size)
        assertEquals("PATCH", recordedRequests[0].first)
        assertEquals("https://grid.example/ais/category/$folderId", recordedRequests[0].second)
        val setMap = Llsd.parseXml(recordedRequests[0].third!!).asLlsdMap()!!
        assertEquals(thumbId, setMap["thumbnail"].asLlsdMap()?.get("asset_id"))

        assertEquals("PATCH", recordedRequests[1].first)
        assertEquals("https://grid.example/ais/category/$folderId", recordedRequests[1].second)
        val clearMap = Llsd.parseXml(recordedRequests[1].third!!).asLlsdMap()!!
        val clearedThumb = clearMap["thumbnail"].asLlsdMap()
        assertNotNull("Clear thumbnail must serialize an empty thumbnail map", clearedThumb)
        assertTrue("Clear thumbnail map must be empty", clearedThumb!!.isEmpty())
    }

    @Test
    fun testUpdateItemPropertiesWithVersionsSerializesThumbnailSetAndClear() = runBlocking {
        val itemId = "33333333-3333-4333-8333-333333333333"
        val thumbId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val recordedBodies = mutableListOf<String>()

        val client = AisClient(
            transport = FakeAisTransport { method, url, body, headers ->
                assertEquals("PATCH", method)
                assertEquals("https://grid.example/ais/item/$itemId", url)
                assertEquals(AisClient.CONTENT_TYPE_LLSD_XML, headers["Content-Type"])
                recordedBodies += body!!
                AisHttpResponse(200, """{"item_id":"$itemId"}""")
            },
            capabilityUrl = "https://grid.example/ais",
        )

        val setResult = client.updateItemPropertiesWithVersions(
            itemId,
            InventoryItemPropertiesUpdate(thumbnailId = thumbId),
        )
        assertEquals(itemId, setResult.value)

        val clearResult = client.updateItemPropertiesWithVersions(
            itemId,
            InventoryItemPropertiesUpdate(clearThumbnail = true),
        )
        assertEquals(itemId, clearResult.value)

        val setMap = Llsd.parseXml(recordedBodies[0]).asLlsdMap()!!
        assertEquals(thumbId, setMap["thumbnail"].asLlsdMap()?.get("asset_id"))

        val clearMap = Llsd.parseXml(recordedBodies[1]).asLlsdMap()!!
        val clearedThumb = clearMap["thumbnail"].asLlsdMap()
        assertNotNull("Clear item thumbnail must serialize an empty thumbnail map", clearedThumb)
        assertTrue("Clear item thumbnail map must be empty", clearedThumb!!.isEmpty())
    }

    @Test
    fun testUpdateItemThumbnailSerializesSetClearAndNilUuidLlsd() = runBlocking {
        val itemId = "33333333-3333-4333-8333-333333333333"
        val parentFolderId = "11111111-1111-4111-8111-111111111111"
        val thumbId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val recordedRequests = mutableListOf<Triple<String, String, String?>>()
        val notifiedVersions = mutableListOf<Map<String, Int>>()

        val client = AisClient(
            transport = FakeAisTransport { method, url, body, headers ->
                assertEquals(AisClient.CONTENT_TYPE_LLSD_XML, headers["Content-Type"])
                recordedRequests += Triple(method, url, body)
                AisHttpResponse(200, """{"item_id":"$itemId","_categories_versions":{"$parentFolderId":12}}""")
            },
            capabilityUrl = "https://grid.example/ais",
            onFolderVersionsUpdated = { notifiedVersions += it },
        )

        val setRes = client.updateItemThumbnailWithVersions(itemId, thumbId)
        assertEquals(itemId, setRes.value)
        assertEquals(mapOf(parentFolderId to 12), setRes.categoryVersions)
        assertTrue(setRes.usedAis)

        val clearRes = client.updateItemThumbnailWithVersions(itemId, null)
        assertEquals(itemId, clearRes.value)
        assertTrue(clearRes.usedAis)

        val nilRes = client.updateItemThumbnailWithVersions(itemId, Llsd.NIL_UUID)
        assertEquals(itemId, nilRes.value)
        assertTrue(nilRes.usedAis)

        assertEquals(3, recordedRequests.size)
        for (req in recordedRequests) {
            assertEquals("PATCH", req.first)
            assertEquals("https://grid.example/ais/item/$itemId", req.second)
        }
        val setMap = Llsd.parseXml(recordedRequests[0].third!!).asLlsdMap()!!
        assertEquals(thumbId, setMap["thumbnail"].asLlsdMap()?.get("asset_id"))

        val clearMap = Llsd.parseXml(recordedRequests[1].third!!).asLlsdMap()!!
        val clearedThumb = clearMap["thumbnail"].asLlsdMap()
        assertNotNull("Clear item thumbnail must serialize an empty thumbnail map", clearedThumb)
        assertTrue("Clear item thumbnail map must be empty", clearedThumb!!.isEmpty())

        val nilMap = Llsd.parseXml(recordedRequests[2].third!!).asLlsdMap()!!
        val nilThumb = nilMap["thumbnail"].asLlsdMap()
        assertNotNull("NIL_UUID item thumbnail must serialize an empty thumbnail map", nilThumb)
        assertTrue("NIL_UUID item thumbnail map must be empty", nilThumb!!.isEmpty())

        assertEquals(3, notifiedVersions.size)
        assertEquals(mapOf(parentFolderId to 12), notifiedVersions[0])
    }

    @Test
    fun testUpdateCategoryThumbnailWithVersionsExtractsTopLevelVersionFromJsonAndLlsdXml() = runBlocking {
        val folderId = "11111111-1111-4111-8111-111111111111"
        val thumbId = UUID.fromString("22222222-2222-4222-8222-222222222222")

        // JSON response with top-level version only (no _categories_versions, no category_id).
        val jsonNotified = mutableListOf<Map<String, Int>>()
        val jsonClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                AisHttpResponse(200, """{"version":9}""")
            },
            capabilityUrl = "https://grid.example/ais",
            onFolderVersionsUpdated = { jsonNotified += it },
        )
        val jsonRes = jsonClient.updateCategoryThumbnailWithVersions(folderId, thumbId)
        assertEquals(folderId, jsonRes.value)
        assertTrue(jsonRes.usedAis)
        assertEquals(mapOf(folderId to 9), jsonRes.categoryVersions)
        assertEquals(listOf(mapOf(folderId to 9)), jsonNotified)

        // LLSD XML response with top-level version only (no _categories_versions, no category_id).
        val xmlNotified = mutableListOf<Map<String, Int>>()
        val xmlClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                AisHttpResponse(200, Llsd.toXml(mapOf("version" to 11)))
            },
            capabilityUrl = "https://grid.example/ais",
            onFolderVersionsUpdated = { xmlNotified += it },
        )
        val xmlRes = xmlClient.updateCategoryThumbnailWithVersions(folderId, null)
        assertEquals(folderId, xmlRes.value)
        assertTrue(xmlRes.usedAis)
        assertEquals(mapOf(folderId to 11), xmlRes.categoryVersions)
        assertEquals(listOf(mapOf(folderId to 11)), xmlNotified)
    }

    @Test
    fun testMoveCategoryAttributesRootOnlyVersionToMovedFolderIdInJsonAndLlsdXml() = runBlocking {
        val movedFolderId = "11111111-1111-4111-8111-111111111111"
        val targetFolderId = "22222222-2222-4222-8222-222222222222"

        val jsonNotified = mutableListOf<Map<String, Int>>()
        val jsonClient = AisClient(
            transport = FakeAisTransport { method, url, _, _ ->
                assertEquals("PATCH", method)
                assertEquals("https://grid.example/ais/category/$movedFolderId", url)
                AisHttpResponse(200, """{"version":15}""")
            },
            capabilityUrl = "https://grid.example/ais",
            onFolderVersionsUpdated = { jsonNotified += it },
        )
        assertEquals(movedFolderId, jsonClient.moveCategory(movedFolderId, targetFolderId))
        assertEquals(listOf(mapOf(movedFolderId to 15)), jsonNotified)

        val xmlNotified = mutableListOf<Map<String, Int>>()
        val xmlClient = AisClient(
            transport = FakeAisTransport { method, url, _, _ ->
                assertEquals("PATCH", method)
                assertEquals("https://grid.example/ais/category/$movedFolderId", url)
                AisHttpResponse(200, Llsd.toXml(mapOf("version" to 19)))
            },
            capabilityUrl = "https://grid.example/ais",
            onFolderVersionsUpdated = { xmlNotified += it },
        )
        assertEquals(movedFolderId, xmlClient.moveCategory(movedFolderId, targetFolderId))
        assertEquals(listOf(mapOf(movedFolderId to 19)), xmlNotified)
    }

    @Test
    fun testMoveCategoryPreservesExplicitCategoriesVersionsMap() = runBlocking {
        val movedFolderId = "11111111-1111-4111-8111-111111111111"
        val sourceParentId = "22222222-2222-4222-8222-222222222222"
        val targetFolderId = "33333333-3333-4333-8333-333333333333"

        val jsonNotified = mutableListOf<Map<String, Int>>()
        val jsonClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                AisHttpResponse(
                    200,
                    """
                    {
                      "category_id": "$movedFolderId",
                      "version": 4,
                      "_categories_versions": {
                        "$sourceParentId": 7,
                        "$targetFolderId": 12,
                        "$movedFolderId": 9
                      }
                    }
                    """.trimIndent(),
                )
            },
            capabilityUrl = "https://grid.example/ais",
            onFolderVersionsUpdated = { jsonNotified += it },
        )
        assertEquals(movedFolderId, jsonClient.moveCategory(movedFolderId, targetFolderId))
        assertEquals(
            listOf(
                mapOf(
                    sourceParentId to 7,
                    targetFolderId to 12,
                    movedFolderId to 9,
                ),
            ),
            jsonNotified,
        )

        val xmlNotified = mutableListOf<Map<String, Int>>()
        val xmlClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                AisHttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "id" to UUID.fromString(movedFolderId),
                            "version" to 4,
                            "_categories_versions" to mapOf(
                                sourceParentId to 8,
                                targetFolderId to 13,
                            ),
                        ),
                    ),
                )
            },
            capabilityUrl = "https://grid.example/ais",
            onFolderVersionsUpdated = { xmlNotified += it },
        )
        assertEquals(movedFolderId, xmlClient.moveCategory(movedFolderId, targetFolderId))
        assertEquals(
            listOf(
                mapOf(
                    sourceParentId to 8,
                    targetFolderId to 13,
                    movedFolderId to 4,
                ),
            ),
            xmlNotified,
        )
    }

    @Test
    fun testExtractCategoryVersionsFromLlsdXmlResolvesRootIdAndIgnoresBlankKeys() {
        val client = AisClient(
            transport = FakeAisTransport { _, _, _, _ -> AisHttpResponse(200, "") },
            capabilityUrl = "https://grid.example/ais",
        )
        val rootUuid = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val rootId = rootUuid.toString()
        val folderId = "bbbbbbbb-cccc-4ddd-8eee-ffffffffffff"
        val fallbackId = "99999999-9999-4999-8999-999999999999"

        // Root id as LLSD <uuid> takes precedence over defaultFolderId.
        val uuidIdXml = Llsd.toXml(mapOf("id" to rootUuid, "version" to 21))
        assertEquals(
            mapOf(rootId to 21),
            client.extractCategoryVersions(uuidIdXml, defaultFolderId = fallbackId),
        )

        // Root id as LLSD <string> takes precedence over defaultFolderId.
        val stringIdXml = Llsd.toXml(mapOf("id" to rootId, "version" to 22))
        assertEquals(
            mapOf(rootId to 22),
            client.extractCategoryVersions(stringIdXml, defaultFolderId = fallbackId),
        )

        // Blank category_id and folder_id must not mask root id.
        val blankLeadingKeysXml = Llsd.toXml(
            mapOf(
                "category_id" to "   ",
                "folder_id" to "",
                "id" to rootUuid,
                "version" to 23,
            ),
        )
        assertEquals(
            mapOf(rootId to 23),
            client.extractCategoryVersions(blankLeadingKeysXml, defaultFolderId = fallbackId),
        )

        // Non-blank folder_id takes precedence over id when category_id is blank.
        val folderIdOverIdXml = Llsd.toXml(
            mapOf(
                "category_id" to "",
                "folder_id" to folderId,
                "id" to rootId,
                "version" to 24,
            ),
        )
        assertEquals(
            mapOf(folderId to 24),
            client.extractCategoryVersions(folderIdOverIdXml, defaultFolderId = fallbackId),
        )

        // Blank root id falls back to defaultFolderId.
        val blankAllKeysXml = Llsd.toXml(
            mapOf(
                "category_id" to "",
                "folder_id" to " ",
                "id" to "   ",
                "version" to 25,
            ),
        )
        assertEquals(
            mapOf(fallbackId to 25),
            client.extractCategoryVersions(blankAllKeysXml, defaultFolderId = fallbackId),
        )

        // Explicit _categories_versions and _embedded.categories take precedence over root version.
        val explicitPrecedenceXml = Llsd.toXml(
            mapOf(
                "id" to rootUuid,
                "version" to 5,
                "_categories_versions" to mapOf(rootId to 30),
                "_embedded" to mapOf(
                    "categories" to listOf(
                        mapOf("id" to folderId, "version" to 31),
                    ),
                ),
            ),
        )
        assertEquals(
            mapOf(rootId to 30, folderId to 31),
            client.extractCategoryVersions(explicitPrecedenceXml, defaultFolderId = fallbackId),
        )
    }

    @Test
    fun testTransientServerErrorsAndIoExceptionRetryWithIdenticalTidWithinBudget() = runBlocking {
        // Test createFolder, createLinkWithVersions, and postLinkChunk across IOException and HTTP 500/502/503/504
        val faults: List<Pair<String, () -> AisHttpResponse>> = listOf(
            "IOException" to { throw java.io.IOException("connection reset after commit") },
            "HTTP 500" to { AisHttpResponse(500, "Internal Server Error") },
            "HTTP 502" to { AisHttpResponse(502, "Bad Gateway") },
            "HTTP 503" to { AisHttpResponse(503, "Service Unavailable") },
            "HTTP 504" to { AisHttpResponse(504, "Gateway Timeout") },
        )

        for ((label, fault) in faults) {
            var nowMs = 1_000L
            val delays = mutableListOf<Long>()

            // 1. createFolder with plain http:// opaque capability URL preserved verbatim
            val folderUrls = mutableListOf<String>()
            val folderClient = AisClient(
                transport = FakeAisTransport { _, url, _, _ ->
                    folderUrls += url
                    if (folderUrls.size < 3) {
                        fault()
                    } else {
                        AisHttpResponse(201, """{"_embedded":{"categories":[{"category_id":"created-folder-1"}]}}""")
                    }
                },
                capabilityUrl = "http://sim.opensim.local:9000/caps/ais",
                maxRetryAttempts = 3,
                baseBackoffMs = 100L,
                maxRetryDelayMs = 5_000L,
                maxTotalRetryDurationMs = 10_000L,
                clockMs = { nowMs },
                delayFn = { ms ->
                    delays += ms
                    nowMs += ms
                },
                jitterFraction = { 0.0 },
            )
            assertEquals("$label createFolder should succeed on retry", "created-folder-1", folderClient.createFolder("parent-1", "Outfits", 47))
            assertEquals("$label createFolder should make 3 attempts", 3, folderUrls.size)
            assertEquals("$label createFolder must reuse exact same tid URL", 1, folderUrls.toSet().size)
            assertTrue(folderUrls[0].startsWith("http://sim.opensim.local:9000/caps/ais/category/parent-1?tid="))
            assertEquals(listOf(100L, 200L), delays)

            // 2. postLinkChunk (via createLinksWithVersions)
            delays.clear()
            val batchUrls = mutableListOf<String>()
            val batchClient = AisClient(
                transport = FakeAisTransport { _, url, _, _ ->
                    batchUrls += url
                    if (batchUrls.size == 1) {
                        fault()
                    } else {
                        AisHttpResponse(201, """{"_embedded":{"links":[{"item_id":"link-ok-1","target_id":"target-1"}]}}""")
                    }
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 50L,
                maxTotalRetryDurationMs = 5_000L,
                clockMs = { nowMs },
                delayFn = { ms ->
                    delays += ms
                    nowMs += ms
                },
                jitterFraction = { 0.0 },
            )
            val batchRes = batchClient.createLinksWithVersions("cof-1", listOf(AisLinkRequest("target-1", name = "Coat")))
            assertEquals(listOf("link-ok-1"), batchRes.value)
            assertEquals(2, batchUrls.size)
            assertEquals("$label postLinkChunk must reuse exact same tid URL", batchUrls[0], batchUrls[1])
            assertEquals(listOf(50L), delays)

            // 3. createLinkWithVersions (single link)
            val singleUrls = mutableListOf<String>()
            val singleClient = AisClient(
                transport = FakeAisTransport { _, url, _, _ ->
                    singleUrls += url
                    if (singleUrls.size == 1) {
                        fault()
                    } else {
                        AisHttpResponse(201, """{"_embedded":{"links":[{"item_id":"link-single-1","target_id":"target-2"}]}}""")
                    }
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 50L,
                clockMs = { nowMs },
                delayFn = { nowMs += it },
                jitterFraction = { 0.0 },
            )
            val singleRes = singleClient.createLinkWithVersions("cof-1", "target-2", name = "Hat")
            assertEquals("link-single-1", singleRes.value)
            assertEquals(2, singleUrls.size)
            assertEquals("$label createLinkWithVersions must reuse exact same tid URL", singleUrls[0], singleUrls[1])
        }

        // Verify maxRetryAttempts and maxTotalRetryDurationMs bounds stop retrying
        var budgetNowMs = 0L
        var attemptCount = 0
        val maxAttemptClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                attemptCount++
                throw java.io.IOException("persistent timeout")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 2,
            baseBackoffMs = 100L,
            maxTotalRetryDurationMs = 10_000L,
            clockMs = { budgetNowMs },
            delayFn = { budgetNowMs += it },
            jitterFraction = { 0.0 },
        )
        try {
            val _ = maxAttemptClient.createFolder("parent-1", "BudgetTest")
            fail("Expected IOException after maxRetryAttempts exhausted")
        } catch (e: java.io.IOException) {
            assertEquals("persistent timeout", e.message)
        }
        assertEquals("Initial call + 2 retries = 3 attempts", 3, attemptCount)

        var durationNowMs = 0L
        var durationAttempts = 0
        val durationBudgetClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                durationAttempts++
                durationNowMs += 150L
                AisHttpResponse(503, "Service Unavailable")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 5,
            baseBackoffMs = 100L,
            maxTotalRetryDurationMs = 200L,
            clockMs = { durationNowMs },
            delayFn = { durationNowMs += it },
            jitterFraction = { 0.0 },
        )
        try {
            val _ = durationBudgetClient.createLinksWithVersions("cof-1", listOf(AisLinkRequest("target-1", name = "Shirt")))
            fail("Expected AisHttpException(503) after maxTotalRetryDurationMs exhausted")
        } catch (e: AisHttpException) {
            assertEquals(503, e.statusCode)
        }
        assertEquals("Retry loop must stop once maxTotalRetryDurationMs is reached", 2, durationAttempts)
    }

    @Test
    fun testNonTidEndpointsDoNotRetryOnIoExceptionOrHttp5xx() = runBlocking {
        val faults: List<() -> AisHttpResponse> = listOf(
            { throw java.io.IOException("socket closed") },
            { AisHttpResponse(500, "Internal Server Error") },
            { AisHttpResponse(502, "Bad Gateway") },
            { AisHttpResponse(503, "Service Unavailable") },
            { AisHttpResponse(504, "Gateway Timeout") },
        )
        for (fault in faults) {
            var calls = 0
            val client = AisClient(
                transport = FakeAisTransport { _, _, _, _ ->
                    calls++
                    fault()
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 3,
                delayFn = { fail("Non-tid endpoint must not retry transient 5xx/IOException") },
            )
            try {
                val _ = client.renameItem("item-1", "New Name")
                fail("Expected failure on non-tid endpoint")
            } catch (_: Exception) {
                // expected
            }
            assertEquals("Non-tid endpoint must be invoked exactly once", 1, calls)
        }
    }

    @Test
    fun testPostLinkChunkHttp404MarksAfterTransientFaultOnlyAfterRetry() = runBlocking {
        // 1. First-attempt HTTP 404: no retries, afterTransientFault = false, responseBody preserved.
        var direct404Calls = 0
        val directClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                direct404Calls++
                AisHttpResponse(404, "Capability Not Found")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 3,
            delayFn = { fail("First-attempt HTTP 404 must not retry") },
        )
        try {
            val _ = directClient.createLinksWithVersions("cof-1", listOf(AisLinkRequest("target-1", name = "Shirt")))
            fail("Expected AisHttpException(404)")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
            assertFalse("Direct 404 must not set afterTransientFault", e.afterTransientFault)
            assertEquals("Capability Not Found", e.responseBody)
        }
        assertEquals(1, direct404Calls)

        // 2. Transient 503 followed by HTTP 404 on retry: afterTransientFault = true.
        var retry404Calls = 0
        val retryClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                retry404Calls++
                if (retry404Calls == 1) {
                    AisHttpResponse(503, "Service Unavailable")
                } else {
                    AisHttpResponse(404, "Not Found")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 3,
            baseBackoffMs = 10L,
            delayFn = {},
            jitterFraction = { 0.0 },
        )
        try {
            val _ = retryClient.createLinksWithVersions("cof-1", listOf(AisLinkRequest("target-1", name = "Shirt")))
            fail("Expected AisHttpException(404) after retried 503")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
            assertTrue("HTTP 404 following a transient 503 retry must set afterTransientFault", e.afterTransientFault)
            assertEquals("Not Found", e.responseBody)
        }
        assertEquals(2, retry404Calls)
    }

    @Test
    fun testDeletesRetryOnIoExceptionAndHttp5xxAndSucceed() = runBlocking {
        val faults: List<Pair<String, () -> AisHttpResponse>> = listOf(
            "IOException" to { throw java.io.IOException("connection reset") },
            "HTTP 500" to { AisHttpResponse(500, "Internal Server Error") },
            "HTTP 502" to { AisHttpResponse(502, "Bad Gateway") },
            "HTTP 503" to { AisHttpResponse(503, "Service Unavailable") },
            "HTTP 504" to { AisHttpResponse(504, "Gateway Timeout") },
        )
        for ((label, fault) in faults) {
            var nowMs = 1_000L
            var itemCalls = 0
            val itemClient = AisClient(
                transport = FakeAisTransport { method, url, _, _ ->
                    assertEquals("DELETE", method)
                    assertEquals("https://grid.example/ais/item/item-1", url)
                    itemCalls++
                    if (itemCalls == 1) {
                        fault()
                    } else {
                        AisHttpResponse(200, """{"_updated_category_versions":{"cof-1":12}}""")
                    }
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 25L,
                clockMs = { nowMs },
                delayFn = { nowMs += it },
                jitterFraction = { 0.0 },
            )
            val itemResult = itemClient.deleteItemWithVersions("item-1")
            assertTrue("deleteItemWithVersions must succeed after retrying $label", itemResult.value)
            assertEquals(mapOf("cof-1" to 12), itemResult.categoryVersions)
            assertEquals("deleteItemWithVersions must retry once after $label", 2, itemCalls)

            var folderCalls = 0
            val folderClient = AisClient(
                transport = FakeAisTransport { method, url, _, _ ->
                    assertEquals("DELETE", method)
                    assertEquals("https://grid.example/ais/category/folder-1", url)
                    folderCalls++
                    if (folderCalls == 1) fault() else AisHttpResponse(204, "")
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 25L,
                clockMs = { nowMs },
                delayFn = { nowMs += it },
                jitterFraction = { 0.0 },
            )
            assertTrue("deleteFolder must succeed after retrying $label", folderClient.deleteFolder("folder-1"))
            assertEquals("deleteFolder must retry once after $label", 2, folderCalls)

            var purgeCalls = 0
            val purgeClient = AisClient(
                transport = FakeAisTransport { method, url, _, _ ->
                    assertEquals("DELETE", method)
                    assertEquals("https://grid.example/ais/category/folder-1/children", url)
                    purgeCalls++
                    if (purgeCalls == 1) fault() else AisHttpResponse(204, "")
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 25L,
                clockMs = { nowMs },
                delayFn = { nowMs += it },
                jitterFraction = { 0.0 },
            )
            assertTrue("purgeFolder must succeed after retrying $label", purgeClient.purgeFolder("folder-1"))
            assertEquals("purgeFolder must retry once after $label", 2, purgeCalls)
        }
    }

    @Test
    fun testDeleteItemAndDeleteFolderRecoverFrom404AfterAmbiguousFaults() = runBlocking {
        val ambiguousFaults: List<Pair<String, () -> AisHttpResponse>> = listOf(
            "IOException" to { throw java.io.IOException("unexpected EOF") },
            "HTTP 500" to { AisHttpResponse(500, "Internal Server Error") },
            "HTTP 502" to { AisHttpResponse(502, "Bad Gateway") },
            "HTTP 503" to { AisHttpResponse(503, "Service Unavailable") },
            "HTTP 504" to { AisHttpResponse(504, "Gateway Timeout") },
        )
        for ((label, fault) in ambiguousFaults) {
            var nowMs = 1_000L
            var itemCalls = 0
            val itemClient = AisClient(
                transport = FakeAisTransport { method, _, _, _ ->
                    assertEquals("DELETE", method)
                    itemCalls++
                    if (itemCalls == 1) fault() else AisHttpResponse(404, "Not Found")
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 25L,
                clockMs = { nowMs },
                delayFn = { nowMs += it },
                jitterFraction = { 0.0 },
            )
            val itemResult = itemClient.deleteItemWithVersions("item-123")
            assertTrue("deleteItemWithVersions must treat 404 after $label as deleted", itemResult.value)
            assertEquals(2, itemCalls)

            var folderCalls = 0
            val folderClient = AisClient(
                transport = FakeAisTransport { method, _, _, _ ->
                    assertEquals("DELETE", method)
                    folderCalls++
                    if (folderCalls == 1) fault() else AisHttpResponse(404, "Not Found")
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 25L,
                clockMs = { nowMs },
                delayFn = { nowMs += it },
                jitterFraction = { 0.0 },
            )
            assertTrue("deleteFolder must treat 404 after $label as deleted", folderClient.deleteFolder("folder-123"))
            assertEquals(2, folderCalls)
        }
    }

    @Test
    fun testDeletesDoNotRecoverFrom404After429OrOnPurgeFolder() = runBlocking {
        var nowMs = 1_000L

        // 1. deleteItemWithVersions: 429 followed by 404 must throw AisHttpException(404) with afterTransientFault=false.
        var item429Calls = 0
        val item429Client = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                item429Calls++
                if (item429Calls == 1) AisHttpResponse(429, "Too Many Requests") else AisHttpResponse(404, "Not Found")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 2,
            baseBackoffMs = 25L,
            clockMs = { nowMs },
            delayFn = { nowMs += it },
            jitterFraction = { 0.0 },
        )
        try {
            val _ = item429Client.deleteItemWithVersions("item-429")
            fail("Expected AisHttpException(404) after HTTP 429 on deleteItemWithVersions")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
            assertFalse("404 after 429 must not mark afterTransientFault", e.afterTransientFault)
        }
        assertEquals(2, item429Calls)

        // 2. deleteFolder: 429 followed by 404 must throw AisHttpException(404) with afterTransientFault=false.
        var folder429Calls = 0
        val folder429Client = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                folder429Calls++
                if (folder429Calls == 1) AisHttpResponse(429, "Too Many Requests") else AisHttpResponse(404, "Not Found")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 2,
            baseBackoffMs = 25L,
            clockMs = { nowMs },
            delayFn = { nowMs += it },
            jitterFraction = { 0.0 },
        )
        try {
            val _ = folder429Client.deleteFolder("folder-429")
            fail("Expected AisHttpException(404) after HTTP 429 on deleteFolder")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
            assertFalse("404 after 429 must not mark afterTransientFault", e.afterTransientFault)
        }
        assertEquals(2, folder429Calls)

        // 3. purgeFolder: first-attempt 404 must throw without retrying.
        var purgeInitial404Calls = 0
        val purgeInitial404Client = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                purgeInitial404Calls++
                AisHttpResponse(404, "Not Found")
            },
            capabilityUrl = "https://grid.example/ais",
            maxRetryAttempts = 3,
            delayFn = { fail("First-attempt HTTP 404 on purgeFolder must not retry") },
        )
        try {
            val _ = purgeInitial404Client.purgeFolder("missing-folder")
            fail("Expected AisHttpException(404) on first-attempt purgeFolder 404")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
            assertFalse(e.afterTransientFault)
        }
        assertEquals(1, purgeInitial404Calls)

        // 4. purgeFolder: 404 after ambiguous faults (IOException, 408, 503) must still throw AisHttpException(404).
        val purgeAmbiguousFaults: List<Pair<String, () -> AisHttpResponse>> = listOf(
            "IOException" to { throw java.io.IOException("connection reset") },
            "HTTP 408" to { AisHttpResponse(408, "Request Timeout") },
            "HTTP 503" to { AisHttpResponse(503, "Service Unavailable") },
        )
        for ((label, fault) in purgeAmbiguousFaults) {
            var purgeRetry404Calls = 0
            val purgeRetryClient = AisClient(
                transport = FakeAisTransport { _, _, _, _ ->
                    purgeRetry404Calls++
                    if (purgeRetry404Calls == 1) fault() else AisHttpResponse(404, "Not Found")
                },
                capabilityUrl = "https://grid.example/ais",
                maxRetryAttempts = 2,
                baseBackoffMs = 25L,
                clockMs = { nowMs },
                delayFn = { nowMs += it },
                jitterFraction = { 0.0 },
            )
            try {
                val _ = purgeRetryClient.purgeFolder("folder-purge-404")
                fail("purgeFolder must not treat 404 after $label as success")
            } catch (e: AisHttpException) {
                assertEquals(404, e.statusCode)
                assertTrue("purgeFolder 404 after $label must preserve afterTransientFault", e.afterTransientFault)
            }
            assertEquals(2, purgeRetry404Calls)
        }
    }
}
