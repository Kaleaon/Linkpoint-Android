package app.linkpoint.viewer.land

import android.content.Context
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.RentalNoticeSignalBus
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeKind
import app.linkpoint.core.model.RentalNoticeParser
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.RentLeaseStore
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.UUID

/** Outcome of processing an incoming rental payment or object IM/alert. */
sealed interface RentalSignalOutcome {
    data object Ignored : RentalSignalOutcome
    data class PromptedForConfirmation(val signal: DetectedRentalSignal) : RentalSignalOutcome
    data class RenewedTrackedLease(val lease: RentLeaseRecord) : RentalSignalOutcome
}

/** Outcome of reconciling an incoming L$ payment against landlord-tracked tenant leases. */
sealed interface TenantPaymentReconciliationOutcome {
    data object Ignored : TenantPaymentReconciliationOutcome
    data class Underpaid(
        val lease: TenantLeaseRecord,
        val amountReceived: Int,
        val expectedRent: Int,
    ) : TenantPaymentReconciliationOutcome
    data class AdvancedTenantLease(
        val lease: TenantLeaseRecord,
        val cyclesAdded: Int,
    ) : TenantPaymentReconciliationOutcome
}

/**
 * Coordinates per-account rent lease persistence, landlord tenant lease reconciliation,
 * confirmation-gated lease detection, automatic renewal rollover on confirmed payments or
 * object IMs, multi-stage offline alarm scheduling (48h / 24h / 2h), and live parcel prim /
 * group tier HUD quota alerts.
 */
class LandWatchdogController(
    private val context: Context,
    private val store: RentLeaseStore,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scheduleLeaseAlarms: (Context, CalendarEventDraft, List<Int>, String, Long, Long) -> Unit =
        { ctx, draft, leads, seriesId, recurrenceMs, nowMs ->
            val _ = EventReminderScheduler.scheduleMultiStageReminders(
                context = ctx,
                draft = draft,
                leadTimesMinutes = leads,
                seriesId = seriesId,
                recurrenceIntervalMs = recurrenceMs,
                nowMs = nowMs,
            )
        },
    private val cancelLeaseAlarms: (Context, String, Long) -> Unit = { ctx, seriesId, nowMs ->
        val _ = EventReminderScheduler.cancelReminderSeries(ctx, seriesId, nowMs)
    },
    private val updateLeaseAlarmsLocale: (Context, String, CalendarEventDraft, Long) -> Unit =
        { ctx, seriesId, draft, nowMs ->
            val _ = EventReminderScheduler.updateReminderSeriesLocale(
                context = ctx,
                seriesId = seriesId,
                draft = draft,
                nowMs = nowMs,
            )
        },
    private val tenantStore: TenantLeaseStore? = null,
) {
    private val lock = Any()
    private val quotaObserver = LandQuotaObserver()
    private var activeAccountKey: String = ""
    private var activeGridScope: String = ""
    private var hydrationJob: Job? = null
    private var hydratedAccountKey: String? = null
    private var hydratingAccountKey: String? = null
    private var localeReconciliationJob: Job? = null
    private var openPanelCount: Int = 0

    private val _leases = MutableStateFlow<List<RentLeaseRecord>>(emptyList())
    val leases: StateFlow<List<RentLeaseRecord>> = _leases.asStateFlow()

    private val _tenantLeases = MutableStateFlow<List<TenantLeaseRecord>>(emptyList())
    val tenantLeases: StateFlow<List<TenantLeaseRecord>> = _tenantLeases.asStateFlow()

    private val evictedTenantLeasesByAccount = HashMap<String, List<TenantLeaseRecord>>()

    private val _pendingLeasePrompt = MutableStateFlow<DetectedRentalSignal?>(null)
    val pendingLeasePrompt: StateFlow<DetectedRentalSignal?> = _pendingLeasePrompt.asStateFlow()

    private val _activeQuotaAlert = MutableStateFlow<LandQuotaAlert?>(null)
    val activeQuotaAlert: StateFlow<LandQuotaAlert?> = _activeQuotaAlert.asStateFlow()

    /**
     * Binds [accountKey] and [gridScope] without reading persisted rent leases from disk or
     * updating alarm locales on the startup path. Call [ensureHydrated] when opening the Land
     * Watchdog panel or let incoming rental signals hydrate on demand.
     */
    fun bindAccount(
        accountKey: String,
        gridScope: String = "",
    ) {
        val normalizedKey = accountKey.trim()
        val normalizedGrid = EventCalendarIntents.normalizeGridScope(gridScope)
        synchronized(lock) {
            val changed = activeAccountKey != normalizedKey
            activeAccountKey = normalizedKey
            if (normalizedGrid.isNotEmpty()) {
                activeGridScope = normalizedGrid
            }
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountKey = null
            localeReconciliationJob?.cancel()
            localeReconciliationJob = null
            if (changed || normalizedKey.isEmpty()) {
                hydratedAccountKey = null
                _leases.value = emptyList()
                _tenantLeases.value = emptyList()
                _pendingLeasePrompt.value = null
            }
        }
    }

    /**
     * Idempotently hydrates persisted rent leases for the bound account off the calling thread
     * and reconciles alarm locales for any loaded leases.
     */
    fun ensureHydrated() {
        synchronized(lock) {
            ensureHydratedLocked()
        }
    }

    /** Marks the Land Watchdog panel as open and triggers asynchronous hydration if needed. */
    fun onPanelOpened() {
        synchronized(lock) {
            openPanelCount += 1
            ensureHydratedLocked()
        }
    }

    /** Marks the Land Watchdog panel as closed so aggressive trims may dehydrate idle leases. */
    fun onPanelClosed() {
        synchronized(lock) {
            if (openPanelCount > 0) {
                openPanelCount -= 1
            }
        }
    }

    /**
     * Schedules asynchronous alarm locale reconciliation off the calling thread (e.g., after
     * login or on locale changes) without blocking startup.
     */
    fun scheduleLocaleReconciliation(refreshContext: Context = context) {
        synchronized(lock) {
            // Deferred post-login/locale path: hydrate the bound account's leases
            // (bindAccount itself stays lazy) so in-memory state is available and
            // wins over persisted copies during the locale refresh.
            ensureHydratedLocked()
            localeReconciliationJob?.cancel()
            localeReconciliationJob = scope.launch(ioDispatcher) {
                refreshLocale(refreshContext)
            }
        }
    }

    /**
     * Trims idle lease memory according to [tier] without deleting persisted files or dismissing
     * active prompts/quota alerts.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (!tier.isAggressive) return
        synchronized(lock) {
            if (openPanelCount > 0 || _pendingLeasePrompt.value != null) {
                return
            }
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountKey = null
            hydratedAccountKey = null
            _leases.value = emptyList()
            _tenantLeases.value = emptyList()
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
            val loadedTenants = tenantStore?.loadAll(targetKey).orEmpty()
            val shouldReconcile = synchronized(lock) {
                if (activeAccountKey != targetKey || hydratingAccountKey != targetKey) {
                    false
                } else {
                    mergeHydratedLeasesLocked(loaded)
                    mergeHydratedTenantLeasesLocked(loadedTenants)
                    hydratedAccountKey = targetKey
                    hydratingAccountKey = null
                    hydrationJob = null
                    loaded.isNotEmpty() || loadedTenants.isNotEmpty()
                }
            }
            if (shouldReconcile) {
                val nowMs = clock()
                for (lease in loaded) {
                    val draft = EventCalendarIntents.fromRentLease(lease, context = context)
                    val seriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
                    updateLeaseAlarmsLocale(
                        context,
                        seriesId,
                        draft,
                        nowMs,
                    )
                }
                for (tenantLease in loadedTenants) {
                    updateTenantLeaseAlarmsLocale(tenantLease, context, nowMs)
                }
            }
        }
    }

    private fun hydrateSyncIfNeededLocked(targetKey: String) {
        if (targetKey.isEmpty() || hydratedAccountKey == targetKey) return
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountKey = null
        val loaded = store.loadAll(targetKey)
        val loadedTenants = tenantStore?.loadAll(targetKey).orEmpty()
        mergeHydratedLeasesLocked(loaded)
        mergeHydratedTenantLeasesLocked(loadedTenants)
        hydratedAccountKey = targetKey
    }

    private fun mergeHydratedTenantLeasesLocked(loaded: List<TenantLeaseRecord>) {
        if (loaded.isEmpty()) return
        val existing = _tenantLeases.value
        if (existing.isEmpty()) {
            _tenantLeases.value = loaded
            return
        }
        val byId = LinkedHashMap<String, TenantLeaseRecord>(loaded.size + existing.size)
        for (lease in loaded) {
            byId[lease.id] = lease
        }
        for (lease in existing) {
            byId[lease.id] = lease
        }
        _tenantLeases.value = byId.values.sortedWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
    }

    private fun mergeHydratedLeasesLocked(loaded: List<RentLeaseRecord>) {
        if (loaded.isEmpty()) return
        val existing = _leases.value
        if (existing.isEmpty()) {
            _leases.value = loaded
            return
        }
        val byId = LinkedHashMap<String, RentLeaseRecord>(loaded.size + existing.size)
        for (lease in loaded) {
            byId[lease.id] = lease
        }
        for (lease in existing) {
            byId[lease.id] = lease
        }
        _leases.value = byId.values.sortedWith(compareBy<RentLeaseRecord> { it.expiryTimeUtcMs }.thenBy { it.id })
    }

    /** Attaches rental signal and live parcel/group quota observers to [session]. */
    fun attachToSession(session: ViewerSession) {
        RentalNoticeSignalBus.register(session) { signal ->
            val _ = onObjectRentalSignal(signal)
        }
        scope.launch {
            combine(
                session.parcel,
                session.region,
                session.groups,
                session.groupParcels,
                session.groupMembers,
            ) { parcel, region, groups, groupParcels, groupMembers ->
                val _ = evaluateSessionQuotas(
                    parcel = parcel,
                    regionName = region?.name.orEmpty(),
                    groups = groups,
                    groupParcels = groupParcels,
                    groupMembers = groupMembers,
                )
            }.collect { }
        }
    }

    /** Clears in-memory session state on disconnect / account switch while preserving disk records. */
    fun reset() {
        synchronized(lock) {
            resetLocked()
        }
    }

    private fun resetLocked() {
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountKey = null
        hydratedAccountKey = null
        localeReconciliationJob?.cancel()
        localeReconciliationJob = null
        activeAccountKey = ""
        activeGridScope = ""
        _leases.value = emptyList()
        _tenantLeases.value = emptyList()
        _pendingLeasePrompt.value = null
        _activeQuotaAlert.value = null
        quotaObserver.reset()
    }

    /**
     * Evicts matching in-memory lease state synchronously without touching disk or alarms,
     * returning any evicted active leases so callers can cancel their alarms on [ioDispatcher].
     */
    internal fun evictAccountInMemory(accountKey: String): List<RentLeaseRecord> {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return emptyList()
        return synchronized(lock) {
            if (activeAccountKey == normalizedKey) {
                val current = _leases.value
                val currentTenants = _tenantLeases.value
                if (currentTenants.isNotEmpty()) {
                    evictedTenantLeasesByAccount[normalizedKey] = currentTenants
                }
                resetLocked()
                current
            } else {
                emptyList()
            }
        }
    }

    /** Purges persisted leases and cancels their scheduled alarms for a deleted account. */
    fun clearAccount(accountKey: String) {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return
        val wasActive = synchronized(lock) {
            if (activeAccountKey == normalizedKey) {
                val current = _leases.value
                val currentTenants = _tenantLeases.value
                val nowMs = clock()
                for (lease in current) {
                    cancelLeaseAlarms(
                        context,
                        EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope),
                        nowMs,
                    )
                }
                for (tenantLease in currentTenants) {
                    cancelTenantLeaseAlarms(tenantLease, nowMs)
                }
                evictedTenantLeasesByAccount.remove(normalizedKey)
                resetLocked()
                true
            } else {
                false
            }
        }
        val _ = scope.launch(ioDispatcher) {
            if (!wasActive) {
                val nowMs = clock()
                for (lease in store.loadAll(normalizedKey)) {
                    cancelLeaseAlarms(
                        context,
                        EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope),
                        nowMs,
                    )
                }
                for (tenantLease in tenantStore?.loadAll(normalizedKey).orEmpty()) {
                    cancelTenantLeaseAlarms(tenantLease, nowMs)
                }
            }
            store.clear(normalizedKey)
            tenantStore?.clear(normalizedKey)
        }
    }

    /**
     * Evicts matching in-memory lease state synchronously under [lock], then awaits alarm
     * cancellation and persisted lease deletion on [ioDispatcher].
     */
    suspend fun clearAccountAndAwait(accountKey: String) {
        clearAccountAndAwait(accountKey, preEvictedLeases = emptyList())
    }

    internal suspend fun clearAccountAndAwait(
        accountKey: String,
        preEvictedLeases: List<RentLeaseRecord>,
    ) {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) return
        val evictedActiveLeases = evictAccountInMemory(normalizedKey)
        val evictedActiveTenants = synchronized(lock) {
            evictedTenantLeasesByAccount.remove(normalizedKey).orEmpty()
        }
        withContext(ioDispatcher) {
            val nowMs = clock()
            val seriesIds = LinkedHashSet<String>()
            for (lease in preEvictedLeases) {
                val _ = seriesIds.add(EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope))
            }
            for (lease in evictedActiveLeases) {
                val _ = seriesIds.add(EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope))
            }
            for (lease in store.loadAll(normalizedKey)) {
                val _ = seriesIds.add(EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope))
            }
            for (tenantLease in evictedActiveTenants) {
                val _ = seriesIds.add(EventCalendarIntents.tenantLeaseRenewalSeriesId(tenantLease.id, tenantLease.gridScope))
                val _ = seriesIds.add(EventCalendarIntents.tenantLeaseGraceSeriesId(tenantLease.id, tenantLease.gridScope))
            }
            for (tenantLease in tenantStore?.loadAll(normalizedKey).orEmpty()) {
                val _ = seriesIds.add(EventCalendarIntents.tenantLeaseRenewalSeriesId(tenantLease.id, tenantLease.gridScope))
                val _ = seriesIds.add(EventCalendarIntents.tenantLeaseGraceSeriesId(tenantLease.id, tenantLease.gridScope))
            }
            for (seriesId in seriesIds) {
                cancelLeaseAlarms(context, seriesId, nowMs)
            }
            store.clear(normalizedKey)
            tenantStore?.clear(normalizedKey)
        }
    }

    /**
     * Evicts matching in-memory lease state for a deleted custom grid and purges all persisted
     * lease files belonging to that grid synchronously. Call from a background I/O context.
     */
    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            if (accountMatchesGrid(activeAccountKey, safeGrid)) {
                resetLocked()
            }
        }
        store.clearGrid(gridCacheKey)
        tenantStore?.clearGrid(gridCacheKey)
    }

    /**
     * Evicts matching in-memory lease state for a deleted custom grid under [lock] and awaits
     * purging of all persisted lease files belonging to that grid on [ioDispatcher].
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
            tenantStore?.clearGrid(gridCacheKey)
        }
    }

    /**
     * Inspects a confirmed outgoing non-resident [PaymentNotice].
     *
     * - If the payment matches an already-tracked rent box (even if generically named),
     *   auto-advances its expiry timestamp and reschedules its multi-stage alarms.
     * - Otherwise, if [RentalNoticeParser.parseConfirmedPayment] recognizes a rental payment,
     *   surfaces a confirmation-gated prompt so the user can track it in one tap.
     */
    fun onConfirmedOutgoingObjectPayment(
        accountKey: String,
        notice: PaymentNotice,
        currentRegionName: String = "",
        localX: Int = SlurlParser.DEFAULT_X,
        localY: Int = SlurlParser.DEFAULT_Y,
        localZ: Int = SlurlParser.DEFAULT_Z,
        gridHost: String? = null,
    ): RentalSignalOutcome {
        if (notice.direction != PaymentDirection.OUTGOING ||
            notice.status != PaymentStatus.CONFIRMED ||
            notice.isResident ||
            notice.amount <= 0
        ) {
            return RentalSignalOutcome.Ignored
        }
        val normalizedKey = accountKey.trim()
        val matchedTracked = synchronized(lock) {
            if (activeAccountKey.isNotEmpty() && normalizedKey.isNotEmpty() && activeAccountKey != normalizedKey) {
                return RentalSignalOutcome.Ignored
            }
            hydrateSyncIfNeededLocked(activeAccountKey)
            findMatchingLeaseLocked(
                rentBoxId = notice.targetId,
                rentBoxName = notice.targetName,
                regionName = currentRegionName,
                slurl = "",
            )
        }
        val parsed = RentalNoticeParser.parseConfirmedPayment(
            notice = notice,
            currentRegionName = currentRegionName,
            localX = localX,
            localY = localY,
            localZ = localZ,
            gridHost = gridHost,
        )
        if (matchedTracked != null) {
            val nowMs = notice.timestampMs.takeIf { it > 0L } ?: clock()
            val signal = parsed ?: DetectedRentalSignal(
                source = RentalDetectionSource.PAYMENT,
                kind = RentalNoticeKind.RECEIPT_OR_RENEWAL,
                rentBoxId = notice.targetId,
                rentBoxName = notice.targetName.trim().ifBlank { matchedTracked.rentBoxName },
                ownerName = notice.ownerName ?: matchedTracked.ownerName,
                regionName = currentRegionName.trim().ifBlank { matchedTracked.regionName },
                localX = localX,
                localY = localY,
                localZ = localZ,
                slurl = matchedTracked.slurl,
                estimatedExpiryUtcMs = null,
                estimatedCycleDays = matchedTracked.cycleDurationDays,
                amountLinden = notice.amount,
                rawMessage = notice.simulatorMessage.ifBlank { notice.description },
                detectedAtUtcMs = nowMs,
            )
            val renewed = renewTrackedLease(matchedTracked, signal, nowMs)
            return RentalSignalOutcome.RenewedTrackedLease(renewed)
        }
        if (parsed != null) {
            _pendingLeasePrompt.value = parsed
            return RentalSignalOutcome.PromptedForConfirmation(parsed)
        }
        return RentalSignalOutcome.Ignored
    }

    /**
     * Reconciles a newly received incoming [PaymentNotice] against landlord-tracked tenant leases.
     *
     * Matches by tenant UUID (or fallback tenant display name), disambiguating multi-parcel tenants
     * by parcel/region note text and expected rent amount. Advances `paidThroughUtcMs` only when
     * the incoming payment covers at least one full billing cycle (`notice.amount >= rentAmountLinden`).
     */
    fun onIncomingPayment(
        accountKey: String,
        notice: PaymentNotice,
    ): TenantPaymentReconciliationOutcome {
        if (notice.direction != PaymentDirection.INCOMING ||
            notice.status != PaymentStatus.RECEIVED ||
            notice.amount <= 0
        ) {
            return TenantPaymentReconciliationOutcome.Ignored
        }
        val normalizedKey = accountKey.trim()
        val matched = synchronized(lock) {
            if (activeAccountKey.isNotEmpty() && normalizedKey.isNotEmpty() && activeAccountKey != normalizedKey) {
                return TenantPaymentReconciliationOutcome.Ignored
            }
            hydrateSyncIfNeededLocked(activeAccountKey)
            findMatchingTenantLeaseLocked(notice)
        } ?: return TenantPaymentReconciliationOutcome.Ignored

        val expectedRent = matched.rentAmountLinden
        if (expectedRent <= 0 || notice.amount < expectedRent) {
            return TenantPaymentReconciliationOutcome.Underpaid(
                lease = matched,
                amountReceived = notice.amount,
                expectedRent = expectedRent,
            )
        }

        val nowMs = notice.timestampMs.takeIf { it > 0L } ?: clock()
        val cyclesAdded = (notice.amount / expectedRent).coerceAtLeast(1)
        val nextPaidThrough = maxOf(matched.paidThroughUtcMs, nowMs) + cyclesAdded * matched.cycleDurationMs
        val updated = matched.copy(
            tenantId = matched.tenantId ?: notice.targetId?.takeUnless { it == ZERO_UUID },
            paidThroughUtcMs = nextPaidThrough,
            lastPaymentUtcMs = nowMs,
            updatedAtUtcMs = nowMs,
        )
        saveTenantLeaseInternal(updated, nowMs)
        return TenantPaymentReconciliationOutcome.AdvancedTenantLease(
            lease = updated,
            cyclesAdded = cyclesAdded,
        )
    }

    /** Manually creates or updates a landlord [TenantLeaseRecord] and schedules renewal + grace alarms. */
    fun saveTenantLease(lease: TenantLeaseRecord): TenantLeaseRecord {
        val nowMs = clock()
        val gridScope = lease.gridScope.ifBlank { synchronized(lock) { activeGridScope } }
        val normalized = lease.copy(
            id = lease.id.trim().ifBlank { "tenant_${UUID.randomUUID()}" },
            tenantId = lease.tenantId?.takeUnless { it == ZERO_UUID },
            tenantName = lease.tenantName.trim().ifBlank { "Tenant" },
            parcelId = lease.parcelId?.takeUnless { it == ZERO_UUID },
            parcelName = lease.parcelName.trim(),
            regionName = lease.regionName.trim(),
            slurl = lease.slurl.trim(),
            rentAmountLinden = lease.rentAmountLinden.coerceAtLeast(1),
            billingCycleDays = lease.billingCycleDays.coerceIn(1, 365),
            gracePeriodDays = lease.gracePeriodDays.coerceIn(0, 90),
            primCap = lease.primCap?.takeIf { it > 0 },
            leadTimesMinutes = lease.normalizedLeadTimesMinutes(),
            gridScope = EventCalendarIntents.normalizeGridScope(gridScope),
            createdAtUtcMs = if (lease.createdAtUtcMs > 0L) lease.createdAtUtcMs else nowMs,
            updatedAtUtcMs = nowMs,
        )
        saveTenantLeaseInternal(normalized, nowMs)
        return normalized
    }

    /** Deletes a landlord tenant lease and cancels both its renewal and grace-period alarms. */
    fun deleteTenantLease(leaseId: String) {
        val cleanId = leaseId.trim()
        if (cleanId.isEmpty()) return
        val nowMs = clock()
        val accountKey: String
        val removed: TenantLeaseRecord?
        synchronized(lock) {
            accountKey = activeAccountKey
            removed = _tenantLeases.value.firstOrNull { it.id == cleanId }
            _tenantLeases.value = _tenantLeases.value.filterNot { it.id == cleanId }
        }
        val effectiveGridScope = removed?.gridScope ?: synchronized(lock) { activeGridScope }
        cancelLeaseAlarms(
            context,
            EventCalendarIntents.tenantLeaseRenewalSeriesId(cleanId, effectiveGridScope),
            nowMs,
        )
        cancelLeaseAlarms(
            context,
            EventCalendarIntents.tenantLeaseGraceSeriesId(cleanId, effectiveGridScope),
            nowMs,
        )
        if (accountKey.isNotEmpty()) {
            val _ = scope.launch(ioDispatcher) {
                val _ = tenantStore?.delete(accountKey, cleanId)
            }
        }
    }

    /** Finds the tracked tenant lease associated with a parcel by UUID or parcel + region name. */
    fun findTenantLeaseForParcel(
        parcelId: UUID?,
        parcelName: String,
        regionName: String,
    ): TenantLeaseRecord? = findTenantLeaseForParcel(_tenantLeases.value, parcelId, parcelName, regionName)

    /**
     * Handles an incoming parsed rental object IM or task alert (`CasperLet`, `HippoRent`, etc.).
     *
     * - If it is a renewal receipt matching an already-tracked rent box, auto-advances the lease
     *   and replaces pending alarms for the previous cycle.
     * - If it is an expiry warning matching a tracked lease with a newer concrete expiry time,
     *   syncs the expiry timestamp and alarms without prompting to create a duplicate.
     * - If it does not match any tracked lease, surfaces a confirmation-gated prompt.
     */
    fun onObjectRentalSignal(signal: DetectedRentalSignal): RentalSignalOutcome {
        val matched = synchronized(lock) {
            hydrateSyncIfNeededLocked(activeAccountKey)
            findMatchingLeaseLocked(
                rentBoxId = signal.rentBoxId,
                rentBoxName = signal.rentBoxName,
                regionName = signal.regionName,
                slurl = signal.slurl,
            )
        }
        if (matched != null) {
            val nowMs = signal.detectedAtUtcMs.takeIf { it > 0L } ?: clock()
            if (signal.kind == RentalNoticeKind.RECEIPT_OR_RENEWAL) {
                val renewed = renewTrackedLease(matched, signal, nowMs)
                return RentalSignalOutcome.RenewedTrackedLease(renewed)
            }
            // Expiry warning for an already-tracked lease: sync expiry if provided and distinct.
            val newExpiry = signal.estimatedExpiryUtcMs
            if (newExpiry != null && newExpiry > nowMs && kotlin.math.abs(newExpiry - matched.expiryTimeUtcMs) > 60_000L) {
                val synced = matched.copy(
                    expiryTimeUtcMs = newExpiry,
                    slurl = matched.slurl.ifBlank { signal.slurl },
                    regionName = matched.regionName.ifBlank { signal.regionName },
                    updatedAtUtcMs = nowMs,
                )
                saveLeaseInternal(synced, nowMs)
                return RentalSignalOutcome.RenewedTrackedLease(synced)
            }
            return RentalSignalOutcome.Ignored
        }
        _pendingLeasePrompt.value = signal
        return RentalSignalOutcome.PromptedForConfirmation(signal)
    }

    /** Confirms the pending rental detection prompt, persists the new lease, and schedules multi-stage alarms. */
    fun confirmPendingLease(
        rentBoxNameOverride: String? = null,
        parcelName: String = "",
        slurlOverride: String? = null,
        cycleDurationDaysOverride: Int? = null,
        expiryTimeUtcMsOverride: Long? = null,
        leadTimesMinutes: List<Int> = RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES,
    ): RentLeaseRecord? {
        val signal = _pendingLeasePrompt.value ?: return null
        val nowMs = clock()
        val cycleDays = (cycleDurationDaysOverride ?: signal.estimatedCycleDays ?: RentLeaseRecord.DEFAULT_CYCLE_DAYS)
            .coerceIn(1, 365)
        val expiryMs = (expiryTimeUtcMsOverride ?: signal.estimatedExpiryUtcMs ?: (nowMs + cycleDays * RentLeaseRecord.MS_PER_DAY))
            .coerceAtLeast(nowMs + 60_000L)
        val rawSlurl = (slurlOverride ?: signal.slurl).trim()
        val parsedDest = rawSlurl.takeIf { it.isNotEmpty() }?.let { SlurlParser.parse(it) }
        val region = parsedDest?.region?.trim().orEmpty().ifBlank { signal.regionName.trim() }
        val x = parsedDest?.x ?: signal.localX
        val y = parsedDest?.y ?: signal.localY
        val z = parsedDest?.z ?: signal.localZ
        val gridScope = synchronized(lock) { activeGridScope }
        val lease = RentLeaseRecord(
            id = "lease_${UUID.randomUUID()}",
            rentBoxId = signal.rentBoxId,
            rentBoxName = rentBoxNameOverride?.trim()?.ifBlank { null } ?: signal.rentBoxName.trim().ifBlank { "Rental Box" },
            ownerName = signal.ownerName,
            parcelName = parcelName.trim(),
            regionName = region,
            localX = x,
            localY = y,
            localZ = z,
            slurl = rawSlurl.ifBlank {
                if (region.isNotBlank()) EventCalendarIntents.formatAppSlurl(region, x, y, z, parsedDest?.gridHost) else ""
            },
            cycleDurationDays = cycleDays,
            expiryTimeUtcMs = expiryMs,
            amountLinden = signal.amountLinden,
            leadTimesMinutes = leadTimesMinutes,
            autoRenewRollover = true,
            gridScope = gridScope,
            createdAtUtcMs = nowMs,
            updatedAtUtcMs = nowMs,
        )
        _pendingLeasePrompt.value = null
        saveLeaseInternal(lease, nowMs)
        return lease
    }

    /** Dismisses the pending rental detection prompt without creating a tracked lease. */
    fun dismissPendingLease() {
        _pendingLeasePrompt.value = null
    }

    /** Manually creates or updates a tracked [RentLeaseRecord] and syncs its multi-stage reminders. */
    fun saveManualLease(lease: RentLeaseRecord): RentLeaseRecord {
        val nowMs = clock()
        val gridScope = lease.gridScope.ifBlank { synchronized(lock) { activeGridScope } }
        val normalized = lease.copy(
            id = lease.id.trim().ifBlank { "lease_${UUID.randomUUID()}" },
            rentBoxName = lease.rentBoxName.trim().ifBlank { "Rental Box" },
            cycleDurationDays = lease.cycleDurationDays.coerceIn(1, 365),
            leadTimesMinutes = lease.normalizedLeadTimesMinutes(),
            gridScope = EventCalendarIntents.normalizeGridScope(gridScope),
            createdAtUtcMs = if (lease.createdAtUtcMs > 0L) lease.createdAtUtcMs else nowMs,
            updatedAtUtcMs = nowMs,
        )
        saveLeaseInternal(normalized, nowMs)
        return normalized
    }

    /** Deletes a tracked lease and cancels all its scheduled multi-stage alarms. */
    fun deleteLease(leaseId: String) {
        val cleanId = leaseId.trim()
        if (cleanId.isEmpty()) return
        val nowMs = clock()
        val accountKey: String
        val removed: RentLeaseRecord?
        synchronized(lock) {
            accountKey = activeAccountKey
            removed = _leases.value.firstOrNull { it.id == cleanId }
            _leases.value = _leases.value.filterNot { it.id == cleanId }
        }
        val seriesId = EventCalendarIntents.rentLeaseSeriesId(
            leaseId = cleanId,
            gridScope = removed?.gridScope ?: synchronized(lock) { activeGridScope },
        )
        cancelLeaseAlarms(context, seriesId, nowMs)
        if (accountKey.isNotEmpty()) {
            val _ = scope.launch(ioDispatcher) {
                val _ = store.delete(accountKey, cleanId)
            }
        }
    }

    /** Evaluates live session parcel prim usage and group land tier balance for HUD warnings. */
    fun evaluateSessionQuotas(
        parcel: ParcelInfo?,
        regionName: String,
        groups: List<GroupInfo>,
        groupParcels: Map<UUID, GroupParcelsState>,
        groupMembers: Map<UUID, GroupMembersState>,
    ): LandQuotaAlert? {
        val alert = quotaObserver.evaluate(
            parcel = parcel,
            regionName = regionName,
            groups = groups,
            groupParcels = groupParcels,
            groupMembers = groupMembers,
        )
        _activeQuotaAlert.value = alert
        return alert
    }

    /** Dismisses the currently visible HUD quota warning and throttles repeat alerts for that parcel/group. */
    fun dismissActiveQuotaAlert() {
        val current = _activeQuotaAlert.value ?: return
        quotaObserver.dismiss(current)
        _activeQuotaAlert.value = null
    }

    /**
     * Updates localized reminder text in place for all active and persisted leases when the
     * in-app or system locale changes, preserving rolled-over schedules, snoozes, and canceled stages.
     */
    fun refreshLocale(refreshContext: Context = context) {
        val activeLeases = synchronized(lock) { _leases.value }
        val persistedLeases = store.loadAllPersisted()
        val activeTenants = synchronized(lock) { _tenantLeases.value }
        val persistedTenants = tenantStore?.loadAllPersisted().orEmpty()
        if (activeLeases.isEmpty() && persistedLeases.isEmpty() && activeTenants.isEmpty() && persistedTenants.isEmpty()) return
        val leasesBySeries = LinkedHashMap<String, RentLeaseRecord>(activeLeases.size + persistedLeases.size)
        for (lease in activeLeases) {
            val seriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
            if (seriesId !in leasesBySeries) {
                leasesBySeries[seriesId] = lease
            }
        }
        for (lease in persistedLeases) {
            val seriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
            if (seriesId !in leasesBySeries) {
                leasesBySeries[seriesId] = lease
            }
        }
        val tenantsById = LinkedHashMap<String, TenantLeaseRecord>(activeTenants.size + persistedTenants.size)
        for (tenantLease in activeTenants) {
            val key = EventCalendarIntents.tenantLeaseRenewalSeriesId(tenantLease.id, tenantLease.gridScope)
            if (key !in tenantsById) {
                tenantsById[key] = tenantLease
            }
        }
        for (tenantLease in persistedTenants) {
            val key = EventCalendarIntents.tenantLeaseRenewalSeriesId(tenantLease.id, tenantLease.gridScope)
            if (key !in tenantsById) {
                tenantsById[key] = tenantLease
            }
        }
        val nowMs = clock()
        for ((seriesId, lease) in leasesBySeries) {
            val draft = EventCalendarIntents.fromRentLease(lease, context = refreshContext)
            updateLeaseAlarmsLocale(
                refreshContext,
                seriesId,
                draft,
                nowMs,
            )
        }
        for (tenantLease in tenantsById.values) {
            updateTenantLeaseAlarmsLocale(tenantLease, refreshContext, nowMs)
        }
    }

    private fun renewTrackedLease(
        existing: RentLeaseRecord,
        signal: DetectedRentalSignal,
        nowMs: Long,
    ): RentLeaseRecord {
        val cycleDays = (signal.estimatedCycleDays ?: existing.cycleDurationDays).coerceIn(1, 365)
        val cycleMs = cycleDays * RentLeaseRecord.MS_PER_DAY
        val estimatedExpiry = signal.estimatedExpiryUtcMs
        val nextExpiry = when {
            signal.source != RentalDetectionSource.PAYMENT &&
                estimatedExpiry != null &&
                estimatedExpiry > existing.expiryTimeUtcMs -> estimatedExpiry

            else -> maxOf(existing.expiryTimeUtcMs, nowMs) + cycleMs
        }
        val updated = existing.copy(
            rentBoxId = existing.rentBoxId ?: signal.rentBoxId,
            ownerName = existing.ownerName ?: signal.ownerName,
            regionName = existing.regionName.ifBlank { signal.regionName },
            slurl = existing.slurl.ifBlank { signal.slurl },
            cycleDurationDays = cycleDays,
            expiryTimeUtcMs = nextExpiry,
            amountLinden = signal.amountLinden ?: existing.amountLinden,
            updatedAtUtcMs = nowMs,
        )
        saveLeaseInternal(updated, nowMs)
        return updated
    }

    private fun saveLeaseInternal(
        lease: RentLeaseRecord,
        nowMs: Long,
    ) {
        val accountKey: String
        synchronized(lock) {
            accountKey = activeAccountKey
            _leases.value = (_leases.value.filterNot { it.id == lease.id } + lease)
                .sortedWith(compareBy<RentLeaseRecord> { it.expiryTimeUtcMs }.thenBy { it.id })
        }
        val draft = EventCalendarIntents.fromRentLease(lease, context = context)
        val seriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
        val recurrenceMs = if (lease.autoRenewRollover) lease.cycleDurationMs else 0L
        scheduleLeaseAlarms(
            context,
            draft,
            lease.normalizedLeadTimesMinutes(),
            seriesId,
            recurrenceMs,
            nowMs,
        )
        if (accountKey.isNotEmpty()) {
            val _ = scope.launch(ioDispatcher) {
                val _ = store.upsert(accountKey, lease)
            }
        }
    }

    private fun saveTenantLeaseInternal(
        lease: TenantLeaseRecord,
        nowMs: Long,
    ) {
        val accountKey: String
        synchronized(lock) {
            accountKey = activeAccountKey
            _tenantLeases.value = (_tenantLeases.value.filterNot { it.id == lease.id } + lease)
                .sortedWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
        }
        scheduleTenantLeaseAlarms(lease, nowMs)
        if (accountKey.isNotEmpty()) {
            val _ = scope.launch(ioDispatcher) {
                val _ = tenantStore?.upsert(accountKey, lease)
            }
        }
    }

    private fun scheduleTenantLeaseAlarms(
        lease: TenantLeaseRecord,
        nowMs: Long,
    ) {
        val renewalDraft = EventCalendarIntents.fromTenantLeaseRenewal(lease, context = context)
        val renewalSeriesId = EventCalendarIntents.tenantLeaseRenewalSeriesId(lease.id, lease.gridScope)
        scheduleLeaseAlarms(
            context,
            renewalDraft,
            lease.normalizedLeadTimesMinutes(),
            renewalSeriesId,
            0L,
            nowMs,
        )
        val graceSeriesId = EventCalendarIntents.tenantLeaseGraceSeriesId(lease.id, lease.gridScope)
        if (lease.gracePeriodDays > 0) {
            val graceDraft = EventCalendarIntents.fromTenantLeaseGraceExpiry(lease, context = context)
            scheduleLeaseAlarms(
                context,
                graceDraft,
                GRACE_LEAD_TIMES_MINUTES,
                graceSeriesId,
                0L,
                nowMs,
            )
        } else {
            cancelLeaseAlarms(context, graceSeriesId, nowMs)
        }
    }

    private fun cancelTenantLeaseAlarms(
        lease: TenantLeaseRecord,
        nowMs: Long,
    ) {
        cancelLeaseAlarms(
            context,
            EventCalendarIntents.tenantLeaseRenewalSeriesId(lease.id, lease.gridScope),
            nowMs,
        )
        cancelLeaseAlarms(
            context,
            EventCalendarIntents.tenantLeaseGraceSeriesId(lease.id, lease.gridScope),
            nowMs,
        )
    }

    private fun updateTenantLeaseAlarmsLocale(
        lease: TenantLeaseRecord,
        refreshContext: Context,
        nowMs: Long,
    ) {
        val renewalDraft = EventCalendarIntents.fromTenantLeaseRenewal(lease, context = refreshContext)
        updateLeaseAlarmsLocale(
            refreshContext,
            EventCalendarIntents.tenantLeaseRenewalSeriesId(lease.id, lease.gridScope),
            renewalDraft,
            nowMs,
        )
        if (lease.gracePeriodDays > 0) {
            val graceDraft = EventCalendarIntents.fromTenantLeaseGraceExpiry(lease, context = refreshContext)
            updateLeaseAlarmsLocale(
                refreshContext,
                EventCalendarIntents.tenantLeaseGraceSeriesId(lease.id, lease.gridScope),
                graceDraft,
                nowMs,
            )
        }
    }

    private fun findMatchingTenantLeaseLocked(notice: PaymentNotice): TenantLeaseRecord? {
        val current = _tenantLeases.value
        if (current.isEmpty()) return null
        val payerId = notice.targetId?.takeUnless { it == ZERO_UUID }
        val payerName = notice.targetName.trim()
        val candidates = when {
            payerId != null -> current.filter { it.tenantId == payerId }.ifEmpty {
                if (payerName.isNotEmpty()) {
                    current.filter { it.tenantName.equals(payerName, ignoreCase = true) }
                } else {
                    emptyList()
                }
            }

            payerName.isNotEmpty() -> current.filter { it.tenantName.equals(payerName, ignoreCase = true) }

            else -> emptyList()
        }
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()

        val noteText = "${notice.description} ${notice.simulatorMessage}".trim()
        if (noteText.isNotEmpty()) {
            val noteMatched = candidates.filter { lease ->
                (lease.parcelName.isNotBlank() && noteText.contains(lease.parcelName, ignoreCase = true)) ||
                    (lease.regionName.isNotBlank() && noteText.contains(lease.regionName, ignoreCase = true))
            }
            if (noteMatched.size == 1) return noteMatched.first()
            if (noteMatched.isNotEmpty()) {
                return selectBestTenantCandidateByAmount(noteMatched, notice.amount)
            }
        }
        return selectBestTenantCandidateByAmount(candidates, notice.amount)
    }

    private fun selectBestTenantCandidateByAmount(
        candidates: List<TenantLeaseRecord>,
        amount: Int,
    ): TenantLeaseRecord {
        val exactOrMultiple = candidates.filter { lease ->
            lease.rentAmountLinden > 0 && amount >= lease.rentAmountLinden && amount % lease.rentAmountLinden == 0
        }
        if (exactOrMultiple.isNotEmpty()) {
            return exactOrMultiple.minWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
        }
        val coversCycle = candidates.filter { lease ->
            lease.rentAmountLinden > 0 && amount >= lease.rentAmountLinden
        }
        if (coversCycle.isNotEmpty()) {
            return coversCycle.minWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
        }
        return candidates.minWith(compareBy<TenantLeaseRecord> { it.paidThroughUtcMs }.thenBy { it.id })
    }

    private fun findMatchingLeaseLocked(
        rentBoxId: UUID?,
        rentBoxName: String,
        regionName: String,
        slurl: String,
    ): RentLeaseRecord? {
        val current = _leases.value
        if (current.isEmpty()) return null
        if (rentBoxId != null && rentBoxId != UUID(0L, 0L)) {
            current.firstOrNull { it.rentBoxId == rentBoxId }?.let { return it }
        }
        val cleanName = rentBoxName.trim()
        val cleanRegion = regionName.trim()
        val cleanSlurl = slurl.trim()
        if (cleanSlurl.isNotEmpty()) {
            current.firstOrNull { it.slurl.equals(cleanSlurl, ignoreCase = true) }?.let { return it }
        }
        if (cleanName.isNotEmpty()) {
            current.firstOrNull { lease ->
                lease.rentBoxName.equals(cleanName, ignoreCase = true) &&
                    (cleanRegion.isEmpty() || lease.regionName.isEmpty() || lease.regionName.equals(cleanRegion, ignoreCase = true))
            }?.let { return it }
        }
        return null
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

    companion object {
        private val ZERO_UUID = UUID(0L, 0L)
        private val GRACE_LEAD_TIMES_MINUTES: List<Int> = listOf(24 * 60, 2 * 60)

        /** Matches a parcel against [leases] by parcel UUID first, then case-insensitive parcel + region name. */
        fun findTenantLeaseForParcel(
            leases: List<TenantLeaseRecord>,
            parcelId: UUID?,
            parcelName: String,
            regionName: String,
        ): TenantLeaseRecord? {
            if (leases.isEmpty()) return null
            val validParcelId = parcelId?.takeUnless { it == ZERO_UUID }
            if (validParcelId != null) {
                leases.firstOrNull { it.parcelId == validParcelId }?.let { return it }
            }
            val cleanParcel = parcelName.trim()
            val cleanRegion = regionName.trim()
            if (cleanParcel.isEmpty()) return null
            return leases.firstOrNull { lease ->
                lease.parcelName.equals(cleanParcel, ignoreCase = true) &&
                    (cleanRegion.isEmpty() || lease.regionName.isEmpty() || lease.regionName.equals(cleanRegion, ignoreCase = true))
            }
        }
    }
}

/**
 * ISO-like `YYYY-MM-DD HH:MM` input formatting and parsing for rent lease expiry fields.
 *
 * Kept outside `viewer/ui` with [Locale.ROOT] so editable machine-parseable date-time inputs
 * stay stable across locales while user-facing display labels route through `LocaleFormatters`.
 */
object LandWatchdogTimeFormat {
    private val INPUT_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

    fun formatInput(
        epochMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = INPUT_FORMATTER.format(Instant.ofEpochMilli(epochMs).atZone(zoneId))

    fun parseInput(
        raw: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val clean = raw.trim().replace(' ', 'T')
        if (clean.isEmpty()) return null
        return try {
            LocalDateTime.parse(clean).atZone(zoneId).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
