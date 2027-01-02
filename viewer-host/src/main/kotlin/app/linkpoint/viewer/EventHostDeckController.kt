package app.linkpoint.viewer

import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PaymentSubmissionResult
import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.model.SpendCategoryClassifier
import app.linkpoint.viewer.data.EventAttendeeRecord
import app.linkpoint.viewer.data.EventPayoutItem
import app.linkpoint.viewer.data.EventPayoutStatus
import app.linkpoint.viewer.data.EventSession
import app.linkpoint.viewer.data.EventSessionStore
import app.linkpoint.viewer.data.EventTipSplitCalculator
import app.linkpoint.viewer.data.EventWinnerRecord
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.ParcelVenueProfileStore
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import app.linkpoint.viewer.data.TipSplitPreset
import app.linkpoint.viewer.data.TipSplitRemainderPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.time.ZoneId
import java.util.Locale
import java.util.Random
import java.util.UUID

/**
 * Pure, deterministic roll-call tracking, filtering, and giveaway winner-picker helpers.
 */
object EventRollCallLogic {
    val MIN_DWELL_PRESET_MINUTES: List<Int> = listOf(0, 5, 10, 20, 30)

    /**
     * Merges a new [nearby] radar snapshot into [existing] attendees for the active parcel.
     *
     * Accumulates dwell time for avatars that remain on the parcel (`isOnSameParcel == true`),
     * preserves cumulative dwell across departures and re-arrivals, and excludes [selfAvatarId].
     */
    fun applyNearbySnapshot(
        existing: List<EventAttendeeRecord>,
        nearby: List<NearbyAvatar>,
        nowMs: Long,
        selfAvatarId: UUID? = null,
    ): List<EventAttendeeRecord> {
        val byId = LinkedHashMap<String, EventAttendeeRecord>(existing.size + nearby.size)
        for (record in existing) {
            byId[record.avatarId] = record
        }
        val onParcelNow = HashMap<String, NearbyAvatar>()
        for (avatar in nearby) {
            if (!avatar.isOnSameParcel) continue
            if (selfAvatarId != null && avatar.id == selfAvatarId) continue
            val idStr = avatar.id.toString().lowercase(Locale.US)
            onParcelNow[idStr] = avatar
        }

        val updated = LinkedHashMap<String, EventAttendeeRecord>(byId.size + onParcelNow.size)
        for ((idStr, record) in byId) {
            val current = onParcelNow.remove(idStr)
            if (current != null) {
                val deltaMs = if (record.currentlyOnParcel) {
                    (nowMs - record.lastSeenMs).coerceAtLeast(0L)
                } else {
                    0L
                }
                val resolvedName = current.name?.trim()?.takeIf { it.isNotEmpty() } ?: record.displayName
                updated[idStr] = record.copy(
                    displayName = resolvedName,
                    lastSeenMs = nowMs,
                    cumulativeDwellMs = record.cumulativeDwellMs + deltaMs,
                    currentlyOnParcel = true,
                )
            } else if (record.currentlyOnParcel) {
                val deltaMs = (nowMs - record.lastSeenMs).coerceAtLeast(0L)
                updated[idStr] = record.copy(
                    lastSeenMs = nowMs,
                    cumulativeDwellMs = record.cumulativeDwellMs + deltaMs,
                    currentlyOnParcel = false,
                )
            } else {
                updated[idStr] = record
            }
        }
        for ((idStr, avatar) in onParcelNow) {
            val name = avatar.name?.trim()?.takeIf { it.isNotEmpty() } ?: idStr.take(8)
            updated[idStr] = EventAttendeeRecord(
                avatarId = idStr,
                displayName = name,
                firstSeenMs = nowMs,
                lastSeenMs = nowMs,
                cumulativeDwellMs = 0L,
                currentlyOnParcel = true,
                isStaff = false,
            )
        }
        return updated.values.sortedWith(
            compareByDescending<EventAttendeeRecord> { it.currentlyOnParcel }
                .thenByDescending { it.liveDwellMs(nowMs) }
                .thenBy { it.displayName.lowercase(Locale.US) }
                .thenBy { it.avatarId },
        )
    }

    /**
     * Flushes active dwell segments up to [nowMs] and marks all attendees as no longer on parcel
     * (used when ending an event session).
     */
    fun finalizeAllDwell(
        attendees: List<EventAttendeeRecord>,
        nowMs: Long,
    ): List<EventAttendeeRecord> = attendees.map { record ->
        if (record.currentlyOnParcel) {
            record.copy(
                cumulativeDwellMs = record.liveDwellMs(nowMs),
                lastSeenMs = nowMs,
                currentlyOnParcel = false,
            )
        } else {
            record
        }
    }

    /**
     * Produces a deterministic, stably sorted eligible attendee pool matching [minDwellMinutes],
     * [excludeStaff], [onlyCurrentlyOnParcel], and optional [excludedAvatarIds] (for rerolls).
     */
    fun eligiblePool(
        attendees: List<EventAttendeeRecord>,
        minDwellMinutes: Int,
        excludeStaff: Boolean,
        onlyCurrentlyOnParcel: Boolean = true,
        excludedAvatarIds: Set<String> = emptySet(),
        nowMs: Long,
    ): List<EventAttendeeRecord> {
        val minDwellMs = minDwellMinutes.coerceAtLeast(0).toLong() * 60_000L
        return attendees
            .asSequence()
            .filter { !onlyCurrentlyOnParcel || it.currentlyOnParcel }
            .filter { !excludeStaff || !it.isStaff }
            .filter { it.avatarId !in excludedAvatarIds }
            .filter { it.liveDwellMs(nowMs) >= minDwellMs }
            .sortedBy { it.avatarId }
            .toList()
    }

    /**
     * Picks one winner uniformly at random from [eligible] using [random] (defaults to [SecureRandom]).
     */
    fun drawWinner(
        eligible: List<EventAttendeeRecord>,
        nowMs: Long,
        random: Random = SecureRandom(),
    ): EventWinnerRecord? {
        if (eligible.isEmpty()) return null
        val picked = eligible[random.nextInt(eligible.size)]
        return EventWinnerRecord(
            id = "win_${nowMs}_${picked.avatarId.take(8)}",
            avatarId = picked.avatarId,
            displayName = picked.displayName,
            drawnAtMs = nowMs,
            dwellMsAtDraw = picked.liveDwellMs(nowMs),
        )
    }
}

/**
 * Pure helper for associating incoming `EVENTS_AND_TIPS` ledger records with an [EventSession]
 * window.
 */
object EventTipPotCalculator {
    data class TipRollup(
        val totalLinden: Int,
        val tipCount: Int,
        val matchingNotices: List<PaymentNotice>,
    )

    fun computeSessionTips(
        session: EventSession,
        ledgerEntries: List<PaymentNotice>,
    ): TipRollup {
        val startMs = session.startedAtMs
        val endMs = session.endedAtMs ?: Long.MAX_VALUE
        var total = 0L
        val matched = ArrayList<PaymentNotice>()
        for (notice in ledgerEntries) {
            if (notice.direction != PaymentDirection.INCOMING) continue
            if (notice.status == PaymentStatus.FAILED) continue
            if (notice.amount <= 0) continue
            val inWindow = notice.timestampMs in startMs..endMs
            val explicitlyTagged = notice.eventSessionId == session.id
            if (!explicitlyTagged && !inWindow) continue
            val category = SpendCategoryClassifier.resolve(notice)
            if (!explicitlyTagged && category != SpendCategory.EVENTS_AND_TIPS) continue
            total += notice.amount.toLong()
            matched.add(notice)
        }
        return TipRollup(
            totalLinden = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            tipCount = matched.size,
            matchingNotices = matched,
        )
    }
}

/** Aggregated pre-flight validation result for a multi-recipient tip-split payout batch. */
data class EventSplitPayoutPrecheck(
    val unpaidItems: List<EventPayoutItem>,
    val remainingTotalLinden: Int,
    val guardrailEvaluation: SpendGuardrailEvaluation,
    val unverifiedRecipientNames: List<String>,
    val insufficientFunds: Boolean,
    val blockedByRlva: Boolean,
    val blockedByGuestHandoff: Boolean,
    val disconnected: Boolean,
) {
    val hasUnpaidItems: Boolean
        get() = unpaidItems.isNotEmpty() && remainingTotalLinden > 0

    val canExecute: Boolean
        get() = hasUnpaidItems &&
            !disconnected &&
            !blockedByRlva &&
            !blockedByGuestHandoff &&
            unverifiedRecipientNames.isEmpty() &&
            !insufficientFunds &&
            !guardrailEvaluation.isHardBlocked
}

/** Outcome of one sequential batch run executed by [EventSplitPayoutRunner]. */
data class EventSplitBatchResult(
    val updatedPayouts: List<EventPayoutItem>,
    val confirmedCount: Int,
    val failedCount: Int,
    val cancelled: Boolean = false,
)

/**
 * Pure pre-flight evaluator and sequential payout runner for Event Host Deck tip splits.
 *
 * Guarantees:
 * - Aggregate remaining batch total is checked against [LindenSpendGuardrailConfig].
 * - Already [EventPayoutStatus.CONFIRMED] recipients are strictly locked and never re-submitted.
 * - Mid-batch failure marks the failing recipient [EventPayoutStatus.FAILED] and leaves subsequent
 *   recipients [EventPayoutStatus.QUEUED] so retry submits only unpaid items.
 * - Coroutine cancellation halts immediately without dispatching further recipients.
 */
object EventSplitPayoutRunner {
    const val DEFAULT_CONFIRMATION_TIMEOUT_MS: Long = 15_000L

    fun evaluatePrecheck(
        payouts: List<EventPayoutItem>,
        ledgerEntries: List<PaymentNotice>,
        guardrailConfig: LindenSpendGuardrailConfig,
        balance: Int?,
        isConnected: Boolean,
        payBlockedByRlva: Boolean,
        guestHandoffActive: Boolean,
        knownNames: Map<UUID, String> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): EventSplitPayoutPrecheck {
        val unpaid = payouts.filter { it.status != EventPayoutStatus.CONFIRMED && it.amountLinden > 0 }
        val remainingTotal = unpaid.sumOf { it.amountLinden.toLong() }
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val unverified = unpaid.mapNotNull { item ->
            val uuid = item.recipientUuid
            val verifiedName = uuid?.let { knownNames[it]?.trim()?.takeIf { n -> n.isNotEmpty() } }
                ?: item.recipientName.trim().takeIf { it.isNotEmpty() }
            if (uuid == null || verifiedName == null) {
                item.recipientName.ifBlank { item.role.ifBlank { "Recipient" } }
            } else {
                null
            }
        }
        val guardrailEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = remainingTotal,
            targetId = unpaid.firstOrNull()?.recipientUuid,
            targetName = unpaid.firstOrNull()?.recipientName.orEmpty(),
            ledger = ledgerEntries,
            config = guardrailConfig,
            checkDuplicate = false,
            nowMs = nowMs,
            zoneId = zoneId,
            category = SpendCategory.EVENTS_AND_TIPS,
        )
        val insufficientFunds = balance != null && remainingTotal > balance
        return EventSplitPayoutPrecheck(
            unpaidItems = unpaid,
            remainingTotalLinden = remainingTotal,
            guardrailEvaluation = guardrailEval,
            unverifiedRecipientNames = unverified,
            insufficientFunds = insufficientFunds,
            blockedByRlva = payBlockedByRlva,
            blockedByGuestHandoff = guestHandoffActive,
            disconnected = !isConnected,
        )
    }

    /**
     * Dispatches unpaid items in [payouts] one by one, awaiting each payment confirmation on
     * [paymentNoticesFlow] before proceeding to the next recipient.
     */
    suspend fun runSequentialBatch(
        eventSessionId: String,
        payouts: List<EventPayoutItem>,
        knownNames: Map<UUID, String>,
        paymentNoticesFlow: StateFlow<List<PaymentNotice>>,
        submitPayment: (
            targetId: UUID,
            targetName: String,
            amount: Int,
            description: String,
        ) -> PaymentSubmissionResult,
        tagLedgerEventSession: (noticeId: Long, eventSessionId: String) -> String?,
        onPayoutsUpdated: (List<EventPayoutItem>) -> Unit,
        confirmationTimeoutMs: Long = DEFAULT_CONFIRMATION_TIMEOUT_MS,
        clockMs: () -> Long = System::currentTimeMillis,
    ): EventSplitBatchResult {
        val working = payouts.toMutableList()
        var confirmedInRun = 0
        var failedInRun = 0
        for (index in working.indices) {
            currentCoroutineContext().ensureActive()
            val item = working[index]
            // Hard invariant: never re-submit confirmed recipients.
            if (item.isLockedConfirmed || item.amountLinden <= 0) continue

            val recipientUuid = item.recipientUuid
            val resolvedName = recipientUuid?.let { knownNames[it]?.trim()?.takeIf { n -> n.isNotEmpty() } }
                ?: item.recipientName.trim()
            if (recipientUuid == null || resolvedName.isEmpty()) {
                working[index] = item.copy(
                    status = EventPayoutStatus.FAILED,
                    errorMessage = "Unverified recipient identity",
                )
                failedInRun++
                onPayoutsUpdated(working.toList())
                break
            }

            working[index] = item.copy(
                recipientName = resolvedName,
                status = EventPayoutStatus.SENDING,
                errorMessage = null,
            )
            onPayoutsUpdated(working.toList())

            val note = PaymentValidator.sanitizeDescription(
                buildString {
                    append("Event tip split")
                    if (item.role.isNotBlank()) {
                        append(" (")
                        append(item.role)
                        append(' ')
                        append(item.percentage)
                        append("%)")
                    }
                },
            )

            val submission = try {
                submitPayment(recipientUuid, resolvedName, item.amountLinden, note)
            } catch (e: CancellationException) {
                working[index] = working[index].copy(status = EventPayoutStatus.QUEUED)
                onPayoutsUpdated(working.toList())
                throw e
            }

            when (submission) {
                is PaymentSubmissionResult.Sent -> {
                    val noticeId = submission.notice.id
                    val recordKey = tagLedgerEventSession(noticeId, eventSessionId)
                    working[index] = working[index].copy(
                        sessionNoticeId = noticeId,
                        ledgerRecordKey = recordKey ?: working[index].ledgerRecordKey,
                    )
                    onPayoutsUpdated(working.toList())

                    val immediateTerminal = paymentNoticesFlow.value
                        .firstOrNull { it.id == noticeId }
                        ?.takeIf { it.status == PaymentStatus.CONFIRMED || it.status == PaymentStatus.FAILED }
                        ?: submission.notice.takeIf {
                            it.status == PaymentStatus.CONFIRMED || it.status == PaymentStatus.FAILED
                        }
                    val terminal = immediateTerminal ?: try {
                        withTimeoutOrNull(confirmationTimeoutMs) {
                            paymentNoticesFlow.first { list ->
                                val match = list.firstOrNull { it.id == noticeId }
                                match != null && (
                                    match.status == PaymentStatus.CONFIRMED ||
                                        match.status == PaymentStatus.FAILED
                                    )
                            }.firstOrNull { it.id == noticeId }
                        }
                    } catch (e: CancellationException) {
                        // Payment was already transmitted; keep SENDING status rather than risking double-pay.
                        throw e
                    }

                    when (terminal?.status) {
                        PaymentStatus.CONFIRMED -> {
                            val confirmedKey = tagLedgerEventSession(noticeId, eventSessionId)
                                ?: working[index].ledgerRecordKey
                            working[index] = working[index].copy(
                                status = EventPayoutStatus.CONFIRMED,
                                ledgerRecordKey = confirmedKey,
                                errorMessage = null,
                                confirmedAtMs = clockMs(),
                            )
                            confirmedInRun++
                            onPayoutsUpdated(working.toList())
                        }

                        PaymentStatus.FAILED -> {
                            working[index] = working[index].copy(
                                status = EventPayoutStatus.FAILED,
                                errorMessage = terminal.simulatorMessage.ifBlank { "Payment failed" },
                            )
                            failedInRun++
                            onPayoutsUpdated(working.toList())
                            break
                        }

                        else -> {
                            working[index] = working[index].copy(
                                status = EventPayoutStatus.FAILED,
                                errorMessage = "Confirmation timed out",
                            )
                            failedInRun++
                            onPayoutsUpdated(working.toList())
                            break
                        }
                    }
                }

                is PaymentSubmissionResult.Rejected -> {
                    working[index] = working[index].copy(
                        status = EventPayoutStatus.FAILED,
                        errorMessage = "Payment rejected (${submission.reason::class.simpleName})",
                    )
                    failedInRun++
                    onPayoutsUpdated(working.toList())
                    break
                }

                is PaymentSubmissionResult.BlockedByRlva -> {
                    working[index] = working[index].copy(
                        status = EventPayoutStatus.FAILED,
                        errorMessage = "Blocked by RLVa pay restriction",
                    )
                    failedInRun++
                    onPayoutsUpdated(working.toList())
                    break
                }

                PaymentSubmissionResult.BlockedByGuestHandoff -> {
                    working[index] = working[index].copy(
                        status = EventPayoutStatus.FAILED,
                        errorMessage = "Blocked by Guest Handoff Mode",
                    )
                    failedInRun++
                    onPayoutsUpdated(working.toList())
                    break
                }

                PaymentSubmissionResult.Disconnected -> {
                    working[index] = working[index].copy(
                        status = EventPayoutStatus.FAILED,
                        errorMessage = "Disconnected from simulator",
                    )
                    failedInRun++
                    onPayoutsUpdated(working.toList())
                    break
                }
            }
        }
        return EventSplitBatchResult(
            updatedPayouts = working.toList(),
            confirmedCount = confirmedInRun,
            failedCount = failedInRun,
        )
    }
}

/** UI feedback events emitted by [EventHostDeckController]. */
sealed class EventHostDeckFeedback {
    data class WinnerAnnounced(val winnerName: String) : EventHostDeckFeedback()
    data object AnnouncementBlockedByRlva : EventHostDeckFeedback()
    data object NotConnected : EventHostDeckFeedback()
    data class PresetSaved(val presetName: String) : EventHostDeckFeedback()
    data class BatchCompleted(val confirmedCount: Int) : EventHostDeckFeedback()
    data class BatchPausedOnFailure(val failedRecipient: String) : EventHostDeckFeedback()
    data object BatchHaltedOnBackground : EventHostDeckFeedback()
}

/** Immutable UI state snapshot exposed by [EventHostDeckController]. */
data class EventHostDeckUiState(
    val activeSession: EventSession? = null,
    val pastSessions: List<EventSession> = emptyList(),
    val currentVenueKey: ParcelVenueKey? = null,
    val currentParcelName: String = "",
    val currentRegionName: String = "",
    val loadedVenuePreset: TipSplitPreset? = null,
    val minDwellMinutes: Int = 0,
    val excludeStaff: Boolean = true,
    val onlyCurrentlyOnParcel: Boolean = true,
    val latestWinner: EventWinnerRecord? = null,
    val isRunningPayoutBatch: Boolean = false,
    val lastFeedback: EventHostDeckFeedback? = null,
) {
    val isEventActive: Boolean
        get() = activeSession?.isActive == true
}

/**
 * Session-scoped controller owned by [ViewerHost] that persists parcel attendance roll-call across
 * UI navigation, manages contest winner draws, aggregates live `EVENTS_AND_TIPS` tip pots, loads
 * and saves venue [TipSplitPreset]s on [ParcelVenueProfileStore], and runs sequential staff tip
 * split payouts.
 */
class EventHostDeckController(
    private val sessionStore: EventSessionStore,
    private val venueProfileStore: ParcelVenueProfileStore,
    private val lindenLedger: LindenLedgerController,
    private val scope: CoroutineScope,
    private val sendLocalChatAction: (String) -> Boolean,
    private val canSendPublicChat: () -> Boolean,
    private val isConnectedProvider: () -> Boolean,
    private val selfAvatarIdProvider: () -> UUID?,
    private val knownNamesProvider: () -> Map<UUID, String>,
    private val paymentNoticesFlowProvider: () -> StateFlow<List<PaymentNotice>>,
    private val submitConfirmedPaymentAction: (
        targetId: UUID,
        targetName: String,
        amount: Int,
        description: String,
    ) -> PaymentSubmissionResult,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val random: Random = SecureRandom(),
    private val confirmationTimeoutMs: Long = EventSplitPayoutRunner.DEFAULT_CONFIRMATION_TIMEOUT_MS,
) {
    private val lock = Any()
    private var activeAccountKey: String = ""
    private var activeGridScope: String = ""
    private var latestNearby: List<NearbyAvatar> = emptyList()
    private var latestLedgerEntries: List<PaymentNotice> = emptyList()
    private var activePayoutJob: Job? = null

    private val _state = MutableStateFlow(EventHostDeckUiState())
    val state: StateFlow<EventHostDeckUiState> = _state.asStateFlow()

    fun bindAccount(
        accountKey: String,
        gridScope: String,
    ) {
        val cleanAccount = accountKey.trim()
        val cleanGrid = gridScope.trim()
        val loadedSessions: List<EventSession>
        synchronized(lock) {
            if (activeAccountKey == cleanAccount && activeGridScope == cleanGrid && cleanAccount.isNotEmpty()) {
                return
            }
            activePayoutJob?.cancel()
            activePayoutJob = null
            activeAccountKey = cleanAccount
            activeGridScope = cleanGrid
            loadedSessions = if (cleanAccount.isNotEmpty()) sessionStore.loadAll(cleanAccount) else emptyList()
            val active = loadedSessions.firstOrNull { it.isActive }
            val past = loadedSessions.filterNot { it.isActive }
            val venueKey = _state.value.currentVenueKey
            val preset = venueKey?.let { loadPresetForVenueLocked(it) }
            _state.value = _state.value.copy(
                activeSession = active,
                pastSessions = past,
                loadedVenuePreset = preset,
                latestWinner = active?.winners?.lastOrNull(),
                isRunningPayoutBatch = false,
                lastFeedback = null,
            )
        }
    }

    fun onParcelChanged(
        gridScope: String,
        regionHandle: Long?,
        regionName: String,
        parcel: ParcelInfo?,
    ) {
        val cleanGrid = gridScope.trim().ifEmpty { activeGridScope }
        val venueKey = parcel?.let { ParcelVenueKey.fromParcel(cleanGrid, regionHandle, it) }
        val parcelName = parcel?.name?.trim().orEmpty()
        val cleanRegion = regionName.trim()
        synchronized(lock) {
            if (cleanGrid.isNotEmpty()) {
                activeGridScope = cleanGrid
            }
            val preset = venueKey?.let { loadPresetForVenueLocked(it) }
            _state.value = _state.value.copy(
                currentVenueKey = venueKey,
                currentParcelName = parcelName,
                currentRegionName = cleanRegion,
                loadedVenuePreset = preset,
            )
        }
    }

    /**
     * Starts a new live event session on the current parcel (or [overrideVenueKey] if supplied),
     * automatically loading any saved [TipSplitPreset] for that [ParcelVenueKey].
     */
    fun startEvent(
        overrideVenueKey: ParcelVenueKey? = null,
        overrideParcelName: String? = null,
        overrideRegionName: String? = null,
    ): EventSession? {
        val now = clockMs()
        val sessionToPersist: EventSession
        val accountKey: String
        synchronized(lock) {
            val current = _state.value
            val venueKey = overrideVenueKey ?: current.currentVenueKey ?: return null
            val parcelName = (overrideParcelName ?: current.currentParcelName).trim()
            val regionName = (overrideRegionName ?: current.currentRegionName).trim()
            val preset = loadPresetForVenueLocked(venueKey)
            val initialAttendees = EventRollCallLogic.applyNearbySnapshot(
                existing = emptyList(),
                nearby = latestNearby,
                nowMs = now,
                selfAvatarId = selfAvatarIdProvider(),
            )
            val baseSession = EventSession(
                id = "evt_${now}_${UUID.randomUUID().toString().take(8)}",
                venueKey = venueKey,
                parcelName = parcelName,
                regionName = regionName,
                startedAtMs = now,
                isActive = true,
                attendees = initialAttendees,
                activePresetName = preset?.name,
                remainderPolicy = preset?.remainderPolicy ?: TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
                updatedAtMs = now,
            )
            val withTips = recomputeTipsAndPayoutsLocked(baseSession, preset)
            val past = if (current.activeSession != null) {
                val endedPrev = current.activeSession.copy(
                    isActive = false,
                    endedAtMs = current.activeSession.endedAtMs ?: now,
                    attendees = EventRollCallLogic.finalizeAllDwell(current.activeSession.attendees, now),
                    updatedAtMs = now,
                )
                listOf(endedPrev) + current.pastSessions.filterNot { it.id == endedPrev.id }
            } else {
                current.pastSessions
            }
            sessionToPersist = withTips
            accountKey = activeAccountKey
            _state.value = current.copy(
                activeSession = withTips,
                pastSessions = past,
                currentVenueKey = venueKey,
                currentParcelName = parcelName,
                currentRegionName = regionName,
                loadedVenuePreset = preset,
                latestWinner = null,
                lastFeedback = null,
            )
        }
        persistSessionAsync(accountKey, sessionToPersist)
        return sessionToPersist
    }

    fun endEvent(): EventSession? {
        val now = clockMs()
        val endedSession: EventSession
        val accountKey: String
        synchronized(lock) {
            val current = _state.value
            val active = current.activeSession ?: return null
            activePayoutJob?.cancel()
            activePayoutJob = null
            endedSession = active.copy(
                isActive = false,
                endedAtMs = now,
                attendees = EventRollCallLogic.finalizeAllDwell(active.attendees, now),
                updatedAtMs = now,
            )
            accountKey = activeAccountKey
            _state.value = current.copy(
                activeSession = endedSession,
                pastSessions = listOf(endedSession) + current.pastSessions.filterNot { it.id == endedSession.id },
                isRunningPayoutBatch = false,
            )
        }
        persistSessionAsync(accountKey, endedSession)
        return endedSession
    }

    /** Updates background parcel roll-call from [ViewerHost.visibleNearby]. */
    fun onNearbyAvatarsChanged(nearby: List<NearbyAvatar>) {
        val now = clockMs()
        var sessionToPersist: EventSession? = null
        val accountKey: String
        synchronized(lock) {
            latestNearby = nearby
            val current = _state.value
            val active = current.activeSession ?: return
            if (!active.isActive) return
            val updatedAttendees = EventRollCallLogic.applyNearbySnapshot(
                existing = active.attendees,
                nearby = nearby,
                nowMs = now,
                selfAvatarId = selfAvatarIdProvider(),
            )
            val changedMembership = updatedAttendees.size != active.attendees.size ||
                updatedAttendees.zip(active.attendees).any { (a, b) ->
                    a.avatarId != b.avatarId || a.currentlyOnParcel != b.currentlyOnParcel || a.displayName != b.displayName
                }
            val updated = active.copy(
                attendees = updatedAttendees,
                updatedAtMs = now,
            )
            _state.value = current.copy(activeSession = updated)
            accountKey = activeAccountKey
            if (changedMembership) {
                sessionToPersist = updated
            }
        }
        sessionToPersist?.let { persistSessionAsync(accountKey, it) }
    }

    /** Recomputes the active event tip pot whenever ledger entries update. */
    fun onLedgerEntriesChanged(entries: List<PaymentNotice>) {
        val now = clockMs()
        var sessionToPersist: EventSession? = null
        val accountKey: String
        synchronized(lock) {
            latestLedgerEntries = entries
            val current = _state.value
            val active = current.activeSession ?: return
            val updated = recomputeTipsAndPayoutsLocked(active, current.loadedVenuePreset)
            if (updated.detectedTipPotLinden != active.detectedTipPotLinden ||
                updated.detectedTipCount != active.detectedTipCount ||
                updated.payouts != active.payouts
            ) {
                val stamped = updated.copy(updatedAtMs = now)
                _state.value = current.copy(activeSession = stamped)
                sessionToPersist = stamped
            }
            accountKey = activeAccountKey
        }
        sessionToPersist?.let { persistSessionAsync(accountKey, it) }
    }

    fun setMinDwellMinutes(minutes: Int) {
        synchronized(lock) {
            _state.value = _state.value.copy(minDwellMinutes = minutes.coerceAtLeast(0))
        }
    }

    fun setExcludeStaff(exclude: Boolean) {
        synchronized(lock) {
            _state.value = _state.value.copy(excludeStaff = exclude)
        }
    }

    fun setOnlyCurrentlyOnParcel(onlyOnParcel: Boolean) {
        synchronized(lock) {
            _state.value = _state.value.copy(onlyCurrentlyOnParcel = onlyOnParcel)
        }
    }

    fun toggleAttendeeStaff(avatarId: String) {
        val now = clockMs()
        val updatedSession: EventSession
        val accountKey: String
        synchronized(lock) {
            val current = _state.value
            val active = current.activeSession ?: return
            val updatedAttendees = active.attendees.map { record ->
                if (record.avatarId == avatarId) record.copy(isStaff = !record.isStaff) else record
            }
            updatedSession = active.copy(attendees = updatedAttendees, updatedAtMs = now)
            accountKey = activeAccountKey
            _state.value = current.copy(activeSession = updatedSession)
        }
        persistSessionAsync(accountKey, updatedSession)
    }

    /** Returns the deterministic eligible pool for the active event session as of [nowMs]. */
    fun eligibleAttendees(
        nowMs: Long = clockMs(),
        excludedAvatarIds: Set<String> = emptySet(),
    ): List<EventAttendeeRecord> {
        val current = _state.value
        val active = current.activeSession ?: return emptyList()
        return EventRollCallLogic.eligiblePool(
            attendees = active.attendees,
            minDwellMinutes = current.minDwellMinutes,
            excludeStaff = current.excludeStaff,
            onlyCurrentlyOnParcel = current.onlyCurrentlyOnParcel,
            excludedAvatarIds = excludedAvatarIds,
            nowMs = nowMs,
        )
    }

    /**
     * Draws a winner from the eligible pool using [SecureRandom]. When [reroll] is true, excludes
     * the most recent winner if other eligible attendees remain.
     */
    fun drawWinner(reroll: Boolean = false): EventWinnerRecord? {
        val now = clockMs()
        val drawn: EventWinnerRecord
        val updatedSession: EventSession
        val accountKey: String
        synchronized(lock) {
            val current = _state.value
            val active = current.activeSession ?: return null
            val excluded = if (reroll && current.latestWinner != null) {
                setOf(current.latestWinner.avatarId)
            } else {
                emptySet()
            }
            val pool = EventRollCallLogic.eligiblePool(
                attendees = active.attendees,
                minDwellMinutes = current.minDwellMinutes,
                excludeStaff = current.excludeStaff,
                onlyCurrentlyOnParcel = current.onlyCurrentlyOnParcel,
                excludedAvatarIds = excluded,
                nowMs = now,
            ).ifEmpty {
                EventRollCallLogic.eligiblePool(
                    attendees = active.attendees,
                    minDwellMinutes = current.minDwellMinutes,
                    excludeStaff = current.excludeStaff,
                    onlyCurrentlyOnParcel = current.onlyCurrentlyOnParcel,
                    excludedAvatarIds = emptySet(),
                    nowMs = now,
                )
            }
            drawn = EventRollCallLogic.drawWinner(pool, nowMs = now, random = random) ?: return null
            updatedSession = active.copy(
                winners = active.winners + drawn,
                updatedAtMs = now,
            )
            accountKey = activeAccountKey
            _state.value = current.copy(
                activeSession = updatedSession,
                latestWinner = drawn,
            )
        }
        persistSessionAsync(accountKey, updatedSession)
        return drawn
    }

    fun announceWinnerInChat(
        winnerId: String,
        message: String,
    ): Boolean {
        if (!isConnectedProvider()) {
            synchronized(lock) {
                _state.value = _state.value.copy(lastFeedback = EventHostDeckFeedback.NotConnected)
            }
            return false
        }
        if (!canSendPublicChat()) {
            synchronized(lock) {
                _state.value = _state.value.copy(lastFeedback = EventHostDeckFeedback.AnnouncementBlockedByRlva)
            }
            return false
        }
        val sent = sendLocalChatAction(message)
        if (!sent) return false
        val now = clockMs()
        var updatedSession: EventSession? = null
        val accountKey: String
        synchronized(lock) {
            val current = _state.value
            val active = current.activeSession
            if (active != null) {
                val updatedWinners = active.winners.map { w ->
                    if (w.id == winnerId) w.copy(announcedInChat = true) else w
                }
                val latest = current.latestWinner?.let { w ->
                    if (w.id == winnerId) w.copy(announcedInChat = true) else w
                }
                val winnerName = updatedWinners.firstOrNull { it.id == winnerId }?.displayName.orEmpty()
                updatedSession = active.copy(winners = updatedWinners, updatedAtMs = now)
                _state.value = current.copy(
                    activeSession = updatedSession,
                    latestWinner = latest,
                    lastFeedback = EventHostDeckFeedback.WinnerAnnounced(winnerName),
                )
            }
            accountKey = activeAccountKey
        }
        updatedSession?.let { persistSessionAsync(accountKey, it) }
        return true
    }

    /** Updates manual tip pot adjustment and recalculates unpaid payout shares. */
    fun setManualTipAdjustment(adjustmentLinden: Int) {
        val now = clockMs()
        val updatedSession: EventSession
        val accountKey: String
        synchronized(lock) {
            val current = _state.value
            val active = current.activeSession ?: return
            val adjusted = active.copy(
                manualTipAdjustmentLinden = adjustmentLinden,
                updatedAtMs = now,
            )
            updatedSession = recomputeTipsAndPayoutsLocked(adjusted, current.loadedVenuePreset)
            accountKey = activeAccountKey
            _state.value = current.copy(activeSession = updatedSession)
        }
        persistSessionAsync(accountKey, updatedSession)
    }

    /**
     * Saves [preset] to [ParcelVenueProfileStore] for the active parcel's [ParcelVenueKey] and
     * applies it to the active event session (preserving any already-confirmed payouts).
     */
    fun saveVenueSplitPreset(preset: TipSplitPreset): Boolean {
        val cleanPreset = preset.sanitized()
        if (!cleanPreset.isValid) return false
        val now = clockMs()
        val updatedSession: EventSession?
        val accountKey: String
        synchronized(lock) {
            val current = _state.value
            val venueKey = current.activeSession?.venueKey ?: current.currentVenueKey ?: return false
            val parcelName = current.activeSession?.parcelName?.ifBlank { current.currentParcelName }
                ?: current.currentParcelName
            val regionName = current.activeSession?.regionName?.ifBlank { current.currentRegionName }
                ?: current.currentRegionName
            val _ = venueProfileStore.saveTipSplitPreset(
                key = venueKey,
                parcelName = parcelName,
                regionName = regionName,
                preset = cleanPreset,
                updatedAtEpochMs = now,
                gridScope = venueKey.gridScope,
            )
            val active = current.activeSession
            updatedSession = if (active != null) {
                recomputeTipsAndPayoutsLocked(
                    session = active.copy(
                        activePresetName = cleanPreset.name,
                        remainderPolicy = cleanPreset.remainderPolicy,
                        updatedAtMs = now,
                    ),
                    preset = cleanPreset,
                )
            } else {
                null
            }
            accountKey = activeAccountKey
            _state.value = current.copy(
                activeSession = updatedSession,
                loadedVenuePreset = cleanPreset,
                lastFeedback = EventHostDeckFeedback.PresetSaved(cleanPreset.name),
            )
        }
        updatedSession?.let { persistSessionAsync(accountKey, it) }
        return true
    }

    /** Evaluates aggregate spend guardrails, balance, RLVa, guest handoff, and recipient verification. */
    fun evaluatePayoutPrecheck(
        balance: Int?,
        payBlockedByRlva: Boolean,
        guestHandoffActive: Boolean,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): EventSplitPayoutPrecheck {
        val active = _state.value.activeSession
        val payouts = active?.payouts.orEmpty()
        return EventSplitPayoutRunner.evaluatePrecheck(
            payouts = payouts,
            ledgerEntries = lindenLedger.ledgerEntries.value,
            guardrailConfig = lindenLedger.spendGuardrails.value,
            balance = balance,
            isConnected = isConnectedProvider(),
            payBlockedByRlva = payBlockedByRlva,
            guestHandoffActive = guestHandoffActive,
            knownNames = knownNamesProvider(),
            nowMs = clockMs(),
            zoneId = zoneId,
        )
    }

    /**
     * Executes sequential payouts for all unpaid (`status != CONFIRMED`) recipients in the active
     * event session. Confirmed recipients are strictly skipped.
     */
    fun launchPayoutBatch(
        onCompleted: (EventSplitBatchResult) -> Unit = {},
    ): Job? {
        val sessionSnapshot: EventSession
        val accountKey: String
        synchronized(lock) {
            if (_state.value.isRunningPayoutBatch) return activePayoutJob
            val active = _state.value.activeSession ?: return null
            if (active.payouts.none { it.status != EventPayoutStatus.CONFIRMED && it.amountLinden > 0 }) {
                return null
            }
            sessionSnapshot = active
            accountKey = activeAccountKey
            _state.value = _state.value.copy(isRunningPayoutBatch = true, lastFeedback = null)
        }
        val job = scope.launch {
            try {
                val result = EventSplitPayoutRunner.runSequentialBatch(
                    eventSessionId = sessionSnapshot.id,
                    payouts = sessionSnapshot.payouts,
                    knownNames = knownNamesProvider(),
                    paymentNoticesFlow = paymentNoticesFlowProvider(),
                    submitPayment = submitConfirmedPaymentAction,
                    tagLedgerEventSession = { noticeId, eventId ->
                        lindenLedger.tagEventSession(accountKey, noticeId, eventId)
                    },
                    onPayoutsUpdated = { updatedPayouts ->
                        val stamped = updateSessionPayoutsLocked(sessionSnapshot.id, updatedPayouts)
                        if (stamped != null) {
                            persistSessionAsync(accountKey, stamped)
                        }
                    },
                    confirmationTimeoutMs = confirmationTimeoutMs,
                    clockMs = clockMs,
                )
                synchronized(lock) {
                    val failedRecipient = result.updatedPayouts
                        .firstOrNull { it.status == EventPayoutStatus.FAILED }
                        ?.recipientName
                    val feedback = when {
                        failedRecipient != null -> EventHostDeckFeedback.BatchPausedOnFailure(failedRecipient)
                        result.confirmedCount > 0 -> EventHostDeckFeedback.BatchCompleted(result.confirmedCount)
                        else -> _state.value.lastFeedback
                    }
                    _state.value = _state.value.copy(
                        isRunningPayoutBatch = false,
                        lastFeedback = feedback,
                    )
                    activePayoutJob = null
                }
                onCompleted(result)
            } catch (e: CancellationException) {
                synchronized(lock) {
                    _state.value = _state.value.copy(
                        isRunningPayoutBatch = false,
                        lastFeedback = EventHostDeckFeedback.BatchHaltedOnBackground,
                    )
                    activePayoutJob = null
                }
                throw e
            }
        }
        synchronized(lock) {
            activePayoutJob = job
        }
        return job
    }

    /** Halts any unsent payouts in an active batch (called on sheet dismiss or backgrounding). */
    fun haltUnsentPayouts() {
        val jobToCancel: Job?
        synchronized(lock) {
            jobToCancel = activePayoutJob
            activePayoutJob = null
            if (_state.value.isRunningPayoutBatch) {
                _state.value = _state.value.copy(
                    isRunningPayoutBatch = false,
                    lastFeedback = EventHostDeckFeedback.BatchHaltedOnBackground,
                )
            }
        }
        jobToCancel?.cancel()
    }

    fun clearFeedback() {
        synchronized(lock) {
            _state.value = _state.value.copy(lastFeedback = null)
        }
    }

    fun clearAccount(accountKey: String) {
        val clean = accountKey.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            if (activeAccountKey == clean) {
                resetLocked()
            }
        }
        val _ = scope.launch(ioDispatcher) {
            sessionStore.clear(clean)
        }
    }

    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            if (activeGridScope == gridCacheKey) {
                resetLocked()
            }
        }
        val _ = scope.launch(ioDispatcher) {
            sessionStore.clearGrid(gridCacheKey)
        }
    }

    fun reset() {
        synchronized(lock) {
            resetLocked()
        }
    }

    private fun resetLocked() {
        activePayoutJob?.cancel()
        activePayoutJob = null
        activeAccountKey = ""
        activeGridScope = ""
        latestNearby = emptyList()
        latestLedgerEntries = emptyList()
        _state.value = EventHostDeckUiState()
    }

    private fun loadPresetForVenueLocked(venueKey: ParcelVenueKey): TipSplitPreset? {
        val profile = venueProfileStore.findMatch(
            gridScope = venueKey.gridScope,
            parcelId = venueKey.normalizedParcelId?.let { runCatching { UUID.fromString(it) }.getOrNull() },
            regionHandle = venueKey.regionHandle,
            parcelLocalId = venueKey.parcelLocalId,
        )
        return profile?.tipSplitPreset?.takeIf { it.isValid }
    }

    private fun recomputeTipsAndPayoutsLocked(
        session: EventSession,
        preset: TipSplitPreset?,
    ): EventSession {
        val rollup = EventTipPotCalculator.computeSessionTips(session, latestLedgerEntries)
        val withTips = session.copy(
            detectedTipPotLinden = rollup.totalLinden,
            detectedTipCount = rollup.tipCount,
        )
        if (preset == null || !preset.isValid) {
            return withTips
        }
        // Preserve already-confirmed payouts intact and recompute shares only when no payout is
        // confirmed yet, or merge unpaid shares cleanly.
        val confirmedByKey = withTips.payouts
            .filter { it.isLockedConfirmed }
            .associateBy { payoutIdentityKey(it.recipientId, it.recipientName, it.role) }

        val computed = EventTipSplitCalculator.computeShares(
            totalPotLinden = withTips.effectiveTipPotLinden,
            recipients = preset.recipients,
            remainderPolicy = preset.remainderPolicy,
        )
        val mergedPayouts = computed.mapIndexed { idx, share ->
            val key = payoutIdentityKey(share.recipient.normalizedRecipientId, share.recipient.name, share.recipient.role)
            val existingConfirmed = confirmedByKey[key]
            if (existingConfirmed != null) {
                existingConfirmed
            } else {
                val existingUnpaid = withTips.payouts.firstOrNull {
                    !it.isLockedConfirmed &&
                        payoutIdentityKey(it.recipientId, it.recipientName, it.role) == key
                }
                EventPayoutItem(
                    id = existingUnpaid?.id ?: "pay_${idx}_${share.recipient.name.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "_")}",
                    recipientName = share.recipient.name,
                    recipientId = share.recipient.normalizedRecipientId,
                    role = share.recipient.role,
                    percentage = share.recipient.percentage,
                    amountLinden = share.amountLinden,
                    status = existingUnpaid?.status?.takeIf { it == EventPayoutStatus.FAILED } ?: EventPayoutStatus.QUEUED,
                    errorMessage = existingUnpaid?.errorMessage,
                )
            }
        }
        return withTips.copy(
            activePresetName = preset.name,
            remainderPolicy = preset.remainderPolicy,
            payouts = mergedPayouts,
        )
    }

    private fun payoutIdentityKey(
        recipientId: String?,
        name: String,
        role: String,
    ): String = ParcelVenueKey.normalizeUuid(recipientId)
        ?: "${name.trim().lowercase(Locale.US)}|${role.trim().lowercase(Locale.US)}"

    private fun updateSessionPayoutsLocked(
        sessionId: String,
        updatedPayouts: List<EventPayoutItem>,
    ): EventSession? = synchronized(lock) {
        val current = _state.value
        val active = current.activeSession
        if (active == null || active.id != sessionId) return null
        val updated = active.copy(
            payouts = updatedPayouts,
            updatedAtMs = clockMs(),
        )
        _state.value = current.copy(activeSession = updated)
        updated
    }

    private fun persistSessionAsync(
        accountKey: String,
        session: EventSession,
    ) {
        if (accountKey.isBlank()) return
        val _ = scope.launch(ioDispatcher) {
            val _ = sessionStore.saveSession(accountKey, session)
        }
    }
}

internal fun ViewerHost.wireEventHostDeckCollectors() {
    eventHostDeck.bindAccount(activeAccountKey(), activeGridCacheKey.value)
    scope.launch {
        visibleNearby.collect { nearby ->
            eventHostDeck.onNearbyAvatarsChanged(nearby)
        }
    }
    scope.launch {
        session.parcel.collect { parcelInfo ->
            val currentRegion = session.region.value
            eventHostDeck.onParcelChanged(
                gridScope = activeGridCacheKey.value,
                regionHandle = currentRegion?.handle,
                regionName = currentRegion?.name.orEmpty(),
                parcel = parcelInfo,
            )
        }
    }
    scope.launch {
        lindenLedger.ledgerEntries.collect { entries ->
            eventHostDeck.onLedgerEntriesChanged(entries)
        }
    }
}
