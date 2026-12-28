package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.net.TelemetryEntry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.diagnostics.BugReportExporter
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.BlockKeypadUnitPosition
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
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.shouldUseFourColumnMetricStrip
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonColors
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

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

internal object TransactionsLogic {
    const val LINDEX_BUY_URL = "https://secondlife.com/my/lindex/buy.php"
    val LINDEX_PACKAGE_AMOUNTS: List<Int> = listOf(1000, 2500)
    val LINDEX_BUY_PRESETS: List<Int> = listOf(500, 1000, 2500, 5000)

    /**
     * Local LindeX benchmark rate (`~248.5 L$/USD`) used solely for clearly labeled approximate
     * USD readouts without making network exchange-rate calls.
     */
    const val LINDEX_BENCHMARK_LINDEN_PER_USD = 248.5

    fun approximateUsd(lindenAmount: Int): Double = lindenAmount.toDouble() / LINDEX_BENCHMARK_LINDEN_PER_USD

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

    fun isFiltered(subView: String, query: String): Boolean = !subView.equals("all", ignoreCase = true) || query.isNotBlank()

    fun filterNotices(
        notices: List<PaymentNotice>,
        subView: String,
        query: String,
        timeWindow: TransactionsTimeWindow = TransactionsTimeWindow.ALL,
        sessionNoticeIds: Set<Long>? = null,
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
 * Dedicated resident-facing L$ Transactions screen showing live L$ balance, `Send L$` / `Buy L$`
 * actions, `All`/`Payments`/`Receipts` sub-view filtering, session inflow/outflow summary,
 * search filtering, and itemized transaction receipt inspection.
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
    val notices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val sessionNoticeIds by host.lindenLedger.currentSessionNoticeIds.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_TRANSACTIONS] ?: "all"
    var activeWindow by remember { mutableStateOf(TransactionsTimeWindow.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var insightsExpanded by remember { mutableStateOf(false) }
    var showRecipientPicker by remember { mutableStateOf(false) }
    var showGuardrailsDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showBuyLindenSheet by rememberSaveable { mutableStateOf(false) }
    var showBuyLindenKeypad by rememberSaveable { mutableStateOf(false) }
    var selectedReceipt by remember { mutableStateOf<PaymentNotice?>(null) }
    var statusBanner by remember { mutableStateOf<TransactionsStatusBanner?>(null) }
    val splitSelection = LocalNonWorldSplitSelection.current

    val filtered = remember(notices, activeSubView, activeWindow, sessionNoticeIds, searchQuery) {
        TransactionsLogic.filterNotices(
            notices = notices,
            subView = activeSubView,
            query = searchQuery,
            timeWindow = activeWindow,
            sessionNoticeIds = sessionNoticeIds,
        )
    }
    val totals = remember(filtered) { TransactionsLogic.computeTotals(filtered) }
    val isFiltered = remember(activeSubView, searchQuery) {
        TransactionsLogic.isFiltered(activeSubView, searchQuery)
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

    val lindexErrorText = stringResource(R.string.transactions_buy_lindex_error)
    val receiptCopiedText = stringResource(R.string.transactions_receipt_copied)
    val clearDoneText = stringResource(R.string.transactions_clear_history_done)
    val guardrailsSavedText = stringResource(R.string.transactions_guardrails_saved)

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
                        onBuyLinden = { showBuyLindenSheet = true },
                        onExportCsv = {
                            val _ = exportCsvLauncher.safeLaunch(TransactionsLogic.defaultCsvFilename()) {
                                statusBanner = TransactionsStatusBanner(
                                    ctx.getString(R.string.picker_file_unavailable),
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
                                    ctx.getString(R.string.picker_file_unavailable),
                                    isError = true,
                                )
                            }
                        },
                        onOpenGuardrails = { showGuardrailsDialog = true },
                        onRequestClearHistory = { showClearConfirm = true },
                    )
                }
                item(key = "search_input") {
                    ThemedTextField(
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
                        // scrollable = false: this item lives in the
                        // transactions LazyColumn, which already scrolls;
                        // LinkpointStateBlock's default inner verticalScroll
                        // would be measured with infinite height here.
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            title = stringResource(R.string.dest_transactions_title),
                            message = stringResource(
                                if (notices.isEmpty()) {
                                    R.string.payment_notices_empty
                                } else {
                                    R.string.transactions_no_matches
                                },
                            ),
                            icon = LinkpointIcons.System.Wallet,
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("transactions_empty_notices"),
                        )
                    }
                } else {
                    items(filtered, key = { it.id }) { notice ->
                        TransactionLedgerCard(
                            notice = notice,
                            onViewReceipt = {
                                if (splitSelection?.isSplitDetailPaneActive == true) {
                                    splitSelection.selectTransaction(notice.id)
                                } else {
                                    selectedReceipt = notice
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

    fun launchLindexCheckout(amountLinden: Int) {
        val formattedAmount = LocaleFormatters.formatLinden(amountLinden)
        val opened = launchValidatedHttpsUrl(ctx, TransactionsLogic.LINDEX_BUY_URL)
        statusBanner = if (opened) {
            TransactionsStatusBanner(
                message = ctx.getString(R.string.transactions_buy_lindex_launched, formattedAmount),
                isError = false,
            )
        } else {
            TransactionsStatusBanner(
                message = lindexErrorText,
                isError = true,
            )
        }
    }

    if (showBuyLindenSheet) {
        LindeXBuyPackageDialog(
            onSelectPackage = { amount ->
                showBuyLindenSheet = false
                launchLindexCheckout(amount)
            },
            onSelectCustomAmount = {
                showBuyLindenSheet = false
                showBuyLindenKeypad = true
            },
            onDismiss = { showBuyLindenSheet = false },
        )
    }

    if (showBuyLindenKeypad) {
        BlockKeypadDialog(
            title = stringResource(R.string.transactions_buy_linden_title),
            subtitle = stringResource(R.string.transactions_buy_linden_keypad_subtitle),
            unit = "L$",
            unitPosition = BlockKeypadUnitPosition.PREFIX,
            minValue = 1,
            maxValue = null,
            presets = TransactionsLogic.LINDEX_BUY_PRESETS,
            confirmLabel = stringResource(R.string.transactions_buy_linden_open_lindex),
            presetPrefix = "+",
            onConfirm = { amount ->
                showBuyLindenKeypad = false
                launchLindexCheckout(amount)
            },
            onDismiss = { showBuyLindenKeypad = false },
        )
    }

    if (showRecipientPicker) {
        ResidentPickerDialog(
            target = null,
            requiresNoCopyConfirm = false,
            host = host,
            dialogTitleOverride = stringResource(R.string.transactions_select_recipient),
            onDismiss = { showRecipientPicker = false },
            onConfirmShare = { recipientId, recipientName ->
                showRecipientPicker = false
                host.openPaymentModal(PaymentTarget.Resident(recipientId, recipientName))
            },
        )
    }

    if (showGuardrailsDialog) {
        SpendGuardrailsConfigDialog(
            host = host,
            initialConfig = spendGuardrails,
            onDismiss = { showGuardrailsDialog = false },
            onSave = { updated ->
                host.updateLindenSpendGuardrails(updated)
                statusBanner = TransactionsStatusBanner(guardrailsSavedText, isError = false)
                showGuardrailsDialog = false
            },
        )
    }

    if (showClearConfirm) {
        ThemedAlertDialog(
            onDismissRequest = { showClearConfirm = false },
            icon = { Icon(LinkpointIcons.Action.ClearList, contentDescription = null, tint = cs.error) },
            title = { Text(stringResource(R.string.transactions_clear_history_title)) },
            text = { Text(stringResource(R.string.transactions_clear_history_message)) },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showClearConfirm = false
                        scope.launch {
                            host.clearLindenLedger()
                            statusBanner = TransactionsStatusBanner(clearDoneText, isError = false)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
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
                    onClick = { showClearConfirm = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.commerce_grid_search_cancel))
                }
            },
        )
    }

    selectedReceipt?.let { receipt ->
        val locale = Locale.getDefault()
        val receiptLabels = rememberReceiptLabels()
        val receiptClipLabel = stringResource(R.string.transactions_receipt_clip_label)
        val formattedReceipt = remember(receipt, locale, receiptLabels) {
            TransactionsLogic.formatReceiptText(receipt, locale = locale, labels = receiptLabels)
        }
        val residentTargetId = receipt.targetId?.takeIf { receipt.isResident }
        ThemedAlertDialog(
            onDismissRequest = { selectedReceipt = null },
            icon = { Icon(LinkpointIcons.World.TransactionReceipt, contentDescription = null, tint = cs.primary) },
            title = { Text(stringResource(R.string.transactions_receipt_title)) },
            text = {
                ThemedCard(
                    shape = look.tileShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = formattedReceipt,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = cs.onSurface,
                    )
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText(receiptClipLabel, formattedReceipt).toClipEntry(),
                            )
                            statusBanner = TransactionsStatusBanner(receiptCopiedText, isError = false)
                            selectedReceipt = null
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("transactions_copy_receipt_button"),
                ) {
                    Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.transactions_receipt_copy))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { selectedReceipt = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.uri_dialog_close))
                }
                if (residentTargetId != null) {
                    ThemedButton(
                        onClick = {
                            selectedReceipt = null
                            host.openProfile(residentTargetId, receipt.targetName)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("transactions_receipt_view_profile_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Avatar.Profile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.transactions_action_view_profile))
                    }
                }
            },
        )
    }
}

@Composable
private fun LindeXBuyPackageDialog(
    onSelectPackage: (Int) -> Unit,
    onSelectCustomAmount: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily

    ThemedDialog(
        title = stringResource(R.string.transactions_buy_linden_title),
        subtitle = stringResource(R.string.transactions_buy_linden_subtitle),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("transactions_buy_linden_sheet"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("transactions_buy_linden_cancel"),
            ) {
                Text(stringResource(R.string.action_cancel), fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            TransactionsLogic.LINDEX_PACKAGE_AMOUNTS.forEach { amount ->
                ThemedButton(
                    onClick = { onSelectPackage(amount) },
                    variant = ThemedButtonVariant.TONAL,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.cardPadding,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .testTag("transactions_buy_package_$amount"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = LocaleFormatters.formatLinden(amount),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = monoFont,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = cs.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.transactions_buy_linden_package_caption),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            ThemedButton(
                onClick = onSelectCustomAmount,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.cardPadding,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .testTag("transactions_buy_custom_amount"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.transactions_buy_linden_custom_option),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.transactions_buy_linden_custom_caption),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = LinkpointIcons.Nav.TilesGrid,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Text(
                text = stringResource(R.string.transactions_buy_linden_handoff_note),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TransactionsHeroCard(
    balance: Int?,
    isConnected: Boolean,
    activeWindow: TransactionsTimeWindow,
    onWindowSelected: (TransactionsTimeWindow) -> Unit,
    inflowLabel: String,
    outflowLabel: String,
    totals: SessionTotals,
    filteredCount: Int,
    onRefresh: () -> Unit,
    onSendLinden: () -> Unit,
    onBuyLinden: () -> Unit,
    onExportCsv: () -> Unit,
    exportEnabled: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val compactButtonPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    val netFlow = totals.inflow - totals.outflow
    val netColor = when {
        netFlow > 0 -> lp.ok
        netFlow < 0 -> cs.error
        else -> cs.onSurface
    }

    ThemedCard(
        contentPadding = LocalLinkpointDensity.current.cardContentPadding,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transactions_hero_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.commerce_linden_payment_modal_current_balance),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = balance?.let { LocaleFormatters.formatLinden(it) }
                            ?: LocaleFormatters.isolateLtr(stringResource(R.string.commerce_linden_placeholder)),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("transactions_balance_amount"),
                    )
                    if (isConnected && balance != null) {
                        val currentLocale = Locale.getDefault()
                        val approxUsd = LocaleFormatters.formatDecimal(
                            TransactionsLogic.approximateUsd(balance),
                            decimals = 2,
                            locale = currentLocale,
                        )
                        val benchmarkRate = LocaleFormatters.formatDecimal(
                            TransactionsLogic.LINDEX_BENCHMARK_LINDEN_PER_USD,
                            decimals = 1,
                            locale = currentLocale,
                        )
                        Text(
                            text = stringResource(
                                R.string.transactions_hero_approx_usd_format,
                                approxUsd,
                                benchmarkRate,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("transactions_balance_usd_estimate"),
                        )
                    }
                }
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                ThemedButton(
                    enabled = isConnected,
                    onClick = onRefresh,
                    contentPadding = compactButtonPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("transactions_refresh_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.commerce_linden_payment_modal_refresh),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Single-row adaptive actions: at compact widths or large font scales,
            // keep Send L$ inline and collapse Buy L$ / Export CSV into an overflow
            // menu so the hero stays one 48.dp row high and keeps the Insights toggle
            // above the fold on a 360x600 viewport.
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.transactions_send_linden),
                        icon = LinkpointIcons.Comms.Send,
                        onClick = onSendLinden,
                        contentPadding = compactButtonPadding,
                        variant = ThemedButtonVariant.PRIMARY,
                        testTag = "transactions_send_linden_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.transactions_buy_linden),
                        icon = LinkpointIcons.Inventory.ShoppingCart,
                        onClick = onBuyLinden,
                        contentPadding = compactButtonPadding,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "transactions_buy_linden_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.transactions_export_csv),
                        icon = LinkpointIcons.Action.Download,
                        onClick = onExportCsv,
                        enabled = exportEnabled,
                        contentPadding = compactButtonPadding,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "transactions_export_csv_button",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.OVERFLOW_SECONDARY,
                horizontalSpacing = 6.dp,
                overflowButtonTestTag = "transactions_actions_more_button",
                overflowMenuTestTag = "transactions_actions_more_menu",
                modifier = Modifier.testTag("transactions_primary_actions"),
            )

            val windows = listOf(
                Triple(TransactionsTimeWindow.SESSION, R.string.transactions_window_session, "session"),
                Triple(TransactionsTimeWindow.TODAY, R.string.transactions_window_today, "today"),
                Triple(TransactionsTimeWindow.DAYS_7, R.string.transactions_window_7d, "7d"),
                Triple(TransactionsTimeWindow.DAYS_30, R.string.transactions_window_30d, "30d"),
                Triple(TransactionsTimeWindow.ALL, R.string.transactions_window_all, "all"),
            )
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transactions_time_window_chips"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(windows, key = { it.third }) { (window, labelRes, tagSuffix) ->
                    ThemedChip(
                        selected = activeWindow == window,
                        onClick = { onWindowSelected(window) },
                        label = {
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("transactions_window_$tagSuffix"),
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transactions_metrics_strip"),
            ) {
                val inflowValue = LocaleFormatters.formatSignedLinden(totals.inflow, alwaysShowPositiveSign = true)
                val outflowValue = LocaleFormatters.formatSignedLinden(-totals.outflow)
                val netLabel = stringResource(R.string.transactions_net_flow)
                val netValue = LocaleFormatters.formatSignedLinden(netFlow, alwaysShowPositiveSign = netFlow > 0)
                val countLabel = stringResource(R.string.transactions_filtered_count)
                val countValue = LocaleFormatters.formatInteger(filteredCount)

                if (shouldUseFourColumnMetricStrip(maxWidth, currentEffectiveFontScale())) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        TransactionsMetricTile(
                            label = inflowLabel,
                            value = inflowValue,
                            valueColor = lp.ok,
                            modifier = Modifier.weight(1f).testTag("transactions_session_inflow_card"),
                        )
                        TransactionsMetricTile(
                            label = outflowLabel,
                            value = outflowValue,
                            valueColor = cs.onSurface,
                            modifier = Modifier.weight(1f).testTag("transactions_session_outflow_card"),
                        )
                        TransactionsMetricTile(
                            label = netLabel,
                            value = netValue,
                            valueColor = netColor,
                            modifier = Modifier.weight(1f).testTag("transactions_net_flow_card"),
                        )
                        TransactionsMetricTile(
                            label = countLabel,
                            value = countValue,
                            valueColor = cs.onSurface,
                            modifier = Modifier.weight(1f).testTag("transactions_filtered_count_card"),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            TransactionsMetricTile(
                                label = inflowLabel,
                                value = inflowValue,
                                valueColor = lp.ok,
                                modifier = Modifier.weight(1f).testTag("transactions_session_inflow_card"),
                            )
                            TransactionsMetricTile(
                                label = outflowLabel,
                                value = outflowValue,
                                valueColor = cs.onSurface,
                                modifier = Modifier.weight(1f).testTag("transactions_session_outflow_card"),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            TransactionsMetricTile(
                                label = netLabel,
                                value = netValue,
                                valueColor = netColor,
                                modifier = Modifier.weight(1f).testTag("transactions_net_flow_card"),
                            )
                            TransactionsMetricTile(
                                label = countLabel,
                                value = countValue,
                                valueColor = cs.onSurface,
                                modifier = Modifier.weight(1f).testTag("transactions_filtered_count_card"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionsMetricTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal enum class GridConsoleSeverity {
    INFO,
    WARN,
    ERROR,
}

internal data class GridConsoleCounts(
    val entries: Int,
    val info: Int,
    val warnings: Int,
    val errors: Int,
)

internal enum class GridConsoleEmptyState {
    NO_LOGS,
    ALL_SEVERITIES_OFF,
    QUERY_NO_MATCH,
    FILTER_NO_MATCH,
}

internal object GridConsoleLogic {
    val ALL_SEVERITIES: Set<GridConsoleSeverity> = GridConsoleSeverity.entries.toSet()

    fun severitiesForSubView(activeSubView: String): Set<GridConsoleSeverity> = if (activeSubView.equals("errors", ignoreCase = true)) {
        setOf(GridConsoleSeverity.ERROR)
    } else {
        ALL_SEVERITIES
    }

    fun classifySeverity(entry: TelemetryEntry): GridConsoleSeverity {
        val codeUpper = entry.code.uppercase()
        val catUpper = entry.category.uppercase()
        val msgUpper = entry.message.uppercase()
        return when {
            codeUpper.contains("ERROR") ||
                codeUpper.contains("FATAL") ||
                codeUpper.contains("FAIL") ||
                codeUpper.contains("EXHAUSTED") ||
                codeUpper.contains("CRASH") ||
                catUpper.contains("ERROR") -> GridConsoleSeverity.ERROR

            codeUpper.contains("WARN") ||
                codeUpper.contains("RETRY") ||
                codeUpper.contains("TIMEOUT") ||
                codeUpper.contains("OFFLINE") ||
                msgUpper.contains("WARN") -> GridConsoleSeverity.WARN

            else -> GridConsoleSeverity.INFO
        }
    }

    fun summarize(logs: List<TelemetryEntry>): GridConsoleCounts {
        var info = 0
        var warnings = 0
        var errors = 0
        for (entry in logs) {
            when (classifySeverity(entry)) {
                GridConsoleSeverity.INFO -> info++
                GridConsoleSeverity.WARN -> warnings++
                GridConsoleSeverity.ERROR -> errors++
            }
        }
        return GridConsoleCounts(
            entries = logs.size,
            info = info,
            warnings = warnings,
            errors = errors,
        )
    }

    fun filterLogs(
        logs: List<TelemetryEntry>,
        activeLevels: Set<GridConsoleSeverity>,
        query: String,
    ): List<TelemetryEntry> {
        if (activeLevels.isEmpty()) return emptyList()
        val q = query.trim()
        return logs.filter { log ->
            if (classifySeverity(log) !in activeLevels) {
                return@filter false
            }
            if (q.isEmpty()) {
                true
            } else {
                log.code.contains(q, ignoreCase = true) ||
                    log.category.contains(q, ignoreCase = true) ||
                    log.message.contains(q, ignoreCase = true) ||
                    (log.details?.entries?.any { (k, v) -> k.contains(q, ignoreCase = true) || v.contains(q, ignoreCase = true) } == true)
            }
        }
    }

    fun filterLogs(
        logs: List<TelemetryEntry>,
        activeSubView: String,
        query: String,
    ): List<TelemetryEntry> = filterLogs(
        logs = logs,
        activeLevels = severitiesForSubView(activeSubView),
        query = query,
    )

    fun countBufferedSincePause(
        liveLogs: List<TelemetryEntry>,
        pausedSnapshot: List<TelemetryEntry>,
    ): Int {
        if (liveLogs.isEmpty()) return 0
        val pausedHeadId = pausedSnapshot.firstOrNull()?.id ?: return liveLogs.size
        val headIndex = liveLogs.indexOfFirst { it.id == pausedHeadId }
        return if (headIndex >= 0) headIndex else liveLogs.size
    }

    fun resolveEmptyState(
        totalLogs: Int,
        activeLevels: Set<GridConsoleSeverity>,
        query: String,
    ): GridConsoleEmptyState = when {
        totalLogs == 0 -> GridConsoleEmptyState.NO_LOGS
        activeLevels.isEmpty() -> GridConsoleEmptyState.ALL_SEVERITIES_OFF
        query.isNotBlank() && activeLevels.size == GridConsoleSeverity.entries.size -> GridConsoleEmptyState.QUERY_NO_MATCH
        else -> GridConsoleEmptyState.FILTER_NO_MATCH
    }

    @StringRes
    fun severityLabelRes(severity: GridConsoleSeverity): Int = when (severity) {
        GridConsoleSeverity.INFO -> R.string.dest_grid_console_severity_info
        GridConsoleSeverity.WARN -> R.string.dest_grid_console_severity_warn
        GridConsoleSeverity.ERROR -> R.string.dest_grid_console_severity_error
    }

    fun formatDisplayTimestamp(
        timestamp: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String {
        val trimmed = timestamp.trim()
        if (trimmed.isEmpty()) return ""
        val instant = runCatching { Instant.parse(trimmed) }
            .recoverCatching { OffsetDateTime.parse(trimmed).toInstant() }
            .getOrNull()
            ?: return trimmed
        return LocaleFormatters.isolateLtr(
            LocaleFormatters.formatLocalizedTime(
                timestampMs = instant.toEpochMilli(),
                zoneId = zoneId,
                locale = locale,
            ),
            locale = locale,
        )
    }

    fun formatLogsForExport(logs: List<TelemetryEntry>): String = logs.joinToString("\n") { log ->
        val level = classifySeverity(log).name
        "[${log.timestamp}] [$level] [${log.code}] ${log.message}${log.details?.let { " $it" } ?: ""}"
    }

    fun exportLogsToDownloads(
        context: Context,
        content: String,
        fileName: String = "grid-console-${System.currentTimeMillis()}.log",
    ): String {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/${BugReportExporter.DOWNLOADS_SUBFOLDER}"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException(context.getString(R.string.dest_grid_console_export_create_failed, fileName))
        try {
            resolver.openOutputStream(insertedUri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: throw IOException(context.getString(R.string.dest_grid_console_export_open_failed, fileName))
            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)
            return "$relativePath/$fileName"
        } catch (t: Throwable) {
            val _ = runCatching { resolver.delete(insertedUri, null, null) }
            throw t
        }
    }

    suspend fun runDownloadExport(
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        export: () -> String,
        formatSuccess: (String) -> String,
        formatFailure: (String) -> String,
        unknownError: String = "Unknown error",
        mapError: (Throwable) -> String = { unknownError },
    ): String {
        val result = withContext(ioDispatcher) {
            runCatching { export() }
        }
        result.exceptionOrNull()?.let { error ->
            if (error is CancellationException) throw error
        }
        return result.fold(
            onSuccess = { exportedPath -> formatSuccess(exportedPath) },
            onFailure = { error -> formatFailure(mapError(error)) },
        )
    }
}

/**
 * Dedicated developer Grid Console screen displaying live telemetry logs from
 * `host.errorRecoveryManager.telemetryLogs` with interactive `ALL`/`INFO`/`WARN`/`ERROR`
 * severity toggles, `PAUSE`/`RESUME` scroll freeze with buffered-entry feedback, live tail
 * auto-scroll, contextual empty-state filter recovery, and `COPY`, `DOWNLOAD`, and `CLEAR` actions.
 */
@Composable
fun GridConsoleScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val telemetryLogs by host.errorRecoveryManager.telemetryLogs.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_GRID_CONSOLE] ?: "all"
    var activeLevels by remember { mutableStateOf(GridConsoleLogic.severitiesForSubView(activeSubView)) }
    var filterQuery by remember { mutableStateOf("") }
    var isPaused by remember { mutableStateOf(false) }
    var pausedSnapshot by remember { mutableStateOf<List<TelemetryEntry>>(emptyList()) }
    var actionNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activeSubView) {
        activeLevels = GridConsoleLogic.severitiesForSubView(activeSubView)
    }

    val displayedLogs = if (isPaused) pausedSnapshot else telemetryLogs
    val counts = remember(displayedLogs) { GridConsoleLogic.summarize(displayedLogs) }
    val filtered = remember(displayedLogs, activeLevels, filterQuery) {
        GridConsoleLogic.filterLogs(displayedLogs, activeLevels, filterQuery)
    }
    val bufferedWhilePaused = remember(isPaused, telemetryLogs, pausedSnapshot) {
        if (isPaused) {
            GridConsoleLogic.countBufferedSincePause(telemetryLogs, pausedSnapshot)
        } else {
            0
        }
    }
    val latestDisplayedId = filtered.firstOrNull()?.id

    LaunchedEffect(isPaused, latestDisplayedId) {
        if (!isPaused && latestDisplayedId != null) {
            listState.scrollToItem(0)
        }
    }

    val allSelected = activeLevels.size == GridConsoleSeverity.entries.size
    val infoSelected = GridConsoleSeverity.INFO in activeLevels
    val warnSelected = GridConsoleSeverity.WARN in activeLevels
    val errorSelected = GridConsoleSeverity.ERROR in activeLevels

    val inactiveChipBg = cs.surfaceContainerHigh
    val inactiveChipFg = ColorContrast.bestOnColor(
        container = inactiveChipBg,
        preferred = cs.onSurfaceVariant,
        alternate = cs.onSurface,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val allChipFg = ColorContrast.bestOnColor(
        container = cs.primary,
        preferred = cs.onPrimary,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val infoChipFg = ColorContrast.bestOnColor(
        container = lp.ok,
        preferred = cs.onPrimaryContainer,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val warnChipFg = ColorContrast.bestOnColor(
        container = lp.warn,
        preferred = cs.onPrimaryContainer,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val errorChipFg = ColorContrast.bestOnColor(
        container = cs.error,
        preferred = cs.onError,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
    val screenPadding = LocalLinkpointLook.current.densityTokens.screenPadding
    val embeddedInFloater = LocalEmbeddedInFloater.current
    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize().testTag("grid_console_screen"),
        maxWidth = 760.dp,
        contentPadding = when {
            embeddedInFloater -> PaddingValues(0.dp)
            hasShellOverlayBottom -> PaddingValues(start = screenPadding, top = screenPadding, end = screenPadding)
            else -> null
        },
    ) {
        ThemedToolPanel(
            title = stringResource(R.string.dest_grid_console_title),
            subtitle = pluralStringResource(R.plurals.dest_grid_console_subtitle, filtered.size, filtered.size),
            accentColor = cs.primary,
            embeddedInFloater = embeddedInFloater,
            modifier = Modifier.fillMaxSize(),
        ) {
            val copiedNoticeTemplate = pluralStringResource(R.plurals.dest_grid_console_copied_notice, filtered.size, filtered.size)
            val clearedNoticeText = stringResource(R.string.dest_grid_console_cleared_notice)
            val pauseButtonLabel = when {
                !isPaused -> stringResource(R.string.dest_grid_console_pause)

                bufferedWhilePaused > 0 -> pluralStringResource(
                    R.plurals.dest_grid_console_resume_buffered,
                    bufferedWhilePaused,
                    bufferedWhilePaused,
                )

                else -> stringResource(R.string.dest_grid_console_resume)
            }
            val monoFontFamily = LocalLinkpointLook.current.monoFontFamily

            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                    .testTag("grid_console_log_list"),
                contentPadding = if (hasShellOverlayBottom) {
                    PaddingValues(bottom = screenPadding).withShellOverlayBottom()
                } else {
                    PaddingValues()
                },
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                item(key = "grid_console_severity_chips") {
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 6.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        GridConsoleSeverityToggleChip(
                            label = stringResource(R.string.dest_grid_console_all_count, counts.entries),
                            selected = allSelected,
                            activeContainerColor = cs.primary,
                            activeContentColor = allChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_entries_counter",
                            onClick = {
                                activeLevels = GridConsoleLogic.ALL_SEVERITIES
                                host.subViews.select(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, "all")
                            },
                        )
                        GridConsoleSeverityToggleChip(
                            label = stringResource(R.string.dest_grid_console_info_count, counts.info),
                            selected = infoSelected,
                            activeContainerColor = lp.ok,
                            activeContentColor = infoChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_info_counter",
                            onClick = {
                                activeLevels = if (infoSelected) {
                                    activeLevels - GridConsoleSeverity.INFO
                                } else {
                                    activeLevels + GridConsoleSeverity.INFO
                                }
                            },
                        )
                        GridConsoleSeverityToggleChip(
                            label = stringResource(R.string.dest_grid_console_warn_count, counts.warnings),
                            selected = warnSelected,
                            activeContainerColor = lp.warn,
                            activeContentColor = warnChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_warn_counter",
                            onClick = {
                                activeLevels = if (warnSelected) {
                                    activeLevels - GridConsoleSeverity.WARN
                                } else {
                                    activeLevels + GridConsoleSeverity.WARN
                                }
                            },
                        )
                        GridConsoleSeverityToggleChip(
                            label = stringResource(R.string.dest_grid_console_errors_count, counts.errors),
                            selected = errorSelected,
                            activeContainerColor = cs.error,
                            activeContentColor = errorChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_errors_counter",
                            onClick = {
                                activeLevels = if (errorSelected) {
                                    activeLevels - GridConsoleSeverity.ERROR
                                } else {
                                    activeLevels + GridConsoleSeverity.ERROR
                                }
                            },
                        )
                    }
                }

                item(key = "grid_console_filter_input") {
                    ThemedTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                        label = { Text(stringResource(R.string.dest_grid_console_filter_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("grid_console_filter_input"),
                    )
                }

                item(key = "grid_console_actions") {
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        ThemedButton(
                            onClick = {
                                if (isPaused) {
                                    isPaused = false
                                    pausedSnapshot = emptyList()
                                } else {
                                    pausedSnapshot = telemetryLogs
                                    isPaused = true
                                }
                            },
                            checked = isPaused,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_pause_button"),
                            variant = if (isPaused) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(
                                imageVector = if (isPaused) LinkpointIcons.Media.Play else LinkpointIcons.Media.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(pauseButtonLabel)
                        }
                        ThemedButton(
                            enabled = filtered.isNotEmpty(),
                            onClick = {
                                val text = GridConsoleLogic.formatLogsForExport(filtered)
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipData.newPlainText(context.getString(R.string.shell_grid_console_logs_clipboard_label), text).toClipEntry(),
                                    )
                                    actionNotice = copiedNoticeTemplate
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_copy_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.dest_grid_console_copy))
                        }
                        ThemedButton(
                            enabled = filtered.isNotEmpty(),
                            onClick = {
                                val text = GridConsoleLogic.formatLogsForExport(filtered)
                                scope.launch {
                                    actionNotice = GridConsoleLogic.runDownloadExport(
                                        export = { GridConsoleLogic.exportLogsToDownloads(context, text) },
                                        formatSuccess = { exportedPath ->
                                            context.getString(R.string.dest_grid_console_downloaded_notice, exportedPath)
                                        },
                                        formatFailure = { reason ->
                                            context.getString(R.string.dest_grid_console_download_failed_notice, reason)
                                        },
                                        unknownError = context.getString(R.string.dest_grid_console_export_unknown_error),
                                        mapError = { err ->
                                            err.toUserFacingError(
                                                context = context,
                                                fallbackResId = R.string.dest_grid_console_export_unknown_error,
                                                logTag = "GridConsole",
                                            )
                                        },
                                    )
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_download_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.dest_grid_console_download))
                        }
                        val clearEnabled = telemetryLogs.isNotEmpty() || displayedLogs.isNotEmpty()
                        ThemedButton(
                            enabled = clearEnabled,
                            onClick = {
                                host.errorRecoveryManager.clearTelemetry()
                                isPaused = false
                                pausedSnapshot = emptyList()
                                actionNotice = clearedNoticeText
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_clear_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                            colors = themedContainerOutlinedButtonColors(contentColor = cs.error),
                            border = themedContainerOutlinedButtonBorder(
                                borderColor = cs.error,
                                enabled = clearEnabled,
                            ),
                        ) {
                            Icon(LinkpointIcons.Action.ClearList, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.dest_grid_console_clear))
                        }
                    }
                }

                actionNotice?.let { notice ->
                    item(key = "grid_console_action_notice") {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("grid_console_action_notice"),
                        )
                    }
                }

                if (filtered.isEmpty()) {
                    item(key = "grid_console_empty_card") {
                        val emptyState = GridConsoleLogic.resolveEmptyState(
                            totalLogs = displayedLogs.size,
                            activeLevels = activeLevels,
                            query = filterQuery,
                        )
                        val emptyMessage = when (emptyState) {
                            GridConsoleEmptyState.NO_LOGS -> {
                                val isErrorsSubView = activeSubView.equals("errors", ignoreCase = true)
                                stringResource(
                                    if (isErrorsSubView) {
                                        R.string.dest_grid_console_errors_empty
                                    } else {
                                        R.string.dest_grid_console_empty
                                    },
                                )
                            }

                            GridConsoleEmptyState.ALL_SEVERITIES_OFF -> stringResource(
                                R.string.dest_grid_console_empty_all_severities_off,
                            )

                            GridConsoleEmptyState.QUERY_NO_MATCH -> stringResource(
                                R.string.dest_grid_console_empty_query_no_match,
                                filterQuery.trim(),
                            )

                            GridConsoleEmptyState.FILTER_NO_MATCH -> stringResource(
                                R.string.dest_grid_console_empty_filter_no_match,
                            )
                        }
                        val isNoLogs = emptyState == GridConsoleEmptyState.NO_LOGS
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            title = stringResource(
                                if (isNoLogs) {
                                    R.string.dest_grid_console_empty_title
                                } else {
                                    R.string.dest_grid_console_no_match_title
                                },
                            ),
                            message = emptyMessage,
                            icon = if (isNoLogs) {
                                LinkpointIcons.System.DebugConsole
                            } else {
                                LinkpointIcons.Status.NoResults
                            },
                            actionLabel = if (!isNoLogs) {
                                stringResource(R.string.dest_grid_console_clear_filter)
                            } else {
                                null
                            },
                            onAction = if (!isNoLogs) {
                                {
                                    activeLevels = GridConsoleLogic.ALL_SEVERITIES
                                    filterQuery = ""
                                    host.subViews.select(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, "all")
                                }
                            } else {
                                null
                            },
                            scrollable = false,
                            primaryActionTestTag = "grid_console_clear_filter_button",
                            messageTestTag = "grid_console_empty",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    items(filtered, key = { it.id }) { log ->
                        val severity = GridConsoleLogic.classifySeverity(log)
                        val rowColor = when (severity) {
                            GridConsoleSeverity.ERROR -> cs.error
                            GridConsoleSeverity.WARN -> lp.warn
                            GridConsoleSeverity.INFO -> lp.ok
                        }
                        val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
                        val severityLabel = stringResource(GridConsoleLogic.severityLabelRes(severity))
                        val formattedTime = GridConsoleLogic.formatDisplayTimestamp(log.timestamp, locale = activeLocale)
                        val messageBody = "${log.message}${log.details?.let { " $it" } ?: ""}"
                        val monoLabelStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFontFamily)
                        val rowDensity = LocalLinkpointDensity.current
                        val stackMessageBelow = currentEffectiveFontScale() >= 1.5f

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("grid_console_log_row_${log.id}")
                                .background(cs.background),
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = rowDensity.listSpacing, vertical = 6.dp),
                            ) {
                                val useStackedLayout = shouldUseStackedDestinationCard(
                                    containerWidth = maxWidth,
                                    stackMessageBelow = stackMessageBelow,
                                )
                                if (useStackedLayout) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(rowDensity.microSpacing),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(rowDensity.itemSpacing),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (formattedTime.isNotEmpty()) {
                                                // Weight-capped so a long timestamp
                                                // ellipsizes instead of starving the
                                                // severity badge below its 52dp min.
                                                Text(
                                                    text = "[$formattedTime]",
                                                    style = monoLabelStyle,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    softWrap = false,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                            }
                                            Text(
                                                text = severityLabel,
                                                style = monoLabelStyle.copy(fontWeight = FontWeight.Bold),
                                                color = rowColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                softWrap = false,
                                                modifier = Modifier.widthIn(min = 52.dp),
                                            )
                                            Text(
                                                text = log.code,
                                                style = monoLabelStyle,
                                                color = cs.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        Text(
                                            text = messageBody,
                                            style = monoLabelStyle,
                                            color = cs.onSurface,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(rowDensity.itemSpacing),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        if (formattedTime.isNotEmpty()) {
                                            Text(
                                                text = "[$formattedTime]",
                                                style = monoLabelStyle,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                softWrap = false,
                                            )
                                        }
                                        Text(
                                            text = severityLabel,
                                            style = monoLabelStyle.copy(fontWeight = FontWeight.Bold),
                                            color = rowColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            softWrap = false,
                                            modifier = Modifier.widthIn(min = 52.dp),
                                        )
                                        Text(
                                            text = log.code,
                                            style = monoLabelStyle,
                                            color = cs.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            softWrap = false,
                                        )
                                        Text(
                                            text = messageBody,
                                            style = monoLabelStyle,
                                            color = cs.onSurface,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GridConsoleSeverityToggleChip(
    label: String,
    selected: Boolean,
    activeContainerColor: Color,
    activeContentColor: Color,
    inactiveContainerColor: Color,
    inactiveContentColor: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    ThemedButton(
        onClick = onClick,
        checked = selected,
        shape = look.badgeShape,
        variant = if (selected) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) activeContainerColor else inactiveContainerColor,
            contentColor = if (selected) activeContentColor else inactiveContentColor,
        ),
        border = LocalLinkpointLook.current.borderStroke(color = if (selected) activeContainerColor else cs.outlineVariant),
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
