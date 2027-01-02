package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.SlurlParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/** Shopping decision state for a pinned wishlist item. */
enum class WishlistDecision {
    CONSIDERING,
    BUY,
    SKIPPED,
    PURCHASED,
    ;

    companion object {
        fun fromWireName(raw: String?): WishlistDecision = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CONSIDERING
    }
}

/** A pinned in-world vendor or demo item tracked in the per-account/per-grid shopping wishlist. */
data class ShoppingWishlistItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val creatorName: String = "",
    val priceLinden: Int = 0,
    val storeSlurl: String = "",
    val regionName: String = "",
    val x: Int = SlurlParser.DEFAULT_X,
    val y: Int = SlurlParser.DEFAULT_Y,
    val z: Int = SlurlParser.DEFAULT_Z,
    val gridScope: String = "",
    val category: String = DEFAULT_CATEGORY,
    val decision: WishlistDecision = WishlistDecision.CONSIDERING,
    val linkedDemoId: String? = null,
    val linkedDemoIsFolder: Boolean = true,
    val linkedDemoName: String? = null,
    val vendorObjectId: String? = null,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val saleEndsAtMs: Long? = null,
    val reminderLeadTimeMinutes: Int? = null,
    val linkedHuntStopId: String? = null,
) {
    /** Remaining milliseconds until [saleEndsAtMs] (clamped at 0), or `null` when no sale deadline is set. */
    fun remainingSaleMs(nowMs: Long): Long? = saleEndsAtMs?.let { (it - nowMs).coerceAtLeast(0L) }

    /** True when this item has a future sale deadline. */
    fun isSaleActive(nowMs: Long): Boolean = saleEndsAtMs != null && saleEndsAtMs > nowMs

    /** True when this item's sale deadline is in the future and within [windowMs]. */
    fun isExpiringSoon(
        nowMs: Long,
        windowMs: Long = DEFAULT_EXPIRING_SOON_WINDOW_MS,
    ): Boolean {
        val endsAt = saleEndsAtMs ?: return false
        return endsAt > nowMs && (endsAt - nowMs) <= windowMs
    }

    /** True when this item has a sale deadline that has already passed. */
    fun isSaleExpired(nowMs: Long): Boolean = saleEndsAtMs != null && saleEndsAtMs <= nowMs

    /** Canonical store SLURL falling back to [HopTourShareCodec.canonicalSlurl] when coordinates are present. */
    fun resolvedSlurl(): String {
        val explicit = storeSlurl.trim()
        if (explicit.isNotEmpty()) return explicit
        val cleanRegion = regionName.trim()
        if (cleanRegion.isEmpty()) return ""
        val gridHost = gridScope.trim().takeIf { it.contains('.') || it.contains(':') }
        return HopTourShareCodec.canonicalSlurl(
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
            gridHost = gridHost,
        )
    }

    companion object {
        const val DEFAULT_CATEGORY: String = "General"
        const val DEFAULT_EXPIRING_SOON_WINDOW_MS: Long = 48L * 60L * 60L * 1000L
        const val DEFAULT_REMINDER_LEAD_TIME_MINUTES: Int = 60
    }
}

/** Persisted snapshot of all shopping wishlist items for one account+grid scope. */
data class ShoppingWishlistSnapshot(
    val items: List<ShoppingWishlistItem> = emptyList(),
)

/**
 * Budget rollup comparing planned [WishlistDecision.BUY] totals plus outgoing spend
 * against daily, weekly, and monthly limits in [LindenSpendGuardrailConfig] and balance runway
 * using [LindenSpendGuardrailEvaluator].
 */
data class ShoppingWishlistBudgetRollup(
    val plannedBuyLinden: Int = 0,
    val buyCount: Int = 0,
    val skippedCount: Int = 0,
    val consideringCount: Int = 0,
    val purchasedCount: Int = 0,
    val todayOutflowLinden: Int = 0,
    val combinedProjectedLinden: Int = 0,
    val dailyCapLinden: Int = 0,
    val remainingDailyCapLinden: Int = 0,
    val overDailyCapLinden: Int = 0,
    val exceedsDailyCap: Boolean = false,
    val exceedsSinglePaymentThreshold: Boolean = false,
    val isHardBlocked: Boolean = false,
    val guardrailMode: SpendGuardrailMode = SpendGuardrailMode.SOFT_WARNING,
    val weeklyOutflowLinden: Int = 0,
    val combinedProjectedWeeklyLinden: Int = 0,
    val weeklyCapLinden: Int = 0,
    val remainingWeeklyCapLinden: Int = 0,
    val overWeeklyCapLinden: Int = 0,
    val exceedsWeeklyCap: Boolean = false,
    val monthlyOutflowLinden: Int = 0,
    val combinedProjectedMonthlyLinden: Int = 0,
    val monthlyCapLinden: Int = 0,
    val remainingMonthlyCapLinden: Int = 0,
    val overMonthlyCapLinden: Int = 0,
    val exceedsMonthlyCap: Boolean = false,
    val balanceRunway: BalanceRunwayForecast? = null,
) {
    /** Normalized 0..1 progress of combined projected spend against [dailyCapLinden] (0 when uncapped). */
    val progressFraction: Float
        get() = if (dailyCapLinden <= 0) {
            0f
        } else {
            (combinedProjectedLinden.toFloat() / dailyCapLinden.toFloat()).coerceIn(0f, 1f)
        }

    /** Normalized 0..1 progress of combined projected monthly spend against [monthlyCapLinden] (0 when uncapped). */
    val monthlyProgressFraction: Float
        get() = if (monthlyCapLinden <= 0) {
            0f
        } else {
            (combinedProjectedMonthlyLinden.toFloat() / monthlyCapLinden.toFloat()).coerceIn(0f, 1f)
        }

    val hasDailyCap: Boolean
        get() = dailyCapLinden > 0

    val hasWeeklyCap: Boolean
        get() = weeklyCapLinden > 0

    val hasMonthlyCap: Boolean
        get() = monthlyCapLinden > 0

    val exceedsAnyBudgetCap: Boolean
        get() = exceedsDailyCap || exceedsWeeklyCap || exceedsMonthlyCap
}

/** Single item annotated with its price comparison delta inside a category group. */
data class WishlistComparedItem(
    val item: ShoppingWishlistItem,
    val deltaFromLowestLinden: Int,
    val savingsFromHighestLinden: Int,
)

/** Side-by-side comparison grouping for all wishlist entries in one [category]. */
data class WishlistCategoryComparison(
    val category: String,
    val items: List<WishlistComparedItem>,
    val lowestPriceLinden: Int,
    val highestPriceLinden: Int,
) {
    val buyWinner: ShoppingWishlistItem?
        get() = items.firstOrNull { it.item.decision == WishlistDecision.BUY }?.item
}

/**
 * Pure, deterministic budget rollup calculator that reads [LindenSpendGuardrailConfig] and
 * [LindenSpendGuardrailEvaluator] without altering or bypassing checkout guardrail enforcement.
 */
object ShoppingWishlistBudgetCalculator {
    fun calculate(
        items: List<ShoppingWishlistItem>,
        ledger: List<PaymentNotice>,
        config: LindenSpendGuardrailConfig,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        currentBalanceLinden: Int? = null,
    ): ShoppingWishlistBudgetRollup {
        var plannedTotal = 0L
        var buyCount = 0
        var skippedCount = 0
        var consideringCount = 0
        var purchasedCount = 0
        var maxBuyPrice = 0

        for (item in items) {
            when (item.decision) {
                WishlistDecision.BUY -> {
                    buyCount++
                    val safePrice = item.priceLinden.coerceAtLeast(0)
                    plannedTotal += safePrice.toLong()
                    if (safePrice > maxBuyPrice) {
                        maxBuyPrice = safePrice
                    }
                }

                WishlistDecision.SKIPPED -> skippedCount++

                WishlistDecision.CONSIDERING -> consideringCount++

                WishlistDecision.PURCHASED -> purchasedCount++
            }
        }

        val plannedClamped = plannedTotal.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val evaluation = LindenSpendGuardrailEvaluator.evaluate(
            amount = plannedClamped,
            targetId = null,
            targetName = "",
            ledger = ledger,
            config = config,
            checkDuplicate = false,
            nowMs = nowMs,
            zoneId = zoneId,
        )
        val singleItemEvaluation = if (maxBuyPrice > 0) {
            LindenSpendGuardrailEvaluator.evaluate(
                amount = maxBuyPrice,
                targetId = null,
                targetName = "",
                ledger = ledger,
                config = config,
                checkDuplicate = false,
                nowMs = nowMs,
                zoneId = zoneId,
            )
        } else {
            null
        }

        val cap = evaluation.dailyCapLinden
        val combined = evaluation.projectedDailyOutflowLinden
        val remaining = if (cap > 0) (cap - combined).coerceAtLeast(0) else 0
        val overCap = if (cap > 0) (combined - cap).coerceAtLeast(0) else 0
        val exceedsDaily = cap > 0 && combined > cap

        val weeklyCap = evaluation.weeklyCapLinden
        val combinedWeekly = evaluation.projectedWeeklyOutflowLinden
        val remainingWeekly = if (weeklyCap > 0) (weeklyCap - combinedWeekly).coerceAtLeast(0) else 0
        val overWeekly = if (weeklyCap > 0) (combinedWeekly - weeklyCap).coerceAtLeast(0) else 0
        val exceedsWeekly = weeklyCap > 0 && combinedWeekly > weeklyCap

        val monthlyCap = evaluation.monthlyCapLinden
        val combinedMonthly = evaluation.projectedMonthlyOutflowLinden
        val remainingMonthly = if (monthlyCap > 0) (monthlyCap - combinedMonthly).coerceAtLeast(0) else 0
        val overMonthly = if (monthlyCap > 0) (combinedMonthly - monthlyCap).coerceAtLeast(0) else 0
        val exceedsMonthly = monthlyCap > 0 && combinedMonthly > monthlyCap

        val exceedsSingle = singleItemEvaluation?.exceedsSinglePaymentThreshold == true
        val isHardBlocked = evaluation.mode == SpendGuardrailMode.HARD_BLOCK &&
            (exceedsDaily || exceedsWeekly || exceedsMonthly || exceedsSingle)

        val runway = if (currentBalanceLinden != null) {
            LindenSpendGuardrailEvaluator.computeBalanceRunway(
                currentBalanceLinden = currentBalanceLinden,
                notices = ledger,
                wishlistBuyLinden = plannedClamped,
                nowMs = nowMs,
                zoneId = zoneId,
            )
        } else {
            null
        }

        return ShoppingWishlistBudgetRollup(
            plannedBuyLinden = plannedClamped,
            buyCount = buyCount,
            skippedCount = skippedCount,
            consideringCount = consideringCount,
            purchasedCount = purchasedCount,
            todayOutflowLinden = evaluation.todayOutflowLinden,
            combinedProjectedLinden = combined,
            dailyCapLinden = cap,
            remainingDailyCapLinden = remaining,
            overDailyCapLinden = overCap,
            exceedsDailyCap = exceedsDaily,
            exceedsSinglePaymentThreshold = exceedsSingle,
            isHardBlocked = isHardBlocked,
            guardrailMode = evaluation.mode,
            weeklyOutflowLinden = evaluation.weeklyOutflowLinden,
            combinedProjectedWeeklyLinden = combinedWeekly,
            weeklyCapLinden = weeklyCap,
            remainingWeeklyCapLinden = remainingWeekly,
            overWeeklyCapLinden = overWeekly,
            exceedsWeeklyCap = exceedsWeekly,
            monthlyOutflowLinden = evaluation.monthlyOutflowLinden,
            combinedProjectedMonthlyLinden = combinedMonthly,
            monthlyCapLinden = monthlyCap,
            remainingMonthlyCapLinden = remainingMonthly,
            overMonthlyCapLinden = overMonthly,
            exceedsMonthlyCap = exceedsMonthly,
            balanceRunway = runway,
        )
    }
}

/** Pure state-transition reducer and category comparison helper for [ShoppingWishlistSnapshot]. */
object ShoppingWishlistReducer {
    const val MAX_ITEMS: Int = 200

    private val CATEGORY_KEYWORDS: List<Pair<String, List<String>>> = listOf(
        "Hair" to listOf("hair", "bob", "braid", "ponytail", "bangs", "wig", "curls", "waves"),
        "Boots" to listOf("boot", "shoe", "heel", "sneaker", "sandal", "loafer", "slipper"),
        "Outfits" to listOf("dress", "gown", "jacket", "coat", "jeans", "pants", "shirt", "top", "skirt", "suit", "outfit", "lingerie", "bikini", "hoodie"),
        "Skins & Makeup" to listOf("skin", "makeup", "lipstick", "eyeshadow", "blush", "brows", "lashes", "eyes", "tattoo"),
        "Accessories" to listOf("ring", "necklace", "earring", "bracelet", "bag", "purse", "glasses", "hat", "collar", "wings", "jewelry"),
        "Home & Decor" to listOf("chair", "sofa", "table", "lamp", "bed", "rug", "plant", "house", "skybox", "decor", "furniture"),
    )

    /** Infers a sensible default category label from an item's title when none is provided. */
    fun inferCategory(title: String): String {
        val lower = title.lowercase(Locale.US)
        for ((category, keywords) in CATEGORY_KEYWORDS) {
            if (keywords.any { kw -> Regex("""\b${Regex.escape(kw)}""").containsMatchIn(lower) }) {
                return category
            }
        }
        return ShoppingWishlistItem.DEFAULT_CATEGORY
    }

    /**
     * Pins a new vendor item or updates an existing matching entry (by [vendorObjectId] or by
     * matching title + canonical SLURL) while preserving its decision and demo link.
     */
    fun pinOrUpdateItem(
        snapshot: ShoppingWishlistSnapshot,
        title: String,
        creatorName: String,
        priceLinden: Int,
        storeSlurl: String,
        regionName: String,
        x: Int = SlurlParser.DEFAULT_X,
        y: Int = SlurlParser.DEFAULT_Y,
        z: Int = SlurlParser.DEFAULT_Z,
        gridScope: String = "",
        category: String? = null,
        vendorObjectId: String? = null,
        nowMs: Long,
        id: String = UUID.randomUUID().toString(),
        saleEndsAtMs: Long? = null,
        reminderLeadTimeMinutes: Int? = null,
        linkedHuntStopId: String? = null,
    ): Pair<ShoppingWishlistSnapshot, ShoppingWishlistItem> {
        val cleanTitle = title.trim().ifEmpty { regionName.trim().ifEmpty { "Vendor Item" } }
        val cleanCreator = creatorName.trim()
        val safePrice = priceLinden.coerceAtLeast(0)
        val cleanRegion = regionName.trim()
        val cleanGrid = gridScope.trim()
        val cleanSlurl = storeSlurl.trim().ifEmpty {
            if (cleanRegion.isNotEmpty()) {
                val host = cleanGrid.takeIf { it.contains('.') || it.contains(':') }
                HopTourShareCodec.canonicalSlurl(cleanRegion, x, y, z, gridHost = host)
            } else {
                ""
            }
        }
        val cleanVendorId = vendorObjectId?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedCategory = category?.trim()?.takeIf { it.isNotEmpty() } ?: inferCategory(cleanTitle)
        val cleanSaleEndsAt = saleEndsAtMs?.takeIf { it > 0L }
        val cleanReminderLead = reminderLeadTimeMinutes?.takeIf { it > 0 }
        val cleanHuntStopId = linkedHuntStopId?.trim()?.takeIf { it.isNotEmpty() }

        val existingIdx = snapshot.items.indexOfFirst { existing ->
            (cleanVendorId != null && existing.vendorObjectId != null && existing.vendorObjectId.equals(cleanVendorId, ignoreCase = true)) ||
                (
                    existing.title.equals(cleanTitle, ignoreCase = true) &&
                        existing.resolvedSlurl().equals(cleanSlurl, ignoreCase = true) &&
                        cleanSlurl.isNotEmpty()
                    )
        }

        if (existingIdx >= 0) {
            val existing = snapshot.items[existingIdx]
            val updated = existing.copy(
                title = cleanTitle,
                creatorName = cleanCreator.ifEmpty { existing.creatorName },
                priceLinden = safePrice,
                storeSlurl = cleanSlurl.ifEmpty { existing.storeSlurl },
                regionName = cleanRegion.ifEmpty { existing.regionName },
                x = x,
                y = y,
                z = z,
                gridScope = cleanGrid.ifEmpty { existing.gridScope },
                category = category?.trim()?.takeIf { it.isNotEmpty() } ?: existing.category,
                vendorObjectId = cleanVendorId ?: existing.vendorObjectId,
                updatedAtMs = nowMs,
                saleEndsAtMs = cleanSaleEndsAt ?: existing.saleEndsAtMs,
                reminderLeadTimeMinutes = cleanReminderLead ?: existing.reminderLeadTimeMinutes,
                linkedHuntStopId = cleanHuntStopId ?: existing.linkedHuntStopId,
            )
            val mutable = snapshot.items.toMutableList()
            mutable[existingIdx] = updated
            return snapshot.copy(items = mutable) to updated
        }

        val created = ShoppingWishlistItem(
            id = id,
            title = cleanTitle,
            creatorName = cleanCreator,
            priceLinden = safePrice,
            storeSlurl = cleanSlurl,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
            gridScope = cleanGrid,
            category = resolvedCategory,
            decision = WishlistDecision.CONSIDERING,
            vendorObjectId = cleanVendorId,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            saleEndsAtMs = cleanSaleEndsAt,
            reminderLeadTimeMinutes = cleanReminderLead,
            linkedHuntStopId = cleanHuntStopId,
        )
        val updatedList = (listOf(created) + snapshot.items).take(MAX_ITEMS)
        return snapshot.copy(items = updatedList) to created
    }

    fun setDecision(
        snapshot: ShoppingWishlistSnapshot,
        itemId: String,
        decision: WishlistDecision,
        nowMs: Long,
    ): ShoppingWishlistSnapshot = snapshot.copy(
        items = snapshot.items.map { item ->
            if (item.id == itemId) {
                item.copy(decision = decision, updatedAtMs = nowMs)
            } else {
                item
            }
        },
    )

    fun setCategory(
        snapshot: ShoppingWishlistSnapshot,
        itemId: String,
        category: String,
        nowMs: Long,
    ): ShoppingWishlistSnapshot {
        val clean = category.trim().ifEmpty { ShoppingWishlistItem.DEFAULT_CATEGORY }
        return snapshot.copy(
            items = snapshot.items.map { item ->
                if (item.id == itemId) {
                    item.copy(category = clean, updatedAtMs = nowMs)
                } else {
                    item
                }
            },
        )
    }

    fun linkDemo(
        snapshot: ShoppingWishlistSnapshot,
        itemId: String,
        demoId: String?,
        isFolder: Boolean,
        demoName: String?,
        nowMs: Long,
    ): ShoppingWishlistSnapshot = snapshot.copy(
        items = snapshot.items.map { item ->
            if (item.id == itemId) {
                item.copy(
                    linkedDemoId = demoId?.trim()?.takeIf { it.isNotEmpty() },
                    linkedDemoIsFolder = isFolder,
                    linkedDemoName = demoName?.trim()?.takeIf { it.isNotEmpty() },
                    updatedAtMs = nowMs,
                )
            } else {
                item
            }
        },
    )

    /** Sets or clears a weekend sale deadline and reminder lead time on [itemId]. */
    fun setSaleCountdown(
        snapshot: ShoppingWishlistSnapshot,
        itemId: String,
        saleEndsAtMs: Long?,
        reminderLeadTimeMinutes: Int?,
        nowMs: Long,
    ): ShoppingWishlistSnapshot {
        val cleanEnds = saleEndsAtMs?.takeIf { it > 0L }
        val cleanLead = if (cleanEnds != null) {
            reminderLeadTimeMinutes?.takeIf { it > 0 }
        } else {
            null
        }
        return snapshot.copy(
            items = snapshot.items.map { item ->
                if (item.id == itemId) {
                    item.copy(
                        saleEndsAtMs = cleanEnds,
                        reminderLeadTimeMinutes = cleanLead,
                        updatedAtMs = nowMs,
                    )
                } else {
                    item
                }
            },
        )
    }

    /** Links or unlinks a hunt stop ID on [itemId]. */
    fun linkHuntStop(
        snapshot: ShoppingWishlistSnapshot,
        itemId: String,
        huntStopId: String?,
        nowMs: Long,
    ): ShoppingWishlistSnapshot = snapshot.copy(
        items = snapshot.items.map { item ->
            if (item.id == itemId) {
                item.copy(
                    linkedHuntStopId = huntStopId?.trim()?.takeIf { it.isNotEmpty() },
                    updatedAtMs = nowMs,
                )
            } else {
                item
            }
        },
    )

    /**
     * Returns active (non-purchased, non-skipped) wishlist items whose sale ends within
     * [windowMs] of [nowMs], sorted by soonest expiration first.
     */
    fun expiringSoonItems(
        items: List<ShoppingWishlistItem>,
        nowMs: Long,
        windowMs: Long = ShoppingWishlistItem.DEFAULT_EXPIRING_SOON_WINDOW_MS,
    ): List<ShoppingWishlistItem> = items
        .filter {
            it.decision != WishlistDecision.PURCHASED &&
                it.decision != WishlistDecision.SKIPPED &&
                it.isExpiringSoon(nowMs = nowMs, windowMs = windowMs)
        }
        .sortedWith(compareBy<ShoppingWishlistItem> { it.saleEndsAtMs ?: Long.MAX_VALUE }.thenBy { it.title })

    /**
     * Sorts [items] by sale deadline: active upcoming sales earliest-first, followed by items
     * without a sale deadline, followed by already-expired sales.
     */
    fun sortBySaleDeadline(
        items: List<ShoppingWishlistItem>,
        nowMs: Long,
    ): List<ShoppingWishlistItem> = items.sortedWith(
        compareBy<ShoppingWishlistItem> { item ->
            when {
                item.isSaleActive(nowMs) -> 0
                item.saleEndsAtMs == null -> 1
                else -> 2
            }
        }.thenBy { item ->
            if (item.isSaleActive(nowMs)) {
                item.saleEndsAtMs ?: Long.MAX_VALUE
            } else {
                Long.MAX_VALUE
            }
        },
    )

    fun removeItem(
        snapshot: ShoppingWishlistSnapshot,
        itemId: String,
    ): ShoppingWishlistSnapshot = snapshot.copy(
        items = snapshot.items.filterNot { it.id == itemId },
    )

    fun restoreItem(
        snapshot: ShoppingWishlistSnapshot,
        item: ShoppingWishlistItem,
        index: Int,
    ): ShoppingWishlistSnapshot {
        val withoutDuplicate = snapshot.items.filterNot { it.id == item.id }.toMutableList()
        val targetIndex = index.coerceIn(0, withoutDuplicate.size)
        withoutDuplicate.add(targetIndex, item)
        return snapshot.copy(items = withoutDuplicate.take(MAX_ITEMS))
    }

    /**
     * Finds the best non-purchased wishlist entry matching a completed vendor purchase by
     * [vendorObjectId] or by [objectName] + optional [salePrice].
     */
    fun findMatchingForPurchase(
        items: List<ShoppingWishlistItem>,
        vendorObjectId: String?,
        objectName: String,
        salePrice: Int?,
    ): ShoppingWishlistItem? {
        val cleanId = vendorObjectId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanName = objectName.trim()
        val candidates = items.filter { it.decision != WishlistDecision.PURCHASED }
        if (cleanId != null) {
            candidates.firstOrNull { it.vendorObjectId?.equals(cleanId, ignoreCase = true) == true }?.let { return it }
        }
        if (cleanName.isEmpty()) return null
        val exactName = candidates.filter { it.title.equals(cleanName, ignoreCase = true) }
        if (exactName.isNotEmpty()) {
            if (salePrice != null) {
                exactName.firstOrNull { it.priceLinden == salePrice }?.let { return it }
            }
            return exactName.first()
        }
        return candidates.firstOrNull { item ->
            (item.title.contains(cleanName, ignoreCase = true) || cleanName.contains(item.title, ignoreCase = true)) &&
                (salePrice == null || item.priceLinden == salePrice)
        }
    }

    /** Groups wishlist items by category and computes price deltas for side-by-side comparison. */
    fun compareByCategory(items: List<ShoppingWishlistItem>): List<WishlistCategoryComparison> {
        if (items.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<ShoppingWishlistItem>>()
        for (item in items) {
            val key = item.category.trim().ifEmpty { ShoppingWishlistItem.DEFAULT_CATEGORY }
            grouped.getOrPut(key) { ArrayList() }.add(item)
        }
        return grouped.entries.map { (category, groupItems) ->
            val lowest = groupItems.minOf { it.priceLinden.coerceAtLeast(0) }
            val highest = groupItems.maxOf { it.priceLinden.coerceAtLeast(0) }
            val compared = groupItems.map { item ->
                val price = item.priceLinden.coerceAtLeast(0)
                WishlistComparedItem(
                    item = item,
                    deltaFromLowestLinden = (price - lowest).coerceAtLeast(0),
                    savingsFromHighestLinden = (highest - price).coerceAtLeast(0),
                )
            }
            WishlistCategoryComparison(
                category = category,
                items = compared,
                lowestPriceLinden = lowest,
                highestPriceLinden = highest,
            )
        }
    }
}

/**
 * File-backed JSON persistence store for shopping wishlist entries scoped by canonical
 * account + grid key under `<storageDir>/<gridCacheKey>/<accountHash>/wishlist.json`,
 * matching [HopItineraryStore] lifecycle and cleanup guarantees.
 */
open class ShoppingWishlistStore(
    private val storageDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    open fun load(accountScope: String): ShoppingWishlistSnapshot = synchronized(lock) {
        val target = fileForAccount(accountScope) ?: return ShoppingWishlistSnapshot()
        if (!target.isFile) return ShoppingWishlistSnapshot()
        val raw = runCatching { target.readText(Charsets.UTF_8) }.getOrNull() ?: return ShoppingWishlistSnapshot()
        return decode(raw) ?: ShoppingWishlistSnapshot()
    }

    open fun save(accountScope: String, snapshot: ShoppingWishlistSnapshot) {
        synchronized(lock) {
            val target = fileForAccount(accountScope) ?: return
            if (snapshot.items.isEmpty()) {
                if (target.exists()) {
                    val _ = target.delete()
                    AccountGridStorageHelper.pruneEmptyParents(storageDir, target.parentFile)
                }
                return
            }
            val parentDir = target.parentFile ?: return
            if (!parentDir.isDirectory && !parentDir.mkdirs()) return
            val tmp = File(parentDir, "${target.name}$TMP_SUFFIX")
            val encoded = encode(snapshot)
            val wrote = runCatching {
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(encoded, Charsets.UTF_8)
                    val _ = tmp.delete()
                }
                true
            }.getOrElse {
                val _ = tmp.delete()
                false
            }
            if (wrote) {
                val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                    rootDir = storageDir,
                    maxTotalBytes = effectiveMaxTotalBytes,
                    protectedDir = parentDir,
                    allowProtectedEviction = false,
                )
            }
        }
    }

    /** Deletes persisted wishlist data for [accountScope], pruning empty parent directories. */
    open fun clearAccount(accountScope: String) {
        val target = fileForAccount(accountScope) ?: return
        synchronized(lock) {
            val accountDir = target.parentFile
            if (accountDir != null && accountDir != storageDir && accountDir.exists()) {
                val _ = AccountGridStorageHelper.clearAccountDir(storageDir, accountDir, pruneEmptyParents = true)
            } else if (target.exists()) {
                val _ = target.delete()
            }
        }
    }

    /**
     * Deletes all wishlists stored under `<storageDir>/<safeGrid>/`.
     * Rejects blank grid keys so [GridCacheKey.DEFAULT] is never accidentally purged.
     */
    open fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(storageDir, gridCacheKey, rejectBlank = true)
        }
    }

    /** Deletes all persisted wishlists across every grid. */
    fun clearAllGrids() {
        synchronized(lock) {
            if (!storageDir.isDirectory) return
            val children = storageDir.listFiles() ?: return
            for (child in children) {
                val _ = child.deleteRecursively()
            }
        }
    }

    /** Per-grid wishlist bytes across canonical `<storageDir>/<gridCacheKey>/<accountHash>/wishlist.json` files. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        perGridBytesOnDiskLocked()
    }

    /**
     * Total bytes occupied by non-canonical fallback `<storageDir>/<accountDirName>/wishlist.json` files.
     */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        sharedLegacyBytesOnDiskLocked()
    }

    /** Total bytes occupied by all persisted shopping wishlist files across canonical and fallback locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDiskLocked().values.sum() + sharedLegacyBytesOnDiskLocked()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account wishlists first and protecting [activeAccountScope] until inactive scopes
     * are exhausted.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = storageDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let(::dirForAccount),
                allowProtectedFallback = true,
            )
        }
    }

    internal fun dirForAccount(accountScope: String): File? {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return null
        val canonical = ChatLogStore.parseCanonicalAccountScope(normalized)
        return if (canonical != null) {
            File(File(storageDir, canonical.first), canonical.second)
        } else {
            File(storageDir, accountDirName(normalized))
        }
    }

    internal fun fileForAccount(accountScope: String): File? = dirForAccount(accountScope)?.let { File(it, WISHLIST_FILENAME) }

    private fun perGridBytesOnDiskLocked(): Map<String, Long> = AccountGridStorageHelper.perCanonicalGridBytesOnDisk(storageDir, targetFileName = WISHLIST_FILENAME)

    private fun sharedLegacyBytesOnDiskLocked(): Long {
        if (!storageDir.isDirectory) return 0L
        val children = storageDir.listFiles() ?: return 0L
        var total = 0L
        for (child in children) {
            if (child.isDirectory) {
                val flatFile = File(child, WISHLIST_FILENAME)
                if (flatFile.isFile) {
                    total += flatFile.length().coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    @Serializable
    private data class ItemDto(
        val id: String,
        val title: String,
        val creatorName: String = "",
        val priceLinden: Int = 0,
        val storeSlurl: String = "",
        val regionName: String = "",
        val x: Int = SlurlParser.DEFAULT_X,
        val y: Int = SlurlParser.DEFAULT_Y,
        val z: Int = SlurlParser.DEFAULT_Z,
        val gridScope: String = "",
        val category: String = ShoppingWishlistItem.DEFAULT_CATEGORY,
        val decision: String = WishlistDecision.CONSIDERING.name,
        val linkedDemoId: String? = null,
        val linkedDemoIsFolder: Boolean = true,
        val linkedDemoName: String? = null,
        val vendorObjectId: String? = null,
        val createdAtMs: Long = 0L,
        val updatedAtMs: Long = 0L,
        val saleEndsAtMs: Long? = null,
        val reminderLeadTimeMinutes: Int? = null,
        val linkedHuntStopId: String? = null,
    )

    @Serializable
    private data class SnapshotDto(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val items: List<ItemDto> = emptyList(),
    )

    companion object {
        private const val DIRECTORY_NAME = "shopping_wishlists"
        const val WISHLIST_FILENAME = "wishlist.json"
        private const val TMP_SUFFIX = ".tmp"
        const val CURRENT_SCHEMA_VERSION: Int = 1
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L

        internal fun accountDirName(accountScope: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accountScope.trim().lowercase(Locale.US).toByteArray(Charsets.UTF_8))
            return digest.toHexString(0, 16)
        }

        /** Returns true if [accountScope] belongs to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            if (accountScope.isBlank() || gridCacheKey.isBlank()) return false
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val canonical = ChatLogStore.parseCanonicalAccountScope(accountScope)
            if (canonical != null) {
                return canonical.first == safeGrid
            }
            val trimmed = accountScope.trim()
            return trimmed.startsWith("${safeGrid}_", ignoreCase = true) ||
                trimmed.startsWith("$safeGrid:", ignoreCase = true)
        }

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
            prettyPrint = true
        }

        fun encode(snapshot: ShoppingWishlistSnapshot): String {
            val dto = SnapshotDto(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                items = snapshot.items.map { item ->
                    ItemDto(
                        id = item.id,
                        title = item.title,
                        creatorName = item.creatorName,
                        priceLinden = item.priceLinden.coerceAtLeast(0),
                        storeSlurl = item.storeSlurl,
                        regionName = item.regionName,
                        x = item.x,
                        y = item.y,
                        z = item.z,
                        gridScope = item.gridScope,
                        category = item.category,
                        decision = item.decision.name,
                        linkedDemoId = item.linkedDemoId,
                        linkedDemoIsFolder = item.linkedDemoIsFolder,
                        linkedDemoName = item.linkedDemoName,
                        vendorObjectId = item.vendorObjectId,
                        createdAtMs = item.createdAtMs,
                        updatedAtMs = item.updatedAtMs,
                        saleEndsAtMs = item.saleEndsAtMs?.takeIf { it > 0L },
                        reminderLeadTimeMinutes = item.reminderLeadTimeMinutes?.takeIf { it > 0 },
                        linkedHuntStopId = item.linkedHuntStopId?.trim()?.takeIf { it.isNotEmpty() },
                    )
                },
            )
            return json.encodeToString(SnapshotDto.serializer(), dto)
        }

        fun decode(raw: String): ShoppingWishlistSnapshot? {
            val dto = runCatching { json.decodeFromString(SnapshotDto.serializer(), raw) }.getOrNull()
                ?: return null
            if (dto.schemaVersion != CURRENT_SCHEMA_VERSION) return null
            val items = dto.items.take(ShoppingWishlistReducer.MAX_ITEMS).map { item ->
                ShoppingWishlistItem(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    title = item.title.trim().ifEmpty { item.regionName.trim().ifEmpty { "Vendor Item" } },
                    creatorName = item.creatorName.trim(),
                    priceLinden = item.priceLinden.coerceAtLeast(0),
                    storeSlurl = item.storeSlurl.trim(),
                    regionName = item.regionName.trim(),
                    x = item.x.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
                    y = item.y.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
                    z = item.z.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z),
                    gridScope = item.gridScope.trim(),
                    category = item.category.trim().ifEmpty { ShoppingWishlistItem.DEFAULT_CATEGORY },
                    decision = WishlistDecision.fromWireName(item.decision),
                    linkedDemoId = item.linkedDemoId?.trim()?.takeIf { it.isNotEmpty() },
                    linkedDemoIsFolder = item.linkedDemoIsFolder,
                    linkedDemoName = item.linkedDemoName?.trim()?.takeIf { it.isNotEmpty() },
                    vendorObjectId = item.vendorObjectId?.trim()?.takeIf { it.isNotEmpty() },
                    createdAtMs = item.createdAtMs,
                    updatedAtMs = item.updatedAtMs,
                    saleEndsAtMs = item.saleEndsAtMs?.takeIf { it > 0L },
                    reminderLeadTimeMinutes = item.reminderLeadTimeMinutes?.takeIf { it > 0 },
                    linkedHuntStopId = item.linkedHuntStopId?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
            return ShoppingWishlistSnapshot(items = items)
        }
    }
}
