package app.linkpoint.core.inventory

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.directDeliveryFolderFetcherOverride
import app.linkpoint.core.directDeliveryTransportOverride
import app.linkpoint.core.isEssentialPinnedFolder
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

class DirectDeliveryClientTest {

    private class RecordingDirectDeliveryTransport(
        private val handler: (method: String, url: String, body: String?, headers: Map<String, String>) -> DirectDeliveryHttpResponse,
    ) : DirectDeliveryTransport {
        data class Call(
            val method: String,
            val url: String,
            val body: String?,
            val headers: Map<String, String>,
        )

        val calls = mutableListOf<Call>()

        override suspend fun execute(
            method: String,
            url: String,
            body: String?,
            headers: Map<String, String>,
        ): DirectDeliveryHttpResponse {
            calls += Call(method, url, body, headers)
            return handler(method, url, body, headers)
        }
    }

    private class FakeHttp(
        private val onRequest: (method: String, url: String, maxResponseBytes: Int) -> HttpResponse = { _, _, _ ->
            HttpResponse(200, "{}".toByteArray())
        },
    ) : Http {
        var lastMaxResponseBytes: Int = -1
        var requestCount: Int = 0

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requestCount++
            lastMaxResponseBytes = maxResponseBytes
            return onRequest("GET", url, maxResponseBytes)
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requestCount++
            lastMaxResponseBytes = maxResponseBytes
            return onRequest("POST", url, maxResponseBytes)
        }

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requestCount++
            lastMaxResponseBytes = maxResponseBytes
            return onRequest(method, url, maxResponseBytes)
        }
    }

    @Test
    fun `Caps wantedFor includes DirectDelivery on Second Life and excludes OpenSim and LocalGrid`() {
        val slWanted = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        val unknownWanted = Caps.wantedFor(GridPlatform.UNKNOWN)
        val openSimWanted = Caps.wantedFor(GridPlatform.OPENSIM)
        val localWanted = Caps.wantedFor(GridPlatform.LOCAL)

        assertTrue(Caps.CAP_DIRECT_DELIVERY in slWanted)
        assertTrue(Caps.CAP_DIRECT_DELIVERY in unknownWanted)
        assertFalse(Caps.CAP_DIRECT_DELIVERY in openSimWanted)
        assertFalse(Caps.CAP_DIRECT_DELIVERY in localWanted)
    }

    @Test
    fun `merchant folder type constants, lookup, pinning, and protection match Second Life semantics`() {
        assertEquals(51, ViewerSession.FT_OUTBOX)
        assertEquals(53, ViewerSession.FT_MARKETPLACE_LISTINGS)
        assertEquals(54, ViewerSession.FT_MARKETPLACE_STOCK)
        assertEquals(55, ViewerSession.FT_MARKETPLACE_VERSION)

        val rootId = UUID.randomUUID()
        val mktRootId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()
        val stockFolderId = UUID.randomUUID()
        val outboxId = UUID.randomUUID()

        val mktRoot = InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1)
        val listingFolder = InventoryFolder(listingFolderId, mktRootId, "Cyber Jacket", -1, 1)
        val versionFolder = InventoryFolder(versionFolderId, listingFolderId, "v2.1", ViewerSession.FT_MARKETPLACE_VERSION, 1)
        val stockFolder = InventoryFolder(stockFolderId, versionFolderId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1)
        val outboxFolder = InventoryFolder(outboxId, rootId, "Merchant Outbox", ViewerSession.FT_OUTBOX, 1)

        // Root Marketplace Listings and Outbox remain protected; child listing/version/stock folders allow mutations.
        assertTrue(mktRoot.isProtectedDefault)
        assertTrue(outboxFolder.isProtectedDefault)
        assertFalse(listingFolder.isProtectedDefault)
        assertFalse(versionFolder.isProtectedDefault)
        assertFalse(stockFolder.isProtectedDefault)

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to mktRoot,
                listingFolderId to listingFolder,
                versionFolderId to versionFolder,
                stockFolderId to stockFolder,
            ),
        )
        assertEquals(mktRootId, state.marketplaceListingsFolderId())

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = FakeHttp(), scope = scope)
            assertTrue(session.isEssentialPinnedFolder(mktRoot))
            assertFalse(session.isEssentialPinnedFolder(listingFolder))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `DirectDeliveryClient parses merchant status for 200, 404, and throws on 500`() = runTest {
        val capUrl = "https://sim.agni.lindenlab.com/cap/direct-delivery"

        val merchantTransport = RecordingDirectDeliveryTransport { method, url, _, _ ->
            assertEquals("GET", method)
            assertEquals("$capUrl/merchant", url)
            DirectDeliveryHttpResponse(200, """{"is_merchant": true}""")
        }
        val merchantClient = DirectDeliveryClient(merchantTransport, capUrl)
        assertEquals(MarketplaceMerchantStatus.MERCHANT, merchantClient.getMerchantStatus())

        val notMerchantTransport = RecordingDirectDeliveryTransport { _, _, _, _ ->
            DirectDeliveryHttpResponse(404, """{"message": "Not a merchant"}""")
        }
        val notMerchantClient = DirectDeliveryClient(notMerchantTransport, capUrl)
        assertEquals(MarketplaceMerchantStatus.NOT_MERCHANT, notMerchantClient.getMerchantStatus())

        val serverErrorTransport = RecordingDirectDeliveryTransport { _, _, _, _ ->
            DirectDeliveryHttpResponse(503, """{"error": "SLM temporarily unavailable"}""")
        }
        val errorClient = DirectDeliveryClient(serverErrorTransport, capUrl)
        try {
            val _ = errorClient.getMerchantStatus()
            fail("Expected DirectDeliveryHttpException on HTTP 503")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(503, e.statusCode)
            assertTrue(e.message.orEmpty().contains("SLM temporarily unavailable"))
        }
    }

    @Test
    fun `DirectDeliveryClient parses listings, single listing update, and associate_inventory`() = runTest {
        val capUrl = "https://sim.agni.lindenlab.com/cap/direct-delivery/"
        val listingUuid = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val versionUuid = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val draftFolderUuid = UUID.fromString("33333333-3333-4333-8333-333333333333")

        val transport = RecordingDirectDeliveryTransport { method, url, body, _ ->
            when {
                method == "GET" && url.endsWith("/listings") -> DirectDeliveryHttpResponse(
                    200,
                    """
                    {
                      "listings": [
                        {
                          "id": 2849103,
                          "title": "Cyber Jacket v2.1 (FATPACK)",
                          "is_listed": true,
                          "edit_url": "https://marketplace.secondlife.com/merchants/store/products/2849103/edit",
                          "inventory_info": {
                            "listing_folder_id": "$listingUuid",
                            "version_folder_id": "$versionUuid"
                          }
                        },
                        {
                          "id": 2849218,
                          "title": "Neon Katana (No-Copy)",
                          "is_listed": false,
                          "inventory_info": {
                            "count_on_hand": 3
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                )

                method == "GET" && url.endsWith("/listing/2849218") -> DirectDeliveryHttpResponse(
                    200,
                    """
                    {
                      "listing": {
                        "id": 2849218,
                        "is_listed": false,
                        "inventory_info": { "count_on_hand": 3 }
                      }
                    }
                    """.trimIndent(),
                )

                method == "PUT" && url.endsWith("/listing/2849218") -> {
                    assertNotNull(body)
                    assertTrue(body!!.contains("\"is_listed\":true"))
                    assertTrue(body.contains("\"count_on_hand\":5"))
                    DirectDeliveryHttpResponse(
                        200,
                        """
                        {
                          "listing": {
                            "id": 2849218,
                            "is_listed": true,
                            "inventory_info": { "count_on_hand": 5 }
                          }
                        }
                        """.trimIndent(),
                    )
                }

                method == "PUT" && url.endsWith("/associate_inventory/2849999") -> {
                    assertNotNull(body)
                    assertTrue(body!!.contains(draftFolderUuid.toString()))
                    DirectDeliveryHttpResponse(
                        200,
                        """
                        {
                          "listing": {
                            "id": 2849999,
                            "is_listed": false,
                            "inventory_info": {
                              "listing_folder_id": "$draftFolderUuid",
                              "version_folder_id": "$versionUuid"
                            }
                          }
                        }
                        """.trimIndent(),
                    )
                }

                else -> DirectDeliveryHttpResponse(404, """{"error":"unknown endpoint $method $url"}""")
            }
        }

        val client = DirectDeliveryClient(transport, capUrl)

        val listings = client.getListings()
        assertEquals(2, listings.size)
        assertEquals(2849103, listings[0].listingId)
        assertEquals(listingUuid, listings[0].listingUuid)
        assertEquals(versionUuid, listings[0].versionFolderUuid)
        assertTrue(listings[0].isListed)
        assertEquals(MarketplaceListingStatus.ACTIVE, listings[0].status)
        assertNull(listings[0].countOnHand)

        assertEquals(2849218, listings[1].listingId)
        assertFalse(listings[1].isListed)
        assertEquals(MarketplaceListingStatus.INACTIVE, listings[1].status)
        assertEquals(3, listings[1].countOnHand)

        val fetched = client.getListing(2849218)
        assertEquals(2849218, fetched.listingId)
        assertEquals(3, fetched.countOnHand)

        val updated = client.updateListing(
            listingId = 2849218,
            isListed = true,
            countOnHand = 5,
        )
        assertTrue(updated.isListed)
        assertEquals(5, updated.countOnHand)

        val associated = client.associateInventory(
            listingId = 2849999,
            listingFolderId = draftFolderUuid,
            versionFolderId = versionUuid,
        )
        assertEquals(2849999, associated.listingId)
        assertEquals(draftFolderUuid, associated.listingUuid)
        assertEquals(versionUuid, associated.versionFolderUuid)
    }

    @Test
    fun `DirectDeliveryClient surfaces 4xx and 5xx errors clearly`() = runTest {
        val capUrl = "https://sim.agni.lindenlab.com/cap/direct-delivery"
        val transport = RecordingDirectDeliveryTransport { _, _, _, _ ->
            DirectDeliveryHttpResponse(422, """{"errors": ["Version folder is empty"]}""")
        }
        val client = DirectDeliveryClient(transport, capUrl)
        try {
            val _ = client.updateListing(listingId = 42, isListed = true)
            fail("Expected DirectDeliveryHttpException on 422")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(422, e.statusCode)
            assertTrue(e.message.orEmpty().contains("Version folder is empty"))
        }
    }

    @Test
    fun `HttpDirectDeliveryTransport enforces EndpointPolicy and Caps MAX_CAPABILITY_RESPONSE_BYTES`() = runTest {
        val fakeHttp = FakeHttp()
        val transport = HttpDirectDeliveryTransport(
            http = fakeHttp,
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        )

        // Private / loopback URLs must be blocked under PUBLIC_ONLY.
        try {
            val _ = transport.execute("GET", "https://127.0.0.1/cap/direct-delivery/merchant")
            fail("Expected EndpointBlockedException for loopback under PUBLIC_ONLY")
        } catch (_: EndpointBlockedException) {
            assertEquals(0, fakeHttp.requestCount)
        }

        // Public HTTPS URL succeeds and enforces Caps.MAX_CAPABILITY_RESPONSE_BYTES.
        val resp = transport.execute("GET", "https://sim.agni.lindenlab.com/cap/direct-delivery/merchant")
        assertEquals(200, resp.statusCode)
        assertEquals(Caps.MAX_CAPABILITY_RESPONSE_BYTES, fakeHttp.lastMaxResponseBytes)
    }

    @Test
    fun `ViewerSession blocks DirectDelivery requests on OpenSim and LocalGrid and updates state on Second Life`() = runTest {
        val fakeHttp = FakeHttp()
        val session = createTestViewerSession(http = fakeHttp, scope = backgroundScope)
        val calls = mutableListOf<String>()
        session.directDeliveryTransportOverride = RecordingDirectDeliveryTransport { method, url, _, _ ->
            calls += "$method $url"
            when {
                url.endsWith("/merchant") -> DirectDeliveryHttpResponse(200, """{"is_merchant":true}""")

                url.endsWith("/listings") -> DirectDeliveryHttpResponse(
                    200,
                    """{"listings":[{"id":101,"title":"Test Item","is_listed":false,"inventory_info":{"count_on_hand":2}}]}""",
                )

                url.endsWith("/listing/101") -> DirectDeliveryHttpResponse(
                    200,
                    """{"listing":{"id":101,"is_listed":true,"inventory_info":{"count_on_hand":4}}}""",
                )

                else -> DirectDeliveryHttpResponse(404, "{}")
            }
        }

        // OpenSim: must not send any DirectDelivery request.
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.OPENSIM,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://osgrid.example/cap/dd"),
        )
        session.refreshMarketplaceListings(force = true)
        assertTrue(calls.isEmpty())

        // LocalGrid: must not send any DirectDelivery request.
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.LOCAL,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://127.0.0.1/cap/dd"),
        )
        session.refreshMarketplaceListings(force = true)
        assertTrue(calls.isEmpty())

        // Second Life: refreshes listings and updates state on activate/sync.
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.SECOND_LIFE,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
        )
        session.refreshMarketplaceListings(force = true)
        assertEquals(MarketplaceMerchantStatus.MERCHANT, session.marketplaceListings.value.merchantStatus)
        assertEquals(1, session.marketplaceListings.value.listings.size)
        assertFalse(session.marketplaceListings.value.listings.first().isListed)

        val _ = session.setMarketplaceListingActive(listingId = 101, active = true)
        assertTrue(session.marketplaceListings.value.listings.first().isListed)
        assertEquals(4, session.marketplaceListings.value.listings.first().countOnHand)
    }

    @Test
    fun `DirectDeliveryClient attaches typed DirectDeliveryError on HTTP and JSON parse failures`() = runTest {
        val capUrl = "https://sim.agni.lindenlab.com/cap/direct-delivery"

        // HTTP 503 with server detail
        val http503Client = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(503, """{"error": "SLM maintenance"}""")
            },
            capUrl,
        )
        try {
            val _ = http503Client.getMerchantStatus()
            fail("Expected DirectDeliveryHttpException on 503")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(503, e.statusCode)
            assertEquals(DirectDeliveryError.HttpFailure(503, "SLM maintenance"), e.error)
            assertTrue(e.message.orEmpty().contains("GET /merchant"))
        }

        // HTTP 500 with blank body -> null serverDetail
        val http500BlankClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(500, "   ")
            },
            capUrl,
        )
        try {
            val _ = http500BlankClient.getListings()
            fail("Expected DirectDeliveryHttpException on 500")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.HttpFailure(500, null), e.error)
        }

        // HTTP 404/405/501 -> DirectDeliveryUnavailableException with HttpFailure + 200-char snippet cap
        val longDetail = "X".repeat(350)
        val unavailableClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(501, """{"message": "$longDetail"}""")
            },
            capUrl,
        )
        try {
            val _ = unavailableClient.getListing(12)
            fail("Expected DirectDeliveryUnavailableException on 501")
        } catch (e: DirectDeliveryUnavailableException) {
            assertEquals(501, e.statusCode)
            val err = e.error as DirectDeliveryError.HttpFailure
            assertEquals(501, err.statusCode)
            assertEquals(DirectDeliveryClient.MAX_ERROR_SNIPPET_CHARS, err.serverDetail?.length)
        }

        // Invalid JSON in /listings
        val invalidListingsJsonClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(200, "{not valid json")
            },
            capUrl,
        )
        try {
            val _ = invalidListingsJsonClient.getListings()
            fail("Expected DirectDeliveryHttpException on invalid JSON")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(200, e.statusCode)
            assertEquals(DirectDeliveryError.InvalidResponse, e.error)
            assertTrue(e.message.orEmpty().contains("Invalid JSON in /listings response"))
        }

        // Unexpected 'listings' field type in /listings
        val badListingsFieldClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(200, """{"listings": "not-an-array"}""")
            },
            capUrl,
        )
        try {
            val _ = badListingsFieldClient.getListings()
            fail("Expected DirectDeliveryHttpException on non-array listings")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.InvalidResponse, e.error)
            assertTrue(e.message.orEmpty().contains("Unexpected 'listings' field type"))
        }

        // Unexpected root JSON type in /listings
        val badRootJsonClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(200, "\"just-a-string\"")
            },
            capUrl,
        )
        try {
            val _ = badRootJsonClient.getListings()
            fail("Expected DirectDeliveryHttpException on non-object/array root")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.InvalidResponse, e.error)
            assertTrue(e.message.orEmpty().contains("Unexpected root JSON type"))
        }

        // Invalid JSON in single listing response
        val invalidSingleJsonClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(200, "not-json")
            },
            capUrl,
        )
        try {
            val _ = invalidSingleJsonClient.getListing(42)
            fail("Expected DirectDeliveryHttpException on invalid single listing JSON")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.InvalidResponse, e.error)
            assertTrue(e.message.orEmpty().contains("Invalid JSON in listing response"))
        }

        // Missing/invalid listing ID in single listing response
        val missingIdClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(200, """{"listing":{"id":0}}""")
            },
            capUrl,
        )
        try {
            val _ = missingIdClient.getListing(42)
            fail("Expected DirectDeliveryHttpException on missing listing ID")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.InvalidResponse, e.error)
            assertTrue(e.message.orEmpty().contains("Missing listing ID in SLM response"))
        }
    }

    @Test
    fun `DirectDeliverySessionDelegate emits typed DirectDeliveryError for unsupported grid, missing cap, HTTP, parse, and generic failures`() = runTest {
        val fakeHttp = FakeHttp()
        val session = createTestViewerSession(http = fakeHttp, scope = backgroundScope)

        // Unsupported grid (OpenSim & LocalGrid) on mutation
        for (platform in listOf(GridPlatform.OPENSIM, GridPlatform.LOCAL)) {
            session._gridCapabilityProfile.value = GridCapabilityProfile(
                platform = platform,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://example.invalid/cap/dd"),
            )
            try {
                val _ = session.setMarketplaceListingActive(listingId = 7, active = true)
                fail("Expected DirectDeliveryUnavailableException on $platform")
            } catch (e: DirectDeliveryUnavailableException) {
                assertEquals(403, e.statusCode)
                assertEquals(DirectDeliveryError.UnsupportedGrid(platform), e.error)
                assertTrue(e.message.orEmpty().contains(platform.name))
            }
        }

        // Missing DirectDelivery capability on Second Life
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.SECOND_LIFE,
            capabilities = emptyMap(),
        )
        session.refreshMarketplaceListings(force = true)
        assertEquals(DirectDeliveryError.MissingCapability, session.marketplaceListings.value.error)

        // HTTP failure during refresh
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.SECOND_LIFE,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
        )
        session.directDeliveryTransportOverride = RecordingDirectDeliveryTransport { _, _, _, _ ->
            DirectDeliveryHttpResponse(502, """{"error":"Bad gateway"}""")
        }
        session.refreshMarketplaceListings(force = true)
        assertEquals(
            DirectDeliveryError.HttpFailure(502, "Bad gateway"),
            session.marketplaceListings.value.error,
        )

        // Invalid JSON response during refresh
        session.directDeliveryTransportOverride = RecordingDirectDeliveryTransport { _, url, _, _ ->
            if (url.endsWith("/merchant")) {
                DirectDeliveryHttpResponse(200, """{"is_merchant":true}""")
            } else {
                DirectDeliveryHttpResponse(200, "{broken")
            }
        }
        session.refreshMarketplaceListings(force = true)
        assertEquals(DirectDeliveryError.InvalidResponse, session.marketplaceListings.value.error)

        // Generic runtime exception during refresh
        session.directDeliveryTransportOverride = object : DirectDeliveryTransport {
            override suspend fun execute(
                method: String,
                url: String,
                body: String?,
                headers: Map<String, String>,
            ): DirectDeliveryHttpResponse = throw IllegalStateException("internal transport crash")
        }
        session.refreshMarketplaceListings(force = true)
        assertEquals(DirectDeliveryError.LoadFailed, session.marketplaceListings.value.error)
    }

    @Test
    fun `syncMarketplaceListingStock force-fetches unfetched folder chain and pushes exact verified item count`() = runTest {
        val fakeHttp = FakeHttp()
        val session = createTestViewerSession(http = fakeHttp, scope = backgroundScope)
        val rootId = UUID.randomUUID()
        val mktRootId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()
        val stockFolderId = UUID.randomUUID()

        // Initially only root and top-level Marketplace Listings folder are loaded; listing/version/stock are unfetched.
        session._inventory.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingFolderId to InventoryFolder(listingFolderId, mktRootId, "Limited Sword", -1, 1, descendents = -1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId, mktRootId),
        )
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.SECOND_LIFE,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
        )
        session._marketplaceListings.value = MarketplaceListingsState(
            merchantStatus = MarketplaceMerchantStatus.MERCHANT,
            listings = listOf(
                MarketplaceListing(
                    listingId = 555,
                    listingUuid = listingFolderId,
                    versionFolderUuid = null,
                    isListed = true,
                    countOnHand = 99, // Stale server count must never be echoed back
                    title = "Limited Sword",
                ),
            ),
        )

        val fetchedFolders = mutableListOf<Pair<UUID, Boolean>>()
        val stockItems = (1..5).map { idx ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Sword #$idx",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            )
        }
        session.directDeliveryFolderFetcherOverride = { folderId, force ->
            fetchedFolders += folderId to force
            val cur = session._inventory.value
            when (folderId) {
                listingFolderId -> session._inventory.value = cur.copy(
                    folders = cur.folders + (
                        versionFolderId to InventoryFolder(
                            versionFolderId,
                            listingFolderId,
                            "v1.0",
                            ViewerSession.FT_MARKETPLACE_VERSION,
                            1,
                            descendents = -1,
                        )
                        ),
                    loaded = cur.loaded + listingFolderId,
                )

                versionFolderId -> session._inventory.value = cur.copy(
                    folders = cur.folders + (
                        stockFolderId to InventoryFolder(
                            stockFolderId,
                            versionFolderId,
                            "Stock",
                            ViewerSession.FT_MARKETPLACE_STOCK,
                            1,
                            descendents = 42, // Stale/mismatched descendents must be ignored
                        )
                        ),
                    loaded = cur.loaded + versionFolderId,
                )

                stockFolderId -> session._inventory.value = cur.copy(
                    items = cur.items + (stockFolderId to stockItems),
                    loaded = cur.loaded + stockFolderId,
                )
            }
        }

        val transport = RecordingDirectDeliveryTransport { method, url, body, _ ->
            assertEquals("PUT", method)
            assertTrue(url.endsWith("/listing/555"))
            assertTrue(body.orEmpty().contains("\"count_on_hand\":5"))
            assertTrue(body.orEmpty().contains(versionFolderId.toString()))
            // Server omits count_on_hand in response -> delegate preserves verified count 5
            DirectDeliveryHttpResponse(200, """{"listing":{"id":555,"is_listed":true}}""")
        }
        session.directDeliveryTransportOverride = transport

        val updated = session.syncMarketplaceListingStock(
            listingId = 555,
            listingFolderId = listingFolderId,
        )

        assertEquals(
            listOf(listingFolderId to true, versionFolderId to true, stockFolderId to true),
            fetchedFolders,
        )
        assertEquals(1, transport.calls.size)
        assertEquals(5, updated.countOnHand)
        assertEquals(5, session.marketplaceListings.value.listings.first { it.listingId == 555 }.countOnHand)
    }

    @Test
    fun `syncMarketplaceListingStock fails closed without HTTP call when Stock folder is missing or fetch fails or grid unsupported`() = runTest {
        val fakeHttp = FakeHttp()
        val session = createTestViewerSession(http = fakeHttp, scope = backgroundScope)
        val rootId = UUID.randomUUID()
        val mktRootId = UUID.randomUUID()
        val unlimitedListingId = UUID.randomUUID()
        val unlimitedVersionId = UUID.randomUUID()

        val transport = RecordingDirectDeliveryTransport { _, _, _, _ ->
            DirectDeliveryHttpResponse(200, "{}")
        }
        session.directDeliveryTransportOverride = transport

        // 1. OpenSim / LocalGrid guards prevent any folder fetches or HTTP calls.
        var fetchCalls = 0
        session.directDeliveryFolderFetcherOverride = { _, _ -> fetchCalls++ }
        for (platform in listOf(GridPlatform.OPENSIM, GridPlatform.LOCAL)) {
            session._gridCapabilityProfile.value = GridCapabilityProfile(
                platform = platform,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://example.invalid/cap/dd"),
            )
            try {
                val _ = session.syncMarketplaceListingStock(listingId = 701, listingFolderId = unlimitedListingId)
                fail("Expected DirectDeliveryUnavailableException on $platform")
            } catch (e: DirectDeliveryUnavailableException) {
                assertEquals(DirectDeliveryError.UnsupportedGrid(platform), e.error)
            }
        }
        assertEquals(0, fetchCalls)
        assertTrue(transport.calls.isEmpty())

        // 2. Unlimited listing with no FT_MARKETPLACE_STOCK folder -> MissingStockFolder, 0 HTTP calls.
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.SECOND_LIFE,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
        )
        session._inventory.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                unlimitedListingId to InventoryFolder(unlimitedListingId, mktRootId, "Copyable Jacket", -1, 1),
                unlimitedVersionId to InventoryFolder(unlimitedVersionId, unlimitedListingId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
            ),
            loaded = setOf(rootId, mktRootId),
        )
        session.directDeliveryFolderFetcherOverride = { folderId, _ ->
            session._inventory.value = session._inventory.value.copy(
                loaded = session._inventory.value.loaded + folderId,
            )
        }
        try {
            val _ = session.syncMarketplaceListingStock(
                listingId = 702,
                listingFolderId = unlimitedListingId,
                versionFolderId = unlimitedVersionId,
            )
            fail("Expected DirectDeliveryHttpException with MissingStockFolder")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.MissingStockFolder, e.error)
        }
        assertTrue(transport.calls.isEmpty())

        // 3. Folder fetch throws -> StockFolderFetchFailed, 0 HTTP calls.
        session.directDeliveryFolderFetcherOverride = { _, _ ->
            throw java.io.IOException("FetchInventoryDescendents2 timed out")
        }
        try {
            val _ = session.syncMarketplaceListingStock(
                listingId = 703,
                listingFolderId = unlimitedListingId,
                versionFolderId = unlimitedVersionId,
            )
            fail("Expected DirectDeliveryHttpException with StockFolderFetchFailed")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.StockFolderFetchFailed, e.error)
        }
        assertTrue(transport.calls.isEmpty())

        // 4. Folder fetch returns without marking folder loaded -> StockFolderFetchFailed, 0 HTTP calls.
        session._inventory.value = session._inventory.value.copy(loaded = setOf(rootId, mktRootId))
        session.directDeliveryFolderFetcherOverride = { _, _ -> }
        try {
            val _ = session.syncMarketplaceListingStock(
                listingId = 704,
                listingFolderId = unlimitedListingId,
                versionFolderId = unlimitedVersionId,
            )
            fail("Expected DirectDeliveryHttpException with StockFolderFetchFailed when folder not marked loaded")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.StockFolderFetchFailed, e.error)
        }
        assertTrue(transport.calls.isEmpty())
    }

    @Test
    fun `DirectDeliveryClient createListing sends POST listings, parses response, and maps HTTP errors`() = runTest {
        val capUrl = "https://sim.agni.lindenlab.com/cap/direct-delivery"
        val listingFolderId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val versionFolderId = UUID.fromString("55555555-5555-4555-8555-555555555555")

        val transport = RecordingDirectDeliveryTransport { method, url, body, headers ->
            assertEquals("POST", method)
            assertEquals("$capUrl/listings", url)
            assertEquals("application/json", headers["Content-Type"])
            assertNotNull(body)
            assertTrue(body!!.contains("\"listing_folder_id\":\"$listingFolderId\""))
            assertTrue(body.contains("\"version_folder_id\":\"$versionFolderId\""))
            assertTrue(body.contains("\"title\":\"Summer Sundress Pack\""))
            assertTrue(body.contains("\"is_listed\":false"))
            assertFalse(body.contains("\"id\":"))
            DirectDeliveryHttpResponse(
                201,
                """
                {
                  "listing": {
                    "id": 9104521,
                    "title": "Summer Sundress Pack",
                    "is_listed": false,
                    "edit_url": "https://marketplace.secondlife.com/merchants/store/products/9104521/edit",
                    "inventory_info": {
                      "listing_folder_id": "$listingFolderId",
                      "version_folder_id": "$versionFolderId"
                    }
                  }
                }
                """.trimIndent(),
            )
        }

        val client = DirectDeliveryClient(transport, capUrl)
        val created = client.createListing(
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
            title = "Summer Sundress Pack",
        )
        assertEquals(9104521, created.listingId)
        assertEquals(listingFolderId, created.listingUuid)
        assertEquals(versionFolderId, created.versionFolderUuid)
        assertFalse(created.isListed)
        assertEquals(MarketplaceListingStatus.INACTIVE, created.status)
        assertEquals("Summer Sundress Pack", created.title)

        // HTTP 422 error mapping
        val errorClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(422, """{"error":"Folder already associated"}""")
            },
            capUrl,
        )
        try {
            val _ = errorClient.createListing(listingFolderId = listingFolderId)
            fail("Expected DirectDeliveryHttpException on HTTP 422")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(422, e.statusCode)
            val err = e.error as DirectDeliveryError.HttpFailure
            assertEquals(422, err.statusCode)
            assertEquals("Folder already associated", err.serverDetail)
        }

        // Missing listing id in 201 response -> InvalidResponse
        val missingIdClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(201, """{"listing":{"is_listed":false}}""")
            },
            capUrl,
        )
        try {
            val _ = missingIdClient.createListing(listingFolderId = listingFolderId)
            fail("Expected DirectDeliveryHttpException on missing ID")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.InvalidResponse, e.error)
        }
    }

    @Test
    fun `DirectDeliveryClient deleteListing sends DELETE listing id and maps HTTP errors`() = runTest {
        val capUrl = "https://sim.agni.lindenlab.com/cap/direct-delivery"
        val transport = RecordingDirectDeliveryTransport { method, url, body, _ ->
            assertEquals("DELETE", method)
            assertEquals("$capUrl/listing/2849103", url)
            assertNull(body)
            DirectDeliveryHttpResponse(204, "")
        }

        val client = DirectDeliveryClient(transport, capUrl)
        client.deleteListing(2849103)
        assertEquals(1, transport.calls.size)

        val notFoundClient = DirectDeliveryClient(
            RecordingDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(404, """{"message":"Listing not found"}""")
            },
            capUrl,
        )
        try {
            notFoundClient.deleteListing(2849103)
            fail("Expected DirectDeliveryUnavailableException on HTTP 404")
        } catch (e: DirectDeliveryUnavailableException) {
            assertEquals(404, e.statusCode)
            val err = e.error as DirectDeliveryError.HttpFailure
            assertEquals("Listing not found", err.serverDetail)
        }
    }

    @Test
    fun `DirectDeliverySessionDelegate upserts on create, removes on disassociate without deleting inventory, and validates folders`() = runTest {
        val rootId = UUID.randomUUID()
        val mktRootId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()
        val itemId = UUID.randomUUID()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = FakeHttp(), scope = scope)
            session._gridCapabilityProfile.value = GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            )
            session._inventory.value = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                    listingFolderId to InventoryFolder(listingFolderId, mktRootId, "Summer Sundress Pack", -1, 1),
                ),
                loaded = setOf(rootId, mktRootId),
            )
            val fetchedFolders = mutableListOf<UUID>()
            session.directDeliveryFolderFetcherOverride = { folderId, _ ->
                fetchedFolders += folderId
                if (folderId == listingFolderId) {
                    session._inventory.value = session._inventory.value.copy(
                        folders = session._inventory.value.folders + (
                            versionFolderId to InventoryFolder(versionFolderId, listingFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1)
                            ),
                        loaded = session._inventory.value.loaded + listingFolderId,
                    )
                } else if (folderId == versionFolderId) {
                    session._inventory.value = session._inventory.value.copy(
                        items = session._inventory.value.items + (
                            versionFolderId to listOf(
                                InventoryItem(
                                    id = itemId,
                                    parentId = versionFolderId,
                                    name = "Sundress Mesh",
                                    assetType = 6,
                                    invType = 6,
                                    description = "",
                                    assetId = null,
                                ),
                            )
                            ),
                        loaded = session._inventory.value.loaded + versionFolderId,
                    )
                }
            }
            val transport = RecordingDirectDeliveryTransport { method, url, _, _ ->
                when {
                    method == "POST" && url.endsWith("/listings") -> DirectDeliveryHttpResponse(
                        201,
                        """{"listing":{"id":777123,"title":"Summer Sundress Pack","is_listed":false,"inventory_info":{"listing_folder_id":"$listingFolderId","version_folder_id":"$versionFolderId"}}}""",
                    )

                    method == "DELETE" && url.endsWith("/listing/777123") -> DirectDeliveryHttpResponse(204, "")

                    else -> DirectDeliveryHttpResponse(404, "{}")
                }
            }
            session.directDeliveryTransportOverride = transport

            // 1. Validate recursively fetches unloaded listing & version folders
            val report = session.validateMarketplaceListingFolder(listingFolderId)
            assertEquals(listOf(listingFolderId, versionFolderId), fetchedFolders)
            assertFalse(report.hasErrors)
            assertTrue(report.canCreateListing)
            assertEquals(1, report.totalItemCount)

            // 2. Create upserts new inactive listing into session state
            val created = session.createMarketplaceListing(listingFolderId)
            assertEquals(777123, created.listingId)
            assertEquals(1, session.marketplaceListings.value.listings.size)
            assertEquals(777123, session.marketplaceListings.value.listings.single().listingId)
            assertEquals(MarketplaceMerchantStatus.MERCHANT, session.marketplaceListings.value.merchantStatus)

            // 3. Disassociate removes SLM listing from state while keeping local inventory untouched
            session.disassociateMarketplaceListing(777123)
            assertTrue(session.marketplaceListings.value.listings.isEmpty())
            assertNotNull(session.inventory.value.folders[listingFolderId])
            assertNotNull(session.inventory.value.folders[versionFolderId])
            assertEquals(1, session.inventory.value.items[versionFolderId]?.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `syncMarketplaceListingStock excludes inventory links from countOnHand`() = runTest {
        val fakeHttp = FakeHttp()
        val session = createTestViewerSession(http = fakeHttp, scope = backgroundScope)
        val rootId = UUID.randomUUID()
        val mktRootId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()
        val stockFolderId = UUID.randomUUID()

        session._inventory.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingFolderId to InventoryFolder(listingFolderId, mktRootId, "Limited Relic", -1, 1),
                versionFolderId to InventoryFolder(versionFolderId, listingFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                stockFolderId to InventoryFolder(stockFolderId, versionFolderId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId, mktRootId),
        )
        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.SECOND_LIFE,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
        )
        session._marketplaceListings.value = MarketplaceListingsState(
            merchantStatus = MarketplaceMerchantStatus.MERCHANT,
            listings = listOf(
                MarketplaceListing(
                    listingId = 556,
                    listingUuid = listingFolderId,
                    versionFolderUuid = versionFolderId,
                    isListed = true,
                    countOnHand = 10,
                    title = "Limited Relic",
                ),
            ),
        )

        val stockContents = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Relic #1",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Relic #2",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Shortcut Item Link",
                assetType = 24, // AT_LINK
                invType = 6,
                description = "",
                assetId = null,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Shortcut Folder Link",
                assetType = 25, // AT_LINK_FOLDER
                invType = 8,
                description = "",
                assetId = null,
            ),
        )
        session.directDeliveryFolderFetcherOverride = { folderId, _ ->
            val cur = session._inventory.value
            session._inventory.value = cur.copy(
                items = if (folderId == stockFolderId) cur.items + (stockFolderId to stockContents) else cur.items,
                loaded = cur.loaded + folderId,
            )
        }

        val transport = RecordingDirectDeliveryTransport { method, url, body, _ ->
            assertEquals("PUT", method)
            assertTrue(url.endsWith("/listing/556"))
            assertTrue(body.orEmpty().contains("\"count_on_hand\":2"))
            DirectDeliveryHttpResponse(200, """{"listing":{"id":556,"is_listed":true}}""")
        }
        session.directDeliveryTransportOverride = transport

        val updated = session.syncMarketplaceListingStock(listingId = 556)
        assertEquals(2, updated.countOnHand)
        assertEquals(1, transport.calls.size)
    }

    @Test
    fun `createMarketplaceListing hydrates unloaded folder chain, excludes links, avoids redundant fetches, and fails closed`() = runTest {
        val fakeHttp = FakeHttp()
        val session = createTestViewerSession(http = fakeHttp, scope = backgroundScope)
        val rootId = UUID.randomUUID()
        val mktRootId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()
        val stockFolderId = UUID.randomUUID()

        session._gridCapabilityProfile.value = GridCapabilityProfile(
            platform = GridPlatform.SECOND_LIFE,
            capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
        )
        session._inventory.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                listingFolderId to InventoryFolder(listingFolderId, mktRootId, "Limited Lantern", -1, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId, mktRootId),
        )

        val fetchedFolders = mutableListOf<Pair<UUID, Boolean>>()
        val stockContents = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Lantern #1",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Lantern #2",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Lantern #3",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Item Link",
                assetType = 24,
                invType = 6,
                description = "",
                assetId = null,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = stockFolderId,
                name = "Folder Link",
                assetType = 25,
                invType = 8,
                description = "",
                assetId = null,
            ),
        )
        session.directDeliveryFolderFetcherOverride = { folderId, force ->
            fetchedFolders += folderId to force
            val cur = session._inventory.value
            when (folderId) {
                listingFolderId -> session._inventory.value = cur.copy(
                    folders = cur.folders + (
                        versionFolderId to InventoryFolder(
                            versionFolderId,
                            listingFolderId,
                            "v1.0",
                            ViewerSession.FT_MARKETPLACE_VERSION,
                            1,
                        )
                        ),
                    loaded = cur.loaded + listingFolderId,
                )

                versionFolderId -> session._inventory.value = cur.copy(
                    folders = cur.folders + (
                        stockFolderId to InventoryFolder(
                            stockFolderId,
                            versionFolderId,
                            "Stock",
                            ViewerSession.FT_MARKETPLACE_STOCK,
                            1,
                        )
                        ),
                    loaded = cur.loaded + versionFolderId,
                )

                stockFolderId -> session._inventory.value = cur.copy(
                    items = cur.items + (stockFolderId to stockContents),
                    loaded = cur.loaded + stockFolderId,
                )
            }
        }

        val transport = RecordingDirectDeliveryTransport { method, url, body, _ ->
            assertEquals("POST", method)
            assertTrue(url.endsWith("/listings"))
            assertTrue(body.orEmpty().contains("\"listing_folder_id\":\"$listingFolderId\""))
            assertTrue(body.orEmpty().contains("\"version_folder_id\":\"$versionFolderId\""))
            assertTrue(body.orEmpty().contains("\"title\":\"Limited Lantern\""))
            assertTrue(body.orEmpty().contains("\"count_on_hand\":3"))
            DirectDeliveryHttpResponse(
                201,
                """{"listing":{"id":888001,"title":"Limited Lantern","is_listed":false,"count_on_hand":3,"inventory_info":{"listing_folder_id":"$listingFolderId","version_folder_id":"$versionFolderId"}}}""",
            )
        }
        session.directDeliveryTransportOverride = transport

        // 1. Unloaded chain is hydrated and POST /listings gets non-null version_folder_id and non-link count_on_hand
        val created = session.createMarketplaceListing(listingFolderId)
        assertEquals(888001, created.listingId)
        assertEquals(3, created.countOnHand)
        assertEquals(
            listOf(listingFolderId to true, versionFolderId to true, stockFolderId to true),
            fetchedFolders,
        )
        assertEquals(1, transport.calls.size)

        // 2. Calling again when folders are already loaded does not trigger redundant fetches
        fetchedFolders.clear()
        val _ = session.createMarketplaceListing(listingFolderId)
        assertTrue(fetchedFolders.isEmpty())
        assertEquals(2, transport.calls.size)

        // 3. Explicit versionFolderId == listingFolderId only fetches once when unloaded
        val selfVersionListingId = UUID.randomUUID()
        session._inventory.value = session._inventory.value.copy(
            folders = session._inventory.value.folders + (
                selfVersionListingId to InventoryFolder(selfVersionListingId, mktRootId, "Flat Listing", -1, 1)
                ),
        )
        val selfFetched = mutableListOf<UUID>()
        session.directDeliveryFolderFetcherOverride = { folderId, _ ->
            selfFetched += folderId
            session._inventory.value = session._inventory.value.copy(
                loaded = session._inventory.value.loaded + folderId,
            )
        }
        val selfTransport = RecordingDirectDeliveryTransport { method, url, body, _ ->
            assertEquals("POST", method)
            assertTrue(url.endsWith("/listings"))
            assertTrue(body.orEmpty().contains("\"version_folder_id\":\"$selfVersionListingId\""))
            assertFalse(body.orEmpty().contains("count_on_hand"))
            DirectDeliveryHttpResponse(
                201,
                """{"listing":{"id":888002,"title":"Flat Listing","is_listed":false}}""",
            )
        }
        session.directDeliveryTransportOverride = selfTransport
        val _ = session.createMarketplaceListing(
            listingFolderId = selfVersionListingId,
            versionFolderId = selfVersionListingId,
        )
        assertEquals(listOf(selfVersionListingId), selfFetched)
        assertEquals(1, selfTransport.calls.size)

        // 4. Fetch failure fails closed with StockFolderFetchFailed and 0 HTTP calls
        val failingListingId = UUID.randomUUID()
        val failTransport = RecordingDirectDeliveryTransport { _, _, _, _ ->
            DirectDeliveryHttpResponse(201, "{}")
        }
        session.directDeliveryTransportOverride = failTransport
        session.directDeliveryFolderFetcherOverride = { _, _ ->
            throw java.io.IOException("FetchInventoryDescendents2 failed")
        }
        try {
            val _ = session.createMarketplaceListing(failingListingId)
            fail("Expected DirectDeliveryHttpException when listing folder fetch fails")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.StockFolderFetchFailed, e.error)
        }
        assertTrue(failTransport.calls.isEmpty())

        // 5. Unloaded after fetch fails closed with StockFolderFetchFailed and 0 HTTP calls
        session.directDeliveryFolderFetcherOverride = { _, _ -> }
        try {
            val _ = session.createMarketplaceListing(failingListingId)
            fail("Expected DirectDeliveryHttpException when listing folder remains unloaded")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(DirectDeliveryError.StockFolderFetchFailed, e.error)
        }
        assertTrue(failTransport.calls.isEmpty())

        // 6. CancellationException propagates without wrapping
        session.directDeliveryFolderFetcherOverride = { _, _ ->
            throw kotlinx.coroutines.CancellationException("cancelled")
        }
        try {
            val _ = session.createMarketplaceListing(failingListingId)
            fail("Expected CancellationException to propagate")
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected
        }
        assertTrue(failTransport.calls.isEmpty())
    }
}
