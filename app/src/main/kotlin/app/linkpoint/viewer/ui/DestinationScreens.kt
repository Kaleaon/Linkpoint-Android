package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.model.SpendCategoryClassifier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.shoppingWishlistController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BuyLindenSheet
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal fun filterTransactionNotices(
    notices: List<PaymentNotice>,
    subViewId: String,
): List<PaymentNotice> = when (subViewId) {
    "payments" -> notices.filter {
        it.direction == PaymentDirection.OUTGOING || it.direction == PaymentDirection.INCOMING
    }

    else -> notices
}

internal data class SessionTotals(
    val inflow: Int,
    val outflow: Int,
)

internal data class TransactionsStatusBanner(
    val message: String,
    val isError: Boolean = false,
)

internal enum class TransactionsTimeWindow {
    SESSION,
    TODAY,
    DAYS_7,
    DAYS_30,
    ALL,
}

internal data class TopRecipientTotal(
    val name: String,
    val totalOutflow: Int,
    val count: Int,
)

internal data class TopPayerTotal(
    val name: String,
    val totalInflow: Int,
    val count: Int,
)

internal data class NetCashflowSummary(
    val inflow: Int,
    val outflow: Int,
) {
    val net: Int
        get() = inflow - outflow
}

internal enum class TransactionsInsightsMode {
    INFLOW,
    OUTFLOW,
    NET,
}

/** User-visible analytics summary labels; English defaults keep the pure formatter testable. */
internal data class TransactionsAnalyticsSummaryLabels(
    val heading: String = "L\$ Revenue & Spend Summary",
    val todayLine: String = "Today: Inflow %1\$s | Outflow %2\$s | Net %3\$s",
    val sevenDayLine: String = "7-Day: Inflow %1\$s | Outflow %2\$s | Net %3\$s",
    val thirtyDayLine: String = "30-Day: Inflow %1\$s | Outflow %2\$s | Net %3\$s",
    val topPayersHeading: String = "Top Payers:",
    val topPayerEntry: String = "- %1\$s (%2\$s): %3\$s",
)

/** User-visible receipt field copy; English defaults keep the pure formatter testable. */
internal data class ReceiptLabels(
    val transactionId: String = "Transaction ID: %1\$s",
    val counterparty: String = "Counterparty: %1\$s",
    val amount: String = "Amount: %1\$s",
    val status: String = "Status: %1\$s",
    val timestamp: String = "Timestamp: %1\$s",
    val balanceAfter: String = "Balance After: %1\$s",
    val details: String = "Details: %1\$s",
    val statusSent: String = "Sent",
    val statusConfirmed: String = "Confirmed",
    val statusReceived: String = "Received",
    val statusFailed: String = "Failed",
) {
    fun statusLabel(status: PaymentStatus): String = when (status) {
        PaymentStatus.SENT -> statusSent
        PaymentStatus.CONFIRMED -> statusConfirmed
        PaymentStatus.RECEIVED -> statusReceived
        PaymentStatus.FAILED -> statusFailed
    }
}

@Composable
internal fun rememberReceiptLabels(): ReceiptLabels = ReceiptLabels(
    transactionId = stringResource(R.string.transactions_receipt_transaction_id),
    counterparty = stringResource(R.string.transactions_receipt_counterparty),
    amount = stringResource(R.string.transactions_receipt_amount),
    status = stringResource(R.string.transactions_receipt_status),
    timestamp = stringResource(R.string.transactions_receipt_timestamp),
    balanceAfter = stringResource(R.string.transactions_receipt_balance_after),
    details = stringResource(R.string.transactions_receipt_details),
    statusSent = stringResource(R.string.commerce_payment_status_sent),
    statusConfirmed = stringResource(R.string.commerce_payment_status_confirmed),
    statusReceived = stringResource(R.string.commerce_payment_status_received),
    statusFailed = stringResource(R.string.commerce_payment_status_failed),
)

internal data class TransactionsPortalUrls(
    val buyCurrencyUrl: String?,
    val transactionHistoryUrl: String?,
) {
    val hasAnyPortal: Boolean
        get() = buyCurrencyUrl != null || transactionHistoryUrl != null
}

internal object TransactionsLogic {
    fun resolvePortalUrls(grid: Grid): TransactionsPortalUrls = TransactionsPortalUrls(
        buyCurrencyUrl = BuyLandModalDefaults.validatedHttpsUrl(grid.buyCurrencyUrl),
        transactionHistoryUrl = BuyLandModalDefaults.validatedHttpsUrl(grid.transactionHistoryUrl),
    )

    private val csvFileDateFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

    @StringRes
    fun inflowLabelRes(window: TransactionsTimeWindow): Int = when (window) {
        TransactionsTimeWindow.ALL -> R.string.transactions_all_inflow
        TransactionsTimeWindow.SESSION -> R.string.transactions_session_inflow
        TransactionsTimeWindow.TODAY -> R.string.transactions_today_inflow
        TransactionsTimeWindow.DAYS_7 -> R.string.transactions_7d_inflow
        TransactionsTimeWindow.DAYS_30 -> R.string.transactions_30d_inflow
    }

    @StringRes
    fun outflowLabelRes(window: TransactionsTimeWindow): Int = when (window) {
        TransactionsTimeWindow.ALL -> R.string.transactions_all_outflow
        TransactionsTimeWindow.SESSION -> R.string.transactions_session_outflow
        TransactionsTimeWindow.TODAY -> R.string.transactions_today_outflow
        TransactionsTimeWindow.DAYS_7 -> R.string.transactions_7d_outflow
        TransactionsTimeWindow.DAYS_30 -> R.string.transactions_30d_outflow
    }

    fun isFiltered(
        subView: String,
        query: String,
        categoryFilter: SpendCategory? = null,
    ): Boolean = !subView.equals("all", ignoreCase = true) || query.isNotBlank() || categoryFilter != null

    fun filterNotices(
        notices: List<PaymentNotice>,
        subView: String,
        query: String,
        timeWindow: TransactionsTimeWindow = TransactionsTimeWindow.ALL,
        sessionNoticeIds: Set<Long>? = null,
        categoryFilter: SpendCategory? = null,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<PaymentNotice> {
        val q = query.trim()
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val cutoff7d = today.minusDays(6)
        val cutoff30d = today.minusDays(29)
        return notices.filter { notice ->
            val matchesWindow = when (timeWindow) {
                TransactionsTimeWindow.ALL -> true

                TransactionsTimeWindow.SESSION -> sessionNoticeIds == null || notice.id in sessionNoticeIds

                TransactionsTimeWindow.TODAY -> {
                    Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate() == today
                }

                TransactionsTimeWindow.DAYS_7 -> {
                    !Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate().isBefore(cutoff7d)
                }

                TransactionsTimeWindow.DAYS_30 -> {
                    !Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate().isBefore(cutoff30d)
                }
            }
            if (!matchesWindow) return@filter false
            val matchesTab = when (subView.lowercase(Locale.ROOT)) {
                "payments" -> notice.direction == PaymentDirection.OUTGOING
                "receipts" -> notice.direction == PaymentDirection.INCOMING
                else -> true
            }
            if (!matchesTab) return@filter false
            if (categoryFilter != null && SpendCategoryClassifier.resolve(notice) != categoryFilter) {
                return@filter false
            }
            if (q.isEmpty()) {
                true
            } else {
                notice.targetName.contains(q, ignoreCase = true) ||
                    notice.description.contains(q, ignoreCase = true) ||
                    notice.simulatorMessage.contains(q, ignoreCase = true) ||
                    notice.id.toString().contains(q, ignoreCase = true) ||
                    (notice.ownerName?.contains(q, ignoreCase = true) == true)
            }
        }
    }

    fun computeTotals(notices: List<PaymentNotice>): SessionTotals {
        var inflow = 0
        var outflow = 0
        for (notice in notices) {
            if (notice.status == PaymentStatus.FAILED) continue
            when (notice.direction) {
                PaymentDirection.INCOMING -> inflow += notice.amount.coerceAtLeast(0)
                PaymentDirection.OUTGOING -> outflow += notice.amount.coerceAtLeast(0)
                PaymentDirection.SYSTEM -> Unit
            }
        }
        return SessionTotals(inflow = inflow, outflow = outflow)
    }

    fun computeTodayOutflow(
        notices: List<PaymentNotice>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int = LindenSpendGuardrailEvaluator.computeTodayOutflow(notices, nowMs = nowMs, zoneId = zoneId)

    fun computeRollingDaysOutflow(
        notices: List<PaymentNotice>,
        days: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        if (days <= 0L) return 0
        val cutoff = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().minusDays(days - 1L)
        var total = 0L
        for (notice in notices) {
            if (notice.direction != PaymentDirection.OUTGOING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            val noticeDate = Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate()
            if (!noticeDate.isBefore(cutoff)) {
                total += notice.amount.coerceAtLeast(0).toLong()
            }
        }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun computeTopRecipients(
        notices: List<PaymentNotice>,
        limit: Int = 5,
        locale: Locale = Locale.getDefault(),
    ): List<TopRecipientTotal> {
        if (limit <= 0) return emptyList()
        val totals = LinkedHashMap<String, Pair<Int, Int>>()
        val displayNames = HashMap<String, String>()
        for (notice in notices) {
            if (notice.direction != PaymentDirection.OUTGOING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            val amt = notice.amount.coerceAtLeast(0)
            if (amt <= 0) continue
            val display = notice.targetName.trim().ifBlank { "—" }
            val key = display.lowercase(Locale.ROOT)
            displayNames.putIfAbsent(key, display)
            val prev = totals[key]
            totals[key] = if (prev == null) amt to 1 else (prev.first + amt) to (prev.second + 1)
        }
        val nameComparator = LocaleFormatters.stringComparator(locale = locale)
        return totals.entries
            .map { (key, agg) ->
                TopRecipientTotal(
                    name = displayNames[key] ?: key,
                    totalOutflow = agg.first,
                    count = agg.second,
                )
            }
            .sortedWith(
                compareByDescending<TopRecipientTotal> { it.totalOutflow }
                    .thenComparator { a, b ->
                        val nameCmp = nameComparator.compare(a.name, b.name)
                        if (nameCmp != 0) nameCmp else a.name.compareTo(b.name)
                    },
            )
            .take(limit)
    }

    fun computeTodayInflow(
        notices: List<PaymentNotice>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int = computeRollingDaysInflow(notices = notices, days = 1L, nowMs = nowMs, zoneId = zoneId)

    fun computeRollingDaysInflow(
        notices: List<PaymentNotice>,
        days: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        if (days <= 0L) return 0
        val cutoff = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().minusDays(days - 1L)
        var total = 0L
        for (notice in notices) {
            if (notice.direction != PaymentDirection.INCOMING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            val noticeDate = Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate()
            if (!noticeDate.isBefore(cutoff)) {
                total += notice.amount.coerceAtLeast(0).toLong()
            }
        }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun computeNetCashflow(
        notices: List<PaymentNotice>,
        days: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): NetCashflowSummary {
        if (days != null) {
            if (days <= 0L) return NetCashflowSummary(inflow = 0, outflow = 0)
            val inflow = computeRollingDaysInflow(notices, days = days, nowMs = nowMs, zoneId = zoneId)
            val outflow = computeRollingDaysOutflow(notices, days = days, nowMs = nowMs, zoneId = zoneId)
            return NetCashflowSummary(inflow = inflow, outflow = outflow)
        }
        val totals = computeTotals(notices)
        return NetCashflowSummary(inflow = totals.inflow, outflow = totals.outflow)
    }

    fun computeTopPayers(
        notices: List<PaymentNotice>,
        limit: Int = 5,
        locale: Locale = Locale.getDefault(),
    ): List<TopPayerTotal> {
        if (limit <= 0) return emptyList()
        val totals = LinkedHashMap<String, Pair<Int, Int>>()
        val displayNames = HashMap<String, String>()
        for (notice in notices) {
            if (notice.direction != PaymentDirection.INCOMING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            val amt = notice.amount.coerceAtLeast(0)
            if (amt <= 0) continue
            val display = notice.targetName.trim().ifBlank { "—" }
            val key = display.lowercase(Locale.ROOT)
            displayNames.putIfAbsent(key, display)
            val prev = totals[key]
            totals[key] = if (prev == null) amt to 1 else (prev.first + amt) to (prev.second + 1)
        }
        val nameComparator = LocaleFormatters.stringComparator(locale = locale)
        return totals.entries
            .map { (key, agg) ->
                TopPayerTotal(
                    name = displayNames[key] ?: key,
                    totalInflow = agg.first,
                    count = agg.second,
                )
            }
            .sortedWith(
                compareByDescending<TopPayerTotal> { it.totalInflow }
                    .thenComparator { a, b ->
                        val nameCmp = nameComparator.compare(a.name, b.name)
                        if (nameCmp != 0) nameCmp else a.name.compareTo(b.name)
                    },
            )
            .take(limit)
    }

    fun formatAnalyticsSummaryText(
        todayNet: NetCashflowSummary,
        sevenDayNet: NetCashflowSummary,
        thirtyDayNet: NetCashflowSummary,
        topPayers: List<TopPayerTotal>,
        locale: Locale = Locale.getDefault(),
        labels: TransactionsAnalyticsSummaryLabels = TransactionsAnalyticsSummaryLabels(),
    ): String = buildString {
        appendLine(labels.heading)
        appendLine(
            labels.todayLine.format(
                locale,
                LocaleFormatters.formatSignedLinden(todayNet.inflow, locale = locale),
                LocaleFormatters.formatSignedLinden(-todayNet.outflow, locale = locale),
                LocaleFormatters.formatSignedLinden(todayNet.net, locale = locale),
            ),
        )
        appendLine(
            labels.sevenDayLine.format(
                locale,
                LocaleFormatters.formatSignedLinden(sevenDayNet.inflow, locale = locale),
                LocaleFormatters.formatSignedLinden(-sevenDayNet.outflow, locale = locale),
                LocaleFormatters.formatSignedLinden(sevenDayNet.net, locale = locale),
            ),
        )
        appendLine(
            labels.thirtyDayLine.format(
                locale,
                LocaleFormatters.formatSignedLinden(thirtyDayNet.inflow, locale = locale),
                LocaleFormatters.formatSignedLinden(-thirtyDayNet.outflow, locale = locale),
                LocaleFormatters.formatSignedLinden(thirtyDayNet.net, locale = locale),
            ),
        )
        if (topPayers.isNotEmpty()) {
            appendLine(labels.topPayersHeading)
            topPayers.forEach { payer ->
                appendLine(
                    labels.topPayerEntry.format(
                        locale,
                        payer.name,
                        LocaleFormatters.formatInteger(payer.count, locale = locale),
                        LocaleFormatters.formatSignedLinden(payer.totalInflow, locale = locale),
                    ),
                )
            }
        }
    }.trimEnd()

    fun defaultCsvFilename(
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val dateStr = Instant.ofEpochMilli(nowMs).atZone(zoneId).format(csvFileDateFmt)
        return "linkpoint-linden-ledger-$dateStr.csv"
    }

    fun formatReceiptText(
        notice: PaymentNotice,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
        labels: ReceiptLabels = ReceiptLabels(),
    ): String {
        val timeText = LocaleFormatters.formatLocalizedDateTime(
            timestampMs = notice.timestampMs,
            timeStyle = FormatStyle.MEDIUM,
            zoneId = zoneId,
            locale = locale,
        )
        val signedAmount = when (notice.direction) {
            PaymentDirection.OUTGOING -> LocaleFormatters.formatLinden(
                notice.amount,
                template = "-L$ %s",
                locale = locale,
            )

            PaymentDirection.INCOMING -> LocaleFormatters.formatLinden(
                notice.amount,
                template = "+L$ %s",
                locale = locale,
            )

            PaymentDirection.SYSTEM -> if (notice.amount > 0) {
                LocaleFormatters.formatLinden(notice.amount, locale = locale)
            } else {
                LocaleFormatters.lindenFallback(locale)
            }
        }
        return buildString {
            appendLine(labels.transactionId.format(notice.id))
            appendLine(labels.counterparty.format(notice.targetName.ifBlank { "—" }))
            appendLine(labels.amount.format(signedAmount))
            appendLine(labels.status.format(labels.statusLabel(notice.status)))
            appendLine(labels.timestamp.format(timeText))
            notice.balanceAfter?.let {
                appendLine(labels.balanceAfter.format(LocaleFormatters.formatLinden(it, locale = locale)))
            }
            val detail = notice.description.ifBlank { notice.simulatorMessage }
            if (detail.isNotBlank()) {
                appendLine(labels.details.format(detail))
            }
        }.trimEnd()
    }
}

/**
 * Dedicated resident-facing L$ Transactions screen showing live L$ balance, `Send L$` and
 * grid-scoped web portal actions (`Buy L$` / `Web History`), `All`/`Payments`/`Receipts`
 * sub-view filtering, session inflow/outflow summary, search filtering, and itemized
 * transaction receipt inspection.
 */
@Composable
fun TransactionsScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val ctx = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val balance by session.balance.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val activeGrid = remember(host.prefs.gridKey, customGrids) {
        Grid.byKey(host.prefs.gridKey, customGrids)
    }
    val notices by rememberHydratedLindenLedgerEntries(host.lindenLedger)
    val sessionNoticeIds by host.lindenLedger.currentSessionNoticeIds.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()
    val wishlistState by host.shoppingWishlistController.state.collectAsStateWithLifecycle()
    val portalUrls = remember(activeGrid) {
        TransactionsLogic.resolvePortalUrls(activeGrid)
    }
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_TRANSACTIONS] ?: "all"
    var activeWindow by remember { mutableStateOf(TransactionsTimeWindow.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategoryFilter by remember { mutableStateOf<SpendCategory?>(null) }
    var insightsExpanded by remember { mutableStateOf(false) }
    var showRecipientPicker by remember { mutableStateOf(false) }
    var showGuardrailsDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showBuyLindenSheet by rememberSaveable { mutableStateOf(false) }
    var selectedReceiptId by remember { mutableStateOf<Long?>(null) }
    var statusBanner by remember { mutableStateOf<TransactionsStatusBanner?>(null) }
    val splitSelection = LocalNonWorldSplitSelection.current

    val filtered = remember(notices, activeSubView, activeWindow, sessionNoticeIds, searchQuery, selectedCategoryFilter) {
        TransactionsLogic.filterNotices(
            notices = notices,
            subView = activeSubView,
            query = searchQuery,
            timeWindow = activeWindow,
            sessionNoticeIds = sessionNoticeIds,
            categoryFilter = selectedCategoryFilter,
        )
    }
    val totals = remember(filtered) { TransactionsLogic.computeTotals(filtered) }
    val isFiltered = remember(activeSubView, searchQuery, selectedCategoryFilter) {
        TransactionsLogic.isFiltered(activeSubView, searchQuery, selectedCategoryFilter)
    }
    val baseInflowLabel = stringResource(TransactionsLogic.inflowLabelRes(activeWindow))
    val baseOutflowLabel = stringResource(TransactionsLogic.outflowLabelRes(activeWindow))
    val inflowLabel = if (isFiltered) {
        stringResource(R.string.transactions_filtered_label_format, baseInflowLabel)
    } else {
        baseInflowLabel
    }
    val outflowLabel = if (isFiltered) {
        stringResource(R.string.transactions_filtered_label_format, baseOutflowLabel)
    } else {
        baseOutflowLabel
    }
    val todayInflow = remember(notices) { TransactionsLogic.computeTodayInflow(notices) }
    val sevenDayInflow = remember(notices) { TransactionsLogic.computeRollingDaysInflow(notices, days = 7L) }
    val thirtyDayInflow = remember(notices) { TransactionsLogic.computeRollingDaysInflow(notices, days = 30L) }
    val todayOutflow = remember(notices) { TransactionsLogic.computeTodayOutflow(notices) }
    val sevenDayOutflow = remember(notices) { TransactionsLogic.computeRollingDaysOutflow(notices, days = 7L) }
    val thirtyDayOutflow = remember(notices) { TransactionsLogic.computeRollingDaysOutflow(notices, days = 30L) }
    val weeklyOutflow = remember(notices) { LindenSpendGuardrailEvaluator.computeWeeklyOutflow(notices) }
    val monthlyCycle = remember(spendGuardrails.budgetResetDayOfMonth) {
        LindenSpendGuardrailEvaluator.currentMonthlyCycle(
            today = LocalDate.now(),
            resetDayOfMonth = spendGuardrails.budgetResetDayOfMonth,
        )
    }
    val monthlyOutflow = remember(notices, spendGuardrails.budgetResetDayOfMonth) {
        LindenSpendGuardrailEvaluator.computeMonthlyOutflow(
            notices = notices,
            resetDayOfMonth = spendGuardrails.budgetResetDayOfMonth,
        )
    }
    val categoryBreakdown = remember(notices) {
        LindenSpendGuardrailEvaluator.computeCategoryBreakdown(notices, days = 30L)
    }
    val plannedWishlistBuyLinden = remember(wishlistState.items) {
        wishlistState.items
            .filter { it.decision == WishlistDecision.BUY }
            .sumOf { it.priceLinden.coerceAtLeast(0).toLong() }
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    }
    val balanceRunway = remember(balance, notices, plannedWishlistBuyLinden) {
        LindenSpendGuardrailEvaluator.computeBalanceRunway(
            currentBalanceLinden = balance,
            notices = notices,
            wishlistBuyLinden = plannedWishlistBuyLinden,
        )
    }
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val topRecipients = remember(filtered, activeLocaleTags, defaultLocale) {
        TransactionsLogic.computeTopRecipients(filtered, limit = 3, locale = defaultLocale)
    }
    val topPayers = remember(filtered, activeLocaleTags, defaultLocale) {
        TransactionsLogic.computeTopPayers(filtered, limit = 3, locale = defaultLocale)
    }
    val summaryLabels = TransactionsAnalyticsSummaryLabels(
        heading = stringResource(R.string.transactions_summary_export_heading),
        todayLine = stringResource(R.string.transactions_summary_export_today),
        sevenDayLine = stringResource(R.string.transactions_summary_export_7d),
        thirtyDayLine = stringResource(R.string.transactions_summary_export_30d),
        topPayersHeading = stringResource(R.string.transactions_summary_export_top_payers),
        topPayerEntry = stringResource(R.string.transactions_summary_export_top_payer_entry),
    )
    val summaryCopiedText = stringResource(R.string.transactions_summary_copied)

    val buyPortalLaunchedText = stringResource(R.string.transactions_buy_portal_launched, activeGrid.label)
    val buyPortalErrorText = stringResource(R.string.transactions_buy_portal_error)
    val webHistoryLaunchedText = stringResource(R.string.transactions_web_history_launched, activeGrid.label)
    val webHistoryErrorText = stringResource(R.string.transactions_web_history_error)
    val portalDisclosure = if (portalUrls.hasAnyPortal) {
        stringResource(R.string.transactions_portal_disclosure_available)
    } else {
        stringResource(R.string.transactions_portal_disclosure_unavailable)
    }
    val receiptCopiedText = stringResource(R.string.transactions_receipt_copied)
    val clearDoneText = stringResource(R.string.transactions_clear_history_done)
    val guardrailsSavedText = stringResource(R.string.transactions_guardrails_saved)

    fun launchPortalUrl(
        url: String,
        successMessage: String,
        errorMessage: String,
    ) {
        val opened = launchValidatedHttpsUrl(ctx, url)
        statusBanner = TransactionsStatusBanner(
            message = if (opened) successMessage else errorMessage,
            isError = !opened,
        )
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val snapshot = filtered
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                SafDocumentWriter.writeStream(
                    context = ctx,
                    uri = uri,
                    openErrorMessage = ctx.getString(R.string.transactions_export_csv_open_error),
                ) { output ->
                    host.lindenLedger.exportCsv(snapshot, output)
                }
            }
            statusBanner = result.fold(
                onSuccess = { count ->
                    TransactionsStatusBanner(
                        message = ctx.resources.getQuantityString(R.plurals.transactions_export_csv_success, count, count),
                        isError = false,
                    )
                },
                onFailure = { err ->
                    val reason = err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.transactions_export_csv_unknown_error,
                        logTag = "TransactionsExport",
                    )
                    TransactionsStatusBanner(
                        message = ctx.getString(R.string.transactions_export_csv_failed, reason),
                        isError = true,
                    )
                },
            )
        }
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            val _ = runConnectedSessionAction(session) {
                session.refreshBalance()
            }
        }
    }

    val overlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding()
    val hasShellOverlayBottom = overlayBottom > 0.dp
    val screenPadding = look.densityTokens.screenPadding
    val embeddedInFloater = LocalEmbeddedInFloater.current
    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize().testTag("transactions_screen"),
        maxWidth = 760.dp,
        contentPadding = when {
            embeddedInFloater -> PaddingValues(0.dp)
            hasShellOverlayBottom -> PaddingValues(start = screenPadding, top = screenPadding, end = screenPadding)
            else -> null
        },
        contentModifier = Modifier.testTag("transactions_screen_content"),
    ) {
        ThemedToolPanel(
            title = stringResource(R.string.dest_transactions_title),
            subtitle = stringResource(R.string.dest_transactions_subtitle),
            accentColor = cs.primary,
            scrollableBody = false,
            embeddedInFloater = embeddedInFloater,
            fillHeight = true,
            modifier = Modifier.fillMaxSize(),
        ) {
            val compactCardPadding = PaddingValues(
                start = if (look.cardAccentBarWidth > 0.dp) 8.dp else 12.dp,
                end = 12.dp,
                top = 8.dp,
                bottom = 8.dp,
            )
            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            val controlExtraSpacing = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                    .testTag("transactions_notices_list"),
                contentPadding = if (hasShellOverlayBottom) {
                    PaddingValues(bottom = screenPadding).withShellOverlayBottom()
                } else {
                    PaddingValues()
                },
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                if (!isConnected) {
                    item(key = "reconnecting_banner") {
                        SimulatorReconnectingBanner(
                            modifier = Modifier.padding(bottom = controlExtraSpacing),
                            testTag = "transactions_reconnecting_banner",
                        )
                    }
                }
                item(key = "hero_card") {
                    TransactionsHeroCard(
                        balance = balance,
                        isConnected = isConnected,
                        activeWindow = activeWindow,
                        onWindowSelected = { activeWindow = it },
                        inflowLabel = inflowLabel,
                        outflowLabel = outflowLabel,
                        totals = totals,
                        filteredCount = filtered.size,
                        onRefresh = {
                            val _ = runConnectedSessionAction(session) {
                                session.refreshBalance()
                            }
                        },
                        onSendLinden = { showRecipientPicker = true },
                        onBuyLinden = if (activeGrid.helperUri.isNotBlank()) {
                            { showBuyLindenSheet = true }
                        } else {
                            portalUrls.buyCurrencyUrl?.let { url ->
                                { launchPortalUrl(url, buyPortalLaunchedText, buyPortalErrorText) }
                            }
                        },
                        onWebHistory = portalUrls.transactionHistoryUrl?.let { url ->
                            { launchPortalUrl(url, webHistoryLaunchedText, webHistoryErrorText) }
                        },
                        portalDisclosure = portalDisclosure,
                        hasWebPortal = portalUrls.hasAnyPortal,
                        onExportCsv = {
                            val _ = exportCsvLauncher.safeLaunch(TransactionsLogic.defaultCsvFilename()) {
                                statusBanner = TransactionsStatusBanner(
                                    ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable),
                                    isError = true,
                                )
                            }
                        },
                        exportEnabled = filtered.isNotEmpty(),
                    )
                }
                item(key = "insights_section") {
                    TransactionsInsightsSection(
                        expanded = insightsExpanded,
                        onToggleExpanded = { insightsExpanded = !insightsExpanded },
                        todayInflow = todayInflow,
                        sevenDayInflow = sevenDayInflow,
                        thirtyDayInflow = thirtyDayInflow,
                        todayOutflow = todayOutflow,
                        sevenDayOutflow = sevenDayOutflow,
                        thirtyDayOutflow = thirtyDayOutflow,
                        dailyCapLinden = spendGuardrails.dailyCapLinden,
                        weeklyOutflow = weeklyOutflow,
                        weeklyCapLinden = spendGuardrails.weeklyCapLinden,
                        monthlyOutflow = monthlyOutflow,
                        monthlyCapLinden = spendGuardrails.monthlyCapLinden,
                        monthlyCycle = monthlyCycle,
                        balanceRunway = balanceRunway,
                        categoryBreakdown = categoryBreakdown,
                        selectedCategoryFilter = selectedCategoryFilter,
                        onToggleCategoryFilter = { category ->
                            selectedCategoryFilter = if (selectedCategoryFilter == category) null else category
                        },
                        topPayers = topPayers,
                        topRecipients = topRecipients,
                        hasNotices = notices.isNotEmpty(),
                        exportEnabled = filtered.isNotEmpty(),
                        compactCardPadding = compactCardPadding,
                        onCopySummary = {
                            val summaryText = TransactionsLogic.formatAnalyticsSummaryText(
                                todayNet = NetCashflowSummary(inflow = todayInflow, outflow = todayOutflow),
                                sevenDayNet = NetCashflowSummary(inflow = sevenDayInflow, outflow = sevenDayOutflow),
                                thirtyDayNet = NetCashflowSummary(inflow = thirtyDayInflow, outflow = thirtyDayOutflow),
                                topPayers = topPayers,
                                locale = defaultLocale,
                                labels = summaryLabels,
                            )
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipData.newPlainText(summaryLabels.heading, summaryText).toClipEntry(),
                                )
                                statusBanner = TransactionsStatusBanner(summaryCopiedText, isError = false)
                            }
                        },
                        onExportCsv = {
                            val _ = exportCsvLauncher.safeLaunch(TransactionsLogic.defaultCsvFilename()) {
                                statusBanner = TransactionsStatusBanner(
                                    ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable),
                                    isError = true,
                                )
                            }
                        },
                        onOpenGuardrails = { showGuardrailsDialog = true },
                        onRequestClearHistory = { showClearConfirm = true },
                    )
                }
                item(key = "search_input") {
                    ThemedSearchTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                        label = { Text(stringResource(R.string.transactions_search_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = controlExtraSpacing)
                            .worldTextInputFocus(host.worldInput)
                            .testTag("transactions_search_input"),
                    )
                }
                selectedCategoryFilter?.let { activeCategory ->
                    item(key = "active_category_filter") {
                        TransactionsActiveCategoryFilterBar(
                            activeCategory = activeCategory,
                            onClear = { selectedCategoryFilter = null },
                        )
                    }
                }
                statusBanner?.let { banner ->
                    item(key = "status_banner") {
                        ThemedInlineStatusBanner(
                            message = banner.message,
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
                                .testTag("transactions_status_banner"),
                            tone = if (banner.isError) {
                                StatusBadgeTone.ERROR
                            } else {
                                StatusBadgeTone.NEUTRAL
                            },
                            textStyle = MaterialTheme.typography.labelSmall,
                            liveRegionMode = if (banner.isError) {
                                LiveRegionMode.Assertive
                            } else {
                                LiveRegionMode.Polite
                            },
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item(key = "empty_notices") {
                        TransactionsEmptyLedgerState(hasAnyNotices = notices.isNotEmpty())
                    }
                } else {
                    items(filtered, key = { it.id }) { notice ->
                        TransactionLedgerCard(
                            notice = notice,
                            onViewReceipt = {
                                if (splitSelection?.isSplitDetailPaneActive == true) {
                                    splitSelection.selectTransaction(notice.id)
                                } else {
                                    selectedReceiptId = notice.id
                                }
                            },
                            onOpenProfile = { targetId, targetName ->
                                host.openProfile(targetId, targetName)
                            },
                        )
                    }
                }
            }
        }
    }

    TransactionsActionDialogs(
        host = host,
        activeGrid = activeGrid,
        balance = balance,
        spendGuardrails = spendGuardrails,
        showBuyLindenSheet = showBuyLindenSheet,
        showRecipientPicker = showRecipientPicker,
        showGuardrailsDialog = showGuardrailsDialog,
        showClearConfirm = showClearConfirm,
        onDismissBuyLinden = { showBuyLindenSheet = false },
        onBuyLindenSuccess = { purchasedLinden ->
            showBuyLindenSheet = false
            statusBanner = TransactionsStatusBanner(
                message = ctx.getString(
                    app.linkpoint.viewer.uicomponents.R.string.buy_linden_purchase_success,
                    LocaleFormatters.formatLinden(purchasedLinden),
                ),
                isError = false,
            )
            val _ = runConnectedSessionAction(session) {
                session.refreshBalance()
            }
        },
        onDismissRecipientPicker = { showRecipientPicker = false },
        onConfirmRecipient = { recipientId, recipientName ->
            showRecipientPicker = false
            host.openPaymentModal(PaymentTarget.Resident(recipientId, recipientName))
        },
        onDismissGuardrails = { showGuardrailsDialog = false },
        onSaveGuardrails = { updated ->
            host.updateLindenSpendGuardrails(updated)
            statusBanner = TransactionsStatusBanner(guardrailsSavedText, isError = false)
            showGuardrailsDialog = false
        },
        onDismissClearConfirm = { showClearConfirm = false },
        onConfirmClear = {
            showClearConfirm = false
            scope.launch {
                host.clearLindenLedger()
                statusBanner = TransactionsStatusBanner(clearDoneText, isError = false)
            }
        },
    )

    val selectedReceipt = remember(notices, selectedReceiptId) {
        selectedReceiptId?.let { id -> notices.firstOrNull { it.id == id } }
    }
    selectedReceipt?.let { receipt ->
        TransactionReceiptDialog(
            receipt = receipt,
            onDismiss = { selectedReceiptId = null },
            onSelectCategory = { chosen ->
                scope.launch {
                    host.updateLindenTransactionCategory(receipt.id, chosen)
                    val effectiveCategory = chosen ?: SpendCategoryClassifier.classifyAutomatic(receipt)
                    val label = ctx.getString(spendCategoryLabelRes(effectiveCategory))
                    val msg = if (chosen == null) {
                        ctx.getString(R.string.transactions_receipt_category_reset, label)
                    } else {
                        ctx.getString(R.string.transactions_receipt_category_updated, label)
                    }
                    statusBanner = TransactionsStatusBanner(msg, isError = false)
                }
            },
            onCopyReceipt = { clipLabel, formatted ->
                scope.launch {
                    clipboard.setClipEntry(
                        ClipData.newPlainText(clipLabel, formatted).toClipEntry(),
                    )
                    statusBanner = TransactionsStatusBanner(receiptCopiedText, isError = false)
                    selectedReceiptId = null
                }
            },
            onOpenProfile = { residentTargetId, targetName ->
                selectedReceiptId = null
                host.openProfile(residentTargetId, targetName)
            },
        )
    }
}

@Composable
private fun TransactionsActiveCategoryFilterBar(
    activeCategory: SpendCategory,
    onClear: () -> Unit,
) {
    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transactions_active_category_filter_bar"),
        horizontalSpacing = 8.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            selected = true,
            onClick = onClear,
            label = {
                Text(
                    stringResource(
                        R.string.transactions_category_filter_active,
                        spendCategoryLabel(activeCategory),
                    ),
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("transactions_active_category_filter_chip"),
        )
    }
}

@Composable
private fun TransactionsEmptyLedgerState(hasAnyNotices: Boolean) {
    // scrollable = false: this item lives in the
    // transactions LazyColumn, which already scrolls;
    // LinkpointStateBlock's default inner verticalScroll
    // would be measured with infinite height here.
    LinkpointStateBlock(
        kind = StateBlockKind.EMPTY,
        title = stringResource(R.string.dest_transactions_title),
        message = stringResource(
            if (hasAnyNotices) {
                R.string.transactions_no_matches
            } else {
                R.string.payment_notices_empty
            },
        ),
        icon = LinkpointIcons.System.Wallet,
        scrollable = false,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transactions_empty_notices"),
    )
}

@Composable
private fun TransactionsActionDialogs(
    host: ViewerHost,
    activeGrid: Grid,
    balance: Int?,
    spendGuardrails: LindenSpendGuardrailConfig,
    showBuyLindenSheet: Boolean,
    showRecipientPicker: Boolean,
    showGuardrailsDialog: Boolean,
    showClearConfirm: Boolean,
    onDismissBuyLinden: () -> Unit,
    onBuyLindenSuccess: (Int) -> Unit,
    onDismissRecipientPicker: () -> Unit,
    onConfirmRecipient: (UUID, String) -> Unit,
    onDismissGuardrails: () -> Unit,
    onSaveGuardrails: (LindenSpendGuardrailConfig) -> Unit,
    onDismissClearConfirm: () -> Unit,
    onConfirmClear: () -> Unit,
) {
    if (showBuyLindenSheet) {
        BuyLindenSheet(
            activeGrid = activeGrid,
            currentBalance = balance,
            session = host.session,
            onDismiss = onDismissBuyLinden,
            onPurchaseSuccess = onBuyLindenSuccess,
        )
    }
    if (showRecipientPicker) {
        ResidentPickerDialog(
            target = null,
            requiresNoCopyConfirm = false,
            host = host,
            dialogTitleOverride = stringResource(R.string.transactions_select_recipient),
            onDismiss = onDismissRecipientPicker,
            onConfirmShare = onConfirmRecipient,
        )
    }
    if (showGuardrailsDialog) {
        SpendGuardrailsConfigDialog(
            host = host,
            initialConfig = spendGuardrails,
            onDismiss = onDismissGuardrails,
            onSave = onSaveGuardrails,
        )
    }
    if (showClearConfirm) {
        TransactionsClearHistoryDialog(
            onDismiss = onDismissClearConfirm,
            onConfirmClear = onConfirmClear,
        )
    }
}

@Composable
private fun TransactionsClearHistoryDialog(
    onDismiss: () -> Unit,
    onConfirmClear: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(LinkpointIcons.Action.ClearList, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = stringResource(R.string.transactions_clear_history_title),
        text = { Text(stringResource(R.string.transactions_clear_history_message)) },
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            ThemedButton(
                onClick = onConfirmClear,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.error,
                    contentColor = contentCs.onError,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("transactions_clear_history_confirm_button"),
            ) {
                Text(stringResource(R.string.transactions_clear_history_confirm))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.commerce_grid_search_cancel))
            }
        },
    )
}

@Composable
private fun TransactionReceiptDialog(
    receipt: PaymentNotice,
    onDismiss: () -> Unit,
    onSelectCategory: (SpendCategory?) -> Unit,
    onCopyReceipt: (clipLabel: String, formattedReceipt: String) -> Unit,
    onOpenProfile: (residentTargetId: UUID, targetName: String) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val locale = Locale.getDefault()
    val receiptLabels = rememberReceiptLabels()
    val receiptClipLabel = stringResource(R.string.transactions_receipt_clip_label)
    val formattedReceipt = remember(receipt, locale, receiptLabels) {
        TransactionsLogic.formatReceiptText(receipt, locale = locale, labels = receiptLabels)
    }
    val residentTargetId = receipt.targetId?.takeIf { receipt.isResident }
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(LinkpointIcons.World.TransactionReceipt, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = stringResource(R.string.transactions_receipt_title),
        text = {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                ThemedCard(
                    shape = look.tileShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = formattedReceipt,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = frostedCs.onSurface,
                    )
                }
                ReceiptCategoryOverrideSection(
                    notice = receipt,
                    onSelectCategory = onSelectCategory,
                )
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onCopyReceipt(receiptClipLabel, formattedReceipt) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("transactions_copy_receipt_button"),
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(R.string.transactions_receipt_copy))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.uri_dialog_close))
            }
            if (residentTargetId != null) {
                ThemedButton(
                    onClick = { onOpenProfile(residentTargetId, receipt.targetName) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("transactions_receipt_view_profile_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Avatar.Profile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(R.string.transactions_action_view_profile))
                }
            }
        },
    )
}
