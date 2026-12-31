package app.linkpoint.viewer.ui

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import java.util.Locale
import java.util.UUID

/**
 * Verified incoming buyer purchase correlated with an optional Marketplace listing row for
 * one-tap redelivery navigation inside an active IM thread.
 */
data class MerchantBuyerPurchase(
    val notice: PaymentNotice,
    val displayDescription: String,
    val matchedListing: MarketplaceListingRow?,
    val redeliveryFolderId: UUID?,
)

/**
 * Pure domain helpers for correlating buyer incoming payments, matching Marketplace listings,
 * and expanding merchant reply template placeholders inside active IM threads.
 */
object MerchantImContextLogic {
    const val DEFAULT_VISIBLE_PURCHASES: Int = 5

    private val PLACEHOLDER_BUYER_REGEX = Regex("\\{\\s*(?:buyer|buyer_name)\\s*\\}", RegexOption.IGNORE_CASE)
    private val PLACEHOLDER_ITEM_REGEX = Regex("\\{\\s*(?:item|latest_item)\\s*\\}", RegexOption.IGNORE_CASE)
    private val PLACEHOLDER_AMOUNT_REGEX = Regex("\\{\\s*(?:amount|latest_amount)\\s*\\}", RegexOption.IGNORE_CASE)

    /**
     * Filters [ledgerEntries] for verified incoming payments (`PaymentDirection.INCOMING`,
     * `PaymentStatus.RECEIVED`) from the active IM peer ([peerId] or normalized [peerName]),
     * sorted newest-first, and matches each purchase description against [listingRows].
     */
    fun matchBuyerPurchases(
        ledgerEntries: List<PaymentNotice>,
        peerId: UUID,
        peerName: String,
        listingRows: List<MarketplaceListingRow>,
    ): List<MerchantBuyerPurchase> {
        if (ledgerEntries.isEmpty()) return emptyList()
        val normalizedPeerName = normalizeResidentName(peerName)
        return ledgerEntries
            .asSequence()
            .filter { it.direction == PaymentDirection.INCOMING && it.status == PaymentStatus.RECEIVED }
            .filter { notice -> matchesPeer(notice, peerId, normalizedPeerName) }
            .sortedWith(compareByDescending<PaymentNotice> { it.timestampMs }.thenByDescending { it.id })
            .map { notice ->
                val detail = notice.description.trim().ifBlank { notice.simulatorMessage.trim() }
                val matched = matchListingRow(detail, notice.simulatorMessage, listingRows)
                MerchantBuyerPurchase(
                    notice = notice,
                    displayDescription = detail,
                    matchedListing = matched,
                    redeliveryFolderId = matched?.versionFolderId ?: matched?.folderId,
                )
            }
            .toList()
    }

    /**
     * Matches a purchase description or simulator message against [listingRows] by exact title,
     * listing ID, or longest substring containment.
     */
    fun matchListingRow(
        description: String,
        simulatorMessage: String,
        listingRows: List<MarketplaceListingRow>,
    ): MarketplaceListingRow? {
        if (listingRows.isEmpty()) return null
        val candidates = listOf(description, simulatorMessage)
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (candidates.isEmpty()) return null

        var bestRow: MarketplaceListingRow? = null
        var bestScore = 0
        for (row in listingRows) {
            val rowName = row.folderName.trim().lowercase(Locale.ROOT)
            val rowListingId = row.listingId?.toString()
            var rowScore = 0
            for (text in candidates) {
                if (rowName.isNotEmpty()) {
                    if (text == rowName) {
                        rowScore = maxOf(rowScore, 10_000 + rowName.length)
                    } else if (rowName.length >= 3 && text.contains(rowName)) {
                        rowScore = maxOf(rowScore, 5_000 + rowName.length)
                    } else if (text.length >= 3 && rowName.contains(text)) {
                        rowScore = maxOf(rowScore, 2_000 + text.length)
                    }
                }
                if (rowListingId != null && rowListingId.length >= 4 && text.contains(rowListingId)) {
                    rowScore = maxOf(rowScore, 4_000 + rowListingId.length)
                }
            }
            if (rowScore > bestScore) {
                bestScore = rowScore
                bestRow = row
            }
        }
        return bestRow
    }

    /**
     * Collects distinct matched listing folder UUIDs (preferring version folder, then listing
     * folder) from [purchases] in recency order for quick-access redelivery.
     */
    fun collectMatchedFolderIds(purchases: List<MerchantBuyerPurchase>): List<UUID> = purchases
        .asSequence()
        .mapNotNull { it.redeliveryFolderId }
        .distinct()
        .toList()

    /**
     * Expands merchant reply template placeholders (`{buyer}`, `{item}`, `{amount}`) into draft
     * text for merchant review before sending.
     */
    fun expandReplyTemplate(
        templateBody: String,
        buyerName: String,
        latestItem: String?,
        latestAmountLinden: Int?,
        buyerFallback: String = "Customer",
        itemFallback: String = "your item",
        amountFallback: String = "L$ 0",
    ): String {
        val resolvedBuyer = buyerName.trim().ifBlank { buyerFallback }
        val resolvedItem = latestItem?.trim()?.takeIf { it.isNotEmpty() } ?: itemFallback
        val resolvedAmount = latestAmountLinden?.let { "L$ $it" } ?: amountFallback
        val withBuyer = PLACEHOLDER_BUYER_REGEX.replace(templateBody) { resolvedBuyer }
        val withItem = PLACEHOLDER_ITEM_REGEX.replace(withBuyer) { resolvedItem }
        return PLACEHOLDER_AMOUNT_REGEX.replace(withItem) { resolvedAmount }
    }

    /**
     * Inserts [expandedTemplate] into [currentDraft] without discarding existing draft text.
     */
    fun insertTemplateIntoDraft(
        currentDraft: String,
        expandedTemplate: String,
    ): String {
        val cleanTemplate = expandedTemplate.trim()
        if (cleanTemplate.isEmpty()) return currentDraft
        if (currentDraft.isBlank()) return cleanTemplate
        val separator = if (currentDraft.endsWith(" ") || currentDraft.endsWith("\n")) "" else " "
        return currentDraft + separator + cleanTemplate
    }

    internal fun normalizeResidentName(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.ROOT)
        if (cleaned.isEmpty() || cleaned == "—" || cleaned == "-") return ""
        return cleaned.removeSuffix(" resident").trim()
    }

    private fun matchesPeer(
        notice: PaymentNotice,
        peerId: UUID,
        normalizedPeerName: String,
    ): Boolean {
        if (notice.targetId != null && notice.targetId == peerId) return true
        if (normalizedPeerName.isEmpty()) return false
        val noticeName = normalizeResidentName(notice.targetName)
        return noticeName.isNotEmpty() && noticeName == normalizedPeerName
    }
}
