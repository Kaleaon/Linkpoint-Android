package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.LindenLedgerRecord
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadLindenSpendGuardrails
import app.linkpoint.viewer.data.saveLindenSpendGuardrails
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.time.ZoneId
import java.util.UUID

/**
 * Coordinates per-account L$ ledger hydration, in-place `SENT` -> `CONFIRMED` / `FAILED`
 * persistence, spend guardrail preferences, CSV export, and history clearing for [ViewerHost].
 */
class LindenLedgerController(
    private val store: LindenLedgerStore,
    private val loadGuardrails: (String) -> LindenSpendGuardrailConfig,
    private val saveGuardrails: (String, LindenSpendGuardrailConfig) -> Unit,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onConfirmedOutgoingObjectPayment: (String, PaymentNotice) -> Unit = { _, _ -> },
    private val onReceivedIncomingPayment: (String, PaymentNotice) -> Unit = { _, _ -> },
) {
    constructor(
        store: LindenLedgerStore,
        prefs: Prefs,
        scope: CoroutineScope,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        onConfirmedOutgoingObjectPayment: (String, PaymentNotice) -> Unit = { _, _ -> },
        onReceivedIncomingPayment: (String, PaymentNotice) -> Unit = { _, _ -> },
    ) : this(
        store = store,
        loadGuardrails = prefs::loadLindenSpendGuardrails,
        saveGuardrails = prefs::saveLindenSpendGuardrails,
        scope = scope,
        ioDispatcher = ioDispatcher,
        onConfirmedOutgoingObjectPayment = onConfirmedOutgoingObjectPayment,
        onReceivedIncomingPayment = onReceivedIncomingPayment,
    )

    private val lock = Any()
    private var activeAccountKey: String = ""
    private var sessionRunId: String = UUID.randomUUID().toString()
    private val sessionNoticeToRecordKey = HashMap<Long, String>()
    private val lastPersistedByRecordKey = HashMap<String, LindenLedgerRecord>()
    private val notifiedConfirmedObjectPaymentKeys = HashSet<String>()
    private val notifiedIncomingPaymentKeys = HashSet<String>()
    private val hydratedRecords = LinkedHashMap<String, LindenLedgerRecord>()
    private val historicalDisplayIds = HashMap<String, Long>()
    private var nextHistoricalDisplayId = -1L
    private var currentSessionNotices: List<PaymentNotice> = emptyList()
    private var hydrationJob: Job? = null
    private var hydratedAccountKey: String? = null
    private var hydratingAccountKey: String? = null
    private var openPanelCount: Int = 0

    private val _ledgerEntries = MutableStateFlow<List<PaymentNotice>>(emptyList())
    val ledgerEntries: StateFlow<List<PaymentNotice>> = _ledgerEntries.asStateFlow()

    private val _currentSessionNoticeIds = MutableStateFlow<Set<Long>>(emptySet())
    val currentSessionNoticeIds: StateFlow<Set<Long>> = _currentSessionNoticeIds.asStateFlow()

    private val _spendGuardrails = MutableStateFlow(LindenSpendGuardrailConfig())
    val spendGuardrails: StateFlow<LindenSpendGuardrailConfig> = _spendGuardrails.asStateFlow()

    /**
     * Binds [accountKey] as the active ledger scope, loading its spend guardrail configuration
     * and clearing stale prior-account entries without reading persisted ledger files from disk.
     * Call [ensureHydrated] when opening the ledger UI or when session notices require history.
     */
    fun bindAccount(accountKey: String) {
        val normalizedKey = accountKey.trim()
        synchronized(lock) {
            val accountChanged = activeAccountKey != normalizedKey
            activeAccountKey = normalizedKey
            _spendGuardrails.value = loadGuardrails(normalizedKey)
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountKey = null
            if (accountChanged || normalizedKey.isEmpty()) {
                hydratedAccountKey = null
                resetInMemoryEntriesLocked()
            }
        }
    }

    /**
     * Idempotently hydrates persisted ledger history for the currently bound account off the
     * calling thread. Safe to call repeatedly from UI entry points or background collectors.
     */
    fun ensureHydrated() {
        synchronized(lock) {
            ensureHydratedLocked()
        }
    }

    /** Marks a ledger UI panel as open and triggers asynchronous hydration if needed. */
    fun onPanelOpened() {
        synchronized(lock) {
            openPanelCount += 1
            ensureHydratedLocked()
        }
    }

    /** Marks a ledger UI panel as closed so aggressive memory trims can dehydrate history. */
    fun onPanelClosed() {
        synchronized(lock) {
            if (openPanelCount > 0) {
                openPanelCount -= 1
            }
        }
    }

    /**
     * Releases redundant or idle in-memory ledger structures according to [tier] without deleting
     * any persisted ledger files or dropping live session notices or spend guardrail configs.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        synchronized(lock) {
            dropHistoricalPersistenceSnapshotsLocked()
            if (tier.isAggressive && openPanelCount == 0) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                val activeKeys = HashSet<String>(sessionNoticeToRecordKey.values)
                hydratedRecords.keys.retainAll(activeKeys)
                historicalDisplayIds.clear()
                nextHistoricalDisplayId = -1L
                rebuildMergedStateLocked()
            }
        }
    }

    private fun ensureHydratedLocked() {
        val targetKey = activeAccountKey
        if (targetKey.isEmpty()) return
        if (hydratedAccountKey == targetKey) return
        if (hydrationJob?.isActive == true && hydratingAccountKey == targetKey) return
        hydrationJob?.cancel()
        hydratingAccountKey = targetKey
        hydrationJob = scope.launch(ioDispatcher) {
            val loaded = store.loadAll(targetKey)
            synchronized(lock) {
                if (activeAccountKey != targetKey || hydratingAccountKey != targetKey) return@launch
                for (record in loaded) {
                    hydratedRecords.putIfAbsent(record.recordKey, record)
                    lastPersistedByRecordKey.putIfAbsent(record.recordKey, record)
                }
                hydratedAccountKey = targetKey
                hydratingAccountKey = null
                hydrationJob = null
                rebuildMergedStateLocked()
            }
        }
    }

    private fun dropHistoricalPersistenceSnapshotsLocked() {
        if (lastPersistedByRecordKey.isEmpty()) return
        val activeKeys = HashSet<String>(sessionNoticeToRecordKey.values)
        lastPersistedByRecordKey.keys.retainAll(activeKeys)
    }

    /**
     * Cancels any in-flight hydration and clears active account binding, in-memory ledger
     * entries, session notice tracking, and spend guardrails back to empty defaults.
     */
    fun reset() {
        synchronized(lock) {
            resetLocked()
        }
    }

    /** Reloads per-account spend guardrail preferences (e.g. after settings backup restore/reset). */
    fun reloadGuardrails(accountKey: String) {
        val normalizedKey = accountKey.trim()
        synchronized(lock) {
            if (activeAccountKey == normalizedKey || activeAccountKey.isEmpty()) {
                _spendGuardrails.value = loadGuardrails(normalizedKey)
            }
        }
    }

    /** Updates and persists spend guardrail preferences for [accountKey]. */
    fun updateSpendGuardrails(
        accountKey: String,
        config: LindenSpendGuardrailConfig,
    ) {
        val normalizedKey = accountKey.trim()
        val clamped = config.clamped()
        saveGuardrails(normalizedKey, clamped)
        synchronized(lock) {
            if (activeAccountKey == normalizedKey || activeAccountKey.isEmpty()) {
                _spendGuardrails.value = clamped
            }
        }
    }

    /**
     * Updates and persists a manual [SpendCategory] override (or `null` to revert to automatic
     * classification) for the ledger notice identified by [noticeId].
     */
    fun updateCategoryOverride(
        accountKey: String,
        noticeId: Long,
        category: SpendCategory?,
    ) {
        val normalizedKey = accountKey.trim()
        val targetRecordKey: String?
        synchronized(lock) {
            if (activeAccountKey.isNotEmpty() && activeAccountKey != normalizedKey) return
            val sessionKey = sessionNoticeToRecordKey[noticeId]
            val resolvedKey = sessionKey ?: historicalDisplayIds.entries
                .firstOrNull { it.value == noticeId }
                ?.key
            if (resolvedKey == null) return
            val existing = hydratedRecords[resolvedKey] ?: return
            val updated = existing.copy(categoryOverride = category)
            hydratedRecords[resolvedKey] = updated
            lastPersistedByRecordKey[resolvedKey] = updated
            if (sessionKey != null) {
                currentSessionNotices = currentSessionNotices.map { item ->
                    if (item.id == noticeId) item.copy(categoryOverride = category) else item
                }
            }
            targetRecordKey = resolvedKey
            rebuildMergedStateLocked()
        }
        if (targetRecordKey != null && normalizedKey.isNotEmpty()) {
            val _ = scope.launch(ioDispatcher) {
                val _ = store.updateCategoryOverride(normalizedKey, targetRecordKey, category)
            }
        }
    }

    /**
     * Links the ledger notice identified by [noticeId] to [eventSessionId] in memory and in
     * [LindenLedgerStore], returning the stable persisted `recordKey` when found.
     */
    fun tagEventSession(
        accountKey: String,
        noticeId: Long,
        eventSessionId: String?,
    ): String? {
        val normalizedKey = accountKey.trim()
        val cleanSessionId = eventSessionId?.trim()?.takeIf { it.isNotEmpty() }
        val targetRecordKey: String?
        synchronized(lock) {
            if (activeAccountKey.isNotEmpty() && activeAccountKey != normalizedKey) return null
            val sessionKey = sessionNoticeToRecordKey[noticeId]
            val resolvedKey = sessionKey ?: historicalDisplayIds.entries
                .firstOrNull { it.value == noticeId }
                ?.key
            if (resolvedKey == null) return null
            val existing = hydratedRecords[resolvedKey] ?: return null
            val updated = existing.copy(eventSessionId = cleanSessionId)
            hydratedRecords[resolvedKey] = updated
            lastPersistedByRecordKey[resolvedKey] = updated
            if (sessionKey != null) {
                currentSessionNotices = currentSessionNotices.map { item ->
                    if (item.id == noticeId) item.copy(eventSessionId = cleanSessionId) else item
                }
            }
            targetRecordKey = resolvedKey
            rebuildMergedStateLocked()
        }
        if (targetRecordKey != null && normalizedKey.isNotEmpty()) {
            val _ = scope.launch(ioDispatcher) {
                val _ = store.updateEventSessionId(normalizedKey, targetRecordKey, cleanSessionId)
            }
        }
        return targetRecordKey
    }

    /**
     * Reconciles the latest [sessionNotices] snapshot from `ViewerSession.paymentNotices`:
     * - When [sessionNotices] becomes empty (disconnect / session reset), retains hydrated history
     *   and rotates the session run ID so future sessions never collide with older notice IDs.
     * - When notices are added or updated (`SENT` -> `CONFIRMED` / `FAILED`), persists only
     *   changed records asynchronously in place without creating duplicates.
     */
    fun onSessionNoticesChanged(
        accountKey: String,
        sessionNotices: List<PaymentNotice>,
    ) {
        val normalizedKey = accountKey.trim()
        val toPersist: List<LindenLedgerRecord>
        val newlyConfirmedObjectPayments: List<PaymentNotice>
        val newlyReceivedIncomingPayments: List<PaymentNotice>
        synchronized(lock) {
            if (sessionNotices.isEmpty() && activeAccountKey.isEmpty()) {
                return
            }
            if (activeAccountKey != normalizedKey) {
                // Re-bind if caller transitioned accounts before bindAccount ran.
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                activeAccountKey = normalizedKey
                _spendGuardrails.value = loadGuardrails(normalizedKey)
                resetInMemoryEntriesLocked()
            }
            if (sessionNotices.isEmpty()) {
                if (currentSessionNotices.isNotEmpty()) {
                    sessionRunId = UUID.randomUUID().toString()
                    sessionNoticeToRecordKey.clear()
                    notifiedConfirmedObjectPaymentKeys.clear()
                    notifiedIncomingPaymentKeys.clear()
                    currentSessionNotices = emptyList()
                    _currentSessionNoticeIds.value = emptySet()
                    rebuildMergedStateLocked()
                }
                return
            }

            val normalizedSessionNotices = ArrayList<PaymentNotice>(sessionNotices.size)
            val changed = ArrayList<LindenLedgerRecord>()
            val confirmedObjects = ArrayList<PaymentNotice>()
            val receivedIncoming = ArrayList<PaymentNotice>()
            for (notice in sessionNotices) {
                val recordKey = sessionNoticeToRecordKey.getOrPut(notice.id) {
                    "${sessionRunId}_${notice.id}"
                }
                val preservedOverride = notice.categoryOverride ?: hydratedRecords[recordKey]?.categoryOverride
                val preservedEventSessionId = notice.eventSessionId ?: hydratedRecords[recordKey]?.eventSessionId
                val resolvedNotice = if (
                    notice.categoryOverride != preservedOverride ||
                    notice.eventSessionId != preservedEventSessionId
                ) {
                    notice.copy(
                        categoryOverride = preservedOverride,
                        eventSessionId = preservedEventSessionId,
                    )
                } else {
                    notice
                }
                val _ = normalizedSessionNotices.add(resolvedNotice)
                val record = LindenLedgerRecord.fromPaymentNotice(recordKey, resolvedNotice)
                hydratedRecords[recordKey] = record
                if (lastPersistedByRecordKey[recordKey] != record) {
                    lastPersistedByRecordKey[recordKey] = record
                    val _ = changed.add(record)
                }
                if (resolvedNotice.direction == PaymentDirection.OUTGOING &&
                    resolvedNotice.status == PaymentStatus.CONFIRMED &&
                    !resolvedNotice.isResident &&
                    notifiedConfirmedObjectPaymentKeys.add(recordKey)
                ) {
                    val _ = confirmedObjects.add(resolvedNotice)
                }
                if (resolvedNotice.direction == PaymentDirection.INCOMING &&
                    resolvedNotice.status == PaymentStatus.RECEIVED &&
                    notifiedIncomingPaymentKeys.add(recordKey)
                ) {
                    val _ = receivedIncoming.add(resolvedNotice)
                }
            }
            currentSessionNotices = normalizedSessionNotices
            _currentSessionNoticeIds.value = normalizedSessionNotices.mapTo(HashSet(normalizedSessionNotices.size)) { it.id }
            toPersist = changed
            newlyConfirmedObjectPayments = confirmedObjects
            newlyReceivedIncomingPayments = receivedIncoming
            rebuildMergedStateLocked()
            ensureHydratedLocked()
        }

        if (toPersist.isNotEmpty()) {
            val _ = scope.launch(ioDispatcher) {
                val _ = store.upsertAll(normalizedKey, toPersist)
            }
        }
        for (payment in newlyConfirmedObjectPayments) {
            onConfirmedOutgoingObjectPayment(normalizedKey, payment)
        }
        for (payment in newlyReceivedIncomingPayments) {
            onReceivedIncomingPayment(normalizedKey, payment)
        }
    }

    /** Deletes persisted ledger history for [accountKey] and clears in-memory history for that account. */
    suspend fun clearHistory(accountKey: String) {
        val normalizedKey = accountKey.trim()
        withContext(ioDispatcher) {
            store.clear(normalizedKey)
        }
        synchronized(lock) {
            if (activeAccountKey == normalizedKey) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = normalizedKey
                resetInMemoryEntriesLocked()
            }
        }
    }

    /** Evicts matching in-memory ledger state synchronously without performing disk I/O. */
    internal fun evictAccountInMemory(accountKey: String) {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return
        synchronized(lock) {
            if (activeAccountKey == normalizedKey) {
                resetLocked()
            }
        }
    }

    /**
     * Evicts matching in-memory ledger state synchronously and deletes persisted ledger files for
     * a removed account asynchronously off the calling thread.
     */
    fun clearAccount(accountKey: String) {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return
        evictAccountInMemory(normalizedKey)
        val _ = scope.launch(ioDispatcher) {
            store.clear(normalizedKey)
        }
    }

    /**
     * Evicts matching in-memory ledger state synchronously and awaits deletion of persisted ledger
     * files for a removed account on [ioDispatcher].
     */
    suspend fun clearAccountAndAwait(accountKey: String) {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return
        evictAccountInMemory(normalizedKey)
        withContext(ioDispatcher) {
            store.clear(normalizedKey)
        }
    }

    /**
     * Evicts matching in-memory ledger state for a deleted custom grid and purges all persisted
     * ledger directories belonging to that grid.
     */
    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isNotBlank()) {
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            synchronized(lock) {
                if (accountMatchesGrid(activeAccountKey, safeGrid)) {
                    resetLocked()
                }
            }
        }
        store.clearGrid(gridCacheKey)
    }

    /**
     * Evicts matching in-memory ledger state for a deleted custom grid and awaits purging of all
     * persisted ledger directories belonging to that grid on [ioDispatcher].
     */
    suspend fun clearGridAndAwait(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            if (accountMatchesGrid(activeAccountKey, safeGrid)) {
                resetLocked()
            }
        }
        withContext(ioDispatcher) {
            store.clearGrid(gridCacheKey)
        }
    }

    private fun resetLocked() {
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountKey = null
        hydratedAccountKey = null
        activeAccountKey = ""
        resetInMemoryEntriesLocked()
        _spendGuardrails.value = LindenSpendGuardrailConfig()
    }

    private fun resetInMemoryEntriesLocked() {
        sessionRunId = UUID.randomUUID().toString()
        sessionNoticeToRecordKey.clear()
        lastPersistedByRecordKey.clear()
        notifiedConfirmedObjectPaymentKeys.clear()
        notifiedIncomingPaymentKeys.clear()
        hydratedRecords.clear()
        historicalDisplayIds.clear()
        nextHistoricalDisplayId = -1L
        currentSessionNotices = emptyList()
        _currentSessionNoticeIds.value = emptySet()
        _ledgerEntries.value = emptyList()
    }

    private fun accountMatchesGrid(
        accountKey: String,
        safeGrid: String,
    ): Boolean {
        if (accountKey.isEmpty() || safeGrid.isEmpty()) return false
        val canonical = ChatLogStore.parseCanonicalAccountScope(accountKey)
        if (canonical != null) {
            return canonical.first == safeGrid
        }
        val sanitized = LindenLedgerStore.sanitizeKey(accountKey)
        return sanitized == safeGrid || sanitized.startsWith("${safeGrid}_")
    }

    /** Exports [notices] to [output] as UTF-8 CSV off the UI thread. */
    suspend fun exportCsv(
        notices: List<PaymentNotice>,
        output: OutputStream,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int = withContext(ioDispatcher) {
        LindenLedgerStore.exportCsv(notices, output, zoneId)
    }

    private fun rebuildMergedStateLocked() {
        val activeKeys = HashSet<String>(sessionNoticeToRecordKey.values)
        val merged = ArrayList<PaymentNotice>(hydratedRecords.size)
        for (notice in currentSessionNotices) {
            merged.add(notice)
        }
        for ((recordKey, record) in hydratedRecords) {
            if (recordKey in activeKeys) continue
            val syntheticId = historicalDisplayIds.getOrPut(recordKey) {
                val assigned = nextHistoricalDisplayId
                nextHistoricalDisplayId -= 1L
                assigned
            }
            merged.add(record.toPaymentNotice(displayId = syntheticId))
        }
        merged.sortWith(
            compareByDescending<PaymentNotice> { it.timestampMs }.thenByDescending { it.id },
        )
        _ledgerEntries.value = merged
    }
}
