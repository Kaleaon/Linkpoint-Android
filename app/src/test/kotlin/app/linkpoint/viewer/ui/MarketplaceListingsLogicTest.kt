package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.GridPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MarketplaceListingsLogicTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val mktRootId = UUID.fromString("00000000-0000-4000-8000-000000000053")
    private val jacketFolderId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val jacketVersionId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val katanaFolderId = UUID.fromString("00000000-0000-4000-8000-000000000201")
    private val katanaVersionId = UUID.fromString("00000000-0000-4000-8000-000000000202")
    private val katanaStockId = UUID.fromString("00000000-0000-4000-8000-000000000203")
    private val skyboxFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301")
    private val skyboxVersionId = UUID.fromString("00000000-0000-4000-8000-000000000302")

    private fun sampleInventory(): InventoryState {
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
    }

    @Test
    fun `eagerLoadTargetFolderId and resolveTabFolderContext resolve Marketplace tab to FT_MARKETPLACE_LISTINGS`() {
        val state = sampleInventory()
        assertEquals(mktRootId, InventoryActionLogic.eagerLoadTargetFolderId(state, InventoryTab.MARKETPLACE))

        val visible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.MARKETPLACE),
        )
        assertEquals(3, visible.folders.size)

        val ctx = InventoryActionLogic.resolveTabFolderContext(
            state = state,
            tab = InventoryTab.MARKETPLACE,
            allTabFolderId = rootId,
            visible = visible,
        )
        assertEquals(mktRootId, ctx.actionFolderId)
        assertEquals(mktRootId, ctx.manualRefreshFolderId)
    }

    @Test
    fun `canShowMarketplaceTab hides tab on OpenSim and LocalGrid and shows on Second Life`() {
        assertTrue(MarketplaceListingsLogic.canShowMarketplaceTab(GridPlatform.SECOND_LIFE))
        assertTrue(MarketplaceListingsLogic.canShowMarketplaceTab(GridPlatform.UNKNOWN))
        assertFalse(MarketplaceListingsLogic.canShowMarketplaceTab(GridPlatform.OPENSIM))
        assertFalse(MarketplaceListingsLogic.canShowMarketplaceTab(GridPlatform.LOCAL))
    }

    @Test
    fun `buildMarketplaceEntries merges SLM listings with local folders and counts stock folders`() {
        val state = sampleInventory()
        val slm = listOf(
            MarketplaceListing(
                listingId = 2849103L,
                listingFolderId = jacketFolderId,
                versionFolderId = jacketVersionId,
                title = "Cyber Jacket v2.1 (FATPACK)",
                isListed = true,
                countOnHand = null,
            ),
            MarketplaceListing(
                listingId = 2849218L,
                listingFolderId = katanaFolderId,
                versionFolderId = katanaVersionId,
                title = "Neon Katana (No-Copy)",
                isListed = false,
                countOnHand = 2,
            ),
        )

        val entries = MarketplaceListingsLogic.buildMarketplaceEntries(state, slm)
        assertEquals(3, entries.size)

        val jacket = entries.first { it.listingId == 2849103L }
        assertEquals(MarketplaceListingStatus.ACTIVE, jacket.status)
        assertNull(jacket.displayStockCount)

        val katana = entries.first { it.listingId == 2849218L }
        assertEquals(MarketplaceListingStatus.INACTIVE, katana.status)
        assertEquals(2, katana.stockCount)
        assertEquals(3, katana.localStockCount)

        val skybox = entries.first { it.listingId == null }
        assertEquals(MarketplaceListingStatus.UNASSOCIATED, skybox.status)
        assertEquals("Mesh Loft Skybox Draft", skybox.title)
        assertEquals(1, skybox.versionFolderCount)
        assertEquals(skyboxFolderId, skybox.folderId)
        assertEquals(skyboxVersionId, skybox.versionFolderId)
    }

    @Test
    fun `filterAndSortMarketplaceEntries filters by status and query and sorts by stock`() {
        val state = sampleInventory()
        val entries = MarketplaceListingsLogic.buildMarketplaceEntries(
            state = state,
            slmListings = listOf(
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
                    countOnHand = 3,
                ),
            ),
        )

        assertEquals(
            3,
            MarketplaceListingsLogic.filterAndSortMarketplaceEntries(entries, MarketplaceFilter.ALL, "", MarketplaceSortOrder.NAME_ASC).size,
        )
        assertEquals(
            listOf(2849103L),
            MarketplaceListingsLogic.filterAndSortMarketplaceEntries(entries, MarketplaceFilter.ACTIVE, "", MarketplaceSortOrder.NAME_ASC).map { it.listingId },
        )
        assertEquals(
            listOf(2849218L),
            MarketplaceListingsLogic.filterAndSortMarketplaceEntries(entries, MarketplaceFilter.INACTIVE, "", MarketplaceSortOrder.NAME_ASC).map { it.listingId },
        )
        assertEquals(
            listOf("Mesh Loft Skybox Draft"),
            MarketplaceListingsLogic.filterAndSortMarketplaceEntries(entries, MarketplaceFilter.UNASSOCIATED, "", MarketplaceSortOrder.NAME_ASC).map { it.title },
        )

        // Search by listing ID
        assertEquals(
            listOf(2849218L),
            MarketplaceListingsLogic.filterAndSortMarketplaceEntries(entries, MarketplaceFilter.ALL, "2849218", MarketplaceSortOrder.NAME_ASC).map { it.listingId },
        )

        // Stock ascending places finite stock (3) before unlimited entries
        val stockAsc = MarketplaceListingsLogic.filterAndSortMarketplaceEntries(entries, MarketplaceFilter.ALL, "", MarketplaceSortOrder.STOCK_ASC)
        assertEquals(2849218L, stockAsc.first().listingId)
    }
}
