package app.linkpoint.viewer

import android.content.Context
import androidx.core.content.edit
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadLindenSpendGuardrails
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Compact, immutable per-account L$ economy snapshot published into [EconomyWidgetStore]
 * whenever [LindenLedgerStore], [LindenSpendGuardrailConfig], or `ViewerSession.balance` changes
 * so the L$ Economy Glance widget updates strictly via push without polling or background alarms.
 */
data class EconomyWidgetSnapshot(
    val accountKey: String,
    val accountLabel: String = "",
    val balanceLinden: Int? = null,
    val monthlySpentLinden: Int = 0,
    val monthlyCapLinden: Int = 0,
    val recentSpendLinden: Int = 0,
    val recentTransactionCount: Int = 0,
    val updatedAtMs: Long = 0L,
) {
    fun normalized(): EconomyWidgetSnapshot = copy(
        accountKey = accountKey.trim(),
        accountLabel = accountLabel.trim(),
        monthlySpentLinden = monthlySpentLinden.coerceAtLeast(0),
        monthlyCapLinden = monthlyCapLinden.coerceIn(0, LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT),
        recentSpendLinden = recentSpendLinden.coerceAtLeast(0),
        recentTransactionCount = recentTransactionCount.coerceAtLeast(0),
        updatedAtMs = updatedAtMs.coerceAtLeast(0L),
    )

    /** True when two snapshots carry identical user-visible economy metrics (ignoring [updatedAtMs]). */
    fun hasSameMetricsAs(other: EconomyWidgetSnapshot?): Boolean {
        if (other == null) return false
        val a = normalized()
        val b = other.normalized()
        return a.accountKey == b.accountKey &&
            a.accountLabel == b.accountLabel &&
            a.balanceLinden == b.balanceLinden &&
            a.monthlySpentLinden == b.monthlySpentLinden &&
            a.monthlyCapLinden == b.monthlyCapLinden &&
            a.recentSpendLinden == b.recentSpendLinden &&
            a.recentTransactionCount == b.recentTransactionCount
    }
}

/**
 * Pure, JVM-testable projection from persisted ledger entries, spend guardrails, and live L$
 * balance into an [EconomyWidgetSnapshot].
 */
fun buildEconomyWidgetSnapshot(
    accountKey: String,
    accountLabel: String,
    balanceLinden: Int?,
    notices: List<PaymentNotice>,
    guardrails: LindenSpendGuardrailConfig,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): EconomyWidgetSnapshot {
    val safeGuardrails = guardrails.clamped()
    val monthlySpent = LindenSpendGuardrailEvaluator.computeMonthlyOutflow(
        notices = notices,
        resetDayOfMonth = safeGuardrails.budgetResetDayOfMonth,
        nowMs = nowMs,
        zoneId = zoneId,
    )
    val todaySpent = LindenSpendGuardrailEvaluator.computeTodayOutflow(
        notices = notices,
        nowMs = nowMs,
        zoneId = zoneId,
    )
    val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val cycle = LindenSpendGuardrailEvaluator.currentMonthlyCycle(
        today = today,
        resetDayOfMonth = safeGuardrails.budgetResetDayOfMonth,
    )
    var monthlyTxCount = 0
    for (notice in notices) {
        if (notice.direction != PaymentDirection.OUTGOING) continue
        if (notice.status == PaymentStatus.FAILED) continue
        val noticeDate = Instant.ofEpochMilli(notice.timestampMs).atZone(zoneId).toLocalDate()
        if (!noticeDate.isBefore(cycle.startDateInclusive) && noticeDate.isBefore(cycle.nextResetDateExclusive)) {
            monthlyTxCount += 1
        }
    }
    val resolvedBalance = balanceLinden ?: notices
        .asSequence()
        .filter { it.status != PaymentStatus.FAILED && it.balanceAfter != null }
        .maxByOrNull { it.timestampMs }
        ?.balanceAfter

    return EconomyWidgetSnapshot(
        accountKey = accountKey,
        accountLabel = accountLabel,
        balanceLinden = resolvedBalance,
        monthlySpentLinden = monthlySpent,
        monthlyCapLinden = safeGuardrails.monthlyCapLinden,
        recentSpendLinden = todaySpent,
        recentTransactionCount = monthlyTxCount,
        updatedAtMs = nowMs,
    ).normalized()
}

/**
 * Lightweight shared store backing the push-driven Jetpack Glance L$ Economy widget.
 *
 * Persists account-scoped [EconomyWidgetSnapshot] entries in dedicated
 * [android.content.SharedPreferences] while maintaining an in-memory [StateFlow]. All widget
 * refreshes are strictly push-driven from [publish] / [clearAccount] without background polling.
 */
object EconomyWidgetStore {
    private const val PREFS_NAME = "linkpoint_economy_widget"
    private const val KEY_SNAPSHOTS_JSON = "economy_snapshots_v1"

    private const val FIELD_ACCOUNT_KEY = "account_key"
    private const val FIELD_ACCOUNT_LABEL = "account_label"
    private const val FIELD_BALANCE_LINDEN = "balance_linden"
    private const val FIELD_MONTHLY_SPENT_LINDEN = "monthly_spent_linden"
    private const val FIELD_MONTHLY_CAP_LINDEN = "monthly_cap_linden"
    private const val FIELD_RECENT_SPEND_LINDEN = "recent_spend_linden"
    private const val FIELD_RECENT_TX_COUNT = "recent_tx_count"
    private const val FIELD_UPDATED_AT_MS = "updated_at_ms"

    private fun decodeSnapshot(obj: JsonObject): EconomyWidgetSnapshot = EconomyWidgetSnapshot(
        accountKey = obj[FIELD_ACCOUNT_KEY]?.jsonPrimitive?.contentOrNull.orEmpty(),
        accountLabel = obj[FIELD_ACCOUNT_LABEL]?.jsonPrimitive?.contentOrNull.orEmpty(),
        balanceLinden = obj[FIELD_BALANCE_LINDEN]?.jsonPrimitive?.intOrNull,
        monthlySpentLinden = obj[FIELD_MONTHLY_SPENT_LINDEN]?.jsonPrimitive?.intOrNull ?: 0,
        monthlyCapLinden = obj[FIELD_MONTHLY_CAP_LINDEN]?.jsonPrimitive?.intOrNull ?: 0,
        recentSpendLinden = obj[FIELD_RECENT_SPEND_LINDEN]?.jsonPrimitive?.intOrNull ?: 0,
        recentTransactionCount = obj[FIELD_RECENT_TX_COUNT]?.jsonPrimitive?.intOrNull ?: 0,
        updatedAtMs = obj[FIELD_UPDATED_AT_MS]?.jsonPrimitive?.longOrNull ?: 0L,
    ).normalized()

    private fun encodeSnapshot(snapshot: EconomyWidgetSnapshot): JsonObject = buildJsonObject {
        put(FIELD_ACCOUNT_KEY, snapshot.accountKey)
        put(FIELD_ACCOUNT_LABEL, snapshot.accountLabel)
        snapshot.balanceLinden?.let { put(FIELD_BALANCE_LINDEN, it) }
        put(FIELD_MONTHLY_SPENT_LINDEN, snapshot.monthlySpentLinden)
        put(FIELD_MONTHLY_CAP_LINDEN, snapshot.monthlyCapLinden)
        put(FIELD_RECENT_SPEND_LINDEN, snapshot.recentSpendLinden)
        put(FIELD_RECENT_TX_COUNT, snapshot.recentTransactionCount)
        put(FIELD_UPDATED_AT_MS, snapshot.updatedAtMs)
    }

    private val lock = Any()
    private val _snapshots = MutableStateFlow<Map<String, EconomyWidgetSnapshot>>(emptyMap())

    @Volatile
    private var hydratedFromDisk = false

    var clockMs: () -> Long = { System.currentTimeMillis() }

    var widgetRefreshDispatcher: (Context, EconomyWidgetSnapshot?) -> Unit = { context, _ ->
        ViewerHostBridge.pushEconomyWidgetUpdate(context)
    }

    val snapshots: StateFlow<Map<String, EconomyWidgetSnapshot>> = _snapshots.asStateFlow()

    fun readAll(context: Context): Map<String, EconomyWidgetSnapshot> {
        if (hydratedFromDisk) return _snapshots.value
        val loaded = loadFromPreferences(context)
        synchronized(lock) {
            if (!hydratedFromDisk) {
                _snapshots.value = loaded
                hydratedFromDisk = true
            }
            return _snapshots.value
        }
    }

    fun read(context: Context, accountKey: String): EconomyWidgetSnapshot? {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return null
        return readAll(context)[normalizedKey]
    }

    /**
     * Reads the persisted [EconomyWidgetSnapshot] for [accountKey], or computes one on demand from
     * on-disk [LindenLedgerStore] and [Prefs.loadLindenSpendGuardrails] if the account has not yet
     * pushed a live snapshot in this session. Performs zero network I/O.
     */
    fun readOrComputeFromDisk(
        context: Context,
        accountKey: String,
        accountLabel: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): EconomyWidgetSnapshot? {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return null
        read(context, normalizedKey)?.let { cached ->
            return if (cached.accountLabel.isEmpty() && accountLabel.isNotBlank()) {
                cached.copy(accountLabel = accountLabel.trim())
            } else {
                cached
            }
        }
        val appContext = context.applicationContext ?: context
        val guardrails = runCatching {
            Prefs(appContext).loadLindenSpendGuardrails(normalizedKey)
        }.getOrElse { LindenSpendGuardrailConfig() }
        val notices = runCatching {
            val store = LindenLedgerStore(File(appContext.filesDir, "linden_ledger"))
            store.loadAll(normalizedKey).mapIndexed { index, record ->
                record.toPaymentNotice(displayId = -(index + 1L))
            }
        }.getOrElse { emptyList() }
        return buildEconomyWidgetSnapshot(
            accountKey = normalizedKey,
            accountLabel = accountLabel,
            balanceLinden = null,
            notices = notices,
            guardrails = guardrails,
            nowMs = clockMs(),
            zoneId = zoneId,
        )
    }

    /**
     * Publishes [candidate] for its `accountKey` if its user-visible economy metrics changed
     * (or if [forceImmediate] is `true`), persisting to [SharedPreferences] and pushing a widget
     * update. Returns `true` when persisted and dispatched.
     */
    fun publish(
        context: Context,
        candidate: EconomyWidgetSnapshot,
        forceImmediate: Boolean = false,
    ): Boolean {
        val normalized = candidate.normalized()
        if (normalized.accountKey.isEmpty()) return false
        val updatedMap: Map<String, EconomyWidgetSnapshot> = synchronized(lock) {
            if (!hydratedFromDisk) {
                _snapshots.value = loadFromPreferences(context)
                hydratedFromDisk = true
            }
            val current = _snapshots.value
            val previous = current[normalized.accountKey]
            val merged = if (normalized.balanceLinden == null && previous?.balanceLinden != null) {
                normalized.copy(balanceLinden = previous.balanceLinden)
            } else {
                normalized
            }
            if (!forceImmediate && merged.hasSameMetricsAs(previous)) {
                return false
            }
            val next = LinkedHashMap(current)
            next[merged.accountKey] = merged
            _snapshots.value = next
            next
        }
        saveToPreferences(context, updatedMap)
        val emitted = updatedMap[normalized.accountKey]
        val _ = runCatching { widgetRefreshDispatcher(context, emitted) }
        return true
    }

    /** Removes persisted economy widget state for [accountKey] and refreshes widgets if changed. */
    fun clearAccount(context: Context, accountKey: String): Boolean {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return false
        val updatedMap: Map<String, EconomyWidgetSnapshot> = synchronized(lock) {
            if (!hydratedFromDisk) {
                _snapshots.value = loadFromPreferences(context)
                hydratedFromDisk = true
            }
            val current = _snapshots.value
            if (!current.containsKey(normalizedKey)) return false
            val next = LinkedHashMap(current)
            val _ = next.remove(normalizedKey)
            _snapshots.value = next
            next
        }
        saveToPreferences(context, updatedMap)
        val _ = runCatching { widgetRefreshDispatcher(context, null) }
        return true
    }

    fun resetForTesting() {
        synchronized(lock) {
            _snapshots.value = emptyMap()
            hydratedFromDisk = false
        }
        clockMs = { System.currentTimeMillis() }
        widgetRefreshDispatcher = { context, _ -> ViewerHostBridge.pushEconomyWidgetUpdate(context) }
    }

    private fun loadFromPreferences(context: Context): Map<String, EconomyWidgetSnapshot> {
        val prefs = resolvePrefs(context) ?: return emptyMap()
        val raw = prefs.getString(KEY_SNAPSHOTS_JSON, null)
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val array = Json.parseToJsonElement(raw).jsonArray
            val out = LinkedHashMap<String, EconomyWidgetSnapshot>(array.size)
            for (element in array) {
                val snap = decodeSnapshot(element.jsonObject)
                if (snap.accountKey.isNotEmpty()) {
                    out[snap.accountKey] = snap
                }
            }
            out
        }.getOrElse { emptyMap() }
    }

    private fun saveToPreferences(context: Context, map: Map<String, EconomyWidgetSnapshot>) {
        val prefs = resolvePrefs(context) ?: return
        val encoded = runCatching {
            buildJsonArray {
                for (snapshot in map.values) {
                    add(encodeSnapshot(snapshot))
                }
            }.toString()
        }.getOrNull() ?: return
        val _ = runCatching {
            prefs.edit {
                putString(KEY_SNAPSHOTS_JSON, encoded)
            }
        }
    }

    private fun resolvePrefs(context: Context) = runCatching {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }.getOrNull() ?: runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }.getOrNull()
}
