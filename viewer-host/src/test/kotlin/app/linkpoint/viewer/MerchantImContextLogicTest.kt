package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.ui.MarketplaceInventorySubtreeKey
import app.linkpoint.viewer.ui.MarketplaceListingRow
import app.linkpoint.viewer.ui.MerchantImContextLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class MerchantImContextLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun makeNotice(
        id: Long,
        direction: PaymentDirection = PaymentDirection.INCOMING,
        status: PaymentStatus = PaymentStatus.RECEIVED,
        targetId: UUID? = null,
        targetName: String = "Aria Resident",
        amount: Int = 250,
        description: String = "",
        simulatorMessage: String = "",
        timestampMs: Long = 1000L * id,
    ): PaymentNotice = PaymentNotice(
        id = id,
        direction = direction,
        status = status,
        targetId = targetId,
        targetName = targetName,
        isResident = true,
        amount = amount,
        description = description,
        simulatorMessage = simulatorMessage,
        timestampMs = timestampMs,
    )

    @Test
    fun matchBuyerPurchasesFiltersIncomingReceivedByUuidOrNormalizedNameAndSortsNewestFirst() {
        val peerId = UUID.randomUUID()
        val otherPeerId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()

        val listing = MarketplaceListingRow(
            folderId = listingFolderId,
            folderName = "Cyber Jacket Fatpack",
            listingId = 998877,
            versionFolderId = versionFolderId,
            versionFolderCount = 1,
            stockFolderId = null,
            localStockCount = null,
            slmStockCount = null,
            status = MarketplaceListingStatus.ACTIVE,
            editUrl = null,
        )

        val entries = listOf(
            // Matches by UUID
            makeNotice(
                id = 1L,
                targetId = peerId,
                targetName = "—",
                amount = 450,
                description = "Cyber Jacket Fatpack",
                timestampMs = 2_000L,
            ),
            // Matches by normalized resident name (" resident" suffix stripped)
            makeNotice(
                id = 2L,
                targetId = null,
                targetName = "Aria",
                amount = 150,
                simulatorMessage = "Paid you L$150 for Cyber Jacket Fatpack (998877)",
                timestampMs = 5_000L,
            ),
            // Outgoing payment to same peer -> excluded
            makeNotice(
                id = 3L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.SENT,
                targetId = peerId,
                targetName = "Aria Resident",
                amount = 100,
                description = "Refund",
                timestampMs = 6_000L,
            ),
            // Failed incoming payment -> excluded
            makeNotice(
                id = 4L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.FAILED,
                targetId = peerId,
                targetName = "Aria Resident",
                amount = 200,
                timestampMs = 7_000L,
            ),
            // Different buyer -> excluded
            makeNotice(
                id = 5L,
                targetId = otherPeerId,
                targetName = "Other Buyer",
                amount = 300,
                description = "Cyber Jacket Fatpack",
                timestampMs = 8_000L,
            ),
        )

        val matches = MerchantImContextLogic.matchBuyerPurchases(
            ledgerEntries = entries,
            peerId = peerId,
            peerName = "Aria Resident",
            listingRows = listOf(listing),
        )

        assertEquals(2, matches.size)
        assertEquals(2L, matches[0].notice.id)
        assertEquals(1L, matches[1].notice.id)
        assertEquals(versionFolderId, matches[0].redeliveryFolderId)
        assertEquals(listing, matches[0].matchedListing)
        assertEquals(listOf(versionFolderId), MerchantImContextLogic.collectMatchedFolderIds(matches))
    }

    @Test
    fun matchListingRowPrefersVersionFolderAndFallsBackToListingFolder() {
        val listingFolderOnly = UUID.randomUUID()
        val row = MarketplaceListingRow(
            folderId = listingFolderOnly,
            folderName = "Neon Wings",
            listingId = 445566,
            versionFolderId = null,
            versionFolderCount = 0,
            stockFolderId = null,
            localStockCount = null,
            slmStockCount = null,
            status = MarketplaceListingStatus.ACTIVE,
            editUrl = null,
        )

        val peerId = UUID.randomUUID()
        val notice = makeNotice(
            id = 10L,
            targetId = peerId,
            description = "Order #445566",
            amount = 350,
        )

        val matches = MerchantImContextLogic.matchBuyerPurchases(
            ledgerEntries = listOf(notice),
            peerId = peerId,
            peerName = "Buyer",
            listingRows = listOf(row),
        )

        assertEquals(1, matches.size)
        assertEquals(row, matches.single().matchedListing)
        assertEquals(listingFolderOnly, matches.single().redeliveryFolderId)
    }

    @Test
    fun matchBuyerPurchasesReturnsEmptyWhenPeerHasNoIncomingPayments() {
        val peerId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val entries = listOf(
            makeNotice(id = 1L, targetId = otherId, targetName = "Someone Else", amount = 50),
            makeNotice(id = 2L, targetId = peerId, targetName = "—", direction = PaymentDirection.OUTGOING, status = PaymentStatus.SENT),
        )

        val matches = MerchantImContextLogic.matchBuyerPurchases(
            ledgerEntries = entries,
            peerId = peerId,
            peerName = "—",
            listingRows = emptyList(),
        )

        assertTrue(matches.isEmpty())
    }

    @Test
    fun expandReplyTemplateSubstitutesBuyerItemAndAmountPlaceholdersWithFallbacks() {
        val expanded = MerchantImContextLogic.expandReplyTemplate(
            templateBody = "Hi {buyer}, thanks for purchasing {item} for {amount}!",
            buyerName = "Aria Vance",
            latestItem = "Cyber Jacket Fatpack",
            latestAmountLinden = 450,
        )
        assertEquals("Hi Aria Vance, thanks for purchasing Cyber Jacket Fatpack for L$ 450!", expanded)

        val withAliasesAndFallbacks = MerchantImContextLogic.expandReplyTemplate(
            templateBody = "Hello { BUYER_NAME }, checking {latest_item} ({LATEST_AMOUNT}).",
            buyerName = "  ",
            latestItem = null,
            latestAmountLinden = null,
            buyerFallback = "Customer",
            itemFallback = "your purchase",
            amountFallback = "L$ 0",
        )
        assertEquals("Hello Customer, checking your purchase (L$ 0).", withAliasesAndFallbacks)
    }

    @Test
    fun insertTemplateIntoDraftAppendsCleanlyWithoutDiscardingExistingText() {
        assertEquals("Hello there!", MerchantImContextLogic.insertTemplateIntoDraft("", "Hello there!"))
        assertEquals("Hey, Hello there!", MerchantImContextLogic.insertTemplateIntoDraft("Hey,", "Hello there!"))
        assertEquals("Hey, Hello there!", MerchantImContextLogic.insertTemplateIntoDraft("Hey, ", "Hello there!"))
        assertEquals("Line 1\nHello there!", MerchantImContextLogic.insertTemplateIntoDraft("Line 1\n", "Hello there!"))
        assertEquals("Keep me", MerchantImContextLogic.insertTemplateIntoDraft("Keep me", "   "))
    }

    @Test
    fun matchListingRowReturnsNullWhenNoListingsMatch() {
        val row = MarketplaceListingRow(
            folderId = UUID.randomUUID(),
            folderName = "Skybox Penthouse",
            listingId = 12345,
            versionFolderId = null,
            versionFolderCount = 0,
            stockFolderId = null,
            localStockCount = null,
            slmStockCount = null,
            status = MarketplaceListingStatus.ACTIVE,
            editUrl = null,
        )
        assertNull(MerchantImContextLogic.matchListingRow("Coffee Mug", "", listOf(row)))
    }

    @Test
    fun filterIncomingPeerPaymentsFiltersVerifiedIncomingByUuidOrNormalizedNameAndSortsNewestFirst() {
        val peerId = UUID.randomUUID()
        val otherPeerId = UUID.randomUUID()

        val entries = listOf(
            makeNotice(
                id = 10L,
                targetId = peerId,
                targetName = "—",
                amount = 450,
                description = "Cyber Jacket Fatpack",
                timestampMs = 2_000L,
            ),
            makeNotice(
                id = 12L,
                targetId = null,
                targetName = "Aria",
                amount = 150,
                timestampMs = 5_000L,
            ),
            // Same timestamp as id=12L -> higher id sorts first
            makeNotice(
                id = 15L,
                targetId = peerId,
                targetName = "Aria Resident",
                amount = 200,
                timestampMs = 5_000L,
            ),
            // Outgoing -> excluded
            makeNotice(
                id = 20L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.SENT,
                targetId = peerId,
                targetName = "Aria Resident",
                timestampMs = 6_000L,
            ),
            // Confirmed (non-received) incoming -> excluded
            makeNotice(
                id = 21L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.CONFIRMED,
                targetId = peerId,
                targetName = "Aria Resident",
                timestampMs = 7_000L,
            ),
            // Failed incoming -> excluded
            makeNotice(
                id = 22L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.FAILED,
                targetId = peerId,
                targetName = "Aria Resident",
                timestampMs = 8_000L,
            ),
            // Different peer -> excluded
            makeNotice(
                id = 23L,
                targetId = otherPeerId,
                targetName = "Other Buyer",
                timestampMs = 9_000L,
            ),
        )

        val filtered = MerchantImContextLogic.filterIncomingPeerPayments(
            ledgerEntries = entries,
            peerId = peerId,
            peerName = "Aria Resident",
        )

        assertEquals(listOf(15L, 12L, 10L), filtered.map { it.id })
    }

    @Test
    fun filterIncomingPeerPaymentsReturnsEmptyForEmptyLedgerOrUnmatchedPeer() {
        val peerId = UUID.randomUUID()
        val otherId = UUID.randomUUID()

        assertTrue(
            MerchantImContextLogic.filterIncomingPeerPayments(
                ledgerEntries = emptyList(),
                peerId = peerId,
                peerName = "Aria Resident",
            ).isEmpty(),
        )
        assertTrue(
            MerchantImContextLogic.filterIncomingPeerPayments(
                ledgerEntries = listOf(
                    makeNotice(id = 1L, targetId = otherId, targetName = "Someone Else"),
                    makeNotice(
                        id = 2L,
                        direction = PaymentDirection.OUTGOING,
                        status = PaymentStatus.SENT,
                        targetId = peerId,
                        targetName = "Aria Resident",
                    ),
                ),
                peerId = peerId,
                peerName = "—",
            ).isEmpty(),
        )
    }

    @Test
    fun marketplaceInventorySubtreeKeyIgnoresUnrelatedFoldersAndTracksMarketplaceChanges() {
        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val marketplaceId = UUID.randomUUID()
        val listingId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val stockId = UUID.randomUUID()

        val root = InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1)
        val objects = InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1)
        val mp = InventoryFolder(marketplaceId, rootId, "Marketplace Listings", typeDefault = 53, version = 1)
        val listing = InventoryFolder(listingId, marketplaceId, "Holo Jacket", typeDefault = -1, version = 1)
        val version = InventoryFolder(versionId, listingId, "v1.0", typeDefault = ViewerSession.FT_MARKETPLACE_VERSION, version = 1)
        val stock = InventoryFolder(stockId, versionId, "Stock", typeDefault = ViewerSession.FT_MARKETPLACE_STOCK, version = 1)

        // No Marketplace Listings folder -> always EMPTY even when unrelated folders change
        val withoutMarketplace = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to root, objectsId to objects),
        )
        assertEquals(MarketplaceInventorySubtreeKey.EMPTY, MerchantImContextLogic.marketplaceInventorySubtreeKey(withoutMarketplace))

        val baseWithMarketplace = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                objectsId to objects,
                marketplaceId to mp,
                listingId to listing,
                versionId to version,
                stockId to stock,
            ),
            items = mapOf(stockId to emptyList()),
        )
        val baseKey = MerchantImContextLogic.marketplaceInventorySubtreeKey(baseWithMarketplace)

        // Mutating an unrelated folder (Objects) keeps the subtree key equal
        val unrelatedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsId,
            name = "Wooden Chair",
            assetId = UUID.randomUUID(),
            assetType = 6,
            invType = 6,
            description = "",
        )
        val unrelatedUpdate = baseWithMarketplace.copy(
            folders = baseWithMarketplace.folders + (objectsId to objects.copy(version = 2)),
            items = baseWithMarketplace.items + (objectsId to listOf(unrelatedItem)),
        )
        assertEquals(baseKey, MerchantImContextLogic.marketplaceInventorySubtreeKey(unrelatedUpdate))

        // Renaming a Marketplace listing folder changes the subtree key
        val renamedListing = baseWithMarketplace.copy(
            folders = baseWithMarketplace.folders + (listingId to listing.copy(name = "Holo Jacket Pro")),
        )
        assertNotEquals(baseKey, MerchantImContextLogic.marketplaceInventorySubtreeKey(renamedListing))

        // Adding an item to a Marketplace stock folder changes the subtree key
        val stockItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = stockId,
            name = "Holo Jacket Box",
            assetId = UUID.randomUUID(),
            assetType = 6,
            invType = 6,
            description = "",
        )
        val updatedStock = baseWithMarketplace.copy(
            items = baseWithMarketplace.items + (stockId to listOf(stockItem)),
        )
        assertNotEquals(baseKey, MerchantImContextLogic.marketplaceInventorySubtreeKey(updatedStock))
    }
}
