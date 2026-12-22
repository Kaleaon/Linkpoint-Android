package app.linkpoint.core.inventory

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.model.InventoryFolder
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

        val session = createTestViewerSession(http = FakeHttp(), scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        assertTrue(session.isEssentialPinnedFolder(mktRoot))
        assertFalse(session.isEssentialPinnedFolder(listingFolder))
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
}
