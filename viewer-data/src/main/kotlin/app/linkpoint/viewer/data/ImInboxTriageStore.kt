package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** Preset snooze durations offered in the IM inbox snooze sheet. */
enum class ImSnoozePreset(val wireKey: String) {
    ONE_HOUR("1h"),
    THREE_HOURS("3h"),
    TONIGHT("tonight"),
    TOMORROW("tomorrow"),
    ;

    companion object {
        fun fromWireKey(raw: String?): ImSnoozePreset = entries.firstOrNull { it.wireKey.equals(raw?.trim(), ignoreCase = true) } ?: ONE_HOUR
    }
}

/**
 * Computes the local wake-up epoch millisecond timestamp for [preset] relative to [nowMs] in [zoneId].
 *
 * - [ImSnoozePreset.ONE_HOUR]: `nowMs + 1 hour`
 * - [ImSnoozePreset.THREE_HOURS]: `nowMs + 3 hours`
 * - [ImSnoozePreset.TONIGHT]: today at 18:00 local time if at least 15 minutes in the future;
 *   otherwise today at 21:00 if at least 15 minutes in the future; otherwise tomorrow at 18:00.
 * - [ImSnoozePreset.TOMORROW]: tomorrow at 09:00 local time.
 */
fun computeImSnoozeUntilMs(
    preset: ImSnoozePreset,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Long = when (preset) {
    ImSnoozePreset.ONE_HOUR -> nowMs + 60L * 60_000L

    ImSnoozePreset.THREE_HOURS -> nowMs + 3L * 60L * 60_000L

    ImSnoozePreset.TONIGHT -> {
        val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val minLeadMs = 15L * 60_000L
        val sixPmToday = nowZoned.toLocalDate().atTime(18, 0).atZone(zoneId).toInstant().toEpochMilli()
        val ninePmToday = nowZoned.toLocalDate().atTime(21, 0).atZone(zoneId).toInstant().toEpochMilli()
        val sixPmTomorrow = nowZoned.toLocalDate().plusDays(1).atTime(18, 0).atZone(zoneId).toInstant().toEpochMilli()
        when {
            sixPmToday >= nowMs + minLeadMs -> sixPmToday
            ninePmToday >= nowMs + minLeadMs -> ninePmToday
            else -> sixPmTomorrow
        }
    }

    ImSnoozePreset.TOMORROW -> {
        val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        nowZoned.toLocalDate().plusDays(1).atTime(9, 0).atZone(zoneId).toInstant().toEpochMilli()
    }
}

/** Active or pending snooze reminder for a 1-to-1 IM thread. */
data class ImThreadSnooze(
    val peerId: UUID,
    val peerName: String,
    val preview: String,
    val snoozeUntilMs: Long,
    val snoozedAtMs: Long,
    val deliveredAtMs: Long = 0L,
    val accountScope: String = "",
) {
    fun isActiveAt(nowMs: Long): Boolean = snoozeUntilMs > nowMs

    fun sanitized(): ImThreadSnooze = copy(
        peerName = peerName.trim().take(MAX_NAME_LEN),
        preview = preview.trim().replace('\n', ' ').take(MAX_PREVIEW_LEN),
        accountScope = accountScope.trim(),
    )

    companion object {
        const val MAX_NAME_LEN = 120
        const val MAX_PREVIEW_LEN = 240
    }
}

/** Saved bookmark for an individual chat message (with optional SLURL and jump-to-thread metadata). */
data class ImMessageBookmark(
    val id: String,
    val peerId: UUID?,
    val peerName: String,
    val senderId: UUID?,
    val senderName: String,
    val bodyText: String,
    val timestampMs: Long,
    val savedAtMs: Long,
    val slurl: String? = null,
    val isOutgoing: Boolean = false,
) {
    fun sanitized(): ImMessageBookmark = copy(
        id = id.trim().ifEmpty { computeId(peerId, senderId, timestampMs, bodyText) },
        peerName = peerName.trim().take(MAX_NAME_LEN),
        senderName = senderName.trim().take(MAX_NAME_LEN),
        bodyText = bodyText.trim().take(MAX_BODY_LEN),
        slurl = slurl?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SLURL_LEN),
    )

    companion object {
        const val MAX_NAME_LEN = 120
        const val MAX_BODY_LEN = 2_000
        const val MAX_SLURL_LEN = 512

        /**
         * Produces a deterministic, restart-stable bookmark ID from message identity fields so
         * reopening `ChatMessageActionSheet` recognizes already-bookmarked messages across sessions.
         */
        fun computeId(
            peerId: UUID?,
            senderId: UUID?,
            timestampMs: Long,
            bodyText: String,
        ): String {
            val payload = "${peerId?.toString().orEmpty()}|${senderId?.toString().orEmpty()}|$timestampMs|${bodyText.trim()}"
            val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(32)
            for (i in 0 until 16) {
                val b = digest[i].toInt() and 0xFF
                sb.append(HEX_CHARS[b ushr 4]).append(HEX_CHARS[b and 0x0F])
            }
            return sb.toString()
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}

/** Immutable snapshot of an account's IM inbox triage state (pins, snoozes, and message bookmarks). */
data class ImInboxTriageSnapshot(
    val pinnedThreads: Map<UUID, Long> = emptyMap(),
    val snoozedThreads: Map<UUID, ImThreadSnooze> = emptyMap(),
    val bookmarks: List<ImMessageBookmark> = emptyList(),
) {
    val isEmpty: Boolean
        get() = pinnedThreads.isEmpty() && snoozedThreads.isEmpty() && bookmarks.isEmpty()

    fun isPinned(peerId: UUID): Boolean = peerId in pinnedThreads

    fun activeSnoozeFor(peerId: UUID, nowMs: Long): ImThreadSnooze? = snoozedThreads[peerId]?.takeIf { it.isActiveAt(nowMs) }

    fun activeSnoozes(nowMs: Long): Map<UUID, ImThreadSnooze> = snoozedThreads.filterValues { it.isActiveAt(nowMs) }

    fun isBookmarked(bookmarkId: String): Boolean = bookmarks.any { it.id == bookmarkId }

    companion object {
        val EMPTY = ImInboxTriageSnapshot()
    }
}

/**
 * Dependency-free pipe-delimited codec for persisting [ImInboxTriageSnapshot] in
 * `<rootDir>/<sanitizedAccountScope>/im_inbox_triage.tsv`.
 */
object ImInboxTriageCodec {
    private const val HEADER_V1 = "v1"
    private const val TAG_PIN = "P"
    private const val TAG_SNOOZE = "S"
    private const val TAG_BOOKMARK = "B"

    private fun esc(s: String): String = s.replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace("\r", "")
        .replace("\n", "\\n")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    'n' -> sb.append('\n')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun parseNonZeroUuid(raw: String): UUID? = runCatching { UUID.fromString(raw.trim()) }.getOrNull()
        ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }

    fun encode(snapshot: ImInboxTriageSnapshot): String {
        val estimated = (snapshot.pinnedThreads.size * 48) +
            (snapshot.snoozedThreads.size * 128) +
            (snapshot.bookmarks.size * 180) + 16
        val sb = StringBuilder(estimated)
        sb.append(HEADER_V1).append('\n')
        for ((peerId, pinnedAtMs) in snapshot.pinnedThreads) {
            if (peerId.mostSignificantBits == 0L && peerId.leastSignificantBits == 0L) continue
            sb.append(TAG_PIN).append('|')
                .append(peerId).append('|')
                .append(pinnedAtMs)
                .append('\n')
        }
        for ((_, rawSnooze) in snapshot.snoozedThreads) {
            val snooze = rawSnooze.sanitized()
            if (snooze.peerId.mostSignificantBits == 0L && snooze.peerId.leastSignificantBits == 0L) continue
            sb.append(TAG_SNOOZE).append('|')
                .append(snooze.peerId).append('|')
                .append(esc(snooze.peerName)).append('|')
                .append(esc(snooze.preview)).append('|')
                .append(snooze.snoozeUntilMs).append('|')
                .append(snooze.snoozedAtMs).append('|')
                .append(snooze.deliveredAtMs)
                .append('\n')
        }
        for (rawBookmark in snapshot.bookmarks) {
            val bookmark = rawBookmark.sanitized()
            if (bookmark.bodyText.isEmpty()) continue
            sb.append(TAG_BOOKMARK).append('|')
                .append(esc(bookmark.id)).append('|')
                .append(bookmark.peerId?.toString().orEmpty()).append('|')
                .append(esc(bookmark.peerName)).append('|')
                .append(bookmark.senderId?.toString().orEmpty()).append('|')
                .append(esc(bookmark.senderName)).append('|')
                .append(esc(bookmark.bodyText)).append('|')
                .append(bookmark.timestampMs).append('|')
                .append(bookmark.savedAtMs).append('|')
                .append(esc(bookmark.slurl.orEmpty())).append('|')
                .append(if (bookmark.isOutgoing) "1" else "0")
                .append('\n')
        }
        return sb.toString()
    }

    fun decode(raw: String?, accountScope: String = ""): ImInboxTriageSnapshot {
        if (raw.isNullOrBlank()) return ImInboxTriageSnapshot.EMPTY
        val pinned = LinkedHashMap<UUID, Long>()
        val snoozed = LinkedHashMap<UUID, ImThreadSnooze>()
        val bookmarks = ArrayList<ImMessageBookmark>()
        val seenBookmarkIds = HashSet<String>()
        for (line in raw.lineSequence()) {
            if (line.isBlank() || line == HEADER_V1) continue
            val parts = line.split('|')
            if (parts.isEmpty()) continue
            when (parts[0]) {
                TAG_PIN -> {
                    if (parts.size < 3) continue
                    val peerId = parseNonZeroUuid(parts[1]) ?: continue
                    val pinnedAtMs = parts[2].trim().toLongOrNull() ?: 0L
                    pinned[peerId] = pinnedAtMs
                }

                TAG_SNOOZE -> {
                    if (parts.size < 7) continue
                    val peerId = parseNonZeroUuid(parts[1]) ?: continue
                    val peerName = unesc(parts[2]).trim()
                    val preview = unesc(parts[3]).trim()
                    val snoozeUntilMs = parts[4].trim().toLongOrNull() ?: continue
                    val snoozedAtMs = parts[5].trim().toLongOrNull() ?: 0L
                    val deliveredAtMs = parts[6].trim().toLongOrNull() ?: 0L
                    snoozed[peerId] = ImThreadSnooze(
                        peerId = peerId,
                        peerName = peerName,
                        preview = preview,
                        snoozeUntilMs = snoozeUntilMs,
                        snoozedAtMs = snoozedAtMs,
                        deliveredAtMs = deliveredAtMs,
                        accountScope = accountScope,
                    ).sanitized()
                }

                TAG_BOOKMARK -> {
                    if (parts.size < 11) continue
                    val id = unesc(parts[1]).trim()
                    if (id.isEmpty() || !seenBookmarkIds.add(id)) continue
                    val peerId = parseNonZeroUuid(parts[2])
                    val peerName = unesc(parts[3]).trim()
                    val senderId = parseNonZeroUuid(parts[4])
                    val senderName = unesc(parts[5]).trim()
                    val bodyText = unesc(parts[6]).trim()
                    if (bodyText.isEmpty()) continue
                    val timestampMs = parts[7].trim().toLongOrNull() ?: 0L
                    val savedAtMs = parts[8].trim().toLongOrNull() ?: timestampMs
                    val slurl = unesc(parts[9]).trim().takeIf { it.isNotEmpty() }
                    val isOutgoing = parts[10].trim() == "1"
                    bookmarks += ImMessageBookmark(
                        id = id,
                        peerId = peerId,
                        peerName = peerName,
                        senderId = senderId,
                        senderName = senderName,
                        bodyText = bodyText,
                        timestampMs = timestampMs,
                        savedAtMs = savedAtMs,
                        slurl = slurl,
                        isOutgoing = isOutgoing,
                    ).sanitized()
                }
            }
        }
        bookmarks.sortByDescending { it.savedAtMs }
        return ImInboxTriageSnapshot(
            pinnedThreads = pinned,
            snoozedThreads = snoozed,
            bookmarks = bookmarks,
        )
    }
}

/**
 * Per-account persistent local store for IM inbox pins, snoozed threads, and message bookmarks.
 *
 * Disk layout (matching [SpatialPinStore]):
 * - `<rootDir>/<sanitizedAccountScope>/im_inbox_triage.tsv`
 *
 * Every read, write, and cleanup operation is scoped by a canonical account key produced via
 * [Prefs.canonicalAccountScope], guaranteeing strict multi-account and multi-grid isolation.
 * Never touches or deletes [ChatLogStore] history.
 */
class ImInboxTriageStore(
    private val rootDir: File,
    maxBookmarksPerAccount: Int = DEFAULT_MAX_BOOKMARKS_PER_ACCOUNT,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val lock = Any()
    private val _revision = MutableStateFlow(0L)

    /** Monotonically incremented whenever any account's triage state changes on disk. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var effectiveMaxBookmarksPerAccount: Int = maxBookmarksPerAccount.coerceAtLeast(1)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxBookmarksPerAccount: Int get() = effectiveMaxBookmarksPerAccount
    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    /**
     * Updates the per-account bookmark cap and global byte cap in place, immediately enforcing
     * the global byte cap across persisted account directories.
     */
    fun updateLimits(
        maxBookmarksPerAccount: Int = effectiveMaxBookmarksPerAccount,
        maxTotalBytes: Long = effectiveMaxTotalBytes,
    ) {
        val reclaimed = synchronized(lock) {
            effectiveMaxBookmarksPerAccount = maxBookmarksPerAccount.coerceAtLeast(1)
            effectiveMaxTotalBytes = maxTotalBytes.coerceAtLeast(0L)
            AccountGridStorageHelper.enforceGlobalByteCap(
                rootDir = rootDir,
                maxTotalBytes = effectiveMaxTotalBytes,
                allowProtectedEviction = true,
                includeRootLevelFiles = true,
            )
        }
        if (reclaimed.filesRemoved > 0) {
            _revision.value += 1L
        }
    }

    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun indexFile(accountScope: String): File = File(accountDirectory(accountScope), INDEX_FILE_NAME)

    fun load(accountScope: String): ImInboxTriageSnapshot {
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            readSnapshotLocked(File(rootDir, scope), scope)
        }
    }

    fun setPinned(
        accountScope: String,
        peerId: UUID,
        pinned: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): ImInboxTriageSnapshot = updateAccountLocked(accountScope) { current ->
        val nextPins = if (pinned) {
            current.pinnedThreads + (peerId to (current.pinnedThreads[peerId] ?: nowMs))
        } else {
            current.pinnedThreads - peerId
        }
        current.copy(pinnedThreads = nextPins)
    }

    fun snoozeThread(
        accountScope: String,
        snooze: ImThreadSnooze,
    ): ImInboxTriageSnapshot {
        val scope = sanitizeScope(accountScope)
        val clean = snooze.copy(accountScope = scope).sanitized()
        return updateAccountLocked(scope) { current ->
            current.copy(snoozedThreads = current.snoozedThreads + (clean.peerId to clean))
        }
    }

    fun unsnoozeThread(
        accountScope: String,
        peerId: UUID,
    ): ImInboxTriageSnapshot = updateAccountLocked(accountScope) { current ->
        if (peerId !in current.snoozedThreads) {
            current
        } else {
            current.copy(snoozedThreads = current.snoozedThreads - peerId)
        }
    }

    fun markSnoozeDelivered(
        accountScope: String,
        peerId: UUID,
        deliveredAtMs: Long = System.currentTimeMillis(),
    ): ImInboxTriageSnapshot = updateAccountLocked(accountScope) { current ->
        val existing = current.snoozedThreads[peerId] ?: return@updateAccountLocked current
        val updated = existing.copy(deliveredAtMs = deliveredAtMs)
        current.copy(snoozedThreads = current.snoozedThreads + (peerId to updated))
    }

    /** Removes snoozes whose deadline has passed (`snoozeUntilMs <= nowMs`). */
    fun pruneExpiredSnoozes(
        accountScope: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ImInboxTriageSnapshot = updateAccountLocked(accountScope) { current ->
        val kept = current.snoozedThreads.filterValues { it.snoozeUntilMs > nowMs }
        if (kept.size == current.snoozedThreads.size) current else current.copy(snoozedThreads = kept)
    }

    /**
     * Toggles [bookmark] in [accountScope]. Returns the updated snapshot and `true` if saved or
     * `false` if removed.
     */
    fun toggleBookmark(
        accountScope: String,
        bookmark: ImMessageBookmark,
    ): Pair<ImInboxTriageSnapshot, Boolean> {
        val clean = bookmark.sanitized()
        var nowSaved = false
        val updated = updateAccountLocked(accountScope) { current ->
            val exists = current.bookmarks.any { it.id == clean.id }
            if (exists) {
                nowSaved = false
                current.copy(bookmarks = current.bookmarks.filterNot { it.id == clean.id })
            } else {
                nowSaved = true
                val merged = (listOf(clean) + current.bookmarks.filterNot { it.id == clean.id })
                    .sortedByDescending { it.savedAtMs }
                    .take(effectiveMaxBookmarksPerAccount)
                current.copy(bookmarks = merged)
            }
        }
        return updated to nowSaved
    }

    fun removeBookmark(
        accountScope: String,
        bookmarkId: String,
    ): ImInboxTriageSnapshot = updateAccountLocked(accountScope) { current ->
        val filtered = current.bookmarks.filterNot { it.id == bookmarkId }
        if (filtered.size == current.bookmarks.size) current else current.copy(bookmarks = filtered)
    }

    /**
     * Scans all persisted account scopes under [rootDir] and returns all snoozes (active or overdue
     * undelivered) for alarm rescheduling after device boot or app update.
     */
    fun loadAllPendingSnoozes(): List<ImThreadSnooze> = synchronized(lock) {
        val dirs = rootDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        val result = ArrayList<ImThreadSnooze>()
        for (dir in dirs) {
            val snapshot = readSnapshotLocked(dir, dir.name)
            for (snooze in snapshot.snoozedThreads.values) {
                result += snooze.copy(accountScope = dir.name)
            }
        }
        result.sortBy { it.snoozeUntilMs }
        result
    }

    fun hasFutureSnoozes(nowMs: Long = System.currentTimeMillis()): Boolean = loadAllPendingSnoozes().any { it.snoozeUntilMs > nowMs }

    fun clearAccount(accountScope: String): Boolean {
        val scope = sanitizeScope(accountScope)
        val deleted = synchronized(lock) {
            AccountGridStorageHelper.clearAccountDir(rootDir, File(rootDir, scope))
        }
        if (deleted) {
            _revision.value += 1L
        }
        return deleted
    }

    fun clearGrid(gridScope: String): Int {
        if (gridScope.isBlank()) return 0
        val deleted = synchronized(lock) {
            AccountGridStorageHelper.clearFlatGridDirs(
                rootDir = rootDir,
                gridKey = gridScope,
                rejectBlank = true,
                sanitizeScope = ::sanitizeScope,
            )
        }
        if (deleted > 0) {
            _revision.value += 1L
        }
        return deleted
    }

    /** Per-grid bytes currently occupied by persisted IM triage files grouped by canonical grid key. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir = rootDir, targetFileName = INDEX_FILE_NAME)
    }

    /**
     * Total bytes stored in stray top-level files directly under [rootDir] that are not attributed
     * to a flat `<sanitizedAccountScope>` directory in [perGridBytesOnDisk].
     */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0L
        rootDir.listFiles().orEmpty()
            .filter { it.isFile }
            .sumOf { it.length().coerceAtLeast(0L) }
    }

    /** Total bytes occupied by all persisted IM inbox triage files under [rootDir]. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDisk().values.sum() + sharedLegacyBytesOnDisk()
    }

    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val result = synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = rootDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let(::accountDirectory),
                allowProtectedFallback = true,
            )
        }
        if (result.filesRemoved > 0) {
            _revision.value += 1L
        }
        return result
    }

    private fun updateAccountLocked(
        accountScope: String,
        transform: (ImInboxTriageSnapshot) -> ImInboxTriageSnapshot,
    ): ImInboxTriageSnapshot {
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            val accDir = File(rootDir, scope)
            val current = readSnapshotLocked(accDir, scope)
            val next = transform(current)
            if (next == current) {
                current
            } else {
                val wrote = if (next.isEmpty) {
                    val file = File(accDir, INDEX_FILE_NAME)
                    val deleted = !file.exists() || file.delete()
                    if (deleted) pruneEmptyAccountDirLocked(accDir)
                    deleted
                } else {
                    writeSnapshotLocked(accDir, next)
                }
                if (wrote) {
                    val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                        rootDir = rootDir,
                        maxTotalBytes = effectiveMaxTotalBytes,
                        protectedDir = accDir,
                        allowProtectedEviction = false,
                    )
                    _revision.value += 1L
                }
                next
            }
        }
    }

    private fun readSnapshotLocked(accountDir: File, scope: String): ImInboxTriageSnapshot {
        val file = File(accountDir, INDEX_FILE_NAME)
        if (!file.isFile) return ImInboxTriageSnapshot.EMPTY
        val raw = runCatching { file.readText() }.getOrNull() ?: return ImInboxTriageSnapshot.EMPTY
        return ImInboxTriageCodec.decode(raw, accountScope = scope)
    }

    private fun writeSnapshotLocked(accountDir: File, snapshot: ImInboxTriageSnapshot): Boolean {
        val _ = accountDir.mkdirs()
        val target = File(accountDir, INDEX_FILE_NAME)
        val encoded = ImInboxTriageCodec.encode(snapshot).toByteArray(Charsets.UTF_8)
        return writeAtomically(target, encoded)
    }

    private fun writeAtomically(target: File, bytes: ByteArray): Boolean {
        val parent = target.parentFile ?: return false
        val _ = parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        return runCatching {
            tmp.writeBytes(bytes)
            val replaced = tmp.renameTo(target)
            if (!replaced) {
                val _ = tmp.delete()
            }
            replaced
        }.getOrElse {
            val _ = runCatching { tmp.delete() }
            false
        }
    }

    private fun pruneEmptyAccountDirLocked(accountDir: File) {
        if (accountDir.isDirectory && accountDir.listFiles()?.isEmpty() == true) {
            val _ = accountDir.delete()
        }
    }

    companion object {
        const val INDEX_FILE_NAME = "im_inbox_triage.tsv"
        const val DEFAULT_MAX_BOOKMARKS_PER_ACCOUNT = 500
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope.ifBlank { "default" })

        fun matchesGrid(accountScope: String, gridKey: String): Boolean {
            if (accountScope.isBlank() || gridKey.isBlank()) return false
            return AccountGridStorageHelper.matchesGridDirName(
                dirName = sanitizeScope(accountScope),
                gridKey = gridKey,
                sanitizeScope = ::sanitizeScope,
            )
        }
    }
}
