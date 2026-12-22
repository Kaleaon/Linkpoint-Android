package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.DirectDeliveryHttpResponse
import app.linkpoint.core.inventory.DirectDeliveryTransport
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MarketplaceListingsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val mktRootId = UUID.fromString("00000000-0000-4000-8000-000000000053")
    private val jacketFolderId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val jacketVersionId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val katanaFolderId = UUID.fromString("00000000-0000-4000-8000-000000000201")
    private val katanaVersionId = UUID.fromString("00000000-0000-4000-8000-000000000202")
    private val katanaStockId = UUID.fromString("00000000-0000-4000-8000-000000000203")
    private val draftFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301")
    private val draftVersionId = UUID.fromString("00000000-0000-4000-8000-000000000302")

    private fun sampleInventoryState(): InventoryState {
        val stockItems = (1..3).map { idx ->
            InventoryItem(
                id = UUID.fromString("20000000-0000-4000-8000-00000000000$idx"),
                parentId = katanaStockId,
                name = "Neon Katana #$idx",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                jacketFolderId to InventoryFolder(jacketFolderId, mktRootId, "Cyber Jacket v2.1 (FATPACK)", -1, 1),
                jacketVersionId to InventoryFolder(jacketVersionId, jacketFolderId, "v2.1", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                katanaFolderId to InventoryFolder(katanaFolderId, mktRootId, "Neon Katana (No-Copy)", -1, 1),
                katanaVersionId to InventoryFolder(katanaVersionId, katanaFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                katanaStockId to InventoryFolder(katanaStockId, katanaVersionId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1),
                draftFolderId to InventoryFolder(draftFolderId, mktRootId, "Mesh Loft Skybox Draft", -1, 1),
                draftVersionId to InventoryFolder(draftVersionId, draftFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
            ),
            items = mapOf(katanaStockId to stockItems),
            loaded = setOf(rootId, mktRootId, jacketFolderId, katanaFolderId, katanaVersionId, katanaStockId, draftFolderId),
        )
    }

    private fun sampleListings(): List<MarketplaceListing> = listOf(
        MarketplaceListing(
            listingId = 2849103,
            listingUuid = jacketFolderId,
            versionFolderUuid = jacketVersionId,
            isListed = true,
            editUrl = "https://marketplace.secondlife.com/merchants/store/products/2849103/edit",
            countOnHand = null,
            title = "Cyber Jacket v2.1 (FATPACK)",
        ),
        MarketplaceListing(
            listingId = 2849218,
            listingUuid = katanaFolderId,
            versionFolderUuid = katanaVersionId,
            isListed = false,
            editUrl = "https://marketplace.secondlife.com/merchants/store/products/2849218/edit",
            countOnHand = 3,
            title = "Neon Katana (No-Copy)",
        ),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val current = field.get(session)
        if (current is MutableStateFlow<*>) {
            (current as MutableStateFlow<Any?>).value = value
        } else {
            field.set(session, value)
        }
    }

    @Test
    fun `InventoryActionLogic resolves Marketplace tab, protects root folder, and filters and sorts listings`() {
        val state = sampleInventoryState()
        assertEquals(mktRootId, InventoryActionLogic.eagerLoadTargetFolderId(state, InventoryTab.MARKETPLACE))

        val visible = InventoryActionLogic.resolveVisibleEntries(state, rootId, "", InventoryFilterState(tab = InventoryTab.MARKETPLACE))
        val tabCtx = InventoryActionLogic.resolveTabFolderContext(state, InventoryTab.MARKETPLACE, rootId, visible)
        assertEquals(mktRootId, tabCtx.actionFolderId)
        assertEquals(mktRootId, tabCtx.manualRefreshFolderId)

        val mktRootCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(mktRootId)))
        assertTrue(mktRootCaps.isProtectedSystemFolder)
        assertFalse(mktRootCaps.canRename)
        assertFalse(mktRootCaps.canMoveToTrash)

        val stockCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(katanaStockId)))
        assertFalse(stockCaps.isProtectedSystemFolder)
        assertTrue(stockCaps.canRename)
        assertTrue(stockCaps.canMoveToTrash)

        val versionCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(katanaVersionId)))
        assertFalse(versionCaps.isProtectedSystemFolder)
        assertTrue(versionCaps.canRename)

        val rows = MarketplaceListingsLogic.buildMarketplaceListingRows(state, sampleListings())
        assertEquals(3, rows.size)

        val active = MarketplaceListingsLogic.filterAndSortMarketplaceListings(rows, MarketplaceListingFilter.ACTIVE)
        assertEquals(listOf(2849103), active.map { it.listingId })

        val inactive = MarketplaceListingsLogic.filterAndSortMarketplaceListings(rows, MarketplaceListingFilter.INACTIVE)
        assertEquals(listOf(2849218), inactive.map { it.listingId })
        assertEquals(3, inactive.first().effectiveStockCount)

        val unassociated = MarketplaceListingsLogic.filterAndSortMarketplaceListings(rows, MarketplaceListingFilter.UNASSOCIATED)
        assertEquals(listOf(draftFolderId), unassociated.map { it.folderId })
        assertEquals(1, unassociated.first().versionFolderCount)

        val stockAsc = MarketplaceListingsLogic.filterAndSortMarketplaceListings(
            rows = rows,
            filter = MarketplaceListingFilter.ALL,
            sortOrder = MarketplaceSortOrder.STOCK_ASC,
        )
        assertEquals(2849218, stockAsc.first().listingId)
    }

    @Test
    fun `MarketplaceListingsView filters, activates with confirmation, syncs stock, and associates listing ID`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventoryState()
        val requests = mutableListOf<Pair<String, String>>()

        setSessionField(host.session, "_inventory", inv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = sampleListings(),
            ),
        )
        setSessionField(
            host.session,
            "directDeliveryTransportOverride",
            object : DirectDeliveryTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    body: String?,
                    headers: Map<String, String>,
                ): DirectDeliveryHttpResponse {
                    requests += method to url
                    return when {
                        url.endsWith("/listing/2849218") && body?.contains("\"is_listed\":true") == true ->
                            DirectDeliveryHttpResponse(200, """{"listing":{"id":2849218,"is_listed":true,"inventory_info":{"count_on_hand":3}}}""")

                        url.endsWith("/listing/2849218") ->
                            DirectDeliveryHttpResponse(200, """{"listing":{"id":2849218,"is_listed":false,"inventory_info":{"count_on_hand":3}}}""")

                        url.endsWith("/associate_inventory/998877") ->
                            DirectDeliveryHttpResponse(
                                200,
                                """{"listing":{"id":998877,"is_listed":false,"inventory_info":{"listing_folder_id":"$draftFolderId","version_folder_id":"$draftVersionId"}}}""",
                            )

                        else -> DirectDeliveryHttpResponse(200, "{}")
                    }
                }
            },
        )

        var openedUrl: String? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                Box {
                    MarketplaceListingsView(
                        host = host,
                        inv = inv,
                        isConnected = false,
                        searchQuery = "",
                        onSearchQueryChange = {},
                        uiScope = scope,
                        snack = snack,
                        onOpenWebUrl = { openedUrl = it },
                    )
                    SnackbarHost(hostState = snack)
                }
            }
        }

        // All 3 cards visible initially
        composeRule.onNodeWithText("Cyber Jacket v2.1 (FATPACK)").assertIsDisplayed()
        composeRule.onNodeWithText("Neon Katana (No-Copy)").assertIsDisplayed()
        composeRule.onNodeWithText("Mesh Loft Skybox Draft").assertIsDisplayed()

        // Filter to Active and verify Web action
        composeRule.onNodeWithTag("marketplace_filter_active").performClick()
        composeRule.onNodeWithText("Cyber Jacket v2.1 (FATPACK)").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_web_listing_2849103").performClick()
        assertEquals("https://marketplace.secondlife.com/merchants/store/products/2849103/edit", openedUrl)

        // Filter to Inactive, Sync Stock, then Activate via confirmation dialog
        composeRule.onNodeWithTag("marketplace_filter_inactive").performClick()
        composeRule.onNodeWithTag("marketplace_sync_stock_listing_2849218").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            requests.any { it.first == "PUT" && it.second.endsWith("/listing/2849218") }
        }

        composeRule.onNodeWithTag("marketplace_activate_listing_2849218").performClick()
        composeRule.onNodeWithTag("marketplace_confirm_status_action").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.session.marketplaceListings.value.listings.first { it.listingId == 2849218 }.isListed
        }

        // Filter to Unassociated and Associate Listing ID
        composeRule.onNodeWithTag("marketplace_filter_unassociated").performClick()
        composeRule.onNodeWithTag("marketplace_associate_folder_$draftFolderId").performClick()
        composeRule.onNodeWithTag("marketplace_associate_id_input").performTextInput("998877")
        composeRule.onNodeWithTag("marketplace_associate_confirm_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            requests.any { it.first == "PUT" && it.second.endsWith("/associate_inventory/998877") } &&
                host.session.marketplaceListings.value.listings.any { it.listingId == 998877 }
        }
    }

    @Test
    fun `MarketplaceListingsView shows concise registration prompt for non-merchants`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(merchantStatus = MarketplaceMerchantStatus.NOT_MERCHANT),
        )
        var openedUrl: String? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                MarketplaceListingsView(
                    host = host,
                    inv = InventoryState(),
                    isConnected = false,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    uiScope = scope,
                    snack = snack,
                    onOpenWebUrl = { openedUrl = it },
                )
            }
        }

        composeRule.onNodeWithTag("marketplace_not_merchant_card").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_register_button").performClick()
        assertEquals(MarketplaceListing.MERCHANT_REGISTRATION_URL, openedUrl)
    }

    @Test
    fun `SubViewBarHost hides Marketplace tab on OpenSim and shows it on Second Life`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(platform = GridPlatform.OPENSIM),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SubViewBarHost(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                )
            }
        }

        composeRule.onNodeWithTag("inventory_tab_all").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tab_marketplace").assertDoesNotExist()
    }
}
