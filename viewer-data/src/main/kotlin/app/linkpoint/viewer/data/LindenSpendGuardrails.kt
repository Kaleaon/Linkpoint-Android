package app.linkpoint.viewer.data

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.model.SpendCategoryClassifier
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt

/** Enforcement policy when a proposed L$ payment crosses a configured spend limit. */
enum class SpendGuardrailMode {
    /** Displays a prominent warning banner and requires explicit confirmation before sending. */
    SOFT_WARNING,

    /** Blocks sending the payment until the user raises or relaxes the configured spend limit. */
    HARD_BLOCK,
    ;

    companion object {
        fun fromWireName(raw: String?): SpendGuardrailMode = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SOFT_WARNING
    }
}

/**
 * Per-account L$ spend guardrail configuration persisted in [Prefs] under
 * `linden_spend_guardrails_v1_<accountScope>`.
 *
 * - [dailyCapLinden]: `0` disables the daily cap.
 * - [weeklyCapLinden]: `0` disables the weekly cap (ISO Monday–Sunday).
 * - [monthlyCapLinden]: `0` disables the monthly cap.
 * - [budgetResetDayOfMonth]: day of month (1..28, default 1) when the monthly budget cycle resets.
 * - [categoryMonthlyCaps]: optional per-[SpendCategory] monthly caps (`0` or absent = disabled).
 * - [singlePaymentThresholdLinden]: `0` disables the single-payment threshold.
 * - [duplicateWindowSeconds]: `0` disables rapid duplicate-payment detection (default 60s).
 */
data class LindenSpendGuardrailConfig(
    val dailyCapLinden: Int = 0,
    val singlePaymentThresholdLinden: Int = 0,
    val mode: SpendGuardrailMode = SpendGuardrailMode.SOFT_WARNING,
    val duplicateWindowSeconds: Int = DEFAULT_DUPLICATE_WINDOW_SECONDS,
    val weeklyCapLinden: Int = 0,
    val monthlyCapLinden: Int = 0,
    val budgetResetDayOfMonth: Int = DEFAULT_BUDGET_RESET_DAY,
    val categoryMonthlyCaps: Map<SpendCategory, Int> = emptyMap(),
) {
    fun clamped(): LindenSpendGuardrailConfig {
        val cleanedCategoryCaps = LinkedHashMap<SpendCategory, Int>()
        for (category in SpendCategory.entries) {
            val rawCap = categoryMonthlyCaps[category] ?: continue
            val safeCap = rawCap.coerceIn(0, MAX_LINDEN_LIMIT)
            if (safeCap > 0) {
                cleanedCategoryCaps[category] = safeCap
            }
        }
        return copy(
            dailyCapLinden = dailyCapLinden.coerceIn(0, MAX_LINDEN_LIMIT),
            weeklyCapLinden = weeklyCapLinden.coerceIn(0, MAX_LINDEN_LIMIT),
            monthlyCapLinden = monthlyCapLinden.coerceIn(0, MAX_LINDEN_LIMIT),
            budgetResetDayOfMonth = budgetResetDayOfMonth.coerceIn(MIN_BUDGET_RESET_DAY, MAX_BUDGET_RESET_DAY),
            categoryMonthlyCaps = cleanedCategoryCaps,
            singlePaymentThresholdLinden = singlePaymentThresholdLinden.coerceIn(0, MAX_LINDEN_LIMIT),
            duplicateWindowSeconds = duplicateWindowSeconds.coerceIn(0, MAX_DUPLICATE_WINDOW_SECONDS),
        )
    }

    fun categoryCapFor(category: SpendCategory): Int = categoryMonthlyCaps[category]?.coerceIn(0, MAX_LINDEN_LIMIT) ?: 0

    fun toJson(): String {
        val safe = clamped()
        val encodedCategoryCaps = safe.categoryMonthlyCaps.entries.associate { (cat, cap) -> cat.name to cap }
        return guardrailJson.encodeToString(
            LindenSpendGuardrailDto.serializer(),
            LindenSpendGuardrailDto(
                dailyCapLinden = safe.dailyCapLinden,
                weeklyCapLinden = safe.weeklyCapLinden,
                monthlyCapLinden = safe.monthlyCapLinden,
                budgetResetDayOfMonth = safe.budgetResetDayOfMonth,
                categoryMonthlyCaps = encodedCategoryCaps,
                singlePaymentThresholdLinden = safe.singlePaymentThresholdLinden,
                mode = safe.mode.name,
                duplicateWindowSeconds = safe.duplicateWindowSeconds,
            ),
        )
    }

    companion object {
        const val DEFAULT_DUPLICATE_WINDOW_SECONDS = 60
        const val MAX_DUPLICATE_WINDOW_SECONDS = 3_600
        const val MAX_LINDEN_LIMIT = 10_000_000
        const val MIN_BUDGET_RESET_DAY = 1
        const val MAX_BUDGET_RESET_DAY = 28
        const val DEFAULT_BUDGET_RESET_DAY = 1

        private val guardrailJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        @Serializable
        private data class LindenSpendGuardrailDto(
            @SerialName("daily_cap_linden")
            val dailyCapLinden: Int = 0,
            @SerialName("weekly_cap_linden")
            val weeklyCapLinden: Int = 0,
            @SerialName("monthly_cap_linden")
            val monthlyCapLinden: Int = 0,
            @SerialName("budget_reset_day_of_month")
            val budgetResetDayOfMonth: Int = DEFAULT_BUDGET_RESET_DAY,
            @SerialName("category_monthly_caps")
            val categoryMonthlyCaps: Map<String, Int> = emptyMap(),
            @SerialName("single_payment_threshold_linden")
            val singlePaymentThresholdLinden: Int = 0,
            @SerialName("mode")
            val mode: String = SpendGuardrailMode.SOFT_WARNING.name,
            @SerialName("duplicate_window_seconds")
            val duplicateWindowSeconds: Int = DEFAULT_DUPLICATE_WINDOW_SECONDS,
        )

        fun fromJson(raw: String?): LindenSpendGuardrailConfig {
            if (raw.isNullOrBlank()) return LindenSpendGuardrailConfig()
            return runCatching {
                val dto = guardrailJson.decodeFromString(LindenSpendGuardrailDto.serializer(), raw)
                val parsedCategoryCaps = LinkedHashMap<SpendCategory, Int>()
                for ((wireName, cap) in dto.categoryMonthlyCaps) {
                    val category = SpendCategory.fromWireName(wireName) ?: continue
                    if (cap > 0) {
                        parsedCategoryCaps[category] = cap
                    }
                }
                LindenSpendGuardrailConfig(
                    dailyCapLinden = dto.dailyCapLinden,
                    weeklyCapLinden = dto.weeklyCapLinden,
                    monthlyCapLinden = dto.monthlyCapLinden,
                    budgetResetDayOfMonth = dto.budgetResetDayOfMonth,
                    categoryMonthlyCaps = parsedCategoryCaps,
                    singlePaymentThresholdLinden = dto.singlePaymentThresholdLinden,
                    mode = SpendGuardrailMode.fromWireName(dto.mode),
                    duplicateWindowSeconds = dto.duplicateWindowSeconds,
                ).clamped()
            }.getOrElse { LindenSpendGuardrailConfig() }
        }
    }
}

/** Inclusive-start, exclusive-end local calendar window for the active monthly budget cycle. */
data class MonthlyBudgetCycle(
    val startDateInclusive: LocalDate,
    val nextResetDateExclusive: LocalDate,
    val resetDayOfMonth: Int,
)

/** Aggregated outgoing L$ spend for one [SpendCategory] within a reporting window. */
data class CategorySpendTotal(
    val category: SpendCategory,
    val totalOutflowLinden: Int,
    val transactionCount: Int,
    val shareFraction: Float,
    val sharePercent: Int,
    val monthlyCapLinden: Int = 0,
) {
    val hasMonthlyCap: Boolean
        get() = monthlyCapLinden > 0

    val exceedsMonthlyCap: Boolean
        get() = monthlyCapLinden > 0 && totalOutflowLinden > monthlyCapLinden
}

/** Qualitative status of a resident's L$ balance runway based on 30-day rolling net flow. */
enum class BalanceRunwayStatus {
    /** Net 30-day flow is negative and current balance is positive. */
    BURNING,

    /** Net 30-day flow is zero while current balance is positive. */
    STABLE_ZERO_BURN,

    /** Net 30-day flow is positive (inflow exceeds outflow) while current balance is positive. */
    GROWING,

    /** Current balance is zero (or negative). */
    ZERO_BALANCE,

    /** Live balance has not been loaded yet. */
    BALANCE_UNAVAILABLE,
}

/** Local on-device L$ balance runway forecast computed from current balance and rolling 30-day net flow. */
data class BalanceRunwayForecast(
    val currentBalanceLinden: Int?,
    val status: BalanceRunwayStatus,
    val daysRemaining: Int?,
    val avgDailyNetBurnLinden: Double,
    val rolling30DayNetLinden: Int,
    val estimatedZeroDate: LocalDate?,
    val wishlistBuyLinden: Int = 0,
    val wishlistRunwayDeltaDays: Int = 0,
) {
    val avgDailyNetBurnRounded: Int
        get() = avgDailyNetBurnLinden.roundToInt().coerceAtLeast(0)
}

/** Result of evaluating a proposed L$ payment against daily, weekly, monthly, category, single-payment, and duplicate guardrails. */
data class SpendGuardrailEvaluation(
    val todayOutflowLinden: Int,
    val projectedDailyOutflowLinden: Int,
    val dailyCapLinden: Int,
    val singlePaymentThresholdLinden: Int,
    val exceedsDailyCap: Boolean,
    val exceedsSinglePaymentThreshold: Boolean,
    val recentDuplicate: PaymentNotice?,
    val mode: SpendGuardrailMode,
    val weeklyOutflowLinden: Int = 0,
    val projectedWeeklyOutflowLinden: Int = 0,
    val weeklyCapLinden: Int = 0,
    val exceedsWeeklyCap: Boolean = false,
    val monthlyOutflowLinden: Int = 0,
    val projectedMonthlyOutflowLinden: Int = 0,
    val monthlyCapLinden: Int = 0,
    val exceedsMonthlyCap: Boolean = false,
    val proposedCategory: SpendCategory? = null,
    val categoryMonthlyOutflowLinden: Int = 0,
    val projectedCategoryMonthlyOutflowLinden: Int = 0,
    val categoryMonthlyCapLinden: Int = 0,
    val exceedsCategoryMonthlyCap: Boolean = false,
) {
    /** True when the configured limit mode forbids sending the payment outright. */
    val isHardBlocked: Boolean
        get() = mode == SpendGuardrailMode.HARD_BLOCK && (
            exceedsDailyCap ||
                exceedsWeeklyCap ||
                exceedsMonthlyCap ||
                exceedsCategoryMonthlyCap ||
                exceedsSinglePaymentThreshold
            )

    /** True when the user must explicitly acknowledge a spend limit or duplicate-payment warning. */
    val requiresExplicitConfirmation: Boolean
        get() = !isHardBlocked && (
            exceedsDailyCap ||
                exceedsWeeklyCap ||
                exceedsMonthlyCap ||
                exceedsCategoryMonthlyCap ||
                exceedsSinglePaymentThreshold ||
                recentDuplicate != null
            )

    val hasAnyAlert: Boolean
        get() = isHardBlocked || requiresExplicitConfirmation
}

/** Pure, deterministic evaluator for daily/weekly/monthly L$ budgets, categories, runway, and duplicate alerts. */
object LindenSpendGuardrailEvaluator {
    private const val RUNWAY_LOOKBACK_DAYS = 30L

    /** Returns the Monday of the ISO week containing [today]. */
    fun currentWeekStartDate(today: LocalDate): LocalDate = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /**
     * Computes the active monthly budget cycle `[startDateInclusive, nextResetDateExclusive)` for [today]
     * using [resetDayOfMonth] clamped to `1..28`.
     */
    fun currentMonthlyCycle(
        today: LocalDate,
        resetDayOfMonth: Int = LindenSpendGuardrailConfig.DEFAULT_BUDGET_RESET_DAY,
    ): MonthlyBudgetCycle {
        val resetDay = resetDayOfMonth.coerceIn(
            LindenSpendGuardrailConfig.MIN_BUDGET_RESET_DAY,
            LindenSpendGuardrailConfig.MAX_BUDGET_RESET_DAY,
        )
        val start = if (today.dayOfMonth >= resetDay) {
            today.withDayOfMonth(resetDay)
        } else {
            today.minusMonths(1).withDayOfMonth(resetDay)
        }
        val nextReset = start.plusMonths(1)
        return MonthlyBudgetCycle(
            startDateInclusive = start,
            nextResetDateExclusive = nextReset,
            resetDayOfMonth = resetDay,
        )
    }

    /**
     * Computes today's cumulative outgoing L$ spend in [zoneId], strictly excluding [PaymentStatus.FAILED]
     * entries and non-outgoing notices.
     */
    fun computeTodayOutflow(
        notices: List<PaymentNotice>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        return computeOutflowInDateRange(
            notices = notices,
            startDateInclusive = today,
            endDateExclusive = today.plusDays(1),
            zoneId = zoneId,
        )
    }

    /**
     * Computes cumulative outgoing L$ spend for the current ISO calendar week (Monday through Sunday)
     * in [zoneId], strictly excluding [PaymentStatus.FAILED] and non-outgoing notices.
     */
    fun computeWeeklyOutflow(
        notices: List<PaymentNotice>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val weekStart = currentWeekStartDate(today)
        return computeOutflowInDateRange(
            notices = notices,
            startDateInclusive = weekStart,
            endDateExclusive = weekStart.plusWeeks(1),
            zoneId = zoneId,
        )
    }

    /**
     * Computes cumulative outgoing L$ spend for the active monthly budget cycle defined by
     * [resetDayOfMonth] (1..28) in [zoneId], strictly excluding [PaymentStatus.FAILED] and non-outgoing notices.
     */
    fun computeMonthlyOutflow(
        notices: List<PaymentNotice>,
        resetDayOfMonth: Int = LindenSpendGuardrailConfig.DEFAULT_BUDGET_RESET_DAY,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val cycle = currentMonthlyCycle(today, resetDayOfMonth)
        return computeOutflowInDateRange(
            notices = notices,
            startDateInclusive = cycle.startDateInclusive,
            endDateExclusive = cycle.nextResetDateExclusive,
            zoneId = zoneId,
        )
    }

    /**
     * Computes per-category outgoing L$ spend within `[startDateInclusive, endDateExclusive)` in [zoneId],
     * strictly excluding [PaymentStatus.FAILED] and non-outgoing notices.
     */
    fun computeCategoryOutflowsInDateRange(
        notices: List<PaymentNotice>,
        startDateInclusive: LocalDate,
        endDateExclusive: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Map<SpendCategory, Int> {
        val totals = LinkedHashMap<SpendCategory, Long>()
        for (notice in notices) {
            if (notice.direction != PaymentDirection.OUTGOING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            val noticeDate = Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate()
            if (noticeDate.isBefore(startDateInclusive) || !noticeDate.isBefore(endDateExclusive)) continue
            val amount = notice.amount.coerceAtLeast(0).toLong()
            if (amount <= 0L) continue
            val category = SpendCategoryClassifier.resolve(notice)
            totals[category] = (totals[category] ?: 0L) + amount
        }
        return totals.mapValues { (_, sum) -> sum.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
    }

    /**
     * Computes a sorted rolling [days]-day outgoing spend breakdown by [SpendCategory] (excluding
     * [PaymentStatus.FAILED] and zero-spend categories).
     */
    fun computeCategoryBreakdown(
        notices: List<PaymentNotice>,
        days: Long = RUNWAY_LOOKBACK_DAYS,
        categoryMonthlyCaps: Map<SpendCategory, Int> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<CategorySpendTotal> {
        if (days <= 0L) return emptyList()
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val cutoff = today.minusDays(days - 1L)
        val sums = LinkedHashMap<SpendCategory, Long>()
        val counts = LinkedHashMap<SpendCategory, Int>()
        var grandTotal = 0L
        for (notice in notices) {
            if (notice.direction != PaymentDirection.OUTGOING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            val noticeDate = Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate()
            if (noticeDate.isBefore(cutoff)) continue
            val amount = notice.amount.coerceAtLeast(0).toLong()
            if (amount <= 0L) continue
            val category = SpendCategoryClassifier.resolve(notice)
            sums[category] = (sums[category] ?: 0L) + amount
            counts[category] = (counts[category] ?: 0) + 1
            grandTotal += amount
        }
        if (grandTotal <= 0L) return emptyList()
        return sums.entries
            .map { (category, sum) ->
                val clamped = sum.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val fraction = (sum.toDouble() / grandTotal.toDouble()).toFloat().coerceIn(0f, 1f)
                CategorySpendTotal(
                    category = category,
                    totalOutflowLinden = clamped,
                    transactionCount = counts[category] ?: 0,
                    shareFraction = fraction,
                    sharePercent = (fraction * 100f).roundToInt().coerceIn(0, 100),
                    monthlyCapLinden = categoryMonthlyCaps[category]?.coerceAtLeast(0) ?: 0,
                )
            }
            .sortedWith(
                compareByDescending<CategorySpendTotal> { it.totalOutflowLinden }
                    .thenBy { it.category.ordinal },
            )
    }

    /**
     * Forecasts remaining L$ balance runway from [currentBalanceLinden] and the rolling 30-day
     * average daily net burn rate (strictly excluding [PaymentStatus.FAILED] notices).
     *
     * Never divides by zero: when rolling 30-day net flow is zero or positive, returns
     * [BalanceRunwayStatus.STABLE_ZERO_BURN] or [BalanceRunwayStatus.GROWING] with `daysRemaining = null`.
     */
    fun computeBalanceRunway(
        currentBalanceLinden: Int?,
        notices: List<PaymentNotice>,
        wishlistBuyLinden: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): BalanceRunwayForecast {
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val cutoff = today.minusDays(RUNWAY_LOOKBACK_DAYS - 1L)
        var inflow30d = 0L
        var outflow30d = 0L
        for (notice in notices) {
            if (notice.status == PaymentStatus.FAILED) continue
            val noticeDate = Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate()
            if (noticeDate.isBefore(cutoff)) continue
            val amount = notice.amount.coerceAtLeast(0).toLong()
            when (notice.direction) {
                PaymentDirection.INCOMING -> inflow30d += amount
                PaymentDirection.OUTGOING -> outflow30d += amount
                PaymentDirection.SYSTEM -> Unit
            }
        }
        val net30dLong = inflow30d - outflow30d
        val net30d = net30dLong.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        val safeWishlist = wishlistBuyLinden.coerceAtLeast(0)
        val avgDailyBurn = if (net30dLong < 0L) (-net30dLong).toDouble() / RUNWAY_LOOKBACK_DAYS.toDouble() else 0.0

        if (currentBalanceLinden == null) {
            return BalanceRunwayForecast(
                currentBalanceLinden = null,
                status = BalanceRunwayStatus.BALANCE_UNAVAILABLE,
                daysRemaining = null,
                avgDailyNetBurnLinden = avgDailyBurn,
                rolling30DayNetLinden = net30d,
                estimatedZeroDate = null,
                wishlistBuyLinden = safeWishlist,
                wishlistRunwayDeltaDays = 0,
            )
        }
        if (currentBalanceLinden <= 0) {
            return BalanceRunwayForecast(
                currentBalanceLinden = currentBalanceLinden,
                status = BalanceRunwayStatus.ZERO_BALANCE,
                daysRemaining = 0,
                avgDailyNetBurnLinden = avgDailyBurn,
                rolling30DayNetLinden = net30d,
                estimatedZeroDate = today,
                wishlistBuyLinden = safeWishlist,
                wishlistRunwayDeltaDays = 0,
            )
        }
        if (net30dLong > 0L) {
            return BalanceRunwayForecast(
                currentBalanceLinden = currentBalanceLinden,
                status = BalanceRunwayStatus.GROWING,
                daysRemaining = null,
                avgDailyNetBurnLinden = 0.0,
                rolling30DayNetLinden = net30d,
                estimatedZeroDate = null,
                wishlistBuyLinden = safeWishlist,
                wishlistRunwayDeltaDays = 0,
            )
        }
        if (net30dLong == 0L || avgDailyBurn <= 0.0) {
            return BalanceRunwayForecast(
                currentBalanceLinden = currentBalanceLinden,
                status = BalanceRunwayStatus.STABLE_ZERO_BURN,
                daysRemaining = null,
                avgDailyNetBurnLinden = 0.0,
                rolling30DayNetLinden = net30d,
                estimatedZeroDate = null,
                wishlistBuyLinden = safeWishlist,
                wishlistRunwayDeltaDays = 0,
            )
        }

        val daysRemaining = floor(currentBalanceLinden.toDouble() / avgDailyBurn)
            .toLong()
            .coerceIn(0L, Int.MAX_VALUE.toLong())
            .toInt()
        val estimatedZero = today.plusDays(daysRemaining.toLong().coerceAtMost(36_500L))
        val wishlistDelta = if (safeWishlist > 0) {
            val afterWishlist = (currentBalanceLinden.toLong() - safeWishlist.toLong()).coerceAtLeast(0L)
            val daysAfterWishlist = floor(afterWishlist.toDouble() / avgDailyBurn)
                .toLong()
                .coerceIn(0L, Int.MAX_VALUE.toLong())
                .toInt()
            (daysRemaining - daysAfterWishlist).coerceAtLeast(0)
        } else {
            0
        }
        return BalanceRunwayForecast(
            currentBalanceLinden = currentBalanceLinden,
            status = BalanceRunwayStatus.BURNING,
            daysRemaining = daysRemaining,
            avgDailyNetBurnLinden = avgDailyBurn,
            rolling30DayNetLinden = net30d,
            estimatedZeroDate = estimatedZero,
            wishlistBuyLinden = safeWishlist,
            wishlistRunwayDeltaDays = wishlistDelta,
        )
    }

    private fun computeOutflowInDateRange(
        notices: List<PaymentNotice>,
        startDateInclusive: LocalDate,
        endDateExclusive: LocalDate,
        zoneId: ZoneId,
    ): Int {
        var total = 0L
        for (notice in notices) {
            if (notice.direction != PaymentDirection.OUTGOING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            val noticeDate = Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate()
            if (!noticeDate.isBefore(startDateInclusive) && noticeDate.isBefore(endDateExclusive)) {
                total += notice.amount.coerceAtLeast(0).toLong()
            }
        }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Returns the most recent outgoing non-failed [PaymentNotice] matching [targetId] (or [targetName]
     * when UUID is unavailable) and [amount] within [windowSeconds] of [nowMs], or `null` if none.
     */
    fun findRecentDuplicate(
        notices: List<PaymentNotice>,
        targetId: UUID?,
        targetName: String,
        amount: Int,
        windowSeconds: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): PaymentNotice? {
        if (windowSeconds <= 0 || amount <= 0) return null
        val windowMs = windowSeconds.toLong() * 1_000L
        val cleanName = targetName.trim()
        var best: PaymentNotice? = null
        for (notice in notices) {
            if (notice.direction != PaymentDirection.OUTGOING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            if (notice.amount != amount) continue
            val ageMs = nowMs - notice.timestampMs
            if (ageMs < 0L || ageMs > windowMs) continue
            val sameTarget = when {
                targetId != null && notice.targetId != null -> notice.targetId == targetId

                cleanName.isNotEmpty() && notice.targetName.isNotBlank() ->
                    notice.targetName.trim().equals(cleanName, ignoreCase = true)

                else -> false
            }
            if (!sameTarget) continue
            if (best == null || notice.timestampMs > best.timestampMs) {
                best = notice
            }
        }
        return best
    }

    fun evaluate(
        amount: Int,
        targetId: UUID?,
        targetName: String,
        ledger: List<PaymentNotice>,
        config: LindenSpendGuardrailConfig,
        checkDuplicate: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        category: SpendCategory? = null,
    ): SpendGuardrailEvaluation {
        val safeConfig = config.clamped()
        val safeAmount = amount.coerceAtLeast(0)
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val todayOutflow = computeTodayOutflow(ledger, nowMs = nowMs, zoneId = zoneId)
        val projectedDaily = (todayOutflow.toLong() + safeAmount.toLong())
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val exceedsDaily = safeConfig.dailyCapLinden > 0 &&
            safeAmount > 0 &&
            projectedDaily > safeConfig.dailyCapLinden

        val weeklyOutflow = computeWeeklyOutflow(ledger, nowMs = nowMs, zoneId = zoneId)
        val projectedWeekly = (weeklyOutflow.toLong() + safeAmount.toLong())
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val exceedsWeekly = safeConfig.weeklyCapLinden > 0 &&
            safeAmount > 0 &&
            projectedWeekly > safeConfig.weeklyCapLinden

        val monthlyCycle = currentMonthlyCycle(today, safeConfig.budgetResetDayOfMonth)
        val monthlyOutflow = computeOutflowInDateRange(
            notices = ledger,
            startDateInclusive = monthlyCycle.startDateInclusive,
            endDateExclusive = monthlyCycle.nextResetDateExclusive,
            zoneId = zoneId,
        )
        val projectedMonthly = (monthlyOutflow.toLong() + safeAmount.toLong())
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val exceedsMonthly = safeConfig.monthlyCapLinden > 0 &&
            safeAmount > 0 &&
            projectedMonthly > safeConfig.monthlyCapLinden

        val categoryCap = if (category != null) safeConfig.categoryCapFor(category) else 0
        val categoryMonthlyOutflow = if (category != null && categoryCap > 0) {
            computeCategoryOutflowsInDateRange(
                notices = ledger,
                startDateInclusive = monthlyCycle.startDateInclusive,
                endDateExclusive = monthlyCycle.nextResetDateExclusive,
                zoneId = zoneId,
            )[category] ?: 0
        } else {
            0
        }
        val projectedCategoryMonthly = (categoryMonthlyOutflow.toLong() + safeAmount.toLong())
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val exceedsCategoryMonthly = category != null &&
            categoryCap > 0 &&
            safeAmount > 0 &&
            projectedCategoryMonthly > categoryCap

        val exceedsSingle = safeConfig.singlePaymentThresholdLinden > 0 &&
            safeAmount >= safeConfig.singlePaymentThresholdLinden
        val duplicate = if (checkDuplicate) {
            findRecentDuplicate(
                notices = ledger,
                targetId = targetId,
                targetName = targetName,
                amount = safeAmount,
                windowSeconds = safeConfig.duplicateWindowSeconds,
                nowMs = nowMs,
            )
        } else {
            null
        }
        return SpendGuardrailEvaluation(
            todayOutflowLinden = todayOutflow,
            projectedDailyOutflowLinden = projectedDaily,
            dailyCapLinden = safeConfig.dailyCapLinden,
            singlePaymentThresholdLinden = safeConfig.singlePaymentThresholdLinden,
            exceedsDailyCap = exceedsDaily,
            exceedsSinglePaymentThreshold = exceedsSingle,
            recentDuplicate = duplicate,
            mode = safeConfig.mode,
            weeklyOutflowLinden = weeklyOutflow,
            projectedWeeklyOutflowLinden = projectedWeekly,
            weeklyCapLinden = safeConfig.weeklyCapLinden,
            exceedsWeeklyCap = exceedsWeekly,
            monthlyOutflowLinden = monthlyOutflow,
            projectedMonthlyOutflowLinden = projectedMonthly,
            monthlyCapLinden = safeConfig.monthlyCapLinden,
            exceedsMonthlyCap = exceedsMonthly,
            proposedCategory = category,
            categoryMonthlyOutflowLinden = categoryMonthlyOutflow,
            projectedCategoryMonthlyOutflowLinden = projectedCategoryMonthly,
            categoryMonthlyCapLinden = categoryCap,
            exceedsCategoryMonthlyCap = exceedsCategoryMonthly,
        )
    }
}
