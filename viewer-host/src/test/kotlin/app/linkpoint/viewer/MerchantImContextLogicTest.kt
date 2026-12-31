package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.ui.MarketplaceListingRow
import app.linkpoint.viewer.ui.MerchantImContextLogic
import org.junit.Assert.assertEquals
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
}
