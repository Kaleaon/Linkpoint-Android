package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.NoticeAttachmentState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Persisted summary entry for a group notice stored in [GroupNoticeDigestSnapshot]. */
@Serializable
data class CachedGroupNoticeEntry(
    val noticeId: String,
    val groupId: String,
    val groupName: String,
    val subject: String,
    val fromName: String,
    val timestampMs: Long,
    val hasAttachment: Boolean = false,
    val attachmentAssetType: Int? = null,
    val attachmentName: String? = null,
)

/** Per-account cached cross-group notice digest with local read and attachment-claim markers. */
@Serializable
data class GroupNoticeDigestSnapshot(
    val version: Int = GroupNoticeDigestCacheStore.SCHEMA_VERSION,
    val savedAtMs: Long,
    val lastRefreshedAtMs: Long? = null,
    val notices: List<CachedGroupNoticeEntry> = emptyList(),
    val readNoticeIds: List<String> = emptyList(),
    val attachmentStates: Map<String, String> = emptyMap(),
) {
    fun readNoticeUuidSet(): Set<UUID> = readNoticeIds.mapNotNullTo(HashSet(readNoticeIds.size)) { runCatching { UUID.fromString(it) }.getOrNull() }

    fun attachmentStateMap(): Map<UUID, NoticeAttachmentState> {
        if (attachmentStates.isEmpty()) return emptyMap()
        val out = LinkedHashMap<UUID, NoticeAttachmentState>(attachmentStates.size)
        for ((idStr, stateStr) in attachmentStates) {
            val id = runCatching { UUID.fromString(idStr) }.getOrNull() ?: continue
            val parsed = runCatching { NoticeAttachmentState.valueOf(stateStr) }.getOrNull() ?: continue
            if (parsed != NoticeAttachmentState.AVAILABLE) {
                out[id] = parsed
            }
        }
        return out
    }
}

/**
 * Grid- and account-scoped atomic JSON disk cache for recent cross-group notice summaries
 * and local read / attachment-claim markers.
 *
 * Canonical account scopes (`<gridCacheKey>_<64-hex-sha256>`) live under
 * `<rootDir>/<gridCacheKey>/<accountHash>/digest.json`, matching [OfflineInventorySnapshotStore].
 * Non-canonical keys fall back to `<rootDir>/<sha256-prefix>/digest.json` so no raw account name
 * ever reaches the filesystem. Writes go to a sibling `.tmp` file before atomic rename, and loads
 * fail closed on missing, unreadable, corrupt, or version-mismatched files.
 */
class GroupNoticeDigestCacheStore(
    private val rootDir: File,
    maxBytesPerAccount: Long = DEFAULT_MAX_BYTES_PER_ACCOUNT,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    maxNoticesPerAccount: Int = DEFAULT_MAX_NOTICES_PER_ACCOUNT,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    /**
     * Snapshot of clear-epoch counters captured before an asynchronous write is dispatched.
     * Passing this token back to [saveDigest] ensures a queued write never recreates directories
     * deleted by [clearAccount], [clearGrid], or [clearAllGrids].
     */
    data class WriteEpoch(
        val globalEpoch: Long,
        val gridEpoch: Long,
        val accountEpoch: Long,
    )

    private data class AccountKey(
        val dir: File,
        val accountKey: String,
        val gridKey: String?,
    )

    private val lock = Any()
    private var globalClearEpoch: Long = 0L
    private val gridClearEpochs = HashMap<String, Long>()
    private val accountClearEpochs = HashMap<String, Long>()

    @Volatile
    private var effectiveMaxBytesPerAccount: Long = maxBytesPerAccount.coerceAtLeast(MIN_ACCOUNT_BYTES)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    @Volatile
    private var effectiveMaxNoticesPerAccount: Int = maxNoticesPerAccount.coerceAtLeast(1)

    private val _revision = MutableStateFlow(0L)

    /** Monotonic revision incremented on every digest write or deletion. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    internal val maxBytesPerAccount: Long get() = effectiveMaxBytesPerAccount
    internal val maxTotalBytes: Long get() = effectiveMaxTotalBytes
    internal val maxNoticesPerAccount: Int get() = effectiveMaxNoticesPerAccount

    /** Capture the current clear-epoch token for [accountScope] before dispatching async IO. */
    fun currentWriteEpoch(accountScope: String): WriteEpoch {
        val key = resolveAccountKey(accountScope) ?: return WriteEpoch(0L, 0L, 0L)
        return synchronized(lock) {
            WriteEpoch(
                globalEpoch = globalClearEpoch,
                gridEpoch = key.gridKey?.let { gridClearEpochs[it] ?: 0L } ?: 0L,
                accountEpoch = accountClearEpochs[key.accountKey] ?: 0L,
            )
        }
    }

    /**
     * Load the persisted [GroupNoticeDigestSnapshot] for [accountScope], failing closed (`null`)
     * on missing, unreadable, corrupt, or version-mismatched files.
     */
    fun loadDigest(accountScope: String): GroupNoticeDigestSnapshot? {
        val dir = resolveAccountDir(accountScope) ?: return null
        return synchronized(lock) {
            loadDigestLocked(dir)
        }
    }

    /**
     * Atomically persist a bounded digest snapshot for [accountScope], merging incoming live
     * notices, archived summaries, read markers, and attachment states with any previously cached
     * entries. Rejects stale writes whose [expectedEpoch] predates a clear operation.
     */
    fun saveDigest(
        accountScope: String,
        liveNotices: List<GroupNotice>,
        archivedByGroup: Map<UUID, List<GroupNoticeSummary>>,
        groupNames: Map<UUID, String>,
        readNoticeIds: Set<UUID> = emptySet(),
        attachmentStates: Map<UUID, NoticeAttachmentState> = emptyMap(),
        lastRefreshedAtMs: Long? = null,
        savedAtMs: Long = clockMs(),
        expectedEpoch: WriteEpoch? = null,
    ): Boolean {
        val key = resolveAccountKey(accountScope) ?: return false
        val saved = synchronized(lock) {
            if (!isWriteEpochCurrentLocked(key, expectedEpoch)) return false
            val existing = loadDigestLocked(key.dir)
            val mergedById = LinkedHashMap<String, CachedGroupNoticeEntry>()

            // Start with existing cached entries so summaries from groups not yet refreshed remain available.
            if (existing != null) {
                for (entry in existing.notices) {
                    mergedById[entry.noticeId] = entry
                }
            }

            // Overlay archived summaries from the current session.
            for ((groupId, summaries) in archivedByGroup) {
                val resolvedGroupName = groupNames[groupId]?.takeIf { it.isNotBlank() && it != "—" }
                for (summary in summaries) {
                    val idStr = summary.noticeId.toString()
                    val prev = mergedById[idStr]
                    val tsMs = if (summary.timestamp > 0L) summary.timestamp * 1000L else (prev?.timestampMs ?: 0L)
                    mergedById[idStr] = CachedGroupNoticeEntry(
                        noticeId = idStr,
                        groupId = summary.groupId.toString(),
                        groupName = sanitizeField(resolvedGroupName ?: prev?.groupName ?: "—", MAX_GROUP_NAME_CHARS),
                        subject = sanitizeField(summary.subject.ifBlank { prev?.subject.orEmpty() }, MAX_SUBJECT_CHARS),
                        fromName = sanitizeField(summary.fromName.ifBlank { prev?.fromName.orEmpty() }, MAX_SENDER_CHARS),
                        timestampMs = tsMs,
                        hasAttachment = summary.hasAttachment || (prev?.hasAttachment == true),
                        attachmentAssetType = if (summary.hasAttachment) summary.assetType else prev?.attachmentAssetType,
                        attachmentName = prev?.attachmentName,
                    )
                }
            }

            // Overlay live notices (richest metadata).
            for (notice in liveNotices) {
                val idStr = notice.id.toString()
                val prev = mergedById[idStr]
                val resolvedGroupName = groupNames[notice.groupId]?.takeIf { it.isNotBlank() && it != "—" }
                    ?: notice.groupName.takeIf { it.isNotBlank() && it != "—" }
                    ?: prev?.groupName
                    ?: "—"
                mergedById[idStr] = CachedGroupNoticeEntry(
                    noticeId = idStr,
                    groupId = notice.groupId.toString(),
                    groupName = sanitizeField(resolvedGroupName, MAX_GROUP_NAME_CHARS),
                    subject = sanitizeField(notice.subject.ifBlank { prev?.subject.orEmpty() }, MAX_SUBJECT_CHARS),
                    fromName = sanitizeField(notice.senderName.ifBlank { prev?.fromName.orEmpty() }, MAX_SENDER_CHARS),
                    timestampMs = if (notice.timestampMs > 0L) notice.timestampMs else (prev?.timestampMs ?: 0L),
                    hasAttachment = notice.hasAttachment || (prev?.hasAttachment == true),
                    attachmentAssetType = notice.attachmentAssetType ?: prev?.attachmentAssetType,
                    attachmentName = notice.attachmentName?.let { sanitizeField(it, MAX_ATTACHMENT_NAME_CHARS) }
                        ?: prev?.attachmentName,
                )
            }

            // Merge read markers.
            val mergedReadIds = LinkedHashSet<String>()
            existing?.readNoticeIds?.let { mergedReadIds.addAll(it) }
            for (id in readNoticeIds) {
                val _ = mergedReadIds.add(id.toString())
            }

            // Merge non-AVAILABLE attachment claim/decline markers.
            val mergedAttachmentStates = LinkedHashMap<String, String>()
            existing?.attachmentStates?.forEach { (id, state) ->
                if (state == NoticeAttachmentState.ACCEPTED.name || state == NoticeAttachmentState.DECLINED.name) {
                    mergedAttachmentStates[id] = state
                }
            }
            for (notice in liveNotices) {
                if (notice.attachmentState != NoticeAttachmentState.AVAILABLE) {
                    mergedAttachmentStates[notice.id.toString()] = notice.attachmentState.name
                }
            }
            for ((id, state) in attachmentStates) {
                if (state != NoticeAttachmentState.AVAILABLE) {
                    mergedAttachmentStates[id.toString()] = state.name
                }
            }

            if (mergedById.isEmpty() && mergedReadIds.isEmpty() && mergedAttachmentStates.isEmpty()) {
                return false
            }

            val noticeCap = effectiveMaxNoticesPerAccount
            val sortedNotices = mergedById.values
                .sortedWith(
                    compareByDescending<CachedGroupNoticeEntry> { it.timestampMs }
                        .thenBy { it.noticeId },
                )
                .take(noticeCap)
                .toMutableList()

            val effectiveLastRefreshed = lastRefreshedAtMs ?: existing?.lastRefreshedAtMs
            val bytes = encodeBoundedSnapshot(
                notices = sortedNotices,
                readIds = mergedReadIds,
                attachmentStates = mergedAttachmentStates,
                savedAtMs = savedAtMs,
                lastRefreshedAtMs = effectiveLastRefreshed,
                maxBytes = effectiveMaxBytesPerAccount,
            ) ?: return false

            val ok = writeAtomically(File(key.dir, DIGEST_FILE_NAME), bytes)
            if (ok) {
                val _ = enforceGlobalQuotaLocked(protectedDir = key.dir)
            }
            ok
        }
        if (saved) {
            _revision.update { it + 1L }
        }
        return saved
    }

    /** Delete all cached digest data for [accountScope]. */
    fun clearAccount(accountScope: String): PurgeResult {
        val key = resolveAccountKey(accountScope) ?: return PurgeResult()
        val result = synchronized(lock) {
            accountClearEpochs[key.accountKey] = (accountClearEpochs[key.accountKey] ?: 0L) + 1L
            deleteDirAndReportLocked(key.dir)
        }
        _revision.update { it + 1L }
        return result
    }

    /** Delete all cached digest data for every account under [gridCacheKey]. */
    fun clearGrid(gridCacheKey: String): PurgeResult {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val result = synchronized(lock) {
            gridClearEpochs[safeGrid] = (gridClearEpochs[safeGrid] ?: 0L) + 1L
            deleteDirAndReportLocked(File(rootDir, safeGrid))
        }
        _revision.update { it + 1L }
        return result
    }

    /** Delete all cached digest data across every grid and account. */
    fun clearAllGrids(): PurgeResult {
        val result = synchronized(lock) {
            globalClearEpoch += 1L
            if (!rootDir.isDirectory) return@synchronized PurgeResult()
            var removed = 0
            var freed = 0L
            for (child in rootDir.listFiles().orEmpty()) {
                val sub = deleteDirAndReportLocked(child)
                removed += sub.filesRemoved
                freed += sub.bytesFreed
            }
            PurgeResult(filesRemoved = removed, bytesFreed = freed)
        }
        _revision.update { it + 1L }
        return result
    }

    /** Total bytes used by canonical grid-partitioned notice digests, keyed by [GridCacheKey]. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        if (!rootDir.isDirectory) return emptyMap()
        val totals = LinkedHashMap<String, Long>()
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            if (isCanonicalGridDir(child)) {
                val bytes = directoryBytesLocked(child)
                if (bytes > 0L) {
                    totals[child.name] = bytes
                }
            }
        }
        totals
    }

    /** Total bytes used by non-canonical (legacy/fallback) account directories. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (child.isDirectory && !isCanonicalGridDir(child)) {
                total += directoryBytesLocked(child)
            } else if (child.isFile) {
                total += child.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /** Evicts oldest-modified account digest directories until at least [bytesToFree] bytes are reclaimed. */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val result = synchronized(lock) {
            reclaimBytesLocked(bytesToFree = bytesToFree, protectedDir = null)
        }
        if (result.filesRemoved > 0) {
            _revision.update { it + 1L }
        }
        return result
    }

    /** Publish an already loaded snapshot only while its clear/eviction epoch remains current.
     * The callback must not suspend or perform disk IO.
     */
    internal fun publishIfEpochCurrent(accountScope: String, expectedEpoch: WriteEpoch, publish: () -> Unit): Boolean {
        val key = resolveAccountKey(accountScope) ?: return false
        return synchronized(lock) {
            if (!isWriteEpochCurrentLocked(key, expectedEpoch)) return@synchronized false
            publish()
            true
        }
    }

    private fun isWriteEpochCurrentLocked(key: AccountKey, expectedEpoch: WriteEpoch?): Boolean {
        if (expectedEpoch == null) return true
        if (expectedEpoch.globalEpoch != globalClearEpoch) return false
        val currentGridEpoch = key.gridKey?.let { gridClearEpochs[it] ?: 0L } ?: 0L
        if (expectedEpoch.gridEpoch != currentGridEpoch) return false
        val currentAccountEpoch = accountClearEpochs[key.accountKey] ?: 0L
        return expectedEpoch.accountEpoch == currentAccountEpoch
    }

    private fun loadDigestLocked(dir: File): GroupNoticeDigestSnapshot? {
        val file = File(dir, DIGEST_FILE_NAME)
        if (!file.isFile) return null
        if (file.length() > effectiveMaxBytesPerAccount * 2L) return null
        return runCatching {
            val decoded = json.decodeFromString(GroupNoticeDigestSnapshot.serializer(), file.readText(Charsets.UTF_8))
            if (decoded.version != SCHEMA_VERSION) null else decoded
        }.getOrNull()
    }

    private fun encodeBoundedSnapshot(
        notices: MutableList<CachedGroupNoticeEntry>,
        readIds: LinkedHashSet<String>,
        attachmentStates: LinkedHashMap<String, String>,
        savedAtMs: Long,
        lastRefreshedAtMs: Long?,
        maxBytes: Long,
    ): ByteArray? {
        // Bound read and attachment marker sets to keep metadata compact even if notices are evicted.
        val boundedReadIds = trimMarkerIds(notices, readIds, MAX_MARKER_IDS)
        val boundedAttachments = trimAttachmentStates(notices, attachmentStates, MAX_MARKER_IDS)

        var currentNotices = notices.toList()
        var currentReadIds = boundedReadIds
        var currentAttachments = boundedAttachments

        while (true) {
            val snapshot = GroupNoticeDigestSnapshot(
                version = SCHEMA_VERSION,
                savedAtMs = savedAtMs,
                lastRefreshedAtMs = lastRefreshedAtMs,
                notices = currentNotices,
                readNoticeIds = currentReadIds,
                attachmentStates = currentAttachments,
            )
            val bytes = json.encodeToString(GroupNoticeDigestSnapshot.serializer(), snapshot).toByteArray(Charsets.UTF_8)
            if (bytes.size.toLong() <= maxBytes) {
                return bytes
            }
            if (currentNotices.isNotEmpty()) {
                val nextSize = if (currentNotices.size > 16) currentNotices.size * 3 / 4 else currentNotices.size - 1
                currentNotices = currentNotices.take(nextSize)
                continue
            }
            if (currentReadIds.isNotEmpty()) {
                currentReadIds = currentReadIds.take(currentReadIds.size / 2)
                continue
            }
            if (currentAttachments.isNotEmpty()) {
                val keep = currentAttachments.size / 2
                currentAttachments = currentAttachments.entries.take(keep).associate { it.key to it.value }
                continue
            }
            return null
        }
    }

    private fun trimMarkerIds(
        notices: List<CachedGroupNoticeEntry>,
        readIds: Set<String>,
        cap: Int,
    ): List<String> {
        if (readIds.size <= cap) return readIds.toList()
        val activeNoticeIds = notices.mapTo(HashSet(notices.size)) { it.noticeId }
        val prioritized = ArrayList<String>(cap)
        for (id in readIds) {
            if (id in activeNoticeIds) {
                prioritized += id
                if (prioritized.size >= cap) return prioritized
            }
        }
        for (id in readIds) {
            if (id !in activeNoticeIds) {
                prioritized += id
                if (prioritized.size >= cap) return prioritized
            }
        }
        return prioritized
    }

    private fun trimAttachmentStates(
        notices: List<CachedGroupNoticeEntry>,
        states: Map<String, String>,
        cap: Int,
    ): Map<String, String> {
        if (states.size <= cap) return states
        val activeNoticeIds = notices.mapTo(HashSet(notices.size)) { it.noticeId }
        val out = LinkedHashMap<String, String>(cap)
        for ((id, state) in states) {
            if (id in activeNoticeIds) {
                out[id] = state
                if (out.size >= cap) return out
            }
        }
        for ((id, state) in states) {
            if (id !in activeNoticeIds) {
                out[id] = state
                if (out.size >= cap) return out
            }
        }
        return out
    }

    private fun writeAtomically(target: File, bytes: ByteArray): Boolean = runCatching {
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, target.name + TMP_SUFFIX)
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            val _ = target.delete()
            if (!tmp.renameTo(target)) {
                val _ = tmp.delete()
                return false
            }
        }
        true
    }.getOrDefault(false)

    private fun enforceGlobalQuotaLocked(protectedDir: File?): PurgeResult {
        val totalLimit = effectiveMaxTotalBytes
        val allDirs = collectAccountDirsLocked()
        val totalBytes = allDirs.sumOf { it.bytes }
        if (totalBytes <= totalLimit) return PurgeResult()
        return reclaimBytesLocked(
            bytesToFree = totalBytes - totalLimit,
            protectedDir = protectedDir,
        )
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedDir: File?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val protectedPath = protectedDir?.canonicalPath
        val victims = collectAccountDirsLocked()
            .filter { protectedPath == null || it.dir.canonicalPath != protectedPath }
            .sortedBy { it.lastModifiedMs }
        var freedBytes = 0L
        var deletedFiles = 0
        for (victim in victims) {
            if (freedBytes >= bytesToFree) break
            // A save already dispatched for this account must not immediately undo reclamation.
            // Use the same relative key as resolveAccountKey (grid/hash or fallback hash).
            val accountKey = victim.dir.relativeTo(rootDir).invariantSeparatorsPath
            accountClearEpochs[accountKey] = (accountClearEpochs[accountKey] ?: 0L) + 1L
            if (runCatching { victim.dir.deleteRecursively() }.getOrDefault(false)) {
                freedBytes += victim.bytes
                deletedFiles += victim.fileCount
                pruneEmptyParents(victim.dir.parentFile)
            }
        }
        return PurgeResult(filesRemoved = deletedFiles, bytesFreed = freedBytes)
    }

    private fun directoryBytesLocked(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length().coerceAtLeast(0L)
        var total = 0L
        for (child in dir.listFiles().orEmpty()) {
            total += directoryBytesLocked(child)
        }
        return total
    }

    private fun isCanonicalGridDir(dir: File): Boolean {
        val children = dir.listFiles().orEmpty()
        return children.any { it.isDirectory }
    }

    private data class AccountDirStats(
        val dir: File,
        val bytes: Long,
        val lastModifiedMs: Long,
        val fileCount: Int,
    )

    private fun collectAccountDirsLocked(): List<AccountDirStats> {
        if (!rootDir.isDirectory) return emptyList()
        val out = ArrayList<AccountDirStats>()
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            if (isCanonicalGridDir(child)) {
                for (accountDir in child.listFiles().orEmpty()) {
                    if (!accountDir.isDirectory) continue
                    statsForAccountDirLocked(accountDir)?.let { out += it }
                }
            } else {
                statsForAccountDirLocked(child)?.let { out += it }
            }
        }
        return out
    }

    private fun statsForAccountDirLocked(dir: File): AccountDirStats? {
        val files = dir.listFiles().orEmpty().filter { it.isFile }
        if (files.isEmpty()) return null
        var bytes = 0L
        var latestMod = 0L
        for (file in files) {
            bytes += file.length().coerceAtLeast(0L)
            latestMod = maxOf(latestMod, file.lastModified())
        }
        return AccountDirStats(dir = dir, bytes = bytes, lastModifiedMs = latestMod, fileCount = files.size)
    }

    private fun deleteDirAndReportLocked(dir: File): PurgeResult {
        if (!dir.exists()) return PurgeResult()
        var files = 0
        var bytes = 0L
        fun walk(f: File) {
            if (f.isFile) {
                files += 1
                bytes += f.length().coerceAtLeast(0L)
            } else if (f.isDirectory) {
                f.listFiles().orEmpty().forEach(::walk)
            }
        }
        walk(dir)
        val deleted = runCatching { dir.deleteRecursively() }.getOrDefault(false)
        if (!deleted) return PurgeResult()
        pruneEmptyParents(dir.parentFile)
        return PurgeResult(filesRemoved = files, bytesFreed = bytes)
    }

    private fun resolveAccountDir(accountScope: String): File? = resolveAccountKey(accountScope)?.dir

    private fun resolveAccountKey(accountScope: String): AccountKey? {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return null
        val canonical = ChatLogStore.parseCanonicalAccountScope(normalized)
        return if (canonical != null) {
            AccountKey(
                dir = File(File(rootDir, canonical.first), canonical.second),
                accountKey = "${canonical.first}/${canonical.second}",
                gridKey = canonical.first,
            )
        } else {
            val fallback = fallbackAccountDirName(normalized)
            AccountKey(
                dir = File(rootDir, fallback),
                accountKey = fallback,
                gridKey = null,
            )
        }
    }

    private fun pruneEmptyParents(dir: File?) {
        var current = dir
        val rootCanonical = runCatching { rootDir.canonicalFile }.getOrNull() ?: return
        while (current != null) {
            val currentCanonical = runCatching { current.canonicalFile }.getOrNull() ?: break
            if (currentCanonical == rootCanonical) break
            if (!currentCanonical.isDirectory || !currentCanonical.list().isNullOrEmpty()) break
            if (!currentCanonical.delete()) break
            current = currentCanonical.parentFile
        }
    }

    companion object {
        const val DIRECTORY_NAME: String = "group_notice_digest"
        const val SCHEMA_VERSION: Int = 1
        const val DEFAULT_MAX_NOTICES_PER_ACCOUNT: Int = 250
        const val DEFAULT_MAX_BYTES_PER_ACCOUNT: Long = 256L * 1024L
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L

        private const val DIGEST_FILE_NAME = "digest.json"
        private const val TMP_SUFFIX = ".tmp"
        private const val MIN_ACCOUNT_BYTES: Long = 4L * 1024L
        private const val MAX_MARKER_IDS: Int = 500
        private const val MAX_GROUP_NAME_CHARS: Int = 128
        private const val MAX_SUBJECT_CHARS: Int = 256
        private const val MAX_SENDER_CHARS: Int = 128
        private const val MAX_ATTACHMENT_NAME_CHARS: Int = 256

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        /** True when [accountScope] is a canonical scope belonging to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            val normalized = accountScope.trim()
            if (normalized.isEmpty()) return false
            val canonical = ChatLogStore.parseCanonicalAccountScope(normalized) ?: return false
            return canonical.first == GridCacheKey.sanitize(gridCacheKey)
        }

        private fun sanitizeField(value: String, maxChars: Int): String = value.trim().take(maxChars)

        internal fun fallbackAccountDirName(accountScope: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accountScope.toByteArray(Charsets.UTF_8))
            val hex = StringBuilder(32)
            for (i in 0 until 16) {
                val value = digest[i].toInt() and 0xFF
                if (value < 16) hex.append('0')
                hex.append(value.toString(16))
            }
            return hex.toString()
        }
    }
}
