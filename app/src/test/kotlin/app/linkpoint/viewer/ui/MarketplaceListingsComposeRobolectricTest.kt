package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.DirectDeliveryOperations
import app.linkpoint.core.inventory.MarketplaceListing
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MarketplaceListingsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val mktRootId = UUID.fromString("00000000-0000-4000-8000-000000000053")
    private val jacketFolderId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val jacketVersionId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val katanaFolderId = UUID.fromString("00000000-0000-4000-8000-000000000201")
    private val katanaVersionId = UUID.fromString("00000000-0000-4000-8000-000000000202")
    private val katanaStockId = UUID.fromString("00000000-0000-4000-8000-000000000203")
    private val skyboxFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301")
    private val skyboxVersionId = UUID.fromString("00000000-0000-4000-8000-000000000302")

    private class FakeDirectDeliveryOps(
        var merchantStatus: MarketplaceMerchantStatus = MarketplaceMerchantStatus.MERCHANT,
        initialListings: List<MarketplaceListing> = emptyList(),
    ) : DirectDeliveryOperations {
        val listings = initialListings.toMutableList()
        var lastUpdatedId: Long? = null
        var lastUpdatedListed: Boolean? = null
        var lastUpdatedStock: Int? = null
        var lastAssociatedId: Long? = null

        override suspend fun getMerchantStatus(): MarketplaceMerchantStatus = merchantStatus

        override suspend fun getListings(): List<MarketplaceListing> = listings.toList()

        override suspend fun getListing(listingId: Long): MarketplaceListing = listings.first { it.listingId == listingId }

        override suspend fun updateListing(
            listingId: Long,
            isListed: Boolean,
            versionFolderId: UUID?,
            countOnHand: Int?,
        ): MarketplaceListing {
            lastUpdatedId = listingId
            lastUpdatedListed = isListed
            lastUpdatedStock = countOnHand
            val idx = listings.indexOfFirst { it.listingId == listingId }
            val current = listings[idx]
            val updated = current.copy(
                isListed = isListed,
                versionFolderId = versionFolderId ?: current.versionFolderId,
                countOnHand = countOnHand ?: current.countOnHand,
            )
            listings[idx] = updated
            return updated
        }

        override suspend fun associateInventory(
            listingId: Long,
            listingFolderId: UUID,
            versionFolderId: UUID?,
        ): MarketplaceListing {
            lastAssociatedId = listingId
            val created = MarketplaceListing(
                listingId = listingId,
                listingFolderId = listingFolderId,
                versionFolderId = versionFolderId,
                title = "Mesh Loft Skybox Draft",
                isListed = false,
            )
            listings += created
            return created
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedSession(
        session: ViewerSession,
        platform: GridPlatform = GridPlatform.SECOND_LIFE,
        ops: DirectDeliveryOperations? = null,
    ) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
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
        (invField.get(session) as MutableStateFlow<InventoryState>).value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                jacketFolderId to InventoryFolder(jacketFolderId, mktRootId, "Cyber Jacket v2.1 (FATPACK)", -1, 1),
                jacketVersionId to InventoryFolder(jacketVersionId, jacketFolderId, "v2.1", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                katanaFolderId to InventoryFolder(katanaFolderId, mktRootId, "Neon Katana (No-Copy)", -1, 1),
                katanaVersionId to InventoryFolder(katanaVersionId, katanaFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                katanaStockId to InventoryFolder(katanaStockId, katanaVersionId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1),
                skyboxFolderId to InventoryFolder(skyboxFolderId, mktRootId, "Mesh Loft Skybox Draft", -1, 1),
                skyboxVersionId to InventoryFolder(skyboxVersionId, skyboxFolderId, "v1", ViewerSession.FT_MARKETPLACE_VERSION, 1),
            ),
            items = mapOf(katanaStockId to stockItems),
            loaded = setOf(rootId, mktRootId, jacketFolderId, katanaFolderId, katanaVersionId, katanaStockId, skyboxFolderId),
        )
        val profileField = ViewerSession::class.java.getDeclaredField("_gridCapabilityProfile").apply { isAccessible = true }
        (profileField.get(session) as MutableStateFlow<GridCapabilityProfile>).value = GridCapabilityProfile(
            platform = platform,
            capabilities = if (platform == GridPlatform.SECOND_LIFE) {
                mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim1000.agni.lindenlab.com:12043/cap/dd")
            } else {
                emptyMap()
            },
        )
        session.directDeliveryOperationsOverride = ops
    }

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.directDeliveryOperationsOverride = null
    }

    @Test
    fun marketplaceTabFiltersListingsConfirmsActivationSyncsStockAndAssociatesListingId() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val fakeOps = FakeDirectDeliveryOps(
            initialListings = listOf(
                MarketplaceListing(
                    listingId = 2849103L,
                    listingFolderId = jacketFolderId,
                    versionFolderId = jacketVersionId,
                    title = "Cyber Jacket v2.1 (FATPACK)",
                    isListed = true,
                ),
                MarketplaceListing(
                    listingId = 2849218L,
                    listingFolderId = katanaFolderId,
                    versionFolderId = katanaVersionId,
                    title = "Neon Katana (No-Copy)",
                    isListed = false,
                    countOnHand = 1,
                ),
            ),
        )
        seedSession(host.session, GridPlatform.SECOND_LIFE, fakeOps)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Filter chips and listings render with >= 48dp touch targets
        composeRule.onNodeWithTag("marketplace_filter_all").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("marketplace_filter_active").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("marketplace_filter_inactive").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("marketplace_filter_unassociated").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Cyber Jacket v2.1 (FATPACK)").assertIsDisplayed()

        // Filter to Inactive, Sync Stock, then Activate with confirmation dialog
        composeRule.onNodeWithTag("marketplace_filter_inactive").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Neon Katana (No-Copy)").assertIsDisplayed()

        composeRule.onNodeWithTag("marketplace_sync_stock_slm_2849218").performClick()
        composeRule.waitForIdle()
        assertEquals(2849218L, fakeOps.lastUpdatedId)
        assertEquals(3, fakeOps.lastUpdatedStock)

        composeRule.onNodeWithTag("marketplace_activate_slm_2849218").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("marketplace_confirm_toggle_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(true, fakeOps.lastUpdatedListed)

        // Filter to Unassociated and associate numeric listing ID
        composeRule.onNodeWithTag("marketplace_filter_unassociated").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Mesh Loft Skybox Draft").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_associate_folder_$skyboxFolderId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("marketplace_associate_id_input").performTextInput("2849555")
        composeRule.onNodeWithTag("marketplace_associate_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2849555L, fakeOps.lastAssociatedId)
        assertTrue(fakeOps.listings.any { it.listingId == 2849555L })
    }

    @Test
    fun nonMerchantSecondLifeResidentSeesEnrollmentPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val fakeOps = FakeDirectDeliveryOps(merchantStatus = MarketplaceMerchantStatus.NOT_MERCHANT)
        seedSession(host.session, GridPlatform.SECOND_LIFE, fakeOps)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("marketplace_not_merchant_prompt").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_register_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }
}
