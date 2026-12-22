package app.linkpoint.core.inventory

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Caps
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

    private class FakeDirectDeliveryTransport(
        private val handler: suspend (method: String, url: String, body: String?, headers: Map<String, String>) -> DirectDeliveryHttpResponse,
    ) : DirectDeliveryTransport {
        data class RecordedCall(
            val method: String,
            val url: String,
            val body: String?,
            val headers: Map<String, String>,
        )

        val calls = mutableListOf<RecordedCall>()

        override suspend fun execute(
            method: String,
            url: String,
            body: String?,
            headers: Map<String, String>,
        ): DirectDeliveryHttpResponse {
            calls += RecordedCall(method, url, body, headers)
            return handler(method, url, body, headers)
        }
    }

    private class RecordingHttp(
        private val responder: (method: String, url: String, maxResponseBytes: Int) -> HttpResponse,
    ) : Http {
        var lastMethod: String? = null
        var lastUrl: String? = null
        var lastMaxResponseBytes: Int? = null

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            lastMethod = method
            lastUrl = url
            lastMaxResponseBytes = maxResponseBytes
            return responder(method, url, maxResponseBytes)
        }
    }

    @Test
    fun `Caps wantedFor includes DirectDelivery only on Second Life and omits on OpenSim and LocalGrid`() {
        assertTrue(Caps.CAP_DIRECT_DELIVERY in Caps.wantedFor(GridPlatform.SECOND_LIFE))
        assertFalse(Caps.CAP_DIRECT_DELIVERY in Caps.wantedFor(GridPlatform.OPENSIM))
        assertFalse(Caps.CAP_DIRECT_DELIVERY in Caps.wantedFor(GridPlatform.LOCAL))
    }

    @Test
    fun `merchant folder type constants match Second Life llfoldertype values`() {
        assertEquals(51, ViewerSession.FT_OUTBOX)
        assertEquals(53, ViewerSession.FT_MARKETPLACE_LISTINGS)
        assertEquals(54, ViewerSession.FT_MARKETPLACE_STOCK)
        assertEquals(55, ViewerSession.FT_MARKETPLACE_VERSION)
    }

    @Test
    fun `InventoryFolder protects root FT_MARKETPLACE_LISTINGS while allowing stock and version mutations`() {
        val rootMarketplace = InventoryFolder(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Marketplace Listings",
            typeDefault = ViewerSession.FT_MARKETPLACE_LISTINGS,
            version = 1,
        )
        val listingFolder = InventoryFolder(
            id = UUID.randomUUID(),
            parentId = rootMarketplace.id,
            name = "Cyber Jacket v2.1",
            typeDefault = -1,
            version = 1,
        )
        val versionFolder = InventoryFolder(
            id = UUID.randomUUID(),
            parentId = listingFolder.id,
            name = "v2.1",
            typeDefault = ViewerSession.FT_MARKETPLACE_VERSION,
            version = 1,
        )
        val stockFolder = InventoryFolder(
            id = UUID.randomUUID(),
            parentId = versionFolder.id,
            name = "Stock",
            typeDefault = ViewerSession.FT_MARKETPLACE_STOCK,
            version = 1,
        )

        assertTrue("Root FT_MARKETPLACE_LISTINGS (53) must remain protected", rootMarketplace.isProtectedDefault)
        assertFalse("Listing folder (-1) must be mutable", listingFolder.isProtectedDefault)
        assertFalse("Version folder (55) must be mutable", versionFolder.isProtectedDefault)
        assertFalse("Stock folder (54) must be mutable", stockFolder.isProtectedDefault)
    }

    @Test
    fun `InventoryState resolves marketplaceListingsFolderId and ViewerSession pins FT_MARKETPLACE_LISTINGS`() {
        val rootId = UUID.randomUUID()
        val mktId = UUID.randomUUID()
        val rootFolder = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        val mktFolder = InventoryFolder(mktId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1)
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to rootFolder, mktId to mktFolder),
        )

        assertEquals(mktId, state.marketplaceListingsFolderId())
        assertTrue(state.isProtectedFolder(mktId))

        val session = createTestViewerSession(
            http = RecordingHttp { _, _, _ -> HttpResponse(200, ByteArray(0)) },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        assertTrue(session.isEssentialPinnedFolder(mktFolder))
    }

    @Test
    fun `DirectDeliveryClient handles merchant enrolled, not enrolled, and HTTP errors`() = runTest {
        val capUrl = "https://sim1000.agni.lindenlab.com:12043/cap/dd-123/"

        val merchantClient = DirectDeliveryClient(
            transport = FakeDirectDeliveryTransport { method, url, _, _ ->
                assertEquals("GET", method)
                assertEquals("https://sim1000.agni.lindenlab.com:12043/cap/dd-123/merchant", url)
                DirectDeliveryHttpResponse(200, """{"merchant_id": 42}""")
            },
            capabilityUrl = capUrl,
        )
        assertEquals(MarketplaceMerchantStatus.MERCHANT, merchantClient.getMerchantStatus())

        val nonMerchantClient = DirectDeliveryClient(
            transport = FakeDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(404, """{"message": "Not a merchant"}""")
            },
            capabilityUrl = capUrl,
        )
        assertEquals(MarketplaceMerchantStatus.NOT_MERCHANT, nonMerchantClient.getMerchantStatus())

        val errorClient = DirectDeliveryClient(
            transport = FakeDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(503, """{"error": "SLM temporarily unavailable"}""")
            },
            capabilityUrl = capUrl,
        )
        try {
            val _ = errorClient.getMerchantStatus()
            fail("Expected DirectDeliveryHttpException for HTTP 503")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(503, e.statusCode)
            assertTrue(e.message.orEmpty().contains("SLM temporarily unavailable"))
        }
    }

    @Test
    fun `DirectDeliveryClient parses listings, single listing, updateListing, and associateInventory`() = runTest {
        val listingFolderId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val versionFolderId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val listingUuid = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val transport = FakeDirectDeliveryTransport { method, url, _, _ ->
            when {
                method == "GET" && url.endsWith("/listings") -> DirectDeliveryHttpResponse(
                    200,
                    """
                    {
                      "listings": [
                        {
                          "id": 2849103,
                          "listing_uuid": "$listingUuid",
                          "title": "Cyber Jacket v2.1 (FATPACK)",
                          "is_listed": true,
                          "edit_url": "https://marketplace.secondlife.com/merchants/1/store/products/2849103/edit",
                          "inventory_info": {
                            "listing_folder_id": "$listingFolderId",
                            "version_folder_id": "$versionFolderId"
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
                        "title": "Neon Katana (No-Copy)",
                        "is_listed": false,
                        "inventory_info": {
                          "count_on_hand": 3
                        }
                      }
                    }
                    """.trimIndent(),
                )

                method == "PUT" && url.endsWith("/listing/2849218") -> DirectDeliveryHttpResponse(
                    200,
                    """
                    {
                      "listing": {
                        "id": 2849218,
                        "title": "Neon Katana (No-Copy)",
                        "is_listed": true,
                        "inventory_info": {
                          "version_folder_id": "$versionFolderId",
                          "count_on_hand": 5
                        }
                      }
                    }
                    """.trimIndent(),
                )

                method == "PUT" && url.endsWith("/associate_inventory/2849999") -> DirectDeliveryHttpResponse(
                    200,
                    """
                    {
                      "listing": {
                        "id": 2849999,
                        "title": "Mesh Loft Skybox Draft",
                        "is_listed": false,
                        "inventory_info": {
                          "listing_folder_id": "$listingFolderId",
                          "version_folder_id": "$versionFolderId"
                        }
                      }
                    }
                    """.trimIndent(),
                )

                else -> DirectDeliveryHttpResponse(404, """{"message": "Not found"}""")
            }
        }
        val client = DirectDeliveryClient(transport, "https://sim1000.agni.lindenlab.com:12043/cap/dd-123")

        val listings = client.getListings()
        assertEquals(2, listings.size)
        assertEquals(2849103L, listings[0].listingId)
        assertEquals(listingUuid, listings[0].listingUuid)
        assertEquals(listingFolderId, listings[0].listingFolderId)
        assertEquals(versionFolderId, listings[0].versionFolderId)
        assertTrue(listings[0].isListed)
        assertEquals(MarketplaceListingStatus.ACTIVE, listings[0].status)
        assertNull(listings[0].countOnHand)
        assertEquals(3, listings[1].countOnHand)
        assertEquals(MarketplaceListingStatus.INACTIVE, listings[1].status)

        val single = client.getListing(2849218L)
        assertEquals("Neon Katana (No-Copy)", single.title)
        assertEquals(3, single.countOnHand)

        val updated = client.updateListing(
            listingId = 2849218L,
            isListed = true,
            versionFolderId = versionFolderId,
            countOnHand = 5,
        )
        assertTrue(updated.isListed)
        assertEquals(5, updated.countOnHand)
        val putBody = transport.calls.last().body
        assertNotNull(putBody)
        assertTrue(putBody!!.contains("\"is_listed\":true"))
        assertTrue(putBody.contains("\"count_on_hand\":5"))

        val associated = client.associateInventory(
            listingId = 2849999L,
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
        )
        assertEquals(2849999L, associated.listingId)
        assertEquals(listingFolderId, associated.listingFolderId)
        assertEquals(versionFolderId, associated.versionFolderId)
        val assocBody = transport.calls.last().body
        assertNotNull(assocBody)
        assertTrue(assocBody!!.contains(listingFolderId.toString()))
    }

    @Test
    fun `DirectDeliveryClient surfaces 4xx errors on update and associate`() = runTest {
        val client = DirectDeliveryClient(
            transport = FakeDirectDeliveryTransport { _, _, _, _ ->
                DirectDeliveryHttpResponse(422, """{"errors": ["Listing ID does not exist"]}""")
            },
            capabilityUrl = "https://sim1000.agni.lindenlab.com:12043/cap/dd-123",
        )
        try {
            val _ = client.associateInventory(
                listingId = 999999L,
                listingFolderId = UUID.randomUUID(),
            )
            fail("Expected DirectDeliveryHttpException for HTTP 422")
        } catch (e: DirectDeliveryHttpException) {
            assertEquals(422, e.statusCode)
            assertTrue(e.message.orEmpty().contains("Listing ID does not exist"))
        }
    }

    @Test
    fun `HttpDirectDeliveryTransport enforces EndpointPolicy and Caps MAX_CAPABILITY_RESPONSE_BYTES`() = runTest {
        val http = RecordingHttp { _, _, _ -> HttpResponse(200, """{"listings":[]}""".toByteArray()) }
        val transport = HttpDirectDeliveryTransport(
            http = http,
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        )

        val okResponse = transport.execute("GET", "https://sim1000.agni.lindenlab.com:12043/cap/dd/listings")
        assertEquals(200, okResponse.statusCode)
        assertEquals(Caps.MAX_CAPABILITY_RESPONSE_BYTES, http.lastMaxResponseBytes)

        try {
            val _ = transport.execute("GET", "http://sim1000.agni.lindenlab.com:12043/cap/dd/listings")
            fail("Expected cleartext non-loopback URL to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun `ViewerSession blocks DirectDelivery requests on OpenSim and LocalGrid`() = runTest {
        val http = RecordingHttp { _, _, _ -> HttpResponse(200, ByteArray(0)) }
        val session = createTestViewerSession(
            http = http,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        for (blockedPlatform in listOf(GridPlatform.OPENSIM, GridPlatform.LOCAL)) {
            session._gridCapabilityProfile.value = GridCapabilityProfile(
                platform = blockedPlatform,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://example.com/cap/dd"),
            )
            assertFalse(session.directDeliveryAvailable())
            assertFalse(session.gridCapabilityProfile.value.supportsDirectDelivery)
            try {
                val _ = session.fetchMarketplaceListings()
                fail("Expected IllegalStateException on $blockedPlatform")
            } catch (_: IllegalStateException) {
                // Expected
            }
        }
    }
}
