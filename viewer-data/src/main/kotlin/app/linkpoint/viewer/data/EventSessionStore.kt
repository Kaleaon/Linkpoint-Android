package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Attendance and cumulative dwell record for a single avatar observed on the event parcel.
 */
@Serializable
data class EventAttendeeRecord(
    val avatarId: String,
    val displayName: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val cumulativeDwellMs: Long = 0L,
    val currentlyOnParcel: Boolean = true,
    val isStaff: Boolean = false,
) {
    val avatarUuid: UUID?
        get() = runCatching { UUID.fromString(avatarId) }.getOrNull()

    /** Computes live cumulative dwell duration as of [nowMs] without mutating the record. */
    fun liveDwellMs(nowMs: Long): Long {
        val activeSegment = if (currentlyOnParcel) (nowMs - lastSeenMs).coerceAtLeast(0L) else 0L
        return (cumulativeDwellMs + activeSegment).coerceAtLeast(0L)
    }
}

/**
 * Giveaway or contest winner drawn during an [EventSession].
 */
@Serializable
data class EventWinnerRecord(
    val id: String,
    val avatarId: String,
    val displayName: String,
    val drawnAtMs: Long,
    val dwellMsAtDraw: Long,
    val announcedInChat: Boolean = false,
    val prizeAmountLinden: Int? = null,
    val prizePaid: Boolean = false,
) {
    val avatarUuid: UUID?
        get() = runCatching { UUID.fromString(avatarId) }.getOrNull()
}

/** Lifecycle status of an individual recipient payout inside a tip-split batch. */
@Serializable
enum class EventPayoutStatus {
    QUEUED,
    SENDING,
    CONFIRMED,
    FAILED,
}

/**
 * One recipient's share and payout confirmation state inside an [EventSession] tip split.
 *
 * Once [status] transitions to [EventPayoutStatus.CONFIRMED], the payout is locked and must never
 * be re-submitted on retry.
 */
@Serializable
data class EventPayoutItem(
    val id: String,
    val recipientName: String,
    val recipientId: String? = null,
    val role: String = "",
    val percentage: Int,
    val amountLinden: Int,
    val status: EventPayoutStatus = EventPayoutStatus.QUEUED,
    val ledgerRecordKey: String? = null,
    val sessionNoticeId: Long? = null,
    val errorMessage: String? = null,
    val confirmedAtMs: Long? = null,
) {
    val normalizedRecipientId: String?
        get() = ParcelVenueKey.normalizeUuid(recipientId)

    val recipientUuid: UUID?
        get() = normalizedRecipientId?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    val isLockedConfirmed: Boolean
        get() = status == EventPayoutStatus.CONFIRMED
}

/**
 * Persisted event hosting session tied to a [ParcelVenueKey], tracking parcel attendance roll-call,
 * contest winners, collected tip pot, and sequential staff split payouts.
 */
@Serializable
data class EventSession(
    val id: String,
    val venueKey: ParcelVenueKey,
    val parcelName: String,
    val regionName: String = "",
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val isActive: Boolean = true,
    val attendees: List<EventAttendeeRecord> = emptyList(),
    val winners: List<EventWinnerRecord> = emptyList(),
    val detectedTipPotLinden: Int = 0,
    val detectedTipCount: Int = 0,
    val manualTipAdjustmentLinden: Int = 0,
    val activePresetName: String? = null,
    val remainderPolicy: TipSplitRemainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
    val payouts: List<EventPayoutItem> = emptyList(),
    val updatedAtMs: Long = startedAtMs,
) {
    /** Total distributable tip pot including any manual adjustment (never negative). */
    val effectiveTipPotLinden: Int
        get() = (detectedTipPotLinden.toLong() + manualTipAdjustmentLinden.toLong())
            .coerceIn(0L, Int.MAX_VALUE.toLong())
            .toInt()

    /** Total L$ still unpaid across non-confirmed payout items. */
    val remainingPayoutLinden: Int
        get() = payouts
            .filter { it.status != EventPayoutStatus.CONFIRMED }
            .sumOf { it.amountLinden.coerceAtLeast(0).toLong() }
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()

    /** Total L$ already confirmed and locked in this event session. */
    val confirmedPayoutLinden: Int
        get() = payouts
            .filter { it.status == EventPayoutStatus.CONFIRMED }
            .sumOf { it.amountLinden.coerceAtLeast(0).toLong() }
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()

    val activeGuestCount: Int
        get() = attendees.count { it.currentlyOnParcel }

    val totalVisitorCount: Int
        get() = attendees.size
}

/** Deterministic integer L$ share computed for one [TipSplitRecipient]. */
data class ComputedTipShare(
    val recipient: TipSplitRecipient,
    val amountLinden: Int,
    val receivedRemainder: Boolean,
)

/**
 * Pure, deterministic integer L$ tip-split calculator with explicit remainder assignment so split
 * totals always match the selected pot down to the exact L$.
 */
object EventTipSplitCalculator {
    /**
     * Computes integer L$ payout shares for [recipients] against [totalPotLinden].
     *
     * Returns an empty list if [recipients] is empty or their percentages do not sum to 100.
     */
    fun computeShares(
        totalPotLinden: Int,
        recipients: List<TipSplitRecipient>,
        remainderPolicy: TipSplitRemainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
    ): List<ComputedTipShare> {
        if (recipients.isEmpty()) return emptyList()
        if (recipients.any { it.percentage < 0 || it.percentage > 100 }) return emptyList()
        if (recipients.sumOf { it.percentage } != 100) return emptyList()
        val safePot = totalPotLinden.coerceAtLeast(0)
        val baseAmounts = IntArray(recipients.size)
        var baseSum = 0L
        for (i in recipients.indices) {
            val share = (safePot.toLong() * recipients[i].percentage.toLong() / 100L).toInt()
            baseAmounts[i] = share
            baseSum += share.toLong()
        }
        val remainder = (safePot.toLong() - baseSum).toInt().coerceAtLeast(0)
        val remainderIndex = if (remainder > 0) {
            resolveRemainderIndex(recipients, remainderPolicy)
        } else {
            -1
        }
        return recipients.mapIndexed { index, recipient ->
            val extra = if (index == remainderIndex) remainder else 0
            ComputedTipShare(
                recipient = recipient,
                amountLinden = baseAmounts[index] + extra,
                receivedRemainder = extra > 0,
            )
        }
    }

    /** Resolves which recipient index receives any integer-division remainder L$. */
    fun resolveRemainderIndex(
        recipients: List<TipSplitRecipient>,
        policy: TipSplitRemainderPolicy,
    ): Int {
        if (recipients.isEmpty()) return -1
        return when (policy) {
            TipSplitRemainderPolicy.FIRST_RECIPIENT -> 0

            TipSplitRemainderPolicy.HOST -> {
                val hostIdx = recipients.indexOfFirst { it.role.trim().equals("host", ignoreCase = true) }
                if (hostIdx >= 0) hostIdx else primaryRecipientIndex(recipients)
            }

            TipSplitRemainderPolicy.PRIMARY_RECIPIENT -> primaryRecipientIndex(recipients)
        }
    }

    private fun primaryRecipientIndex(recipients: List<TipSplitRecipient>): Int {
        var bestIdx = 0
        var bestPct = recipients[0].percentage
        for (i in 1 until recipients.size) {
            if (recipients[i].percentage > bestPct) {
                bestPct = recipients[i].percentage
                bestIdx = i
            }
        }
        return bestIdx
    }
}

/**
 * Exports a post-event [EventSession] recap (attendance, winners, tips, and payout receipts) as
 * shareable plain text or RFC-4180 CSV with spreadsheet formula-injection neutralization.
 */
object EventRecapExporter {
    const val CSV_HEADER: String =
        "section,timestamp,name,role_or_id,percentage,amount_linden,status,detail"

    private val timeFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

    fun formatPlainText(
        session: EventSession,
        nowMs: Long = session.endedAtMs ?: System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        val venueLabel = session.parcelName.ifBlank { session.regionName.ifBlank { "Event Parcel" } }
        val startStr = Instant.ofEpochMilli(session.startedAtMs).atZone(zoneId).format(timeFmt)
        val endMs = session.endedAtMs ?: nowMs
        val durationSec = ((endMs - session.startedAtMs).coerceAtLeast(0L)) / 1_000L
        val hours = durationSec / 3600L
        val mins = (durationSec % 3600L) / 60L
        val secs = durationSec % 60L
        appendLine("Event Recap — $venueLabel")
        if (session.regionName.isNotBlank()) {
            appendLine("Region: ${session.regionName}")
        }
        appendLine("Started: $startStr")
        appendLine(String.format(Locale.US, "Duration: %02d:%02d:%02d", hours, mins, secs))
        appendLine("Attendance: ${session.totalVisitorCount} total visitors (${session.activeGuestCount} on parcel)")
        appendLine(
            "Tips Collected: L$ ${session.effectiveTipPotLinden} " +
                "(${session.detectedTipCount} detected tips, manual adj L$ ${session.manualTipAdjustmentLinden})",
        )
        if (session.winners.isNotEmpty()) {
            appendLine()
            appendLine("Winners (${session.winners.size}):")
            for (winner in session.winners) {
                val dwellMin = winner.dwellMsAtDraw / 60_000L
                val prizeNote = winner.prizeAmountLinden?.let { " · Prize L$ $it" }.orEmpty()
                appendLine("- ${winner.displayName} (${dwellMin}m dwell)$prizeNote")
            }
        }
        if (session.payouts.isNotEmpty()) {
            appendLine()
            appendLine("Tip Split Payouts:")
            for (payout in session.payouts) {
                val rolePart = payout.role.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
                val receiptPart = payout.ledgerRecordKey?.let { " [ref $it]" }.orEmpty()
                appendLine(
                    "- ${payout.recipientName} ($rolePart${payout.percentage}%): " +
                        "L$ ${payout.amountLinden} — ${payout.status.name}$receiptPart",
                )
            }
        }
    }.trimEnd()

    fun formatCsv(
        session: EventSession,
        nowMs: Long = session.endedAtMs ?: System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        appendLine(CSV_HEADER)
        val startStr = Instant.ofEpochMilli(session.startedAtMs).atZone(zoneId).format(timeFmt)
        appendLine(
            csvRow(
                "SUMMARY",
                startStr,
                session.parcelName.ifBlank { session.regionName },
                session.venueKey.stableId.orEmpty(),
                "100",
                session.effectiveTipPotLinden.toString(),
                if (session.isActive) "ACTIVE" else "ENDED",
                "visitors=${session.totalVisitorCount};on_parcel=${session.activeGuestCount};tips=${session.detectedTipCount}",
            ),
        )
        for (attendee in session.attendees) {
            val dwellMin = attendee.liveDwellMs(session.endedAtMs ?: nowMs) / 60_000L
            val firstSeen = Instant.ofEpochMilli(attendee.firstSeenMs).atZone(zoneId).format(timeFmt)
            appendLine(
                csvRow(
                    "ATTENDEE",
                    firstSeen,
                    attendee.displayName,
                    attendee.avatarId,
                    "",
                    "",
                    if (attendee.isStaff) "STAFF" else "GUEST",
                    "dwell_min=$dwellMin;on_parcel=${attendee.currentlyOnParcel}",
                ),
            )
        }
        for (winner in session.winners) {
            val drawnAt = Instant.ofEpochMilli(winner.drawnAtMs).atZone(zoneId).format(timeFmt)
            val dwellMin = winner.dwellMsAtDraw / 60_000L
            appendLine(
                csvRow(
                    "WINNER",
                    drawnAt,
                    winner.displayName,
                    winner.avatarId,
                    "",
                    winner.prizeAmountLinden?.toString().orEmpty(),
                    if (winner.prizePaid) "PAID" else "DRAWN",
                    "dwell_min=$dwellMin;announced=${winner.announcedInChat}",
                ),
            )
        }
        for (payout in session.payouts) {
            val ts = payout.confirmedAtMs ?: session.updatedAtMs
            val tsStr = Instant.ofEpochMilli(ts).atZone(zoneId).format(timeFmt)
            appendLine(
                csvRow(
                    "PAYOUT",
                    tsStr,
                    payout.recipientName,
                    payout.role,
                    payout.percentage.toString(),
                    payout.amountLinden.toString(),
                    payout.status.name,
                    payout.ledgerRecordKey ?: payout.errorMessage.orEmpty(),
                ),
            )
        }
    }

    private fun csvRow(vararg cells: String): String = cells.joinToString(",") { csvCell(it) }

    private fun isFormulaPrefix(value: String): Boolean {
        if (value.startsWith('\t')) return true
        val firstNonWhitespace = value.firstOrNull { !it.isWhitespace() } ?: return false
        return firstNonWhitespace == '=' ||
            firstNonWhitespace == '+' ||
            firstNonWhitespace == '-' ||
            firstNonWhitespace == '@'
    }

    private fun csvCell(raw: String): String {
        val cleaned = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        val safe = if (isFormulaPrefix(cleaned)) "'$cleaned" else cleaned
        val needsQuote = safe.contains(',') || safe.contains('"') || safe.contains('\n')
        return if (needsQuote) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }
}

@Serializable
private data class EventSessionEnvelope(
    val version: Int = CURRENT_VERSION,
    val sessions: List<EventSession> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION: Int = 1
    }
}

/**
 * App-private, per-grid and per-account persistence store for [EventSession] history
 * (`filesDir/event_sessions/<gridCacheKey>/<accountHash>/sessions.json`), matching the canonical
 * isolation model of [LindenLedgerStore].
 */
class EventSessionStore(
    private val rootDir: File,
    maxSessionsPerAccount: Int = DEFAULT_MAX_SESSIONS_PER_ACCOUNT,
) {
    private val effectiveMaxSessions: Int = maxSessionsPerAccount.coerceAtLeast(1)
    private val lock = Any()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    fun loadAll(accountKey: String): List<EventSession> = synchronized(lock) {
        val accountDir = dirForAccount(accountKey) ?: return emptyList()
        loadAllLocked(accountDir)
    }

    fun saveSession(
        accountKey: String,
        session: EventSession,
    ): List<EventSession> = synchronized(lock) {
        val accountDir = dirForAccount(accountKey) ?: return emptyList()
        val existing = loadAllLocked(accountDir).toMutableList()
        val idx = existing.indexOfFirst { it.id == session.id }
        if (idx >= 0) {
            existing[idx] = session
        } else {
            existing.add(session)
        }
        val ordered = existing
            .sortedByDescending { it.startedAtMs }
            .take(effectiveMaxSessions)
        writeAllLocked(accountDir, ordered)
        ordered
    }

    fun deleteSession(
        accountKey: String,
        sessionId: String,
    ): List<EventSession> = synchronized(lock) {
        val accountDir = dirForAccount(accountKey) ?: return emptyList()
        val remaining = loadAllLocked(accountDir).filterNot { it.id == sessionId }
        if (remaining.isEmpty()) {
            val _ = AccountGridStorageHelper.clearAccountDir(rootDir, accountDir, pruneEmptyParents = true)
            emptyList()
        } else {
            writeAllLocked(accountDir, remaining)
            remaining
        }
    }

    fun clear(accountKey: String) {
        synchronized(lock) {
            val accountDir = dirForAccount(accountKey) ?: return
            val _ = AccountGridStorageHelper.clearAccountDir(rootDir, accountDir, pruneEmptyParents = true)
        }
    }

    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(rootDir, gridCacheKey, rejectBlank = true)
        }
    }

    fun totalBytesOnDisk(): Long = synchronized(lock) {
        AccountGridStorageHelper.directoryBytes(rootDir)
    }

    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = rootDir,
                bytesToFree = bytesToFree,
            )
        }
    }

    fun dirForAccount(accountKey: String): File? = AccountGridStorageHelper.resolveAccountKey(rootDir, accountKey)?.dir

    private fun sessionsFile(accountDir: File): File = File(accountDir, SESSIONS_FILENAME)

    private fun loadAllLocked(accountDir: File): List<EventSession> {
        val file = sessionsFile(accountDir)
        if (!file.isFile) return emptyList()
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val envelope = runCatching {
            json.decodeFromString(EventSessionEnvelope.serializer(), raw)
        }.getOrNull() ?: return emptyList()
        return envelope.sessions
            .sortedByDescending { it.startedAtMs }
            .take(effectiveMaxSessions)
    }

    private fun writeAllLocked(
        accountDir: File,
        sessions: List<EventSession>,
    ) {
        val encoded = json.encodeToString(
            EventSessionEnvelope.serializer(),
            EventSessionEnvelope(sessions = sessions),
        )
        val _ = AccountGridStorageHelper.writeAtomically(
            target = sessionsFile(accountDir),
            bytes = encoded.toByteArray(Charsets.UTF_8),
            fallbackToDirectWrite = true,
        )
    }

    companion object {
        const val DEFAULT_MAX_SESSIONS_PER_ACCOUNT: Int = 50
        internal const val SESSIONS_FILENAME: String = "sessions.json"
    }
}
