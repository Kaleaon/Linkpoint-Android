package app.linkpoint.core.model

import java.util.Locale

/**
 * Fixed set of personal L$ spend categories used for on-device budgeting, spend analytics,
 * ledger filtering, and CSV exports.
 *
 * UI display text is resolved via localized string resources; [exportLabel] is reserved for
 * non-UI CSV exports and diagnostics.
 */
enum class SpendCategory(
    val exportLabel: String,
) {
    RENT_AND_LAND("Rent & Land"),
    SHOPPING_AND_FASHION("Shopping & Fashion"),
    EVENTS_AND_TIPS("Events & Tips"),
    UPLOADS_AND_FEES("Uploads & Fees"),
    GIFTS_AND_TRANSFERS("Gifts & Transfers"),
    OTHER("Other"),
    ;

    companion object {
        fun fromWireName(raw: String?): SpendCategory? {
            val cleaned = raw?.trim().orEmpty()
            if (cleaned.isEmpty()) return null
            return entries.firstOrNull {
                it.name.equals(cleaned, ignoreCase = true) ||
                    it.exportLabel.equals(cleaned, ignoreCase = true)
            }
        }
    }
}

/**
 * Pure, deterministic, on-device classifier that assigns every L$ [PaymentNotice] to a
 * [SpendCategory] using recipient, owner, description, simulator message, and resident metadata.
 */
object SpendCategoryClassifier {
    private val UPLOADS_AND_FEES_KEYWORDS = listOf(
        "upload fee",
        "texture upload",
        "mesh upload",
        "sound upload",
        "animation upload",
        "upload",
        "group creation",
        "classified",
        "parcel listing",
        "search fee",
        "listing fee",
        "linden lab",
        "fee",
    )

    private val RENT_AND_LAND_KEYWORDS = listOf(
        "tier box",
        "rental box",
        "land tier",
        "land fee",
        "bellisseria",
        "casperlet",
        "hipporent",
        "homestead",
        "mainland",
        "covenant",
        "rental",
        "parcel",
        "estate",
        "lease",
        "rent",
        "tier",
        "land",
    )

    private val EVENTS_AND_TIPS_KEYWORDS = listOf(
        "tip jar",
        "tipjar",
        "live music",
        "performer",
        "donation",
        "charity",
        "concert",
        "sploder",
        "raffle",
        "dancer",
        "event",
        "venue",
        "club",
        "host",
        "tip",
        "dj",
    )

    private val SHOPPING_AND_FASHION_KEYWORDS = listOf(
        "caspervend",
        "marketplace",
        "redelivery",
        "accessories",
        "boutique",
        "clothing",
        "furniture",
        "fatpack",
        "fashion",
        "jewelry",
        "purchase",
        "vendor",
        "outfit",
        "makeup",
        "shoes",
        "boots",
        "dress",
        "store",
        "gacha",
        "decor",
        "shop",
        "mall",
        "hair",
        "skin",
        "mesh",
        "demo",
        "buy",
    )

    private val GIFTS_AND_TRANSFERS_KEYWORDS = listOf(
        "allowance",
        "reimburse",
        "transfer",
        "present",
        "refund",
        "split",
        "gift",
    )

    private val KEYWORD_REGEX_CACHE: Map<String, Regex> = (
        UPLOADS_AND_FEES_KEYWORDS +
            RENT_AND_LAND_KEYWORDS +
            EVENTS_AND_TIPS_KEYWORDS +
            SHOPPING_AND_FASHION_KEYWORDS +
            GIFTS_AND_TRANSFERS_KEYWORDS
        ).distinct().associateWith { keyword ->
        Regex("""\b${Regex.escape(keyword)}\b""")
    }

    /** Returns the user's manual override when present, otherwise the deterministic automatic category. */
    fun resolve(notice: PaymentNotice): SpendCategory = notice.categoryOverride ?: classifyAutomatic(notice)

    /** Classifies [notice] deterministically without considering [PaymentNotice.categoryOverride]. */
    fun classifyAutomatic(notice: PaymentNotice): SpendCategory = classifyTarget(
        targetName = notice.targetName,
        isResident = notice.isResident,
        ownerName = notice.ownerName,
        description = notice.description,
        simulatorMessage = notice.simulatorMessage,
    )

    /** Classifies a proposed or recorded L$ payment from its metadata fields. */
    fun classifyTarget(
        targetName: String,
        isResident: Boolean,
        ownerName: String? = null,
        description: String = "",
        simulatorMessage: String = "",
    ): SpendCategory {
        val haystack = buildString {
            append(targetName)
            if (!ownerName.isNullOrBlank()) {
                append(' ')
                append(ownerName)
            }
            if (description.isNotBlank()) {
                append(' ')
                append(description)
            }
            if (simulatorMessage.isNotBlank()) {
                append(' ')
                append(simulatorMessage)
            }
        }.lowercase(Locale.ROOT)

        return when {
            matchesAny(haystack, UPLOADS_AND_FEES_KEYWORDS) -> SpendCategory.UPLOADS_AND_FEES
            matchesAny(haystack, RENT_AND_LAND_KEYWORDS) -> SpendCategory.RENT_AND_LAND
            matchesAny(haystack, EVENTS_AND_TIPS_KEYWORDS) -> SpendCategory.EVENTS_AND_TIPS
            matchesAny(haystack, SHOPPING_AND_FASHION_KEYWORDS) -> SpendCategory.SHOPPING_AND_FASHION
            matchesAny(haystack, GIFTS_AND_TRANSFERS_KEYWORDS) -> SpendCategory.GIFTS_AND_TRANSFERS
            isResident -> SpendCategory.GIFTS_AND_TRANSFERS
            else -> SpendCategory.OTHER
        }
    }

    private fun matchesAny(
        haystack: String,
        keywords: List<String>,
    ): Boolean {
        if (haystack.isBlank()) return false
        return keywords.any { kw -> KEYWORD_REGEX_CACHE.getValue(kw).containsMatchIn(haystack) }
    }
}
